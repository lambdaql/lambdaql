package org.lambdaql.query

import jakarta.persistence.EntityManager
import jakarta.persistence.EntityManagerFactory
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Assertions.assertEquals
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
 * Kotlin `lazyOthers()` (ROADMAP D89): the EAGER customer of a [Crate] stays lazy, and a customer named by `fetch` is
 * read with a join.
 */
@SpringBootTest(classes = [KotlinLazyOthersTest.Context::class])
@ActiveProfiles("test")
class KotlinLazyOthersTest {

    @Autowired
    private lateinit var emf: EntityManagerFactory

    private lateinit var qb: QueryBuilder

    @BeforeEach
    fun setUp() {
        qb = QueryBuilder(emf)
        clean()
        inTransaction { em ->
            for (i in 1..3) {
                val customer = Customer(200 + i, "kc$i", null)
                em.persist(customer)
                em.persist(Crate(10L + i, "kk$i", customer))
            }
        }
    }

    @AfterEach
    fun tearDown() = clean()

    @Test
    fun eagerToOneStaysUnloaded() {
        SqlCapture.start()
        // @start region="lazy-others"
        // the crates only: the customer, mapped EAGER, stays lazy for this query
        val crates = qb.from(Crate::class.java)
            .lazyOthers()
            .orderBy { asc(it.id) }
            .toList()
        // @end
        val sql = SqlCapture.stop()
        assertEquals(1, sql.size, "one SQL statement: $sql")
        assertTrue(crates.none { emf.persistenceUnitUtil.isLoaded(it, "customer") })
    }

    @Test
    fun fetchedToOneIsLoaded() {
        SqlCapture.start()
        // @start region="lazy-others-fetch"
        // the customer is named by fetch, so it is read with a join; other EAGER associations stay lazy
        val crates = qb.from(Crate::class.java)
            .fetch { it.customer }
            .lazyOthers()
            .toList()
        // @end
        val sql = SqlCapture.stop()
        assertEquals(1, sql.size, "one SQL statement: $sql")
        assertTrue(crates.all { emf.persistenceUnitUtil.isLoaded(it, "customer") })
        assertTrue(crates.all { it.customer.name.startsWith("kc") })
    }

    private fun clean() = inTransaction { em ->
        em.createQuery("select k from Crate k", Crate::class.java).resultList.forEach(em::remove)
        em.flush()
        em.createQuery("delete from Customer c where c.id > 200 and c.id < 300").executeUpdate()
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

    /** Minimal Spring context: the datasource chosen by application-test.yaml and the test entities. */
    @EnableAutoConfiguration
    @AutoConfigurationPackage(basePackages = ["org.lambdaql.query"])
    class Context
}
