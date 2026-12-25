package com.bankshield.core;

import java.time.Instant;
import java.util.List;
import java.util.Optional;

/** Storage. Every status change and its audit entry are written in one database transaction. */
public interface PaymentStore {
    /** Returns false if the payment ID already exists. */
    boolean insert(PaymentRecord p, String actor, String event);

    Optional<PaymentRecord> find(String paymentId);

    List<PaymentRecord> findByStatus(PaymentStatus status, Instant updatedBefore, int max);

    /** Moves the payment only if it is still in {@code from}. Null values leave the stored ones unchanged. */
    boolean transition(String paymentId, PaymentStatus from, PaymentStatus to, Change change, String actor, String event);

    record Change(String caseAction, String caseBy, String caseReason, String cbsReference) {
        static final Change NONE = new Change(null, null, null, null);
    }

    Optional<Customer> customer(String id);
    List<double[]> history(String customerId, Instant since);
    void addHistory(String customerId, double amount, double hour, Instant at);
    boolean isBlocked(String beneficiaryToken);
    int otherPayers(String beneficiaryToken, String customerId, Instant since);
    Optional<Instant> beneficiarySeen(String customerId, String beneficiaryToken);
    Optional<Instant> deviceSeen(String customerId, String deviceId);
    void rememberBeneficiary(String customerId, String beneficiaryToken, Instant addedAt);
    void rememberDevice(String customerId, String deviceId, Instant firstSeen);

    /** Returns 0 when the audit chain is intact, or the number of the first broken entry. */
    long firstBrokenAuditEntry();
}
