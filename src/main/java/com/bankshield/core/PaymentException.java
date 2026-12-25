package com.bankshield.core;

public class PaymentException extends RuntimeException {
    public enum Kind { INVALID, NOT_FOUND, CONFLICT, FORBIDDEN }
    private final Kind kind;

    public PaymentException(Kind kind, String message) { super(message); this.kind = kind; }

    public Kind kind() { return kind; }
}
