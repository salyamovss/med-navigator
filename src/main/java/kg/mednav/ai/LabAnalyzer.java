package kg.mednav.ai;

import kg.mednav.data.DataStore;
import kg.mednav.model.LabNorm;
import kg.mednav.model.Specialty;
import org.springframework.stereotype.Service;

import java.util.*;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Сценарий «Есть анализы». На вход текст бланка (после OCR в браузере или вставленный руками).
 * 1) находим показатель по названию/сокращению (рус/англ), 2) берём значение и, если есть, референс с бланка,
 * 3) сравниваем с нормой, 4) объясняем простыми словами, 5) взвешенно выбираем врача.
 */
@Service
public class LabAnalyzer {
    private static final Pattern NUMBER = Pattern.compile("(?<![\\d.,])(\\d+(?:[.,]\\d+)?)");
    private static final Pattern RANGE = Pattern.compile("(\\d+(?:[.,]\\d+)?)\\s*[-–—]\\s*(\\d+(?:[.,]\\d+)?)");
    private static final Pattern UPPER = Pattern.compile("(?:до|<|≤|менее)\\s*(\\d+(?:[.,]\\d+)?)");

    private final DataStore data;
    private final List<Map.Entry<Pattern, LabNorm>> aliasPatterns = new ArrayList<>();

    public LabAnalyzer(DataStore data) {
        this.data = data;
        for (LabNorm n : data.labNorms()) {
            for (String a : n.aliases()) {
                aliasPatterns.add(Map.entry(Pattern.compile("(?<!\\p{L})" + Pattern.quote(a) + "(?!\\p{L})",
                        Pattern.CASE_INSENSITIVE | Pattern.UNICODE_CASE), n));
            }
        }
    }

    public record Item(String id, String name, double value, String unit, double low, double high,
                       boolean refFromBlank, String status, int deviationPct, String explanation, String doctor) {}

    public record Result(List<Item> items, Specialty recommended, List<Specialty> also, List<String> reasons,
                         String urgency, String urgencyLabel, String urgencyAdvice, List<String> unrecognized) {}

    private static double num(String s) {
        return Double.parseDouble(s.replace(',', '.'));
    }

    public Result parse(String text) {
        return parse(text, false);
    }

    public Result parse(String text, boolean kg) {
        Map<String, Item> items = new LinkedHashMap<>();
        List<String> unrecognized = new ArrayList<>();
        for (String raw : text.split("\\r?\\n")) {
            String line = raw.replace('ё', 'е').strip();
            if (line.isEmpty() || line.startsWith("#")) continue;
            LabNorm norm = null;
            int bestStart = Integer.MAX_VALUE, bestEnd = 0;
            for (var ap : aliasPatterns) {
                Matcher m = ap.getKey().matcher(line);
                if (m.find() && (m.start() < bestStart || (m.start() == bestStart && m.end() > bestEnd))) {
                    norm = ap.getValue();
                    bestStart = m.start();
                    bestEnd = m.end();
                }
            }
            if (norm == null) {
                if (NUMBER.matcher(line).find() && line.length() < 80) unrecognized.add(line);
                continue;
            }
            if (items.containsKey(norm.id())) continue;
            // Скобки после названия, например «Витамин D (25-OH)» или «(HGB)», не значение.
            String rest = line.substring(bestEnd).replaceFirst("^\\s*\\([^)]*\\)", " ");
            Matcher nm = NUMBER.matcher(rest);
            if (!nm.find()) continue;
            double value = num(nm.group(1));
            String after = rest.substring(nm.end());
            double low = norm.low(), high = norm.high();
            boolean fromBlank = false;
            Matcher rm = RANGE.matcher(after);
            Matcher um = UPPER.matcher(after);
            if (rm.find()) {
                double a = num(rm.group(1)), b = num(rm.group(2));
                if (a < b && b < norm.high() * 3 && b > norm.high() / 3) { low = a; high = b; fromBlank = true; }
            } else if (um.find()) {
                double b = num(um.group(1));
                if (b < norm.high() * 3 && b > norm.high() / 3) { low = 0; high = b; fromBlank = true; }
            }
            items.put(norm.id(), evaluate(norm, value, low, high, fromBlank, kg));
        }
        return recommend(new ArrayList<>(items.values()), unrecognized, kg);
    }

    private Item evaluate(LabNorm n, double value, double low, double high, boolean fromBlank, boolean kg) {
        String status = value < low ? "LOW" : value > high ? "HIGH" : "NORMAL";
        int dev = 0;
        String text = kg ? "Нормада." : "В норме.";
        String doctor = null;
        if (status.equals("LOW")) {
            dev = (int) Math.round((low - value) / Math.max(low, 1e-9) * 100);
            String t = kg ? n.lowTextKg() : n.lowText();
            text = t == null || t.isBlank() ? (kg ? "Нормадан төмөн." : "Ниже нормы.") : t;
            if (n.lowWeight() > 0) doctor = n.lowDoctor();
        } else if (status.equals("HIGH")) {
            dev = (int) Math.round((value - high) / Math.max(high, 1e-9) * 100);
            String t = kg ? n.highTextKg() : n.highText();
            text = t == null || t.isBlank() ? (kg ? "Нормадан жогору." : "Выше нормы.") : t;
            if (n.highWeight() > 0) doctor = n.highDoctor();
        }
        return new Item(n.id(), kg ? n.nameKg() : n.name(), value, n.unit(), low, high, fromBlank, status, dev, text, doctor);
    }

    private Result recommend(List<Item> items, List<String> unrecognized, boolean kg) {
        Map<String, Double> score = new HashMap<>();
        Map<String, List<String>> why = new HashMap<>();
        int maxDev = 0;
        Map<String, LabNorm> byId = new HashMap<>();
        data.labNorms().forEach(n -> byId.put(n.id(), n));
        for (Item i : items) {
            if (i.doctor() == null) continue;
            LabNorm n = byId.get(i.id());
            int w = i.status().equals("LOW") ? n.lowWeight() : n.highWeight();
            // Чем сильнее отклонение, тем больше вес (до ×2).
            double s = w * (1 + Math.min(i.deviationPct(), 100) / 100.0);
            score.merge(i.doctor(), s, Double::sum);
            why.computeIfAbsent(i.doctor(), k -> new ArrayList<>())
               .add(i.name() + (kg ? (i.status().equals("LOW") ? " төмөн" : " жогору")
                       : (i.status().equals("LOW") ? " понижен" : " повышен")));
            maxDev = Math.max(maxDev, i.deviationPct());
        }
        List<String> ranked = score.entrySet().stream()
                .sorted(Map.Entry.<String, Double>comparingByValue().reversed()).map(Map.Entry::getKey).toList();
        Specialty rec = data.specialty(ranked.isEmpty() ? "therapist" : ranked.get(0));
        List<Specialty> also = ranked.stream().skip(1).limit(2).map(data::specialty).toList();
        List<String> reasons = ranked.isEmpty() ? List.of(kg ? "Таанылган көрсөткүчтөрдүн баары нормада" : "Все распознанные показатели в норме")
                : why.get(ranked.get(0));
        Urgency u = ranked.isEmpty() ? Urgency.ROUTINE : maxDev >= 60 ? Urgency.SOON : Urgency.ROUTINE;
        return new Result(items, rec, also, reasons, u.name(), u.label(kg), u.advice(kg), unrecognized);
    }
}
