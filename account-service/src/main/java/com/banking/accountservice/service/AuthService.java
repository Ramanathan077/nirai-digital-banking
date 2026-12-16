package com.banking.accountservice.service;

import com.banking.accountservice.entity.BankUser;
import com.banking.accountservice.repository.BankUserRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import jakarta.annotation.PostConstruct;

import javax.crypto.Mac;
import javax.crypto.SecretKeyFactory;
import javax.crypto.spec.PBEKeySpec;
import javax.crypto.spec.SecretKeySpec;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.time.Instant;
import java.util.Base64;
import java.util.UUID;

@Service
@RequiredArgsConstructor
public class AuthService {
    private final BankUserRepository users;
    private final SecureRandom random = new SecureRandom();
    @Value("${banking.auth.jwt-secret:}") private String jwtSecret;
    @Value("${banking.auth.demo-mode:false}") private boolean demoMode;
    @Value("${banking.auth.admin-email:}") private String adminEmail;
    @Value("${banking.auth.admin-password:}") private String adminPassword;
    @Value("${banking.auth.pbkdf2-iterations:10000}") private int pbkdf2Iterations;

    @PostConstruct
    void bootstrapAdministrator() {
        if (adminEmail == null || adminEmail.isBlank() || adminPassword == null || adminPassword.length() < 10) return;
        String email = normalizeEmail(adminEmail);
        if (users.existsById(email)) return;
        BankUser admin = new BankUser();
        admin.setEmail(email);
        admin.setPasswordHash(hash(adminPassword, newSalt()));
        admin.setRole("ADMIN");
        users.save(admin);
    }

    @Transactional
    public String register(String email, String password) {
        String normalized = normalizeEmail(email);
        if (users.existsById(normalized)) throw new IllegalArgumentException("User already exists");
        BankUser user = new BankUser();
        user.setEmail(normalized);
        user.setPasswordHash(hash(password, newSalt()));
        users.save(user);
        return "Customer registered. Sign in to verify your email.";
    }

    @Transactional
    public String beginLogin(String email, String password) {
        BankUser user = users.findById(normalizeEmail(email))
                .orElseThrow(() -> new IllegalArgumentException("Invalid email or password"));
        Instant now = Instant.now();
        if (user.getLockedUntil() != null && user.getLockedUntil().isAfter(now))
            throw new IllegalArgumentException("Sign-in temporarily locked");
        if (!matches(password, user.getPasswordHash())) {
            user.setFailedAttempts(user.getFailedAttempts() + 1);
            if (user.getFailedAttempts() >= 5) user.setLockedUntil(now.plusSeconds(900));
            throw new IllegalArgumentException("Invalid email or password");
        }
        user.setFailedAttempts(0);
        return issueToken(user);
    }

    @Transactional
    public String verify(String email, String otp) {
        BankUser user = users.findById(normalizeEmail(email))
                .orElseThrow(() -> new IllegalArgumentException("Invalid or expired OTP"));
        if (user.getOtpExpiresAt() == null || user.getOtpExpiresAt().isBefore(Instant.now())
                || !MessageDigest.isEqual(user.getOtpHash().getBytes(StandardCharsets.UTF_8),
                hash(otp, "banking-email-otp-salt").getBytes(StandardCharsets.UTF_8)))
            throw new IllegalArgumentException("Invalid or expired OTP");
        user.setOtpHash(null);
        user.setOtpExpiresAt(null);
        return issueToken(user);
    }

    public String issueAccessTokenForUser(BankUser user) {
        return issueToken(user);
    }

    private String issueToken(BankUser user) {
        if (jwtSecret == null || jwtSecret.length() < 32)
            throw new IllegalStateException("BANKING_AUTH_JWT_SECRET must contain at least 32 characters");
        long expires = Instant.now().plusSeconds(900).getEpochSecond();
        String header = Base64.getUrlEncoder().withoutPadding().encodeToString("{\"alg\":\"HS256\",\"typ\":\"JWT\"}".getBytes(StandardCharsets.UTF_8));
        String payload = Base64.getUrlEncoder().withoutPadding().encodeToString(("{\"sub\":\"" + user.getEmail()
                + "\",\"role\":\"" + user.getRole() + "\",\"jti\":\"" + UUID.randomUUID()
                + "\",\"exp\":" + expires + "}").getBytes(StandardCharsets.UTF_8));
        String unsigned = header + "." + payload;
        return unsigned + "." + sign(unsigned);
    }

    private String sign(String value) {
        try {
            Mac mac = Mac.getInstance("HmacSHA256");
            mac.init(new SecretKeySpec(jwtSecret.getBytes(StandardCharsets.UTF_8), "HmacSHA256"));
            return Base64.getUrlEncoder().withoutPadding().encodeToString(mac.doFinal(value.getBytes(StandardCharsets.UTF_8)));
        } catch (Exception ex) { throw new IllegalStateException("Could not sign access token", ex); }
    }
    private String newSalt() { byte[] salt = new byte[16]; random.nextBytes(salt); return Base64.getEncoder().encodeToString(salt); }
    private String hash(String value, String saltText) {
        return hash(value, saltText, Math.max(1_000, pbkdf2Iterations), true);
    }
    private String hash(String value, String saltText, int iterations, boolean versioned) {
        try {
            byte[] salt = saltText.startsWith("banking-") ? saltText.getBytes(StandardCharsets.UTF_8) : Base64.getDecoder().decode(saltText);
            PBEKeySpec spec = new PBEKeySpec(value.toCharArray(), salt, iterations, 256);
            byte[] key = SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256").generateSecret(spec).getEncoded();
            String encoded = saltText + ":" + Base64.getEncoder().encodeToString(key);
            return versioned ? "v2$" + iterations + "$" + encoded : encoded;
        } catch (Exception ex) { throw new IllegalStateException("Password hashing unavailable", ex); }
    }
    private boolean matches(String password, String stored) {
        int iterations = 210_000;
        String payload = stored;
        boolean versioned = false;
        if (stored.startsWith("v2$")) {
            int secondDollar = stored.indexOf('$', 3);
            iterations = Integer.parseInt(stored.substring(3, secondDollar));
            payload = stored.substring(secondDollar + 1);
            versioned = true;
        }
        int separator = payload.indexOf(':');
        String salt = payload.substring(0, separator);
        return MessageDigest.isEqual(stored.getBytes(StandardCharsets.UTF_8),
                hash(password, salt, iterations, versioned).getBytes(StandardCharsets.UTF_8));
    }
    private String normalizeEmail(String email) { return email.trim().toLowerCase(java.util.Locale.ROOT); }
}
