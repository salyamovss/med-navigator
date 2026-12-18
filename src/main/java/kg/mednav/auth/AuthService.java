package kg.mednav.auth;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.SerializationFeature;
import jakarta.servlet.http.HttpServletRequest;
import kg.mednav.data.DataStore;
import kg.mednav.data.PharmacyService;
import kg.mednav.model.Clinic;
import kg.mednav.security.DataCipher;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.security.SecureRandom;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.*;
import java.util.concurrent.ConcurrentHashMap;
import java.util.regex.Pattern;

/**
 * Регистрация, вход и проверка прав. Пользователи хранятся в ./data/users.json (пароли только как хеш PBKDF2),
 * сессии в памяти: токен в заголовке Authorization: Bearer ... живёт до перезапуска сервера или выхода.
 */
@Service
public class AuthService {
    private static final Pattern EMAIL = Pattern.compile("^[^@\\s]+@[^@\\s]+\\.[^@\\s]+$");
    private static final DateTimeFormatter TS = DateTimeFormatter.ofPattern("dd.MM.yyyy HH:mm");

    private final Map<String, User> users = new ConcurrentHashMap<>();
    private final Map<String, String> sessions = new ConcurrentHashMap<>();
    private final SecureRandom random = new SecureRandom();
    private final ObjectMapper mapper;
    private final Path file;
    private final boolean demoEnabled;
    private final DataStore data;
    private final PharmacyService pharmacies;
    private final DataCipher cipher;

    public AuthService(ObjectMapper mapper, DataStore data, PharmacyService pharmacies, DataCipher cipher,
                       @Value("${mednav.data-dir:./data}") String dataDir,
                       @Value("${mednav.demo-accounts:true}") boolean demoEnabled) {
        this.mapper = mapper.copy().enable(SerializationFeature.INDENT_OUTPUT);
        this.data = data;
        this.pharmacies = pharmacies;
        this.cipher = cipher;
        this.file = Paths.get(dataDir, "users.json");
        this.demoEnabled = demoEnabled;
        load();
        if (demoEnabled) seedDemo();
    }

    public record Registration(String name, String email, String phone, String password, Role role,
                               Integer clinicId, String pharmacyId, String license, String specialty, String workplace) {}

    public record Session(String token, User.View user) {}

    // ---------- регистрация и вход ----------

    public synchronized Session register(Registration r) {
        if (r.role() == null || r.role() == Role.ADMIN) throw new IllegalArgumentException("Выберите тип аккаунта");
        String email = r.email() == null ? "" : r.email().strip().toLowerCase(Locale.ROOT);
        if (r.name() == null || r.name().strip().length() < 2) throw new IllegalArgumentException("Укажите имя");
        if (!EMAIL.matcher(email).matches()) throw new IllegalArgumentException("Проверьте e-mail");
        if (r.password() == null || r.password().length() < 8) throw new IllegalArgumentException("Пароль: минимум 8 символов");
        if (byEmail(email).isPresent()) throw new IllegalStateException("Аккаунт с таким e-mail уже есть, войдите");
        switch (r.role()) {
            case DOCTOR -> {
                if (blank(r.license())) throw new IllegalArgumentException("Укажите номер сертификата специалиста");
                if (data.specialty(r.specialty()) == null) throw new IllegalArgumentException("Выберите специальность");
            }
            case CLINIC -> {
                if (r.clinicId() == null || data.clinic(r.clinicId()).isEmpty()) throw new IllegalArgumentException("Выберите клинику");
            }
            case PHARMACY -> {
                if (r.pharmacyId() == null || pharmacies.pharmacy(r.pharmacyId()).isEmpty()) throw new IllegalArgumentException("Выберите аптеку");
            }
            default -> { }
        }
        User u = new User(newId(), r.name().strip(), email, strip(r.phone()), r.role(), Passwords.hash(r.password()),
                r.role().needsVerification() ? "PENDING" : "ACTIVE",
                r.role() == Role.CLINIC ? r.clinicId() : null, r.role() == Role.PHARMACY ? r.pharmacyId() : null,
                r.role() == Role.DOCTOR ? strip(r.license()) : null, r.role() == Role.DOCTOR ? r.specialty() : null,
                strip(r.workplace()), LocalDateTime.now().format(TS), false);
        users.put(u.id(), u);
        save();
        return open(u);
    }

    public Session login(String email, String password) {
        User u = byEmail(email == null ? "" : email.strip().toLowerCase(Locale.ROOT))
                .filter(x -> Passwords.verify(password, x.passwordHash()))
                .orElseThrow(() -> new AuthException(401, "Неверный e-mail или пароль"));
        if ("REJECTED".equals(u.status())) throw AuthException.forbidden("Заявка на аккаунт отклонена администратором");
        return open(u);
    }

    /** Быстрый вход в демо-аккаунт роли (для показа жюри и на интервью). Отключается mednav.demo-accounts=false. */
    public Session demoLogin(Role role) {
        if (!demoEnabled) throw AuthException.forbidden("Демо-входы отключены");
        User u = users.values().stream().filter(x -> x.demo() && x.role() == role).findFirst()
                .orElseThrow(() -> new NoSuchElementException("Нет демо-аккаунта"));
        return open(u);
    }

    public void logout(HttpServletRequest req) {
        String t = token(req);
        if (t != null) sessions.remove(t);
    }

    private Session open(User u) {
        byte[] b = new byte[24];
        random.nextBytes(b);
        String token = Base64.getUrlEncoder().withoutPadding().encodeToString(b);
        sessions.put(token, u.id());
        return new Session(token, u.view());
    }

    // ---------- проверка прав ----------

    public Optional<User> current(HttpServletRequest req) {
        String t = token(req);
        if (t == null) return Optional.empty();
        String id = sessions.get(t);
        return id == null ? Optional.empty() : Optional.ofNullable(users.get(id));
    }

    /** Пользователь с одной из ролей. Врачу, клинике и аптеке нужен проверенный аккаунт. */
    public User require(HttpServletRequest req, Role... roles) {
        User u = current(req).orElseThrow(AuthException::unauthorized);
        if (roles.length > 0 && Arrays.stream(roles).noneMatch(r -> r == u.role()))
            throw AuthException.forbidden("Этот раздел недоступен для вашего аккаунта");
        if (u.role().needsVerification() && !u.active())
            throw AuthException.forbidden(u.role() == Role.DOCTOR
                    ? "Ваш сертификат ещё проверяется. Доступ откроется после проверки администратором."
                    : "Аккаунт ждёт проверки администратором.");
        return u;
    }

    private static String token(HttpServletRequest req) {
        String h = req.getHeader("Authorization");
        return h != null && h.startsWith("Bearer ") ? h.substring(7).strip() : null;
    }

    // ---------- администрирование ----------

    public List<User.View> list() {
        return users.values().stream().sorted(Comparator.comparing(User::createdAt).reversed()
                .thenComparing(User::name)).map(User::view).toList();
    }

    public synchronized User.View setStatus(String userId, String status) {
        if (!Set.of("ACTIVE", "REJECTED", "PENDING").contains(status)) throw new IllegalArgumentException("Неизвестный статус");
        User u = Optional.ofNullable(users.get(userId)).orElseThrow(() -> new NoSuchElementException("Пользователь не найден"));
        if (u.role() == Role.ADMIN) throw new IllegalArgumentException("Нельзя менять статус администратора");
        User nu = u.withStatus(status);
        users.put(nu.id(), nu);
        if (!"ACTIVE".equals(status)) sessions.values().removeIf(id -> id.equals(userId));
        save();
        return nu.view();
    }

    public Optional<User> user(String id) {
        return Optional.ofNullable(users.get(id));
    }

    public long count(Role role) {
        return users.values().stream().filter(u -> u.role() == role).count();
    }

    // ---------- хранение ----------

    private Optional<User> byEmail(String email) {
        return users.values().stream().filter(u -> u.email().equals(email)).findFirst();
    }

    private void seedDemo() {
        Integer clinicId = data.clinics().stream().filter(c -> !c.isGov() && "Бишкек".equals(c.city()))
                .map(Clinic::id).findFirst().orElse(null);
        String pharmacyId = pharmacies.all().get(0).id();
        demo("patient@demo.kg", "Айгерим (демо-пациент)", Role.PATIENT, null, null, null, null);
        demo("doctor@demo.kg", "Д-р Асанова Г. К. (демо)", Role.DOCTOR, null, null, "KG-DEMO-0001", "therapist");
        demo("clinic@demo.kg", "Администратор клиники (демо)", Role.CLINIC, clinicId, null, null, null);
        demo("pharmacy@demo.kg", "Фармацевт (демо)", Role.PHARMACY, null, pharmacyId, null, null);
        demo("admin@demo.kg", "Администратор Мед-навигатора (демо)", Role.ADMIN, null, null, null, null);
    }

    private void demo(String email, String name, Role role, Integer clinicId, String pharmacyId, String license, String spec) {
        if (byEmail(email).isPresent()) return;
        // Случайный пароль: в демо-аккаунт входят только кнопкой «демо-вход».
        byte[] b = new byte[18];
        random.nextBytes(b);
        User u = new User(newId(), name, email, "", role, Passwords.hash(Base64.getEncoder().encodeToString(b)), "ACTIVE",
                clinicId, pharmacyId, license, spec, role == Role.DOCTOR ? "ЦСМ №7, Бишкек" : null,
                "01.12.2026 09:00", true);
        users.put(u.id(), u);
    }

    private String newId() {
        byte[] b = new byte[6];
        random.nextBytes(b);
        return "u" + HexFormat.of().formatHex(b);
    }

    private void load() {
        if (!Files.exists(file)) return;
        try {
            // файл пользователей зашифрован целиком (AES-256-GCM); старый нешифрованный тоже читается
            String json = cipher.decrypt(Files.readString(file, java.nio.charset.StandardCharsets.UTF_8).strip());
            List<User> list = mapper.readValue(json, new TypeReference<>() {});
            list.forEach(u -> users.put(u.id(), u));
        } catch (IOException | IllegalStateException e) {
            // повреждённый файл или другой ключ: откладываем его в сторону, демо-аккаунты создадутся заново
            try { Files.move(file, file.resolveSibling("users.json.unreadable"), java.nio.file.StandardCopyOption.REPLACE_EXISTING); }
            catch (IOException ignored) { }
        }
    }

    private void save() {
        try {
            Files.createDirectories(file.getParent());
            List<User> real = users.values().stream().filter(u -> !u.demo()).toList();
            Files.writeString(file, cipher.encrypt(mapper.writeValueAsString(real)), java.nio.charset.StandardCharsets.UTF_8);
        } catch (IOException e) {
            // демо продолжает работать в памяти
        }
    }

    private static boolean blank(String s) {
        return s == null || s.isBlank();
    }

    private static String strip(String s) {
        return s == null ? null : s.strip();
    }
}
