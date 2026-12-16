package com.banking.accountservice.service;

import com.banking.accountservice.dto.CreateAccountRequest;
import com.banking.accountservice.entity.Account;
import com.banking.accountservice.entity.AccountStatus;
import com.banking.accountservice.entity.AccountType;
import com.banking.accountservice.entity.BankUser;
import com.banking.accountservice.entity.ProcessedEvent;
import com.banking.accountservice.exception.AccountNotActiveException;
import com.banking.accountservice.exception.AccountNotFoundException;
import com.banking.accountservice.exception.DuplicateAccountException;
import com.banking.accountservice.exception.InsufficientFundsException;
import com.banking.accountservice.exception.InvalidAmountException;
import com.banking.accountservice.repository.AccountRepository;
import com.banking.accountservice.repository.BankUserRepository;
import com.banking.accountservice.repository.ProcessedEventRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.web.server.ResponseStatusException;

import java.math.BigDecimal;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.CompletableFuture;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class AccountServiceTest {

    @Mock
    private AccountRepository accountRepository;

    @Mock
    private ProcessedEventRepository processedEventRepository;

    @Mock
    private KafkaTemplate<String, Object> kafkaTemplate;

    @InjectMocks
    private AccountService accountService;

    private Account activeAccount;

    @BeforeEach
    void setUp() {
        activeAccount = new Account();
        activeAccount.setId("acc-1");
        activeAccount.setAccountNumber("000000000001");
        activeAccount.setAccountType(AccountType.SAVINGS);
        activeAccount.setStatus(AccountStatus.ACTIVE);
        activeAccount.setBalance(new BigDecimal("1000.00"));
        activeAccount.setDailyTransactionLimit(new BigDecimal("100000.00"));
    }

    @Test
    void deductBalanceReturnsPreviousBalanceAndUpdatesAtomicallyWithLock() {
        when(accountRepository.findByAccountNumberForUpdate("000000000001"))
                .thenReturn(Optional.of(activeAccount));

        BigDecimal previous = accountService.deductBalance("000000000001", new BigDecimal("250.00"));

        assertEquals(new BigDecimal("1000.00"), previous);
        assertEquals(new BigDecimal("750.00"), activeAccount.getBalance());
        verify(accountRepository).save(activeAccount);
    }

    @Test
    void deductBalanceRejectsNegativeOrSubCentAmount() {
        assertThrows(InvalidAmountException.class,
                () -> accountService.deductBalance("000000000001", new BigDecimal("-100.00")));
        assertThrows(InvalidAmountException.class,
                () -> accountService.deductBalance("000000000001", new BigDecimal("10.005")));
    }

    @Test
    void deductBalanceRejectsInsufficientFundsAndExceedingDailyLimit() {
        activeAccount.setDailyTransactionLimit(new BigDecimal("500.00"));
        when(accountRepository.findByAccountNumberForUpdate("000000000001"))
                .thenReturn(Optional.of(activeAccount));

        assertThrows(InvalidAmountException.class,
                () -> accountService.deductBalance("000000000001", new BigDecimal("600.00")));

        activeAccount.setDailyTransactionLimit(new BigDecimal("100000.00"));
        assertThrows(InsufficientFundsException.class,
                () -> accountService.deductBalance("000000000001", new BigDecimal("1500.00")));
    }

    @Test
    void creditBalanceAllowsBlockedRefundButRejectsClosedAccount() {
        activeAccount.setStatus(AccountStatus.BLOCKED);
        when(accountRepository.findByAccountNumberForUpdate("000000000001"))
                .thenReturn(Optional.of(activeAccount));

        accountService.creditBalance("000000000001", new BigDecimal("100.00"));
        assertEquals(new BigDecimal("1100.00"), activeAccount.getBalance());

        activeAccount.setStatus(AccountStatus.CLOSED);
        assertThrows(AccountNotActiveException.class,
                () -> accountService.creditBalance("000000000001", new BigDecimal("100.00")));
    }

    @Test
    void creditReceiverForTransactionIsIdempotent() {
        when(accountRepository.findByAccountNumberForUpdate("000000000001"))
                .thenReturn(Optional.of(activeAccount));
        when(processedEventRepository.existsById("tx-1")).thenReturn(false).thenReturn(true);

        assertTrue(accountService.creditReceiverForTransaction("tx-1", "000000000001", new BigDecimal("100.00")));
        assertFalse(accountService.creditReceiverForTransaction("tx-1", "000000000001", new BigDecimal("100.00")));

        assertEquals(new BigDecimal("1100.00"), activeAccount.getBalance());
        verify(processedEventRepository).save(any(ProcessedEvent.class));
    }

    @Test
    void consumerPublishesCreditFailedWhenReceiverAccountMissing() {
        AccountService mockService = org.mockito.Mockito.mock(AccountService.class);
        AccountEventConsumer consumer = new AccountEventConsumer(mockService, kafkaTemplate);

        when(mockService.creditReceiverForTransaction("tx-99", "999999999999", new BigDecimal("50.00")))
                .thenThrow(new AccountNotFoundException("Account not found: 999999999999"));
        when(kafkaTemplate.send(eq("transaction.credit.failed"), eq("tx-99"), any()))
                .thenReturn(CompletableFuture.completedFuture(null));

        consumer.consumeTransactionCompleted(Map.of(
                "transactionId", "tx-99",
                "receiverAccountNumber", "999999999999",
                "amount", "50.00"
        ));

        verify(kafkaTemplate).send(eq("transaction.credit.failed"), eq("tx-99"), any());
        verify(mockService, never()).creditBalance(any(), any());
    }

    @Test
    void listAccountsScopesCustomerToOwnEmailAndAllowsAdminAll() {
        Account other = new Account();
        other.setId("acc-2");
        other.setAccountNumber("000000000002");
        other.setEmail("other@example.com");
        activeAccount.setEmail("alice@example.com");

        when(accountRepository.findAllByEmailIgnoreCaseOrderByCreatedAtDesc("alice@example.com"))
                .thenReturn(java.util.List.of(activeAccount));
        when(accountRepository.findAllByOrderByCreatedAtDesc())
                .thenReturn(java.util.List.of(activeAccount, other));

        assertEquals(1, accountService.listAccountsForCaller(" alice@example.com ", "CUSTOMER").size());
        assertEquals(2, accountService.listAccountsForCaller("admin@example.com", "ADMIN").size());
    }

    @Test
    void consumerCreditsAccountIdempotentlyOnPaymentCompleted() {
        AccountService mockService = org.mockito.Mockito.mock(AccountService.class);
        AccountEventConsumer consumer = new AccountEventConsumer(mockService, kafkaTemplate);

        consumer.consumePaymentCompleted(Map.of(
                "paymentId", "pay-123",
                "accountNumber", "000000000001",
                "amount", "250.00"
        ));

        verify(mockService).creditReceiverForTransaction("pay:pay-123", "000000000001", new BigDecimal("250.00"));
    }

    @Test
    void createAccountAllowsMultipleTypesPerUserButRejectsSameTypeDuplicate() {
        ReflectionTestUtils.setField(accountService, "savingsDailyLimit", new BigDecimal("100000.00"));
        ReflectionTestUtils.setField(accountService, "currentDailyLimit", new BigDecimal("500000.00"));

        when(accountRepository.existsByEmailIgnoreCaseAndAccountType("alice@example.com", AccountType.CURRENT))
                .thenReturn(false);
        when(accountRepository.existsByEmailIgnoreCaseAndAccountType("alice@example.com", AccountType.SAVINGS))
                .thenReturn(true);
        when(accountRepository.existsByAccountNumber(any())).thenReturn(false);
        when(accountRepository.save(any(Account.class))).thenAnswer(inv -> inv.getArgument(0));

        var created = accountService.createAccount(new CreateAccountRequest(
                "Alice", "Alice@Example.com", "+910000000010", AccountType.CURRENT, new BigDecimal("500.00")));
        assertEquals(AccountType.CURRENT, created.getAccountType());
        assertEquals("alice@example.com", created.getEmail());

        assertThrows(DuplicateAccountException.class, () -> accountService.createAccount(new CreateAccountRequest(
                "Alice", "alice@example.com", "+910000000010", AccountType.SAVINGS, new BigDecimal("500.00"))));
    }

    @Test
    @SuppressWarnings("unchecked")
    void demoSandboxSeedsAndHealsBlockedSandboxAccount() {
        BankUserRepository userRepo = org.mockito.Mockito.mock(BankUserRepository.class);
        ObjectProvider<JdbcTemplate> jdbcProvider = org.mockito.Mockito.mock(ObjectProvider.class);
        DemoSandboxService sandboxService = new DemoSandboxService(userRepo, accountRepository, jdbcProvider);

        ReflectionTestUtils.setField(sandboxService, "demoMode", false);
        assertThrows(ResponseStatusException.class, sandboxService::ensureSandboxReady);

        ReflectionTestUtils.setField(sandboxService, "demoMode", true);
        ReflectionTestUtils.setField(sandboxService, "savingsDailyLimit", new BigDecimal("100000.00"));
        ReflectionTestUtils.setField(sandboxService, "currentDailyLimit", new BigDecimal("500000.00"));

        BankUser existingUser = new BankUser();
        existingUser.setEmail(DemoSandboxService.SANDBOX_USER_EMAIL);
        existingUser.setRole("CUSTOMER");
        when(userRepo.findById(DemoSandboxService.SANDBOX_USER_EMAIL)).thenReturn(Optional.of(existingUser));

        Account blockedSandbox = new Account();
        blockedSandbox.setAccountNumber(DemoSandboxService.SANDBOX_PRIMARY_ACCOUNT);
        blockedSandbox.setStatus(AccountStatus.BLOCKED);
        blockedSandbox.setBalance(new BigDecimal("10.00"));
        when(accountRepository.findByAccountNumber(DemoSandboxService.SANDBOX_PRIMARY_ACCOUNT))
                .thenReturn(Optional.of(blockedSandbox));
        when(accountRepository.findByAccountNumber(DemoSandboxService.SANDBOX_SAVINGS_ACCOUNT))
                .thenReturn(Optional.empty());
        when(accountRepository.findByAccountNumber(DemoSandboxService.COUNTERPARTY_ACCOUNT))
                .thenReturn(Optional.empty());
        when(accountRepository.save(any(Account.class))).thenAnswer(inv -> inv.getArgument(0));

        BankUser result = sandboxService.ensureSandboxReady();
        assertEquals(DemoSandboxService.SANDBOX_USER_EMAIL, result.getEmail());
        assertEquals(AccountStatus.ACTIVE, blockedSandbox.getStatus());
        assertEquals(new BigDecimal("50000.00"), blockedSandbox.getBalance());
    }
}
