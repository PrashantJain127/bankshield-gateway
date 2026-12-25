package com.bankshield.core;

import java.math.BigDecimal;
import java.time.Instant;

/**
 * A payment as the channel's server sends it. Account and beneficiary numbers arrive as tokens, never in clear.
 * The server must set customerId and remoteAccessActive itself, never copy them from the customer's browser.
 */
public record PaymentRequest(
        String paymentId, String customerId, String channel, String rail,
        BigDecimal amount, String currency,
        String debitAccountToken, String beneficiaryToken, Instant beneficiaryAddedAt,
        Instant requestedAt, String deviceId, String city, Boolean remoteAccessActive) {

    public PaymentRequest { remoteAccessActive = Boolean.TRUE.equals(remoteAccessActive); }

    PaymentRequest withRequestedAt(Instant t) {
        return new PaymentRequest(paymentId, customerId, channel, rail, amount, currency, debitAccountToken,
                beneficiaryToken, beneficiaryAddedAt, t, deviceId, city, remoteAccessActive);
    }
}
