package org.lambdaql.query

import jakarta.persistence.EntityManagerFactory
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.lambdaql.query.By.asc
import org.lambdaql.query.By.desc
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.autoconfigure.AutoConfigurationPackage
import org.springframework.boot.autoconfigure.EnableAutoConfiguration
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.test.context.ActiveProfiles

/**
 * Kotlin keyset paging: `after`, `before`, `afterKeys` and `beforeKeys` (ROADMAP D83).
 * The pages must be the same rows as one paged read of the whole order.
 */
@SpringBootTest(classes = [KotlinKeysetPagingTest.Context::class])
@ActiveProfiles("test")
class KotlinKeysetPagingTest {

    @Autowired
    private lateinit var emf: EntityManagerFactory

    private lateinit var qb: QueryBuilder

    data class OrderView(val id: Long?, val price: Double)

    @BeforeEach
    fun seed() {
        qb = QueryBuilder(emf)
        val em = emf.createEntityManager()
        try {
            em.transaction.begin()
            for (e in listOf("Item", "Order", "Customer", "Archive", "VOrder", "IdOrder")) em.createQuery("delete from $e").executeUpdate()
            val prices = listOf(10.0, 10.0, 20.0, 20.0, 20.0, 30.0, 30.0, 40.0, 50.0)
            val descriptions = listOf(null, "a", "b", null, "a", "b", null, "c", "a")
            for (i in prices.indices) {
                em.persist(Order().apply {
                    price = prices[i]
                    description = descriptions[i]
                })
            }
            em.transaction.commit()
        } finally {
            if (em.transaction.isActive) em.transaction.rollback()
            em.close()
        }
    }

    private fun ids(rows: List<Order>) = rows.map { it.id }

    @Test
    fun afterAndBefore() {
        val whole = qb.from(Order::class.java).orderBy { o -> asc(o.price) }.limit(100).toList()
        val page1 = whole.subList(0, 3)
        // @start region="keyset-after"
        // the next page: the rows after the last row of the page before
        val next = qb.from(Order::class.java)
            .orderBy { o -> asc(o.price) }
            .after(page1.last())
            .limit(3)
        assertEquals("select e0 from Order e0 where e0.price >= :p1 and (e0.price > :p1 or e0.id > :p2)"
            + " order by e0.price asc, e0.id asc", next.toHql().hql())

        // the page before: the rows just before the first row of a page, still in the query order
        val previous = qb.from(Order::class.java)
            .orderBy { o -> asc(o.price) }
            .before(whole[6])
            .limit(3)
        // @end
        assertEquals(ids(whole.subList(3, 6)), ids(next.toList()))
        assertEquals(ids(whole.subList(3, 6)), ids(previous.toList()))

        // @start region="usage-keyset"
        // keyset paging: the next page starts after the last row of the page before
        val nextPage = qb.from(Order::class.java).orderBy { o -> asc(o.price) }.after(page1.last()).limit(20).toList()
        // @end
        assertEquals(ids(whole.subList(3, whole.size)), ids(nextPage))
    }

    @Test
    fun keysAndValues() {
        val whole = qb.from(Order::class.java).orderBy { o -> desc(o.price) }.limit(100).toList()
        val price = whole[2].price
        val id = whole[2].id
        // @start region="keyset-keys"
        // the place given by values: one value per sort key, and the id last
        val next = qb.from(Order::class.java)
            .orderBy { o -> desc(o.price) }
            .afterKeys(price, id)
            .limit(3)

        // selected values have no row to read, so the place is given by values
        val views = qb.from(Order::class.java)
            .orderBy { o -> desc(o.price) }
            .select { OrderView(it.id, it.price) }
            .afterKeys(price, id)
            .limit(3)
        assertEquals("select e0.id, e0.price from Order e0 where e0.price <= :p1 and (e0.price < :p1 or e0.id > :p2)"
            + " order by e0.price desc, e0.id asc", views.toHql().hql())
        // @end
        assertEquals(ids(whole.subList(3, 6)), ids(next.toList()))
        assertEquals(ids(whole.subList(3, 6)), views.toList().map { it.id })
        assertEquals(ids(whole.subList(0, 2)), ids(qb.from(Order::class.java).orderBy { o -> desc(o.price) }
            .beforeKeys(price, id).toList()))
    }

    @Test
    fun nullKeysWalk() {
        val query = { qb.from(Order::class.java).orderBy { o -> asc(o.description).desc(o.price) } }
        val whole = query().limit(100).toList()
        val forward = mutableListOf<Long?>()
        var page = query().limit(2).toList()
        while (page.isNotEmpty()) {
            forward += ids(page)
            page = query().after(page.last()).limit(2).toList()
        }
        assertEquals(ids(whole), forward)
    }

    /** Minimal Spring context: the datasource chosen by application-test.yaml and the test entities. */
    @EnableAutoConfiguration
    @AutoConfigurationPackage(basePackages = ["org.lambdaql.query"])
    class Context
}
