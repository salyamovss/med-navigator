package kg.mednav.auth;

/**
 * Пользователь. status: ACTIVE, PENDING (ждёт проверки документов), REJECTED.
 * Для врача: номер сертификата/лицензии, специальность и место работы. Для клиники и аптеки: к чему привязан кабинет.
 */
public record User(String id, String name, String email, String phone, Role role, String passwordHash,
                   String status, Integer clinicId, String pharmacyId, String license, String specialty,
                   String workplace, String createdAt, boolean demo) {

    public boolean active() {
        return "ACTIVE".equals(status);
    }

    public User withStatus(String newStatus) {
        return new User(id, name, email, phone, role, passwordHash, newStatus, clinicId, pharmacyId, license,
                specialty, workplace, createdAt, demo);
    }

    /** То, что можно отдать в браузер: без хеша пароля. */
    public View view() {
        return new View(id, name, email, phone, role, status, clinicId, pharmacyId, license, specialty, workplace,
                createdAt, demo);
    }

    public record View(String id, String name, String email, String phone, Role role, String status,
                       Integer clinicId, String pharmacyId, String license, String specialty, String workplace,
                       String createdAt, boolean demo) {}
}
