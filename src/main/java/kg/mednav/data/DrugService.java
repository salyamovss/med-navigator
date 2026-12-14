package kg.mednav.data;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.core.io.ClassPathResource;
import org.springframework.stereotype.Service;

import java.io.IOException;
import java.io.InputStream;
import java.util.*;

/**
 * Раздел «Лекарства»: поиск препарата, который назначил врач, с ценами в аптеках Бишкека.
 * Источники:
 *  - data/drugs.json: снимок агрегатора цен apteki.kg (robots.txt разрешает обход), см. поле source;
 *  - data/neman_prices.csv: цены сети «Неман», которые команда вносит вручную
 *    (neman.kg запрещает автоматический сбор, поэтому не парсим).
 * Сервис не подбирает лекарства по симптомам.
 */
@Service
public class DrugService {
    public record Offer(String pharmacy, String address, Double price, String buyUrl, String buyLabel) {}

    public record Drug(String id, String name, String inn, String form, String category, String group, String image,
                       Double minPrice, Double maxPrice, int pharmacies, String url, List<Offer> offers, String source) {}

    public record NemanPrice(String name, double price, String url) {}

    private final List<Drug> drugs = new ArrayList<>();
    private final List<NemanPrice> neman = new ArrayList<>();
    private final Map<String, Object> meta = new LinkedHashMap<>();

    public DrugService(ObjectMapper mapper) {
        try (InputStream in = new ClassPathResource("data/drugs.json").getInputStream()) {
            JsonNode root = mapper.readTree(in);
            meta.put("source", root.path("source").asText());
            meta.put("sourceUrl", root.path("sourceUrl").asText());
            meta.put("collectedAt", root.path("collectedAt").asText());
            List<String> groups = new ArrayList<>();
            root.path("groups").forEach(g -> groups.add(g.asText()));
            meta.put("groups", groups);
            List<String> groupsKg = new ArrayList<>();
            root.path("groupsKg").forEach(g -> groupsKg.add(g.asText()));
            meta.put("groupsKg", groupsKg);
            for (JsonNode d : root.path("items")) {
                List<Offer> offers = new ArrayList<>();
                for (JsonNode o : d.path("offers")) {
                    offers.add(new Offer(o.path("pharmacy").asText(), o.path("address").asText(),
                            o.hasNonNull("price") ? o.get("price").asDouble() : null,
                            o.hasNonNull("buyUrl") ? o.get("buyUrl").asText() : null,
                            o.hasNonNull("buyLabel") ? o.get("buyLabel").asText() : null));
                }
                String note = d.path("note").asText("");
                String[] parts = note.split("·");
                drugs.add(new Drug(d.path("slug").asText(), d.path("name").asText(), parts[0].strip(), parts.length > 1 ? parts[1].strip() : "",
                        d.hasNonNull("category") ? d.get("category").asText() : null,
                        d.path("group").asText("Другое"),
                        d.hasNonNull("image") ? d.get("image").asText() : null,
                        d.hasNonNull("minPrice") ? d.get("minPrice").asDouble() : null,
                        d.hasNonNull("maxPrice") ? d.get("maxPrice").asDouble() : null,
                        d.path("pharmacies").asInt(), d.path("url").asText(), offers, "apteki.kg"));
            }
        } catch (IOException e) {
            meta.put("error", "Нет снимка цен: " + e.getMessage());
        }
        loadNeman();
        meta.put("count", drugs.size());
        meta.put("nemanCount", neman.size());
    }

    private void loadNeman() {
        try {
            String[] lines = DataStore.readText("data/neman_prices.csv").split("\\r?\\n");
            for (int i = 1; i < lines.length; i++) {
                String line = lines[i].strip();
                if (line.isEmpty() || line.startsWith("#")) continue;
                String[] c = line.split(";", -1);
                if (c.length < 2 || c[1].isBlank()) continue;
                neman.add(new NemanPrice(c[0].strip(), Double.parseDouble(c[1].strip().replace(',', '.')),
                        c.length > 2 && c[2].strip().startsWith("https://") ? c[2].strip() : null));
            }
        } catch (RuntimeException ignored) {
            // файл не заполнен: показываем только ссылку на сайт
        }
    }

    private static String norm(String s) {
        return s == null ? "" : s.toLowerCase(Locale.ROOT).replace('ё', 'е').replaceAll("[^\\p{L}\\d ]+", " ").replaceAll("\\s+", " ").strip();
    }

    private Map<String, Object> view(Drug d) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("drug", d);
        String inn = norm(d.inn());
        m.put("neman", neman.stream().filter(n -> {
            String nn = norm(n.name());
            return !inn.isEmpty() && (nn.contains(inn) || norm(d.name()).contains(nn));
        }).findFirst().orElse(null));
        return m;
    }

    /** Каталог: пустой запрос = все препараты (самые распространённые первыми), group сужает раздел. */
    public List<Map<String, Object>> search(String q, String group) {
        String nq = norm(q);
        List<Map<String, Object>> out = new ArrayList<>();
        for (Drug d : drugs) {
            if (group != null && !group.isBlank() && !group.equals(d.group())) continue;
            String hay = norm(d.name() + " " + d.inn() + " " + d.form());
            if (!nq.isEmpty() && !Arrays.stream(nq.split(" ")).allMatch(hay::contains)) continue;
            out.add(view(d));
        }
        out.sort(Comparator.comparingInt((Map<String, Object> m) -> -((Drug) m.get("drug")).pharmacies()));
        return out;
    }

    public List<Map<String, Object>> search(String q) {
        return search(q, null);
    }

    /**
     * Поиск по тексту с фото упаковки или рецепта (OCR в браузере).
     * Нечёткое сравнение слов: OCR путает буквы, а в рецептах МНН пишут латиницей (Omeprazoli, Amoxicillini).
     */
    public Map<String, Object> fromText(String text) {
        String t = norm(text);
        List<String> words = Arrays.stream(t.split(" ")).filter(w -> w.length() >= 5).map(DrugService::lat2cyr).toList();
        Map<Drug, Integer> score = new LinkedHashMap<>();
        Set<String> matched = new LinkedHashSet<>();
        for (Drug d : drugs) {
            List<String> keys = new ArrayList<>();
            for (String k : norm(d.inn()).split(" ")) if (k.length() >= 5) keys.add(k);
            String brand = norm(d.name()).split(" ")[0];
            if (brand.length() >= 5) keys.add(brand);
            int best = 0;
            for (String k : keys) for (String w : words) {
                if (close(w, k)) { best = Math.max(best, k.length()); matched.add(k); }
            }
            if (best > 0) score.put(d, best);
        }
        List<Map<String, Object>> found = score.entrySet().stream()
                .sorted(Comparator.comparingInt((Map.Entry<Drug, Integer> e) -> -e.getValue())
                        .thenComparingInt(e -> -e.getKey().pharmacies()))
                .limit(12).map(e -> view(e.getKey())).toList();
        return Map.of("matched", new ArrayList<>(matched), "items", found);
    }

    /** Слово OCR похоже на ключ: общий префикс и не больше 1–2 правок на длину ключа. */
    static boolean close(String w, String k) {
        int n = Math.min(w.length(), k.length() + 2);
        String a = w.substring(0, n);
        if (a.startsWith(k)) return true;
        if (Math.abs(a.length() - k.length()) > 3 || a.charAt(0) != k.charAt(0)) return false;
        int d = lev(a.substring(0, Math.min(a.length(), k.length())), k);
        return d <= (k.length() >= 8 ? 2 : 1);
    }

    static int lev(String a, String b) {
        int[] prev = new int[b.length() + 1], cur = new int[b.length() + 1];
        for (int j = 0; j <= b.length(); j++) prev[j] = j;
        for (int i = 1; i <= a.length(); i++) {
            cur[0] = i;
            for (int j = 1; j <= b.length(); j++)
                cur[j] = Math.min(Math.min(cur[j - 1] + 1, prev[j] + 1), prev[j - 1] + (a.charAt(i - 1) == b.charAt(j - 1) ? 0 : 1));
            int[] t = prev; prev = cur; cur = t;
        }
        return prev[b.length()];
    }

    private static final String[][] LAT = {{"sch", "щ"}, {"ch", "ч"}, {"sh", "ш"}, {"zh", "ж"}, {"ph", "ф"}, {"th", "т"},
            {"x", "кс"}, {"ck", "к"}, {"qu", "кв"}, {"ae", "е"}, {"oe", "е"}, {"yo", "е"}, {"ya", "я"}, {"yu", "ю"},
            {"a", "а"}, {"b", "б"}, {"c", "ц"}, {"d", "д"}, {"e", "е"}, {"f", "ф"}, {"g", "г"}, {"h", "х"}, {"i", "и"},
            {"j", "й"}, {"k", "к"}, {"l", "л"}, {"m", "м"}, {"n", "н"}, {"o", "о"}, {"p", "п"}, {"q", "к"}, {"r", "р"},
            {"s", "с"}, {"t", "т"}, {"u", "у"}, {"v", "в"}, {"w", "в"}, {"y", "и"}, {"z", "з"}};

    /** Латиница рецепта → кириллица: amoxicillini → амоксициллини, omeprazoli → омепразоли. */
    static String lat2cyr(String w) {
        if (!w.matches(".*[a-z].*")) return w;
        String s = w.replaceAll("ci", "ци").replaceAll("ce", "це").replaceAll("c(?=[aoukl])", "к");
        StringBuilder out = new StringBuilder();
        outer:
        for (int i = 0; i < s.length(); ) {
            for (String[] p : LAT) if (s.startsWith(p[0], i)) { out.append(p[1]); i += p[0].length(); continue outer; }
            out.append(s.charAt(i++));
        }
        return out.toString();
    }

    public Optional<Drug> drug(String id) {
        return drugs.stream().filter(d -> d.id().equals(id)).findFirst();
    }

    public List<Drug> all() {
        return drugs;
    }

    public Map<String, Object> meta() {
        return meta;
    }

    public List<String> popular() {
        return drugs.stream().sorted(Comparator.comparingInt(Drug::pharmacies).reversed())
                .map(d -> d.inn().replaceAll("\\s*\\(.*\\)", "")).filter(s -> !s.isBlank() && s.length() <= 18).distinct().limit(8).toList();
    }
}
