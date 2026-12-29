package org.lambdaql.query;

import com.zaxxer.hikari.HikariDataSource;
import jakarta.persistence.EntityManagerFactory;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.lambdaql.Agg;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.ActiveProfiles;

import javax.sql.DataSource;
import java.math.BigDecimal;
import java.util.*;
import java.util.concurrent.*;
import java.util.stream.*;

import static org.junit.jupiter.api.Assertions.*;

/** Many threads, large lists, failing streams and transactions: values are not mixed and connections are given back. */
@SpringBootTest(classes = RowMeaningTest.Context.class)
@ActiveProfiles("test")
class QueryLoadTest {
    @Autowired EntityManagerFactory emf;
    @Autowired DataSource ds;
    QueryBuilder qb;
    long a, b, c;

    @BeforeEach void seed() {
        RowMeaningTest t = new RowMeaningTest(); t.emf = emf; t.seed(); qb = t.qb; a = t.a; b = t.b; c = t.c;
    }
    int active() throws Exception { return ds.unwrap(HikariDataSource.class).getHikariPoolMXBean().getActiveConnections(); }

    @Test
    void virtualThreadsDoNotMixValues() throws Exception {
        List<Long> all = List.of(a, b, c);
        try (var ex = Executors.newVirtualThreadPerTaskExecutor()) {
            List<Future<Boolean>> fs = new ArrayList<>();
            for (int i = 0; i < 300; i++) {
                long id = all.get(i % 3);
                fs.add(ex.submit(() -> RowMeaningTest.ids(new QueryBuilder(emf).from(Order.class).where(o -> o.getId() == id).toList()).equals(List.of(id))));
            }
            for (var f : fs) assertTrue(f.get(60, TimeUnit.SECONDS));
        }
        assertEquals(0, active());
    }

    @Test
    void streamAndTransactionReleaseConnections() throws Exception {
        int isolation;   // the default of the database: REPEATABLE_READ on MariaDB and MySQL, READ_COMMITTED on the others
        try (var con = ds.getConnection()) { isolation = con.getTransactionIsolation(); }
        assertThrows(IllegalStateException.class, () -> {
            try (Stream<Order> s = qb.from(Order.class).toStream()) { s.forEach(o -> { throw new IllegalStateException(); }); }
        });
        assertEquals(0, active());
        assertThrows(AssertionError.class, () -> qb.runTransaction(TxOptions.of().isolation(Isolation.SERIALIZABLE), tx -> {
            tx.update(Order.class).set(o -> o.setProduct("Z")).all().execute();
            throw new AssertionError("x");
        }));
        assertEquals(0, active());
        assertEquals(0, qb.from(Order.class).where(o -> o.getProduct().equals("Z")).count());
        try (var con = ds.getConnection()) { assertEquals(isolation, con.getTransactionIsolation()); }
    }
    record G(String name, long n) {}

    @Test
    void groupByAssociationHaving() {
        var q = qb.from(Order.class).groupBy(o -> o.getCustomer().getName()).having(o -> Agg.count() >= 1)
                .select(o -> new G(o.getCustomer().getName(), Agg.count()));
        assertEquals(3, q.toList().size());
    }

    @Test
    void joinShapes() {
        String none = null; List<String> names = List.of("Kim");
        assertEquals(List.of(b), RowMeaningTest.ids(qb.from(Order.class).where(o -> o.getCustomer() == null || o.getCustomer().getName() == null).toList()));
        assertEquals(List.of(a, b), RowMeaningTest.ids(qb.from(Order.class).where(o -> o.getStatus() == 1 || names.contains(o.getCustomer().getName())).toList()));
        assertEquals(List.of(c), RowMeaningTest.ids(qb.from(Order.class).where(o -> !(o.getStatus() == 1 || o.getCustomer().getName().equals("Kim"))).toList()));
        assertEquals(List.of(), RowMeaningTest.ids(qb.from(Order.class).where(o -> o.getCustomer().getName() == none).toList()));
    }

    @Test
    void fractionalValues() {
        double d = 4.5; BigDecimal big = new BigDecimal("1.50");
        assertEquals(List.of(a), RowMeaningTest.ids(qb.from(Order.class).where(o -> o.getCnt() > d).toList()));
        assertEquals(List.of(b, c), RowMeaningTest.ids(qb.from(Order.class).where(o -> o.getCnt() <= d).toList()));
        assertEquals(List.of(a, b, c), RowMeaningTest.ids(qb.from(Order.class).where(o -> o.getCnt() != d).toList()));
        int huge = 40000;
        assertEquals(3, qb.from(Order.class).where(o -> o.getStatus() < huge).count());
    }

    @Test
    void largeIn() {
        List<Long> many = LongStream.range(0, 5000).boxed().toList();
        assertEquals(3, qb.from(Order.class).where(o -> many.contains(o.getId())).count());
    }
}
