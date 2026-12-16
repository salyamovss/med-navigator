package kg.mednav.ai;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import com.fasterxml.jackson.databind.ObjectMapper;
import kg.mednav.data.DataStore;
import kg.mednav.data.DrugService;
import kg.mednav.model.Specialty;
import org.springframework.core.io.ClassPathResource;
import org.springframework.stereotype.Service;

import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.util.*;
import java.util.regex.Pattern;

/**
 * Диалог подбора врача: жалоба → 2–4 уточняющих вопроса с готовыми ответами → вероятные состояния
 * с объяснением, лекарствами из каталога и срочностью. Опасные ответы сразу ведут к 103.
 * Состояние диалога хранит браузер: сервер получает жалобу и все ответы и решает, что спросить дальше.
 */
@Service
public class ChatService {
    @JsonIgnoreProperties(ignoreUnknown = true)
    public record Option(String id, String label, String labelKg, String urgency, String flag, String flagKg) {}

    @JsonIgnoreProperties(ignoreUnknown = true)
    record Question(String id, String text, String textKg, List<Option> options, Map<String, String> detect) {}

    @JsonIgnoreProperties(ignoreUnknown = true)
    record Group(String id, Boolean child, String keywords, List<String> specialties, List<String> questions) {}

    @JsonIgnoreProperties(ignoreUnknown = true)
    record Med(String q, String note, String noteKg) {}

    @JsonIgnoreProperties(ignoreUnknown = true)
    record Condition(String id, String specialty, String urgency, String keywords, Map<String, List<String>> answers,
                     Map<String, String> ru, Map<String, String> kg, List<Med> meds, Integer selfCare) {}

    @JsonIgnoreProperties(ignoreUnknown = true)
    record Kb(List<Question> questions, List<Group> groups, List<Condition> conditions) {}

    public record OptionView(String id, String label) {}

    public record QuestionView(String id, String text, List<OptionView> options) {}

    public record Fact(String question, String answer, boolean fromText) {}

    public record MedView(String drugId, String name, Double minPrice, String image, String note) {}

    public record ConditionView(String id, String name, int likelihood, String about, String serious, String home,
                                String treat, String doctor, Specialty specialty, String urgency, List<MedView> meds) {}

    public record Outcome(Specialty specialty, String urgency, String urgencyLabel, String urgencyAdvice, boolean emergency,
                          List<String> flags, List<ConditionView> conditions, List<TriageService.Candidate> alternatives,
                          String referralId, String modelVersion, List<OptionView> alsoMentioned,
                          boolean doctorNeeded, Integer selfCareDays) {}

    public record Step(String status, QuestionView question, int asked, int total, List<Fact> facts, Outcome result) {}

    private static final int MAX_QUESTIONS = 4;
    private static final double MIN_SCORE = 2.0;
    private static final List<String> ORDER = List.of("ROUTINE", "SOON", "TODAY", "EMERGENCY");
    private static final int FLAGS = Pattern.UNICODE_CASE | Pattern.CASE_INSENSITIVE | Pattern.UNICODE_CHARACTER_CLASS;
    /** Общие вопросы уточняют, но сами по себе состояние не выбирают. */
    private static final Set<String> GENERIC = Set.of("duration", "fever", "severity");

    private final TriageService triage;
    private final ModelRegistry models;
    private final DataStore data;
    private final DrugService drugs;
    private final Map<String, Question> questions = new LinkedHashMap<>();
    private final List<Group> groups;
    private final List<Condition> conditions;
    private final Map<String, Pattern> patterns = new HashMap<>();

    public ChatService(ObjectMapper mapper, TriageService triage, ModelRegistry models, DataStore data, DrugService drugs) {
        this.triage = triage;
        this.models = models;
        this.data = data;
        this.drugs = drugs;
        try (InputStream in = new ClassPathResource("data/chat_kb.json").getInputStream()) {
            Kb kb = mapper.readValue(in, Kb.class);
            kb.questions().forEach(q -> questions.put(q.id(), q));
            groups = kb.groups();
            conditions = kb.conditions();
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    private Pattern pattern(String regex) {
        return patterns.computeIfAbsent(regex, r -> Pattern.compile(r, FLAGS));
    }

    private static String norm(String text) {
        return text.toLowerCase(Locale.ROOT).replace('ё', 'е');
    }

    /** Какие вопросы задавать: сначала по словам жалобы, затем по специальности, которую выбрал AI. */
    String group(String text, TriageService.Result tr) {
        return pickGroup(norm(text), tr).id();
    }

    private Group pickGroup(String t, TriageService.Result tr) {
        if (tr.child() && !tr.specialty().id().equals("dentist"))
            return groups.stream().filter(g -> Boolean.TRUE.equals(g.child())).findFirst().orElseThrow();
        String top = tr.top3().get(0).specialty().id();
        // Боль в спине разбираем своими вопросами, даже если модель уверенно выбрала травматолога.
        Group back = groups.stream().filter(g -> g.id().equals("back")).findFirst().orElse(null);
        if (back != null && pattern(back.keywords()).matcher(t).find() && !top.equals("dentist")) return back;
        // Узкий специалист, выбранный уверенно, важнее общих слов вроде «живот» или «голова».
        if (tr.confidence() >= 0.6) {
            Optional<Group> bySpec = groups.stream().filter(g -> g.specialties() != null && g.specialties().contains(top)).findFirst();
            if (bySpec.isPresent() && !Set.of("cold", "head", "belly", "chest").contains(bySpec.get().id())) return bySpec.get();
        }
        for (Group g : groups)
            if (g.keywords() != null && pattern(g.keywords()).matcher(t).find()) return g;
        for (Group g : groups)
            if (g.specialties() != null && g.specialties().contains(top)) return g;
        return groups.stream().filter(g -> g.id().equals("cold")).findFirst().orElseThrow();
    }

    /** Ответ, который уже есть в тексте жалобы («температура 38», «третий день»). */
    private Optional<String> detect(Question q, String t) {
        if (q.detect() == null) return Optional.empty();
        // более тяжёлые варианты проверяем первыми: «39» важнее «38»
        List<Map.Entry<String, String>> entries = new ArrayList<>(q.detect().entrySet());
        Collections.reverse(entries);
        for (Map.Entry<String, String> e : entries)
            if (pattern(e.getValue()).matcher(t).find()) return Optional.of(e.getKey());
        return Optional.empty();
    }

    private Option option(String qid, String oid) {
        Question q = questions.get(qid);
        if (q == null) return null;
        return q.options().stream().filter(o -> o.id().equals(oid)).findFirst().orElse(null);
    }

    /** Свой ответ вместо готового варианта: значение ответа «_free:текст». */
    private static final String FREE = "_free:";
    /** Разобрать другую жалобу из того же сообщения: ответ «_group» = id группы вопросов. */
    private static final String FORCE_GROUP = "_group";

    private static final Map<String, String[]> GROUP_LABELS = Map.of(
            "back", new String[]{"Боль в спине", "Бел оорусу"},
            "head", new String[]{"Головная боль", "Баш оору"},
            "chest", new String[]{"Грудь, сердце, давление", "Көкүрөк, жүрөк, кан басым"},
            "belly", new String[]{"Боль в животе", "Ич оорусу"});

    public Step step(String complaint, Map<String, String> given, boolean kg) {
        Map<String, String> in = given == null ? Map.of() : given;
        // Свои ответы человека дописываем к жалобе: по ним ищем признаки, ключевые слова и опасные симптомы.
        Map<String, String> free = new LinkedHashMap<>();
        in.forEach((k, v) -> { if (v != null && v.startsWith(FREE) && questions.containsKey(k) && v.length() > FREE.length())
            free.put(k, v.substring(FREE.length()).strip()); });
        String text = free.isEmpty() ? complaint : complaint + ". " + String.join(". ", free.values());
        String t = norm(text);
        TriageService.Result tr = triage.triage(text, kg, false);
        TriageService.Result first = free.isEmpty() ? tr : triage.triage(complaint, kg, false);
        Group g = groups.stream().filter(x -> x.id().equals(in.get(FORCE_GROUP))).findFirst()
                .orElseGet(() -> pickGroup(norm(complaint), first));
        List<String> plan = g.questions().stream().filter(questions::containsKey).limit(MAX_QUESTIONS).toList();

        Map<String, String> answers = new LinkedHashMap<>();
        Set<String> fromText = new HashSet<>();
        in.forEach((k, v) -> { if (option(k, v) != null) answers.put(k, v); });
        // свой ответ, в котором узнаётся один из вариантов, считаем этим вариантом
        free.forEach((qid, ft) -> detect(questions.get(qid), norm(ft)).ifPresent(a -> answers.put(qid, a)));
        for (String qid : plan) {
            if (answers.containsKey(qid) || free.containsKey(qid)) continue;
            detect(questions.get(qid), t).ifPresent(a -> { answers.put(qid, a); fromText.add(qid); });
        }
        List<Fact> facts = new ArrayList<>();
        for (String qid : plan) {
            Question q = questions.get(qid);
            if (free.containsKey(qid)) facts.add(new Fact(kg ? q.textKg() : q.text(), free.get(qid), false));
            else if (answers.containsKey(qid)) {
                Option o = option(qid, answers.get(qid));
                facts.add(new Fact(kg ? q.textKg() : q.text(), kg ? o.labelKg() : o.label(), fromText.contains(qid)));
            }
        }

        List<String> flags = new ArrayList<>();
        tr.redFlags().forEach(f -> flags.add(f.message()));
        answers.forEach((qid, oid) -> {
            Option o = option(qid, oid);
            if (o.flag() != null) flags.add(kg ? o.flagKg() : o.flag());
        });

        int asked = (int) plan.stream().filter(q -> answers.containsKey(q) || free.containsKey(q)).count();
        if (flags.isEmpty()) {
            for (String qid : plan) {
                if (answers.containsKey(qid) || free.containsKey(qid)) continue;
                Question q = questions.get(qid);
                List<OptionView> opts = q.options().stream().map(o -> new OptionView(o.id(), kg ? o.labelKg() : o.label())).toList();
                return new Step("question", new QuestionView(q.id(), kg ? q.textKg() : q.text(), opts), asked, plan.size(), facts, null);
            }
        }
        // другие жалобы из того же сообщения («болит спина и голова») предлагаем разобрать отдельно
        String c = norm(complaint);
        List<OptionView> also = groups.stream().filter(x -> !x.id().equals(g.id()) && x.keywords() != null && GROUP_LABELS.containsKey(x.id())
                && pattern(x.keywords()).matcher(c).find()).map(x -> new OptionView(x.id(), GROUP_LABELS.get(x.id())[kg ? 1 : 0])).toList();
        return new Step("result", null, asked, plan.size(), facts, outcome(text, t, tr, answers, flags, kg, also));
    }

    private Outcome outcome(String text, String t, TriageService.Result tr, Map<String, String> answers, List<String> flags, boolean kg,
                            List<OptionView> also) {
        String sex = tr.sex();
        boolean child = tr.child();
        Set<String> top3 = new HashSet<>();
        tr.top3().forEach(c -> top3.add(c.specialty().id()));

        Map<Condition, Double> scored = new LinkedHashMap<>();
        for (Condition c : conditions) {
            if (c.specialty().equals("gynecologist") && "m".equals(sex)) continue;
            if (c.id().equals("prostate") && "f".equals(sex)) continue;
            if (c.specialty().equals("pediatrician") && !child) continue;
            double s = 0;
            boolean specific = false;
            for (Map.Entry<String, List<String>> e : c.answers().entrySet()) {
                String a = answers.get(e.getKey());
                if (a == null) continue;
                boolean hit = e.getValue().contains(a);
                if (hit && !GENERIC.contains(e.getKey())) specific = true;
                s += hit ? 2.0 : -1.0;
            }
            if (c.keywords() != null && pattern(c.keywords()).matcher(t).find()) { s += 1.5; specific = true; }
            if (!specific) continue;
            if (c.specialty().equals(tr.top3().get(0).specialty().id())) s += 1.0;
            else if (top3.contains(c.specialty())) s += 0.5;
            if (s >= MIN_SCORE) scored.put(c, s);
        }
        List<Map.Entry<Condition, Double>> best = scored.entrySet().stream()
                .sorted(Map.Entry.<Condition, Double>comparingByValue().reversed()).limit(3).toList();
        double sum = best.stream().mapToDouble(Map.Entry::getValue).sum();

        String urgency = tr.urgency();
        for (Map.Entry<String, String> a : answers.entrySet()) {
            Option o = option(a.getKey(), a.getValue());
            if (o.urgency() != null) urgency = max(urgency, o.urgency());
        }
        if (!best.isEmpty()) urgency = max(urgency, best.get(0).getKey().urgency());
        if (!flags.isEmpty()) urgency = "EMERGENCY";

        Specialty spec = best.isEmpty() ? tr.specialty() : data.specialty(best.get(0).getKey().specialty());
        if (child && !spec.id().equals("dentist")) spec = data.specialty("pediatrician");

        // Врач не нужен, только если самое вероятное состояние лечится дома и нет ничего настораживающего.
        Integer days = best.isEmpty() ? null : best.get(0).getKey().selfCare();
        boolean doctorNeeded = !selfCareAllowed(days, urgency, flags, child, answers);

        List<ConditionView> views = new ArrayList<>();
        for (Map.Entry<Condition, Double> e : best) {
            Condition c = e.getKey();
            Map<String, String> txt = kg ? c.kg() : c.ru();
            List<MedView> meds = new ArrayList<>();
            // Таблетки предлагаем, только когда можно лечиться дома: иначе лечение подбирает врач.
            if (!doctorNeeded && c.meds() != null) for (Med m : c.meds()) meds.add(med(m.q(), kg ? m.noteKg() : m.note()));
            views.add(new ConditionView(c.id(), txt.get("name"), (int) Math.round(e.getValue() / sum * 100), txt.get("about"),
                    txt.get("serious"), txt.get("home"), txt.get("treat"), txt.get("doctor"), data.specialty(c.specialty()), c.urgency(), meds));
        }
        Urgency u = Urgency.valueOf(urgency);
        String id = models.logReferral(text, spec.id(), tr.confidence());
        return new Outcome(spec, urgency, u.label(kg), u.advice(kg), urgency.equals("EMERGENCY"), flags, views,
                tr.top3(), id, tr.modelVersion(), also, doctorNeeded, doctorNeeded ? null : days);
    }

    /**
     * Можно ли обойтись без врача: состояние из списка «лечится дома» (selfCare), срочность не выше «1–3 дня»,
     * нет опасных признаков, не ребёнок, боль терпимая и длится меньше 2 недель.
     */
    public static boolean selfCareAllowed(Integer days, String urgency, List<String> flags, boolean child, Map<String, String> answers) {
        if (days == null || child || !flags.isEmpty()) return false;
        if (!urgency.equals("ROUTINE") && !urgency.equals("SOON")) return false;
        if ("severe".equals(answers.get("severity"))) return false;
        return !"long".equals(answers.get("duration"));
    }

    /** Препарат из каталога по запросу; если в каталоге нет — просто название без цены. */
    public MedView med(String q, String note) {
        // Детские формы (суспензия) показываем только в детских записях, где в запросе указана дозировка.
        boolean childForm = q.matches(".*\\d.*");
        Optional<DrugService.Drug> d = find(q, childForm);
        return d.map(x -> new MedView(x.id(), x.name(), x.minPrice(), x.image(), note))
                .orElseGet(() -> new MedView(null, Character.toUpperCase(q.charAt(0)) + q.substring(1), null, null, note));
    }

    private Optional<DrugService.Drug> find(String q, boolean childForm) {
        return drugs.search(q).stream().map(x -> (DrugService.Drug) x.get("drug"))
                .filter(x -> childForm || !x.name().toLowerCase(Locale.ROOT).matches(".*(суспензия|125 мг).*")).findFirst();
    }

    /** Препараты каталога списком: модель выбирает лекарства из того, что реально продаётся. */
    public String catalogSummary() {
        return drugs.search("").stream().map(x -> (DrugService.Drug) x.get("drug"))
                .map(x -> x.name() + (x.inn() == null || x.inn().isBlank() ? "" : " (" + x.inn() + ")")).distinct()
                .reduce((a, b) -> a + "; " + b).orElse("");
    }

    /** Справочник состояний одной строкой на каждое: для подсказки языковой модели. */
    public String kbSummary() {
        StringBuilder sb = new StringBuilder();
        for (Condition c : conditions) sb.append("- ").append(c.ru().get("name")).append(" → ").append(c.specialty())
                .append(", срочность ").append(c.urgency()).append('\n');
        return sb.toString();
    }

    private static String max(String a, String b) {
        return ORDER.indexOf(b) > ORDER.indexOf(a) ? b : a;
    }
}
