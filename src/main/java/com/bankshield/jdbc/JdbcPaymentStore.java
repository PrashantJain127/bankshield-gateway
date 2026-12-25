package com.bankshield.jdbc;

import com.bankshield.core.*;
import java.math.BigDecimal;
import java.sql.*;
import java.time.Instant;
import java.util.*;
import javax.sql.DataSource;

/** Plain JDBC, written to run on Oracle and H2. Times are stored in UTC. */
public class JdbcPaymentStore implements PaymentStore {
    private static final String COLS = "payment_id, customer_id, channel, rail, amount, currency, debit_token, beneficiary_token, "
            + "beneficiary_added_at, requested_at, device_id, city, remote_access, request_hash, decision, score, signals, rule_version, status, "
            + "case_action, case_by, case_reason, cbs_reference, updated_at";
    private static final String ZERO = "0".repeat(64);
    private final DataSource ds;

    public JdbcPaymentStore(DataSource ds) { this.ds = ds; }

    private interface Work<T> { T run(Connection c) throws SQLException; }
    private interface Read<T> { T row(ResultSet r) throws SQLException; }

    private <T> T tx(Work<T> w) {
        try (Connection c = ds.getConnection()) {
            boolean auto = c.getAutoCommit();
            c.setAutoCommit(false);
            try { T t = w.run(c); c.commit(); return t; }
            catch (SQLException | RuntimeException e) { c.rollback(); throw e; }
            finally { c.setAutoCommit(auto); }
        } catch (SQLException e) { throw new StoreException(e); }
    }

    public static class StoreException extends RuntimeException {
        StoreException(SQLException e) { super("Database error", e); }
    }

    private static PreparedStatement bind(Connection c, String sql, Object... args) throws SQLException {
        PreparedStatement s = c.prepareStatement(sql);
        for (int i = 0; i < args.length; i++) {
            Object a = args[i];
            if (a instanceof Instant t) s.setTimestamp(i + 1, Timestamp.from(t), utc());
            else if (a == null) s.setNull(i + 1, Types.VARCHAR);
            else s.setObject(i + 1, a);
        }
        return s;
    }

    private static Calendar utc() { return Calendar.getInstance(TimeZone.getTimeZone("UTC")); }

    private static Instant time(ResultSet r, String col) throws SQLException { Timestamp t = r.getTimestamp(col, utc()); return t == null ? null : t.toInstant(); }

    private static int update(Connection c, String sql, Object... args) throws SQLException { try (var s = bind(c, sql, args)) { return s.executeUpdate(); } }

    private static <T> List<T> query(Connection c, String sql, Read<T> read, Object... args) throws SQLException {
        try (var s = bind(c, sql, args); var r = s.executeQuery()) { List<T> out = new ArrayList<>(); while (r.next()) out.add(read.row(r)); return out; }
    }

    private <T> Optional<T> one(String sql, Read<T> read, Object... args) { return tx(c -> query(c, sql, read, args)).stream().findFirst(); }

    @Override public boolean insert(PaymentRecord p, String actor, String event) {
        PaymentRequest q = p.request();
        try {
            return tx(c -> {
                try (var s = c.prepareStatement("INSERT INTO bs_payment (" + COLS + ") VALUES (?" + ", ?".repeat(23) + ")")) {
                    int i = 1;
                    for (String v : new String[] {q.paymentId(), q.customerId(), q.channel(), q.rail()}) s.setString(i++, v);
                    s.setBigDecimal(i++, q.amount());
                    for (String v : new String[] {q.currency(), q.debitAccountToken(), q.beneficiaryToken()}) s.setString(i++, v);
                    s.setTimestamp(i++, q.beneficiaryAddedAt() == null ? null : Timestamp.from(q.beneficiaryAddedAt()), utc());
                    s.setTimestamp(i++, Timestamp.from(q.requestedAt()), utc());
                    s.setString(i++, q.deviceId()); s.setString(i++, q.city()); s.setInt(i++, q.remoteAccessActive() ? 1 : 0);
                    s.setString(i++, p.requestHash()); s.setString(i++, p.risk().decision().name());
                    if (p.risk().score() == null) s.setNull(i++, Types.INTEGER); else s.setInt(i++, p.risk().score());
                    s.setString(i++, pack(p.risk().signals())); s.setString(i++, p.risk().ruleVersion()); s.setString(i++, p.status().name());
                    for (String v : new String[] {p.caseAction(), p.caseBy(), p.caseReason(), p.cbsReference()}) s.setString(i++, v);
                    s.setTimestamp(i, Timestamp.from(p.updatedAt()), utc());
                    s.executeUpdate();
                }
                audit(c, q.paymentId(), actor, event);
                return true;
            });
        } catch (StoreException e) {
            // SQLState class 23 is a constraint violation: the payment ID is already stored
            if (e.getCause() instanceof SQLException x && x.getSQLState() != null && x.getSQLState().startsWith("23") && find(q.paymentId()).isPresent()) return false;
            throw e;
        }
    }

    @Override public Optional<PaymentRecord> find(String id) { return one("SELECT " + COLS + " FROM bs_payment WHERE payment_id = ?", JdbcPaymentStore::payment, id); }

    @Override public List<PaymentRecord> findByStatus(PaymentStatus st, Instant before, int max) {
        return tx(c -> query(c, "SELECT " + COLS + " FROM bs_payment WHERE status = ? AND updated_at < ? ORDER BY updated_at FETCH FIRST " + max + " ROWS ONLY",
                JdbcPaymentStore::payment, st.name(), before));
    }

    @Override public boolean transition(String id, PaymentStatus from, PaymentStatus to, Change ch, String actor, String event) {
        return tx(c -> {
            int n = update(c, "UPDATE bs_payment SET status = ?, updated_at = ?, case_action = COALESCE(CAST(? AS VARCHAR(20)), case_action), "
                    + "case_by = COALESCE(CAST(? AS VARCHAR(100)), case_by), case_reason = COALESCE(CAST(? AS VARCHAR(500)), case_reason), "
                    + "cbs_reference = COALESCE(CAST(? AS VARCHAR(100)), cbs_reference) WHERE payment_id = ? AND status = ?",
                    to.name(), Instant.now(), ch.caseAction(), ch.caseBy(), ch.caseReason(), ch.cbsReference(), id, from.name());
            if (n == 1) audit(c, id, actor, from + " to " + to + ": " + event);
            return n == 1;
        });
    }

    /** The first update locks the head row, so entries are chained one at a time even with several servers. */
    private static void audit(Connection c, String paymentId, String actor, String event) throws SQLException {
        update(c, "UPDATE bs_audit_head SET seq = seq + 1 WHERE id = 1");
        var head = query(c, "SELECT seq, hash FROM bs_audit_head WHERE id = 1", r -> new Object[] {r.getLong(1), r.getString(2)}).getFirst();
        long at = System.currentTimeMillis();
        String h = PaymentService.sha256(String.join("|", (String) head[1], head[0].toString(), Long.toString(at), actor, paymentId, event));
        update(c, "INSERT INTO bs_audit (seq, at_millis, actor, payment_id, event, prev_hash, hash) VALUES (?, ?, ?, ?, ?, ?, ?)", head[0], at, actor, paymentId, event, head[1], h);
        update(c, "UPDATE bs_audit_head SET hash = ? WHERE id = 1", h);
    }

    @Override public long firstBrokenAuditEntry() {
        return tx(c -> {
            String prev = ZERO; long n = 0;
            try (var s = c.prepareStatement("SELECT seq, at_millis, actor, payment_id, event, prev_hash, hash FROM bs_audit ORDER BY seq"); var r = s.executeQuery()) {
                while (r.next()) {
                    n++;
                    String h = PaymentService.sha256(String.join("|", prev, Long.toString(r.getLong(1)), Long.toString(r.getLong(2)), r.getString(3), r.getString(4), r.getString(5)));
                    if (r.getLong(1) != n || !prev.equals(r.getString(6)) || !h.equals(r.getString(7))) return n;
                    prev = h;
                }
            }
            // A shorter list than the head records means entries were removed from the end
            Object[] head = query(c, "SELECT seq, hash FROM bs_audit_head WHERE id = 1", r -> new Object[] {r.getLong(1), r.getString(2)}).getFirst();
            return head[0].equals(n) && head[1].equals(prev) ? 0L : n + 1;
        });
    }

    @Override public Optional<Customer> customer(String id) {
        return one("SELECT payment_limit, disabled_channels, usual_city FROM bs_customer WHERE customer_id = ?", r -> {
            String off = r.getString(2);
            return new Customer(id, r.getBigDecimal(1), off == null || off.isBlank() ? Set.of() : Set.of(off.split(",")), r.getString(3));
        }, id);
    }

    @Override public List<double[]> history(String id, Instant since) {
        return tx(c -> query(c, "SELECT amount, pay_hour FROM bs_history WHERE customer_id = ? AND paid_at >= ?", r -> new double[] {r.getDouble(1), r.getDouble(2)}, id, since));
    }

    @Override public void addHistory(String id, double amount, double hour, Instant at) {
        tx(c -> update(c, "INSERT INTO bs_history (customer_id, amount, pay_hour, paid_at) VALUES (?, ?, ?, ?)", id, BigDecimal.valueOf(amount), BigDecimal.valueOf(hour), at));
    }

    @Override public boolean isBlocked(String token) { return one("SELECT 1 FROM bs_blocked_beneficiary WHERE beneficiary_token = ?", r -> true, token).isPresent(); }

    @Override public int otherPayers(String token, String customerId, Instant since) {
        return one("SELECT COUNT(DISTINCT customer_id) FROM bs_payment WHERE beneficiary_token = ? AND customer_id <> ? AND requested_at >= ?", r -> r.getInt(1), token, customerId, since).orElse(0);
    }

    @Override public Optional<Instant> beneficiarySeen(String customerId, String token) {
        return one("SELECT first_seen FROM bs_beneficiary WHERE customer_id = ? AND beneficiary_token = ?", r -> time(r, "first_seen"), customerId, token);
    }

    @Override public Optional<Instant> deviceSeen(String customerId, String deviceId) {
        return one("SELECT first_seen FROM bs_device WHERE customer_id = ? AND device_id = ?", r -> time(r, "first_seen"), customerId, deviceId);
    }

    @Override public void rememberBeneficiary(String customerId, String token, Instant t) {
        remember("INSERT INTO bs_beneficiary (customer_id, beneficiary_token, first_seen) VALUES (?, ?, ?)", customerId, token, t);
    }

    @Override public void rememberDevice(String customerId, String deviceId, Instant t) {
        remember("INSERT INTO bs_device (customer_id, device_id, first_seen) VALUES (?, ?, ?)", customerId, deviceId, t);
    }

    private void remember(String sql, String a, String b, Instant t) {
        try { tx(c -> update(c, sql, a, b, t)); }
        catch (StoreException e) { if (!(e.getCause() instanceof SQLException x) || x.getSQLState() == null || !x.getSQLState().startsWith("23")) throw e; }
    }

    private static PaymentRecord payment(ResultSet r) throws SQLException {
        var q = new PaymentRequest(r.getString("payment_id"), r.getString("customer_id"), r.getString("channel"), r.getString("rail"), r.getBigDecimal("amount"), r.getString("currency"),
                r.getString("debit_token"), r.getString("beneficiary_token"), time(r, "beneficiary_added_at"), time(r, "requested_at"), r.getString("device_id"), r.getString("city"), r.getInt("remote_access") == 1);
        int score = r.getInt("score"); Integer sc = r.wasNull() ? null : score;
        var risk = new RiskResult(Decision.valueOf(r.getString("decision")), sc, unpack(r.getString("signals")), r.getString("rule_version"));
        return new PaymentRecord(q, r.getString("request_hash"), risk, PaymentStatus.valueOf(r.getString("status")), r.getString("case_action"), r.getString("case_by"),
                r.getString("case_reason"), r.getString("cbs_reference"), time(r, "updated_at"));
    }

    private static String pack(List<Signal> s) { return String.join("\n", s.stream().map(x -> x.code() + "|" + x.points() + "|" + x.reason()).toList()); }

    private static List<Signal> unpack(String s) {
        return s == null || s.isEmpty() ? List.of() : s.lines().map(l -> l.split("\\|", 3)).map(a -> new Signal(a[0], Integer.parseInt(a[1]), a[2])).toList();
    }
}
