package com.banking.transactionservice.exception;

public class AccountServiceConflictException extends RuntimeException {
    public AccountServiceConflictException(String message) {
        super(message);
    }
}
