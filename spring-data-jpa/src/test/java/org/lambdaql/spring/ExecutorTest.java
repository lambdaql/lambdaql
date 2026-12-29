package org.lambdaql.spring;

import static org.lambdaql.query.By.*;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.lambdaql.query.SortSpec;
import org.lambdaql.spring.sample.Member;
import org.lambdaql.spring.sample.MemberRepository;
import org.lambdaql.spring.sample.SampleApplication;
import org.lambdaql.spring.sample.Team;
import org.lambdaql.spring.sample.TeamRepository;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.dao.IncorrectResultSizeDataAccessException;
import org.springframework.dao.InvalidDataAccessApiUsageException;
import org.springframework.data.domain.Page;
import java.util.ArrayList;
import org.springframework.data.domain.ScrollPosition;
import org.springframework.data.domain.Window;
import org.springframework.data.domain.Slice;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Pageable;
import org.springframework.data.domain.Sort;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import java.util.Comparator;
import java.util.List;
import java.util.Optional;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * End-to-end tests for {@link LambdaQlExecutor} in a Spring Boot application with Spring Data JPA.
 * Each test also computes the answer in Java from the seeded rows.
 * The region markers are used by Javadoc snippet tags.
 */
@SpringBootTest(classes = SampleApplication.class)
@ActiveProfiles("test")
class ExecutorTest {

    @Autowired
    private MemberRepository repository;
    @Autowired
    private TeamRepository teams;
    @Autowired
    private PlatformTransactionManager txManager;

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
        repository.save(new Member("Jung", false, 4, b));
        repository.save(new Member("Han", true, null, b));
        all = repository.findAll();
    }

    private static List<Long> ids(List<Member> members) {
        return members.stream().map(Member::getId).toList();
    }

    private static final Comparator<Member> BY_ID = Comparator.comparing(Member::getId);
    private static final Comparator<Member> GRADE_DESC_NULLS_LAST =
            Comparator.comparing(Member::getGrade, Comparator.nullsFirst(Comparator.<Integer>naturalOrder())).reversed();

    @Test
    void defaultMethods() {
        assertEquals(all.stream().filter(Member::isActive).map(Member::getId).sorted().toList(),
                ids(repository.activeMembers()).stream().sorted().toList());
        assertEquals("Kim", repository.byName("Kim").orElseThrow().getName());
        assertTrue(repository.byName("Nobody").isEmpty());
        assertEquals(all.stream().filter(Member::isActive).sorted(GRADE_DESC_NULLS_LAST.thenComparing(BY_ID))
                .limit(2).map(Member::getId).toList(), ids(repository.topGraded(2)));
    }

    @Test
    void findAllSorted() {
        // @start region="find-all-sort"
        SortSpec<Member> byGrade = SortSpec.of(Member.class, m -> desc(m.getGrade()).asc(m.getId()));
        List<Member> active = repository.findAll(m -> m.isActive(), byGrade);
        // @end
        assertEquals(all.stream().filter(Member::isActive).sorted(GRADE_DESC_NULLS_LAST.thenComparing(BY_ID))
                .map(Member::getId).toList(), ids(active));
    }

    @Autowired
    private jakarta.persistence.EntityManagerFactory emf;

    @Test
    void sortPolicyWithSpringSort() {
        // @start region="sort-policy"
        // usually a @Bean SortPolicy; the Boot auto-configuration registers it for the EntityManagerFactory
        org.lambdaql.query.SortPolicy.register(emf, org.lambdaql.query.SortPolicy.of(org.lambdaql.query.SortMode.STRICT,
                org.lambdaql.query.SortRules.of(Member.class)
                        .allow(m -> m.getName())
                        .alias("level", m -> m.getGrade())));
        try {
            // the client sends "level"; lambdaQL sorts by grade
            List<Member> rows = repository.findAll(m -> m.isActive(), Sort.by(Sort.Order.desc("level"), Sort.Order.asc("name")));
            // a property that is not in the rules
            assertThrows(org.lambdaql.exception.SortNotAllowedException.class,
                    () -> repository.findAll(m -> m.isActive(), Sort.by("grade")));
            // @end
            assertEquals(all.stream().filter(Member::isActive).sorted(GRADE_DESC_NULLS_LAST.thenComparing(Member::getName))
                    .map(Member::getId).toList(), ids(rows));
        } finally {
            org.lambdaql.query.SortPolicy.unregister(emf);
        }
    }

    @Test
    void findAllWithSpringSort() {
        // @start region="find-all-spring-sort"
        List<Member> rows = repository.findAll(m -> m.isActive(),
                Sort.by(Sort.Order.desc("grade"), Sort.Order.asc("team.name"), Sort.Order.asc("id")));
        // a property that does not exist: the same error as Spring Data's own repositories
        RuntimeException unknown = assertThrows(RuntimeException.class,
                () -> repository.findAll(m -> m.isActive(), Sort.by("nickname")));
        assertEquals("PropertyReferenceException", unknown.getClass().getSimpleName());
        // @end
        assertEquals(all.stream().filter(Member::isActive).sorted(GRADE_DESC_NULLS_LAST.thenComparing(BY_ID))
                .map(Member::getId).toList(), ids(rows));
        assertThrows(UnsupportedOperationException.class,
                () -> repository.findAll(m -> m.isActive(), Sort.by(Sort.Order.asc("name").ignoreCase())));
        assertEquals(all.stream().filter(Member::isActive).count(),
                repository.findAll(m -> m.isActive(), Sort.unsorted()).size());
    }

    @Test
    void usage() {
        // @start region="usage-spring"
        // interface MemberRepository extends JpaRepository<Member, Long>, LambdaQlExecutor<Member>
        List<Member> active = repository.findAll(m -> m.isActive());
        Page<Member> page = repository.findAll(m -> m.isActive(), PageRequest.of(0, 20, Sort.by("name")));
        // @end
        assertEquals(all.stream().filter(Member::isActive).map(Member::getId).sorted().toList(),
                ids(active).stream().sorted().toList());
        assertEquals(all.stream().filter(Member::isActive).sorted(Comparator.comparing(Member::getName).thenComparing(BY_ID))
                .map(Member::getId).toList(), ids(page.getContent()));
    }

    @Test
    void slice() {
        // @start region="slice"
        // a page without the total: one more row is read to know if there is a next slice, no count query
        Slice<Member> slice = repository.findSlice(m -> m.isActive(), PageRequest.of(0, 2, Sort.by("name")));
        boolean more = slice.hasNext();
        // @end
        List<Member> byName = all.stream().filter(Member::isActive)
                .sorted(Comparator.comparing(Member::getName).thenComparing(BY_ID)).toList();
        assertEquals(ids(byName.subList(0, 2)), ids(slice.getContent()));
        assertTrue(more);
        Slice<Member> last = repository.findSlice(m -> m.isActive(), PageRequest.of(1, 2, Sort.by("name")));
        assertEquals(ids(byName.subList(2, 4)), ids(last.getContent()));
        assertEquals(byName.size() > 4, last.hasNext());
        assertEquals(byName.size(), repository.findSlice(m -> m.isActive(), Pageable.unpaged()).getContent().size());
    }

    @Test
    void scroll() {
        Sort byGrade = Sort.by(Sort.Order.desc("grade"), Sort.Order.asc("name"));
        // @start region="scroll"
        // keyset scrolling: each window continues after the last row of the window before
        Window<Member> first = repository.findScroll(m -> m.isActive(), byGrade, 2, ScrollPosition.keyset());
        Window<Member> next = repository.findScroll(m -> m.isActive(), byGrade, 2,
                first.positionAt(first.size() - 1));

        // offset scrolling: the same windows with an offset
        Window<Member> byOffset = repository.findScroll(m -> m.isActive(), byGrade, 2, ScrollPosition.offset());
        // @end
        List<Member> whole = repository.findAll(m -> m.isActive(), byGrade);
        assertEquals(ids(whole.subList(0, 2)), ids(first.getContent()));
        assertEquals(ids(whole.subList(2, 4)), ids(next.getContent()));
        assertEquals(ids(whole.subList(0, 2)), ids(byOffset.getContent()));

        // keyset and offset scrolling read every row once, forwards
        for (ScrollPosition start : List.of(ScrollPosition.keyset(), ScrollPosition.offset())) {
            List<Long> read = new ArrayList<>();
            Window<Member> w = repository.findScroll(m -> m.isActive(), byGrade, 2, start);
            while (true) {
                read.addAll(ids(w.getContent()));
                if (!w.hasNext()) break;
                w = repository.findScroll(m -> m.isActive(), byGrade, 2, w.positionAt(w.size() - 1));
            }
            assertEquals(ids(whole), read, start.toString());
        }

        // backwards from the last row: the windows keep the sort order
        Member lastRow = whole.getLast();
        java.util.Map<String, Object> keys = new java.util.LinkedHashMap<>();
        keys.put("grade", lastRow.getGrade());
        keys.put("name", lastRow.getName());
        keys.put("id", lastRow.getId());
        List<Long> back = new ArrayList<>(List.of(lastRow.getId()));
        Window<Member> w = repository.findScroll(m -> m.isActive(), byGrade, 2, ScrollPosition.backward(keys));
        while (true) {
            back.addAll(0, ids(w.getContent()));
            if (!w.hasNext()) break;
            w = repository.findScroll(m -> m.isActive(), byGrade, 2, w.positionAt(0));
        }
        assertEquals(ids(whole), back);

        // a position without a value for a sort property (Spring translates the IllegalArgumentException)
        RuntimeException missing = assertThrows(org.springframework.dao.InvalidDataAccessApiUsageException.class, () -> repository.findScroll(
                m -> m.isActive(), byGrade, 2, ScrollPosition.forward(java.util.Map.of("grade", 3))));
        assertTrue(missing.getMessage().contains("LQL-4053"), missing.getMessage());
    }

    @Test
    void streamAndFluent() {
        Sort byName = Sort.by("name");
        List<Member> sorted = all.stream().filter(Member::isActive)
                .sorted(Comparator.comparing(Member::getName).thenComparing(BY_ID)).toList();
        List<String> names = new ArrayList<>();
        new TransactionTemplate(txManager).executeWithoutResult(status -> {
            // @start region="find-stream"
            // inside a transaction; the rows are read while the stream is used, and try-with-resources closes it
            try (Stream<Member> rows = repository.findStream(m -> m.isActive(), Sort.by("name"))) {
                rows.forEach(m -> names.add(m.getName()));
            }
            // @end
        });
        assertEquals(sorted.stream().map(Member::getName).toList(), names);

        // @start region="find-by"
        // the same form as JpaSpecificationExecutor.findBy: sortBy and limit, then the result
        List<Member> top2 = repository.findBy(m -> m.isActive(), q -> q.sortBy(byName).limit(2).all());
        Optional<Member> first = repository.findBy(m -> m.isActive(), q -> q.sortBy(byName).first());
        Page<Member> page = repository.findBy(m -> m.isActive(), q -> q.page(PageRequest.of(0, 2, byName)));
        Window<Member> window = repository.findBy(m -> m.isActive(), q -> q.sortBy(byName).limit(2)
                .scroll(ScrollPosition.keyset()));
        long count = repository.findBy(m -> m.isActive(), q -> q.count());
        // @end
        assertEquals(ids(sorted.subList(0, 2)), ids(top2));
        assertEquals(sorted.getFirst().getId(), first.orElseThrow().getId());
        assertEquals(ids(sorted.subList(0, 2)), ids(page.getContent()));
        assertEquals(sorted.size(), page.getTotalElements());
        assertEquals(ids(sorted.subList(0, 2)), ids(window.getContent()));
        assertEquals(sorted.size(), count);
        assertEquals(ids(sorted.subList(0, 2)), ids(repository.findBy(m -> m.isActive(),
                q -> q.sortBy(byName).slice(PageRequest.of(0, 2))).getContent()));
        boolean anyActive = repository.findBy(m -> m.isActive(), q -> q.exists());
        assertTrue(anyActive);
        assertEquals("Kim", repository.findBy(m -> m.getName().equals("Kim"), q -> q.oneValue()).getName());
        assertThrows(IncorrectResultSizeDataAccessException.class, () -> repository.findBy(m -> m.isActive(), q -> q.one()));
        Member nobody = repository.findBy(m -> m.getName().equals("Nobody"), q -> q.firstValue());
        assertEquals(null, nobody);
        // as and project are not supported
        RuntimeException as = assertThrows(RuntimeException.class,
                () -> repository.findBy(m -> m.isActive(), q -> q.as(String.class).all()));
        assertTrue(as.getMessage().contains("LQL-4054"), as.getMessage());
        new TransactionTemplate(txManager).executeWithoutResult(status -> {
            try (Stream<Member> rows = repository.findBy(m -> m.isActive(), q -> q.sortBy(byName).limit(3).stream())) {
                assertEquals(ids(sorted.subList(0, 3)), ids(rows.toList()));
            }
        });
    }

    @Test
    void scrollOverloads() {
        Sort byName = Sort.by("name");
        List<Member> active = all.stream().filter(Member::isActive).toList();
        List<Member> activeByName = active.stream().sorted(Comparator.comparing(Member::getName).thenComparing(BY_ID)).toList();
        // @start region="scroll-overloads"
        // the sort and the limit can be left out: without a sort a keyset scroll goes by the id,
        // without a limit the window has every row from the position
        Window<Member> byId = repository.findScroll(m -> m.isActive(), 2, ScrollPosition.keyset());
        Window<Member> rest = repository.findScroll(m -> m.isActive(), byId.positionAt(byId.size() - 1));
        Window<Member> sorted = repository.findScroll(m -> m.isActive(), byName, ScrollPosition.keyset());
        // @end
        List<Member> activeById = active.stream().sorted(BY_ID).toList();
        assertEquals(ids(activeById.subList(0, 2)), ids(byId.getContent()));
        assertTrue(byId.hasNext());
        assertEquals(ids(activeById.subList(2, activeById.size())), ids(rest.getContent()));
        assertFalse(rest.hasNext());
        assertEquals(ids(activeByName), ids(sorted.getContent()));
    }

    @Test
    void noCondition() {
        Sort byName = Sort.by("name");
        List<Member> everyoneByName = all.stream().sorted(Comparator.comparing(Member::getName).thenComparing(BY_ID)).toList();
        // @start region="no-condition"
        // every row: the same methods without the condition
        Slice<Member> slice = repository.findSlice(PageRequest.of(0, 2, byName));
        Window<Member> window = repository.findScroll(byName, 2, ScrollPosition.keyset());
        Optional<Member> first = repository.findBy(q -> q.sortBy(byName).first());
        // @end
        assertEquals(ids(everyoneByName.subList(0, 2)), ids(slice.getContent()));
        assertEquals(ids(everyoneByName.subList(0, 2)), ids(window.getContent()));
        assertEquals(everyoneByName.getFirst().getId(), first.orElseThrow().getId());
        assertEquals(all.size(), repository.findScroll(ScrollPosition.offset()).size());
        assertEquals(ids(all.stream().sorted(BY_ID).toList().subList(0, 3)),
                ids(repository.findScroll(3, ScrollPosition.keyset()).getContent()));
        assertEquals(ids(everyoneByName), ids(repository.findScroll(byName, ScrollPosition.keyset()).getContent()));
        assertEquals(all.size(), (long) repository.findBy(q -> q.count()));
        boolean any = repository.findBy(q -> q.exists());
        assertTrue(any);
        new TransactionTemplate(txManager).executeWithoutResult(status -> {
            try (Stream<Member> rows = repository.findStream()) {
                assertEquals(all.size(), rows.count());
            }
            try (Stream<Member> rows = repository.findStream(byName)) {
                assertEquals(ids(everyoneByName), ids(rows.toList()));
            }
        });
    }

    @Test
    void findStreamOutsideTransactionFails() {
        // Spring's shared EntityManager has nothing bound outside a transaction: the cursor is not opened,
        // and the repository proxy turns the JPA exception into a Spring one
        InvalidDataAccessApiUsageException e = assertThrows(InvalidDataAccessApiUsageException.class,
                () -> repository.findStream(m -> m.isActive()));
        assertTrue(e.getCause() instanceof jakarta.persistence.TransactionRequiredException, String.valueOf(e.getCause()));
        assertTrue(e.getMessage().contains("LQL-4056"), e.getMessage());
    }

    @Test
    void page() {
        // @start region="page"
        Page<Member> page = repository.findAll(m -> m.isActive(), PageRequest.of(1, 2, Sort.by("name")));
        // page 1 (the second page) of the active members by name; the total comes from a count query
        // @end
        List<Member> byName = all.stream().filter(Member::isActive)
                .sorted(Comparator.comparing(Member::getName).thenComparing(BY_ID)).toList();
        assertEquals(byName.size(), page.getTotalElements());
        assertEquals(ids(byName.subList(2, 4)), ids(page.getContent()));
        assertEquals(2, page.getTotalPages());

        // without a sort there is no order by (D73): any 3 active members, in the order the database gives
        Page<Member> unsortedFirst = repository.findAll(m -> m.isActive(), PageRequest.of(0, 3));
        assertEquals(3, unsortedFirst.getContent().size());
        assertTrue(unsortedFirst.getContent().stream().allMatch(Member::isActive));
        assertEquals(byName.size(), repository.findAll(m -> m.isActive(), Pageable.unpaged()).getTotalElements());
    }

    @Test
    void findSet() {
        // @start region="find-set"
        java.util.SequencedSet<Member> active = repository.findSet(m -> m.isActive(), Sort.by(Sort.Order.desc("grade"), Sort.Order.asc("id")));
        java.util.SequencedSet<Member> any = repository.findSet(m -> m.isActive());
        // @end
        assertEquals(all.stream().filter(Member::isActive).sorted(GRADE_DESC_NULLS_LAST.thenComparing(BY_ID)).map(Member::getId).toList(),
                active.stream().map(Member::getId).toList());
        assertEquals(active.size(), any.size());
    }

    @Test
    void findFirstAndOne() {
        // @start region="find-first"
        Optional<Member> best = repository.findFirst(m -> m.isActive(),
                SortSpec.of(Member.class, m -> desc(m.getGrade())));
        // @end
        assertEquals("Lee", best.orElseThrow().getName());
        // without a sort there is no order by (D73): any active member
        assertTrue(repository.findFirst(m -> m.isActive()).orElseThrow().isActive());
        assertEquals("Lee", repository.findFirst(m -> m.isActive(), Sort.by(Sort.Order.desc("grade"))).orElseThrow().getName());

        // @start region="find-one"
        Optional<Member> kim = repository.findOne(m -> m.getName().equals("Kim"));
        // two or more rows: Spring's IncorrectResultSizeDataAccessException
        assertThrows(IncorrectResultSizeDataAccessException.class, () -> repository.findOne(m -> m.isActive()));
        // @end
        assertEquals("Kim", kim.orElseThrow().getName());
    }

    @Test
    void countAndExists() {
        // @start region="count-exists"
        long active = repository.count(m -> m.isActive());
        boolean anyInTeamB = repository.exists(m -> m.getTeam().getName().equals("B"));
        // @end
        assertEquals(all.stream().filter(Member::isActive).count(), active);
        assertTrue(anyInTeamB);
        assertFalse(repository.exists(m -> m.getGrade() != null && m.getGrade() > 10));
    }

    @Test
    void worksWithOtherFragments() {
        assertEquals(all.size(), repository.countByHand());                          // hand-written Impl class
        assertEquals(all.stream().filter(Member::isActive).count(),
                repository.findAll((root, query, cb) -> cb.isTrue(root.get("active"))).size());   // Specification
        assertEquals(all.size(), repository.count());                                // Spring Data's own count()
    }

    @Test
    void dmlInTransaction() {
        TransactionTemplate tx = new TransactionTemplate(txManager);
        long inactive = all.stream().filter(m -> !m.isActive()).count();
        long noTeam = all.stream().filter(m -> m.getTeam() == null).count();
        assertEquals(inactive, (long) tx.execute(s -> repository.gradeInactive(7)));
        assertEquals(inactive, repository.count(m -> m.getGrade() != null && m.getGrade() == 7));
        assertEquals(noTeam, (long) tx.execute(s -> repository.deleteWithoutTeam()));
        assertEquals(1, (int) tx.execute(s -> repository.addGuest("Guest")));
        assertTrue(repository.exists(m -> m.getName().equals("Guest")));
        // without a transaction the shared EntityManager cannot run a bulk statement;
        // inside a repository method Spring translates the JPA error
        assertThrows(org.springframework.dao.InvalidDataAccessApiUsageException.class, () -> repository.gradeInactive(1));

        long teamId = teams.findAll().get(0).getId();
        // @start region="upsert"
        int changed = tx.execute(s -> teams.upsertQuery().values(t -> { t.setId(teamId); t.setName("A2"); }).execute());
        // @end
        assertTrue(changed >= 1);
        assertEquals("A2", teams.findById(teamId).orElseThrow().getName());
    }

    /** A list element for insertAll. */
    record NewMember(String name, int grade) {
    }

    @Test
    void dmlShortcuts() {
        TransactionTemplate tx = new TransactionTemplate(txManager);
        long inactive = all.stream().filter(m -> !m.isActive()).count();
        long noTeam = all.stream().filter(m -> m.getTeam() == null).count();
        tx.executeWithoutResult(status -> {
            // @start region="dml-shortcuts"
            int changed = repository.updateAll(m -> !m.isActive(), m -> m.setGrade(7));      // condition first
            int deleted = repository.deleteAll(m -> m.getTeam() == null);                     // bulk: no cascade
            int one = repository.insertOne(m -> { m.setName("Guest"); m.setActive(false); });
            int many = repository.insertAll(List.of(new NewMember("A", 1), new NewMember("B", 2)),
                    (m, r) -> { m.setName(r.name()); m.setGrade(r.grade()); m.setActive(true); });
            // @end
            assertEquals(inactive, changed);
            assertEquals(noTeam, deleted);
            assertEquals(1, one);
            assertEquals(2, many);
        });
        assertEquals(inactive, repository.count(m -> m.getGrade() != null && m.getGrade() == 7));
        assertTrue(repository.exists(m -> m.getName().equals("Guest")));
        // no transaction: rejected before any SQL (no @Transactional on purpose)
        assertThrows(org.springframework.dao.InvalidDataAccessApiUsageException.class,
                () -> repository.deleteAll(m -> m.getName().equals("Guest")));
        assertTrue(repository.exists(m -> m.getName().equals("Guest")));
    }

    @Test
    void dmlOneProtection() {
        TransactionTemplate tx = new TransactionTemplate(txManager);
        long kimId = repository.byName("Kim").orElseThrow().getId();
        tx.executeWithoutResult(status -> {
            // @start region="dml-one"
            int renamed = repository.updateOne(m -> m.getId() == kimId, m -> m.setName("Kim2"));   // exactly one row
            // two or more rows match: nothing changes
            assertThrows(org.springframework.dao.IncorrectResultSizeDataAccessException.class,
                    () -> repository.deleteOne(m -> m.isActive()));
            // @end
            assertEquals(1, renamed);
        });
        assertEquals(all.size(), repository.count());
        assertEquals("Kim2", repository.findById(kimId).orElseThrow().getName());
        assertEquals(1, (int) tx.execute(s -> repository.deleteOne(m -> m.getName().equals("Kim2"))));
        long teamId = teams.findAll().get(0).getId();
        assertTrue(tx.execute(s -> teams.upsertOne(t -> { t.setId(teamId); t.setName("A3"); })) >= 1);
        assertEquals("A3", teams.findById(teamId).orElseThrow().getName());
    }

    @Test
    void joinsTheTransaction() {
        TransactionTemplate tx = new TransactionTemplate(txManager);
        tx.executeWithoutResult(status -> {
            repository.save(new Member("New", true, 9, null));                     // not flushed yet
            assertEquals(1, repository.count(m -> m.getName().equals("New")));      // seen in the same transaction
            status.setRollbackOnly();
        });
        assertEquals(0, repository.count(m -> m.getName().equals("New")));          // rolled back
    }
}
