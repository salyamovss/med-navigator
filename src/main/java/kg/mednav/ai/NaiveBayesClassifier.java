package kg.mednav.ai;

import kg.mednav.model.Example;

import java.util.*;

/**
 * Мультиномиальный наивный байесовский классификатор «жалоба → специальность».
 * Обучается за миллисекунды, поэтому его можно переобучать на отметках врачей прямо на сервере.
 */
public class NaiveBayesClassifier {
    private static final double ALPHA = 0.3;
    private static final double TEMPERATURE = 2.5;
    private static final Set<String> STOP = Set.of("болит", "боль", "ооруйт", "жатат", "уже", "каждый", "день",
            "меня", "мени", "очень", "сильно", "давно", "дня", "дней", "неделю", "месяц", "часто", "все", "время", "хочу", "третий", "лет", "год", "мне", "мужчина", "женщина", "куда", "идти", "делать",
            "после", "потом", "перед", "когда", "тогда", "почему", "понятно", "непонятно", "было", "была", "были", "будет",
            "этот", "этого", "того", "тоже", "также", "только", "просто", "немного", "чуть", "сейчас", "сегодня", "вчера",
            "утром", "вечером", "ночью", "себя", "свой", "своей", "который", "которая", "какой", "какая", "можно", "нужно",
            "надо", "есть", "нету", "стало", "стал", "стала", "начал", "начала", "началось", "иногда", "постоянно", "легко",
            "кажется", "наверное", "может", "менен", "жана", "бирок", "кийин", "дагы", "азыр", "бүгүн", "кечээ");

    private final Map<String, Map<String, Integer>> counts = new HashMap<>();
    private final Map<String, Integer> totals = new HashMap<>();
    private final Map<String, Integer> docs = new HashMap<>();
    private final Set<String> vocab = new HashSet<>();
    private int nDocs;

    public static NaiveBayesClassifier train(Collection<Example> examples) {
        NaiveBayesClassifier m = new NaiveBayesClassifier();
        for (Example e : examples) {
            m.nDocs++;
            m.docs.merge(e.label(), 1, Integer::sum);
            Map<String, Integer> c = m.counts.computeIfAbsent(e.label(), k -> new HashMap<>());
            for (String f : TextFeatures.features(e.text())) {
                c.merge(f, 1, Integer::sum);
                m.totals.merge(e.label(), 1, Integer::sum);
                m.vocab.add(f);
            }
        }
        return m;
    }

    private double logLikelihood(String label, String feature) {
        int c = counts.get(label).getOrDefault(feature, 0);
        return Math.log((c + ALPHA) / (totals.get(label) + ALPHA * vocab.size()));
    }

    /** Вероятности классов, отсортированные по убыванию. */
    public List<Map.Entry<String, Double>> predict(String text) {
        List<String> feats = TextFeatures.features(text).stream().filter(vocab::contains).toList();
        Map<String, Double> logp = new HashMap<>();
        for (String label : counts.keySet()) {
            // Равномерный приор: специальность не должна выигрывать только потому, что примеров больше.
            double s = 0;
            for (String f : feats) s += logLikelihood(label, f);
            // Среднее на признак × температура: наивный Байес очень самоуверен, так вероятности честнее,
            // а порядок классов не меняется.
            logp.put(label, feats.isEmpty() ? 0 : s / feats.size() * TEMPERATURE);
        }
        double max = logp.values().stream().mapToDouble(d -> d).max().orElse(0);
        double sum = 0;
        Map<String, Double> p = new HashMap<>();
        for (var e : logp.entrySet()) {
            double v = Math.exp(e.getValue() - max);
            p.put(e.getKey(), v);
            sum += v;
        }
        final double total = sum;
        List<Map.Entry<String, Double>> out = new ArrayList<>();
        p.forEach((k, v) -> out.add(Map.entry(k, v / total)));
        out.sort(Map.Entry.<String, Double>comparingByValue().reversed());
        return out;
    }

    /** Слова жалобы, которые сильнее всего толкнули решение к этой специальности (объяснимость). */
    public List<String> explain(String text, String label, int limit) {
        if (!counts.containsKey(label)) return List.of();
        Map<String, Double> score = new LinkedHashMap<>();
        for (String w : TextFeatures.words(text)) {
            // Короткие служебные слова («не», «из», «за») ничего не объясняют человеку.
            if (w.length() < 4 || STOP.contains(w) || w.chars().allMatch(Character::isDigit)) continue;
            double own = 0, others = 0;
            List<String> feats = TextFeatures.features(w);
            for (String f : feats) {
                if (!vocab.contains(f)) continue;
                own += logLikelihood(label, f);
                double o = 0;
                for (String l : counts.keySet()) if (!l.equals(label)) o += logLikelihood(l, f);
                others += o / (counts.size() - 1);
            }
            if (own - others > 1.0) score.put(w, own - others);
        }
        return score.entrySet().stream().sorted(Map.Entry.<String, Double>comparingByValue().reversed())
                .limit(limit).map(Map.Entry::getKey).toList();
    }

    public int size() { return nDocs; }
}
