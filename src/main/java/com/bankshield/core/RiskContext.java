package com.bankshield.core;

import java.time.Instant;

/** Everything the bank knows about the payment. Customer is null when unknown; deviceFirstSeen is null for a device never seen. */
public record RiskContext(Customer customer, CustomerModel model, Instant beneficiaryAddedAt, boolean beneficiaryBlocked,
                          int otherPayersIn24h, Instant deviceFirstSeen) { }
