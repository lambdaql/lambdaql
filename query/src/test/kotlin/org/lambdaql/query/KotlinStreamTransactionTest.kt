package org.lambdaql.query

import jakarta.persistence.EntityManagerFactory
import jakarta.persistence.TransactionRequiredException
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.lambdaql.query.By.asc
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.autoconfigure.AutoConfigurationPackage
import org.springframework.boot.autoconfigure.EnableAutoConfiguration
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.orm.jpa.SharedEntityManagerCreator
import org.springframework.test.context.ActiveProfiles
import org.springframework.transaction.PlatformTransactionManager
import org.springframework.transaction.support.TransactionTemplate

/** Kotlin `toStream()` with a Spring shared entity manager needs a transaction (ROADMAP D88). */
@SpringBootTest(classes = [KotlinStreamTransactionTest.Context::class])
@ActiveProfiles("test")
class KotlinStreamTransactionTest {

    @Autowired
    private lateinit var emf: EntityManagerFactory

    @Autowired
    private lateinit var txManager: PlatformTransactionManager

    private lateinit var qb: QueryBuilder

    data class OrderView(val id: Long, val price: Double)

    @BeforeEach
    fun seed() {
        qb = QueryBuilder(SharedEntityManagerCreator.createSharedEntityManager(emf))
        val em = emf.createEntityManager()
        try {
            em.transaction.begin()
            for (e in listOf("Item", "Order", "Customer", "Archive", "VOrder", "IdOrder")) em.createQuery("delete from $e").executeUpdate()
            for (i in 1..6) em.persist(Order().apply { price = i * 10.0; isActive = i % 2 == 1 })
            em.transaction.commit()
        } finally {
            if (em.transaction.isActive) em.transaction.rollback()
            em.close()
        }
    }

    @Test
    fun streamNeedsTransaction() {
        // @start region="stream-needs-transaction"
        // a shared entity manager (Spring) without a transaction: the cursor is not opened, no row is read
        val e = assertThrows(TransactionRequiredException::class.java) {
            qb.from(Order::class.java).orderBy { o -> asc(o.price) }.toStream()
        }
        // @end
        assertTrue(e.message!!.contains("LQL-4056"), e.message)
    }

    @Test
    fun exportSelectedValues() {
        val lines = mutableListOf<String>()
        TransactionTemplate(txManager).executeWithoutResult {
            // @start region="stream-export"
            // a large export inside a transaction: values (not entities) are read in parts and not kept in memory
            qb.from(Order::class.java)
                .orderBy { o -> asc(o.price) }
                .select { o -> OrderView(o.id, o.price) }
                .fetchSize(500)
                .toStream()
                .use { rows -> rows.forEach { lines += "${it.id},${it.price}" } }
            // @end
        }
        assertEquals(6, lines.size)
        assertTrue(lines.first().endsWith(",10.0"), lines.first())
    }

    /** Minimal Spring context: the datasource chosen by application-test.yaml and the test entities. */
    @EnableAutoConfiguration
    @AutoConfigurationPackage(basePackages = ["org.lambdaql.query"])
    class Context
}
