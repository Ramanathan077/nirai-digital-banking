package com.banking.accountservice.entity;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import lombok.Getter;
import lombok.Setter;

import java.time.Instant;

@Entity
@Table(name = "bank_users")
@Getter
@Setter
public class BankUser {
    @Id
    @Column(length = 254)
    private String email;
    @Column(nullable = false, length = 512)
    private String passwordHash;
    @Column(nullable = false, length = 16)
    private String role = "CUSTOMER";
    @Column(length = 128)
    private String otpHash;
    private Instant otpExpiresAt;
    private int failedAttempts;
    private Instant lockedUntil;
}
