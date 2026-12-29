package org.lambdaql.spring

import jakarta.persistence.EntityManagerFactory
import jakarta.persistence.TransactionRequiredException
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertInstanceOf
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Nested
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows
import org.lambdaql.exception.SortNotAllowedException
import org.lambdaql.query.QueryBuilder
import org.lambdaql.query.SortMode
import org.lambdaql.query.SortPolicy
import org.lambdaql.query.SortRules
import org.lambdaql.spring.sample.Member
import org.lambdaql.spring.sample.Team
import org.springframework.beans.factory.ObjectProvider
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.beans.factory.annotation.Qualifier
import org.springframework.boot.autoconfigure.AutoConfigurationPackage
import org.springframework.boot.autoconfigure.EnableAutoConfiguration
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.context.annotation.Bean
import org.springframework.context.annotation.Configuration
import org.springframework.context.annotation.Import
import org.springframework.context.annotation.Primary
import org.springframework.data.domain.Sort
import org.springframework.orm.jpa.JpaTransactionManager
import org.springframework.orm.jpa.SharedEntityManagerCreator
import org.springframework.stereotype.Service
import org.springframework.test.context.ActiveProfiles
import org.springframework.test.context.NestedTestConfiguration
import org.springframework.transaction.PlatformTransactionManager
import org.springframework.transaction.TransactionDefinition
import org.springframework.transaction.annotation.Transactional
import org.springframework.transaction.support.TransactionTemplate
import java.util.concurrent.atomic.AtomicInteger

// @start region="beans"
/** Beans of your own: a sort policy, and a QueryBuilder (for example with two EntityManagerFactory beans). */
@Configuration
open class KtLambdaQlConfig {

    @Bean
    open fun sortPolicy(): SortPolicy = SortPolicy.of(SortMode.STRICT,
        SortRules.of(Member::class.java)
            .allow { it.name }
            .alias("level") { it.grade })

    @Bean
    open fun queryBuilder(
        entityManagerFactory: EntityManagerFactory,
        transactionManagers: ObjectProvider<PlatformTransactionManager>,
    ): QueryBuilder =
        // the same as the auto-configuration: a shared, transaction-bound EntityManager, and begin() opens
        // Spring transactions (a plain QueryBuilder here would open local transactions in begin())
        SpringQueryBuilder(SharedEntityManagerCreator.createSharedEntityManager(entityManagerFactory), transactionManagers)
}
// @end

// @start region="second-unit-query-builder"
/** A QueryBuilder for a second persistence unit, with that unit's own transaction manager. */
@Configuration
open class KtSecondUnitConfig {

    @Bean
    open fun secondQueryBuilder(
        @Qualifier("secondEntityManagerFactory") second: EntityManagerFactory,
        @Qualifier("secondTransactionManager") secondTransactionManager: PlatformTransactionManager,
    ): QueryBuilder =
        // begin() uses the transaction manager of this persistence unit, not the @Primary one
        SpringQueryBuilder(SharedEntityManagerCreator.createSharedEntityManager(second), secondTransactionManager)
}
// @end

// @start region="composed-transactional"
/** `@Transactional` with the transaction manager of the second unit, written once. */
@Target(AnnotationTarget.CLASS, AnnotationTarget.FUNCTION)
@Retention(AnnotationRetention.RUNTIME)
@Transactional(transactionManager = "secondTransactionManager")
annotation class SecondTx

@Service
open class KtSecondUnitService(@Qualifier("secondQueryBuilder") private val qb: QueryBuilder) {

    @SecondTx
    open fun gradeInactive(grade: Int): Int =
        // runs in a transaction of secondTransactionManager, like @Transactional(transactionManager = "...")
        qb.update(Member::class.java).set { it.grade = grade }.where { !it.isActive }.execute()
}
// @end

/** A JPA transaction manager that counts the transactions it began. */
class KtCountingTransactionManager(emf: EntityManagerFactory) : JpaTransactionManager(emf) {

    val begun = AtomicInteger()

    override fun doBegin(transaction: Any, definition: TransactionDefinition) {
        begun.incrementAndGet()
        super.doBegin(transaction, definition)
    }
}

/**
 * Two JPA transaction managers and the beans of the composed-annotation example. The context has one persistence
 * unit, so its factory stands in for the second unit's.
 */
@Configuration(proxyBeanMethods = false)
class KtComposedTxConfig {

    @Bean
    @Primary
    fun transactionManager(emf: EntityManagerFactory) = KtCountingTransactionManager(emf)

    @Bean
    fun secondTransactionManager(emf: EntityManagerFactory) = KtCountingTransactionManager(emf)

    @Bean
    fun secondQueryBuilder(
        emf: EntityManagerFactory,
        @Qualifier("secondTransactionManager") tm: PlatformTransactionManager,
    ): QueryBuilder = KtSecondUnitConfig().secondQueryBuilder(emf, tm)

    @Bean
    fun secondUnitService(@Qualifier("secondQueryBuilder") qb: QueryBuilder) = KtSecondUnitService(qb)
}

/**
 * Kotlin beans for lambdaQL in Spring Boot (manual chapter 12, Kotlin track): a SortPolicy bean, which the
 * auto-configuration registers, and a QueryBuilder bean of your own.
 * The region markers are used by the manual (Kotlin track).
 */
@SpringBootTest(classes = [ManualKotlinBeansTest.Context::class])
@ActiveProfiles("test")
class ManualKotlinBeansTest {

    @Autowired
    private lateinit var repository: KtMemberRepository

    @Autowired
    private lateinit var teams: KtTeamRepository

    @Autowired
    private lateinit var qb: QueryBuilder

    @Autowired
    private lateinit var context: org.springframework.context.ApplicationContext

    @Autowired
    private lateinit var txManager: PlatformTransactionManager

    @Autowired
    private lateinit var entityManagerFactory: EntityManagerFactory

    private lateinit var all: List<Member>

    @BeforeEach
    fun seed() {
        repository.deleteAll()
        teams.deleteAll()
        val a = teams.save(Team("A"))
        repository.save(Member("Kim", true, 3, a))
        repository.save(Member("Lee", true, 5, null))
        repository.save(Member("Han", true, null, a))
        repository.save(Member("Park", false, 4, null))
        all = repository.findAll()
    }

    @Test
    fun sortPolicyBean() {
        // @start region="sort-policy"
        // the client sends "level"; lambdaQL sorts by grade
        val rows: List<Member> = repository.findAll({ it.isActive }, Sort.by(Sort.Order.desc("level"), Sort.Order.asc("name")))
        // a property that is not in the rules
        assertThrows<SortNotAllowedException> { repository.findAll({ it.isActive }, Sort.by("grade")) }
        // @end
        val expected = all.filter { it.isActive }
            .sortedWith(compareByDescending<Member, Int?>(nullsFirst()) { it.grade }.thenBy { it.name })
        assertEquals(expected.map { it.id }, rows.map { it.id })
    }

    @Test
    fun ownQueryBuilder() {
        // the bean of KtLambdaQlConfig replaces the one of the auto-configuration (lambdaQlQueryBuilder)
        assertEquals(setOf("queryBuilder"), context.getBeansOfType(QueryBuilder::class.java).keys)
        assertInstanceOf(SpringQueryBuilder::class.java, qb)
        // it joins the caller's transaction: the new member is not flushed yet
        val seen = TransactionTemplate(txManager).execute {
            repository.save(Member("New", true, 9, null))
            qb.from(Member::class.java).where { it.name == "New" }.count()
        }
        assertEquals(1L, seen)
    }

    @Test
    fun springModeHandle() {
        // @start region="tx-spring"
        qb.begin().use { tx ->
            tx.update(Member::class.java).set { it.grade = 9 }.where { it.name == "Kim" }.execute()
            // a Spring Data repository joins the transaction of the handle
            repository.save(Member("Yoon", true, 2, null))
            tx.commit()
        }
        // @end
        assertEquals(9, repository.findAll().single { it.name == "Kim" }.grade)
        assertEquals(1, repository.findAll().count { it.name == "Yoon" })

        // closed without commit(): the update and the repository's save are both rolled back
        qb.begin().use { tx ->
            tx.update(Member::class.java).set { it.grade = 1 }.where { it.name == "Kim" }.execute()
            repository.save(Member("Moon", true, 2, null))
        }
        assertEquals(9, repository.findAll().single { it.name == "Kim" }.grade)
        assertEquals(0, repository.findAll().count { it.name == "Moon" })
    }

    @Test
    fun secondUnitQueryBuilder() {
        // the bean method of KtSecondUnitConfig, called directly; this context has one persistence unit, so its
        // factory and its JpaTransactionManager stand in for the second unit's
        val second = KtSecondUnitConfig().secondQueryBuilder(entityManagerFactory, txManager)
        second.begin().use { tx ->
            tx.update(Member::class.java).set { it.grade = 9 }.where { it.name == "Kim" }.execute()
            repository.save(Member("Moon", true, 2, null))
            tx.commit()
        }
        assertEquals(9, repository.findAll().single { it.name == "Kim" }.grade)
        assertEquals(1, repository.findAll().count { it.name == "Moon" })
    }

    /** A context with two transaction managers: [SecondTx] picks the second one. */
    @Nested
    @NestedTestConfiguration(NestedTestConfiguration.EnclosingConfiguration.OVERRIDE)
    @SpringBootTest(classes = [ComposedTxContext::class])
    @ActiveProfiles("test")
    inner class WithComposedTransactional {

        @Autowired
        private lateinit var service: KtSecondUnitService

        @Autowired
        private lateinit var unitMembers: KtMemberRepository

        @Autowired
        @Qualifier("secondQueryBuilder")
        private lateinit var secondQb: QueryBuilder

        @Autowired
        @Qualifier("transactionManager")
        private lateinit var primary: KtCountingTransactionManager

        @Autowired
        @Qualifier("secondTransactionManager")
        private lateinit var second: KtCountingTransactionManager

        @Test
        fun composedAnnotationUsesTheSecondManager() {
            unitMembers.deleteAll()
            unitMembers.save(Member("Kim", true, 3, null))
            unitMembers.save(Member("Park", false, null, null))
            // the repositories use the bean named "transactionManager", so count from here
            val primaryBefore = primary.begun.get()
            val secondBefore = second.begun.get()
            assertEquals(1, service.gradeInactive(7))
            assertEquals(1, second.begun.get() - secondBefore)
            assertEquals(0, primary.begun.get() - primaryBefore)
            assertEquals(7, unitMembers.findAll().single { it.name == "Park" }.grade)
            // the annotation is what opens the transaction: the same update without it fails before any SQL (12.6)
            assertThrows<TransactionRequiredException> {
                secondQb.update(Member::class.java).set { it.grade = 1 }.where { !it.isActive }.execute()
            }
        }
    }

    /** The datasource chosen by application-test.yaml, the test entities, the Kotlin repositories and the beans. */
    @EnableAutoConfiguration
    @AutoConfigurationPackage(basePackages = ["org.lambdaql.spring"])
    @Import(KtLambdaQlConfig::class)
    class Context

    /** The same, with the two transaction managers and the service of the composed-annotation example. */
    @EnableAutoConfiguration
    @AutoConfigurationPackage(basePackages = ["org.lambdaql.spring"])
    @Import(KtComposedTxConfig::class)
    class ComposedTxContext
}
