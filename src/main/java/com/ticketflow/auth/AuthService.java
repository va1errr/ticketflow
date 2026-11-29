package com.ticketflow.auth;

import java.nio.charset.StandardCharsets;
import java.util.Locale;

import com.ticketflow.common.ApiException;
import com.ticketflow.user.Role;
import com.ticketflow.user.User;
import com.ticketflow.user.UserRepository;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class AuthService {
    private final UserRepository users;
    private final PasswordEncoder passwords;
    private final JwtService jwt;
    private final JdbcClient jdbc;
    private final String dummyHash;

    public AuthService(UserRepository users, PasswordEncoder passwords, JwtService jwt, JdbcClient jdbc) {
        this.users = users;
        this.passwords = passwords;
        this.jwt = jwt;
        this.jdbc = jdbc;
        this.dummyHash = passwords.encode("ticketflow-invalid-password");
    }

    @Transactional
    public AuthResponse register(AuthRequest request) {
        validatePassword(request.password());
        User user = new User(normalize(request.email()), passwords.encode(request.password()), Role.USER);
        try {
            return jwt.issue(users.saveAndFlush(user));
        } catch (DataIntegrityViolationException exception) {
            throw new ApiException(HttpStatus.CONFLICT, "EMAIL_IN_USE", "Этот email уже зарегистрирован");
        }
    }

    public AuthResponse login(AuthRequest request) {
        validatePassword(request.password());
        User user = users.findByEmail(normalize(request.email())).orElse(null);
        boolean matches = passwords.matches(request.password(), user == null ? dummyHash : user.getPasswordHash());
        if (!matches || user == null) {
            throw new ApiException(HttpStatus.UNAUTHORIZED, "BAD_CREDENTIALS", "Неверный email или пароль");
        }
        return jwt.issue(user);
    }

    @Transactional
    public void bootstrapAdmin(AuthRequest request) {
        validatePassword(request.password());
        String email = normalize(request.email());
        jdbc.sql("""
                INSERT INTO users (email, password_hash, role)
                VALUES (:email, :password, 'ADMIN')
                ON CONFLICT (email) DO NOTHING
                """)
                .param("email", email)
                .param("password", passwords.encode(request.password()))
                .update();

        if (users.findByEmail(email).orElseThrow().getRole() != Role.ADMIN) {
            throw new IllegalStateException("Email администратора уже принадлежит обычному пользователю");
        }
    }

    private static String normalize(String email) {
        return email.toLowerCase(Locale.ROOT);
    }

    private static void validatePassword(String password) {
        if (password.getBytes(StandardCharsets.UTF_8).length > 72) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "INVALID_PASSWORD", "Пароль должен занимать не больше 72 байт");
        }
    }
}
