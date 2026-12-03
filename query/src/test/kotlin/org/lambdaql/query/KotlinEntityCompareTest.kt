package org.lambdaql.query

import jakarta.persistence.EntityManagerFactory
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.autoconfigure.AutoConfigurationPackage
import org.springframework.boot.autoconfigure.EnableAutoConfiguration
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.test.context.ActiveProfiles

/**
 * Kotlin `==` between entities compares the ids (ROADMAP D82).
 * Each test checks the HQL and compares the rows with the same test run in Kotlin on the ids.
 */
@SpringBootTest(classes = [KotlinEntityCompareTest.Context::class])
@ActiveProfiles("test")
class KotlinEntityCompareTest {

    @Autowired
    private lateinit var emf: EntityManagerFactory

    private lateinit var qb: QueryBuilder
    private lateinit var kim: Customer
    private lateinit var orders: List<Order>

    @BeforeEach
    fun seed() {
        qb = QueryBuilder(emf)
        val em = emf.createEntityManager()
        try {
            em.transaction.begin()
            for (e in listOf("Item", "Order", "Customer")) em.createQuery("delete from $e").executeUpdate()
            kim = Customer(1, "Kim", null)
            val lee = Customer(2, "Lee", null)
            em.persist(kim)
            em.persist(lee)
            for (c in listOf(kim, kim, lee, null)) {
                em.persist(Order().apply {
                    status = 1
                    customer = c
                })
            }
            em.transaction.commit()
            orders = em.createQuery("select o from Order o left join fetch o.customer", Order::class.java).resultList
        } finally {
            if (em.transaction.isActive) em.transaction.rollback()
            em.close()
        }
    }

    private fun kotlinIds(test: (Int?) -> Boolean) = orders.filter { test(it.customer?.id) }.map { it.id }.sorted()

    private fun ids(list: List<Order>) = list.map { it.id }.sorted()

    @Test
    fun captured() {
        val c = kim
        // @start region="entity-captured"
        // an entity compared with a captured entity: compared by the id, with no join
        val q = qb.from(Order::class.java).where { it.customer == c }
        assertEquals("select e0 from Order e0 where e0.customer = :p1", q.toHql().hql())
        // != follows the SQL meaning: an order without a customer is not returned
        val other = qb.from(Order::class.java).where { it.customer != c }
        assertEquals("select e0 from Order e0 where e0.customer <> :p1", other.toHql().hql())
        // @end
        assertEquals(kotlinIds { it == 1 }, ids(q.toList()))
        assertEquals(kotlinIds { it != null && it != 1 }, ids(other.toList()))
    }

    @Test
    fun joined() {
        // @start region="entity-join"
        // the entity of a join compared with an association
        val q = qb.from(Order::class.java)
            .join(Customer::class.java) { o, c -> o.customer == c }
            .where { _, c -> c.name == "Kim" }
        assertEquals("select e0 from Order e0 join Customer e1 on e0.customer = e1 where e1.name = 'Kim'",
            q.toHql().hql())
        // @end
        assertEquals(kotlinIds { it == 1 }, ids(q.toList()))
    }

    @Test
    fun nullValues() {
        // null written in the lambda: is null
        val none = qb.from(Order::class.java).where { it.customer == null }
        assertEquals("select e0 from Order e0 where e0.customer is null", none.toHql().hql())
        assertEquals(kotlinIds { it == null }, ids(none.toList()))
    }

    /** Minimal Spring context: the datasource chosen by application-test.yaml and the test entities. */
    @EnableAutoConfiguration
    @AutoConfigurationPackage(basePackages = ["org.lambdaql.query"])
    class Context
}
