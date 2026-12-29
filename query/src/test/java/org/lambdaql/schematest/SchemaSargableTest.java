package org.lambdaql.schematest;

import static org.junit.jupiter.api.Assertions.assertEquals;

import jakarta.persistence.Entity;
import jakarta.persistence.EntityManager;
import jakarta.persistence.EntityManagerFactory;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;
import org.lambdaql.exception.DbOnlyException;
import org.lambdaql.SqlFunction;
import org.lambdaql.query.QueryBuilder;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.autoconfigure.AutoConfigurationPackage;
import org.springframework.boot.autoconfigure.EnableAutoConfiguration;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.ActiveProfiles;

/**
 * PostgreSQL: the SARGable check finds an expression index on a table in a named schema
 * ({@code @Table(schema = ...)}), which is not on the search path. Before the fix the check looked only at tables
 * visible on the search path and warned (LQL-5001) although the index exists.
 *
 * <p>Its own package keeps the schema-qualified entity out of the other tests' persistence unit. Run with
 * {@code -Dlql.db=postgresql}.
 */
@SpringBootTest(classes = SchemaSargableTest.Context.class,
        properties = "spring.jpa.properties.hibernate.hbm2ddl.create_namespaces=true")
@ActiveProfiles("test")
@EnabledIfSystemProperty(named = "lql.db", matches = "postgresql")
class SchemaSargableTest {

    /** A table outside the search path. */
    @Entity
    @Table(schema = "lql_ctx", name = "prices")
    public static class SchemaPrice {
        @Id
        private int id;
        private Double price;

        public Double getPrice() {
            return price;
        }
    }

    /** The database function of this test. */
    public interface Fns {
        @SqlFunction("SQ_FN_SCHEMA_DISCOUNT")
        static Double discount(Double price) {
            throw new DbOnlyException();
        }
    }

    @Autowired
    private EntityManagerFactory emf;

    @Test
    void expressionIndexInNamedSchema() {
        ch.qos.logback.classic.Logger log = (ch.qos.logback.classic.Logger)
                org.slf4j.LoggerFactory.getLogger("org.lambdaql.query.SargableCheck");
        var appender = new ch.qos.logback.core.read.ListAppender<ch.qos.logback.classic.spi.ILoggingEvent>();
        appender.start();
        log.addAppender(appender);
        run("CREATE OR REPLACE FUNCTION SQ_FN_SCHEMA_DISCOUNT(p DOUBLE PRECISION) RETURNS DOUBLE PRECISION"
                + " LANGUAGE plpgsql IMMUTABLE AS 'BEGIN RETURN p * 0.9; END'");
        // the naming strategy of the PostgreSQL test profile prefixes table names with SQ_
        run("CREATE INDEX SQ_IX_SCHEMA_DISCOUNT ON lql_ctx.SQ_prices (SQ_FN_SCHEMA_DISCOUNT(price))");
        try {
            new QueryBuilder(emf).from(SchemaPrice.class).where(p -> Fns.discount(p.getPrice()) > 100).toHql();
            List<String> codes = appender.list.stream().map(e -> e.getFormattedMessage().substring(1, 9)).toList();
            assertEquals(List.of(), codes, String.valueOf(appender.list));
        } finally {
            log.detachAppender(appender);
            run("DROP INDEX IF EXISTS lql_ctx.SQ_IX_SCHEMA_DISCOUNT");
            run("DROP FUNCTION IF EXISTS SQ_FN_SCHEMA_DISCOUNT(DOUBLE PRECISION)");
        }
    }

    private void run(String sql) {
        EntityManager em = emf.createEntityManager();
        try {
            em.getTransaction().begin();
            em.createNativeQuery(sql).executeUpdate();
            em.getTransaction().commit();
        } finally {
            em.close();
        }
    }

    /** The PostgreSQL datasource of the test profile and only this package's entity. */
    @EnableAutoConfiguration
    @AutoConfigurationPackage(basePackages = "org.lambdaql.schematest")
    static class Context {
    }
}
