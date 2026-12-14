package kg.mednav.web;

import jakarta.servlet.http.HttpServletRequest;
import kg.mednav.auth.AuthException;
import kg.mednav.auth.AuthService;
import kg.mednav.auth.Role;
import kg.mednav.auth.User;
import org.springframework.web.bind.annotation.*;

import java.util.Map;

@RestController
@RequestMapping("/api/auth")
public class AuthController {
    private final AuthService auth;

    public AuthController(AuthService auth) {
        this.auth = auth;
    }

    public record LoginRequest(String email, String password) {}

    public record DemoRequest(Role role) {}

    @PostMapping("/register")
    public AuthService.Session register(@RequestBody AuthService.Registration r) {
        return auth.register(r);
    }

    @PostMapping("/login")
    public AuthService.Session login(@RequestBody LoginRequest r) {
        return auth.login(r.email(), r.password());
    }

    @PostMapping("/demo")
    public AuthService.Session demo(@RequestBody DemoRequest r) {
        return auth.demoLogin(r.role());
    }

    @PostMapping("/logout")
    public Map<String, Object> logout(HttpServletRequest req) {
        auth.logout(req);
        return Map.of("ok", true);
    }

    @GetMapping("/me")
    public User.View me(HttpServletRequest req) {
        return auth.current(req).map(User::view).orElseThrow(AuthException::unauthorized);
    }
}
