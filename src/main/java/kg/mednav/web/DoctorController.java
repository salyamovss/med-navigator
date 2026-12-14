package kg.mednav.web;

import jakarta.servlet.http.HttpServletRequest;
import kg.mednav.ai.ModelRegistry;
import kg.mednav.auth.AuthService;
import kg.mednav.auth.Role;
import kg.mednav.auth.User;
import kg.mednav.data.DataStore;
import org.springframework.web.bind.annotation.*;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Кабинет врача: только врач с проверенным сертификатом размечает направления сервиса
 * («верно» или правильная специальность) и запускает дообучение. Модель выходит только через quality gate.
 */
@RestController
@RequestMapping("/api/doctor")
public class DoctorController {
    private final AuthService auth;
    private final ModelRegistry models;
    private final DataStore data;

    public DoctorController(AuthService auth, ModelRegistry models, DataStore data) {
        this.auth = auth;
        this.models = models;
        this.data = data;
    }

    public record FeedbackRequest(String referralId, String correct) {}

    @GetMapping("/referrals")
    public Map<String, Object> referrals(HttpServletRequest req) {
        auth.require(req, Role.DOCTOR, Role.ADMIN);
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("referrals", models.referrals());
        out.put("modelVersion", models.currentVersion());
        out.put("feedbackCount", models.feedbackCount());
        out.put("versions", models.versions());
        return out;
    }

    @PostMapping("/feedback")
    public Map<String, Object> feedback(HttpServletRequest req, @RequestBody FeedbackRequest r) {
        User u = auth.require(req, Role.DOCTOR);
        if (data.specialty(r.correct()) == null) throw new IllegalArgumentException("Неизвестная специальность");
        models.addFeedback(r.referralId(), null, r.correct(), u.name());
        return Map.of("ok", true, "feedbackCount", models.feedbackCount());
    }

    @PostMapping("/retrain")
    public ModelRegistry.Version retrain(HttpServletRequest req) {
        auth.require(req, Role.DOCTOR, Role.ADMIN);
        return models.retrain();
    }

    @GetMapping("/versions")
    public List<ModelRegistry.Version> versions(HttpServletRequest req) {
        auth.require(req, Role.DOCTOR, Role.ADMIN);
        return models.versions();
    }
}
