package org.lambdaql.spring.jta;

import jakarta.persistence.EntityManager;
import jakarta.persistence.PersistenceContext;
import jakarta.persistence.TransactionRequiredException;
import org.hibernate.Hibernate;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.lambdaql.query.QueryBuilder;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.transaction.jta.JtaTransactionManager;

import java.util.Iterator;
import java.util.List;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.lambdaql.query.By.asc;

/**
 * fetch and the {@code toStream()} transaction rule under JTA (Spring Boot 4, Atomikos, MariaDB XA; ROADMAP D87, D88).
 * Under JTA the Spring transaction manager is a {@code JtaTransactionManager}, and the shared EntityManager is bound
 * only inside a JTA transaction. The test needs the local MariaDB: {@code ./gradlew :spring-data-jpa:testJta -Dlql.db=mariadb}.
 */
@SpringBootTest(classes = JtaTestApplication.class)
@ActiveProfiles("jta")
class JtaFetchStreamTest {

    private static final int BOXES = 3;
    private static final int PARTS_PER_BOX = 2;

    @Autowired
    private PlatformTransactionManager transactionManager;
    @Autowired
    private QueryBuilder qb;
    @PersistenceContext
    private EntityManager shared;

    private TransactionTemplate tx;

    @BeforeEach
    void seed() {
        tx = new TransactionTemplate(transactionManager);
        tx.executeWithoutResult(status -> {
            shared.createQuery("delete from JtaPart").executeUpdate();
            shared.createQuery("delete from JtaBox").executeUpdate();
            for (long b = 1; b <= BOXES; b++) {
                JtaBox box = new JtaBox(b, "box" + b);
                shared.persist(box);
                for (long k = 0; k < PARTS_PER_BOX; k++) {
                    shared.persist(new JtaPart(b * 10 + k, 1, box));
                }
            }
        });
    }

    @Test
    void transactionManagerIsJta() {
        assertInstanceOf(JtaTransactionManager.class, transactionManager);
    }

    @Test
    void fetchInsideJtaTransactionKeepsEntitiesManaged() {
        tx.executeWithoutResult(status -> {
            List<JtaBox> boxes = qb.from(JtaBox.class)
                    .fetch(b -> b.getParts())
                    .orderBy(b -> asc(b.getId()))
                    .toList();
            assertEquals(BOXES, boxes.size());
            for (JtaBox box : boxes) {
                // the entities belong to the persistence context of the JTA transaction, and the collection is loaded
                assertTrue(shared.contains(box));
                assertTrue(Hibernate.isInitialized(box.getParts()));
                assertEquals(PARTS_PER_BOX, box.getParts().size());
                assertTrue(shared.contains(box.getParts().get(0)));
            }
        });
    }

    @Test
    void fetchOutsideTransaction() {
        List<JtaBox> boxes = qb.from(JtaBox.class)
                .fetch(b -> b.getParts())
                .orderBy(b -> asc(b.getId()))
                .toList();
        assertEquals(BOXES, boxes.size());
        for (JtaBox box : boxes) {
            // no transaction means no persistence context to keep the entities: the check is that the collection
            // is already loaded, so it can be read without a session
            assertTrue(Hibernate.isInitialized(box.getParts()));
            assertEquals(PARTS_PER_BOX, box.getParts().size());
        }
    }

    @Test
    void streamInsideJtaTransaction() {
        int rows = tx.execute(status -> {
            int count = 0;
            try (Stream<JtaPart> stream = qb.from(JtaPart.class).orderBy(p -> asc(p.getId())).toStream()) {
                Iterator<JtaPart> it = stream.iterator();
                // a LAZY association and another query while the cursor is open
                JtaPart first = it.next();
                count++;
                assertEquals("box1", first.getBox().getName());
                assertEquals(BOXES, qb.from(JtaBox.class).count());
                while (it.hasNext()) {
                    it.next();
                    count++;
                }
            }
            return count;
        });
        assertEquals(BOXES * PARTS_PER_BOX, rows);
    }

    @Test
    void streamOutsideTransactionFails() {
        TransactionRequiredException e = assertThrows(TransactionRequiredException.class,
                () -> qb.from(JtaPart.class).toStream());
        assertTrue(e.getMessage().contains("LQL-4056"), e.getMessage());
    }

    @Test
    void dmlOutsideTransactionFails() {
        TransactionRequiredException e = assertThrows(TransactionRequiredException.class,
                () -> qb.update(JtaPart.class).set(p -> p.setQty(5)).where(p -> p.getId() == 10L).execute());
        assertTrue(e.getMessage().contains("LQL-4024"), e.getMessage());
        // nothing changed
        assertEquals(0L, qb.from(JtaPart.class).where(p -> p.getQty() == 5).count());
    }
}
