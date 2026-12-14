package kg.mednav.auth;

/** Роли: пациент, врач (размечает направления и обучает модель), клиника, аптека, администратор сервиса. */
public enum Role {
    PATIENT, DOCTOR, CLINIC, PHARMACY, ADMIN;

    /** Врач, клиника и аптека получают доступ только после проверки администратором. */
    public boolean needsVerification() {
        return this == DOCTOR || this == CLINIC || this == PHARMACY;
    }
}
