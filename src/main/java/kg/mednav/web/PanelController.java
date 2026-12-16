package kg.mednav.web;

import jakarta.servlet.http.HttpServletRequest;
import kg.mednav.auth.AuthService;
import kg.mednav.auth.Role;
import kg.mednav.auth.User;
import kg.mednav.data.ClinicService;
import kg.mednav.data.DataStore;
import kg.mednav.data.PharmacyService;
import org.springframework.web.bind.annotation.*;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** Кабинеты клиники и аптеки: каждый видит только свои заявки. Доступ после проверки администратором. */
@RestController
@RequestMapping("/api")
public class PanelController {
    private final AuthService auth;
    private final ClinicService clinics;
    private final PharmacyService pharmacies;
    private final DataStore data;

    public PanelController(AuthService auth, ClinicService clinics, PharmacyService pharmacies, DataStore data) {
        this.auth = auth;
        this.clinics = clinics;
        this.pharmacies = pharmacies;
        this.data = data;
    }

    public record StatusRequest(String status, String note) {}

    public record RespondRequest(String answer, Double total, String note) {}

    // ---- клиника ----

    @GetMapping("/clinic/panel")
    public Map<String, Object> clinicPanel(HttpServletRequest req) {
        User u = auth.require(req, Role.CLINIC);
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("clinic", data.clinic(u.clinicId()).orElseThrow());
        List<ClinicService.Booking> list = clinics.bookings(u.clinicId());
        out.put("bookings", list);
        out.put("stats", Map.of("new", list.stream().filter(b -> b.status().equals("NEW")).count(),
                "confirmed", list.stream().filter(b -> b.status().equals("CONFIRMED")).count(),
                "total", list.size()));
        return out;
    }

    @PostMapping("/clinic/bookings/{code}/status")
    public ClinicService.Booking clinicStatus(HttpServletRequest req, @PathVariable String code, @RequestBody StatusRequest r) {
        User u = auth.require(req, Role.CLINIC);
        return clinics.setStatus(u.clinicId(), code, r.status(), r.note());
    }

    // ---- аптека ----

    @GetMapping("/pharmacy/panel")
    public Map<String, Object> pharmacyPanel(HttpServletRequest req) {
        User u = auth.require(req, Role.PHARMACY);
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("pharmacy", pharmacies.pharmacy(u.pharmacyId()).orElseThrow());
        List<PharmacyService.Order> list = pharmacies.ofPharmacy(u.pharmacyId());
        out.put("orders", list);
        out.put("stats", Map.of("new", list.stream().filter(o -> o.request(u.pharmacyId()).map(r -> r.status().equals("NEW")).orElse(false)).count(),
                "total", list.size()));
        return out;
    }

    @PostMapping("/pharmacy/orders/{id}/respond")
    public PharmacyService.Order respond(HttpServletRequest req, @PathVariable String id, @RequestBody RespondRequest r) {
        User u = auth.require(req, Role.PHARMACY);
        return pharmacies.respond(u.pharmacyId(), id, r.answer(), r.total(), r.note());
    }

    @PostMapping("/pharmacy/orders/{id}/status")
    public PharmacyService.Order advance(HttpServletRequest req, @PathVariable String id, @RequestBody StatusRequest r) {
        User u = auth.require(req, Role.PHARMACY);
        return pharmacies.advance(u.pharmacyId(), id, r.status());
    }
}
