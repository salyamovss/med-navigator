package kg.mednav.web;

import jakarta.servlet.http.HttpServletRequest;
import kg.mednav.ai.Evaluator;
import kg.mednav.ai.LabAnalyzer;
import kg.mednav.ai.ModelRegistry;
import kg.mednav.auth.AuthService;
import kg.mednav.auth.Role;
import kg.mednav.auth.User;
import kg.mednav.data.ClinicService;
import kg.mednav.data.DataStore;
import kg.mednav.data.PharmacyService;
import org.springframework.web.bind.annotation.*;

import java.util.*;
import java.util.stream.Collectors;

/** Администратор сервиса: проверка врачей, клиник и аптек, качество AI и аналитика. */
@RestController
@RequestMapping("/api/admin")
public class AdminController {
    private final AuthService auth;
    private final ModelRegistry models;
    private final LabAnalyzer labs;
    private final ClinicService clinics;
    private final PharmacyService pharmacies;
    private final DataStore data;

    public AdminController(AuthService auth, ModelRegistry models, LabAnalyzer labs, ClinicService clinics,
                           PharmacyService pharmacies, DataStore data) {
        this.auth = auth;
        this.models = models;
        this.labs = labs;
        this.clinics = clinics;
        this.pharmacies = pharmacies;
        this.data = data;
    }

    public record StatusRequest(String status) {}

    @GetMapping("/users")
    public List<User.View> users(HttpServletRequest req) {
        auth.require(req, Role.ADMIN);
        return auth.list();
    }

    @PostMapping("/users/{id}/status")
    public User.View setStatus(HttpServletRequest req, @PathVariable String id, @RequestBody StatusRequest r) {
        auth.require(req, Role.ADMIN);
        return auth.setStatus(id, r.status());
    }

    /** Аналитика: обращения, специальности, записи и заказы. */
    @GetMapping("/stats")
    public Map<String, Object> stats(HttpServletRequest req) {
        auth.require(req, Role.ADMIN);
        Map<String, Object> out = new LinkedHashMap<>();
        List<ModelRegistry.Referral> refs = models.referrals();
        out.put("referrals", refs.size());
        out.put("labeled", refs.stream().filter(r -> r.doctorLabel() != null).count());
        out.put("agreed", refs.stream().filter(r -> r.predicted().equals(r.doctorLabel())).count());
        Map<String, Long> bySpec = refs.stream().collect(Collectors.groupingBy(ModelRegistry.Referral::predicted, Collectors.counting()));
        out.put("bySpecialty", bySpec.entrySet().stream().sorted(Map.Entry.<String, Long>comparingByValue().reversed()).limit(8)
                .map(e -> Map.of("id", e.getKey(), "name", data.specialty(e.getKey()).name(), "count", e.getValue())).toList());
        out.put("bookings", clinics.allBookings().size());
        out.put("orders", pharmacies.allOrders().size());
        out.put("users", Map.of("patients", auth.count(Role.PATIENT), "doctors", auth.count(Role.DOCTOR),
                "clinics", auth.count(Role.CLINIC), "pharmacies", auth.count(Role.PHARMACY)));
        out.put("pending", auth.list().stream().filter(u -> "PENDING".equals(u.status())).count());
        out.put("registry", Map.of("clinics", data.clinics().size(), "pharmacies", pharmacies.all().size(),
                "regions", clinics.places().size()));
        return out;
    }

    /** Качество AI на отложенных наборах: внутренняя аналитика, в публичном меню её нет. */
    @GetMapping("/metrics")
    public Map<String, Object> metrics(HttpServletRequest req) {
        auth.require(req, Role.ADMIN);
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("modelVersion", models.currentVersion());
        out.put("feedbackCount", models.feedbackCount());
        out.put("triage", Evaluator.triage(models.current(), models.testSet()));
        out.put("realistic", Evaluator.triage(models.current(), models.realisticSet()));
        out.put("fresh", Evaluator.triage(models.current(), models.freshSet()));
        out.put("redFlags", Evaluator.redFlags());
        out.put("labs", Evaluator.labs(labs));
        out.put("versions", models.versions());
        return out;
    }

    @PostMapping("/model/demo-feedback")
    public Map<String, Object> demoFeedback(HttpServletRequest req) {
        auth.require(req, Role.ADMIN);
        int n = models.addDemoFeedback();
        return Map.of("added", n, "feedbackCount", models.feedbackCount());
    }

    @PostMapping("/model/reset")
    public Map<String, Object> reset(HttpServletRequest req) {
        auth.require(req, Role.ADMIN);
        models.reset();
        return Map.of("ok", true);
    }
}
