package com.bankshield.core;

import java.math.BigDecimal;
import java.time.Duration;
import java.time.LocalTime;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.List;

/** Fixed rules first, then the score. Only a fixed rule can reject; the AI score can at most hold. */
public final class RiskEngine {
    private final RuleSet rules;
    private final ZoneId zone;

    public RiskEngine(RuleSet rules, ZoneId zone) { this.rules = rules; this.zone = zone; }

    public RiskResult assess(PaymentRequest p, RiskContext c) {
        if (c.beneficiaryBlocked()) return fixed(Decision.REJECT, "BLOCKED_BENEFICIARY", "Beneficiary is on the bank's confirmed fraud list");
        if (c.customer() == null) return fixed(Decision.HOLD, "UNKNOWN_CUSTOMER", "Customer is not set up in BankShield");
        if (c.customer().disabledChannels().contains(p.channel())) return fixed(Decision.REJECT, "CHANNEL_DISABLED", "Customer has switched off this channel");
        if (p.amount().compareTo(c.customer().paymentLimit()) > 0) return fixed(Decision.REJECT, "OVER_LIMIT", "Amount is over the customer's payment limit");

        List<Signal> s = new ArrayList<>();
        if (c.otherPayersIn24h() >= rules.payersIn24h())
            s.add(new Signal("MANY_PAYERS", rules.manyPayers(), c.otherPayersIn24h() + " other customers paid this beneficiary in 24 hours"));
        if (p.remoteAccessActive())
            s.add(new Signal("REMOTE_ACCESS", rules.remoteAccess(), "Screen-sharing or remote-access app is active"));
        Duration age = Duration.between(c.beneficiaryAddedAt(), p.requestedAt());
        if (age.toHours() < 24)
            s.add(new Signal("NEW_BENEFICIARY", rules.newBeneficiary(), "Beneficiary added " + Math.max(0, age.toMinutes()) + " minutes before the payment"));
        if (c.deviceFirstSeen() == null || Duration.between(c.deviceFirstSeen(), p.requestedAt()).toHours() < 72)
            s.add(new Signal("NEW_DEVICE", rules.newDevice(), "Device not seen before, or first seen under 72 hours ago"));

        LocalTime t = p.requestedAt().atZone(zone).toLocalTime();
        double hour = t.getHour() + t.getMinute() / 60.0, amount = p.amount().doubleValue();
        CustomerModel m = c.model();
        boolean oddCity = p.city() != null && c.customer().usualCity() != null && !p.city().equalsIgnoreCase(c.customer().usualCity());
        if (m.ready()) {
            double times = amount / m.medianAmount;
            if (times > rules.amountMultiple())
                s.add(new Signal("HIGH_AMOUNT", rules.highAmount(), String.format("%.0f times the customer's usual amount", times)));
            if (oddCity || hour < m.hourFrom || hour > m.hourTo)
                s.add(new Signal("UNUSUAL_HOUR_OR_CITY", rules.unusualHourOrCity(), "Outside the customer's usual hours or city"));
            double a = m.anomaly(amount, hour);
            int pts = (int) Math.round(rules.anomalyMax() * Math.min(1, Math.max(0, (a - 0.55) / 0.2)));
            if (pts > 0) s.add(new Signal("ANOMALY_MODEL", pts, String.format("Model score %.2f; 0.55 or less is normal", a)));
        } else {
            if (oddCity) s.add(new Signal("UNUSUAL_HOUR_OR_CITY", rules.unusualHourOrCity(), "Outside the customer's usual city"));
            if (p.amount().compareTo(rules.lowValueLimit()) > 0)
                s.add(new Signal("SHORT_HISTORY", rules.shortHistory(), "Too few past payments to judge this amount"));
        }
        int score = Math.min(100, s.stream().mapToInt(Signal::points).sum());
        Decision d = score >= rules.holdFrom() ? Decision.HOLD : score >= rules.stepUpFrom() ? Decision.STEP_UP : Decision.ALLOW;
        return new RiskResult(d, score, List.copyOf(s), rules.version());
    }

    /** Used when scoring fails: hold everything. The caller may allow a low-value payment to a known beneficiary. */
    RiskResult fallback(BigDecimal amount, boolean longKnownBeneficiary) {
        return longKnownBeneficiary && amount.compareTo(rules.lowValueLimit()) <= 0
                ? fixed(Decision.ALLOW, "FALLBACK_LOW_VALUE", "Scoring failed; low value to a long-known beneficiary")
                : fixed(Decision.HOLD, "FALLBACK_HOLD", "Scoring failed; held for review");
    }

    private RiskResult fixed(Decision d, String code, String reason) {
        return new RiskResult(d, null, List.of(new Signal(code, 0, reason)), rules.version());
    }
}
