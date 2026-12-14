package kg.mednav.auth;

/** 401: не вошёл; 403: вошёл, но нет прав или аккаунт ещё не проверен. */
public class AuthException extends RuntimeException {
    private final int status;

    public AuthException(int status, String message) {
        super(message);
        this.status = status;
    }

    public int status() {
        return status;
    }

    public static AuthException unauthorized() {
        return new AuthException(401, "Войдите в аккаунт");
    }

    public static AuthException forbidden(String message) {
        return new AuthException(403, message);
    }
}
