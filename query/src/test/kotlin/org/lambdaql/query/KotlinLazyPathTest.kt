package org.lambdaql.query

import jakarta.persistence.EntityManager
import jakarta.persistence.EntityManagerFactory
import org.hibernate.Hibernate
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.lambdaql.query.By.asc
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.autoconfigure.AutoConfigurationPackage
import org.springframework.boot.autoconfigure.EnableAutoConfiguration
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.test.context.ActiveProfiles

/**
 * Kotlin `lazy(path)` (ROADMAP D89 stage 2): the carrier of a [Pallet] stays lazy, and the other EAGER associations,
 * also two levels down, are read as mapped.
 */
@SpringBootTest(classes = [KotlinLazyPathTest.Context::class])
@ActiveProfiles("test")
class KotlinLazyPathTest {

    @Autowired
    private lateinit var emf: EntityManagerFactory

    private lateinit var qb: QueryBuilder

    @BeforeEach
    fun setUp() {
        qb = QueryBuilder(emf)
        clean()
        inTransaction { em ->
            for (i in 1L..2L) {
                val site = Site(100 + i, "ks$i")
                val carrier = Site(110 + i, "kc$i")
                val printer = Site(120 + i, "kp$i")
                listOf(site, carrier, printer).forEach(em::persist)
                val zone = Zone(100 + i, site)
                em.persist(zone)
                em.persist(Bin(1000 + i, zone))
                val label = PalletLabel(100 + i, printer)
                em.persist(label)
                em.persist(Pallet(100 + i, zone, carrier, label))
            }
        }
    }

    @AfterEach
    fun tearDown() = clean()

    @Test
    fun onlyTheGivenAssociationStaysLazy() {
        SqlCapture.start()
        // @start region="lazy-path"
        // the carrier stays lazy; the zone with its site and bins, and the label are read as mapped
        val pallets = qb.from(Pallet::class.java)
            .lazy { it.carrier }
            .orderBy { asc(it.id) }
            .toList()
        // @end
        val sql = SqlCapture.stop()
        assertEquals(2, sql.size, "the main query and one query for the bins: $sql")
        val util = emf.persistenceUnitUtil
        assertTrue(pallets.none { util.isLoaded(it, "carrier") })
        assertTrue(pallets.all { Hibernate.isInitialized(it.zone.site) && it.zone.bins.size == 1 })
    }

    @Test
    fun deeperPathKeepsOnlyItsEnd() {
        val pallet = qb.from(Pallet::class.java).lazy { it.zone.site }.orderBy { asc(it.id) }.first().orElseThrow()
        assertFalse(emf.persistenceUnitUtil.isLoaded(pallet.zone, "site"))
        assertTrue(emf.persistenceUnitUtil.isLoaded(pallet, "carrier"))
    }

    @Test
    fun notWithLazyOthers() {
        val e = assertThrows(IllegalStateException::class.java) {
            qb.from(Pallet::class.java).lazy { it.carrier }.lazyOthers()
        }
        assertTrue(e.message!!.contains("LQL-4067"), e.message)
    }

    private fun clean() = inTransaction { em ->
        for (e in listOf("Pallet", "PalletLabel", "Bin", "Zone")) em.createQuery("delete from $e where id > 100").executeUpdate()
        em.createQuery("delete from Site where id > 100").executeUpdate()
    }

    private fun inTransaction(work: (EntityManager) -> Unit) {
        val em = emf.createEntityManager()
        try {
            em.transaction.begin()
            work(em)
            em.transaction.commit()
        } finally {
            if (em.transaction.isActive) em.transaction.rollback()
            em.close()
        }
    }

    @EnableAutoConfiguration
    @AutoConfigurationPackage(basePackages = ["org.lambdaql.query"])
    class Context
}
