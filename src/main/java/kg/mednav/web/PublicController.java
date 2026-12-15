package kg.mednav.web;

import kg.mednav.ai.ChatService;
import kg.mednav.ai.LabAnalyzer;
import kg.mednav.ai.ReviewSummarizer;
import kg.mednav.ai.TriageService;
import kg.mednav.ai.llm.AgentService;
import kg.mednav.data.ClinicService;
import kg.mednav.data.DataStore;
import kg.mednav.data.DrugService;
import kg.mednav.data.PharmacyService;
import kg.mednav.model.Clinic;
import kg.mednav.model.Specialty;
import org.springframework.web.bind.annotation.*;

import java.util.*;

/** Открытая часть: подбор врача, анализы, клиники, лекарства. Без входа. Параметр lang=kg переводит ответы. */
@RestController
@RequestMapping("/api")
public class PublicController {
    private final DataStore data;
    private final TriageService triage;
    private final LabAnalyzer labs;
    private final ClinicService clinics;
    private final DrugService drugs;
    private final PharmacyService pharmacies;
    private final ChatService chat;
    private final AgentService agent;

    public PublicController(DataStore data, TriageService triage, LabAnalyzer labs, ClinicService clinics,
                            DrugService drugs, PharmacyService pharmacies, ChatService chat,
                            AgentService agent) {
        this.chat = chat;
        this.agent = agent;
        this.data = data;
        this.triage = triage;
        this.labs = labs;
        this.clinics = clinics;
        this.drugs = drugs;
        this.pharmacies = pharmacies;
    }

    public record TextRequest(String text) {}

    static boolean kg(String lang) {
        return "kg".equalsIgnoreCase(lang) || "ky".equalsIgnoreCase(lang);
    }

    @GetMapping("/specialties")
    public List<Specialty> specialties() {
        return data.specialties();
    }

    @PostMapping("/triage")
    public TriageService.Result triage(@RequestBody TextRequest req, @RequestParam(required = false) String lang) {
        if (req.text() == null || req.text().isBlank())
            throw new IllegalArgumentException(kg(lang) ? "Эмне тынчсыздандырып жатканын жазыңыз" : "Опишите, что беспокоит");
        if (req.text().length() > 1000) throw new IllegalArgumentException("Слишком длинный текст");
        return triage.triage(req.text().strip(), kg(lang));
    }

    public record ChatRequest(String text, Map<String, String> answers) {}

    /** Диалог: жалоба и ответы на уже заданные вопросы → следующий вопрос или итог. */
    @PostMapping("/chat")
    public ChatService.Step chat(@RequestBody ChatRequest req, @RequestParam(required = false) String lang) {
        if (req.text() == null || req.text().isBlank())
            throw new IllegalArgumentException(kg(lang) ? "Эмне тынчсыздандырып жатканын жазыңыз" : "Опишите, что беспокоит");
        if (req.text().length() > 1000) throw new IllegalArgumentException("Слишком длинный текст");
        return chat.step(req.text().strip(), req.answers(), kg(lang));
    }

    public record AgentRequest(List<AgentService.Turn> messages) {}

    /** AI-агент: весь диалог приходит от браузера, в ответ — следующая реплика или итог. */
    @PostMapping("/agent")
    public AgentService.Reply agent(@RequestBody AgentRequest req, @RequestParam(required = false) String lang) {
        if (req.messages() == null || req.messages().isEmpty() || req.messages().stream().noneMatch(m -> "user".equals(m.role())))
            throw new IllegalArgumentException(kg(lang) ? "Эмне тынчсыздандырып жатканын жазыңыз" : "Опишите, что беспокоит");
        if (req.messages().size() > 24 || req.messages().stream().anyMatch(m -> m.text() == null || m.text().length() > 2000))
            throw new IllegalArgumentException("Слишком длинный диалог");
        return agent.step(req.messages(), kg(lang));
    }

    @GetMapping("/agent/status")
    public Map<String, Object> agentStatus() {
        return agent.status();
    }

    @PostMapping("/labs/parse")
    public LabAnalyzer.Result parseLabs(@RequestBody TextRequest req, @RequestParam(required = false) String lang) {
        if (req.text() == null || req.text().isBlank()) throw new IllegalArgumentException(kg(lang) ? "Бланк бош" : "Пустой бланк");
        return labs.parse(req.text(), kg(lang));
    }

    @GetMapping("/labs/samples")
    public List<Map<String, String>> labSamples() {
        return List.of(
            Map.of("id", "blank1", "title", "Общий анализ + глюкоза + ферритин", "titleKg", "Жалпы анализ + глюкоза + ферритин", "text", DataStore.readText("datasets/lab_blanks/blank1.txt")),
            Map.of("id", "blank2", "title", "Биохимия: печень, холестерин", "titleKg", "Биохимия: боор, холестерин", "text", DataStore.readText("datasets/lab_blanks/blank2.txt")),
            Map.of("id", "blank3", "title", "Анемия и воспаление", "titleKg", "Аз кандуулук жана сезгенүү", "text", DataStore.readText("datasets/lab_blanks/blank3.txt")));
    }

    @GetMapping("/places")
    public List<Map<String, Object>> places() {
        return clinics.places();
    }

    @GetMapping("/clinics")
    public List<ClinicService.Card> clinics(@RequestParam(required = false) String specialty,
                                            @RequestParam(required = false) String type,
                                            @RequestParam(required = false) String region,
                                            @RequestParam(required = false) String city,
                                            @RequestParam(required = false) String district,
                                            @RequestParam(required = false) Integer maxPrice,
                                            @RequestParam(required = false) Double lat,
                                            @RequestParam(required = false) Double lon,
                                            @RequestParam(required = false) String sort,
                                            @RequestParam(required = false) String lang) {
        return clinics.search(new ClinicService.Query(specialty, type, region, city, district, maxPrice, lat, lon, sort, kg(lang)));
    }

    @GetMapping("/clinics/{id}")
    public Map<String, Object> clinic(@PathVariable int id, @RequestParam(required = false) String specialty,
                                      @RequestParam(required = false) String lang) {
        Clinic c = data.clinic(id).orElseThrow(() -> new NoSuchElementException("Клиника не найдена"));
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("clinic", c);
        out.put("card", clinics.card(c, specialty == null ? null : c.service(specialty), 0, kg(lang)));
        out.put("summary", ReviewSummarizer.summarize(c, kg(lang)));
        return out;
    }

    @GetMapping("/clinics/{id}/slots")
    public List<ClinicService.Day> slots(@PathVariable int id, @RequestParam String specialty) {
        return clinics.slots(id, specialty);
    }

    // ---- Лекарства ----

    @GetMapping("/drugs")
    public List<Map<String, Object>> drugs(@RequestParam(defaultValue = "") String q,
                                           @RequestParam(required = false) String group) {
        return drugs.search(q, group);
    }

    /** Текст с фото упаковки или рецепта (распознан в браузере) → препараты из каталога. */
    @PostMapping("/drugs/from-text")
    public Map<String, Object> drugsFromText(@RequestBody TextRequest r) {
        return drugs.fromText(r.text() == null ? "" : r.text());
    }

    @GetMapping("/drugs/meta")
    public Map<String, Object> drugsMeta() {
        return drugs.meta();
    }

    @GetMapping("/pharmacies")
    public List<PharmacyService.Pharmacy> pharmacies() {
        return pharmacies.all();
    }

    public record QuoteRequest(List<PharmacyService.CartLine> items, String city, Double lat, Double lon) {}

    /** Аптеки под корзину: оценка суммы и сколько цен известно точно. */
    @PostMapping("/pharmacies/quotes")
    public List<PharmacyService.Quote> quotes(@RequestBody QuoteRequest r) {
        if (r.items() == null || r.items().isEmpty()) return List.of();
        return pharmacies.quotes(r.items(), r.city(), r.lat(), r.lon());
    }
}
