package com.bankshield;

import com.bankshield.core.PaymentStore;
import java.sql.Connection;
import java.sql.SQLException;
import java.time.Duration;
import java.time.Instant;
import java.util.Random;
import javax.sql.DataSource;

/** Made-up customers with 90 days of made-up history. Demo profile and tests only. */
public final class DemoData {
    private DemoData() { }

    public static void load(DataSource ds, PaymentStore store) {
        try (Connection c = ds.getConnection(); var s = c.createStatement()) {
            s.executeUpdate("INSERT INTO bs_customer (customer_id, payment_limit, disabled_channels, usual_city) VALUES ('CUST1', 500000, NULL, 'Kochi')");
            s.executeUpdate("INSERT INTO bs_customer (customer_id, payment_limit, disabled_channels, usual_city) VALUES ('CUST2', 1000000, 'INTERNET', 'Jaipur')");
            s.executeUpdate("INSERT INTO bs_blocked_beneficiary (beneficiary_token, reason) VALUES ('ben_blocked', 'Confirmed fraud')");
            if (!c.getAutoCommit()) c.commit();
        } catch (SQLException e) { throw new IllegalStateException("Demo data could not be loaded", e); }
        Instant now = Instant.now(), longAgo = now.minus(Duration.ofDays(200));
        Random r = new Random(11);
        for (int i = 0; i < 180; i++) {
            store.addHistory("CUST1", round(9000 * Math.exp(r.nextGaussian() * 0.55)), 9 + r.nextDouble() * 12, now.minus(Duration.ofHours(12L * i)));
            store.addHistory("CUST2", round(45000 * Math.exp(r.nextGaussian() * 0.55)), 10 + r.nextDouble() * 9, now.minus(Duration.ofHours(12L * i)));
        }
        for (String cust : new String[] {"CUST1", "CUST2"}) {
            store.rememberDevice(cust, "dev_usual", longAgo);
            store.rememberBeneficiary(cust, "ben_landlord", longAgo);
        }
    }

    private static double round(double v) { return Math.round(v * 100) / 100.0; }
}
