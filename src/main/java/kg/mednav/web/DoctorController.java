package kg.mednav.web;

import jakarta.servlet.http.HttpServletRequest;
import kg.mednav.ai.ModelRegistry;
import kg.mednav.auth.AuthException;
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
 * Врач работает только со своей частью: видит и отмечает направления, где AI выбрал его специальность,
 * и переобучает модель только на этих отметках. Администратор видит всё.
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

    /** Специальность врача, или null для администратора (ему доступны все направления). */
    private String scope(User u) {
        return u.role() == Role.DOCTOR ? u.specialty() : null;
    }

    @GetMapping("/referrals")
    public Map<String, Object> referrals(HttpServletRequest req) {
        User u = auth.require(req, Role.DOCTOR, Role.ADMIN);
        String scope = scope(u);
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("referrals", scope == null ? models.referrals() : models.referrals(scope));
        out.put("scope", scope == null ? null : data.specialty(scope));
        out.put("pending", models.pendingCount(scope));
        out.put("modelVersion", models.currentVersion());
        out.put("feedbackCount", models.feedbackCount());
        out.put("versions", models.versions());
        return out;
    }

    @PostMapping("/feedback")
    public Map<String, Object> feedback(HttpServletRequest req, @RequestBody FeedbackRequest r) {
        User u = auth.require(req, Role.DOCTOR);
        if (data.specialty(r.correct()) == null) throw new IllegalArgumentException("Неизвестная специальность");
        ModelRegistry.Referral ref = models.referral(r.referralId())
                .orElseThrow(() -> new java.util.NoSuchElementException("Направление не найдено"));
        if (!ref.predicted().equals(u.specialty()))
            throw AuthException.forbidden("Отмечать можно только направления своей специальности");
        models.addFeedback(r.referralId(), r.correct(), u.name());
        return Map.of("ok", true, "feedbackCount", models.feedbackCount(), "pending", models.pendingCount(u.specialty()));
    }

    @PostMapping("/retrain")
    public ModelRegistry.Version retrain(HttpServletRequest req) {
        User u = auth.require(req, Role.DOCTOR, Role.ADMIN);
        return models.retrain(scope(u));
    }

    @GetMapping("/versions")
    public List<ModelRegistry.Version> versions(HttpServletRequest req) {
        auth.require(req, Role.DOCTOR, Role.ADMIN);
        return models.versions();
    }
}
