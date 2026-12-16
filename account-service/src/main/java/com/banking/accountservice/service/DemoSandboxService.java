package com.banking.accountservice.service;

import com.banking.accountservice.entity.Account;
import com.banking.accountservice.entity.AccountStatus;
import com.banking.accountservice.entity.AccountType;
import com.banking.accountservice.entity.BankUser;
import com.banking.accountservice.repository.AccountRepository;
import com.banking.accountservice.repository.BankUserRepository;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

import java.math.BigDecimal;
import java.security.SecureRandom;
import java.sql.Connection;
import java.util.Base64;
import java.util.List;
import java.util.Map;

@Service
@Slf4j
public class DemoSandboxService {

    public static final String SANDBOX_USER_EMAIL = "sandbox@alderbank.demo";
    public static final String SANDBOX_PRIMARY_ACCOUNT = "880010000001";
    public static final String SANDBOX_SAVINGS_ACCOUNT = "880010000003";
    public static final String COUNTERPARTY_EMAIL = "merchant@alderbank.demo";
    public static final String COUNTERPARTY_ACCOUNT = "880010000002";

    private static final BigDecimal PRIMARY_FLOOR_BALANCE = new BigDecimal("50000.00");
    private static final BigDecimal SECONDARY_FLOOR_BALANCE = new BigDecimal("25000.00");
    private static final BigDecimal MIN_SANDBOX_BALANCE = new BigDecimal("10000.00");

    private final BankUserRepository userRepository;
    private final AccountRepository accountRepository;
    private final JdbcTemplate jdbcTemplate;
    private final SecureRandom random = new SecureRandom();

    @Value("${banking.auth.demo-mode:false}")
    private boolean demoMode;

    @Value("${banking.limits.savings:100000.00}")
    private BigDecimal savingsDailyLimit;

    @Value("${banking.limits.current:500000.00}")
    private BigDecimal currentDailyLimit;

    @Autowired
    public DemoSandboxService(
            BankUserRepository userRepository,
            AccountRepository accountRepository,
            ObjectProvider<JdbcTemplate> jdbcTemplateProvider) {
        this.userRepository = userRepository;
        this.accountRepository = accountRepository;
        this.jdbcTemplate = jdbcTemplateProvider.getIfAvailable();
    }

    @EventListener(ApplicationReadyEvent.class)
    public void onApplicationReady() {
        dropLegacyEmailUniqueConstraintIfPresent();
        if (demoMode) {
            try {
                ensureSandboxReady();
            } catch (Exception ex) {
                log.warn("Could not seed live sandbox accounts at startup: {}", ex.getMessage());
            }
        }
    }

    @Transactional
    public BankUser ensureSandboxReady() {
        if (!demoMode) {
            throw new ResponseStatusException(HttpStatus.FORBIDDEN, "Live demo sandbox is disabled");
        }
        BankUser sandboxUser = userRepository.findById(SANDBOX_USER_EMAIL)
                .orElseGet(this::createSandboxUser);

        ensureSeedAccount(
                SANDBOX_PRIMARY_ACCOUNT,
                "Captain Vijayakanth Treasury",
                SANDBOX_USER_EMAIL,
                "+910000000001",
                AccountType.CURRENT,
                PRIMARY_FLOOR_BALANCE,
                currentDailyLimit
        );
        ensureSeedAccount(
                SANDBOX_SAVINGS_ACCOUNT,
                "Thalaivar Rajinikanth Poes Vault",
                SANDBOX_USER_EMAIL,
                "+910000000003",
                AccountType.SAVINGS,
                SECONDARY_FLOOR_BALANCE,
                savingsDailyLimit
        );
        ensureSeedAccount(
                COUNTERPARTY_ACCOUNT,
                "Thalapathy Vijay Panaiyur HQ",
                COUNTERPARTY_EMAIL,
                "+910000000002",
                AccountType.CURRENT,
                SECONDARY_FLOOR_BALANCE,
                currentDailyLimit
        );
        return sandboxUser;
    }

    @Transactional
    public List<Map<String, String>> getSandboxRecipients() {
        if (!demoMode) {
            return List.of();
        }
        ensureSeedAccount(
                COUNTERPARTY_ACCOUNT,
                "Thalapathy Vijay Panaiyur HQ",
                COUNTERPARTY_EMAIL,
                "+910000000002",
                AccountType.CURRENT,
                SECONDARY_FLOOR_BALANCE,
                currentDailyLimit
        );
        return List.of(Map.of(
                "accountNumber", COUNTERPARTY_ACCOUNT,
                "label", "Thalapathy Vijay Panaiyur HQ · Demo Counterparty",
                "accountType", AccountType.CURRENT.name()
        ));
    }

    private BankUser createSandboxUser() {
        byte[] salt = new byte[16];
        byte[] digest = new byte[32];
        random.nextBytes(salt);
        random.nextBytes(digest);
        BankUser user = new BankUser();
        user.setEmail(SANDBOX_USER_EMAIL);
        user.setPasswordHash("v2$10000$"
                + Base64.getEncoder().encodeToString(salt)
                + ":"
                + Base64.getEncoder().encodeToString(digest));
        user.setRole("CUSTOMER");
        return userRepository.save(user);
    }

    private void ensureSeedAccount(
            String accountNumber,
            String holderName,
            String email,
            String phone,
            AccountType type,
            BigDecimal floorBalance,
            BigDecimal dailyLimit) {
        Account account = accountRepository.findByAccountNumber(accountNumber).orElse(null);
        if (account != null) {
            boolean dirty = false;
            if (!holderName.equals(account.getAccountHolderName())) {
                account.setAccountHolderName(holderName);
                dirty = true;
            }
            if (account.getStatus() == AccountStatus.BLOCKED) {
                account.setStatus(AccountStatus.ACTIVE);
                dirty = true;
            }
            if (account.getBalance() == null || account.getBalance().compareTo(MIN_SANDBOX_BALANCE) < 0) {
                account.setBalance(floorBalance);
                dirty = true;
            }
            if (dirty) {
                accountRepository.save(account);
            }
            return;
        }
        if (accountRepository.existsByEmailIgnoreCaseAndAccountType(email, type)) {
            return;
        }

        Account created = new Account();
        created.setAccountNumber(accountNumber);
        created.setAccountHolderName(holderName);
        created.setEmail(email);
        created.setPhone(phone);
        created.setAccountType(type);
        created.setStatus(AccountStatus.ACTIVE);
        created.setBalance(floorBalance);
        created.setDailyTransactionLimit(dailyLimit != null ? dailyLimit : new BigDecimal("100000.00"));
        accountRepository.save(created);
        log.info("Seeded live demo account {} ({}) for {}", accountNumber, type, email);
    }

    private void dropLegacyEmailUniqueConstraintIfPresent() {
        if (jdbcTemplate == null || jdbcTemplate.getDataSource() == null) {
            return;
        }
        try (Connection conn = jdbcTemplate.getDataSource().getConnection()) {
            String dbProduct = conn.getMetaData().getDatabaseProductName();
            if (dbProduct == null || !dbProduct.toLowerCase().contains("mysql")) {
                return;
            }
            Integer count = jdbcTemplate.queryForObject(
                    "SELECT COUNT(*) FROM information_schema.statistics "
                            + "WHERE table_schema = DATABASE() AND table_name = 'accounts' AND index_name = 'uk_accounts_email'",
                    Integer.class);
            if (count != null && count > 0) {
                jdbcTemplate.execute("ALTER TABLE accounts DROP INDEX uk_accounts_email");
                log.info("Dropped legacy uk_accounts_email index to allow multiple account types per user");
            }
        } catch (Exception ex) {
            log.warn("Skipped legacy uk_accounts_email check: {}", ex.getMessage());
        }
    }
}
