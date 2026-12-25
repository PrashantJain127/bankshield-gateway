package com.bankshield.web;

import jakarta.servlet.DispatcherType;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.env.Environment;
import org.springframework.core.env.Profiles;
import org.springframework.http.HttpMethod;
import org.springframework.security.config.Customizer;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.http.SessionCreationPolicy;
import org.springframework.security.core.userdetails.User;
import org.springframework.security.core.userdetails.UserDetailsService;
import org.springframework.security.provisioning.InMemoryUserDetailsManager;
import org.springframework.security.web.SecurityFilterChain;

/** Basic login for the MVP. Replace with the bank's OAuth2 or mutual TLS before production. */
@Configuration
public class SecurityConfig {
    @Bean SecurityFilterChain api(HttpSecurity http) throws Exception {
        return http
                .csrf(c -> c.disable()) // no cookies or sessions are used
                .sessionManagement(s -> s.sessionCreationPolicy(SessionCreationPolicy.STATELESS))
                .authorizeHttpRequests(a -> a
                        .dispatcherTypeMatchers(DispatcherType.ERROR).permitAll()
                        .requestMatchers("/", "/index.html", "/actuator/health").permitAll()
                        .requestMatchers("/api/v1/payments", "/api/v1/payments/**").hasRole("CHANNEL")
                        .requestMatchers(HttpMethod.POST, "/api/v1/cases/*/decision").hasRole("ANALYST")
                        .requestMatchers(HttpMethod.POST, "/api/v1/cases/*/approval").hasRole("APPROVER")
                        .requestMatchers(HttpMethod.GET, "/api/v1/cases", "/api/v1/cases/**", "/api/v1/audit/**").hasAnyRole("ANALYST", "APPROVER")
                        .anyRequest().denyAll())
                .httpBasic(Customizer.withDefaults())
                .build();
    }

    @Bean UserDetailsService users(BankShieldProperties p, Environment env) {
        if (p.users() == null || p.users().isEmpty()) throw new IllegalStateException("Set bankshield.users");
        boolean demo = env.acceptsProfiles(Profiles.of("demo"));
        var m = new InMemoryUserDetailsManager();
        for (var u : p.users()) {
            if (u.name() == null || u.name().isBlank() || u.name().contains("${")) throw new IllegalStateException("A BankShield user name is not set");
            if (!demo && (u.password() == null || !u.password().startsWith("{bcrypt}"))) throw new IllegalStateException("Password for " + u.name() + " must be a {bcrypt} value");
            m.createUser(User.withUsername(u.name()).password(u.password()).roles(u.roles().toArray(String[]::new)).build());
        }
        return m;
    }
}
