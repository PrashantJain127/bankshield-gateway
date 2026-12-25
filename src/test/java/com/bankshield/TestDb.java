package com.bankshield;

import java.util.UUID;
import javax.sql.DataSource;
import org.h2.jdbcx.JdbcDataSource;

/** A fresh in-memory database for each test. */
final class TestDb {
    static DataSource open() throws Exception {
        var ds = new JdbcDataSource();
        ds.setURL("jdbc:h2:mem:" + UUID.randomUUID() + ";DB_CLOSE_DELAY=-1");
        try (var c = ds.getConnection(); var s = c.createStatement(); var in = TestDb.class.getResourceAsStream("/schema.sql")) {
            String sql = new String(in.readAllBytes(), java.nio.charset.StandardCharsets.UTF_8).replaceAll("(?m)^--.*$", "");
            for (String q : sql.split(";")) if (!q.isBlank()) s.execute(q);
        }
        return ds;
    }
}
