package com.recruiter;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.ApplicationRunner;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.HttpStatus;
import org.springframework.security.authentication.AuthenticationManager;
import org.springframework.security.authentication.ProviderManager;
import org.springframework.security.authentication.dao.DaoAuthenticationProvider;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.core.userdetails.User;
import org.springframework.security.core.userdetails.UserDetailsService;
import org.springframework.security.core.userdetails.UsernameNotFoundException;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.security.web.authentication.HttpStatusEntryPoint;
import org.springframework.security.web.context.HttpSessionSecurityContextRepository;
import org.springframework.security.web.context.SecurityContextRepository;
import org.springframework.security.web.csrf.CookieCsrfTokenRepository;
import org.springframework.security.web.csrf.CsrfTokenRequestAttributeHandler;

@Configuration
class SecurityConfig {
    @Bean
    SecurityFilterChain chain(HttpSecurity http, SecurityContextRepository contexts) throws Exception {
        return http
                .authorizeHttpRequests(a -> a
                        // Candidate endpoints authenticate with their own tokens, not cookies.
                        .requestMatchers("/api/public/**", "/api/dev/**", "/api/health", "/error").permitAll()
                        .requestMatchers("/api/hr/csrf", "/api/hr/login").permitAll()
                        .requestMatchers("/api/hr/**").hasRole("HR")
                        .anyRequest().denyAll())
                .csrf(c -> c.ignoringRequestMatchers("/api/public/**")
                        .csrfTokenRepository(CookieCsrfTokenRepository.withHttpOnlyFalse())
                        .csrfTokenRequestHandler(new CsrfTokenRequestAttributeHandler()))
                .securityContext(s -> s.securityContextRepository(contexts))
                .exceptionHandling(e -> e.authenticationEntryPoint(new HttpStatusEntryPoint(HttpStatus.UNAUTHORIZED)))
                .build();
    }

    @Bean
    SecurityContextRepository contexts() { return new HttpSessionSecurityContextRepository(); }

    @Bean
    PasswordEncoder passwords() { return new BCryptPasswordEncoder(); }

    @Bean
    UserDetailsService users(Db db) {
        return email -> {
            var row = db.one("select password_hash from admin_users where email=?", email);
            if (row == null) throw new UsernameNotFoundException("Unknown user");
            return User.withUsername(email).password((String) row.get("password_hash")).roles("HR").build();
        };
    }

    @Bean
    AuthenticationManager manager(UserDetailsService users, PasswordEncoder encoder) {
        var provider = new DaoAuthenticationProvider(users);
        provider.setPasswordEncoder(encoder);
        return new ProviderManager(provider);
    }

    /** Creates the first HR account from configuration. It never overwrites an existing one. */
    @Bean
    ApplicationRunner seedAdmin(Db db, PasswordEncoder encoder, @Value("${app.admin-email}") String email,
                                @Value("${app.admin-password}") String password) {
        return args -> {
            if (email.isBlank() || password.isBlank()) return;
            db.exec("insert into admin_users (email, password_hash) values (?,?) on conflict (email) do nothing",
                    email.toLowerCase(), encoder.encode(password));
        };
    }
}
