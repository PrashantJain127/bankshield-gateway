package com.bankshield.core;

import java.time.Instant;

/** A stored payment with its decision and current status. */
public record PaymentRecord(PaymentRequest request, String requestHash, RiskResult risk, PaymentStatus status,
                            String caseAction, String caseBy, String caseReason, String cbsReference, Instant updatedAt) { }
