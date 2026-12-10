package org.lambdaql.query

import com.zaxxer.hikari.HikariDataSource
import jakarta.persistence.EntityManagerFactory
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.yield
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Assertions.fail
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.autoconfigure.AutoConfigurationPackage
import org.springframework.boot.autoconfigure.EnableAutoConfiguration
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.context.annotation.Import
import org.springframework.orm.jpa.SharedEntityManagerCreator
import org.springframework.test.context.ActiveProfiles
import org.springframework.transaction.PlatformTransactionManager
import org.springframework.transaction.annotation.Transactional
import org.springframework.transaction.support.DefaultTransactionDefinition
import org.springframework.transaction.support.TransactionSynchronizationManager
import java.util.Collections
import java.util.concurrent.Executors
import javax.sql.DataSource

/**
 * Transaction handles with Kotlin coroutines (ROADMAP D88 9.2): the local mode handle keeps its session by reference, so
 * it stays valid when a coroutine resumes on another thread. A Spring transaction is bound to a thread, so it needs
 * a blocking function (pattern 1) or one thread for the whole transaction (pattern 2).
 */
@SpringBootTest(classes = [KotlinTransactionTest.Context::class])
@ActiveProfiles("test")
class KotlinTransactionTest {

    @Autowired
    private lateinit var emf: EntityManagerFactory

    @Autowired
    private lateinit var txManager: PlatformTransactionManager

    @Autowired
    private lateinit var dataSource: DataSource

    @Autowired
    private lateinit var priceService: PriceService

    /** Local mode: every handle opens its own session. */
    private lateinit var qb: QueryBuilder

    /** Spring shared entity manager: it joins the Spring transaction of the current thread. */
    private lateinit var springQb: QueryBuilder

    @BeforeEach
    fun seed() {
        qb = QueryBuilder(emf)
        springQb = QueryBuilder(SharedEntityManagerCreator.createSharedEntityManager(emf))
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

    // ------------------------------------------------------------------ local mode handle

    // @start region="tx-queries"
    /** A helper written against Queries: it takes the builder and a handle. */
    private fun activeCount(q: Queries): Long = q.from(Order::class.java).where { it.isActive }.count()
    // @end

    @Test
    fun useCommitsAndCloseRollsBack() {
        // @start region="tx-use-basic"
        qb.begin().use { tx ->
            tx.update(Order::class.java).set { it.price = 99.0 }.where { it.price == 10.0 }.execute()
            // JPA calls in the same transaction
            tx.entityManager().persist(Customer(7, "c7", null))
            tx.commit()
        }
        // @end
        assertEquals(1, qb.from(Order::class.java).where { it.price == 99.0 }.count())
        assertEquals(1, qb.from(Customer::class.java).where { it.name == "c7" }.count())

        // @start region="tx-use-close"
        qb.begin().use { tx ->
            tx.delete(Order::class.java).where { it.price > 30.0 }.execute()
        }   // closed without commit(): rolled back, nothing is deleted
        // @end
        assertEquals(6, qb.from(Order::class.java).count())
        assertNoActiveConnection()
    }

    @Test
    fun helperTakesBuilderAndHandle() {
        assertEquals(3, activeCount(qb))
        qb.begin().use { tx ->
            tx.update(Order::class.java).set { it.isActive = true }.where { it.price == 20.0 }.execute()
            // the handle sees its own change; the builder does not until the commit
            assertEquals(4, activeCount(tx))
            assertEquals(3, activeCount(qb))
            tx.commit()
        }
        assertEquals(4, activeCount(qb))
    }

    @Test
    fun readOnlyWithIsolation() {
        // @start region="tx-read-only"
        qb.begin(TxOptions.of().isolation(Isolation.READ_COMMITTED).readOnly()).use { tx ->
            assertEquals(3, tx.from(Order::class.java).where { it.isActive }.toList().size)
            // UPDATE, DELETE, INSERT and upsert fail before any SQL is sent (LQL-4058)
            assertThrows(IllegalStateException::class.java) { tx.delete(Order::class.java).all().execute() }
            tx.commit()
        }
        // @end
        assertEquals(6, qb.from(Order::class.java).count())
        assertNoActiveConnection()
    }

    @Test
    fun useCommitsAcrossSuspension() {
        // @start region="tx-use"
        // the dispatcher runs every resumption of the coroutine on a new virtual thread
        Executors.newVirtualThreadPerTaskExecutor().asCoroutineDispatcher().use { virtual ->
            runBlocking {
                withContext(virtual) {
                    // use closes the handle (a rollback when it is not committed); it is inline, so suspend calls are allowed
                    qb.begin().use { tx ->
                        tx.update(Order::class.java).set { it.price = 99.0 }.where { it.price == 10.0 }.execute()
                        delay(10)                       // the coroutine may resume on another thread
                        yield()
                        // the handle is a reference to its session: it still works on the new thread
                        tx.update(Order::class.java).set { it.price = 98.0 }.where { it.price == 20.0 }.execute()
                        tx.commit()
                    }
                }
            }
        }
        // @end
        assertEquals(1, qb.from(Order::class.java).where { it.price == 99.0 }.count())
        assertEquals(1, qb.from(Order::class.java).where { it.price == 98.0 }.count())
        assertEquals(0, qb.from(Order::class.java).where { it.price == 10.0 }.count())
        assertNoActiveConnection()
    }

    @Test
    fun handleWorksOnEveryResumptionThread() {
        val threads: MutableSet<Thread> = Collections.synchronizedSet(HashSet())
        Executors.newVirtualThreadPerTaskExecutor().asCoroutineDispatcher().use { virtual ->
            runBlocking {
                withContext(virtual) {
                    qb.begin().use { tx ->
                        tx.update(Order::class.java).set { it.price = 99.0 }.where { it.price == 10.0 }.execute()
                        threads += Thread.currentThread()
                        delay(10)
                        yield()
                        threads += Thread.currentThread()
                        // the handle sees its own change on the other thread
                        assertEquals(1, tx.from(Order::class.java).where { it.price == 99.0 }.count())
                        tx.commit()
                    }
                }
            }
        }
        assertTrue(threads.size > 1, "resumed on different threads: $threads")
        assertTrue(threads.all { it.isVirtual })
        assertEquals(1, qb.from(Order::class.java).where { it.price == 99.0 }.count())
    }

    @Test
    fun cancelledCoroutineRollsBack() {
        var handle: TxQueryBuilder? = null
        Executors.newVirtualThreadPerTaskExecutor().asCoroutineDispatcher().use { virtual ->
            runBlocking {
                val changed = CompletableDeferred<Unit>()
                val job = launch(virtual) {
                    qb.begin().use { tx ->
                        handle = tx
                        tx.update(Order::class.java).set { it.price = 99.0 }.where { it.price == 10.0 }.execute()
                        changed.complete(Unit)
                        delay(60_000)                   // cancelled here: the exception passes through use
                        tx.commit()
                    }
                }
                changed.await()
                job.cancelAndJoin()
            }
        }
        // closed by use: rolled back, and the handle refuses new queries
        assertEquals(0, qb.from(Order::class.java).where { it.price == 99.0 }.count())
        assertEquals(1, qb.from(Order::class.java).where { it.price == 10.0 }.count())
        val e = assertThrows(IllegalStateException::class.java) { handle!!.from(Order::class.java).count() }
        assertTrue(e.message!!.contains("LQL-4057"), e.message)
        assertNoActiveConnection()
    }

    @Test
    fun timeoutRollsBack() {
        val updated = CompletableDeferred<Unit>()
        Executors.newVirtualThreadPerTaskExecutor().asCoroutineDispatcher().use { virtual ->
            runBlocking {
                try {
                    // the update takes far less than the timeout; the delay after it is what the timeout cuts
                    withTimeout(2_000) {
                        withContext(virtual) {
                            qb.begin().use { tx ->
                                tx.update(Order::class.java).set { it.price = 99.0 }.where { it.price == 10.0 }.execute()
                                updated.complete(Unit)
                                delay(60_000)
                                tx.commit()
                            }
                        }
                    }
                    fail("the timeout must cancel the coroutine")
                } catch (e: TimeoutCancellationException) {
                    // expected
                }
            }
        }
        assertTrue(updated.isCompleted, "the update ran before the timeout, so the rollback is real")
        assertEquals(0, qb.from(Order::class.java).where { it.price == 99.0 }.count())
        assertEquals(1, qb.from(Order::class.java).where { it.price == 10.0 }.count())
        assertNoActiveConnection()
    }

    @Test
    fun explicitTypeArguments() {
        // @start region="tx-typed"
        // Kotlin cannot infer the exception type E of the Java callback: write the type arguments
        val moved = qb.transaction<Int, RuntimeException> { tx ->
            tx.update(Order::class.java).set { it.price = it.price + 1.0 }.where { it.isActive }.execute()
        }
        qb.runTransaction<RuntimeException> { tx ->
            tx.delete(Order::class.java).where { it.price > 55.0 }.execute()
        }
        // @end
        assertEquals(3, moved)
        assertEquals(5, qb.from(Order::class.java).count())
        assertEquals(1, qb.from(Order::class.java).where { it.price == 11.0 }.count())
    }

    @Test
    fun typedCallbackRollsBackOnException() {
        val e = assertThrows(IllegalStateException::class.java) {
            qb.transaction<Int, RuntimeException> { tx ->
                tx.update(Order::class.java).set { it.price = 99.0 }.all().execute()
                throw IllegalStateException("fail")
            }
        }
        assertEquals("fail", e.message)
        assertEquals(0, qb.from(Order::class.java).where { it.price == 99.0 }.count())
    }

    // ------------------------------------------------------------------ Spring mode

    @Test
    fun springBlockingFunction() {
        // @start region="tx-spring-blocking"
        // pattern 1: the transaction is in a blocking function (@Transactional, not suspend); the coroutine only calls it
        Executors.newVirtualThreadPerTaskExecutor().asCoroutineDispatcher().use { virtual ->
            runBlocking {
                withContext(virtual) { priceService.raiseActive(5.0) }
            }
        }
        // @end
        // the three active rows (10, 30, 50) were raised and committed
        assertEquals(1, qb.from(Order::class.java).where { it.price == 15.0 }.count())
        assertEquals(1, qb.from(Order::class.java).where { it.price == 35.0 }.count())
        assertEquals(1, qb.from(Order::class.java).where { it.price == 55.0 }.count())
        // an exception rolls the blocking function back
        assertThrows(IllegalStateException::class.java) { priceService.raiseAndFail(1000.0) }
        assertEquals(0, qb.from(Order::class.java).where { it.price == 1010.0 }.count())
        assertNoActiveConnection()
    }

    @Test
    fun springPatternTwoCommits() {
        // @start region="tx-spring-pattern2"
        // pattern 2: one virtual thread for the whole transaction. The Spring transaction is bound to that thread, so
        // the coroutine may suspend inside it and always resumes on the same thread.
        suspend fun <T> inTransaction(work: suspend () -> T): T =
            Executors.newSingleThreadExecutor(Thread.ofVirtual().factory()).asCoroutineDispatcher().use { single ->
                withContext(single) {
                    val status = txManager.getTransaction(DefaultTransactionDefinition())
                    try {
                        val result = work()
                        txManager.commit(status)
                        result
                    } catch (e: Throwable) {
                        // a cancelled coroutine must still roll back: NonCancellable lets the cleanup run
                        withContext(NonCancellable) { if (!status.isCompleted) txManager.rollback(status) }
                        throw e
                    }
                }
            }

        runBlocking {
            inTransaction {
                // springQb uses the shared entity manager of Spring: it joins the transaction of this thread
                springQb.update(Order::class.java).set { it.price = 99.0 }.where { it.price == 10.0 }.execute()
                delay(10)
                yield()
                springQb.update(Order::class.java).set { it.price = 98.0 }.where { it.price == 20.0 }.execute()
            }
        }
        // @end
        assertTransactionEnded()
        assertEquals(1, qb.from(Order::class.java).where { it.price == 99.0 }.count())
        assertEquals(1, qb.from(Order::class.java).where { it.price == 98.0 }.count())
    }

    @Test
    fun springPatternTwoStaysOnOneThread() {
        val threads: MutableSet<Thread> = Collections.synchronizedSet(HashSet())
        val boundAfterSuspension = Collections.synchronizedList(ArrayList<Boolean>())
        runBlocking {
            inTransactionOnOneThread {
                springQb.update(Order::class.java).set { it.price = 99.0 }.where { it.price == 10.0 }.execute()
                threads += Thread.currentThread()
                delay(10)
                yield()
                threads += Thread.currentThread()
                boundAfterSuspension += TransactionSynchronizationManager.isActualTransactionActive()
            }
        }
        assertEquals(1, threads.size, "every resumption ran on the same thread: $threads")
        assertTrue(threads.single().isVirtual)
        assertEquals(listOf(true), boundAfterSuspension)
        assertTransactionEnded()
        assertEquals(1, qb.from(Order::class.java).where { it.price == 99.0 }.count())
    }

    @Test
    fun springPatternTwoRollsBackOnException() {
        val threads: MutableSet<Thread> = Collections.synchronizedSet(HashSet())
        val e = assertThrows(IllegalStateException::class.java) {
            runBlocking {
                inTransactionOnOneThread {
                    springQb.update(Order::class.java).set { it.price = 99.0 }.where { it.price == 10.0 }.execute()
                    delay(10)
                    threads += Thread.currentThread()
                    throw IllegalStateException("fail after suspension")
                }
            }
        }
        assertEquals("fail after suspension", e.message)
        assertEquals(1, threads.size)
        assertTransactionEnded()
        assertEquals(0, qb.from(Order::class.java).where { it.price == 99.0 }.count())
        assertEquals(1, qb.from(Order::class.java).where { it.price == 10.0 }.count())
    }

    @Test
    fun springPatternTwoCancellationRollsBack() {
        val changed = CompletableDeferred<Unit>()
        runBlocking {
            val job = launch {
                inTransactionOnOneThread {
                    springQb.update(Order::class.java).set { it.price = 99.0 }.where { it.price == 10.0 }.execute()
                    changed.complete(Unit)
                    delay(60_000)
                }
            }
            changed.await()
            job.cancelAndJoin()
        }
        assertTransactionEnded()
        assertEquals(0, qb.from(Order::class.java).where { it.price == 99.0 }.count())
        assertEquals(1, qb.from(Order::class.java).where { it.price == 10.0 }.count())
    }

    /**
     * The transaction is over: its connection is back in the pool (commit or rollback gave it back). The thread of
     * the transaction has ended with the dispatcher, so nothing can stay bound to it.
     */
    private fun assertTransactionEnded() {
        assertNoActiveConnection()
    }

    private fun assertNoActiveConnection() {
        assertEquals(0, dataSource.unwrap(HikariDataSource::class.java).hikariPoolMXBean.activeConnections)
    }

    /** The same function as in the region "tx-spring-pattern2" (a local function cannot be shared between tests). */
    private suspend fun <T> inTransactionOnOneThread(work: suspend () -> T): T {
        return Executors.newSingleThreadExecutor(Thread.ofVirtual().factory()).asCoroutineDispatcher().use { single ->
            withContext(single) {
                val status = txManager.getTransaction(DefaultTransactionDefinition())
                try {
                    val result = work()
                    txManager.commit(status)
                    result
                } catch (e: Throwable) {
                    withContext(NonCancellable) { if (!status.isCompleted) txManager.rollback(status) }
                    throw e
                }
            }
        }
    }

    /** A blocking transaction function (pattern 1); the Kotlin class and function are open for the Spring proxy. */
    open class PriceService(emf: EntityManagerFactory) {
        private val qb = QueryBuilder(SharedEntityManagerCreator.createSharedEntityManager(emf))

        // @start region="tx-spring-service"
        @Transactional
        open fun raiseActive(delta: Double): Int =
            qb.update(Order::class.java).set { it.price = it.price + delta }.where { it.isActive }.execute()
        // @end

        @Transactional
        open fun raiseAndFail(delta: Double): Int {
            qb.update(Order::class.java).set { it.price = it.price + delta }.all().execute()
            throw IllegalStateException("fail")
        }
    }

    /** Minimal Spring context: the datasource chosen by application-test.yaml and the test entities. */
    @EnableAutoConfiguration
    @AutoConfigurationPackage(basePackages = ["org.lambdaql.query"])
    @Import(PriceService::class)
    class Context
}
