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

    public record Drug(String name, String inn, String form, String category, Double minPrice, Double maxPrice,
                       int pharmacies, String url, List<Offer> offers, String source) {}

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
                drugs.add(new Drug(d.path("name").asText(), parts[0].strip(), parts.length > 1 ? parts[1].strip() : "",
                        d.hasNonNull("category") ? d.get("category").asText() : null,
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

    public List<Map<String, Object>> search(String q) {
        String nq = norm(q);
        if (nq.length() < 2) return List.of();
        List<Map<String, Object>> out = new ArrayList<>();
        for (Drug d : drugs) {
            String hay = norm(d.name() + " " + d.inn());
            boolean all = Arrays.stream(nq.split(" ")).allMatch(hay::contains);
            if (!all) continue;
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("drug", d);
            m.put("neman", neman.stream().filter(n -> norm(n.name()).contains(nq) || nq.contains(norm(n.name())))
                    .findFirst().orElse(null));
            out.add(m);
        }
        out.sort(Comparator.comparingInt((Map<String, Object> m) -> -((Drug) m.get("drug")).pharmacies()));
        return out.size() > 12 ? out.subList(0, 12) : out;
    }

    public Map<String, Object> meta() {
        return meta;
    }

    public List<String> popular() {
        return drugs.stream().sorted(Comparator.comparingInt(Drug::pharmacies).reversed())
                .map(d -> d.inn().replaceAll("\\s*\\(.*\\)", "")).filter(s -> !s.isBlank() && s.length() <= 18).distinct().limit(8).toList();
    }
}
