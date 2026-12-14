package kg.mednav.ai;

import kg.mednav.model.Clinic;

import java.util.*;

/**
 * Аспектная сводка отзывов: делим отзывы на фразы, находим аспект (врачи, очереди, цены, персонал, чистота)
 * и тональность по словарю. Получаем «Хвалят врачей и чистоту, жалуются на очереди».
 * Дальше по плану: заменить словарь на LLM или обученную модель тональности, интерфейс тот же.
 */
public final class ReviewSummarizer {
    private ReviewSummarizer() {}

    private record Aspect(String id, String praise, String complaint, String praiseKg, String complaintKg, List<String> keys) {}

    private static final List<Aspect> ASPECTS = List.of(
        new Aspect("doctors", "врачей", "на врачей", "дарыгерлерди", "дарыгерлерге",
                List.of("врач", "доктор", "педиатр", "специалист", "назначил", "выслушал")),
        new Aspect("queue", "отсутствие очередей", "на очереди", "кезек жоктугун", "кезекке",
                List.of("очеред", "ждал", "прожда", "по записи", "быстро", "ждали")),
        new Aspect("price", "цены", "на цены", "бааларды", "бааларга", List.of("цен", "дорог", "дешев", "стоимост")),
        new Aspect("staff", "персонал", "на регистратуру", "кызматкерлерди", "каттоо бөлүмүнө",
                List.of("администратор", "регистратур", "персонал", "медсестр")),
        new Aspect("clean", "чистоту", "на тесноту и грязь", "тазалыкты", "тардыкка жана кирге",
                List.of("чисто", "грязн", "душно", "тесно", "уют", "оборудован"))
    );
    private static final List<String> NEG = List.of("торопил", "не слушал", "лишн", "прождали", "огромн", "долго",
            "дорого", "выше чем", "грубит", "не отвечает", "грязн", "душно", "тесно");
    private static final List<String> POS = List.of("внимательн", "грамотн", "подход", "выслушал", "точно по записи",
            "не было", "быстро", "пять минут", "нормальн", "недорог", "соответству", "вежлив", "доброжелат",
            "приветлив", "чисто", "уютн", "нов", "дешев", "спокойно");

    public record Summary(String text, List<String> praised, List<String> complaints, List<String> complaintIds) {}

    public static Summary summarize(Clinic clinic) {
        return summarize(clinic, false);
    }

    public static Summary summarize(Clinic clinic, boolean kg) {
        Map<String, int[]> stats = new LinkedHashMap<>(); // [pos, neg]
        for (Clinic.Review r : clinic.reviews()) {
            String text = r.text().toLowerCase().replace("недорог", "дешев").replace("не торопил", "спокойно");
            for (String phrase : text.split("[.!?]")) {
                if (phrase.isBlank()) continue;
                for (Aspect a : ASPECTS) {
                    if (a.keys().stream().noneMatch(phrase::contains)) continue;
                    int[] s = stats.computeIfAbsent(a.id(), k -> new int[2]);
                    if (NEG.stream().anyMatch(phrase::contains)) s[1]++;
                    else if (POS.stream().anyMatch(phrase::contains)) s[0]++;
                    break;
                }
            }
        }
        List<String> praised = new ArrayList<>(), complaints = new ArrayList<>(), complaintIds = new ArrayList<>();
        for (Aspect a : ASPECTS) {
            int[] s = stats.get(a.id());
            if (s == null || s[0] + s[1] < 2) continue;
            double neg = (double) s[1] / (s[0] + s[1]);
            if (neg >= 0.5) {
                complaints.add(kg ? a.complaintKg() : a.complaint());
                complaintIds.add(a.id());
            } else if (neg <= 0.25) praised.add(kg ? a.praiseKg() : a.praise());
        }
        StringBuilder sb = new StringBuilder();
        if (kg) {
            if (!praised.isEmpty()) sb.append(cap(join(praised, " жана "))).append(" макташат. ");
            if (!complaints.isEmpty()) sb.append(cap(join(complaints, " жана "))).append(" нааразы.");
            if (sb.isEmpty()) sb.append("Пикирлер ар түрдүү, айкын жакшы же жаман жагы жок.");
        } else {
            if (!praised.isEmpty()) sb.append("Хвалят ").append(join(praised, " и ")).append(". ");
            if (!complaints.isEmpty()) sb.append("Жалуются ").append(join(complaints, " и ")).append(".");
            if (sb.isEmpty()) sb.append("Отзывы смешанные, явных плюсов и минусов нет.");
        }
        return new Summary(sb.toString().strip(), praised, complaints, complaintIds);
    }

    private static String cap(String s) {
        return s.isEmpty() ? s : Character.toUpperCase(s.charAt(0)) + s.substring(1);
    }

    private static String join(List<String> parts, String and) {
        if (parts.size() == 1) return parts.get(0);
        return String.join(", ", parts.subList(0, parts.size() - 1)) + and + parts.get(parts.size() - 1);
    }
}
