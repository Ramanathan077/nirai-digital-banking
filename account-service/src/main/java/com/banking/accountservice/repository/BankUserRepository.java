package com.banking.accountservice.repository;

import com.banking.accountservice.entity.BankUser;
import org.springframework.data.jpa.repository.JpaRepository;

public interface BankUserRepository extends JpaRepository<BankUser, String> { }
