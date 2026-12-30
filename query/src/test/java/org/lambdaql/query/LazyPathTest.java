package org.lambdaql.query;

import jakarta.persistence.EntityManager;
import jakarta.persistence.EntityManagerFactory;
import jakarta.persistence.PersistenceUnitUtil;
import org.hibernate.Hibernate;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.lambdaql.exception.TranslationException;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.autoconfigure.AutoConfigurationPackage;
import org.springframework.boot.autoconfigure.EnableAutoConfiguration;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.ActiveProfiles;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.Callable;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.function.Consumer;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.lambdaql.query.By.asc;

/**
 * {@code lazy(path)} (ROADMAP D89 stage 2): the given associations stay lazy and every other EAGER association is read
 * as without it. {@link Pallet} has an EAGER zone (with an EAGER site and an EAGER list of bins), an EAGER carrier and
 * an EAGER label (whose inverse side and site are EAGER too); {@link Region} has an EAGER parent of the same type.
 */
@SpringBootTest(classes = LazyPathTest.Context.class)
@ActiveProfiles("test")
class LazyPathTest {

    @Autowired
    private EntityManagerFactory emf;

    private QueryBuilder qb;

    private PersistenceUnitUtil util;

    @BeforeEach
    void setUp() {
        qb = new QueryBuilder(emf);
        util = emf.getPersistenceUnitUtil();
        clean();
        inTransaction(em -> {
            for (long i = 1; i <= 3; i++) {
                Site site = new Site(i, "s" + i);
                Site carrier = new Site(10 + i, "c" + i);
                Site printer = new Site(20 + i, "p" + i);
                em.persist(site);
                em.persist(carrier);
                em.persist(printer);
                Zone zone = new Zone(i, site);
                em.persist(zone);
                for (long b = 1; b <= 2; b++) em.persist(new Bin(i * 10 + b, zone));
                PalletLabel label = new PalletLabel(i, printer);
                em.persist(label);
                em.persist(new Pallet(i, zone, carrier, label));
            }
            Region r1 = new Region(1L, null, em.find(Site.class, 1L));
            Region r2 = new Region(2L, r1, em.find(Site.class, 2L));
            Region r3 = new Region(3L, r2, em.find(Site.class, 3L));
            em.persist(r1);
            em.persist(r2);
            em.persist(r3);
        });
    }

    @AfterEach
    void tearDown() {
        clean();
    }

    @Test
    void onlyTheGivenAssociationStaysLazy() {
        SqlCapture.start();
        List<Pallet> eager = qb.from(Pallet.class).orderBy(p -> asc(p.getId())).toList();
        int eagerSql = SqlCapture.stop().size();
        assertTrue(eager.stream().allMatch(p -> util.isLoaded(p, "carrier")));

        SqlCapture.start();
        // @start region="lazy-path"
        // the carrier stays lazy; the zone with its site and bins, and the label are read as mapped
        List<Pallet> pallets = qb.from(Pallet.class)
                .lazy(p -> p.getCarrier())
                .orderBy(p -> asc(p.getId()))
                .toList();
        // @end
        List<String> sql = SqlCapture.stop();
        assertEquals(3, pallets.size());
        for (Pallet p : pallets) {
            assertFalse(util.isLoaded(p, "carrier"), "the given association stays lazy");
            assertTrue(Hibernate.isInitialized(p.getZone()));
            assertTrue(Hibernate.isInitialized(p.getZone().getSite()), "an EAGER association two levels down is read");
            assertTrue(Hibernate.isInitialized(p.getZone().getBins()), "an EAGER collection is read");
            assertEquals(2, p.getZone().getBins().size());
            assertTrue(Hibernate.isInitialized(p.getLabel()));
            assertTrue(Hibernate.isInitialized(p.getLabel().getSite()));
        }
        // the main query with joins, then one query for the bins of the zones
        assertEquals(2, sql.size(), sql.toString());
        assertTrue(eagerSql > sql.size(), "without lazy the EAGER associations take more selects: " + eagerSql);
    }

    @Test
    void deeperPathKeepsOnlyItsEnd() {
        List<Pallet> pallets = qb.from(Pallet.class).lazy(p -> p.getZone().getSite()).orderBy(p -> asc(p.getId())).toList();
        Pallet p = pallets.getFirst();
        assertTrue(Hibernate.isInitialized(p.getZone()));
        assertFalse(util.isLoaded(p.getZone(), "site"));
        assertTrue(Hibernate.isInitialized(p.getZone().getBins()));
        assertTrue(util.isLoaded(p, "carrier"));
    }

    @Test
    void lazyCollectionIsNotRead() {
        SqlCapture.start();
        List<Pallet> pallets = qb.from(Pallet.class).lazy(p -> p.getZone().getBins()).toList();
        List<String> sql = SqlCapture.stop();
        assertEquals(1, sql.size(), sql.toString());
        assertTrue(pallets.stream().noneMatch(p -> Hibernate.isInitialized(p.getZone().getBins())));
        assertTrue(pallets.stream().allMatch(p -> util.isLoaded(p, "carrier")));
    }

    @Test
    void pageCountsPallets() {
        // the EAGER bins are read by their own query, so limit counts pallets, not bins
        SqlCapture.start();
        List<Pallet> page = qb.from(Pallet.class).lazy(p -> p.getCarrier()).orderBy(p -> asc(p.getId())).limit(2).toList();
        List<String> sql = SqlCapture.stop();
        assertEquals(List.of(1L, 2L), page.stream().map(Pallet::getId).toList());
        assertTrue(page.stream().allMatch(p -> p.getZone().getBins().size() == 2));
        assertEquals(2, sql.size(), sql.toString());
        assertFalse(sql.getFirst().contains("bins"), "the bins are not joined in the main query: " + sql.getFirst());
    }

    @Test
    void cycleStopsAtTheSameType() {
        // Region.parent is a Region: the walk stops there, so the parent stays lazy (rule (a))
        Region r = qb.from(Region.class).lazy(x -> x.getSite()).where(x -> x.getId() == 3L).one().orElseThrow();
        assertFalse(util.isLoaded(r, "site"));
        assertFalse(util.isLoaded(r, "parent"), "the walk stops at a type already on the path");
    }

    @Test
    void inverseOneToOneIsReadButItsOwnAssociationsFollowThePath() {
        // from the label: the inverse pallet cannot be lazy; it is a new type on the path, so its EAGER zone is read too
        PalletLabel label = qb.from(PalletLabel.class).lazy(l -> l.getSite()).where(l -> l.getId() == 1L).one().orElseThrow();
        assertFalse(util.isLoaded(label, "site"));
        assertTrue(Hibernate.isInitialized(label.getPallet()));
        assertTrue(Hibernate.isInitialized(label.getPallet().getZone()));

        // lazy on the inverse side itself: it is still read, only its own associations stay lazy
        SqlCapture.start();
        PalletLabel kept = qb.from(PalletLabel.class).lazy(l -> l.getPallet()).where(l -> l.getId() == 2L).one().orElseThrow();
        List<String> sql = SqlCapture.stop();
        assertTrue(Hibernate.isInitialized(kept.getPallet()));
        assertFalse(util.isLoaded(kept.getPallet(), "zone"));
        assertTrue(util.isLoaded(kept, "site"));
        assertEquals(1, sql.size(), sql.toString());
    }

    @Test
    void joinQueryUsesTheMainEntity() {
        List<Pallet> pallets = qb.from(Pallet.class)
                .join(Zone.class, (p, z) -> p.getZone() == z)
                .lazy((p, z) -> p.getCarrier())
                .toList();
        assertEquals(3, pallets.size());
        assertTrue(pallets.stream().noneMatch(p -> util.isLoaded(p, "carrier")));
        assertTrue(pallets.stream().allMatch(p -> Hibernate.isInitialized(p.getZone().getBins())));

        TranslationException e = assertThrows(TranslationException.class, () -> qb.from(Pallet.class)
                .join(Zone.class, (p, z) -> p.getZone() == z)
                .lazy((p, z) -> z.getSite()));
        assertTrue(e.getMessage().contains("LQL-3084"), e.getMessage());
    }

    @Test
    void travelsThroughOrderByAndStream() {
        try (var stream = qb.from(Pallet.class).lazy(p -> p.getCarrier()).orderBy(p -> asc(p.getId())).toStream()) {
            List<Pallet> pallets = stream.toList();
            assertEquals(3, pallets.size());
            assertTrue(pallets.stream().allMatch(p -> Hibernate.isInitialized(p.getZone().getBins())));
            assertTrue(pallets.stream().noneMatch(p -> util.isLoaded(p, "carrier")));
        }
        Pallet first = qb.from(Pallet.class).orderBy(p -> asc(p.getId())).lazy(p -> p.getCarrier()).first().orElseThrow();
        assertFalse(util.isLoaded(first, "carrier"));
        assertTrue(Hibernate.isInitialized(first.getZone().getBins()));
    }

    @Test
    void valueOnlySelectIgnoresIt() {
        List<Long> ids = qb.from(Pallet.class).lazy(p -> p.getCarrier()).orderBy(p -> asc(p.getId())).select(p -> p.getId()).toList();
        assertEquals(List.of(1L, 2L, 3L), ids);
    }

    @Test
    void errors() {
        // with lazyOthers(), in either order
        assertTrue(assertThrows(IllegalStateException.class, () -> qb.from(Pallet.class).lazy(p -> p.getCarrier()).lazyOthers())
                .getMessage().contains("LQL-4067"));
        assertTrue(assertThrows(IllegalStateException.class, () -> qb.from(Pallet.class).lazyOthers().lazy(p -> p.getCarrier()))
                .getMessage().contains("LQL-4067"));
        // with an entity graph hint, when the query runs
        SelectQuery<Pallet> withGraph = qb.from(Pallet.class).lazy(p -> p.getCarrier())
                .hint("jakarta.persistence.loadgraph", emf.createEntityManager().createEntityGraph(Pallet.class));
        assertTrue(assertThrows(IllegalStateException.class, withGraph::toList).getMessage().contains("LQL-4068"));
        // a fetch path that is a lazy path, or goes through one
        SelectQuery<Pallet> same = qb.from(Pallet.class).fetch(p -> p.getCarrier()).lazy(p -> p.getCarrier());
        assertTrue(assertThrows(TranslationException.class, same::toList).getMessage().contains("LQL-3083"));
        SelectQuery<Pallet> through = qb.from(Pallet.class).lazy(p -> p.getZone()).fetch(p -> p.getZone().getBins());
        assertTrue(assertThrows(TranslationException.class, through::toList).getMessage().contains("LQL-3083"));
        // a select that holds an entity
        var entities = qb.from(Pallet.class).lazy(p -> p.getCarrier()).select(p -> p.getZone());
        assertTrue(assertThrows(TranslationException.class, entities::toList).getMessage().contains("LQL-3085"));
        // the path rules of fetch
        assertTrue(assertThrows(TranslationException.class, () -> qb.from(Pallet.class).lazy(p -> p.getId()))
                .getMessage().contains("LQL-3072"));
    }

    @Test
    void virtualThreadsShareThePlan() throws Exception {
        List<Callable<String>> work = new ArrayList<>();
        for (int i = 0; i < 16; i++) {
            work.add(() -> {
                List<Pallet> pallets = qb.from(Pallet.class).lazy(p -> p.getCarrier()).orderBy(p -> asc(p.getId())).toList();
                return pallets.stream().map(p -> p.getId() + ":" + util.isLoaded(p, "carrier") + ":"
                        + p.getZone().getBins().size()).toList().toString();
            });
        }
        try (ExecutorService pool = Executors.newVirtualThreadPerTaskExecutor()) {
            for (Future<String> f : pool.invokeAll(work)) assertEquals("[1:false:2, 2:false:2, 3:false:2]", f.get());
        }
    }

    private void clean() {
        inTransaction(em -> {
            em.createQuery("update Region r set r.parent = null").executeUpdate();
            for (String e : List.of("Region", "Pallet", "PalletLabel", "Bin", "Zone", "Site")) {
                em.createQuery("delete from " + e).executeUpdate();
            }
        });
    }

    private void inTransaction(Consumer<EntityManager> work) {
        EntityManager em = emf.createEntityManager();
        try {
            em.getTransaction().begin();
            work.accept(em);
            em.getTransaction().commit();
        } finally {
            if (em.getTransaction().isActive()) em.getTransaction().rollback();
            em.close();
        }
    }

    @EnableAutoConfiguration
    @AutoConfigurationPackage(basePackages = "org.lambdaql.query")
    static class Context {
    }
}
