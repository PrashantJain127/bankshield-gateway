package com.bankshield.core;

import java.math.BigDecimal;

/** Points and thresholds. Starting values only: calibrate them on the bank's own payments. */
public record RuleSet(
        String version, int stepUpFrom, int holdFrom,
        int manyPayers, int remoteAccess, int newBeneficiary, int highAmount, int newDevice,
        int unusualHourOrCity, int anomalyMax, int shortHistory,
        int payersIn24h, double amountMultiple, int minHistory, BigDecimal lowValueLimit) {

    public RuleSet {
        if (version == null || version.isBlank()) throw new IllegalArgumentException("Rule version is required");
        if (stepUpFrom <= 0 || holdFrom <= stepUpFrom) throw new IllegalArgumentException("Hold must start above step-up, and step-up above 0");
        if (minHistory < 10 || lowValueLimit == null) throw new IllegalArgumentException("minHistory must be 10 or more, and lowValueLimit is required");
    }

    public static RuleSet starting() {
        return new RuleSet("r1.0", 30, 60, 25, 25, 20, 20, 20, 10, 20, 30, 10, 5, 30, new BigDecimal("10000"));
    }
}
