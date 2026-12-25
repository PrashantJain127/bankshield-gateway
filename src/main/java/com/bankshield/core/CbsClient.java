package com.bankshield.core;

/** The core banking system. Implementations must not throw for business refusals. */
public interface CbsClient {
    enum Outcome { POSTED, REJECTED, NOT_FOUND, UNKNOWN }

    record Result(Outcome outcome, String reference) { }

    /** Debit and send. CBS must treat the payment ID as unique, so the same ID can never debit twice. */
    Result post(PaymentRequest payment);

    /** What happened to this payment ID? */
    Result inquire(String paymentId);
}
