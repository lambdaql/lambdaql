package org.lambdaql.spring;

import org.junit.jupiter.api.Test;
import org.lambdaql.spring.sample.SampleApplication;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.ActiveProfiles;

import javax.sql.DataSource;
import java.sql.Connection;
import java.sql.ResultSet;
import java.sql.Statement;
import java.util.Locale;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

/** Checks that {@code -Dlql.db=mariadb|oracle} really connects to that database. */
@SpringBootTest(classes = SampleApplication.class)
@ActiveProfiles("test")
class DatabaseSelectionTest {

    @Autowired
    private DataSource dataSource;

    @Test
    void connectedToTheChosenDatabase() throws Exception {
        String wanted = System.getProperty("lql.db", "h2").toLowerCase(Locale.ROOT);
        try (Connection c = dataSource.getConnection()) {
            String product = c.getMetaData().getDatabaseProductName().toLowerCase(Locale.ROOT);
            System.out.println("[lql.db] " + wanted + " -> " + product + " " + c.getMetaData().getDatabaseProductVersion());
            assertTrue(product.contains(wanted), "lql.db=" + wanted + " but connected to " + product);
        }
    }

    /**
     * On MySQL and MariaDB every pooled connection limits lock waits ({@code connection-init-sql} of
     * {@code lql-db-<name>.yaml}): a test that waits for a lock fails instead of hanging the run.
     */
    @Test
    void lockWaitsAreLimited() throws Exception {
        String db = System.getProperty("lql.db", "h2").toLowerCase(Locale.ROOT);
        assumeTrue(db.equals("mysql") || db.equals("mariadb"), "only MySQL and MariaDB");
        try (Connection c = dataSource.getConnection(); Statement s = c.createStatement();
             ResultSet rs = s.executeQuery("select @@session.innodb_lock_wait_timeout, @@session.lock_wait_timeout")) {
            assertTrue(rs.next());
            assertEquals(20, rs.getInt(1));
            assertEquals(60, rs.getInt(2));
        }
    }
}
