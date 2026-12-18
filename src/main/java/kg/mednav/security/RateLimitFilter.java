package kg.mednav.security;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;

import java.io.IOException;
import java.util.ArrayDeque;
import java.util.Deque;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Лимит запросов к AI-чату (/api/agent, /api/chat) с одного IP: защита от перебора и от расхода квоты Gemini.
 * mednav.rate-limit — запросов в минуту (0 — без лимита).
 */
@Component
public class RateLimitFilter extends OncePerRequestFilter {
    private static final long WINDOW_MS = 60_000;
    private final int limit;
    private final Map<String, Deque<Long>> hits = new ConcurrentHashMap<>();

    public RateLimitFilter(@Value("${mednav.rate-limit:40}") int limit) {
        this.limit = limit;
    }

    @Override
    protected boolean shouldNotFilter(HttpServletRequest req) {
        String p = req.getRequestURI();
        return limit <= 0 || !(p.startsWith("/api/agent") || p.startsWith("/api/chat")) || p.equals("/api/agent/status");
    }

    @Override
    protected void doFilterInternal(HttpServletRequest req, HttpServletResponse res, FilterChain chain)
            throws ServletException, IOException {
        long now = System.currentTimeMillis();
        if (hits.size() > 10_000) hits.clear();
        Deque<Long> q = hits.computeIfAbsent(client(req), k -> new ArrayDeque<>());
        long retry;
        synchronized (q) {
            while (!q.isEmpty() && now - q.peekFirst() > WINDOW_MS) q.pollFirst();
            retry = q.size() >= limit ? Math.max(1, (WINDOW_MS - (now - q.peekFirst())) / 1000) : 0;
            if (retry == 0) q.addLast(now);
        }
        if (retry > 0) {
            res.setStatus(429);
            res.setHeader("Retry-After", String.valueOf(retry));
            res.setContentType("application/json;charset=UTF-8");
            res.getWriter().write("{\"error\":\"Слишком много запросов. Подождите " + retry + " сек. и попробуйте снова\"}");
            return;
        }
        chain.doFilter(req, res);
    }

    /** IP клиента; за прокси хостинга (Render) — первый адрес из X-Forwarded-For. */
    private static String client(HttpServletRequest req) {
        String f = req.getHeader("X-Forwarded-For");
        if (f != null && !f.isBlank()) return f.split(",")[0].strip();
        return req.getRemoteAddr();
    }
}
