package org.lambdaql.query;

import jakarta.persistence.EntityManager;
import jakarta.persistence.EntityManagerFactory;
import org.hibernate.Hibernate;
import org.hibernate.SessionFactory;
import org.hibernate.stat.Statistics;
import org.hibernate.cfg.Configuration;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * {@code lazyOthers()} and {@code lazy(path)} with entities mapped only in {@code orm.xml} (ROADMAP D89): the inverse
 * one-to-one and the fetch types come from Hibernate's mapping model, not from annotations. Its own persistence unit on
 * an H2 database in memory, whatever {@code lql.db} is.
 */
class LazyOrmXmlTest {

    private static EntityManagerFactory emf;

    @BeforeAll
    static void start() {
        emf = new Configuration()
                .setProperty("hibernate.connection.url", "jdbc:h2:mem:lazy_orm_xml;DB_CLOSE_DELAY=-1")
                .setProperty("hibernate.connection.username", "sa")
                .setProperty("hibernate.hbm2ddl.auto", "create-drop")
                .setProperty("hibernate.generate_statistics", "true")
                .addResource("org/lambdaql/query/lazy-orm.xml")
                .buildSessionFactory();
        EntityManager em = emf.createEntityManager();
        em.getTransaction().begin();
        for (long i = 1; i <= 2; i++) {
            XmlOwner owner = new XmlOwner(i, "o" + i);
            em.persist(owner);
            XmlDesk desk = new XmlDesk(i, "d" + i, owner);
            em.persist(desk);
            em.persist(new XmlLamp(i, desk));
        }
        em.getTransaction().commit();
        em.close();
    }

    @AfterAll
    static void stop() {
        emf.close();
    }

    @Test
    void inverseOneToOneFromTheMappingModel() {
        assertEquals(List.of("lamp"), LazyPlan.inverseOneToOnes(emf, XmlDesk.class));
        assertEquals(List.of(), LazyPlan.inverseOneToOnes(emf, XmlLamp.class));
    }

    @Test
    void lazyOthersJoinsTheInverseSide() {
        Statistics stats = emf.unwrap(SessionFactory.class).getStatistics();
        stats.clear();
        List<XmlDesk> desks = new QueryBuilder(emf).from(XmlDesk.class).lazyOthers().toList();
        // the graph names the lamp, so it is joined; without it Hibernate reads each lamp with its own select
        assertEquals(1, stats.getPrepareStatementCount());
        assertEquals(2, desks.size());
        assertTrue(desks.stream().allMatch(d -> Hibernate.isInitialized(d.getLamp())));
        assertTrue(desks.stream().noneMatch(d -> emf.getPersistenceUnitUtil().isLoaded(d, "owner")));
    }

    @Test
    void lazyPathReadsTheFetchTypes() {
        LazyPlan plan = LazyPlan.of(emf, XmlDesk.class, List.of());
        assertEquals(java.util.Set.of("owner", "lamp"), plan.root().attributes().keySet());
        List<XmlDesk> desks = new QueryBuilder(emf).from(XmlDesk.class).lazy(d -> d.getOwner()).toList();
        assertTrue(desks.stream().noneMatch(d -> emf.getPersistenceUnitUtil().isLoaded(d, "owner")));
        assertTrue(desks.stream().allMatch(d -> Hibernate.isInitialized(d.getLamp())));
        assertFalse(desks.isEmpty());
    }
}
