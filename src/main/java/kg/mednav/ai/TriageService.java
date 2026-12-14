package kg.mednav.ai;

import kg.mednav.data.DataStore;
import kg.mednav.model.Specialty;
import org.springframework.stereotype.Service;

import java.util.*;
import java.util.regex.Pattern;

/**
 * Сценарий «Что-то болит»: красные флаги (правила) → классификатор специальности (ML) →
 * поправка для детей (правило) → срочность (правила) → уточняющий вопрос, если модель не уверена.
 */
@Service
public class TriageService {
    public static final double CONFIDENCE_THRESHOLD = 0.5;

    private static final Pattern CHILD = Pattern.compile(
        "ребен|ребён|сын|доч|малыш|грудни|младен|балам|баланын|баламдын|кызым|уулум|детск",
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
                         boolean needsClarification, List<String> why, String modelVersion) {}

    /** Ранжирование специальностей тем же конвейером, что и в triage (для оценки на тестовом наборе). */
    public static List<String> rank(String text, NaiveBayesClassifier model) {
        List<String> labels = new ArrayList<>(model.predict(text).stream().map(Map.Entry::getKey).toList());
        if (isChild(text) && !labels.get(0).equals("dentist")) {
            labels.remove("pediatrician");
            labels.add(0, "pediatrician");
        }
        return labels;
    }

    static boolean isChild(String text) {
        return CHILD.matcher(text).find() && !NOT_CHILD.matcher(text).find();
    }

    public Result triage(String text) {
        NaiveBayesClassifier model = models.current();
        List<RedFlagRules.Flag> flags = RedFlagRules.check(text);
        Urgency urgency = Urgency.of(text, flags);
        List<Map.Entry<String, Double>> probs = model.predict(text);
        boolean child = isChild(text);

        List<Candidate> top = new ArrayList<>();
        if (child && !probs.get(0).getKey().equals("dentist")) {
            top.add(new Candidate(data.specialty("pediatrician"), Math.max(0.9, probs.get(0).getValue())));
        }
        for (var e : probs) {
            if (top.size() == 3) break;
            if (top.stream().anyMatch(c -> c.specialty().id().equals(e.getKey()))) continue;
            top.add(new Candidate(data.specialty(e.getKey()), e.getValue()));
        }
        boolean unsure = top.get(0).probability() < CONFIDENCE_THRESHOLD && !child;
        if (unsure && top.get(0).probability() < 0.35) {
            // Жалоба слишком общая: начинать с терапевта, он направит дальше.
            Candidate gp = top.stream().filter(c -> c.specialty().id().equals("therapist")).findFirst()
                    .orElse(new Candidate(data.specialty("therapist"), probs.stream()
                            .filter(e -> e.getKey().equals("therapist")).findFirst().map(Map.Entry::getValue).orElse(0.0)));
            top.remove(gp);
            top.add(0, gp);
            if (top.size() > 3) top.remove(3);
        }
        Candidate best = top.get(0);
        List<String> why = model.explain(text, probs.get(0).getKey(), 3);
        String id = models.logReferral(text, best.specialty().id(), best.probability());
        return new Result(id, text, best.specialty(), best.probability(), top, urgency.name(), urgency.label,
                urgency.advice, flags, urgency == Urgency.EMERGENCY, child, unsure && flags.isEmpty(),
                why, models.currentVersion());
    }
}
