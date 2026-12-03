package org.lambdaql.query

import jakarta.persistence.EntityManagerFactory
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.lambdaql.query.By.asc
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.autoconfigure.AutoConfigurationPackage
import org.springframework.boot.autoconfigure.EnableAutoConfiguration
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.test.context.ActiveProfiles

/** Kotlin `toStream()` reads the same rows as `toList()` (ROADMAP D85). */
@SpringBootTest(classes = [KotlinStreamQueryTest.Context::class])
@ActiveProfiles("test")
class KotlinStreamQueryTest {

    @Autowired
    private lateinit var emf: EntityManagerFactory

    private lateinit var qb: QueryBuilder

    @BeforeEach
    fun seed() {
        qb = QueryBuilder(emf)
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
    fun sameRowsAsList() {
        val prices = mutableListOf<Double>()
        // @start region="to-stream"
        // the rows are read while the stream is used; use closes it (it holds a database cursor)
        qb.from(Order::class.java)
            .where { it.isActive }
            .orderBy { o -> asc(o.price) }
            .toStream()
            .use { rows -> rows.forEach { prices += it.price } }
        // @end
        assertEquals(listOf(10.0, 30.0, 50.0), prices)
    }

    /** Minimal Spring context: the datasource chosen by application-test.yaml and the test entities. */
    @EnableAutoConfiguration
    @AutoConfigurationPackage(basePackages = ["org.lambdaql.query"])
    class Context
}
