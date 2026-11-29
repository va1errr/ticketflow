package com.ticketflow.config;

import com.ticketflow.auth.AuthRequest;
import com.ticketflow.auth.AuthService;
import jakarta.validation.Validator;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.ApplicationRunner;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

@Configuration
public class AdminConfig {
    @Bean
    ApplicationRunner bootstrapAdmin(AuthService auth, Validator validator,
                                     @Value("${ticketflow.admin.email}") String email,
                                     @Value("${ticketflow.admin.password}") String password) {
        return args -> {
            if (email.isEmpty() && password.isEmpty()) {
                return;
            }
            AuthRequest request = new AuthRequest(email, password);
            if (!validator.validate(request).isEmpty()) {
                throw new IllegalStateException("Проверьте TICKETFLOW_ADMIN_EMAIL и TICKETFLOW_ADMIN_PASSWORD");
            }
            auth.bootstrapAdmin(request);
        };
    }
}
