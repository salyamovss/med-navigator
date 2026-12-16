package kg.mednav.web;

import jakarta.servlet.http.HttpServletRequest;
import kg.mednav.auth.AuthService;
import kg.mednav.auth.Role;
import kg.mednav.auth.User;
import kg.mednav.data.ClinicService;
import kg.mednav.data.PharmacyService;
import org.springframework.web.bind.annotation.*;

import java.util.List;
import java.util.Map;

/** Личный кабинет пациента: только свои записи и заказы. */
@RestController
@RequestMapping("/api/me")
public class PatientController {
    private final AuthService auth;
    private final ClinicService clinics;
    private final PharmacyService pharmacies;

    public PatientController(AuthService auth, ClinicService clinics, PharmacyService pharmacies) {
        this.auth = auth;
        this.clinics = clinics;
        this.pharmacies = pharmacies;
    }

    public record BookingRequest(int clinicId, String specialty, String date, String time, String name, String phone,
                                 String comment) {}

    public record ChooseRequest(String pharmacyId) {}

    @PostMapping("/bookings")
    public ClinicService.Booking book(HttpServletRequest req, @RequestBody BookingRequest r) {
        User u = auth.require(req, Role.PATIENT);
        String name = r.name() == null || r.name().isBlank() ? u.name() : r.name().strip();
        String phone = r.phone() == null || r.phone().isBlank() ? u.phone() : r.phone().strip();
        if (phone == null || phone.replaceAll("\\D", "").length() < 9)
            throw new IllegalArgumentException("Укажите телефон, клиника перезвонит для подтверждения");
        return clinics.book(u.id(), r.clinicId(), r.specialty(), r.date(), r.time(), name, phone, r.comment());
    }

    @GetMapping("/bookings")
    public List<ClinicService.Booking> bookings(HttpServletRequest req) {
        return clinics.bookingsOfUser(auth.require(req, Role.PATIENT).id());
    }

    @PostMapping("/bookings/{code}/cancel")
    public ClinicService.Booking cancelBooking(HttpServletRequest req, @PathVariable String code) {
        return clinics.cancel(auth.require(req, Role.PATIENT).id(), code);
    }

    @PostMapping("/orders")
    public PharmacyService.Order order(HttpServletRequest req, @RequestBody PharmacyService.NewOrder r) {
        User u = auth.require(req, Role.PATIENT);
        return pharmacies.create(u.id(), u.name(), r);
    }

    @GetMapping("/orders")
    public List<PharmacyService.Order> orders(HttpServletRequest req) {
        return pharmacies.ofUser(auth.require(req, Role.PATIENT).id());
    }

    @PostMapping("/orders/{id}/choose")
    public PharmacyService.Order choose(HttpServletRequest req, @PathVariable String id, @RequestBody ChooseRequest r) {
        return pharmacies.choose(auth.require(req, Role.PATIENT).id(), id, r.pharmacyId());
    }

    @PostMapping("/orders/{id}/cancel")
    public PharmacyService.Order cancelOrder(HttpServletRequest req, @PathVariable String id) {
        return pharmacies.cancel(auth.require(req, Role.PATIENT).id(), id);
    }

    @GetMapping("/summary")
    public Map<String, Object> summary(HttpServletRequest req) {
        User u = auth.require(req, Role.PATIENT);
        return Map.of("bookings", clinics.bookingsOfUser(u.id()).size(), "orders", pharmacies.ofUser(u.id()).size());
    }
}
