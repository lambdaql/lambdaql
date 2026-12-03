package org.lambdaql.query

import jakarta.persistence.EntityManagerFactory
import org.hibernate.Session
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

/** Kotlin query hints (ROADMAP D86): `readOnly()`, `fetchSize(n)`, `hint(name, value)` and `warmUp()`. */
@SpringBootTest(classes = [KotlinQueryHintsTest.Context::class])
@ActiveProfiles("test")
class KotlinQueryHintsTest {

    @Autowired
    private lateinit var emf: EntityManagerFactory

    @BeforeEach
    fun seed() {
        val em = emf.createEntityManager()
        try {
            em.transaction.begin()
            for (e in listOf("Item", "Order", "Customer", "Archive", "VOrder", "IdOrder")) em.createQuery("delete from $e").executeUpdate()
            for (i in 1..4) em.persist(Order().apply { price = i * 10.0; isActive = true })
            em.transaction.commit()
        } finally {
            if (em.transaction.isActive) em.transaction.rollback()
            em.close()
        }
    }

    @Test
    fun readOnlyAndHints() {
        val em = emf.createEntityManager()
        try {
            em.transaction.begin()
            val qb = QueryBuilder(em)
            // @start region="read-only"
            // entities read only to show them: no snapshot for dirty checking, so changes are not written
            val rows = qb.from(Order::class.java)
                .where { it.isActive }
                .orderBy { o -> asc(o.price) }
                .readOnly()
                .toList()
            // @end
            assertTrue(rows.all { em.unwrap(Session::class.java).isReadOnly(it) })
            em.transaction.commit()
        } finally {
            if (em.transaction.isActive) em.transaction.rollback()
            em.close()
        }
        val qb = QueryBuilder(emf)
        // @start region="hints"
        // the JDBC fetch size for a large read, and any JPA hint: here a time limit in milliseconds
        val prices = qb.from(Order::class.java)
            .orderBy { o -> asc(o.price) }
            .fetchSize(500)
            .hint("jakarta.persistence.query.timeout", 5000)
            .toStream()
            .use { rows -> rows.map { it.price }.toList() }

        // when the application starts (without Spring Boot): loads the HQL parser and the lambda analysis
        QueryBuilder(emf).warmUp()
        // @end
        assertEquals(listOf(10.0, 20.0, 30.0, 40.0), prices)
    }

    /** Minimal Spring context: the datasource chosen by application-test.yaml and the test entities. */
    @EnableAutoConfiguration
    @AutoConfigurationPackage(basePackages = ["org.lambdaql.query"])
    class Context
}
