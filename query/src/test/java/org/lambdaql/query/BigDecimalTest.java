package org.lambdaql.query;

import jakarta.persistence.EntityManager;
import jakarta.persistence.EntityManagerFactory;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.ActiveProfiles;

import java.math.BigDecimal;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;

/** {@code BigDecimal} columns and values in conditions, updates, inserts and upserts, on every supported Hibernate. */
@SpringBootTest(classes = RowMeaningTest.Context.class)
@ActiveProfiles("test")
class BigDecimalTest {

    @Autowired
    private EntityManagerFactory emf;

    private QueryBuilder qb;

    @BeforeEach
    void seed() {
        qb = new QueryBuilder(emf);
        EntityManager em = emf.createEntityManager();
        try {
            em.getTransaction().begin();
            em.createQuery("delete from Ledger").executeUpdate();
            em.getTransaction().commit();
        } finally {
            em.close();
        }
        for (String[] row : new String[][]{{"1", "10.50"}, {"2", "20.00"}, {"3", "30.25"}}) {
            long id = Long.parseLong(row[0]);
            BigDecimal amount = new BigDecimal(row[1]);
            qb.insert(Ledger.class).values(l -> {
                l.setId(id);
                l.setAmount(amount);
                l.setCnt((int) id);
            }).execute();
        }
    }

    private List<Long> ids(SelectQuery<Ledger> q) {
        return q.toList().stream().map(Ledger::getId).sorted().toList();
    }

    private BigDecimal amount(long id) {
        return qb.from(Ledger.class).where(l -> l.getId() == id).one().orElseThrow().getAmount();
    }

    @Test
    void conditions() {
        BigDecimal low = new BigDecimal("10.5"), high = new BigDecimal("20");
        assertEquals(List.of(1L), ids(qb.from(Ledger.class).where(l -> l.getAmount().equals(low))));
        assertEquals(List.of(2L, 3L), ids(qb.from(Ledger.class).where(l -> l.getAmount().compareTo(low) > 0)));
        assertEquals(List.of(1L, 2L), ids(qb.from(Ledger.class).where(l -> l.getAmount().compareTo(high) <= 0)));
        List<BigDecimal> list = List.of(low, high);
        assertEquals(List.of(1L, 2L), ids(qb.from(Ledger.class).where(l -> list.contains(l.getAmount()))));
        assertEquals(List.of(3L), ids(qb.from(Ledger.class).where(l -> !list.contains(l.getAmount()))));
    }

    @Test
    void capturedValuesComparedInJava() {
        BigDecimal x = new BigDecimal("9007199254740993"), y = new BigDecimal("9007199254740992");
        assertEquals(3, qb.from(Ledger.class).where(l -> x.compareTo(y) > 0 && l.getCnt() > 0).count());
        assertEquals(0, qb.from(Ledger.class).where(l -> x.equals(y) && l.getCnt() > 0).count());
    }

    @Test
    void updateAndUpsert() {
        BigDecimal value = new BigDecimal("99.99"), other = new BigDecimal("5.25");
        assertEquals(1, qb.update(Ledger.class).set(l -> l.setAmount(value)).where(l -> l.getId() == 1L).execute());
        assertEquals(0, value.compareTo(amount(1)));
        qb.upsert(Ledger.class).values(l -> {
            l.setId(2L);
            l.setAmount(other);
        }).execute();
        assertEquals(0, other.compareTo(amount(2)));
    }
}
