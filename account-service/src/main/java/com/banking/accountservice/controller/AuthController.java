package com.banking.accountservice.controller;

import com.banking.accountservice.dto.AuthRequest;
import com.banking.accountservice.dto.OtpVerificationRequest;
import com.banking.accountservice.entity.BankUser;
import com.banking.accountservice.service.AuthService;
import com.banking.accountservice.service.DemoSandboxService;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

import java.util.Map;

@RestController
@RequestMapping("/api/v1/auth")
@RequiredArgsConstructor
public class AuthController {
    private final AuthService authService;
    private final DemoSandboxService demoSandboxService;
    @Value("${banking.auth.demo-mode:false}") private boolean demoMode;

    @PostMapping("/register")
    @ResponseStatus(HttpStatus.CREATED)
    public Map<String, String> register(@Valid @RequestBody AuthRequest request) {
        return Map.of("message", authService.register(request.email(), request.password()));
    }

    @PostMapping("/login")
    public Map<String, String> login(@Valid @RequestBody AuthRequest request) {
        return Map.of("accessToken", authService.beginLogin(request.email(), request.password()),
                "tokenType", "Bearer", "expiresIn", "900");
    }

    @PostMapping("/demo-login")
    public Map<String, Object> demoLogin() {
        BankUser sandboxUser = demoSandboxService.ensureSandboxReady();
        return Map.of(
                "accessToken", authService.issueAccessTokenForUser(sandboxUser),
                "tokenType", "Bearer",
                "expiresIn", "900",
                "sandboxEmail", sandboxUser.getEmail(),
                "sandboxAccountNumber", DemoSandboxService.SANDBOX_PRIMARY_ACCOUNT,
                "counterparties", demoSandboxService.getSandboxRecipients()
        );
    }

    @PostMapping("/verify-otp")
    public Map<String, String> verify(@Valid @RequestBody OtpVerificationRequest request) {
        return Map.of("accessToken", authService.verify(request.email(), request.otp()), "tokenType", "Bearer",
                "expiresIn", "900");
    }
}
