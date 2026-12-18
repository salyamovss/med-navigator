package kg.mednav.ai;

import kg.mednav.data.DataStore;
import kg.mednav.model.Example;
import kg.mednav.security.DataCipher;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.*;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * Версии модели и цикл «врач в контуре»:
 * 1) каждое направление логируется (referral);
 * 2) врач после приёма отмечает «верно» или правильную специальность (feedback, хранится в файле);
 * 3) переобучение на базовом наборе + отметках врачей;
 * 4) новая версия выходит, только если точность top-1 на отложенном тестовом наборе не упала (quality gate).
 *
 * Врач отвечает только за свою часть: видит и размечает направления, где AI выбрал его специальность,
 * и его переобучение добавляет в модель только эти отметки. Администратор может применить все отметки сразу.
 */
@Component
public class ModelRegistry {
    public record Referral(String id, String time, String text, String predicted, double confidence,
                           String doctorLabel, String labeledBy) {}

    public record Version(String version, String trainedAt, int baseExamples, int doctorExamples,
                          double top1, double top3, boolean promoted, String note,
                          String scope, int newExamples, Double scopeTop1) {}

    /** Отметка врача. scope — специальность, которую выбрал AI (чья это «часть»); applied — уже в живой модели. */
    private static final class Feedback {
        final Example example;
        final String scope;
        volatile boolean applied;

        Feedback(Example example, String scope, boolean applied) {
            this.example = example;
            this.scope = scope;
            this.applied = applied;
        }
    }

    private static final DateTimeFormatter TS = DateTimeFormatter.ofPattern("dd.MM HH:mm");

    private final List<Example> base = forClassifier(DataStore.readExamples("datasets/train.tsv"));
    private final List<Example> test = DataStore.readExamples("datasets/test.tsv");
    /** Живые формулировки (разговорные, с ошибками, на кыргызском): по ним искали ошибки модели. */
    private final List<Example> realistic = DataStore.readExamples("datasets/realistic.tsv");
    /** Новые живые формулировки, написанные после исправлений: на них модель не настраивали. */
    private final List<Example> holdout = DataStore.readExamples("datasets/realistic_holdout.tsv");
    /** Третий набор: написан последним и проверен один раз, без подстройки модели под него. */
    private final List<Example> fresh = DataStore.readExamples("datasets/realistic_holdout2.tsv");
    private final List<Feedback> feedback = new CopyOnWriteArrayList<>();
    private final List<Referral> referrals = new CopyOnWriteArrayList<>();
    private final List<Version> versions = new CopyOnWriteArrayList<>();
    private final AtomicInteger referralSeq = new AtomicInteger();
    private final Path feedbackFile;
    private volatile NaiveBayesClassifier current;
    private volatile String currentVersion;

    private final DataCipher cipher;

    public ModelRegistry(@Value("${mednav.data-dir:./data}") String dataDir, DataCipher cipher) {
        this.cipher = cipher;
        this.feedbackFile = Paths.get(dataDir, "doctor_feedback.tsv");
        loadFeedback();
        NaiveBayesClassifier v1 = NaiveBayesClassifier.train(base);
        Evaluator.TriageScore s = Evaluator.triage(v1, test);
        current = v1;
        currentVersion = "v1";
        versions.add(new Version("v1", now(), base.size(), 0, s.top1(), s.top3(), true, "Базовая модель", null, 0, null));
        if (!feedback.isEmpty()) retrain(null);
    }

    /**
     * Педиатра выбирает правило по возрасту (TriageService), а не модель: иначе класс «педиатр»
     * впитывает любые общие симптомы («болит живот») и отбирает их у взрослых специалистов.
     */
    static List<Example> forClassifier(List<Example> rows) {
        return rows.stream().filter(e -> !e.label().equals("pediatrician")).toList();
    }

    private static String now() { return LocalDateTime.now().format(TS); }

    public NaiveBayesClassifier current() { return current; }
    public String currentVersion() { return currentVersion; }
    public List<Example> testSet() { return test; }
    public List<Example> realisticSet() { return realistic; }
    public List<Example> holdoutSet() { return holdout; }
    public List<Example> freshSet() { return fresh; }
    public List<Version> versions() { return versions; }
    public int feedbackCount() { return feedback.size(); }

    /** Отметки, которые ещё не попали в модель: все (scope = null) или одной специальности. */
    public int pendingCount(String scope) {
        return (int) feedback.stream().filter(f -> !f.applied && (scope == null || scope.equals(f.scope))).count();
    }

    public String logReferral(String text, String predicted, double confidence) {
        String id = "R" + referralSeq.incrementAndGet();
        referrals.add(0, new Referral(id, now(), text, predicted, confidence, null, null));
        if (referrals.size() > 200) referrals.remove(referrals.size() - 1);
        return id;
    }

    public List<Referral> referrals() { return referrals; }

    /** Направления, где AI выбрал эту специальность: их видит и размечает врач этой специальности. */
    public List<Referral> referrals(String specialty) {
        return referrals.stream().filter(r -> specialty.equals(r.predicted())).toList();
    }

    public Optional<Referral> referral(String id) {
        return referrals.stream().filter(r -> r.id().equals(id)).findFirst();
    }

    /** Отметка врача. correct = правильная специальность (может совпадать с предсказанной). */
    public synchronized void addFeedback(String referralId, String correct, String doctorName) {
        int i = 0;
        while (i < referrals.size() && !referrals.get(i).id().equals(referralId)) i++;
        if (i == referrals.size()) throw new NoSuchElementException("Направление не найдено");
        Referral r = referrals.get(i);
        if (r.doctorLabel() != null) throw new IllegalStateException("Это направление уже отмечено");
        referrals.set(i, new Referral(r.id(), r.time(), r.text(), r.predicted(), r.confidence(), correct, doctorName));
        Feedback f = new Feedback(new Example(correct, r.text().replace('\t', ' ').replace('\n', ' ')), r.predicted(), false);
        feedback.add(f);
        appendToFile(List.of(f));
    }

    /** Загружает синтетические отметки врачей, чтобы показать цикл дообучения на демо. */
    public synchronized int addDemoFeedback() {
        // в демо-отметках «часть» = правильная специальность: так их может применить и врач этой специальности
        List<Feedback> seed = DataStore.readExamples("datasets/feedback_seed.tsv").stream()
                .map(e -> new Feedback(e, e.label(), false)).toList();
        feedback.addAll(seed);
        appendToFile(seed);
        return seed.size();
    }

    /** Применить все новые отметки (администратор, тесты). */
    public synchronized Version retrain() {
        return retrain(null);
    }

    /**
     * Переобучение «своей части»: к базе и уже принятым отметкам добавляются только новые отметки
     * специальности scope (null — все). Quality gate: общая точность не ниже текущей
     * и точность по самой специальности scope тоже не ниже.
     */
    public synchronized Version retrain(String scope) {
        List<Feedback> newRows = feedback.stream().filter(f -> !f.applied && (scope == null || scope.equals(f.scope))).toList();
        if (newRows.isEmpty() && scope != null) throw new IllegalStateException("Нет новых отметок по вашей специальности");
        List<Example> all = new ArrayList<>(base);
        feedback.stream().filter(f -> f.applied).forEach(f -> all.add(f.example));
        newRows.forEach(f -> all.add(f.example));
        NaiveBayesClassifier candidate = NaiveBayesClassifier.train(forClassifier(all));
        Evaluator.TriageScore s = Evaluator.triage(candidate, test);
        Version cur = versions.stream().filter(Version::promoted).reduce((a, b) -> b).orElseThrow();
        Double scopeNew = scope == null ? null : scopeTop1(candidate, scope);
        Double scopeOld = scope == null ? null : scopeTop1(current, scope);
        boolean ok = s.top1() >= cur.top1() && (scopeNew == null || scopeOld == null || scopeNew >= scopeOld);
        String name = "v" + (versions.size() + 1);
        int used = (int) (feedback.stream().filter(f -> f.applied).count() + newRows.size());
        String note = ok ? "Выпущена: точность не хуже текущей " + cur.version()
                : s.top1() < cur.top1() ? "Отклонена: общая точность ниже, чем у " + cur.version()
                : "Отклонена: точность по своей специальности ниже, чем у " + cur.version();
        Version v = new Version(name, now(), base.size(), used, s.top1(), s.top3(), ok, note, scope, newRows.size(), scopeNew);
        versions.add(v);
        if (ok) {
            newRows.forEach(f -> f.applied = true);
            current = candidate;
            currentVersion = name;
        }
        return v;
    }

    /** Доля верных ответов модели на тестовых жалобах одной специальности; null, если таких жалоб нет. */
    private Double scopeTop1(NaiveBayesClassifier model, String specialty) {
        List<Example> part = test.stream().filter(e -> e.label().equals(specialty)).toList();
        if (part.isEmpty()) return null;
        long hit = part.stream().filter(e -> TriageService.rank(e.text(), model).get(0).equals(specialty)).count();
        return (double) hit / part.size();
    }

    private void loadFeedback() {
        if (!Files.exists(feedbackFile)) return;
        try {
            // формат: специальность \t текст [\t чья часть]; сохранённые раньше отметки уже были в модели
            // каждая строка зашифрована отдельно (AES-256-GCM): в отметках тексты жалоб пациентов
            for (String raw : Files.readAllLines(feedbackFile, StandardCharsets.UTF_8)) {
                if (raw.isBlank()) continue;
                String line;
                try { line = cipher.decrypt(raw.strip()); } catch (IllegalStateException e) { continue; }
                String[] p = line.split("\t");
                if (p.length >= 2) feedback.add(new Feedback(new Example(p[0], p[1]), p.length > 2 ? p[2] : p[0], true));
            }
        } catch (IOException ignored) {
            // нет файла отметок: начинаем с базовой модели
        }
    }

    private void appendToFile(List<Feedback> rows) {
        try {
            Files.createDirectories(feedbackFile.getParent());
            StringBuilder sb = new StringBuilder();
            rows.forEach(f -> sb.append(cipher.encrypt(f.example.label() + '\t' + f.example.text() + '\t' + f.scope)).append('\n'));
            Files.writeString(feedbackFile, sb, StandardCharsets.UTF_8,
                    StandardOpenOption.CREATE, StandardOpenOption.APPEND);
        } catch (IOException e) {
            // демо продолжает работать в памяти, даже если диск недоступен
        }
    }

    /** Сбросить отметки (для повторного показа демо). */
    public synchronized void reset() {
        feedback.clear();
        try { Files.deleteIfExists(feedbackFile); } catch (IOException ignored) { }
        current = NaiveBayesClassifier.train(base);
        currentVersion = "v1";
        Version v1 = versions.get(0);
        versions.clear();
        versions.add(v1);
    }
}
