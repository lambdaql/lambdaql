package org.lambdaql.query

import jakarta.persistence.EntityManagerFactory
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.lambdaql.Agg
import org.lambdaql.Win
import org.lambdaql.exception.LambdaQLException
import org.lambdaql.query.By.asc
import org.lambdaql.query.By.desc
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.autoconfigure.AutoConfigurationPackage
import org.springframework.boot.autoconfigure.EnableAutoConfiguration
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.test.context.ActiveProfiles
import java.math.BigDecimal
import java.time.LocalDateTime

/** Kotlin forms of the BigDecimal calculations (D93), the date functions (D94), groupBy after a join (D95) window functions (D96) and union (D97). */
@SpringBootTest(classes = [KotlinCalculationTest.Context::class])
@ActiveProfiles("test")
class KotlinCalculationTest {

    @Autowired
    private lateinit var emf: EntityManagerFactory

    private lateinit var qb: QueryBuilder

    data class Line(val id: Long?, val total: BigDecimal?)
    data class Month(val year: Int, val month: Int, val cnt: Long)
    data class CustomerSum(val name: String?, val orders: Long, val total: Double?)

    @BeforeEach
    fun seed() {
        qb = QueryBuilder(emf)
        val em = emf.createEntityManager()
        try {
            em.transaction.begin()
            for (e in listOf("Ledger", "Item", "Order", "Customer", "Archive", "VOrder", "IdOrder")) em.createQuery("delete from $e").executeUpdate()
            for ((i, a) in listOf("10.50", "20.00", "30.25").withIndex()) {
                em.persist(Ledger().apply { id = i + 1L; amount = BigDecimal(a); cnt = i + 1 })
            }
            val kim = Customer(1, "Kim", null).also { em.persist(it) }
            for (month in 1..3) {
                em.persist(Order().apply {
                    price = month * 100.0
                    customer = if (month == 3) null else kim
                    updateAt = LocalDateTime.of(2026, month, 10, 9, 30, 40)
                })
            }
            em.transaction.commit()
        } finally {
            if (em.transaction.isActive) em.transaction.rollback()
            em.close()
        }
    }

    @Test
    fun decimalOperators() {
        // @start region="decimal"
        val rate = BigDecimal("1.001")
        // the operators + - * and unary - on BigDecimal become SQL operators
        val q = qb.from(Ledger::class.java)
            .where { it.amount!! * rate - BigDecimal.ONE > BigDecimal("19") }
            .select { Line(it.id, it.amount!! * it.cnt!!.toBigDecimal()) }
        assertEquals("select e0.id, (e0.amount * e0.cnt) from Ledger e0" +
            " where ((e0.amount * cast(:p1 as BigDecimal(38,10))) - cast(:p2 as BigDecimal(38,10))) > :p3", q.toHql().hql())
        // @end
        assertEquals(mapOf(2L to 0, 3L to 0), q.toList().associate { it.id to it.total!!.compareTo(BigDecimal(if (it.id == 2L) "40" else "90.75")) })
        assertEquals(1, qb.from(Ledger::class.java).where { -it.amount!! > BigDecimal("-15") }.count())
        assertEquals(2, qb.update(Ledger::class.java).set { it.amount = it.amount!! * rate }.where { it.cnt!! >= 2 }.execute())
        // the operator / rounds with the scale of the left side, which databases do not
        assertThrows(LambdaQLException::class.java) { qb.from(Ledger::class.java).where { it.amount!! / rate > BigDecimal.ONE } }
    }

    @Test
    fun dateFunctions() {
        // @start region="date"
        val q = qb.from(Order::class.java)
            .where { it.updateAt!!.year == 2026 }
            .groupBy { it.updateAt!!.year to it.updateAt!!.monthValue }
            .select { Month(it.updateAt!!.year, it.updateAt!!.monthValue, Agg.count()) }
        assertEquals("select year(e0.updateAt), month(e0.updateAt), count(*) from Order e0 where year(e0.updateAt) = 2026" +
            " group by year(e0.updateAt), month(e0.updateAt)", q.toHql().hql())
        // @end
        assertEquals((1..3).map { Month(2026, it, 1) }, q.toList().sortedBy { it.month })
        val now = LocalDateTime.of(2026, 3, 1, 0, 0)
        val over = qb.from(Order::class.java).where { it.updateAt!!.plusDays(30).isBefore(now) }
        assertEquals("select e0 from Order e0 where timestampadd(day, 30, e0.updateAt) < :p1", over.toHql().hql())
        assertEquals(1, over.count())
        val time = now.toLocalDate()
        assertEquals(1, qb.from(Order::class.java).where { it.updateAt!!.toLocalDate() > time }.count())
    }

    @Test
    fun refusedDecimalOperators() {
        val two = BigDecimal("2")
        assertEquals("LQL-3008", assertThrows(LambdaQLException::class.java) { qb.from(Ledger::class.java).where { it.amount!! / two > two } }.code())
        assertEquals("LQL-3008", assertThrows(LambdaQLException::class.java) { qb.from(Ledger::class.java).where { it.amount!! % two > two } }.code())
    }

    @Test
    fun groupAfterJoin() {
        // @start region="join-group"
        val q = qb.from(Order::class.java)
            .join(Customer::class.java) { o, c -> o.customer == c }
            .groupBy { _, c -> c.name }
            .having { o, _ -> Agg.sum(o.price) > 100 }
            .select { o, c -> CustomerSum(c.name, Agg.count(), Agg.sum(o.price)) }
        assertEquals("select e1.name, count(*), sum(e0.price) from Order e0 join Customer e1 on e0.customer = e1" +
            " group by e1.name having sum(e0.price) > 100.0", q.toHql().hql())
        // @end
        assertEquals(listOf(CustomerSum("Kim", 2, 300.0)), q.toList())
    }

    data class Ranked(val id: Long?, val name: String?, val rank: Long)

    @Test
    fun window() {
        // @start region="window"
        // the place of each order among the orders of its customer
        val rows = qb.from(Order::class.java)
            .select { Ranked(it.id, it.customer?.name, Win.partitionBy(it.customer?.id).orderBy(desc(it.price).asc(it.id)).rank()) }
        assertEquals("select e0.id, j1.name, rank() over (partition by e0.customer.id order by e0.price desc, e0.id asc)" +
            " from Order e0 left join e0.customer j1", rows.toHql().hql())
        // the highest order of each customer
        val top = qb.from(rows).where { it.rank == 1L }
        // @end
        assertEquals(1, top.toList().count { it.name == "Kim" })
        val total = qb.from(Order::class.java).select { Win.all().sum(it.price) }.toList()
        assertEquals(1, total.distinct().size)
    }

    data class Entry(val kind: String, val id: Long?, val text: String?)

    @Test
    fun union() {
        // @start region="union"
        // orders and customers in one sorted list
        val rows = qb.from(Order::class.java).select { Entry("order", it.id, it.description) }
            .unionAll(qb.from(Customer::class.java).select { Entry("customer", it.id.toLong(), it.name) })
        val sorted = qb.from(rows).where { it.text != null }.orderBy { asc(it.kind).desc(it.id) }
        // @end
        assertEquals("select e0.kind, e0.id, e0.text from (select 'order' as kind, cast(d0.id as Long) as id, d0.description as text from Order d0" +
            " union all select 'customer' as kind, cast(d0.id as Long) as id, d0.name as text from Customer d0) e0" +
            " where e0.text is not null order by e0.kind asc nulls first, e0.id desc nulls last", sorted.toHql().hql())
        assertEquals(rows.toList().count { it.text != null }, sorted.toList().size)
        assertEquals("customer", sorted.toList().first().kind)
    }

    @EnableAutoConfiguration
    @AutoConfigurationPackage(basePackages = ["org.lambdaql.query"])
    class Context
}
