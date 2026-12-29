package org.lambdaql.query;

import com.zaxxer.hikari.HikariDataSource;
import jakarta.persistence.EntityManager;
import jakarta.persistence.EntityManagerFactory;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.lambdaql.query.FunctionTest.OrderFns;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.ActiveProfiles;

import javax.sql.DataSource;
import java.sql.Connection;
import java.util.*;
import java.util.concurrent.*;
import java.util.function.Predicate;

import static org.junit.jupiter.api.Assertions.*;
import static org.lambdaql.query.By.asc;

/**
 * A statement changes only the rows its condition selects, and gives its connection back also when it fails. Also compares
 * many shapes of conditions with the same lambda run in Java.
 */
@SpringBootTest(classes = RowMeaningTest.Context.class)
@ActiveProfiles("test")
class QuerySafetyTest {
    @Autowired EntityManagerFactory emf;
    @Autowired DataSource ds;
    QueryBuilder qb;
    long a, b, c;

    @BeforeEach
    void seed() {
        RowMeaningTest t = new RowMeaningTest();
        t.emf = emf;
        t.seed();
        qb = t.qb; a = t.a; b = t.b; c = t.c;
    }
    static List<Long> ids(List<Order> l) { return RowMeaningTest.ids(l); }

    @Test
    void deleteRemovesRowsTheQueryDoesNotSelect() {
        // order b has no customer; Lee has no grade
        SelectQuery.Where<Order> w = o -> o.getCustomer().getName() == null || o.getCustomer().getGrade() == null;
        var selected = ids(qb.from(Order.class).where(w).toList());
        var d = qb.delete(Order.class).where(w);
        EntityManager em = emf.createEntityManager(); em.getTransaction().begin();
        em.createQuery("delete from Payment").executeUpdate(); em.createQuery("delete from OrderLine").executeUpdate();
        em.getTransaction().commit(); em.close();
        assertEquals(selected.size(), d.execute());
    }

    static class Hook {
        final Runnable once; boolean done;
        Hook(Runnable once) { this.once = once; }
        String value() {
            if (!SqlCapture.stop().isEmpty() && !done) { done = true; once.run(); }
            SqlCapture.start();
            return "a";
        }
    }

    @Test
    void executeOneChangesTwoRows() {
        Hook hook = new Hook(() -> {          // another session commits a matching row between the id read and the update
            EntityManager em = emf.createEntityManager(); em.getTransaction().begin();
            em.persist(RowMeaningTest.order(1, 77, 0, "new", null, null));
            em.getTransaction().commit(); em.close();
        });
        SqlCapture.start();
        int n = qb.update(Order.class).set(o -> o.setProduct("P"))
                .where(o -> o.getDescription().equals(hook.value()) || o.getStatus() == 77).executeOne();
        assertEquals(1, n);
    }

    @Test
    void functionInOrDmlTwoWheres() {
        long zero = 0;
        var u = qb.update(Order.class).set(o -> o.setProduct("P")).where(o -> o.getId() > zero)
                .where(o -> o.getStatus() == 1 || o.getCustomer().getName().toLowerCase().equals("lee"));
        assertEquals(3, u.execute());
    }
    @Test
    void errorLeaksConnection() throws Exception {
        var pool = ds.unwrap(HikariDataSource.class).getHikariPoolMXBean();
        int before = pool.getActiveConnections();
        String boom = "boom";
        Throwable t = assertThrows(Throwable.class, () -> qb.insert(BrokenRow.class).values(r -> { r.setId(1L); r.setCode(boom); }).execute());
        assertEquals(before, pool.getActiveConnections());
    }
    static SelectQuery.Where<Order> fnWhere() { return o -> OrderFns.discount(o.getPrice()) > 100; }

    @Test
    void analysisLockAndPool() throws Exception {
        HikariDataSource h = ds.unwrap(HikariDataSource.class);
        h.getHikariConfigMXBean().setConnectionTimeout(4000);
        List<Connection> held = new ArrayList<>();
        ExecutorService ex = Executors.newCachedThreadPool();
        try (TxQueryBuilder tx = qb.begin()) {
            tx.from(Order.class).where(o -> o.getStatus() == 1).toList();      // holds one connection
            while (h.getHikariPoolMXBean().getActiveConnections() < h.getMaximumPoolSize()) held.add(ds.getConnection());
            Future<?> other = ex.submit(() -> qb.from(Order.class).where(fnWhere()));   // analysis waits for a connection inside the cache lock
            Thread.sleep(500);
            long t0 = System.nanoTime();
            tx.from(Order.class).where(fnWhere());                             // needs no new connection
            long ms = (System.nanoTime() - t0) / 1_000_000;
            String o; try { other.get(); o = "ok"; } catch (ExecutionException e) { o = String.valueOf(e.getCause()); }
            assertTrue(ms < 1000, "blocked " + ms + " ms");
        } finally {
            for (Connection x : held) x.close();
            h.getHikariConfigMXBean().setConnectionTimeout(30000);
            ex.shutdown();
        }
    }

    @Test
    void ternaryWithAssociation() {
        var q = qb.from(Order.class).where(o -> (o.getStatus() == 1 ? "none" : o.getCustomer().getName()).equals("none"));
        assertEquals(List.of(a, b), ids(q.toList()));
    }

    @Test
    void requiredFromLeftJoinedRootOrderBy() {
        var q = qb.from(Order.class).leftJoin(OrderLine.class, (o, l) -> l.getOrder() == o).orderBy((o, l) -> asc(l.getOrder().getPrice()));
        assertEquals(3, q.toList().size());
    }

    @Test
    void antiJoinInSubquery() {
        // customers for which an unmatched customer row exists: Park has no order, so every customer matches
        var q = qb.from(Customer.class).where((x, sub) -> sub.from(Customer.class).leftJoin(Order.class, (cu, o) -> o.getCustomer() == cu)
                .where((cu, o) -> o.getId() == null).exists());
        assertEquals(3, q.toList().size());
    }

    // ---- shapes compared with the lambda run in Java (rows without NULL)
    private void same(String name, SelectQuery.Where<Order> w) {
        List<Order> all = qb.from(Order.class).where(o -> o.getCustomer() != null).toList();
        EntityManager em = emf.createEntityManager();
        try {
            List<Long> java = em.createQuery("select o from Order o join fetch o.customer", Order.class).getResultList().stream()
                    .filter(w::clause).map(Order::getId).sorted().toList();
            List<Long> db = ids(qb.from(Order.class).where(o -> o.getCustomer() != null).where(w).toList());
            if (!java.equals(db)) bad.add(name + " java " + java + " db " + db + " " + qb.from(Order.class).where(w).toHql().hql());
        } catch (RuntimeException e) {
            bad.add(name + " " + e);
        } finally { em.close(); }
    }
    final List<String> bad = new ArrayList<>();

    @Test
    void shapes() {
        int one = 1, five = 5; Integer boxed = 5; String s = "a"; boolean flag = true; char ch = 'a';
        same("nested", o -> !(o.getStatus() == one && (o.getPrice() > 8 || !(o.getCnt() < five))) || o.isActive());
        same("mixed", o -> (o.getStatus() == 1 || o.getPrice() > 7) && !(o.getCnt() == 2 && o.getPrice() < 8));
        same("tern", o -> (o.getStatus() > 1 ? o.getCnt() : o.getStatus()) == 1);
        same("tern2", o -> (flag ? one : five) == o.getStatus());
        same("tern3", o -> (o.getCnt() > 4 ? o.getStatus() > 0 ? "x" : "y" : "z").equals("x"));
        // MariaDB refuses to compare a text column joined with a number when the column and the connection have different
        // collations ("Illegal mix of collations"); connectionCollation in the JDBC URL solves it
        if (!"mariadb".equals(System.getProperty("lql.db", "h2")) || System.getenv("LQL_MARIADB_URL") != null
                && System.getenv("LQL_MARIADB_URL").contains("connectionCollation"))
            same("concat", o -> (o.getDescription() + "-" + o.getCnt()).equals("a-5"));
        same("substr", o -> o.getCustomer().getName().substring(1, 3).equals("im"));
        same("indexOf", o -> o.getCustomer().getName().indexOf("e") > 0);
        same("indexOfNone", o -> o.getCustomer().getName().indexOf("z") == -1);
        same("cmp", o -> o.getDescription().compareTo("a") > 0);
        same("cmpRev", o -> 0 < "b".compareTo(o.getDescription()));
        same("boolEq", o -> o.isActive() == flag);
        same("boxedEq", o -> boxed.equals(o.getCnt()));
        same("arith", o -> o.getCnt() * 2 + 1 - o.getStatus() == 10);
        same("arithPrec", o -> (o.getCnt() - (o.getStatus() - 1)) * 2 == 10);
        same("neg", o -> -(o.getCnt() - 1) == -4);
        same("rem", o -> o.getCnt() % 2 == 1);
        same("hostArith", o -> o.getCnt() == five * 2 / 2);
        same("in", o -> List.of(5, 9).contains(o.getCnt()));
        same("notIn", o -> !List.of(5, 9).contains(o.getCnt()));
        same("strHost", o -> o.getDescription().equals("" + ch));
        same("enumNull", o -> o.getKind() == null);
        same("floatCol", o -> o.getTex() < 1.1);
        same("constLeft", o -> 7.5 == o.getPrice());
        same("deMorgan", o -> !(o.getStatus() == 1 || o.getCnt() == 2) || !(o.getPrice() > 100));
        same("isBlank", o -> !o.getDescription().isBlank());
        same("replace", o -> o.getDescription().replace("a", "zz").length() == 2);
        same("minMax", o -> o.getCnt() > Math.min(one, five));
        assertEquals(List.of(), bad);
    }
}
