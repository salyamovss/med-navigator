package kg.mednav.ai;

import kg.mednav.data.DataStore;
import kg.mednav.model.Example;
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
 */
@Component
public class ModelRegistry {
    public record Referral(String id, String time, String text, String predicted, double confidence,
                           String doctorLabel, String labeledBy) {}

    public record Version(String version, String trainedAt, int baseExamples, int doctorExamples,
                          double top1, double top3, boolean promoted, String note) {}

    private static final DateTimeFormatter TS = DateTimeFormatter.ofPattern("dd.MM HH:mm");

    private final List<Example> base = forClassifier(DataStore.readExamples("datasets/train.tsv"));
    private final List<Example> test = DataStore.readExamples("datasets/test.tsv");
    /** Живые формулировки (разговорные, с ошибками, на кыргызском): по ним искали ошибки модели. */
    private final List<Example> realistic = DataStore.readExamples("datasets/realistic.tsv");
    /** Новые живые формулировки, написанные после исправлений: на них модель не настраивали. */
    private final List<Example> holdout = DataStore.readExamples("datasets/realistic_holdout.tsv");
    /** Третий набор: написан последним и проверен один раз, без подстройки модели под него. */
    private final List<Example> fresh = DataStore.readExamples("datasets/realistic_holdout2.tsv");
    private final List<Example> feedback = new CopyOnWriteArrayList<>();
    private final List<Referral> referrals = new CopyOnWriteArrayList<>();
    private final List<Version> versions = new CopyOnWriteArrayList<>();
    private final AtomicInteger referralSeq = new AtomicInteger();
    private final Path feedbackFile;
    private volatile NaiveBayesClassifier current;
    private volatile String currentVersion;

    public ModelRegistry(@Value("${mednav.data-dir:./data}") String dataDir) {
        this.feedbackFile = Paths.get(dataDir, "doctor_feedback.tsv");
        loadFeedback();
        NaiveBayesClassifier v1 = NaiveBayesClassifier.train(base);
        Evaluator.TriageScore s = Evaluator.triage(v1, test);
        current = v1;
        currentVersion = "v1";
        versions.add(new Version("v1", now(), base.size(), 0, s.top1(), s.top3(), true, "Базовая модель"));
        if (!feedback.isEmpty()) retrain();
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

    public String logReferral(String text, String predicted, double confidence) {
        String id = "R" + referralSeq.incrementAndGet();
        referrals.add(0, new Referral(id, now(), text, predicted, confidence, null, null));
        if (referrals.size() > 200) referrals.remove(referrals.size() - 1);
        return id;
    }

    public List<Referral> referrals() { return referrals; }

    /** Отметка врача. correct = правильная специальность (может совпадать с предсказанной). */
    public synchronized void addFeedback(String referralId, String text, String correct, String doctorName) {
        for (int i = 0; i < referrals.size(); i++) {
            Referral r = referrals.get(i);
            if (r.id().equals(referralId)) {
                if (r.doctorLabel() != null) throw new IllegalStateException("Это направление уже отмечено");
                referrals.set(i, new Referral(r.id(), r.time(), r.text(), r.predicted(), r.confidence(), correct, doctorName));
                text = r.text();
            }
        }
        if (text == null || text.isBlank()) throw new IllegalArgumentException("Нет текста жалобы");
        Example e = new Example(correct, text.replace('\t', ' ').replace('\n', ' '));
        feedback.add(e);
        appendToFile(List.of(e));
    }

    /** Загружает синтетические отметки врачей, чтобы показать цикл дообучения на демо. */
    public synchronized int addDemoFeedback() {
        List<Example> seed = DataStore.readExamples("datasets/feedback_seed.tsv");
        feedback.addAll(seed);
        appendToFile(seed);
        return seed.size();
    }

    public synchronized Version retrain() {
        List<Example> all = new ArrayList<>(base);
        all.addAll(forClassifier(feedback));
        NaiveBayesClassifier candidate = NaiveBayesClassifier.train(all);
        Evaluator.TriageScore s = Evaluator.triage(candidate, test);
        Version cur = versions.stream().filter(Version::promoted).reduce((a, b) -> b).orElseThrow();
        boolean ok = s.top1() >= cur.top1();
        String name = "v" + (versions.size() + 1);
        Version v = new Version(name, now(), base.size(), feedback.size(), s.top1(), s.top3(), ok,
                ok ? "Выпущена: точность не хуже текущей " + cur.version()
                   : "Отклонена: точность ниже, чем у " + cur.version());
        versions.add(v);
        if (ok) {
            current = candidate;
            currentVersion = name;
        }
        return v;
    }

    private void loadFeedback() {
        if (!Files.exists(feedbackFile)) return;
        try {
            for (String line : Files.readAllLines(feedbackFile, StandardCharsets.UTF_8)) {
                int tab = line.indexOf('\t');
                if (tab > 0) feedback.add(new Example(line.substring(0, tab), line.substring(tab + 1)));
            }
        } catch (IOException ignored) {
            // нет файла отметок: начинаем с базовой модели
        }
    }

    private void appendToFile(List<Example> rows) {
        try {
            Files.createDirectories(feedbackFile.getParent());
            StringBuilder sb = new StringBuilder();
            rows.forEach(e -> sb.append(e.label()).append('\t').append(e.text()).append('\n'));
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
