package com.banking.transactionservice.entity;

// Transaction lifecycle flow:
//   Clean path:      PENDING -> PROCESSING -> COMPLETED
//   Suspicious path: PENDING -> PROCESSING -> PENDING_VERIFICATION -> COMPLETED (verified)
//                                                                 -> FLAGGED (not verified / expired, refund via Saga)
//   Failure path:    FAILED
public enum TransactionStatus {
    PENDING,
    PROCESSING,
    PENDING_VERIFICATION,
    COMPLETED,
    FAILED,
    FLAGGED
}
