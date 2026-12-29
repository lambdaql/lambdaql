package org.lambdaql.spring;

import jakarta.persistence.EntityManager;
import jakarta.persistence.EntityManagerFactory;
import jakarta.persistence.TransactionRequiredException;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.lambdaql.exception.SortNotAllowedException;
import org.lambdaql.query.QueryBuilder;
import org.lambdaql.query.SortMode;
import org.lambdaql.query.SortPolicy;
import org.lambdaql.query.SortRules;
import org.lambdaql.query.TxQueryBuilder;
import org.lambdaql.spring.sample.Member;
import org.lambdaql.spring.sample.MemberRepository;
import org.lambdaql.spring.sample.Team;
import org.lambdaql.spring.sample.TeamRepository;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.boot.autoconfigure.EnableAutoConfiguration;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Primary;
import org.springframework.data.domain.Sort;
import org.springframework.orm.jpa.SharedEntityManagerCreator;
import org.springframework.stereotype.Service;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.NestedTestConfiguration;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;

import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;
import java.util.Comparator;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * The examples of the Java manual, chapter 12 (Spring Data JPA).
 * The context scans this package and its sub-packages, so it has the sample repositories and {@link ManualMemberRepository}.
 */
@SpringBootTest(classes = ManualJavaSpringTest.App.class)
@ActiveProfiles("test")
class ManualJavaSpringTest {

    /** A Spring Boot application for this test: entities and repositories of org.lambdaql.spring and below. */
    @Configuration
    @EnableAutoConfiguration
    static class App {
    }

    // @start region="sort-policy-bean"
    @Configuration
    static class SortConfig {

        @Bean
        public SortPolicy sortPolicy() {
            return SortPolicy.of(SortMode.STRICT,
                    SortRules.of(Member.class)
                            .allow(m -> m.getName())
                            .alias("level", m -> m.getGrade()));
        }
    }
    // @end

    // @start region="spring-query-builder"
    @Configuration
    static class QueryBuilderConfig {

        @Bean
        public QueryBuilder queryBuilder(EntityManagerFactory entityManagerFactory,
                                         ObjectProvider<PlatformTransactionManager> transactionManagers) {
            // the same as the auto-configuration: queries join the current transaction, begin() opens Spring transactions
            return new SpringQueryBuilder(SharedEntityManagerCreator.createSharedEntityManager(entityManagerFactory),
                    transactionManagers);
        }
    }
    // @end

    // @start region="second-unit-query-builder"
    @Configuration
    static class SecondUnitConfig {

        @Bean
        public QueryBuilder secondQueryBuilder(@Qualifier("secondEntityManagerFactory") EntityManagerFactory second,
                                               @Qualifier("secondTransactionManager") PlatformTransactionManager secondTm) {
            // begin() uses the transaction manager of this persistence unit, not the @Primary one
            return new SpringQueryBuilder(SharedEntityManagerCreator.createSharedEntityManager(second), secondTm);
        }
    }
    // @end

    // @start region="composed-transactional"
    /** {@code @Transactional} with the transaction manager of the second unit, written once. */
    @Target({ElementType.TYPE, ElementType.METHOD})
    @Retention(RetentionPolicy.RUNTIME)
    @Transactional(transactionManager = "secondTransactionManager")
    @interface SecondTx {
    }

    @Service
    static class SecondUnitService {

        private final QueryBuilder qb;

        SecondUnitService(@Qualifier("secondQueryBuilder") QueryBuilder qb) {
            this.qb = qb;
        }

        @SecondTx
        public int gradeInactive(int grade) {
            // runs in a transaction of secondTransactionManager, like @Transactional(transactionManager = "...")
            return qb.update(Member.class).set(m -> m.setGrade(grade)).where(m -> !m.isActive()).execute();
        }
    }
    // @end

    /**
     * Two JPA transaction managers and the beans of the composed-annotation example. This context has one
     * persistence unit, so its factory stands in for the second unit's; each manager counts the transactions it began.
     */
    @Configuration(proxyBeanMethods = false)
    static class ComposedTxConfig {

        @Bean
        @Primary
        SpringTransactionTest.CountingTransactionManager transactionManager(EntityManagerFactory emf) {
            return new SpringTransactionTest.CountingTransactionManager(emf);
        }

        @Bean
        SpringTransactionTest.CountingTransactionManager secondTransactionManager(EntityManagerFactory emf) {
            return new SpringTransactionTest.CountingTransactionManager(emf);
        }

        @Bean
        QueryBuilder secondQueryBuilder(EntityManagerFactory emf,
                                        @Qualifier("secondTransactionManager") PlatformTransactionManager tm) {
            return new SecondUnitConfig().secondQueryBuilder(emf, tm);
        }

        @Bean
        SecondUnitService secondUnitService(@Qualifier("secondQueryBuilder") QueryBuilder qb) {
            return new SecondUnitService(qb);
        }
    }

    @Autowired
    private ManualMemberRepository members;
    @Autowired
    private MemberRepository repository;
    @Autowired
    private TeamRepository teams;
    @Autowired
    private PlatformTransactionManager txManager;
    @Autowired
    private EntityManager entityManager;
    @Autowired
    private EntityManagerFactory entityManagerFactory;
    @Autowired
    private ObjectProvider<PlatformTransactionManager> transactionManagers;

    private List<Member> all;

    @BeforeEach
    void seed() {
        repository.deleteAll();
        teams.deleteAll();
        Team a = teams.save(new Team("A"));
        Team b = teams.save(new Team("B"));
        repository.save(new Member("Kim", true, 3, a));
        repository.save(new Member("Lee", true, 5, b));
        repository.save(new Member("Park", false, null, a));
        repository.save(new Member("Choi", true, 1, null));
        all = repository.findAll();
    }

    @Test
    void repositoryDefaultMethods() {
        TransactionTemplate tx = new TransactionTemplate(txManager);
        assertEquals(all.stream().filter(Member::isActive).map(Member::getId).sorted().toList(),
                members.activeMembers().stream().map(Member::getId).sorted().toList());
        assertEquals("Kim", members.byName("Kim").orElseThrow().getName());
        assertEquals(List.of("Lee", "Kim"), members.topGraded(2).stream().map(Member::getName).toList());
        assertEquals(1, (int) tx.execute(s -> members.gradeInactive(7)));        // Park
        assertEquals(1, (int) tx.execute(s -> members.deleteWithoutTeam()));     // Choi
        assertEquals(1, (int) tx.execute(s -> members.addGuest("Guest")));
        assertEquals(4, members.count());
    }

    @Test
    void otherFragments() {
        // @start region="fragments"
        long byHand = repository.countByHand();                                               // hand-written fragment
        List<Member> bySpec = repository.findAll((root, query, cb) -> cb.isTrue(root.get("active")));   // Specification: three arguments
        List<Member> byLambda = repository.findAll(m -> m.isActive());                        // lambdaQL Where: one argument
        long total = repository.count();                                                      // Spring Data's own count()
        // @end
        long active = all.stream().filter(Member::isActive).count();
        assertEquals(all.size(), byHand);
        assertEquals(active, bySpec.size());
        assertEquals(active, byLambda.size());
        assertEquals(all.size(), total);
    }

    @Test
    void readOutsideTransaction() {
        // @start region="detached"
        // outside a transaction each call uses a new EntityManager: the returned entity is detached
        Member kim = repository.findOne(m -> m.getName().equals("Kim")).orElseThrow();
        boolean managed = new TransactionTemplate(txManager).execute(s -> entityManager.contains(kim));
        assertFalse(managed);
        // @end
        Boolean inTx = new TransactionTemplate(txManager).execute(s ->
                entityManager.contains(repository.findOne(m -> m.getName().equals("Kim")).orElseThrow()));
        assertTrue(inTx);
    }

    @Test
    void ownSpringQueryBuilderBean() {
        // the bean method of QueryBuilderConfig, called directly (no extra application context)
        QueryBuilder qb = new QueryBuilderConfig().queryBuilder(entityManagerFactory, transactionManagers);
        assertInstanceOf(SpringQueryBuilder.class, qb);
        // begin() opens a Spring transaction: the repository joins it, and close() without commit rolls both back
        try (TxQueryBuilder tx = qb.begin()) {
            tx.update(Member.class).set(m -> m.setGrade(9)).where(m -> m.getName().equals("Kim")).execute();
            repository.save(new Member("Moon", true, 2, null));
        }
        assertEquals(3, repository.findOne(m -> m.getName().equals("Kim")).orElseThrow().getGrade());
        assertFalse(repository.exists(m -> m.getName().equals("Moon")));
        // queries outside a handle join the caller's transaction
        long seen = new TransactionTemplate(txManager).execute(s -> {
            repository.save(new Member("New", true, 9, null));
            return qb.from(Member.class).where(m -> m.getName().equals("New")).count();
        });
        assertEquals(1, seen);
    }

    @Test
    void secondUnitQueryBuilderBean() {
        // the bean method of SecondUnitConfig, called directly; this context has one persistence unit, so its factory
        // and its JpaTransactionManager stand in for the second unit's
        QueryBuilder qb = new SecondUnitConfig().secondQueryBuilder(entityManagerFactory, txManager);
        try (TxQueryBuilder tx = qb.begin()) {
            tx.update(Member.class).set(m -> m.setGrade(9)).where(m -> m.getName().equals("Kim")).execute();
            repository.save(new Member("Moon", true, 2, null));
            tx.commit();
        }
        assertEquals(9, repository.findOne(m -> m.getName().equals("Kim")).orElseThrow().getGrade());
        assertTrue(repository.exists(m -> m.getName().equals("Moon")));
    }

    /** A context with two transaction managers: {@link SecondTx} picks the second one. */
    @Nested
    @NestedTestConfiguration(NestedTestConfiguration.EnclosingConfiguration.OVERRIDE)
    @SpringBootTest(classes = {App.class, ComposedTxConfig.class})
    @ActiveProfiles("test")
    class WithComposedTransactional {

        @Autowired
        private SecondUnitService service;
        @Autowired
        private MemberRepository unitMembers;
        @Autowired
        @Qualifier("secondQueryBuilder")
        private QueryBuilder secondQb;
        @Autowired
        @Qualifier("transactionManager")
        private SpringTransactionTest.CountingTransactionManager primary;
        @Autowired
        @Qualifier("secondTransactionManager")
        private SpringTransactionTest.CountingTransactionManager second;

        @Test
        void composedAnnotationUsesTheSecondManager() {
            unitMembers.deleteAll();
            unitMembers.save(new Member("Kim", true, 3, null));
            unitMembers.save(new Member("Park", false, null, null));
            // the repositories use the bean named "transactionManager", so count from here
            int primaryBefore = primary.begun.get();
            int secondBefore = second.begun.get();
            assertEquals(1, service.gradeInactive(7));
            assertEquals(1, second.begun.get() - secondBefore);
            assertEquals(0, primary.begun.get() - primaryBefore);
            assertEquals(7, unitMembers.findOne(m -> m.getName().equals("Park")).orElseThrow().getGrade());
            // the annotation is what opens the transaction: the same update without it fails before any SQL (12.6)
            assertThrows(TransactionRequiredException.class, () ->
                    secondQb.update(Member.class).set(m -> m.setGrade(1)).where(m -> !m.isActive()).execute());
        }
    }

    /** The same members, in a context that also has the SortPolicy bean of {@link SortConfig}. */
    @Nested
    @NestedTestConfiguration(NestedTestConfiguration.EnclosingConfiguration.OVERRIDE)
    @SpringBootTest(classes = {App.class, SortConfig.class})
    @ActiveProfiles("test")
    class WithSortPolicyBean {

        @Autowired
        private MemberRepository sorted;

        @Test
        void beanIsRegistered() {
            sorted.deleteAll();
            sorted.save(new Member("Kim", true, 3, null));
            sorted.save(new Member("Lee", true, 5, null));
            sorted.save(new Member("Han", true, null, null));
            // the client sends "level"; the policy bean sorts by grade
            List<Member> byLevel = sorted.findAll(m -> m.isActive(), Sort.by(Sort.Order.desc("level")));
            assertEquals(List.of("Lee", "Kim", "Han"), byLevel.stream().map(Member::getName).toList());
            assertThrows(SortNotAllowedException.class, () -> sorted.findAll(m -> m.isActive(), Sort.by("grade")));
            List<Member> byName = sorted.findAll(m -> m.isActive(), Sort.by("name"));
            assertEquals(byName.stream().map(Member::getName).sorted(Comparator.naturalOrder()).toList(),
                    byName.stream().map(Member::getName).toList());
        }
    }
}
