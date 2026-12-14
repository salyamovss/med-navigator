package kg.mednav.web;

import kg.mednav.ai.*;
import kg.mednav.data.ClinicService;
import kg.mednav.data.DataStore;
import kg.mednav.data.DrugService;
import kg.mednav.model.Clinic;
import kg.mednav.model.Specialty;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

import java.util.*;

@RestController
@RequestMapping("/api")
public class ApiController {
    private final DataStore data;
    private final TriageService triage;
    private final LabAnalyzer labs;
    private final ClinicService clinics;
    private final ModelRegistry models;
    private final DrugService drugs;

    public ApiController(DataStore data, TriageService triage, LabAnalyzer labs, ClinicService clinics,
                         ModelRegistry models, DrugService drugs) {
        this.data = data;
        this.triage = triage;
        this.labs = labs;
        this.clinics = clinics;
        this.models = models;
        this.drugs = drugs;
    }

    public record TextRequest(String text) {}

    public record BookingRequest(int clinicId, String specialty, String date, String time, String name, String phone) {}

    public record FeedbackRequest(String referralId, String text, String correct) {}

    @GetMapping("/specialties")
    public List<Specialty> specialties() {
        return data.specialties();
    }

    @PostMapping("/triage")
    public TriageService.Result triage(@RequestBody TextRequest req) {
        if (req.text() == null || req.text().isBlank()) throw new IllegalArgumentException("Опишите, что беспокоит");
        return triage.triage(req.text().strip());
    }

    @PostMapping("/labs/parse")
    public LabAnalyzer.Result parseLabs(@RequestBody TextRequest req) {
        if (req.text() == null || req.text().isBlank()) throw new IllegalArgumentException("Пустой бланк");
        return labs.parse(req.text());
    }

    @GetMapping("/labs/samples")
    public List<Map<String, String>> labSamples() {
        return List.of(
            Map.of("id", "blank1", "title", "Общий анализ + глюкоза + ферритин", "text", DataStore.readText("datasets/lab_blanks/blank1.txt")),
            Map.of("id", "blank2", "title", "Биохимия: печень, холестерин", "text", DataStore.readText("datasets/lab_blanks/blank2.txt")),
            Map.of("id", "blank3", "title", "Анемия и воспаление", "text", DataStore.readText("datasets/lab_blanks/blank3.txt")));
    }

    @GetMapping("/clinics")
    public List<ClinicService.Card> clinics(@RequestParam(required = false) String specialty,
                                            @RequestParam(required = false) String type,
                                            @RequestParam(required = false) String district,
                                            @RequestParam(required = false) Integer maxPrice,
                                            @RequestParam(required = false) Double lat,
                                            @RequestParam(required = false) Double lon,
                                            @RequestParam(required = false) String sort) {
        return clinics.search(new ClinicService.Query(specialty, type, district, maxPrice, lat, lon, sort));
    }

    @GetMapping("/clinics/{id}")
    public Map<String, Object> clinic(@PathVariable int id, @RequestParam(required = false) String specialty) {
        Clinic c = data.clinic(id).orElseThrow(() -> new NoSuchElementException("Клиника не найдена"));
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("clinic", c);
        out.put("card", clinics.card(c, specialty == null ? null : c.service(specialty), 0));
        out.put("summary", ReviewSummarizer.summarize(c));
        return out;
    }

    @GetMapping("/clinics/{id}/slots")
    public List<ClinicService.Day> slots(@PathVariable int id, @RequestParam String specialty) {
        return clinics.slots(id, specialty);
    }

    @PostMapping("/bookings")
    public ClinicService.Booking book(@RequestBody BookingRequest r) {
        if (r.name() == null || r.name().isBlank() || r.phone() == null || r.phone().isBlank())
            throw new IllegalArgumentException("Укажите имя и телефон");
        return clinics.book(r.clinicId(), r.specialty(), r.date(), r.time(), r.name().strip(), r.phone().strip());
    }

    // ---- Лекарства по назначению врача ----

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
        Map<String, Object> m = new LinkedHashMap<>(drugs.meta());
        m.put("popular", drugs.popular());
        return m;
    }

    // ---- Кабинет клиники ----

    public record StatusRequest(String status, String note) {}

    @GetMapping("/cabinet/{clinicId}/bookings")
    public List<ClinicService.Booking> cabinetBookings(@PathVariable int clinicId) {
        return clinics.bookings(clinicId);
    }

    @PostMapping("/bookings/{code}/status")
    public ClinicService.Booking setStatus(@PathVariable String code, @RequestBody StatusRequest r) {
        return clinics.setStatus(code, r.status(), r.note());
    }

    /** Пациент проверяет статус заявки по коду. */
    @GetMapping("/bookings/{code}")
    public Map<String, Object> bookingStatus(@PathVariable String code) {
        ClinicService.Booking b = clinics.booking(code).orElseThrow(() -> new NoSuchElementException("Заявка не найдена"));
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("code", b.code());
        out.put("clinicName", b.clinicName());
        out.put("date", b.date());
        out.put("time", b.time());
        out.put("status", b.status());
        out.put("note", b.note());
        return out;
    }

    // ---- Врач в контуре: отметки и дообучение ----

    @GetMapping("/referrals")
    public List<ModelRegistry.Referral> referrals() {
        return models.referrals();
    }

    @PostMapping("/feedback")
    public Map<String, Object> feedback(@RequestBody FeedbackRequest r) {
        if (data.specialty(r.correct()) == null) throw new IllegalArgumentException("Неизвестная специальность");
        models.addFeedback(r.referralId(), r.text(), r.correct());
        return Map.of("ok", true, "feedbackCount", models.feedbackCount());
    }

    @PostMapping("/feedback/demo-seed")
    public Map<String, Object> demoSeed() {
        int n = models.addDemoFeedback();
        return Map.of("added", n, "feedbackCount", models.feedbackCount());
    }

    @PostMapping("/model/retrain")
    public ModelRegistry.Version retrain() {
        return models.retrain();
    }

    @PostMapping("/model/reset")
    public Map<String, Object> reset() {
        models.reset();
        return Map.of("ok", true);
    }

    @GetMapping("/metrics")
    public Map<String, Object> metrics() {
        Map<String, Object> out = new LinkedHashMap<>();
        Evaluator.TriageScore t = Evaluator.triage(models.current(), models.testSet());
        out.put("modelVersion", models.currentVersion());
        out.put("feedbackCount", models.feedbackCount());
        out.put("triage", t);
        out.put("redFlags", Evaluator.redFlags());
        out.put("labs", Evaluator.labs(labs));
        out.put("versions", models.versions());
        return out;
    }

    @ExceptionHandler({IllegalArgumentException.class, IllegalStateException.class, NoSuchElementException.class})
    public ResponseEntity<Map<String, String>> badRequest(RuntimeException e) {
        HttpStatus status = e instanceof NoSuchElementException ? HttpStatus.NOT_FOUND
                : e instanceof IllegalStateException ? HttpStatus.CONFLICT : HttpStatus.BAD_REQUEST;
        return ResponseEntity.status(status).body(Map.of("error", e.getMessage()));
    }
}
