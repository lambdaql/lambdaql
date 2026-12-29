<a id="14-transactions-java"></a>
# 14. Transaction handles (Java)

[Java track](README.md) | [Manual home](../README.md) | Previous: [13. Spring Boot 3 and 4](../13-spring-boot-versions.md) | [Kotlin version of this page](../kotlin/14-transactions.md)

---

A transaction handle is a transaction that lambdaQL opens and closes. `qb.begin()` returns a handle (`TxQueryBuilder`), and all queries of the handle run in that transaction.
Without Spring, you can group several statements into one transaction. In a Spring application, it is a programmatic way to run a transaction, with the same role as `TransactionTemplate`.

| Means | Use | Section |
|---|---|---|
| `qb.begin()`, `qb.begin(TxOptions)` | Open a handle and call `commit()`, `rollback()` and `close()` yourself | [14.1](#141-opening-and-closing-a-handle) |
| `qb.transaction(...)`, `qb.runTransaction(...)` | Pass the work as a lambda expression, and lambdaQL handles commit, rollback and close | [14.2](#142-callbacks) |
| `TxOptions` | Isolation level and read-only | [14.3](#143-options) |

The transaction that a handle opens works in local mode or Spring mode, depending on the builder ([14.4](#144-local-mode-and-spring-mode)).

<a id="141-opening-and-closing-a-handle"></a>
## 14.1 Opening and closing a handle (`begin`)

<!-- region: LocalTransactionTest.java#tx-begin -->
```java
try (TxQueryBuilder tx = qb.begin()) {
    tx.update(Order.class).set(o -> o.setPrice(99)).where(o -> o.getStatus() == 1).execute();
    // the handle sees its own change before the commit
    List<Order> changed = tx.from(Order.class).where(o -> o.getPrice() == 99).toList();
    assertEquals(1, changed.size());
    // JPA calls in the same transaction
    tx.entityManager().persist(new Customer(7, "c7", null));
    tx.commit();
}
```

- A handle has the same query methods as `QueryBuilder` (`from`, `update`, `delete`, `insert`, `upsert`, `call`, `exec`, `with`). The common interface is `Queries`.
- A handle sees its own changes before the commit too.
- `entityManager()` returns the `EntityManager` of the handle's transaction. Use it for JPA calls that lambdaQL does not have (`persist` and others).
- If you close a handle without calling `commit()`, it is rolled back. Always open a handle with try-with-resources.

<!-- region: LocalTransactionTest.java#tx-rollback -->
```java
try (TxQueryBuilder tx = qb.begin()) {
    tx.delete(Order.class).where(o -> o.getStatus() == 2).execute();
    tx.rollback();                  // nothing is deleted
}
```

The `EntityManager` that `entityManager()` returns is valid only while the handle is active. Do not close this `EntityManager` yourself. Close the handle.
If you close it yourself, the connection goes back to the pool before lambdaQL restores the isolation level. In that case, whether the level is restored depends on the connection pool.

<a id="handle-states"></a>
### States of a handle

| State | Query methods | `commit()` | `rollback()` | `close()` |
|---|---|---|---|---|
| Active | Run | Commits -> ended | Rolls back -> ended | Rolls back, then releases the resources -> closed |
| Ended (committed or rolled back) | `LQL-4057` | `LQL-4057` | `LQL-4057` | Releases the resources -> closed |
| Closed | `LQL-4057` | `LQL-4057` | `LQL-4057` | Does nothing |

- If a commit fails, an exception is raised and the handle is in the ended state. A later `close()` only releases the resources.
- On a handle that has ended, `entityManager()` also gives `LQL-4057`.
- If you run a query object that was made while the handle was active after the handle has ended, `LQL-4057` is raised before any SQL is sent. This is the same in local mode and Spring mode.
- A `toStream()` stream opened while the handle is active is checked only when it is opened. Reading the stream after the transaction has ended is not supported. Read and close the stream inside the handle.

A handle has no `begin()`. Code that starts a transaction again in the same session does not compile.
If you need another separate transaction, open one more handle with `qb.begin()` ([14.5](#145-independent-transactions)).

Use one handle on only one thread at a time. Using it on several threads one after another is possible in local mode. Using it on several threads at the same time is not supported (not checked).

<a id="queries-interface"></a>
### The common interface `Queries`

`QueryBuilder` and the handle both implement `Queries`. You can pass a builder or a handle to a method that takes a `Queries` parameter.

<!-- region: QueriesTest.java#helper -->
```java
/** A helper written against the interface, not against a concrete builder. */
static long activeCount(Queries q) {
    return q.from(Order.class).where(o -> o.isActive()).count();
}
```

Example code: [`LocalTransactionTest.java`](https://github.com/lambdaql/lambdaql/blob/main/query/src/test/java/org/lambdaql/query/LocalTransactionTest.java) (`tx-begin`, `tx-rollback`), [`QueriesTest.java`](https://github.com/lambdaql/lambdaql/blob/main/query/src/test/java/org/lambdaql/query/QueriesTest.java) (`helper`).

<a id="142-callbacks"></a>
## 14.2 Callbacks (`transaction`, `runTransaction`)

If you pass the work as a lambda expression, lambdaQL opens a handle, and commits and closes it when the work ends. Use `transaction` for work with a result and `runTransaction` for work without a result.

<!-- region: TransactionCallbackTest.java#tx-callback -->
```java
int n = qb.transaction(tx ->
        tx.update(Order.class).set(o -> o.setPrice(99)).where(o -> o.getStatus() <= 2).execute());
```

<!-- region: TransactionCallbackTest.java#tx-run -->
```java
qb.runTransaction(tx -> tx.delete(Order.class).where(o -> o.getStatus() == 3).execute());
```

The rules are the same for both methods.

- If the work ends normally and the handle is active, it commits.
- If the work called `tx.commit()` or `tx.rollback()`, it does not commit again. A rollback inside the work is not an error.
- If the work throws an exception, it rolls back and throws the same exception again. An exception during the rollback is attached to the original exception as suppressed.
- The handle is always closed.

<!-- region: TransactionCallbackTest.java#tx-rollback-inside -->
```java
int n = qb.transaction(tx -> {
    int updated = tx.update(Order.class).set(o -> o.setPrice(99)).where(o -> o.getStatus() == 1).execute();
    tx.rollback();                  // the work decides: no commit, no exception
    return updated;
});
```

**Checked exceptions.** Java infers the type of the checked exception that the work throws from the lambda body.
If there is no checked exception, the caller needs no `try` or `throws`. If there is one, the caller gets that exception as it is.

<!-- region: TransactionCallbackTest.java#tx-checked -->
```java
try {
    qb.runTransaction(tx -> {
        tx.update(Order.class).set(o -> o.setPrice(99)).where(o -> o.getStatus() == 1).execute();
        throw failure;
    });
} catch (IOException e) {
    // the work failed: the update was rolled back, and the same exception comes out
    caught = e;
}
```

Example code: [`TransactionCallbackTest.java`](https://github.com/lambdaql/lambdaql/blob/main/query/src/test/java/org/lambdaql/query/TransactionCallbackTest.java) (`tx-callback`, `tx-run`, `tx-rollback-inside`, `tx-checked`).

<a id="143-options"></a>
## 14.3 Options (`TxOptions`)

`TxOptions` sets the isolation level and read-only. It is an object that cannot be changed, so each method returns a new object, and you can keep it in a constant and share it.

<!-- region: TxQueryBuilderStateTest.java#tx-options -->
```java
TxOptions base = TxOptions.of();
TxOptions options = base.isolation(Isolation.SERIALIZABLE).readOnly();
assertEquals(Isolation.SERIALIZABLE, options.isolationLevel());
assertTrue(options.isReadOnly());
// each method returns a new object; the first one is unchanged
assertNull(base.isolationLevel());
assertTrue(!base.isReadOnly());
```

Pass it to `begin(TxOptions)`, `transaction(TxOptions, ...)` and `runTransaction(TxOptions, ...)`. The forms without options are the same as `TxOptions.of()` (the default isolation level of the database, not read-only).

<!-- region: TransactionCallbackTest.java#tx-isolation -->
```java
int n = qb.transaction(TxOptions.of().isolation(Isolation.READ_COMMITTED),
        tx -> tx.update(Order.class).set(o -> o.setPrice(99)).where(o -> o.getStatus() == 1).execute());
```

<a id="isolation-level"></a>
### Isolation level

The values of `Isolation` are `READ_UNCOMMITTED`, `READ_COMMITTED`, `REPEATABLE_READ` and `SERIALIZABLE`.

- If the database or the transaction manager does not support a level, its error is passed on as it is. For example, Oracle supports only `READ_COMMITTED` and `SERIALIZABLE` (based on the Oracle documentation).
- Local mode sets the isolation level on the connection of the handle. When the handle is closed, it restores the previous level on the same connection and then returns the connection. The previous level comes back even if the connection pool does not restore it (measured on five databases).
- Spring mode passes the isolation level in the transaction definition. The transaction manager applies and restores it. `JpaTransactionManager` sets it on the connection and restores it when the transaction ends (measured with one physical connection).
- With JTA, the result depends on the settings of the transaction manager and the DataSource ([14.6](#146-jta)).

<a id="read-only"></a>
### Read-only

<!-- region: LocalTransactionTest.java#tx-read-only -->
```java
try (TxQueryBuilder tx = qb.begin(TxOptions.of().readOnly())) {
    List<Order> rows = tx.from(Order.class).orderBy(o -> asc(o.getPrice())).toList();
    assertEquals(3, rows.size());
    tx.commit();
}
```

- If you run `update`, `delete`, `insert` or `upsert` in a read-only transaction, `LQL-4058` is raised before any SQL is sent. This is the same in local mode and Spring mode (including JTA).
- Calls of procedures and DB functions (`call`, `exec`) are not checked, because lambdaQL cannot know what the call changes.
- In local mode, the entities that are read are read-only, and there is no flush, so changes to the entities are not saved.

Example code: [`TxQueryBuilderStateTest.java`](https://github.com/lambdaql/lambdaql/blob/main/query/src/test/java/org/lambdaql/query/TxQueryBuilderStateTest.java) (`tx-options`), [`TransactionCallbackTest.java`](https://github.com/lambdaql/lambdaql/blob/main/query/src/test/java/org/lambdaql/query/TransactionCallbackTest.java) (`tx-isolation`), [`LocalTransactionTest.java`](https://github.com/lambdaql/lambdaql/blob/main/query/src/test/java/org/lambdaql/query/LocalTransactionTest.java) (`tx-read-only`).

<a id="144-local-mode-and-spring-mode"></a>
## 14.4 Local mode and Spring mode

| | Local mode | Spring mode |
|---|---|---|
| Builders | `new QueryBuilder(emf)`, `new QueryBuilder(em)`, a `QueryBuilder` bean you define yourself that is not a `SpringQueryBuilder` | The `QueryBuilder` bean of the lambdaQL Spring Boot auto-configuration, and a `SpringQueryBuilder` you create yourself |
| Transaction | A local transaction of a new session | A Spring `REQUIRES_NEW` transaction (JPA, JTA). With open-in-view, it shares the persistence context of the request |
| Spring repositories and `@Transactional(REQUIRED)` methods joining it | Do not join | Join |
| Threads | Can be used on several threads one after another (coroutines, reactive) | Only on the thread that opened it (`LQL-4060`) |
| Virtual threads | Work | Not measured (Spring transactions themselves work on virtual threads, measured) |
| JTA persistence unit | `LQL-4059` | Works |
| Isolation level | Follows the database | Follows the settings of the transaction manager and the DataSource |

<a id="local-mode"></a>
### Local mode

`begin()` always opens a new session from the `EntityManagerFactory` of the builder (for `new QueryBuilder(em)`, the factory of `em`) and starts a local transaction.
The handle holds the session by reference, so it is not bound to a thread. The session keeps one connection until it is closed.

Even if the `em` of `new QueryBuilder(em)` has an open transaction, the handle does not join that transaction.

<a id="spring-mode"></a>
### Spring mode

The `QueryBuilder` bean of the lambdaQL Spring Boot auto-configuration is a `SpringQueryBuilder`. `begin()` of this bean starts a `REQUIRES_NEW` transaction with the `PlatformTransactionManager` of the application.
`qb` is the injected bean:

<!-- region: SpringTransactionTest.java#tx-spring -->
```java
try (TxQueryBuilder tx = qb.begin()) {
    tx.update(Member.class).set(m -> m.setGrade(9)).where(m -> m.getName().equals("Kim")).execute();
    // a Spring Data repository joins the transaction of the handle
    members.save(new Member("Yoon", true, 2, null));
    tx.commit();
}
```

- lambdaQL queries, Spring Data repositories and `@Transactional(REQUIRED)` methods inside the handle all join the transaction of the handle.
- If you call `qb.begin()` inside `@Transactional`, Spring suspends the outer transaction and resumes it when the handle ends. Changes committed in the handle stay even if the outer transaction is rolled back.
- The transaction manager is the only one in the context or the one marked `@Primary`. If no single one can be chosen, `begin()` raises `LQL-4062`.
- The transaction manager must manage the persistence unit of the builder. If it does not (`DataSourceTransactionManager`, a `JpaTransactionManager` of another persistence unit), `begin()` rolls back the transaction it started and raises `LQL-4064`.
  If there are two or more persistence units, give the transaction manager of that unit with `new SpringQueryBuilder(sharedEntityManager, PlatformTransactionManager)` ([12.8](12-spring-data-jpa.md#128-the-querybuilder-bean)).
- `transaction(...)` and `runTransaction(...)` also use `begin(TxOptions)`, so they run in the same Spring transaction.
- If code that joined the handle marks the transaction as rollback-only, Spring rolls back at the commit and throws `UnexpectedRollbackException` (measured). This is the same as with `TransactionTemplate`.

**A `QueryBuilder` bean you define yourself.** If you define a `QueryBuilder` bean yourself, the bean of the auto-configuration is not created. If your bean is `new QueryBuilder(sharedEntityManager)`, its queries join the current transaction, but `begin()` is in local mode.
To use Spring mode in a bean you define yourself, create a `SpringQueryBuilder`.

<!-- region: ManualJavaSpringTest.java#spring-query-builder -->
```java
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
```

**open-in-view.** If you call `qb.begin()` in an open-in-view request without a real transaction, Spring runs the transaction of the handle with the `EntityManager` of the request (measured).
The handle shares the persistence context of the request, and when the handle commits, entities changed earlier in the request are flushed too. This is the same behavior as Spring's `@Transactional(REQUIRES_NEW)`.

<a id="spring-mode-rules"></a>
### Rules of Spring mode

A Spring transaction is bound to a thread, so Spring mode handles have the following rules. They do not apply to local mode handles.

| Rule | If you break it |
|---|---|
| Use the handle only on the thread that opened it. The query methods, `entityManager()`, `commit()`, `rollback()`, `close()` and the run of query objects made with the handle are all checked | `LQL-4060`. `close()` on another thread cannot release the Spring resources bound to the thread that opened the handle, so it only raises the error, and the resources can remain |
| Use the handle only when its transaction is the current transaction of the thread. If another transaction started inside the handle (a handle opened later, `@Transactional(REQUIRES_NEW)`, `TransactionTemplate`) or a `NOT_SUPPORTED` scope is active, finish that first | `LQL-4063`. The query methods, the run of query objects, `entityManager()`, `commit()` and `rollback()` fail without changing anything. In code that joins the transaction of the handle (`REQUIRED`), you can use it |
| Close the handles of one thread in the reverse order of opening (try-with-resources) | If you call `close()` while a handle opened later is still open, the handles opened later are rolled back first, this handle is rolled back too, and then `LQL-4061` is raised. No Spring transaction resources remain on the thread |

The cleanup of `close()` is not blocked by the `LQL-4063` check. A transaction started with the Spring API inside a handle (`REQUIRES_NEW` of `PlatformTransactionManager.getTransaction(...)` and others) must be finished before you close the handle.
If you close the outer handle while the inner transaction is active, `close()` ends without an error, but the resources of the inner transaction are also released from the thread. After that, the commit of the inner transaction fails with `IllegalStateException`, and one connection does not go back to the pool (measured).
lambdaQL does not check this case, because whichever transaction it cleans up, the resources of the other one remain.

Example code: [`SpringTransactionTest.java`](https://github.com/lambdaql/lambdaql/blob/main/spring-data-jpa/src/test/java/org/lambdaql/spring/SpringTransactionTest.java) (`tx-spring`), [`ManualJavaSpringTest.java`](https://github.com/lambdaql/lambdaql/blob/main/spring-data-jpa/src/test/java/org/lambdaql/spring/ManualJavaSpringTest.java) (`spring-query-builder`).

<a id="145-independent-transactions"></a>
## 14.5 Cautions for independent transactions

A handle is a new transaction, separate from the caller's transaction. When you open a handle inside an outer transaction, check the following.

- **Self-deadlock.** If the handle changes a row that the outer transaction has locked, the handle waits for the outer transaction to end, and the outer transaction waits for the handle to end. Both stop until the lock wait timeout. The timeout follows the database default: 50 seconds on MySQL, and no limit on PostgreSQL and Oracle (based on the database documentation, not measured).
- **A condition without an index.** At the default isolation level of MySQL and MariaDB (REPEATABLE READ), an `UPDATE` whose condition is on a column without an index locks all rows it read and the gaps between them. If the outer transaction runs such an update, the handle also waits when it changes other rows or inserts new rows (measured: MariaDB 10.11, MySQL 8.4). If the update conditions of both transactions use the primary key, updates of different rows and inserts of new rows do not wait (measured).
- **Isolation.** A local mode handle does not read changes that the outer transaction has not committed (measured). Changes committed in the handle stay even if the outer transaction is rolled back.
- **Number of connections.** If you open a handle inside `@Transactional`, one thread uses 2 connections ([14.7](#147-virtual-threads-and-connections)).
- **open-in-view.** In Spring mode, in a request without a real transaction, the handle shares the persistence context of the request ([14.4](#spring-mode)).

<a id="146-jta"></a>
## 14.6 JTA

A Spring mode handle also works with `JtaTransactionManager`. The outer transaction is suspended by `REQUIRES_NEW` and resumed when the handle ends (measured with Spring Boot 4.1.2, Atomikos 6.0.1, MariaDB 10.11 XA).
The DML check of a read-only handle (`LQL-4058`) is also the same.

Local mode cannot be used on a JTA persistence unit. `begin()` fails with `LQL-4059`. In a Spring application, use the bean of the auto-configuration or `@Transactional`.

**Isolation level.** With JTA, lambdaQL does not set the isolation level on the connection. It only passes it in the transaction definition (measured).

| `JtaTransactionManager` setting | `begin(TxOptions)` with an isolation level |
|---|---|
| Default | `InvalidIsolationLevelException` is passed on as it is |
| Only `setAllowCustomIsolationLevels(true)` is set | Ignored without an exception |

To apply an isolation level, you need all three of the following (measured with Spring Boot 4, Atomikos 6.0.1, MariaDB XA). This result was measured in a setup outside the repository, and the tests of the repository do not reproduce it.

1. `JtaTransactionManager.setAllowCustomIsolationLevels(true)`.
2. Handling in the DataSource layer that sets the value of `TransactionSynchronizationManager.getCurrentTransactionIsolationLevel()` on the connection when a connection is obtained, and restores the original value when the connection is closed.
3. The Hibernate connection handling mode `DELAYED_ACQUISITION_AND_RELEASE_BEFORE_TRANSACTION_COMPLETION` (`hibernate.connection.handling_mode`).

In a setup with all three, the given isolation level applied only to the inner `REQUIRES_NEW` transaction, and the next transaction was back at the original level (measured).

**Connection handling mode.** On MariaDB XA, the connection handling mode of item 3 was needed regardless of handles. Without this setting, the second statement of a JTA transaction failed with `XAER_INVAL`, and JPA code that does not use lambdaQL failed in the same way (measured).

<a id="147-virtual-threads-and-connections"></a>
## 14.7 Virtual threads and the number of connections

A local mode handle works on virtual threads (measured).
A Spring transaction is bound to each virtual thread separately, so it also works on virtual threads (measured with `@Transactional` and `PlatformTransactionManager`). Opening a Spring mode handle on a virtual thread was not measured.

<!-- region: VirtualThreadTransactionTest.java#tx-virtual-threads -->
```java
// one handle per virtual thread: every handle holds one connection, so threads beyond the pool size wait
List<Callable<Void>> work = new ArrayList<>();
for (int i = 1; i <= THREADS; i++) {
    short number = (short) i;
    work.add(() -> {
        try (TxQueryBuilder tx = qb.begin()) {
            tx.update(Order.class).set(o -> o.setPrice(o.getPrice() + number))
                    .where(o -> o.getStatus() == number).execute();
            tx.commit();
        }
        return null;
    });
}
List<Future<Void>> done;
try (ExecutorService virtual = Executors.newVirtualThreadPerTaskExecutor()) {
    done = virtual.invokeAll(work);     // waits for every task
}
```

- A handle uses one connection until it is closed. Virtual threads greatly increase the number of concurrent tasks, so threads beyond the connection pool size wait for a connection.
- If you open a handle inside `@Transactional`, one thread uses 2 connections. If every thread holds its outer connection and waits for a handle connection, the pool runs out. So decide the pool size and the number of concurrent tasks together.
- Within the scope checked with JFR (`jdk.VirtualThreadPinned`) on JDK 21.0.7, there was no pinning caused by lambdaQL, the JDBC drivers or HikariCP (measured on H2, MariaDB, PostgreSQL. Oracle and MySQL were not measured).

Example code: [`VirtualThreadTransactionTest.java`](https://github.com/lambdaql/lambdaql/blob/main/query/src/test/java/org/lambdaql/query/VirtualThreadTransactionTest.java) (`tx-virtual-threads`).

<a id="148-webflux"></a>
## 14.8 WebFlux

A reactive stream can run on a different thread for each request, so use a local mode handle. Open the handle on subscription, and close it when the stream completes, is cancelled or fails.

<!-- region: ReactiveStreamTest.java#tx-flux -->
```java
// the handle is opened per subscriber and closed when the flux completes, is cancelled or fails
Flux<Double> prices = Flux.using(() -> qb.begin(TxOptions.of().readOnly()),
                tx -> Flux.fromStream(tx.from(Order.class).orderBy(o -> asc(o.getPrice()))
                        .select(o -> o.getPrice()).fetchSize(500).toStream()),
                TxQueryBuilder::close)
        .subscribeOn(Schedulers.boundedElastic());      // the handle may move between threads (local mode)
```

- `qb` in the example above is `new QueryBuilder(emf)`. A Spring mode handle must be closed on the thread that opened it, so it does not fit this form.
- In a `@Transactional` method that returns a `Flux`, the transaction ends when the method returns. If you consume the `Flux` after that, the cursor is already closed (based on Spring behavior, not measured).

Example code: [`ReactiveStreamTest.java`](https://github.com/lambdaql/lambdaql/blob/main/query/src/test/java/org/lambdaql/query/ReactiveStreamTest.java) (`tx-flux`).

<a id="149-errors"></a>
## 14.9 Errors

All of them are `IllegalStateException`. The messages are in [11. Errors and languages](../11-errors-and-languages.md#error-codes).

| Code | Case |
|---|---|
| `LQL-4057` | Using a handle that has ended or is closed, or running a query object after the handle has ended |
| `LQL-4058` | `update`, `delete`, `insert` or `upsert` in a read-only transaction (before any SQL is sent) |
| `LQL-4059` | Local mode `begin()` on a JTA persistence unit |
| `LQL-4060` | Using a Spring mode handle on another thread |
| `LQL-4061` | Closing Spring mode handles in an order that is not the reverse of opening (after rolling back the handles opened later and this handle) |
| `LQL-4062` | No single Spring transaction manager can be chosen |
| `LQL-4063` | The transaction of a Spring mode handle is not the current transaction of the thread |
| `LQL-4064` | The transaction manager of Spring mode does not manage the persistence unit of the builder (after rolling back the transaction it started) |

For an isolation level that the database or the transaction manager rejects, its exception is passed on as it is.

---

[Java track](README.md) | Previous: [13. Spring Boot 3 and 4](../13-spring-boot-versions.md) | [Kotlin version of this page](../kotlin/14-transactions.md)
