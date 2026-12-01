package com.recruiter;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.security.Principal;
import java.time.Instant;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import org.springframework.http.HttpStatus;
import org.springframework.security.authentication.AuthenticationManager;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.AuthenticationException;
import org.springframework.security.core.context.SecurityContext;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.web.context.SecurityContextRepository;
import org.springframework.security.web.csrf.CsrfToken;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api/hr")
class AuthController {
    record Login(String email, String password) {}
    private record Failures(int count, Instant since) {}

    private final AuthenticationManager manager;
    private final SecurityContextRepository contexts;
    private final Db db;
    private final Map<String, Failures> failures = new ConcurrentHashMap<>();

    AuthController(AuthenticationManager manager, SecurityContextRepository contexts, Db db) {
        this.manager = manager;
        this.contexts = contexts;
        this.db = db;
    }

    /** Reading the token sets the XSRF-TOKEN cookie the frontend echoes back. */
    @GetMapping("/csrf")
    void csrf(CsrfToken token) { token.getToken(); }

    @PostMapping("/login")
    Map<String, String> login(@RequestBody Login body, HttpServletRequest req, HttpServletResponse res) {
        String email = body.email() == null ? "" : body.email().trim().toLowerCase();
        Failures f = failures.get(email);
        if (f != null && f.count() >= 5 && f.since().isAfter(Instant.now().minusSeconds(900))) {
            throw new ApiException(HttpStatus.TOO_MANY_REQUESTS, "Too many failed logins. Try again in 15 minutes.");
        }
        try {
            var auth = manager.authenticate(new UsernamePasswordAuthenticationToken(email, body.password()));
            req.getSession(true);
            req.changeSessionId();
            SecurityContext context = SecurityContextHolder.createEmptyContext();
            context.setAuthentication(auth);
            contexts.saveContext(context, req, res);
            failures.remove(email);
            db.audit(email, "HR_LOGIN", null);
            return Map.of("email", email);
        } catch (AuthenticationException e) {
            failures.merge(email, new Failures(1, Instant.now()), (a, b) ->
                    a.since().isBefore(Instant.now().minusSeconds(900)) ? b : new Failures(a.count() + 1, a.since()));
            throw ApiException.unauthorized("Wrong email or password.");
        }
    }

    @GetMapping("/me")
    Map<String, String> me(Principal who) { return Map.of("email", who.getName()); }

    @PostMapping("/logout")
    void logout(HttpServletRequest req) {
        var session = req.getSession(false);
        if (session != null) session.invalidate();
        SecurityContextHolder.clearContext();
    }
}
