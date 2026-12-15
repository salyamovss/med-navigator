package kg.mednav.ai;

import kg.mednav.data.DataStore;
import kg.mednav.model.Specialty;
import org.springframework.stereotype.Service;

import java.util.*;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Сценарий «Что-то болит»: красные флаги (правила) → классификатор специальности (ML) →
 * поправка для детей (правило) → срочность (правила) → уточняющий вопрос, если модель не уверена.
 */
@Service
public class TriageService {
    public static final double CONFIDENCE_THRESHOLD = 0.5;

    private static final Pattern CHILD = Pattern.compile(
        "ребен|ребён|(?<!\\p{L})сын(?:у|а|ом|ишк\\S*|ок|ка|ку)?(?!\\p{L})|доч|малыш|грудни|младен|балам|баланын|баламдын|кызым|уулум|детск",
        Pattern.UNICODE_CASE | Pattern.CASE_INSENSITIVE);
    private static final Pattern NOT_CHILD = Pattern.compile("хоч\\S* ребен|хотим ребен|планир|беремен|кош бойлуу",
        Pattern.UNICODE_CASE | Pattern.CASE_INSENSITIVE);

    private final ModelRegistry models;
    private final DataStore data;

    public TriageService(ModelRegistry models, DataStore data) {
        this.models = models;
        this.data = data;
    }

    public record Candidate(Specialty specialty, double probability) {}

    public record Result(String referralId, String text, Specialty specialty, double confidence,
                         List<Candidate> top3, String urgency, String urgencyLabel, String urgencyAdvice,
                         List<RedFlagRules.Flag> redFlags, boolean emergency, boolean child,
                         boolean needsClarification, boolean generalComplaint, String sex, Integer age,
                         List<String> why, String modelVersion) {}

    /** Пол и возраст, если человек их назвал («я мужчина, мне 20 лет», «аялмын», «сыну 5 лет»). */
    public record Context(String sex, Integer age, boolean child) {}

    private static final Pattern MALE = Pattern.compile("мужчин|парень|я муж|\\bэркек", Pattern.UNICODE_CASE | Pattern.CASE_INSENSITIVE);
    private static final Pattern FEMALE = Pattern.compile("женщин|девушк|беремен|месячн|\\bаял|кыз киши", Pattern.UNICODE_CASE | Pattern.CASE_INSENSITIVE);
    private static final Pattern AGE = Pattern.compile("(?:мне|ему|ей|сыну|дочке|дочери|ребенку|ребёнку|возраст)\\D{0,3}(\\d{1,3})\\s*(?:лет|год|жаш)|(\\d{1,3})\\s*(?:лет|года?|жаш)(?!\\s*(?:назад|подряд|курю|стаж))",
            Pattern.UNICODE_CASE | Pattern.CASE_INSENSITIVE);

    static Context context(String text) {
        String sex = MALE.matcher(text).find() ? "m" : FEMALE.matcher(text).find() ? "f" : null;
        Integer age = null;
        Matcher m = AGE.matcher(text);
        if (m.find()) age = Integer.parseInt(m.group(1) != null ? m.group(1) : m.group(2));
        boolean child = age != null ? age < 18 : CHILD.matcher(text).find() && !NOT_CHILD.matcher(text).find();
        return new Context(sex, age, child);
    }

    /**
     * Опорные слова: орган или состояние, которые однозначно указывают на специалиста («зуб», «глаз», «беременна»,
     * «яичко»). Модель учится на частях слов и может не узнать редкую форму, поэтому такие слова добавляют
     * вероятность своей специальности. Остальное решает модель.
     */
    private static final Map<String, Pattern> ANCHORS = new LinkedHashMap<>();
    private static final double ANCHOR_BOOST = 0.25;

    static {
        anchor("dentist", "зуб|зубн|десн|\\bтиш|пломб|флюс");
        anchor("ophthalmologist", "глаз|зрени|\\bвиж|видеть|\\bкөз|ячмен|конъюнктив|\\bвеко|веки");
        anchor("ent", "\\bух[оау]\\b|\\bуш[иа]|\\bушах|слух|\\bкулаг|кулак|гланд|гайморит|миндалин");
        anchor("gynecologist", "беремен|месячн|этек кир|кош бойл|выкидыш|\\bматк|яичник|молочниц");
        anchor("urologist", "яичк|мошонк|простат|потенци|эрекц|\\bзаар|\\bмоч[аиуе]\\b|мочеиспуск|писать|писаю");
        anchor("dermatologist", "\\bкож[аиуе]|сыпь|прыщ|родинк|\\bтери|бородавк|лишай|экзем|псориаз|облысен|волос|\\bчач");
        anchor("psychotherapist", "тревог|депресс|паническ|\\bуйку|бессонн|уснуть|\\bкөңүл|выгоран");
        anchor("cardiologist", "\\bпульс|сердц|\\bжүрөк|жүрөгү|аритми|тахикард");
        anchor("endocrinologist", "диабет|\\bсахар|\\bкант\\b|щитовид|калкан без|инсулин");
        anchor("pulmonologist", "ковид|covid|\\bастм|мокрот|\\bөпкө|бронх|балкык");
        anchor("neurologist", "\\bвиск|мигрен|седалищ|межпозвон|\\bбаш(ым)? айлан");
    }

    private static void anchor(String id, String regex) {
        ANCHORS.put(id, Pattern.compile(regex, Pattern.UNICODE_CASE | Pattern.CASE_INSENSITIVE));
    }

    static Set<String> anchors(String text) {
        String t = text.toLowerCase().replace('ё', 'е');
        Set<String> out = new LinkedHashSet<>();
        ANCHORS.forEach((id, p) -> { if (p.matcher(t).find()) out.add(id); });
        return out;
    }

    /** Модель ранжирует специальности, правила учитывают контекст: детям педиатр, мужчинам не гинеколог. */
    public static List<Map.Entry<String, Double>> ranked(String text, NaiveBayesClassifier model) {
        Context ctx = context(text);
        List<Map.Entry<String, Double>> probs = new ArrayList<>(model.predict(text));
        Set<String> anchored = anchors(text);
        if (!anchored.isEmpty()) {
            double boost = ANCHOR_BOOST / anchored.size();
            probs.replaceAll(e -> anchored.contains(e.getKey()) ? Map.entry(e.getKey(), e.getValue() + boost) : e);
            probs.sort(Map.Entry.<String, Double>comparingByValue().reversed());
        }
        if ("m".equals(ctx.sex())) probs.removeIf(e -> e.getKey().equals("gynecologist"));
        probs.removeIf(e -> e.getKey().equals("pediatrician"));
        // После удаления классов перенормируем, чтобы проценты в интерфейсе складывались честно.
        double sum = probs.stream().mapToDouble(Map.Entry::getValue).sum();
        if (sum > 0) probs.replaceAll(e -> Map.entry(e.getKey(), e.getValue() / sum));
        if (ctx.child() && !probs.get(0).getKey().equals("dentist")) {
            // Детей сначала смотрит педиатр; узкие специалисты остаются подсказкой с долей 10%.
            probs.replaceAll(e -> Map.entry(e.getKey(), e.getValue() * 0.1));
            probs.add(0, Map.entry("pediatrician", 0.9));
        }
        return probs;
    }

    /** Для оценки на тестовом наборе: что сервис покажет первым. */
    public static List<String> rank(String text, NaiveBayesClassifier model) {
        List<Map.Entry<String, Double>> probs = ranked(text, model);
        List<String> labels = new ArrayList<>(probs.stream().map(Map.Entry::getKey).toList());
        if (probs.get(0).getValue() < GENERAL_THRESHOLD && !context(text).child()) {
            labels.remove("therapist");
            labels.add(0, "therapist");
        }
        return labels;
    }

    /** Ниже этой уверенности жалоба считается общей: начинаем с терапевта. */
    public static final double GENERAL_THRESHOLD = 0.2;

    public Result triage(String text) {
        return triage(text, false);
    }

    public Result triage(String text, boolean kg) {
        return triage(text, kg, true);
    }

    /** log=false: промежуточные шаги чата не попадают в журнал направлений для врачей. */
    public Result triage(String text, boolean kg, boolean log) {
        NaiveBayesClassifier model = models.current();
        List<RedFlagRules.Flag> flags = RedFlagRules.check(text, kg);
        Urgency urgency = Urgency.of(text, flags);
        Context ctx = context(text);
        List<Map.Entry<String, Double>> probs = ranked(text, model);

        List<Candidate> top = probs.stream().limit(3)
                .map(e -> new Candidate(data.specialty(e.getKey()), e.getValue())).toList();
        double conf = top.get(0).probability();
        boolean unsure = conf < CONFIDENCE_THRESHOLD && !ctx.child();
        boolean general = conf < GENERAL_THRESHOLD && !ctx.child();
        // Если модель не уверена ни в ком, советуем терапевта как первый шаг, а варианты модели
        // показываем отдельно в их настоящем порядке, чтобы человек мог выбрать сам.
        Specialty best = general ? data.specialty("therapist") : top.get(0).specialty();
        List<String> why = general ? List.of() : model.explain(text, top.get(0).specialty().id(), 3);
        String id = log ? models.logReferral(text, best.id(), conf) : null;
        return new Result(id, text, best, conf, top, urgency.name(), urgency.label(kg), urgency.advice(kg), flags,
                urgency == Urgency.EMERGENCY, ctx.child(), unsure && flags.isEmpty(), general, ctx.sex(), ctx.age(),
                why, models.currentVersion());
    }
}
