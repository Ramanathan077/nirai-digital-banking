package com.banking.accountservice.service;

import com.banking.accountservice.dto.AccountResponse;
import com.banking.accountservice.dto.CreateAccountRequest;
import com.banking.accountservice.entity.Account;
import com.banking.accountservice.entity.AccountStatus;
import com.banking.accountservice.entity.AccountType;
import com.banking.accountservice.entity.ProcessedEvent;
import com.banking.accountservice.exception.AccountNotActiveException;
import com.banking.accountservice.exception.AccountNotFoundException;
import com.banking.accountservice.exception.DuplicateAccountException;
import com.banking.accountservice.exception.InsufficientFundsException;
import com.banking.accountservice.exception.InvalidAmountException;
import com.banking.accountservice.repository.AccountRepository;
import com.banking.accountservice.repository.ProcessedEventRepository;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.security.SecureRandom;
import java.util.List;

@Service
@Slf4j
@RequiredArgsConstructor
public class AccountService {

    private final AccountRepository accountRepository;
    private final ProcessedEventRepository processedEventRepository;
    @Value("${banking.limits.savings:100000.00}")
    private BigDecimal savingsDailyLimit;
    @Value("${banking.limits.current:500000.00}")
    private BigDecimal currentDailyLimit;
    private static final SecureRandom secureRandom = new SecureRandom();

    @Transactional
    public AccountResponse createAccount(CreateAccountRequest request) {
        String normalizedEmail = request.getEmail().trim().toLowerCase(java.util.Locale.ROOT);
        log.info("Creating {} account for: {}", request.getAccountType(), normalizedEmail);

        if (accountRepository.existsByEmailIgnoreCaseAndAccountType(normalizedEmail, request.getAccountType())) {
            throw new DuplicateAccountException(
                    request.getAccountType() + " account already exists for email: " + normalizedEmail);
        }

        BigDecimal initialDeposit = validateAndNormalizeAmount(request.getInitialDeposit());

        Account account = new Account();
        account.setAccountHolderName(request.getAccountHolderName());
        account.setEmail(normalizedEmail);
        account.setPhone(request.getPhone());
        account.setAccountType(request.getAccountType());
        account.setStatus(AccountStatus.ACTIVE);
        account.setBalance(initialDeposit);
        account.setAccountNumber(generateAccountNumber());
        account.setDailyTransactionLimit(
                request.getAccountType() == AccountType.SAVINGS
                        ? savingsDailyLimit
                        : currentDailyLimit
        );

        Account savedAccount = accountRepository.save(account);
        log.info("Account created: {}", savedAccount.getAccountNumber());

        return mapToResponse(savedAccount);
    }

    private AccountResponse mapToResponse(Account account) {
        AccountResponse response = new AccountResponse();
        response.setId(account.getId());
        response.setAccountNumber(account.getAccountNumber());
        response.setAccountHolderName(account.getAccountHolderName());
        response.setEmail(account.getEmail());
        response.setPhone(account.getPhone());
        response.setAccountType(account.getAccountType());
        response.setStatus(account.getStatus());
        response.setBalance(account.getBalance());
        response.setDailyTransactionLimit(account.getDailyTransactionLimit());
        response.setCreatedAt(account.getCreatedAt());
        return response;
    }

    // Generate unique 12-digit account number
    private String generateAccountNumber() {
        String accountNumber;
        do {
            long number = secureRandom.nextLong(1_000_000_000_000L);
            accountNumber = String.format("%012d", number);
        } while (accountRepository.existsByAccountNumber(accountNumber));

        return accountNumber;
    }

    // List accounts belonging to the authenticated caller, or all accounts for ADMIN
    @Transactional(readOnly = true)
    public List<AccountResponse> listAccountsForCaller(String subject, String role) {
        List<Account> accounts = "ADMIN".equals(role)
                ? accountRepository.findAllByOrderByCreatedAtDesc()
                : accountRepository.findAllByEmailIgnoreCaseOrderByCreatedAtDesc(subject.trim());
        return accounts.stream().map(this::mapToResponse).toList();
    }

    // Get account by account number
    @Transactional(readOnly = true)
    public AccountResponse getAccount(String accountNumber) {
        Account account = accountRepository.findByAccountNumber(accountNumber)
                .orElseThrow(() -> new AccountNotFoundException("Account not found: " + accountNumber));
        return mapToResponse(account);
    }

    // Get account balance
    @Transactional(readOnly = true)
    public BigDecimal getBalance(String accountNumber) {
        Account account = accountRepository.findByAccountNumber(accountNumber)
                .orElseThrow(() -> new AccountNotFoundException("Account not found: " + accountNumber));
        return account.getBalance();
    }

    // Block account (called by Fraud Detection / Transaction Service via Kafka)
    @Transactional
    public void blockAccount(String accountNumber) {
        log.info("Blocking account: {}", accountNumber);
        Account account = accountRepository.findByAccountNumberForUpdate(accountNumber)
                .orElseThrow(() -> new AccountNotFoundException("Account not found: " + accountNumber));
        if (account.getStatus() == AccountStatus.CLOSED) {
            throw new AccountNotActiveException("Cannot block closed account: " + accountNumber);
        }
        if (account.getStatus() == AccountStatus.BLOCKED) {
            log.info("Account already blocked: {}", accountNumber);
            return;
        }
        account.setStatus(AccountStatus.BLOCKED);
        accountRepository.save(account);
        log.info("Account blocked: {}", accountNumber);
    }

    @Transactional
    public void unblockAccount(String accountNumber) {
        log.info("Unblocking account: {}", accountNumber);
        Account account = accountRepository.findByAccountNumberForUpdate(accountNumber)
                .orElseThrow(() -> new AccountNotFoundException("Account not found: " + accountNumber));
        if (account.getStatus() == AccountStatus.CLOSED) {
            throw new AccountNotActiveException("Cannot unblock closed account: " + accountNumber);
        }
        if (account.getStatus() == AccountStatus.ACTIVE) {
            return;
        }
        account.setStatus(AccountStatus.ACTIVE);
        accountRepository.save(account);
        log.info("Account unblocked: {}", accountNumber);
    }

    // Deduct balance from sender account (called by Transaction Service) and return pre-debit balance
    @Transactional
    public BigDecimal deductBalance(String accountNumber, BigDecimal amount) {
        BigDecimal normalizedAmount = validateAndNormalizeAmount(amount);
        log.info("Deducting balance {} from account {}", normalizedAmount, accountNumber);

        Account account = accountRepository.findByAccountNumberForUpdate(accountNumber)
                .orElseThrow(() -> new AccountNotFoundException("Account not found: " + accountNumber));

        if (account.getStatus() != AccountStatus.ACTIVE) {
            throw new AccountNotActiveException("Account is not active: " + accountNumber);
        }

        if (normalizedAmount.compareTo(account.getDailyTransactionLimit()) > 0) {
            throw new InvalidAmountException(
                    "Transfer amount exceeds daily transaction limit of " + account.getDailyTransactionLimit());
        }

        if (account.getBalance().compareTo(normalizedAmount) < 0) {
            throw new InsufficientFundsException("Insufficient funds for account: " + accountNumber);
        }

        BigDecimal previousBalance = account.getBalance();
        account.setBalance(previousBalance.subtract(normalizedAmount));
        accountRepository.save(account);
        log.info("Balance updated. New balance: {}", account.getBalance());
        return previousBalance;
    }

    // Credit balance (used for Saga refunds; permits BLOCKED accounts so async fraud blocks don't fail refunds)
    @Transactional
    public void creditBalance(String accountNumber, BigDecimal amount) {
        BigDecimal normalizedAmount = validateAndNormalizeAmount(amount);
        log.info("Crediting {} to account {}", normalizedAmount, accountNumber);

        Account account = accountRepository.findByAccountNumberForUpdate(accountNumber)
                .orElseThrow(() -> new AccountNotFoundException("Account not found: " + accountNumber));

        if (account.getStatus() == AccountStatus.CLOSED) {
            throw new AccountNotActiveException("Cannot credit closed account: " + accountNumber);
        }

        account.setBalance(account.getBalance().add(normalizedAmount));
        accountRepository.save(account);
        log.info("Balance credited. New balance: {}", account.getBalance());
    }

    // Idempotent credit for completed transfer events consumed from Kafka
    @Transactional
    public boolean creditReceiverForTransaction(String transactionId, String receiverAccountNumber, BigDecimal amount) {
        if (transactionId == null || transactionId.isBlank()) {
            throw new InvalidAmountException("Transaction ID is required for idempotent credit");
        }
        BigDecimal normalizedAmount = validateAndNormalizeAmount(amount);

        Account account = accountRepository.findByAccountNumberForUpdate(receiverAccountNumber)
                .orElseThrow(() -> new AccountNotFoundException("Account not found: " + receiverAccountNumber));

        if (processedEventRepository.existsById(transactionId)) {
            log.info("Duplicate transaction.completed event skipped: {}", transactionId);
            return false;
        }

        if (account.getStatus() != AccountStatus.ACTIVE) {
            throw new AccountNotActiveException("Receiver account is not active: " + receiverAccountNumber);
        }

        processedEventRepository.save(new ProcessedEvent(transactionId));
        account.setBalance(account.getBalance().add(normalizedAmount));
        accountRepository.save(account);
        log.info("Idempotently credited {} to receiver {} for transaction {}",
                normalizedAmount, receiverAccountNumber, transactionId);
        return true;
    }

    private BigDecimal validateAndNormalizeAmount(BigDecimal amount) {
        if (amount == null || amount.compareTo(BigDecimal.ZERO) <= 0) {
            throw new InvalidAmountException("Amount must be positive");
        }
        if (amount.stripTrailingZeros().scale() > 2) {
            throw new InvalidAmountException("Amount must have at most 2 decimal places");
        }
        return amount.setScale(2, RoundingMode.UNNECESSARY);
    }
}
