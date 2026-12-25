package com.bankshield;

import static com.bankshield.core.PaymentStatus.*;
import static org.junit.jupiter.api.Assertions.*;

import com.bankshield.cbs.DemoCbsClient;
import com.bankshield.core.*;
import com.bankshield.jdbc.JdbcPaymentStore;
import java.lang.reflect.Proxy;
import java.math.BigDecimal;
import java.time.*;
import java.util.*;
import java.util.concurrent.*;
import javax.sql.DataSource;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

class PaymentServiceTest {
    static final ZoneId IST = ZoneId.of("Asia/Kolkata");
    DataSource ds; JdbcPaymentStore store; DemoCbsClient cbs; PaymentService svc; Duration ahead = Duration.ZERO;

    final Clock clock = new Clock() {
        public ZoneId getZone() { return IST; }
        public Clock withZone(ZoneId z) { return this; }
        public Instant instant() { return Instant.now().plus(ahead); }
    };

    @BeforeEach void setUp() throws Exception {
        ds = TestDb.open(); store = new JdbcPaymentStore(ds); DemoData.load(ds, store); cbs = new DemoCbsClient(); svc = service(store, cbs, false);
    }

    PaymentService service(PaymentStore s, CbsClient c, boolean resend) {
        return new PaymentService(s, c, new PaymentService.Settings(RuleSet.starting(), IST, new BigDecimal("200000"), Duration.ofMinutes(10), Duration.ZERO, resend), clock);
    }

    static Instant at(int h, int m) { return LocalDate.now(IST).atTime(h, m).atZone(IST).toInstant(); }

    static PaymentRequest pay(String id, String amount, String ben, String device, Instant t) {
        return new PaymentRequest(id, "CUST1", "MOBILE", "IMPS", new BigDecimal(amount), "INR", "acc_1", ben, null, t, device, "Kochi", false);
    }
    static PaymentRequest usual(String id) { return pay(id, "9000", "ben_landlord", "dev_usual", at(11, 0)); }
    static PaymentRequest takeover(String id) { return pay(id, "480000", "ben_new", "dev_new", at(2, 10)); }

    static PaymentException.Kind fails(Runnable r) { return assertThrows(PaymentException.class, r::run).kind(); }

    @Test void usualPaymentReachesCbs() {
        var r = svc.submit(usual("P1"), "channel");
        assertEquals(POSTED, r.status()); assertEquals(Decision.ALLOW, r.risk().decision()); assertNotNull(r.cbsReference()); assertEquals(1, cbs.debits());
    }

    @Test void takeoverIsHeldAndNothingIsDebited() {
        var r = svc.submit(takeover("P1"), "channel");
        assertEquals(HELD, r.status()); assertTrue(r.risk().score() >= 60); assertEquals(0, cbs.debits());
        var codes = r.risk().signals().stream().map(Signal::code).toList();
        assertTrue(codes.containsAll(List.of("NEW_BENEFICIARY", "HIGH_AMOUNT", "NEW_DEVICE", "UNUSUAL_HOUR_OR_CITY")), codes.toString());
    }

    @Test void fixedRulesReject() {
        assertEquals(REJECTED, svc.submit(pay("P1", "500", "ben_blocked", "dev_usual", at(11, 0)), "channel").status());
        assertEquals(REJECTED, svc.submit(pay("P2", "500000.01", "ben_landlord", "dev_usual", at(11, 0)), "channel").status());
        assertEquals(REJECTED, svc.submit(new PaymentRequest("P3", "CUST2", "INTERNET", "NEFT", BigDecimal.TEN, "INR", "acc_2", "ben_landlord", null, null, "dev_usual", null, false), "channel").status());
        assertEquals(0, cbs.debits());
    }

    @Test void unknownCustomerIsHeld() {
        var p = new PaymentRequest("P1", "NOBODY", "MOBILE", "NEFT", BigDecimal.TEN, "INR", "acc_9", "ben_x", null, null, null, null, false);
        assertEquals(HELD, svc.submit(p, "channel").status());
    }

    @Test void stepUpPassPostsAndFailHolds() {
        for (String id : List.of("P1", "P2")) assertEquals(STEP_UP_REQUIRED, svc.submit(pay(id, "8500", "ben_" + id, "dev_" + id, at(18, 30)), "channel").status());
        assertEquals(0, cbs.debits());
        assertEquals(POSTED, svc.stepUpResult("P1", true, "channel").status());
        assertEquals(HELD, svc.stepUpResult("P2", false, "channel").status());
        assertEquals(PaymentException.Kind.CONFLICT, fails(() -> svc.stepUpResult("P2", true, "channel")));
        assertEquals(1, cbs.debits());
    }

    @Test void lateStepUpExpires() {
        svc.submit(pay("P1", "8500", "ben_n", "dev_n", at(18, 30)), "channel");
        ahead = Duration.ofMinutes(11);
        assertEquals(PaymentException.Kind.CONFLICT, fails(() -> svc.stepUpResult("P1", true, "channel")));
        assertEquals(EXPIRED, svc.get("P1").status()); assertEquals(0, cbs.debits());
    }

    @Test void largeReleaseNeedsADifferentPerson() {
        svc.submit(takeover("P1"), "channel");
        assertEquals(PaymentException.Kind.INVALID, fails(() -> svc.decideCase("P1", true, "ok", "asha")));
        assertEquals(AWAITING_APPROVAL, svc.decideCase("P1", true, "Customer confirmed by phone", "asha").status());
        assertEquals(0, cbs.debits());
        assertEquals(PaymentException.Kind.FORBIDDEN, fails(() -> svc.approveCase("P1", true, "ASHA")));
        assertEquals(POSTED, svc.approveCase("P1", true, "vikram").status());
        assertEquals(PaymentException.Kind.CONFLICT, fails(() -> svc.approveCase("P1", true, "vikram")));
        assertEquals(1, cbs.debits());
    }

    @Test void refusedPaymentIsNeverDebited() {
        svc.submit(takeover("P1"), "channel"); svc.decideCase("P1", false, "Customer did not make this", "asha");
        assertEquals(REFUSED, svc.approveCase("P1", true, "vikram").status()); assertEquals(0, cbs.debits());
    }

    @Test void beneficiaryBlockedDuringReviewCannotBeReleased() throws Exception {
        svc.submit(pay("P1", "150000", "ben_new", "dev_new", at(2, 10)), "channel");
        try (var c = ds.getConnection(); var s = c.createStatement()) { s.executeUpdate("INSERT INTO bs_blocked_beneficiary (beneficiary_token, reason) VALUES ('ben_new', 'x')"); }
        assertEquals(PaymentException.Kind.CONFLICT, fails(() -> svc.decideCase("P1", true, "Customer confirmed by phone", "asha")));
        assertEquals(HELD, svc.get("P1").status()); assertEquals(0, cbs.debits());
    }

    @Test void beneficiaryBlockedBeforeStepUpIsHeld() throws Exception {
        svc.submit(pay("P1", "8500", "ben_n", "dev_n", at(18, 30)), "channel");
        try (var c = ds.getConnection(); var s = c.createStatement()) { s.executeUpdate("INSERT INTO bs_blocked_beneficiary (beneficiary_token, reason) VALUES ('ben_n', 'x')"); }
        assertEquals(HELD, svc.stepUpResult("P1", true, "channel").status()); assertEquals(0, cbs.debits());
    }

    @Test void oneFailingPaymentDoesNotStopTheOthers() {
        for (String id : List.of("P1", "P2", "P3")) svc.submit(pay(id, "9000.02", "ben_landlord", "dev_usual", at(11, 0)), "channel");
        CbsClient partly = new CbsClient() {
            public Result post(PaymentRequest p) { return cbs.post(p); }
            public Result inquire(String id) { if (id.equals("P1")) throw new IllegalStateException("bad answer"); return cbs.inquire(id); }
        };
        ahead = Duration.ofMinutes(3); service(store, partly, false).resolveUnfinished();
        assertEquals(CBS_UNKNOWN, svc.get("P1").status()); assertEquals(POSTED, svc.get("P2").status()); assertEquals(POSTED, svc.get("P3").status());
    }

    @Test void retryReturnsFirstDecisionAndChangedDetailsAreRefused() {
        svc.submit(usual("P1"), "channel"); assertEquals(POSTED, svc.submit(usual("P1"), "channel").status()); assertEquals(1, cbs.debits());
        assertEquals(PaymentException.Kind.CONFLICT, fails(() -> svc.submit(pay("P1", "9001", "ben_landlord", "dev_usual", at(11, 0)), "channel")));
    }

    @Test void parallelRetriesDebitOnce() throws Exception {
        var calls = new java.util.concurrent.atomic.AtomicInteger();
        CbsClient slow = new CbsClient() {
            public Result post(PaymentRequest p) { calls.incrementAndGet(); try { Thread.sleep(50); } catch (InterruptedException e) { throw new IllegalStateException(e); } return cbs.post(p); }
            public Result inquire(String id) { return cbs.inquire(id); }
        };
        var s = service(store, slow, false);
        try (var pool = Executors.newFixedThreadPool(8)) {
            var f = new ArrayList<Future<PaymentRecord>>();
            for (int i = 0; i < 24; i++) f.add(pool.submit(() -> s.submit(usual("SAME"), "channel")));
            for (var x : f) x.get(30, TimeUnit.SECONDS);
        }
        assertEquals(1, calls.get()); assertEquals(POSTED, s.get("SAME").status()); assertEquals(0, s.firstBrokenAuditEntry());
    }

    @Test void lostCbsAnswerIsSettledByAskingNotResending() {
        assertEquals(CBS_UNKNOWN, svc.submit(pay("P1", "9000.02", "ben_landlord", "dev_usual", at(11, 0)), "channel").status());
        ahead = Duration.ofMinutes(3); svc.resolveUnfinished();
        assertEquals(POSTED, svc.get("P1").status()); assertEquals(1, cbs.debits());
    }

    @Test void noCbsRecordIsNotResentUnlessTurnedOn() {
        CbsClient down = new CbsClient() {
            public Result post(PaymentRequest p) { throw new IllegalStateException("no connection"); }
            public Result inquire(String id) { return new Result(Outcome.NOT_FOUND, null); }
        };
        assertEquals(CBS_UNKNOWN, service(store, down, false).submit(usual("P1"), "channel").status());
        ahead = Duration.ofMinutes(3); svc.resolveUnfinished();
        assertEquals(CBS_UNKNOWN, svc.get("P1").status()); assertEquals(0, cbs.debits());
        service(store, cbs, true).resolveUnfinished();
        assertEquals(POSTED, svc.get("P1").status()); assertEquals(1, cbs.debits());
    }

    @Test void cbsRefusalIsRecorded() { assertEquals(CBS_REJECTED, svc.submit(pay("P1", "9000.01", "ben_landlord", "dev_usual", at(11, 0)), "channel").status()); }

    @Test void whenScoringFailsOnlySafeLowValuePaymentsPass() {
        PaymentStore broken = (PaymentStore) Proxy.newProxyInstance(getClass().getClassLoader(), new Class<?>[] {PaymentStore.class}, (o, m, a) -> {
            if (m.getName().equals("history")) throw new IllegalStateException("history not available");
            try { return m.invoke(store, a); } catch (java.lang.reflect.InvocationTargetException e) { throw e.getCause(); }
        });
        var s = service(broken, cbs, false);
        assertEquals(POSTED, s.submit(usual("P1"), "channel").status());
        assertEquals(HELD, s.submit(pay("P2", "10001", "ben_landlord", "dev_usual", at(11, 0)), "channel").status());
        assertEquals(HELD, s.submit(pay("P3", "100", "ben_new", "dev_usual", at(11, 0)), "channel").status());
        assertEquals(HELD, s.submit(pay("P4", "100", "ben_blocked", "dev_usual", at(11, 0)), "channel").status());
    }

    @Test void manyPayersRaiseTheScore() {
        for (int i = 0; i < 10; i++) svc.submit(new PaymentRequest("M" + i, "X" + i, "MOBILE", "IMPS", BigDecimal.TEN, "INR", "acc", "ben_mule", null, null, null, null, false), "channel");
        var r = svc.submit(pay("P1", "9000", "ben_mule", "dev_usual", at(11, 0)), "channel");
        assertTrue(r.risk().signals().stream().anyMatch(x -> x.code().equals("MANY_PAYERS"))); assertEquals(STEP_UP_REQUIRED, r.status());
    }

    @Test void badInputIsRefused() {
        for (var p : List.of(pay("bad id!", "10", "b", "d", null), pay("P", "0", "b", "d", null), pay("P", "10.001", "b", "d", null), pay("P", "-5", "b", "d", null)))
            assertEquals(PaymentException.Kind.INVALID, fails(() -> svc.submit(p, "channel")));
    }

    @Test void auditChainShowsChangesAndDeletions() throws Exception {
        svc.submit(usual("P1"), "channel"); svc.submit(takeover("P2"), "channel");
        assertEquals(0, svc.firstBrokenAuditEntry());
        try (var c = ds.getConnection(); var s = c.createStatement()) {
            s.executeUpdate("DELETE FROM bs_audit WHERE seq = (SELECT seq FROM bs_audit_head)"); assertEquals(4, svc.firstBrokenAuditEntry());
            s.executeUpdate("UPDATE bs_audit SET event = 'changed' WHERE seq = 2"); assertEquals(2, svc.firstBrokenAuditEntry());
        }
    }

    @Test void ordinaryPaymentsAreRarelyStopped() {
        var r = new Random(5); int stopped = 0;
        for (int i = 0; i < 300; i++) {
            var p = pay("N" + i, String.format(Locale.ROOT, "%.2f", Math.floor(9000 * Math.exp(r.nextGaussian() * 0.55))), "ben_landlord", "dev_usual", at(10 + r.nextInt(10), r.nextInt(60)));
            if (svc.submit(p, "channel").risk().decision() != Decision.ALLOW) stopped++;
        }
        assertTrue(stopped <= 3, "stopped " + stopped);
    }
}
