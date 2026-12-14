package kg.mednav.ai;

import kg.mednav.data.DataStore;
import kg.mednav.model.Example;

import java.util.*;

/** Метрики качества AI-модулей на отложенных наборах (не участвуют в обучении). */
public final class Evaluator {
    private Evaluator() {}

    public record Miss(String text, String expected, String predicted) {}

    public record TriageScore(int n, double top1, double top3, List<Miss> misses) {}

    public record RedFlagScore(int dangerous, int safe, double recall, double specificity,
                               List<String> missed, List<String> falseAlarms) {}

    public record LabScore(int expected, int correct, double accuracy, Map<String, String> perBlank) {}

    public static TriageScore triage(NaiveBayesClassifier model, List<Example> test) {
        int t1 = 0, t3 = 0;
        List<Miss> misses = new ArrayList<>();
        for (Example e : test) {
            List<String> ranked = TriageService.rank(e.text(), model);
            if (ranked.get(0).equals(e.label())) t1++;
            else misses.add(new Miss(e.text(), e.label(), ranked.get(0)));
            if (ranked.subList(0, Math.min(3, ranked.size())).contains(e.label())) t3++;
        }
        return new TriageScore(test.size(), (double) t1 / test.size(), (double) t3 / test.size(), misses);
    }

    public static RedFlagScore redFlags() {
        List<Example> set = DataStore.readExamples("datasets/redflags_test.tsv");
        int tp = 0, fn = 0, tn = 0, fp = 0;
        List<String> missed = new ArrayList<>(), falseAlarms = new ArrayList<>();
        for (Example e : set) {
            boolean danger = e.label().equals("1");
            boolean flagged = !RedFlagRules.check(e.text()).isEmpty();
            if (danger && flagged) tp++;
            else if (danger) { fn++; missed.add(e.text()); }
            else if (flagged) { fp++; falseAlarms.add(e.text()); }
            else tn++;
        }
        return new RedFlagScore(tp + fn, tn + fp, (double) tp / (tp + fn), (double) tn / (tn + fp), missed, falseAlarms);
    }

    public static LabScore labs(LabAnalyzer analyzer) {
        int expected = 0, correct = 0;
        Map<String, String> per = new LinkedHashMap<>();
        for (String blank : List.of("blank1", "blank2", "blank3")) {
            String text = DataStore.readText("datasets/lab_blanks/" + blank + ".txt");
            Map<String, Double> got = new HashMap<>();
            analyzer.parse(text).items().forEach(i -> got.put(i.id(), i.value()));
            int e = 0, c = 0;
            for (String line : DataStore.readText("datasets/lab_blanks/" + blank + ".expected").split("\n")) {
                String[] kv = line.strip().split("=");
                if (kv.length != 2) continue;
                e++;
                Double v = got.get(kv[0]);
                if (v != null && Math.abs(v - Double.parseDouble(kv[1])) < 1e-6) c++;
            }
            expected += e;
            correct += c;
            per.put(blank, c + "/" + e);
        }
        return new LabScore(expected, correct, (double) correct / expected, per);
    }
}
