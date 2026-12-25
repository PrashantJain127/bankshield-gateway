package com.bankshield.core;

import static com.bankshield.core.PaymentException.Kind.*;
import static com.bankshield.core.PaymentStatus.*;

import com.bankshield.core.PaymentStore.Change;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalTime;
import java.time.ZoneId;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

/** Receives a payment, records a decision, and only then lets it reach CBS. No stored decision means no debit. */
public class PaymentService {
    private static final System.Logger LOG = System.getLogger(PaymentService.class.getName());
    private static final Set<String> CHANNELS = Set.of("MOBILE", "INTERNET", "CORPORATE"), RAILS = Set.of("NEFT", "IMPS");
    private static final Duration MODEL_AGE = Duration.ofMinutes(15);

    public record Settings(RuleSet rules, ZoneId zone, BigDecimal secondApprovalFrom, Duration stepUpValidFor,
                           Duration maxClockSkew, boolean resendWhenCbsHasNoRecord) { }

    private record CachedModel(CustomerModel model, Instant at) { }

    private final PaymentStore store;
    private final CbsClient cbs;
    private final Settings cfg;
    private final Clock clock;
    private final RiskEngine engine;
    private final Map<String, CachedModel> models = new ConcurrentHashMap<>();

    public PaymentService(PaymentStore store, CbsClient cbs, Settings cfg, Clock clock) {
        this.store = store; this.cbs = cbs; this.cfg = cfg; this.clock = clock;
        this.engine = new RiskEngine(cfg.rules(), cfg.zone());
    }

    /** Safe to retry: the same payment ID and content always returns the first decision. */
    public PaymentRecord submit(PaymentRequest in, String channelUser) {
        PaymentRequest p = validate(in);
        String hash = hash(in);
        var existing = store.find(p.paymentId());
        if (existing.isPresent()) return sameRequest(existing.get(), hash);

        RiskResult risk = decide(p);
        PaymentStatus first = switch (risk.decision()) {
            case ALLOW -> APPROVED; case STEP_UP -> STEP_UP_REQUIRED; case HOLD -> HELD; case REJECT -> REJECTED;
        };
        var rec = new PaymentRecord(p, hash, risk, first, null, null, null, null, clock.instant());
        String event = "Decision " + risk.decision() + (risk.score() == null ? "" : ", score " + risk.score()) + ", rules " + risk.ruleVersion();
        if (!store.insert(rec, channelUser, event)) return sameRequest(get(p.paymentId()), hash);
        return first == APPROVED ? push(p.paymentId()) : rec;
    }

    public PaymentRecord get(String id) {
        return store.find(id).orElseThrow(() -> new PaymentException(NOT_FOUND, "No payment with this ID"));
    }

    public List<PaymentRecord> list(PaymentStatus status) { return store.findByStatus(status, clock.instant().plusSeconds(1), 100); }

    /** The channel reports the result of the customer's extra check. */
    public PaymentRecord stepUpResult(String id, boolean passed, String user) {
        PaymentRecord p = get(id);
        if (p.status() == STEP_UP_REQUIRED && p.updatedAt().plus(cfg.stepUpValidFor()).isBefore(clock.instant())) {
            store.transition(id, STEP_UP_REQUIRED, EXPIRED, Change.NONE, "system", "Extra check expired");
            throw new PaymentException(CONFLICT, "The extra check has expired; the customer must start again");
        }
        boolean blocked = store.isBlocked(p.request().beneficiaryToken());
        move(id, STEP_UP_REQUIRED, passed && !blocked ? APPROVED : HELD, Change.NONE, user,
                !passed ? "Extra check failed" : blocked ? "Extra check passed, but the beneficiary is now on the fraud list" : "Extra check passed");
        return passed && !blocked ? push(id) : get(id);
    }

    /** First decision on a held payment. Large amounts then need a different person. */
    public PaymentRecord decideCase(String id, boolean release, String reason, String analyst) {
        PaymentRecord p = get(id);
        if (reason == null || reason.strip().length() < 10 || bytes(reason) > 500) throw new PaymentException(INVALID, "Give a reason of 10 to 500 characters (fewer in Indian scripts)");
        String action = release ? "RELEASE" : "REFUSE";
        var change = new Change(action, analyst, reason.strip(), null);
        if (p.request().amount().compareTo(cfg.secondApprovalFrom()) >= 0) {
            move(id, HELD, AWAITING_APPROVAL, change, analyst, action + " proposed: " + reason.strip());
            return get(id);
        }
        return finish(p, HELD, release, change, analyst, action + ": " + reason.strip());
    }

    public PaymentRecord approveCase(String id, boolean approve, String approver) {
        PaymentRecord p = get(id);
        if (p.status() != AWAITING_APPROVAL) throw new PaymentException(CONFLICT, "Payment is " + p.status() + ", not waiting for approval");
        if (approver.equalsIgnoreCase(p.caseBy())) throw new PaymentException(FORBIDDEN, "The approver must be a different person");
        if (!approve) { move(id, AWAITING_APPROVAL, HELD, Change.NONE, approver, "Sent back to the analyst"); return get(id); }
        return finish(p, AWAITING_APPROVAL, "RELEASE".equals(p.caseAction()), Change.NONE, approver, p.caseAction() + " approved");
    }

    private PaymentRecord finish(PaymentRecord p, PaymentStatus from, boolean release, Change change, String user, String event) {
        String id = p.request().paymentId();
        if (release && store.isBlocked(p.request().beneficiaryToken()))
            throw new PaymentException(CONFLICT, "Beneficiary is now on the fraud list; this payment can only be refused");
        move(id, from, release ? APPROVED : REFUSED, change, user, event);
        return release ? push(id) : get(id);
    }

    /** The only place that calls CBS to debit. Claiming SENDING first means two callers can never both send. */
    private PaymentRecord push(String id) {
        if (!store.transition(id, APPROVED, SENDING, Change.NONE, "system", "Sending to CBS")) return get(id);
        PaymentRequest p = get(id).request();
        CbsClient.Result r;
        try { r = cbs.post(p); }
        catch (RuntimeException e) { LOG.log(System.Logger.Level.ERROR, "CBS call failed for " + id, e); r = new CbsClient.Result(CbsClient.Outcome.UNKNOWN, null); }
        settle(p, SENDING, r);
        return get(id);
    }

    private void settle(PaymentRequest p, PaymentStatus from, CbsClient.Result r) {
        PaymentStatus to = switch (r.outcome()) { case POSTED -> POSTED; case REJECTED -> CBS_REJECTED; default -> CBS_UNKNOWN; };
        if (to == from) return;
        boolean moved = store.transition(p.paymentId(), from, to, new Change(null, null, null, r.reference() == null ? null : r.reference().substring(0, Math.min(100, r.reference().length()))), "CBS", "CBS answered " + r.outcome());
        if (moved && to == POSTED) store.addHistory(p.customerId(), p.amount().doubleValue(), hour(p.requestedAt()), p.requestedAt());
    }

    /** Scheduled. Settles payments left without a clear CBS answer, by asking CBS rather than sending again. */
    public void resolveUnfinished() {
        Instant old = clock.instant().minus(Duration.ofMinutes(2));
        for (PaymentStatus s : List.of(SENDING, CBS_UNKNOWN))
            for (PaymentRecord r : store.findByStatus(s, old, 1000)) guarded(r, () -> {
                String id = r.request().paymentId();
                CbsClient.Result ans = cbs.inquire(id);
                if (ans.outcome() == CbsClient.Outcome.NOT_FOUND && cfg.resendWhenCbsHasNoRecord()) {
                    if (store.transition(id, s, APPROVED, Change.NONE, "system", "CBS has no record; sending again")) push(id);
                } else settle(r.request(), s, ans);
            });
        for (PaymentRecord r : store.findByStatus(APPROVED, old, 1000)) guarded(r, () -> push(r.request().paymentId()));
        for (PaymentRecord r : store.findByStatus(STEP_UP_REQUIRED, clock.instant().minus(cfg.stepUpValidFor()), 1000))
            guarded(r, () -> store.transition(r.request().paymentId(), STEP_UP_REQUIRED, EXPIRED, Change.NONE, "system", "Extra check expired"));
    }

    /** One payment that cannot be settled must not stop the others. */
    private static void guarded(PaymentRecord r, Runnable step) {
        try { step.run(); }
        catch (RuntimeException e) { LOG.log(System.Logger.Level.ERROR, "Could not settle " + r.request().paymentId(), e); }
    }

    private static int bytes(String s) { return s.getBytes(StandardCharsets.UTF_8).length; }

    public long firstBrokenAuditEntry() { return store.firstBrokenAuditEntry(); }

    private RiskResult decide(PaymentRequest p) {
        Instant now = clock.instant(), seen = null;
        try {
            seen = store.beneficiarySeen(p.customerId(), p.beneficiaryToken()).orElse(null);
            Instant told = p.beneficiaryAddedAt();
            // Unknown to both sides counts as new. If both know it, the later date wins, so a re-added beneficiary is new again.
            Instant added = seen == null ? (told == null ? now : told) : told != null && told.isAfter(seen) ? told : seen;
            boolean hasDevice = p.deviceId() != null && !p.deviceId().isBlank();
            Instant device = hasDevice ? store.deviceSeen(p.customerId(), p.deviceId()).orElse(null) : null;
            var ctx = new RiskContext(store.customer(p.customerId()).orElse(null), model(p.customerId(), now), added,
                    store.isBlocked(p.beneficiaryToken()), store.otherPayers(p.beneficiaryToken(), p.customerId(), now.minus(Duration.ofHours(24))), device);
            RiskResult r = engine.assess(p, ctx);
            if (seen == null) store.rememberBeneficiary(p.customerId(), p.beneficiaryToken(), added);
            if (hasDevice && device == null) store.rememberDevice(p.customerId(), p.deviceId(), p.requestedAt());
            return r;
        } catch (RuntimeException e) {
            LOG.log(System.Logger.Level.ERROR, "Scoring failed for " + p.paymentId(), e);
            boolean known = seen != null && seen.isBefore(now.minus(Duration.ofDays(90)));
            // A failed fraud-list lookup must never lead to an automatic release.
            boolean safe = false;
            try { safe = known && !store.isBlocked(p.beneficiaryToken()); } catch (RuntimeException ignored) { }
            return engine.fallback(p.amount(), safe);
        }
    }

    private CustomerModel model(String customerId, Instant now) {
        CachedModel c = models.get(customerId);
        if (c != null && c.at().plus(MODEL_AGE).isAfter(now)) return c.model();
        var m = new CustomerModel(customerId, store.history(customerId, now.minus(Duration.ofDays(90))), cfg.rules().minHistory());
        models.put(customerId, new CachedModel(m, now));
        return m;
    }

    private PaymentRecord sameRequest(PaymentRecord r, String hash) {
        if (!r.requestHash().equals(hash)) throw new PaymentException(CONFLICT, "This payment ID was already used with different details");
        return r;
    }

    private void move(String id, PaymentStatus from, PaymentStatus to, Change c, String user, String event) {
        if (!store.transition(id, from, to, c, user, event)) throw new PaymentException(CONFLICT, "Payment is " + get(id).status() + ", so this step no longer applies");
    }

    private PaymentRequest validate(PaymentRequest p) {
        if (p == null) throw new PaymentException(INVALID, "Request body is required");
        for (String[] f : new String[][] {{"paymentId", p.paymentId()}, {"customerId", p.customerId()}, {"debitAccountToken", p.debitAccountToken()}, {"beneficiaryToken", p.beneficiaryToken()}})
            if (f[1] == null || !f[1].matches("[A-Za-z0-9_\\-]{1,64}")) throw new PaymentException(INVALID, f[0] + " must be 1 to 64 letters, digits, - or _");
        if ((p.deviceId() != null && bytes(p.deviceId()) > 128) || (p.city() != null && bytes(p.city()) > 64)) throw new PaymentException(INVALID, "deviceId or city is too long");
        if (p.channel() == null || !CHANNELS.contains(p.channel())) throw new PaymentException(INVALID, "channel must be one of " + CHANNELS);
        if (p.rail() == null || !RAILS.contains(p.rail())) throw new PaymentException(INVALID, "rail must be one of " + RAILS);
        if (!"INR".equals(p.currency())) throw new PaymentException(INVALID, "currency must be INR");
        if (p.amount() == null || p.amount().signum() <= 0 || p.amount().stripTrailingZeros().scale() > 2 || p.amount().compareTo(new BigDecimal("1000000000000")) >= 0)
            throw new PaymentException(INVALID, "amount must be above 0, with at most 2 decimals");
        Instant now = clock.instant();
        if (p.requestedAt() == null) return p.withRequestedAt(now);
        if (!cfg.maxClockSkew().isZero() && Duration.between(p.requestedAt(), now).abs().compareTo(cfg.maxClockSkew()) > 0)
            throw new PaymentException(INVALID, "requestedAt is too far from the current time");
        return p;
    }

    private double hour(Instant t) { LocalTime l = t.atZone(cfg.zone()).toLocalTime(); return l.getHour() + l.getMinute() / 60.0; }

    private static String hash(PaymentRequest p) {
        return sha256(String.join("|", p.paymentId(), p.customerId(), p.channel(), p.rail(), p.amount().stripTrailingZeros().toPlainString(), p.currency(), p.debitAccountToken(), p.beneficiaryToken()));
    }

    public static String sha256(String s) {
        try { return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(s.getBytes(StandardCharsets.UTF_8))); }
        catch (java.security.NoSuchAlgorithmException e) { throw new IllegalStateException(e); }
    }
}
