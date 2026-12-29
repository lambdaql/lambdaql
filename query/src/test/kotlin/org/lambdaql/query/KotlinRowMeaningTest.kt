package org.lambdaql.query

import jakarta.persistence.EntityManagerFactory
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.lambdaql.exception.LambdaQLException
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.autoconfigure.AutoConfigurationPackage
import org.springframework.boot.autoconfigure.EnableAutoConfiguration
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.test.context.ActiveProfiles

/**
 * The Kotlin forms of the rules in [RowMeaningTest]: number conversions (`toInt()`, `toDouble()`), text functions behind a
 * missing association, `if` as a value, and left-joined rows. The expected rows are worked out from the seeded data.
 */
@SpringBootTest(classes = [KotlinRowMeaningTest.Context::class])
@ActiveProfiles("test")
class KotlinRowMeaningTest {

    @Autowired
    private lateinit var emf: EntityManagerFactory

    private lateinit var qb: QueryBuilder
    private var a = 0L
    private var b = 0L
    private var c = 0L

    @BeforeEach
    fun seed() {
        qb = QueryBuilder(emf)
        val em = emf.createEntityManager()
        try {
            em.transaction.begin()
            for (e in listOf("Payment", "OrderLine", "Item", "Order", "Customer")) em.createQuery("delete from $e").executeUpdate()
            val kim = Customer(1, "Kim", null)
            val lee = Customer(2, "Lee", null)
            listOf(kim, lee, Customer(3, "Park", null)).forEach(em::persist)
            fun order(status: Int, cnt: Int, price: Double, customer: Customer?) = Order().apply {
                this.status = status.toShort()
                this.cnt = cnt
                this.price = price
                this.customer = customer
            }.also(em::persist)
            val rows = listOf(order(1, 5, 10.0, kim), order(1, 1, 5.9, null), order(5, 2, 7.5, lee))
            em.transaction.commit()
            a = rows[0].id
            b = rows[1].id
            c = rows[2].id
        } finally {
            if (em.transaction.isActive) em.transaction.rollback()
            em.close()
        }
    }

    private fun ids(q: SelectQuery<Order>) = q.toList().map { it.id }.sorted()

    @Test
    fun castThatCutsTheFractionIsRefused() {
        val e = assertThrows(LambdaQLException::class.java) { qb.from(Order::class.java).where { it.price!!.toInt() == 5 } }
        assertEquals("LQL-3077", e.code())
    }

    @Test
    fun toDoubleBeforeDivision() {
        assertEquals(listOf(a, b, c), ids(qb.from(Order::class.java).where { it.cnt!!.toDouble() / it.status > 0.3 }))
    }

    @Test
    fun capturedFractionInCalculation() {
        val d = 2.0
        assertEquals(listOf(a, b), ids(qb.from(Order::class.java).where { it.cnt!! >= it.status / d }))
    }

    @Test
    fun textFunctionBehindMissingAssociation() {
        assertEquals(listOf(a, b, c), ids(qb.from(Order::class.java).where { it.status.toInt() == 1 || it.customer!!.name.lowercase() == "lee" }))
        assertEquals(listOf(a, b, c), ids(qb.from(Order::class.java).where { it.status.toInt() == 1 || it.customer?.name?.lowercase() == "lee" }))
        assertEquals(listOf(b), ids(qb.from(Order::class.java).where { it.customer == null || it.customer!!.name.length > 100 }))
    }

    @Test
    fun ifValueBehindMissingAssociation() {
        assertEquals(listOf(a, b), ids(qb.from(Order::class.java).where { (if (it.status.toInt() == 1) "none" else it.customer!!.name) == "none" }))
    }

    @Test
    fun wholeCalculationWithCapturedFraction() {
        val limit = 3.5
        assertEquals(listOf(a, c), ids(qb.from(Order::class.java).where { it.cnt!! * 2 > limit }))
        assertEquals(listOf(a, c), ids(qb.from(Order::class.java).where { it.cnt!! + it.status > limit }))
    }

    @Test
    fun leftJoinedRowWithoutMatch() {
        val q = qb.from(Customer::class.java).leftJoin(Order::class.java) { cu, o -> o.customer == cu }.where { _, o -> o.id == null }
        assertEquals(listOf("Park"), q.toList().map { it.name })
    }

    @EnableAutoConfiguration
    @AutoConfigurationPackage
    class Context
}
