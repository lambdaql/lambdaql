package org.lambdaql.query;

import jakarta.persistence.EntityManager;
import jakarta.persistence.EntityManagerFactory;
import org.hibernate.Hibernate;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.lambdaql.exception.LambdaQLException;
import org.lambdaql.exception.TranslationException;
import org.hibernate.Session;
import org.lambdaql.engine.ir.FetchPath;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.autoconfigure.AutoConfigurationPackage;
import org.springframework.boot.autoconfigure.EnableAutoConfiguration;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.orm.jpa.EntityManagerHolder;
import org.springframework.orm.jpa.SharedEntityManagerCreator;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.transaction.support.TransactionTemplate;

import java.util.List;
import java.util.Set;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.lambdaql.query.By.asc;
import static org.lambdaql.query.By.desc;

/**
 * Association fetch (ROADMAP D87): {@code fetch(path)} reads a to-one association or a collection together with the
 * entities. This class checks the analysis of the path lambda, the fetch plan shared by the query steps, the
 * {@code join fetch} of to-one paths in the main query, the collection queries, and the fetch of entities in selected
 * values ({@code select}).
 */
@SpringBootTest(classes = FetchQueryTest.Context.class)
@ActiveProfiles("test")
class FetchQueryTest {

    @Autowired
    private EntityManagerFactory emf;

    private QueryBuilder qb;

    @BeforeEach
    void setUp() {
        qb = new QueryBuilder(emf);
    }

    @Test
    void fetchPathOfToOne() {
        // @start region="fetch-path"
        // read each order together with its customer, and each customer together with its orders
        SelectQuery<Order> query = qb.from(Order.class)
                .where(o -> o.getPrice() > 10)
                .fetch(o -> o.getCustomer())
                .fetch(o -> o.getCustomer().getOrders());
        // @end
        assertEquals(List.of(new FetchPath(0, List.of("customer"), false)), query.fetchPlan().toOne());
        assertEquals(List.of(new FetchPath(0, List.of("customer", "orders"), true)), query.fetchPlan().collections());
    }

    @Test
    void fetchPathOfGetterReference() {
        SelectQuery<Order> query = qb.from(Order.class).fetch(Order::getCustomer);
        assertEquals(List.of(new FetchPath(0, List.of("customer"), false)), query.fetchPlan().toOne());
    }

    @Test
    void fetchPathOfCollection() {
        SelectQuery<Customer> query = qb.from(Customer.class).fetch(c -> c.getOrders());
        assertTrue(query.fetchPlan().toOne().isEmpty());
        assertEquals(List.of(new FetchPath(0, List.of("orders"), true)), query.fetchPlan().collections());
    }

    @Test
    void fetchPlanKeepsEachPathOnce() {
        // the to-one part of a collection path is fetched too, and a path given again is kept once
        SelectQuery<Order> query = qb.from(Order.class)
                .fetch(o -> o.getCustomer().getOrders())
                .fetch(o -> o.getCustomer())
                .fetch(o -> o.getCustomer().getOrders());
        assertEquals(List.of(new FetchPath(0, List.of("customer"), false)), query.fetchPlan().toOne());
        assertEquals(List.of(new FetchPath(0, List.of("customer", "orders"), true)), query.fetchPlan().collections());
        assertFalse(query.fetchPlan().isEmpty());
        assertTrue(qb.from(Order.class).fetchPlan().isEmpty());
    }

    @Test
    void fetchRejectsBasicColumn() {
        var price = assertThrows(LambdaQLException.class, () -> qb.from(Order.class).fetch(o -> o.getPrice()));
        assertEquals("LQL-3072", price.code());
        // the id of an association is a column, not the association
        var customerId = assertThrows(LambdaQLException.class, () -> qb.from(Order.class).fetch(o -> o.getCustomer().getId()));
        assertEquals("LQL-3072", customerId.code());
        // an embedded value is in the same table: there is nothing to fetch
        var address = assertThrows(LambdaQLException.class, () -> qb.from(Order.class).fetch(o -> o.getAddress()));
        assertEquals("LQL-3072", address.code());
    }

    @Test
    void fetchRejectsNonPath() {
        var root = assertThrows(LambdaQLException.class, () -> qb.from(Order.class).fetch(o -> o));
        assertEquals("LQL-3073", root.code());
        var choice = assertThrows(LambdaQLException.class,
                () -> qb.from(Order.class).fetch(o -> o.getCustomer() == null ? null : o.getCustomer()));
        assertEquals("LQL-3073", choice.code());
    }

    @Test
    void fetchRejectsPathPastCollection() {
        var element = assertThrows(LambdaQLException.class,
                () -> qb.from(Customer.class).fetch(c -> c.getOrders().get(0).getCustomer()));
        assertEquals("LQL-3074", element.code());
        var size = assertThrows(LambdaQLException.class, () -> qb.from(Customer.class).fetch(c -> c.getOrders().size()));
        assertEquals("LQL-3074", size.code());
    }

    @Test
    void fetchSharedAcrossSteps() {
        SelectQuery<Order> query = qb.from(Order.class)
                .where(o -> o.getPrice() > 10)
                .fetch(o -> o.getCustomer());
        FetchPlan plan = query.fetchPlan();
        OrderedSelectQuery<Order> ordered = query.orderBy(o -> asc(o.getId()));
        assertSame(plan, ordered.fetchPlan());
        assertSame(plan, ordered.limit(5).fetchPlan());
        assertSame(plan, query.limit(5).fetchPlan());
        assertSame(plan, query.offset(1).fetchPlan());
        assertSame(plan, query.orderBy(o -> o.getPrice(), Direction.DESC).fetchPlan());
        assertSame(plan, query.select(o -> o.getPrice()).fetchPlan());
        assertSame(plan, ordered.select(o -> o.getPrice()).fetchPlan());
        assertSame(plan, query.groupBy(o -> o.getStatus()).fetchPlan());
        assertSame(plan, query.groupBy(o -> o.getStatus()).select(o -> o.getStatus()).fetchPlan());
        // a path given after orderBy goes to the same plan
        ordered.fetch(o -> o.getCustomer().getOrders());
        assertEquals(Set.of(new FetchPath(0, List.of("customer", "orders"), true)), Set.copyOf(plan.collections()));
    }

    // ------------------------------------------------------------------ to-one fetch in the main query (D87 6.1)

    /**
     * Writes 3 customers and 6 orders (2 per customer), and one more order without a customer when asked.
     *
     * @param orphan {@code true} to add an order without a customer
     */
    private void seed(boolean orphan) {
        EntityManager em = emf.createEntityManager();
        try {
            em.getTransaction().begin();
            for (String e : List.of("Item", "Order", "Customer")) em.createQuery("delete from " + e).executeUpdate();
            for (int c = 1; c <= 3; c++) {
                Customer customer = new Customer(c, "c" + c, null);
                em.persist(customer);
                for (int k = 1; k <= 2; k++) {
                    Order o = new Order(customer, "p" + c + k);
                    o.setPrice(c * 10 + k);
                    em.persist(o);
                }
            }
            if (orphan) {
                Order o = new Order(null, "none");
                o.setPrice(5);
                em.persist(o);
            }
            em.getTransaction().commit();
        } finally {
            if (em.getTransaction().isActive()) em.getTransaction().rollback();
            em.close();
        }
    }

    @Test
    void toOneFetchHql() {
        // a path used only by fetch gets a left join, so orders without a customer stay
        assertEquals("select e0 from Order e0 left join fetch e0.customer j1",
                qb.from(Order.class).fetch(o -> o.getCustomer()).toHql().hql());
    }

    @Test
    void toOneFetchReusesWhereInnerJoin() {
        // @start region="fetch-where-join"
        // the condition joins the customer with an inner join, and the fetch uses that join (one alias, no left join)
        SelectQuery<Order> query = qb.from(Order.class)
                .where(o -> o.getCustomer().getName().equals("Kim"))
                .fetch(o -> o.getCustomer());
        assertEquals("select e0 from Order e0 join fetch e0.customer j1 where j1.name = 'Kim'", query.toHql().hql());
        // @end
        // a null guard keeps the left join (D36)
        assertEquals("select e0 from Order e0 left join fetch e0.customer j1 where e0.customer is null or j1.name = 'c1'",
                qb.from(Order.class).where(o -> o.getCustomer() == null || o.getCustomer().getName().equals("c1"))
                        .fetch(o -> o.getCustomer()).toHql().hql());
    }

    @Test
    void toOneFetchKeepsLeftJoinOfSort() {
        // the left join of a sort path (D48) becomes the fetch join, in either order of the calls
        String hql = "select e0 from Order e0 left join fetch e0.customer j1 order by j1.name asc nulls first";
        assertEquals(hql, qb.from(Order.class).orderBy(o -> asc(o.getCustomer().getName()))
                .fetch(o -> o.getCustomer()).toHql().hql());
        assertEquals(hql, qb.from(Order.class).fetch(o -> o.getCustomer())
                .orderBy(o -> asc(o.getCustomer().getName())).toHql().hql());
    }

    @Test
    void toOneFetchOfLongerPath() {
        seed(false);
        EntityManager em = emf.createEntityManager();
        try {
            em.getTransaction().begin();
            Item item = new Item();
            item.setOrder(em.createQuery("select o from Order o where o.product = 'p21'", Order.class).getSingleResult());
            item.setQty(1);
            em.persist(item);
            em.getTransaction().commit();
        } finally {
            if (em.getTransaction().isActive()) em.getTransaction().rollback();
            em.close();
        }
        // every step of the path is a fetch join; a step joined by the condition keeps its alias and inner join
        SelectQuery<Item> query = qb.from(Item.class).fetch(i -> i.getOrder().getCustomer());
        assertEquals("select e0 from Item e0 left join fetch e0.order j1 left join fetch j1.customer j2", query.toHql().hql());
        assertEquals("select e0 from Item e0 join fetch e0.order j1 left join fetch j1.customer j2 where j1.price > 20.0",
                qb.from(Item.class).where(i -> i.getOrder().getPrice() > 20).fetch(i -> i.getOrder().getCustomer())
                        .toHql().hql());
        List<Item> items = query.toList();
        assertEquals(1, items.size());
        assertTrue(Hibernate.isInitialized(items.get(0).getOrder()));
        assertTrue(Hibernate.isInitialized(items.get(0).getOrder().getCustomer()));
        assertEquals("c2", items.get(0).getOrder().getCustomer().getName());
        seed(false);                    // removes the item, so other tests can delete the orders
    }

    @Test
    void toOneFetchRemovesNPlusOne() {
        seed(false);
        SqlCapture.start();
        // @start region="fetch-to-one"
        // read the orders and their customers with one query (left join fetch)
        List<Order> orders = qb.from(Order.class)
                .fetch(o -> o.getCustomer())
                .toList();
        List<String> names = orders.stream().map(o -> o.getCustomer().getName()).toList();   // no query per order
        // @end
        List<String> sql = SqlCapture.stop();
        assertEquals(6, orders.size());
        assertEquals(6, names.size());
        assertEquals(1, sql.size(), "one SQL statement, no query per customer: " + sql);
        // the entity manager of the query is closed, and the customers are loaded
        for (Order o : orders) assertTrue(Hibernate.isInitialized(o.getCustomer()));
    }

    @Test
    void nullToOneKeepsRow() {
        seed(true);
        List<Order> orders = qb.from(Order.class).fetch(o -> o.getCustomer()).toList();
        assertEquals(7, orders.size());
        Order orphan = orders.stream().filter(o -> "none".equals(o.getProduct())).findFirst().orElseThrow();
        assertNull(orphan.getCustomer());
    }

    @Test
    void pagingWithToOneFetch() {
        seed(false);
        OrderedSelectQuery<Order> page = qb.from(Order.class).fetch(o -> o.getCustomer())
                .orderBy(o -> desc(o.getPrice())).limit(2);
        // to-one fetch adds no rows, so the id tie-breaker (S9) and the page are the same as without fetch
        assertEquals("select e0 from Order e0 left join fetch e0.customer j1 order by e0.price desc, e0.id asc",
                page.toHql().hql());
        List<Order> rows = page.toList();
        assertEquals(List.of("p32", "p31"), rows.stream().map(Order::getProduct).toList());
        for (Order o : rows) assertTrue(Hibernate.isInitialized(o.getCustomer()));
    }

    @Test
    void firstOneAndKeysetWithToOneFetch() {
        seed(false);
        Order first = qb.from(Order.class).fetch(o -> o.getCustomer()).orderBy(o -> asc(o.getPrice())).first().orElseThrow();
        assertEquals("p11", first.getProduct());
        assertTrue(Hibernate.isInitialized(first.getCustomer()));
        Order one = qb.from(Order.class).where(o -> o.getProduct().equals("p22")).fetch(o -> o.getCustomer()).one().orElseThrow();
        assertTrue(Hibernate.isInitialized(one.getCustomer()));
        assertEquals("c2", one.getCustomer().getName());
        List<Order> after = qb.from(Order.class).fetch(o -> o.getCustomer()).orderBy(o -> asc(o.getPrice()))
                .after(first).limit(2).toList();
        assertEquals(List.of("p12", "p21"), after.stream().map(Order::getProduct).toList());
        for (Order o : after) assertTrue(Hibernate.isInitialized(o.getCustomer()));
    }

    @Test
    void countAndExistsIgnoreFetch() {
        seed(false);
        SelectQuery<Order> query = qb.from(Order.class).where(o -> o.getCustomer().getName().equals("c1"))
                .fetch(o -> o.getCustomer());
        assertEquals("select count(e0) from Order e0 join e0.customer j1 where j1.name = 'c1'", query.countHql().hql());
        assertEquals("select 1 from Order e0 join e0.customer j1 where j1.name = 'c1'", query.existsHql().hql());
        assertEquals(2, query.count());
        assertTrue(query.exists());
    }

    // ------------------------------------------------------------------ collection fetch (D87 6.2, 6.3)

    @Autowired
    private PlatformTransactionManager txManager;

    /**
     * Writes 3 customers with 2, 0 and 3 orders, and one more order without a customer when asked.
     *
     * @param orphan {@code true} to add an order without a customer
     */
    private void seedCollections(boolean orphan) {
        EntityManager em = emf.createEntityManager();
        try {
            em.getTransaction().begin();
            for (String e : List.of("Item", "Order", "Customer")) em.createQuery("delete from " + e).executeUpdate();
            int[] counts = {2, 0, 3};
            for (int c = 1; c <= 3; c++) {
                Customer customer = new Customer(c, "c" + c, null);
                em.persist(customer);
                for (int k = 1; k <= counts[c - 1]; k++) {
                    Order o = new Order(customer, "p" + c + k);
                    o.setPrice(c * 10 + k);
                    em.persist(o);
                }
            }
            if (orphan) {
                Order o = new Order(null, "none");
                o.setPrice(5);
                em.persist(o);
            }
            em.getTransaction().commit();
        } finally {
            if (em.getTransaction().isActive()) em.getTransaction().rollback();
            em.close();
        }
    }

    /** The order count of each customer, in list order; fails if a collection was not loaded. */
    private static List<Integer> orderCounts(List<Customer> customers) {
        for (Customer c : customers) assertTrue(Hibernate.isInitialized(c.getOrders()), "orders of " + c.getName());
        return customers.stream().map(c -> c.getOrders().size()).toList();
    }

    @Test
    void collectionFetchRemovesNPlusOne() {
        seedCollections(false);
        SqlCapture.start();
        // @start region="fetch-collection"
        // read the customers, then the orders of all of them with one more query (not one query per customer)
        List<Customer> customers = qb.from(Customer.class)
                .fetch(c -> c.getOrders())
                .orderBy(c -> asc(c.getId()))
                .toList();
        // @end
        List<String> sql = SqlCapture.stop();
        assertEquals(2, sql.size(), "the main query and one query for the orders: " + sql);
        // the entity manager of the query is closed, and the collections are loaded
        assertEquals(List.of(2, 0, 3), orderCounts(customers));
    }

    @Test
    void bagBehindToOneHasNoDuplicates() {
        seedCollections(false);
        // a customer is on many order rows; its orders must still be read once (design 3: 2 -> 4 with a join fetch)
        List<Order> orders = qb.from(Order.class).fetch(o -> o.getCustomer().getOrders()).toList();
        assertEquals(5, orders.size());
        for (Order o : orders) {
            List<Order> own = o.getCustomer().getOrders();
            assertTrue(Hibernate.isInitialized(own));
            int expected = o.getCustomer().getId() == 1 ? 2 : 3;
            assertEquals(expected, own.size(), "orders of " + o.getCustomer().getName());
            assertEquals(expected, own.stream().map(Order::getId).distinct().count());
            assertTrue(own.stream().anyMatch(x -> x == o), "the same instance as the row");
        }
    }

    @Test
    void pagingCountsRootsNotRows() {
        seedCollections(false);
        // limit and offset count customers, and every order of a customer on the page is read
        List<Customer> page = qb.from(Customer.class).fetch(c -> c.getOrders())
                .orderBy(c -> asc(c.getId())).limit(2).toList();
        assertEquals(List.of("c1", "c2"), page.stream().map(Customer::getName).toList());
        assertEquals(List.of(2, 0), orderCounts(page));
        List<Customer> next = qb.from(Customer.class).fetch(c -> c.getOrders())
                .orderBy(c -> asc(c.getId())).offset(1).limit(2).toList();
        assertEquals(List.of("c2", "c3"), next.stream().map(Customer::getName).toList());
        assertEquals(List.of(0, 3), orderCounts(next));
    }

    @Test
    void nullOwnerIsSkipped() {
        seedCollections(true);
        List<Order> orders = qb.from(Order.class).fetch(o -> o.getCustomer().getOrders()).toList();
        assertEquals(6, orders.size());
        for (Order o : orders) {
            if (o.getCustomer() != null) assertTrue(Hibernate.isInitialized(o.getCustomer().getOrders()));
        }
        assertNull(orders.stream().filter(o -> "none".equals(o.getProduct())).findFirst().orElseThrow().getCustomer());
    }

    @Test
    void chunkedOwnerQueries() {
        seedCollections(false);
        int saved = FetchLoader.chunk;
        FetchLoader.chunk = 2;
        try {
            SqlCapture.start();
            List<Customer> customers = qb.from(Customer.class).fetch(c -> c.getOrders()).orderBy(c -> asc(c.getId())).toList();
            List<String> sql = SqlCapture.stop();
            // 3 owners in groups of 2: the main query and 2 owner queries
            assertEquals(3, sql.size(), sql.toString());
            assertEquals(List.of(2, 0, 3), orderCounts(customers));
        } finally {
            FetchLoader.chunk = saved;
        }
        assertEquals(500, FetchLoader.CHUNK);
    }

    @Test
    void firstOneAndKeysetWithCollection() {
        seedCollections(false);
        Customer first = qb.from(Customer.class).fetch(c -> c.getOrders()).orderBy(c -> asc(c.getId())).first().orElseThrow();
        assertEquals(List.of(2), orderCounts(List.of(first)));
        Customer any = qb.from(Customer.class).where(c -> c.getId() == 3).fetch(c -> c.getOrders()).first().orElseThrow();
        assertEquals(List.of(3), orderCounts(List.of(any)));
        Customer one = qb.from(Customer.class).where(c -> c.getName().equals("c3")).fetch(c -> c.getOrders()).one().orElseThrow();
        assertEquals(List.of(3), orderCounts(List.of(one)));
        List<Customer> after = qb.from(Customer.class).fetch(c -> c.getOrders()).orderBy(c -> asc(c.getId()))
                .after(first).limit(2).toList();
        assertEquals(List.of("c2", "c3"), after.stream().map(Customer::getName).toList());
        assertEquals(List.of(0, 3), orderCounts(after));
        List<Customer> before = qb.from(Customer.class).fetch(c -> c.getOrders()).orderBy(c -> asc(c.getId()))
                .before(after.get(1)).limit(2).toList();
        assertEquals(List.of("c1", "c2"), before.stream().map(Customer::getName).toList());
        assertEquals(List.of(2, 0), orderCounts(before));
        Customer last = qb.from(Customer.class).fetch(c -> c.getOrders()).orderBy(c -> asc(c.getId()))
                .before(after.get(1)).first().orElseThrow();
        assertEquals(List.of(2), orderCounts(List.of(last)));
        assertEquals(List.of(2, 0, 3), orderCounts(List.copyOf(
                qb.from(Customer.class).fetch(c -> c.getOrders()).orderBy(c -> asc(c.getId())).toSet())));
    }

    @Test
    void readOnlyAppliesToCollectionElements() {
        seedCollections(false);
        EntityManager em = emf.createEntityManager();
        try {
            List<Customer> customers = new QueryBuilder(em).from(Customer.class).fetch(c -> c.getOrders()).readOnly().toList();
            Session session = em.unwrap(Session.class);
            int elements = 0;
            for (Customer c : customers) {
                assertTrue(session.isReadOnly(c));
                for (Order o : c.getOrders()) {
                    assertTrue(session.isReadOnly(o), "order " + o.getProduct());
                    elements++;
                }
            }
            assertEquals(5, elements);
        } finally {
            em.close();
        }
    }

    @Test
    void queryCacheHintIsNotGivenToOwnerQuery() {
        seedCollections(false);
        // the query cache hint stays on the main query; the owner query still fills the collections
        List<Customer> customers = qb.from(Customer.class).fetch(c -> c.getOrders())
                .hint("org.hibernate.cacheable", true).orderBy(c -> asc(c.getId())).toList();
        assertEquals(List.of(2, 0, 3), orderCounts(customers));
        assertFalse(FetchLoader.passOn("org.hibernate.cacheable"));
        assertFalse(FetchLoader.passOn("org.hibernate.lockMode.e0"));
        assertTrue(FetchLoader.passOn(QueryHints.READ_ONLY));
    }

    @Test
    void collectionFetchStreamGoesThroughList() {
        seedCollections(false);
        // outside a transaction a Spring shared proxy cannot keep a cursor, but this stream opens none (D88 6.1)
        QueryBuilder shared = new QueryBuilder(SharedEntityManagerCreator.createSharedEntityManager(emf));
        try (Stream<Customer> rows = shared.from(Customer.class).fetch(c -> c.getOrders()).toStream()) {
            List<Customer> customers = rows.sorted(java.util.Comparator.comparingInt(Customer::getId)).toList();
            assertEquals(List.of(2, 0, 3), orderCounts(customers));
        }
        try (Stream<Customer> rows = shared.from(Customer.class).fetch(c -> c.getOrders()).orderBy(c -> asc(c.getId())).toStream()) {
            assertEquals(List.of(2, 0, 3), orderCounts(rows.toList()));
        }
    }

    // ---- the entity manager of the two queries (D87 6.3)

    @Test
    void factoryBuilder() {
        seedCollections(false);
        // a new entity manager for both queries, closed after: the customers are detached and loaded
        List<Customer> customers = qb.from(Customer.class).fetch(c -> c.getOrders()).orderBy(c -> asc(c.getId())).toList();
        assertEquals(List.of(2, 0, 3), orderCounts(customers));
        assertDetached(customers);
    }

    @Test
    void plainEntityManager() {
        seedCollections(false);
        EntityManager em = emf.createEntityManager();
        try {
            List<Customer> customers = new QueryBuilder(em).from(Customer.class).fetch(c -> c.getOrders())
                    .orderBy(c -> asc(c.getId())).toList();
            assertEquals(List.of(2, 0, 3), orderCounts(customers));
            assertManaged(em, customers);
        } finally {
            em.close();
        }
    }

    @Test
    void springTransactionKeepsEntitiesManaged() {
        seedCollections(false);
        EntityManager shared = SharedEntityManagerCreator.createSharedEntityManager(emf);
        QueryBuilder sharedQb = new QueryBuilder(shared);
        List<String> sql = new TransactionTemplate(txManager).execute(status -> {
            SqlCapture.start();
            List<Customer> customers = sharedQb.from(Customer.class).fetch(c -> c.getOrders()).orderBy(c -> asc(c.getId())).toList();
            List<String> run = SqlCapture.stop();
            assertEquals(List.of(2, 0, 3), orderCounts(customers));
            // the entities are in the persistence context of the transaction, so changes to them are saved
            assertManaged(shared, customers);
            return run;
        });
        assertEquals(2, sql.size(), sql.toString());
    }

    @Test
    void openInView() {
        seedCollections(false);
        EntityManager shared = SharedEntityManagerCreator.createSharedEntityManager(emf);
        EntityManager em = emf.createEntityManager();
        TransactionSynchronizationManager.bindResource(emf, new EntityManagerHolder(em));
        try {
            SqlCapture.start();
            List<Customer> customers = new QueryBuilder(shared).from(Customer.class).fetch(c -> c.getOrders())
                    .orderBy(c -> asc(c.getId())).toList();
            List<String> sql = SqlCapture.stop();
            assertEquals(2, sql.size(), sql.toString());
            assertEquals(List.of(2, 0, 3), orderCounts(customers));
            assertManaged(em, customers);
        } finally {
            TransactionSynchronizationManager.unbindResource(emf);
            em.close();
        }
    }

    @Test
    void springUnbound() {
        seedCollections(false);
        // no transaction: the proxy would use a new entity manager per call, so both queries use one new entity manager
        QueryBuilder shared = new QueryBuilder(SharedEntityManagerCreator.createSharedEntityManager(emf));
        SqlCapture.start();
        List<Customer> customers = shared.from(Customer.class).fetch(c -> c.getOrders()).orderBy(c -> asc(c.getId())).toList();
        List<String> sql = SqlCapture.stop();
        assertEquals(2, sql.size(), sql.toString());
        assertEquals(List.of(2, 0, 3), orderCounts(customers));
        assertDetached(customers);
    }

    @Test
    void perCallEntityManagerUsesSafetyNet() {
        seedCollections(false);
        try (PerCallEntityManager perCall = new PerCallEntityManager(emf)) {
            SqlCapture.start();
            List<Customer> customers = new QueryBuilder(perCall.entityManager()).from(Customer.class)
                    .fetch(c -> c.getOrders()).orderBy(c -> asc(c.getId())).toList();
            List<String> sql = SqlCapture.stop();
            // contains(...) is false, so the main query runs again with a new entity manager, then the owner query
            assertEquals(3, sql.size(), sql.toString());
            assertEquals(sql.get(0), sql.get(1));
            assertEquals(List.of(2, 0, 3), orderCounts(customers));
        }
    }

    @Test
    void countIgnoresFetch() {
        seedCollections(false);
        SelectQuery<Customer> query = qb.from(Customer.class).fetch(c -> c.getOrders());
        assertEquals("select count(e0) from Customer e0", query.countHql().hql());
        assertEquals("select 1 from Customer e0", query.existsHql().hql());
        SqlCapture.start();
        assertEquals(3, query.count());
        assertTrue(query.exists());
        assertEquals(2, SqlCapture.stop().size());
    }

    @Test
    void fetchOnVirtualThread() throws Exception {
        seedCollections(false);
        EntityManager shared = SharedEntityManagerCreator.createSharedEntityManager(emf);
        try (var executor = java.util.concurrent.Executors.newVirtualThreadPerTaskExecutor()) {
            var plain = executor.submit(() -> {
                SqlCapture.start();
                List<Customer> customers = qb.from(Customer.class).fetch(c -> c.getOrders()).orderBy(c -> asc(c.getId())).toList();
                List<String> sql = SqlCapture.stop();
                assertEquals(2, sql.size(), sql.toString());
                return orderCounts(customers);
            });
            assertEquals(List.of(2, 0, 3), plain.get());
            // the binding of a Spring transaction is read on the calling (virtual) thread too (D87 6.8)
            var managed = executor.submit(() -> new TransactionTemplate(txManager).execute(status -> {
                List<Customer> customers = new QueryBuilder(shared).from(Customer.class).fetch(c -> c.getOrders())
                        .orderBy(c -> asc(c.getId())).toList();
                assertManaged(shared, customers);
                return orderCounts(customers);
            }));
            assertEquals(List.of(2, 0, 3), managed.get());
        }
    }

    @Test
    void valueCollectionsAndMaps() {
        // @ElementCollection lists and maps are read by the same kind of owner query as entity collections
        EntityManager em = emf.createEntityManager();
        try {
            em.getTransaction().begin();
            em.createQuery("select s from Shelf s", Shelf.class).getResultList().forEach(em::remove);
            em.flush();
            for (long i = 1; i <= 3; i++) {
                Shelf shelf = new Shelf(i, "s" + i);
                for (int k = 1; k <= i; k++) {
                    shelf.getLabels().add("l" + k);
                    shelf.getStock().put("i" + k, k);
                }
                em.persist(shelf);
            }
            em.getTransaction().commit();
        } finally {
            if (em.getTransaction().isActive()) em.getTransaction().rollback();
            em.close();
        }
        SqlCapture.start();
        List<Shelf> shelves = qb.from(Shelf.class).fetch(s -> s.getLabels()).fetch(s -> s.getStock())
                .orderBy(s -> asc(s.getId())).toList();
        List<String> sql = SqlCapture.stop();
        assertEquals(3, sql.size(), "the main query and one query per collection: " + sql);
        for (Shelf s : shelves) {
            assertTrue(Hibernate.isInitialized(s.getLabels()));
            assertTrue(Hibernate.isInitialized(s.getStock()));
        }
        assertEquals(List.of(1, 2, 3), shelves.stream().map(s -> s.getLabels().size()).toList());
        assertEquals(List.of(1, 2, 3), shelves.stream().map(s -> s.getStock().size()).toList());
        assertEquals(Integer.valueOf(3), shelves.get(2).getStock().get("i3"));
    }

    @Test
    void fetchGraphKeepsEagerUnloadedInCollectionQueries() {
        // an empty fetchgraph makes the EAGER customer lazy; the owner query of the fetched tags must not load it again
        seed(false);
        EntityManager em = emf.createEntityManager();
        try {
            em.getTransaction().begin();
            for (long i = 1; i <= 3; i++) {
                Crate crate = new Crate(i, "k" + i, em.find(Customer.class, (int) i));
                for (int k = 1; k <= i; k++) crate.getTags().add("t" + k);
                em.persist(crate);
            }
            em.getTransaction().commit();
        } finally {
            if (em.getTransaction().isActive()) em.getTransaction().rollback();
            em.close();
        }
        EntityManager run = emf.createEntityManager();
        try {
            QueryBuilder local = new QueryBuilder(run);
            SqlCapture.start();
            List<Crate> crates = local.from(Crate.class)
                    .hint("jakarta.persistence.fetchgraph", run.createEntityGraph(Crate.class))
                    .fetch(k -> k.getTags())
                    .orderBy(k -> asc(k.getId())).toList();
            List<String> sql = SqlCapture.stop();
            assertEquals(2, sql.size(), "the main query and the tags query, no customer query: " + sql);
            for (Crate k : crates) {
                assertTrue(Hibernate.isInitialized(k.getTags()));
                assertFalse(emf.getPersistenceUnitUtil().isLoaded(k, "customer"), "customer stays unloaded");
            }
            assertEquals(List.of(1, 2, 3), crates.stream().map(k -> k.getTags().size()).toList());
        } finally {
            run.close();
            EntityManager clean = emf.createEntityManager();
            try {
                clean.getTransaction().begin();
                clean.createQuery("select k from Crate k", Crate.class).getResultList().forEach(clean::remove);
                clean.getTransaction().commit();
            } finally {
                if (clean.getTransaction().isActive()) clean.getTransaction().rollback();
                clean.close();
            }
        }
    }

    // ------------------------------------------------------------------ explicit join queries (D87 5.1, 5.3)

    @Test
    void joinQueryFetchOnMainEntity() {
        seed(false);
        SqlCapture.start();
        // @start region="fetch-join"
        // the fetch lambda gets all entities of the join; the result is the main entity, so the path starts at o
        List<Order> orders = qb.from(Order.class)
                .join(Customer.class, (o, c) -> o.getCustomer() == c)
                .where((o, c) -> c.getName().equals("c2"))
                .fetch((o, c) -> o.getCustomer())
                .toList();
        // @end
        List<String> sql = SqlCapture.stop();
        assertEquals(1, sql.size(), "one SQL statement: " + sql);
        assertEquals(List.of("p21", "p22"), orders.stream().map(Order::getProduct).sorted().toList());
        // the entity manager of the query is closed, and the customers are loaded
        for (Order o : orders) {
            assertTrue(Hibernate.isInitialized(o.getCustomer()));
            assertEquals("c2", o.getCustomer().getName());
        }
        // the path join comes after the entity join; a fetch given before join, or after orderBy, is used too
        String hql = "select e0 from Order e0 left join fetch e0.customer j1 join Customer e1 on e0.customer = e1"
                + " where e1.name = 'c2'";
        assertEquals(hql, qb.from(Order.class).join(Customer.class, (o, c) -> o.getCustomer() == c)
                .where((o, c) -> c.getName().equals("c2")).fetch((o, c) -> o.getCustomer()).toHql().hql());
        assertEquals(hql, qb.from(Order.class).fetch(o -> o.getCustomer()).join(Customer.class, (o, c) -> o.getCustomer() == c)
                .where((o, c) -> c.getName().equals("c2")).toHql().hql());
        OrderedJoinQuery<Order, Customer> ordered = qb.from(Order.class).join(Customer.class, (o, c) -> o.getCustomer() == c)
                .orderBy((o, c) -> asc(c.getName())).fetch((o, c) -> o.getCustomer());
        List<Order> sorted = ordered.limit(3).toList();
        assertEquals(List.of("c1", "c1", "c2"), sorted.stream().map(o -> o.getCustomer().getName()).toList());
        for (Order o : sorted) assertTrue(Hibernate.isInitialized(o.getCustomer()));
        // one plan for all steps of the join query, as for the hints
        SelectJoinQuery<Order, Customer> join = qb.from(Order.class).fetch(o -> o.getCustomer())
                .join(Customer.class, (o, c) -> o.getCustomer() == c);
        FetchPlan plan = join.base.fetchPlan();
        assertEquals(List.of(new FetchPath(0, List.of("customer"), false)), plan.toOne());
        assertSame(plan, join.orderBy((o, c) -> asc(o.getId())).fetchPlan());
        assertSame(plan, join.orderBy((o, c) -> asc(o.getId())).select((o, c) -> c).fetchPlan());
        assertSame(plan, join.select((o, c) -> o.getPrice()).fetchPlan());
        assertSame(plan, join.limit(2).fetchPlan());
    }

    @Test
    void joinCopiesFetchPlan() {
        seed(false);
        SelectQuery<Order> q = qb.from(Order.class).fetch(o -> o.getCustomer());
        SelectJoinQuery<Order, Customer> join = q.join(Customer.class, (o, c) -> o.getCustomer() == c)
                .fetch((o, c) -> c.getOrders());
        assertEquals("LQL-3075", assertThrows(TranslationException.class, join::toList).code());
        q.leftJoin(Customer.class, (o, c) -> o.getCustomer() == c).fetch((o, c) -> c.getOrders());
        // a path from a joined entity stays in the join query: the query before the join is as it was
        assertEquals(List.of(new FetchPath(0, List.of("customer"), false)), q.fetchPlan().toOne());
        assertTrue(q.fetchPlan().collections().isEmpty());
        assertEquals("select e0 from Order e0 left join fetch e0.customer j1", q.toHql().hql());
        List<Order> orders = q.toList();
        assertEquals(6, orders.size());
        for (Order o : orders) assertTrue(Hibernate.isInitialized(o.getCustomer()));
        // the same one join further: a path from the third entity does not go back to the two-entity query
        SelectJoinQuery<Order, Customer> two = q.join(Customer.class, (o, c) -> o.getCustomer() == c);
        two.crossJoin(Item.class).fetch((o, c, i) -> i.getOrder());
        assertEquals("select e0 from Order e0 left join fetch e0.customer j1 join Customer e1 on e0.customer = e1",
                two.toHql().hql());
        assertEquals(6, two.toList().size());
    }

    @Test
    void joinQueryCollectionFetch() {
        seedCollections(false);
        SqlCapture.start();
        List<Customer> customers;
        try {
            customers = qb.from(Customer.class)
                    .leftJoin(Order.class, (c, o) -> o.getCustomer() == c)
                    .distinct()
                    .fetch((c, o) -> c.getOrders())
                    .orderBy((c, o) -> asc(c.getId()))
                    .toList();
        } finally {
            assertEquals(2, SqlCapture.stop().size(), "the main query and one query for the orders");
        }
        assertEquals(List.of(2, 0, 3), orderCounts(customers));
    }

    @Test
    void joinQueryFetchFromJoinedEntityWithoutTargetFails() {
        seed(false);
        // toList() returns orders only: a path from the customer of the join has nothing to fill
        SelectJoinQuery<Order, Customer> query = qb.from(Order.class)
                .join(Customer.class, (o, c) -> o.getCustomer() == c)
                .fetch((o, c) -> c.getOrders());
        var list = assertThrows(TranslationException.class, query::toList);
        assertEquals("LQL-3075", list.code());
        assertEquals("LQL-3075", assertThrows(TranslationException.class, query::first).code());
        assertEquals("LQL-3075", assertThrows(TranslationException.class, query::toSet).code());
        assertEquals("LQL-3075", assertThrows(TranslationException.class, query::toHql).code());
        assertEquals("LQL-3075", assertThrows(TranslationException.class,
                () -> query.orderBy((o, c) -> asc(o.getId())).limit(2).toList()).code());
        assertEquals("LQL-3075", assertThrows(TranslationException.class,
                () -> query.orderBy((o, c) -> asc(o.getId())).toStream()).code());
        // count and exists ignore fetch (D87 5.4)
        assertEquals(6, query.count());
        assertTrue(query.exists());
    }

    @Test
    void threeEntityJoinFetch() {
        seed(false);
        EntityManager em = emf.createEntityManager();
        try {
            em.getTransaction().begin();
            for (Order o : em.createQuery("select o from Order o", Order.class).getResultList()) {
                Item item = new Item();
                item.setOrder(o);
                item.setQty(o.getProduct().endsWith("1") ? 20 : 5);
                em.persist(item);
            }
            em.getTransaction().commit();
        } finally {
            if (em.getTransaction().isActive()) em.getTransaction().rollback();
            em.close();
        }
        try {
            SelectJoin3Query<Order, Customer, Item> query = qb.from(Order.class)
                    .join(Customer.class, (o, c) -> o.getCustomer() == c)
                    .join(Item.class, (o, c, i) -> i.getOrder() == o)
                    .where((o, c, i) -> i.getQty() > 10)
                    .fetch((o, c, i) -> o.getCustomer());
            assertEquals("select e0 from Order e0 left join fetch e0.customer j1 join Customer e1 on e0.customer = e1"
                    + " join Item e2 on e2.order = e0 where e2.qty > 10", query.toHql().hql());
            List<Order> orders = query.toList();
            assertEquals(List.of("p11", "p21", "p31"), orders.stream().map(Order::getProduct).sorted().toList());
            for (Order o : orders) assertTrue(Hibernate.isInitialized(o.getCustomer()));
            List<Order> sorted = query.orderBy((o, c, i) -> asc(o.getProduct())).fetch((o, c, i) -> o.getCustomer().getOrders())
                    .toList();
            assertEquals(List.of("p11", "p21", "p31"), sorted.stream().map(Order::getProduct).toList());
            for (Order o : sorted) assertEquals(2, o.getCustomer().getOrders().size());
            // the item of the join is not in the result
            var item = assertThrows(TranslationException.class,
                    () -> qb.from(Order.class).join(Customer.class, (o, c) -> o.getCustomer() == c)
                            .join(Item.class, (o, c, i) -> i.getOrder() == o).fetch((o, c, i) -> i.getOrder()).toList());
            assertEquals("LQL-3075", item.code());
        } finally {
            seed(false);                // removes the items, so other tests can delete the orders
        }
    }

    // ------------------------------------------------------------------ projections that hold entities (D87 6.4)

    /** An order id and the customer entity of the order. */
    record OrderView(Long id, Customer customer) {
    }

    /** An item id and the order entity of the item. */
    record ItemView(Long id, Order order) {
    }

    /** An order and its customer, both entities. */
    record OrderWithCustomer(Order order, Customer customer) {
    }

    /** Adds one item per order, and one item without an order. */
    private void seedItems() {
        EntityManager em = emf.createEntityManager();
        try {
            em.getTransaction().begin();
            for (Order o : em.createQuery("select o from Order o", Order.class).getResultList()) {
                Item item = new Item();
                item.setOrder(o);
                item.setQty(1);
                em.persist(item);
            }
            Item none = new Item();
            none.setQty(2);
            em.persist(none);
            em.getTransaction().commit();
        } finally {
            if (em.getTransaction().isActive()) em.getTransaction().rollback();
            em.close();
        }
    }

    @Test
    void projectionCollectionFetch() {
        seedCollections(false);
        SqlCapture.start();
        // @start region="fetch-projection"
        // the record holds the customer entity: its orders are read with one more query, before the records are made
        List<OrderView> views = qb.from(Order.class)
                .fetch(o -> o.getCustomer().getOrders())
                .select(o -> new OrderView(o.getId(), o.getCustomer()))
                .toList();
        // @end
        List<String> sql = SqlCapture.stop();
        assertEquals(2, sql.size(), "the main query and one query for the orders: " + sql);
        assertEquals(5, views.size());
        for (OrderView v : views) {
            assertTrue(Hibernate.isInitialized(v.customer().getOrders()), "orders of " + v.customer().getName());
            assertEquals(v.customer().getId() == 1 ? 2 : 3, v.customer().getOrders().size());
        }
    }

    @Test
    void projectionCollectionHasNoDuplicates() {
        seedCollections(true);
        // a customer is on 2 or 3 rows: its orders are read once (by identity), not once per row
        List<OrderView> views = qb.from(Order.class)
                .fetch(o -> o.getCustomer().getOrders())
                .select(o -> new OrderView(o.getId(), o.getCustomer()))
                .toList();
        // the rows are the same as without fetch: the selected path o.customer is a left join (J1, D90)
        java.util.function.Function<List<OrderView>, List<String>> keys = list -> list.stream()
                .map(v -> v.id() + ":" + (v.customer() == null ? null : v.customer().getId())).sorted().toList();
        assertEquals(keys.apply(qb.from(Order.class).select(o -> new OrderView(o.getId(), o.getCustomer())).toList()),
                keys.apply(views));
        assertEquals(6, views.size(), "5 orders with a customer and the order without one");
        for (OrderView v : views) {
            if (v.customer() == null) continue;
            List<Order> own = v.customer().getOrders();
            int expected = v.customer().getId() == 1 ? 2 : 3;
            assertEquals(expected, own.size(), "orders of " + v.customer().getName());
            assertEquals(expected, own.stream().map(Order::getId).distinct().count());
        }
        // the same customer is one object on every row
        List<OrderView> c3 = views.stream().filter(v -> v.customer() != null && v.customer().getId() == 3).toList();
        assertSame(c3.get(0).customer(), c3.get(1).customer());
    }

    @Test
    void projectionToOneFetchOnSelectedEntity() {
        seedCollections(false);
        seedItems();
        SqlCapture.start();
        // @start region="fetch-projection-to-one"
        // the record holds the order entity: its customer is read by the same query (a fetch join on the order)
        List<ItemView> views = qb.from(Item.class)
                .fetch(i -> i.getOrder().getCustomer())
                .select(i -> new ItemView(i.getId(), i.getOrder()))
                .toList();
        // @end
        assertEquals(1, SqlCapture.stop().size(), "one SQL statement");
        // the selected order gets an alias join, and its customer a left join fetch on that alias. A selected path is a
        // left join (J1, D90), so the item without an order stays: the rows are the same as without fetch
        assertEquals("select e0.id, j1 from Item e0 left join e0.order j1 left join fetch j1.customer j2",
                qb.from(Item.class).fetch(i -> i.getOrder().getCustomer())
                        .select(i -> new ItemView(i.getId(), i.getOrder())).toHql().hql());
        assertEquals(qb.from(Item.class).select(i -> new ItemView(i.getId(), i.getOrder())).toList().size(), views.size());
        assertEquals(6, views.size());
        for (ItemView v : views) {
            if (v.order() == null) continue;
            assertTrue(Hibernate.isInitialized(v.order().getCustomer()));
            assertEquals("c" + v.order().getCustomer().getId(), v.order().getCustomer().getName());
        }
        // a condition on the same path keeps its inner join, and the fetch goes on the selected alias
        assertEquals("select e0.id, j1 from Item e0 join e0.order j1 left join fetch j1.customer j2 where j1.price > 20.0",
                qb.from(Item.class).where(i -> i.getOrder().getPrice() > 20).fetch(i -> i.getOrder().getCustomer())
                        .select(i -> new ItemView(i.getId(), i.getOrder())).toHql().hql());
        // the entity itself is selected: the fetch joins start at its alias
        assertEquals("select e0.id, e0 from Item e0 left join fetch e0.order j1 left join fetch j1.customer j2",
                qb.from(Item.class).fetch(i -> i.getOrder().getCustomer())
                        .select(i -> new ItemSelf(i.getId(), i)).toHql().hql());
        seed(false);                    // removes the items, so other tests can delete the orders
    }

    /** An item id and the item entity. */
    record ItemSelf(Long id, Item item) {
    }

    @Test
    void selectedEntityEqualsPathNeedsNothing() {
        seedCollections(false);
        // the selected customer is loaded by the query itself: nothing more to fetch
        ValueQuery<Customer> query = qb.from(Order.class).fetch(o -> o.getCustomer()).select(o -> o.getCustomer());
        assertEquals("select j1 from Order e0 left join e0.customer j1", query.toHql().hql());
        SqlCapture.start();
        List<Customer> customers;
        try {
            customers = query.toList();
        } finally {
            assertEquals(1, SqlCapture.stop().size(), "one SQL statement");
        }
        // Hibernate returns each selected entity once, as without fetch (D70): c1 and c3
        assertEquals(qb.from(Order.class).select(o -> o.getCustomer()).toList().size(), customers.size());
        assertEquals(List.of(1, 3), customers.stream().map(Customer::getId).sorted().toList());
        for (Customer c : customers) assertTrue(Hibernate.isInitialized(c));
    }

    @Test
    void joinSelectFetch() {
        seedCollections(false);
        SqlCapture.start();
        List<OrderWithCustomer> rows;
        try {
            rows = qb.from(Order.class)
                    .join(Customer.class, (o, c) -> o.getCustomer() == c)
                    .fetch((o, c) -> c.getOrders())
                    .select((o, c) -> new OrderWithCustomer(o, c))
                    .toList();
        } finally {
            assertEquals(2, SqlCapture.stop().size(), "the main query and one query for the orders");
        }
        assertEquals(5, rows.size());
        for (OrderWithCustomer r : rows) {
            assertTrue(Hibernate.isInitialized(r.customer().getOrders()));
            assertEquals(r.customer().getId() == 1 ? 2 : 3, r.customer().getOrders().size());
        }
        // the same customers come from both selected entities (o.customer and c): their orders are read once
        SqlCapture.start();
        try {
            List<OrderWithCustomer> both = qb.from(Order.class)
                    .join(Customer.class, (o, c) -> o.getCustomer() == c)
                    .fetch((o, c) -> o.getCustomer().getOrders())
                    .fetch((o, c) -> c.getOrders())
                    .select((o, c) -> new OrderWithCustomer(o, c))
                    .toList();
            for (OrderWithCustomer r : both) assertEquals(r.customer().getId() == 1 ? 2 : 3, r.customer().getOrders().size());
        } finally {
            List<String> sql = SqlCapture.stop();
            assertEquals(2, sql.size(), "the main query and one owner query for both paths: " + sql);
        }
        // a to-one path of a selected joined entity is a fetch join on its alias, after the join of that entity
        ValueQuery<OrderWithCustomer> toOne = qb.from(Customer.class)
                .join(Order.class, (c, o) -> o.getCustomer() == c)
                .fetch((c, o) -> o.getCustomer())
                .select((c, o) -> new OrderWithCustomer(o, c));
        assertEquals("select e1, e0 from Customer e0 join Order e1 on e1.customer = e0 left join fetch e1.customer j1",
                toOne.toHql().hql());
        List<OrderWithCustomer> pairs = toOne.toList();
        assertEquals(5, pairs.size());
        for (OrderWithCustomer r : pairs) {
            assertTrue(Hibernate.isInitialized(r.order().getCustomer()));
            assertSame(r.customer(), r.order().getCustomer());
        }
    }

    @Test
    void valueOnlySelectWithFetchFails() {
        seedCollections(false);
        // the prices hold no entity: the fetch would do nothing, so it is a mistake (checked when the query runs)
        ValueQuery<Double> prices = qb.from(Order.class).fetch(o -> o.getCustomer()).select(o -> o.getPrice());
        var e = assertThrows(TranslationException.class, prices::toList);
        assertEquals("LQL-3075", e.code());
        assertTrue(e.getMessage().contains("Order.customer"), e.getMessage());
        assertEquals("LQL-3075", assertThrows(TranslationException.class, prices::toHql).code());
        assertEquals("LQL-3075", assertThrows(TranslationException.class, prices::first).code());
        assertEquals("LQL-3075", assertThrows(TranslationException.class, prices::toSet).code());
        assertEquals("LQL-3075", assertThrows(TranslationException.class, prices::toStream).code());
        // a selected entity that is not on the path is no target either
        var other = assertThrows(TranslationException.class, () -> qb.from(Item.class)
                .fetch(i -> i.getOrder()).select(i -> new ItemSelfOrderCustomer(i.getId(), i.getOrder().getCustomer())).toList());
        assertEquals("LQL-3075", other.code());
        // a path from the joined entity names the entity and the lambda parameter
        var joined = assertThrows(TranslationException.class, () -> qb.from(Order.class)
                .join(Customer.class, (o, c) -> o.getCustomer() == c)
                .fetch((o, c) -> c.getOrders())
                .select((o, c) -> new OrderView(o.getId(), o.getCustomer())).toList());
        assertEquals("LQL-3075", joined.code());
        assertTrue(joined.getMessage().contains(org.lambdaql.i18n.LqlMessage.FETCH_NO_TARGET.format("Customer.orders", 2)),
                joined.getMessage());
        assertTrue(org.lambdaql.i18n.LqlMessage.FETCH_NO_TARGET.format(java.util.Locale.ENGLISH, "Customer.orders", 2)
                .endsWith("Path: Customer.orders, from entity parameter 2 of the fetch lambda"));
    }

    @Test
    void valueOnlyDerivedTableWithFetchFails() {
        seedCollections(false);
        // the rows of a derived table hold values only, so a fetch on its inner query has no target (renderInner)
        DerivedQuery<Priced> derived = qb.from(qb.from(Order.class).fetch(o -> o.getCustomer())
                .select(o -> new Priced(o.getId(), o.getPrice())));
        assertEquals("LQL-3075", assertThrows(TranslationException.class, derived::toHql).code());
        assertEquals("LQL-3075", assertThrows(TranslationException.class, derived::toList).code());
    }

    /** An order id and its price. */
    record Priced(Long id, Double price) {
    }

    /** An item id and the customer of its order. */
    record ItemSelfOrderCustomer(Long id, Customer customer) {
    }

    @Test
    void groupByWithFetchFails() {
        seedCollections(false);
        // a group result holds no entity (D70): its own message tells to remove the fetch
        ValueQuery<Short> statuses = qb.from(Order.class).fetch(o -> o.getCustomer())
                .groupBy(o -> o.getStatus()).select(o -> o.getStatus());
        var e = assertThrows(TranslationException.class, statuses::toList);
        assertEquals("LQL-3076", e.code());
        assertTrue(e.getMessage().contains(org.lambdaql.i18n.LqlMessage.FETCH_ON_GROUPS.format("Order.customer")),
                e.getMessage());
        assertTrue(org.lambdaql.i18n.LqlMessage.FETCH_ON_GROUPS.format(java.util.Locale.ENGLISH, "Order.customer")
                .contains("Remove the fetch"));
        assertEquals("LQL-3076", assertThrows(TranslationException.class, statuses::toHql).code());
        assertEquals("LQL-3076", assertThrows(TranslationException.class, statuses::first).code());
        // also as a derived table
        assertEquals("LQL-3076", assertThrows(TranslationException.class,
                () -> qb.from(qb.from(Order.class).fetch(o -> o.getCustomer().getOrders())
                        .groupBy(o -> o.getCustomer().getId())
                        .select(o -> new CustomerTotal(o.getCustomer().getId(), org.lambdaql.Agg.sum(o.getPrice()))))
                        .toList()).code());
    }

    /** The total price of a customer's orders. */
    record CustomerTotal(Integer customerId, Double total) {
    }

    @Test
    void projectionFetchToSetOneAndKeyset() {
        seedCollections(false);
        // toSet() and one() read the collections like toList()
        var set = qb.from(Order.class).fetch(o -> o.getCustomer().getOrders())
                .select(o -> new OrderView(o.getId(), o.getCustomer())).toSet();
        assertEquals(5, set.size());
        for (OrderView v : set) assertTrue(Hibernate.isInitialized(v.customer().getOrders()));
        OrderView one = qb.from(Order.class).where(o -> o.getProduct().equals("p31"))
                .fetch(o -> o.getCustomer().getOrders())
                .select(o -> new OrderView(o.getId(), o.getCustomer())).one().orElseThrow();
        assertEquals(3, one.customer().getOrders().size());
        // keyset paging by the price and the id: after the second order, and before the fourth one
        List<Order> whole = qb.from(Order.class).orderBy(o -> asc(o.getPrice())).toList();
        Order second = whole.get(1);
        Order fourth = whole.get(3);
        List<OrderView> after = qb.from(Order.class).fetch(o -> o.getCustomer().getOrders())
                .orderBy(o -> asc(o.getPrice()))
                .select(o -> new OrderView(o.getId(), o.getCustomer()))
                .afterKeys(second.getPrice(), second.getId()).limit(2).toList();
        assertEquals(List.of(whole.get(2).getId(), whole.get(3).getId()), after.stream().map(OrderView::id).toList());
        for (OrderView v : after) assertEquals(3, v.customer().getOrders().size());
        List<OrderView> before = qb.from(Order.class).fetch(o -> o.getCustomer().getOrders())
                .orderBy(o -> asc(o.getPrice()))
                .select(o -> new OrderView(o.getId(), o.getCustomer()))
                .beforeKeys(fourth.getPrice(), fourth.getId()).toList();
        assertEquals(whole.subList(0, 3).stream().map(Order::getId).toList(), before.stream().map(OrderView::id).toList());
        for (OrderView v : before) assertTrue(Hibernate.isInitialized(v.customer().getOrders()));
        // first() before the place reads one row from the start of the order (its own query, not toList())
        SqlCapture.start();
        OrderView first;
        try {
            first = qb.from(Order.class).fetch(o -> o.getCustomer().getOrders())
                    .orderBy(o -> asc(o.getPrice()))
                    .select(o -> new OrderView(o.getId(), o.getCustomer()))
                    .beforeKeys(fourth.getPrice(), fourth.getId()).first().orElseThrow();
        } finally {
            assertEquals(2, SqlCapture.stop().size(), "the main query and one query for the orders");
        }
        assertEquals(whole.get(0).getId(), first.id());
        assertEquals(2, first.customer().getOrders().size());
    }

    @Test
    void projectionToOneFetchStream() {
        seedCollections(false);
        seedItems();
        // a to-one fetch only: the stream reads the rows through a cursor, inside a transaction
        EntityManager shared = SharedEntityManagerCreator.createSharedEntityManager(emf);
        QueryBuilder sharedQb = new QueryBuilder(shared);
        List<String> sql = new TransactionTemplate(txManager).execute(status -> {
            SqlCapture.start();
            try (Stream<ItemView> rows = sharedQb.from(Item.class)
                    .fetch(i -> i.getOrder().getCustomer())
                    .select(i -> new ItemView(i.getId(), i.getOrder()))
                    .toStream()) {
                List<ItemView> views = rows.toList();
                assertEquals(6, views.size(), "5 items with an order and the item without one");
                for (ItemView v : views) {
                    if (v.order() == null) continue;
                    assertTrue(Hibernate.isInitialized(v.order().getCustomer()));
                    assertTrue(shared.contains(v.order()));
                }
            }
            return SqlCapture.stop();
        });
        assertEquals(1, sql.size(), "one SQL statement: " + sql);
        seed(false);                    // removes the items, so other tests can delete the orders
    }

    @Test
    void projectionFetchPagingFirstAndStream() {
        seedCollections(false);
        ValueQuery<OrderView> page = qb.from(Order.class)
                .fetch(o -> o.getCustomer().getOrders())
                .orderBy(o -> desc(o.getPrice()))
                .limit(2)
                .select(o -> new OrderView(o.getId(), o.getCustomer()));
        List<OrderView> views = page.toList();
        assertEquals(2, views.size(), "limit counts rows, the collections add none");
        for (OrderView v : views) assertEquals(3, v.customer().getOrders().size());
        OrderView first = qb.from(Order.class).fetch(o -> o.getCustomer().getOrders())
                .orderBy(o -> asc(o.getPrice())).select(o -> new OrderView(o.getId(), o.getCustomer())).first().orElseThrow();
        assertEquals(2, first.customer().getOrders().size());
        // with a collection the stream goes through toList(), so no cursor stays open (D87 6.7)
        QueryBuilder shared = new QueryBuilder(SharedEntityManagerCreator.createSharedEntityManager(emf));
        try (Stream<OrderView> rows = shared.from(Order.class).fetch(o -> o.getCustomer().getOrders())
                .select(o -> new OrderView(o.getId(), o.getCustomer())).toStream()) {
            for (OrderView v : rows.toList()) assertTrue(Hibernate.isInitialized(v.customer().getOrders()));
        }
    }

    @Test
    void projectionFetchInSpringTransaction() {
        seedCollections(false);
        EntityManager shared = SharedEntityManagerCreator.createSharedEntityManager(emf);
        QueryBuilder sharedQb = new QueryBuilder(shared);
        new TransactionTemplate(txManager).executeWithoutResult(status -> {
            SqlCapture.start();
            List<OrderView> views = sharedQb.from(Order.class).fetch(o -> o.getCustomer().getOrders())
                    .select(o -> new OrderView(o.getId(), o.getCustomer())).toList();
            assertEquals(2, SqlCapture.stop().size());
            // the customers and their orders are in the persistence context of the transaction
            List<Customer> customers = views.stream().map(OrderView::customer).distinct().toList();
            for (Customer c : customers) assertTrue(Hibernate.isInitialized(c.getOrders()));
            assertManaged(shared, customers);
        });
        // a plain entity manager keeps them too
        EntityManager em = emf.createEntityManager();
        try {
            List<OrderView> views = new QueryBuilder(em).from(Order.class).fetch(o -> o.getCustomer().getOrders())
                    .select(o -> new OrderView(o.getId(), o.getCustomer())).toList();
            List<Customer> customers = views.stream().map(OrderView::customer).distinct().toList();
            for (Customer c : customers) assertTrue(Hibernate.isInitialized(c.getOrders()));
            assertManaged(em, customers);
        } finally {
            em.close();
        }
        // an entity manager that does not keep the rows: the main query runs again on a new one (safety net)
        try (PerCallEntityManager perCall = new PerCallEntityManager(emf)) {
            SqlCapture.start();
            List<OrderView> views = new QueryBuilder(perCall.entityManager()).from(Order.class)
                    .fetch(o -> o.getCustomer().getOrders())
                    .select(o -> new OrderView(o.getId(), o.getCustomer())).toList();
            List<String> sql = SqlCapture.stop();
            assertEquals(3, sql.size(), sql.toString());
            for (OrderView v : views) assertTrue(Hibernate.isInitialized(v.customer().getOrders()));
        }
    }

    /** Checks that the customers and their orders are in the persistence context of {@code em}. */
    private static void assertManaged(EntityManager em, List<Customer> customers) {
        for (Customer c : customers) {
            assertTrue(em.contains(c), "customer " + c.getName());
            for (Order o : c.getOrders()) assertTrue(em.contains(o), "order " + o.getProduct());
        }
    }

    /**
     * The entities of a query that opened its own entity manager are detached: the entity manager is closed, so no
     * persistence context holds them, and the collections are loaded. A new entity manager does not contain them, and
     * reading the collections needs no session.
     */
    private void assertDetached(List<Customer> customers) {
        EntityManager other = emf.createEntityManager();
        try {
            for (Customer c : customers) {
                assertFalse(other.contains(c), "customer " + c.getName());
                assertTrue(Hibernate.isInitialized(c.getOrders()), "orders of " + c.getName());
                for (Order o : c.getOrders()) assertFalse(other.contains(o), "order " + o.getProduct());
            }
        } finally {
            other.close();
        }
    }

    /** Minimal Spring context: the datasource chosen by application-test.yaml and the test entities. */
    @EnableAutoConfiguration
    @AutoConfigurationPackage(basePackages = "org.lambdaql.query")
    static class Context {
    }
}
