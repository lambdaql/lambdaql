package org.lambdaql.query

import jakarta.persistence.EntityManagerFactory
import org.hibernate.Hibernate
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertSame
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.lambdaql.exception.LambdaQLException
import org.lambdaql.exception.TranslationException
import org.lambdaql.engine.ir.FetchPath
import org.lambdaql.query.By.asc
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.autoconfigure.AutoConfigurationPackage
import org.springframework.boot.autoconfigure.EnableAutoConfiguration
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.test.context.ActiveProfiles

/**
 * Kotlin association fetch (ROADMAP D87): path lambdas with properties and the safe call `?.`, the number of SQL
 * statements of a to-one and a collection fetch, and the fetch of entities in a data class or a `Pair`.
 */
@SpringBootTest(classes = [KotlinFetchQueryTest.Context::class])
@ActiveProfiles("test")
class KotlinFetchQueryTest {

    @Autowired
    private lateinit var emf: EntityManagerFactory

    /** A builder that opens an entity manager per query: lazy loading after the query is not possible. */
    private lateinit var qb: QueryBuilder

    @BeforeEach
    fun setUp() {
        qb = QueryBuilder(emf)
    }

    @Test
    fun fetchPathWithSafeCall() {
        // @start region="fetch-path"
        // read each order together with its customer, and each customer together with its orders
        val query = qb.from(Order::class.java)
            .where { it.price > 10 }
            .fetch { it.customer }
            .fetch { it.customer?.orders }
        // @end
        assertEquals(listOf(FetchPath(0, listOf("customer"), false)), query.fetchPlan().toOne())
        assertEquals(listOf(FetchPath(0, listOf("customer", "orders"), true)), query.fetchPlan().collections())
    }

    @Test
    fun fetchRejectsKotlinNonPath() {
        assertEquals("LQL-3072", assertThrows(LambdaQLException::class.java) { qb.from(Order::class.java).fetch { it.price } }.code())
        assertEquals("LQL-3073", assertThrows(LambdaQLException::class.java) { qb.from(Order::class.java).fetch { it } }.code())
        assertEquals("LQL-3074", assertThrows(LambdaQLException::class.java) {
            qb.from(Customer::class.java).fetch { it.orders.first().customer }
        }.code())
    }

    @Test
    fun joinQueryFetch() {
        // a lambda with all entities, and on a sorted join also the inherited one-entity form: both go to one plan
        val query = qb.from(Order::class.java)
            .join(Customer::class.java) { o, c -> o.customer?.id == c.id }
            .fetch { o, _ -> o.customer }
            .orderBy { o, _ -> o.id }
            .fetch { o, _ -> o.customer?.orders }
            .fetch { it.customer }
        assertEquals(listOf(FetchPath(0, listOf("customer"), false)), query.fetchPlan().toOne())
        assertEquals(listOf(FetchPath(0, listOf("customer", "orders"), true)), query.fetchPlan().collections())
        // the result is orders only: a path from the customer of the join fails when the query runs
        val joined = qb.from(Order::class.java).join(Customer::class.java) { o, c -> o.customer?.id == c.id }
            .fetch { _, c -> c.orders }
        assertEquals("LQL-3075", assertThrows(TranslationException::class.java) { joined.toList() }.code())
    }

    /** An order id and the customer entity of the order. */
    data class OrderView(val id: Long?, val customer: Customer?)

    /** Writes 3 customers with 2, 0 and 3 orders. */
    private fun seed() {
        val em = emf.createEntityManager()
        try {
            em.transaction.begin()
            for (e in listOf("Item", "Order", "Customer")) em.createQuery("delete from $e").executeUpdate()
            for ((c, count) in listOf(2, 0, 3).withIndex().map { (i, n) -> i + 1 to n }) {
                val customer = Customer(c, "c$c", null)
                em.persist(customer)
                for (k in 1..count) em.persist(Order(customer, "p$c$k").apply { price = c * 10.0 + k })
            }
            em.transaction.commit()
        } finally {
            if (em.transaction.isActive) em.transaction.rollback()
            em.close()
        }
    }

    /** The order count of a customer in the seed data. */
    private fun expectedOrders(customer: Customer) = if (customer.id == 1) 2 else 3

    @Test
    fun toOneFetch() {
        seed()
        SqlCapture.start()
        // @start region="fetch-to-one"
        // read the orders and their customers with one query (left join fetch)
        val orders = qb.from(Order::class.java)
            .fetch { it.customer }
            .toList()
        val names = orders.map { it.customer?.name }   // no query per order
        // @end
        val sql = SqlCapture.stop()
        assertEquals(1, sql.size, "one SQL statement, no query per customer: $sql")
        assertEquals(5, names.size)
        assertEquals("select e0 from Order e0 left join fetch e0.customer j1",
            qb.from(Order::class.java).fetch { it.customer }.toHql().hql())
        // the entity manager of the query is closed, and the customers are loaded
        for (o in orders) assertTrue(Hibernate.isInitialized(o.customer))
    }

    @Test
    fun toOneFetchUsesJoinOfCondition() {
        // @start region="fetch-where-join"
        // the condition joins the customer with an inner join, and the fetch uses that join (one alias, no left join)
        val query = qb.from(Order::class.java)
            .where { it.customer?.name == "Kim" }
            .fetch { it.customer }
        assertEquals("select e0 from Order e0 join fetch e0.customer j1 where j1.name = 'Kim'", query.toHql().hql())
        // @end
    }

    @Test
    fun collectionFetch() {
        seed()
        SqlCapture.start()
        // @start region="fetch-collection"
        // read the orders and their customers, then the orders of those customers with one more query
        val orders = qb.from(Order::class.java)
            .fetch { it.customer?.orders }
            .toList()
        // @end
        val sql = SqlCapture.stop()
        assertEquals(2, sql.size, "the main query and one query for the orders: $sql")
        assertEquals(5, orders.size)
        for (o in orders) {
            val own = o.customer!!.orders
            assertTrue(Hibernate.isInitialized(own))
            // a customer is on many rows, but its orders are read once: no element twice
            assertEquals(expectedOrders(o.customer!!), own.size)
            assertEquals(own.size, own.map { it.id }.distinct().size)
            assertTrue(own.any { it === o }, "the same instance as the row")
        }
        // paging counts the customers, and every order of a customer on the page is read
        val page = qb.from(Customer::class.java).fetch { it.orders }.orderBy { c -> asc(c.id) }.limit(2).toList()
        assertEquals(listOf("c1", "c2"), page.map { it.name })
        assertEquals(listOf(2, 0), page.map { it.orders.size })
    }

    @Test
    fun dataClassProjectionFetch() {
        seed()
        SqlCapture.start()
        // @start region="fetch-projection"
        // the data class holds the customer entity: its orders are read with one more query, before the rows are made
        val views = qb.from(Order::class.java)
            .fetch { it.customer?.orders }
            .select { o -> OrderView(o.id, o.customer) }
            .toList()
        // @end
        val sql = SqlCapture.stop()
        assertEquals(2, sql.size, "the main query and one query for the orders: $sql")
        assertEquals(5, views.size)
        for (v in views) {
            val customer = v.customer!!
            assertTrue(Hibernate.isInitialized(customer.orders), "orders of ${customer.name}")
            assertEquals(expectedOrders(customer), customer.orders.size)
        }
    }

    @Test
    fun pairProjectionFetch() {
        seed()
        SqlCapture.start()
        // @start region="fetch-pair"
        // a Pair can hold the entity too
        val pairs = qb.from(Order::class.java)
            .fetch { it.customer?.orders }
            .select { o -> o.id to o.customer }
            .toList()
        // @end
        val sql = SqlCapture.stop()
        assertEquals(2, sql.size, "the main query and one query for the orders: $sql")
        assertEquals(5, pairs.size)
        for ((_, customer) in pairs) {
            assertTrue(Hibernate.isInitialized(customer!!.orders), "orders of ${customer.name}")
            assertEquals(expectedOrders(customer), customer.orders.size)
        }
        // the same customer is one object on every row
        val c3 = pairs.map { it.second!! }.filter { it.id == 3 }
        assertEquals(3, c3.size)
        assertSame(c3[0], c3[1])
        // a to-one path in a Pair: the selected order gets a fetch join for its customer, in the same query
        val toOne = qb.from(Order::class.java)
            .fetch { it.customer }
            .select { o -> o.id to o }
        assertEquals("select e0.id, e0 from Order e0 left join fetch e0.customer j1", toOne.toHql().hql())
        SqlCapture.start()
        val rows = toOne.toList()
        assertEquals(1, SqlCapture.stop().size)
        for ((_, o) in rows) assertTrue(Hibernate.isInitialized(o.customer))
    }

    @Test
    fun joinQueryFetchRuns() {
        seed()
        SqlCapture.start()
        // @start region="fetch-join"
        // the fetch lambda gets all entities of the join; the result is the main entity, so the path starts at o
        val orders = qb.from(Order::class.java)
            .join(Customer::class.java) { o, c -> o.customer?.id == c.id }
            .where { _, c -> c.name == "c3" }
            .fetch { o, _ -> o.customer }
            .toList()
        // @end
        val sql = SqlCapture.stop()
        assertEquals(1, sql.size, "one SQL statement: $sql")
        assertEquals(listOf("p31", "p32", "p33"), orders.map { it.product }.sorted())
        for (o in orders) {
            assertTrue(Hibernate.isInitialized(o.customer))
            assertEquals("c3", o.customer?.name)
        }
    }

    /** Minimal Spring context: the datasource chosen by application-test.yaml and the test entities. */
    @EnableAutoConfiguration
    @AutoConfigurationPackage(basePackages = ["org.lambdaql.query"])
    class Context
}
