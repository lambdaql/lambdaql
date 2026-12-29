<a id="14-transactions-kotlin"></a>
# 14. Transaction handles (Kotlin)

[Kotlin track](README.md) | [Manual home](../README.md) | Previous: [13. Spring Boot 3 and 4](../13-spring-boot-versions.md) | [Java version of this page](../java/14-transactions.md)

---

A transaction handle is a transaction that lambdaQL opens and closes. `qb.begin()` returns a handle (`TxQueryBuilder`), and all queries of the handle run in that transaction.
You can group several statements into one transaction even without Spring, and a local mode handle stays valid when a coroutine resumes on another thread.

In Kotlin, `qb.begin().use { tx -> ... }` is the basic form. `use` is an inline function, so you can call suspend functions inside the block.

| Means | Use | Section |
|---|---|---|
| `qb.begin().use { tx -> ... }` | Opens a handle and closes it when the block ends | [14.1](#141-opening-and-closing-a-handle) |
| `qb.transaction<R, E> { ... }`, `qb.runTransaction<E> { ... }` | You pass the work as a lambda, and lambdaQL does the commit, the rollback and the close. Type arguments are needed | [14.2](#142-callbacks) |
| `TxOptions` | Isolation level and read-only | [14.3](#143-options) |

The transaction that a handle opens works in local mode or Spring mode, depending on the builder ([14.4](#144-local-mode-and-spring-mode)).

<a id="141-opening-and-closing-a-handle"></a>
## 14.1 Opening and closing a handle (`begin().use`)

<!-- region: KotlinTransactionTest.kt#tx-use-basic -->
```kotlin
qb.begin().use { tx ->
    tx.update(Order::class.java).set { it.price = 99.0 }.where { it.price == 10.0 }.execute()
    // JPA calls in the same transaction
    tx.entityManager().persist(Customer(7, "c7", null))
    tx.commit()
}
```

- A handle has the same query methods as `QueryBuilder` (`from`, `update`, `delete`, `insert`, `upsert`, `call`, `exec`, `with`). The common interface is `Queries`.
- `entityManager()` returns the `EntityManager` of the handle's transaction. Use it for JPA calls that lambdaQL does not have (`persist` and so on).
- `use` closes the handle when the block ends. If the handle is closed without a call to `commit()`, it rolls back. This is the same when an exception or a coroutine cancellation leaves the block.

<!-- region: KotlinTransactionTest.kt#tx-use-close -->
```kotlin
qb.begin().use { tx ->
    tx.delete(Order::class.java).where { it.price > 30.0 }.execute()
}   // closed without commit(): rolled back, nothing is deleted
```

The `EntityManager` that `entityManager()` returns is valid only while the handle is active. Do not close this `EntityManager` yourself. Close the handle.
If you close it yourself, the connection goes back to the pool before lambdaQL restores the isolation level. In this case, whether the level is restored depends on the behavior of the connection pool.

<a id="handle-states"></a>
### States of a handle

| State | Query methods | `commit()` | `rollback()` | `close()` |
|---|---|---|---|---|
| Active | Run | Commits -> completed | Rolls back -> completed | Rolls back and releases resources -> closed |
| Completed (commit or rollback) | `LQL-4057` | `LQL-4057` | `LQL-4057` | Releases resources -> closed |
| Closed | `LQL-4057` | `LQL-4057` | `LQL-4057` | Does nothing |

- If the commit fails, an exception is thrown and the handle becomes completed. A later `close()` only releases resources.
- On a completed handle, `entityManager()` is also `LQL-4057`.
- A query object made while the handle was active also gives `LQL-4057` before SQL is sent, if you run it after the handle ended. Local mode and Spring mode are the same.
- A `toStream()` stream opened while the handle was active is checked only when it is opened. Reading the stream after the transaction ended is not supported. Read and close the stream inside the handle.

A handle has no `begin()`. Code that starts a transaction again on the same session does not compile.
If you need another separate transaction, open one more handle with `qb.begin()` ([14.5](#145-independent-transactions)).

Use one handle from only one thread or one coroutine at a time. Using it from one after another is possible in local mode. Using it at the same time is not supported (not checked).

<a id="queries-interface"></a>
### The common interface `Queries`

`QueryBuilder` and the handle both implement `Queries`. You can pass a builder or a handle to a function whose parameter is `Queries`.

<!-- region: KotlinTransactionTest.kt#tx-queries -->
```kotlin
/** A helper written against Queries: it takes the builder and a handle. */
private fun activeCount(q: Queries): Long = q.from(Order::class.java).where { it.isActive }.count()
```

Example code: [`KotlinTransactionTest.kt`](https://github.com/lambdaql/lambdaql/blob/main/query/src/test/kotlin/org/lambdaql/query/KotlinTransactionTest.kt) (`tx-use-basic`, `tx-use-close`, `tx-queries`).

<a id="142-callbacks"></a>
## 14.2 Callbacks (`transaction`, `runTransaction`)

`transaction` and `runTransaction` are Java methods that take the exception type `E` thrown by the work as a type argument. Kotlin cannot infer `E`, so you must write the type arguments yourself.

<!-- region: KotlinTransactionTest.kt#tx-typed -->
```kotlin
// Kotlin cannot infer the exception type E of the Java callback: write the type arguments
val moved = qb.transaction<Int, RuntimeException> { tx ->
    tx.update(Order::class.java).set { it.price = it.price + 1.0 }.where { it.isActive }.execute()
}
qb.runTransaction<RuntimeException> { tx ->
    tx.delete(Order::class.java).where { it.price > 55.0 }.execute()
}
```

The rules of the two methods are the same.

- If the work ends normally and the handle is active, it commits.
- If you called `tx.commit()` or `tx.rollback()` inside the work, it does not commit again. A rollback inside the work is not an error.
- If the work throws an exception, it rolls back and throws the same exception again. An exception during the rollback is added to the original exception as suppressed.
- The handle is always closed.

The work is a Java functional interface, so it is not inlined, and you cannot call suspend functions inside it. In coroutines, use `begin().use { }`.

Example code: [`KotlinTransactionTest.kt`](https://github.com/lambdaql/lambdaql/blob/main/query/src/test/kotlin/org/lambdaql/query/KotlinTransactionTest.kt) (`tx-typed`).

<a id="143-options"></a>
## 14.3 Options (`TxOptions`)

`TxOptions` sets the isolation level and read-only. It is an immutable object, so each method returns a new object, and you can keep it in a constant and share it.
The forms without options are the same as `TxOptions.of()` (the default isolation level of the database, not read-only).

<!-- region: KotlinTransactionTest.kt#tx-read-only -->
```kotlin
qb.begin(TxOptions.of().isolation(Isolation.READ_COMMITTED).readOnly()).use { tx ->
    assertEquals(3, tx.from(Order::class.java).where { it.isActive }.toList().size)
    // UPDATE, DELETE, INSERT and upsert fail before any SQL is sent (LQL-4058)
    assertThrows(IllegalStateException::class.java) { tx.delete(Order::class.java).all().execute() }
    tx.commit()
}
```

<a id="isolation-level"></a>
### Isolation level

The values of `Isolation` are `READ_UNCOMMITTED`, `READ_COMMITTED`, `REPEATABLE_READ` and `SERIALIZABLE`.

- If the database or the transaction manager does not support the level, its error is passed on as it is. For example, Oracle supports only `READ_COMMITTED` and `SERIALIZABLE` (based on the Oracle documentation).
- Local mode sets the isolation level on the connection of the handle. When the handle is closed, it restores the earlier level on the same connection and then returns the connection. The earlier level comes back even if the connection pool does not restore it (measured on five databases).
- Spring mode passes the isolation level in the transaction definition. The transaction manager applies and restores it. `JpaTransactionManager` sets it on the connection and restores it when the transaction ends (measured with one physical connection).
- With JTA, the result depends on the settings of the transaction manager and the DataSource ([14.6](#146-jta)).

<a id="read-only"></a>
### Read-only

- If you run `update`, `delete`, `insert` or `upsert` in a read-only transaction, `LQL-4058` is thrown before SQL is sent. This is the same in local mode and Spring mode (including JTA).
- Procedure and DB function calls (`call`, `exec`) are not checked, because lambdaQL cannot know what the call changes.
- Entities read in local mode are read-only, and there is no flush, so changes to the entities are not saved.

Example code: [`KotlinTransactionTest.kt`](https://github.com/lambdaql/lambdaql/blob/main/query/src/test/kotlin/org/lambdaql/query/KotlinTransactionTest.kt) (`tx-read-only`).

<a id="144-local-mode-and-spring-mode"></a>
## 14.4 Local mode and Spring mode

| | Local mode | Spring mode |
|---|---|---|
| Builders | `QueryBuilder(emf)`, `QueryBuilder(em)`, a `QueryBuilder` bean of your own that is not a `SpringQueryBuilder` | The `QueryBuilder` bean of the lambdaQL Spring Boot auto-configuration, and a `SpringQueryBuilder` that you make yourself |
| Transaction | A local transaction of a new session | A Spring `REQUIRES_NEW` transaction (JPA, JTA). With open-in-view, it shares the persistence context of the request |
| Spring repositories and `@Transactional(REQUIRED)` functions | Do not join | Join |
| A coroutine that changes threads | Stays valid | Not supported (use from another thread is `LQL-4060`). Use the recipes in [14.8](#148-coroutines) |
| Virtual threads | Works | Not measured (Spring transactions themselves work on virtual threads, measured) |
| JTA persistence unit | `LQL-4059` | Works |
| Isolation level | Follows the database | Follows the settings of the transaction manager and the DataSource |

<a id="local-mode"></a>
### Local mode

`begin()` always opens a new session from the `EntityManagerFactory` of the builder (for `QueryBuilder(em)`, the factory of `em`) and starts a local transaction.
The handle holds the session by reference, so it is not bound to a thread. The session keeps one connection until it is closed.

Even if the `em` of `QueryBuilder(em)` has an open transaction, the handle does not join that transaction.

<a id="spring-mode"></a>
### Spring mode

The `QueryBuilder` bean of the lambdaQL Spring Boot auto-configuration is a `SpringQueryBuilder`. `begin()` of this bean starts a `REQUIRES_NEW` transaction with the `PlatformTransactionManager` of the application.

<!-- region: ManualKotlinBeansTest.kt#tx-spring -->
```kotlin
qb.begin().use { tx ->
    tx.update(Member::class.java).set { it.grade = 9 }.where { it.name == "Kim" }.execute()
    // a Spring Data repository joins the transaction of the handle
    repository.save(Member("Yoon", true, 2, null))
    tx.commit()
}
```

- The lambdaQL queries, Spring Data repositories and `@Transactional(REQUIRED)` functions inside the handle all join the transaction of the handle.
- If you call `qb.begin()` inside `@Transactional`, Spring suspends the outer transaction and resumes it when the handle ends. Even if the outer transaction rolls back, the changes committed in the handle stay.
- The transaction manager is the only one in the context, or the `@Primary` one. If it cannot be narrowed to one, `begin()` throws `LQL-4062`.
- The transaction manager must manage the persistence unit of the builder. If it does not (a `DataSourceTransactionManager`, or a `JpaTransactionManager` of another persistence unit), `begin()` rolls back the transaction it started and throws `LQL-4064`.
  If there are two or more persistence units, give the transaction manager of the unit with `SpringQueryBuilder(shared EntityManager, PlatformTransactionManager)` ([12.8](12-spring-data-jpa.md#128-the-querybuilder-bean)).
- `transaction(...)` and `runTransaction(...)` run in the same kind of Spring transaction.
- If code that joined the handle marks the transaction as rollback-only, Spring rolls back at commit and throws `UnexpectedRollbackException` (measured). This is the same as with `TransactionTemplate`.

**A `QueryBuilder` bean of your own.** If you define a `QueryBuilder` bean yourself, the bean of the auto-configuration is not made. If your bean is `QueryBuilder(shared EntityManager)`, its queries join the current transaction, but `begin()` is in local mode.
To use Spring mode with your own bean, make a `SpringQueryBuilder`. The `qb` in the example above is the `queryBuilder` bean (`SpringQueryBuilder`) in `KtLambdaQlConfig` of [12.5](12-spring-data-jpa.md#sort-policy-with-spring).

**open-in-view.** If you call `qb.begin()` in an open-in-view request with no actual transaction, Spring runs the transaction of the handle with the `EntityManager` of the request (measured).
The handle shares the persistence context of the request, and when the handle commits, entities that the request changed earlier are flushed too. This is the same behavior as Spring's `@Transactional(REQUIRES_NEW)`.

<a id="spring-mode-rules"></a>
### Rules of Spring mode

A Spring transaction is bound to a thread, so a Spring mode handle has the following rules. They do not apply to a local mode handle.

| Rule | If you break it |
|---|---|
| Use the handle only on the thread that opened it. The query methods, `entityManager()`, `commit()`, `rollback()`, `close()` and running a query object made with the handle are all checked | `LQL-4060`. `close()` on another thread cannot release the Spring resources bound to the thread that opened the handle, so it only throws the error, and the resources can remain |
| Use the handle only while its transaction is the current transaction of the thread. If another transaction started inside the handle (a handle opened later, `@Transactional(REQUIRES_NEW)`, `TransactionTemplate`) or a `NOT_SUPPORTED` scope is active, end that one first | `LQL-4063`. The query methods, running a query object, `entityManager()`, `commit()` and `rollback()` fail without changing anything. You can use the handle in code that joins its transaction (`REQUIRED`) |
| Close the handles of one thread in the reverse of the order in which you opened them (`use`) | If you call `close()` while a handle opened later is still open, the handles opened later are rolled back first, then this handle is rolled back too, and `LQL-4061` is thrown. No Spring transaction resources remain on the thread |

The cleanup of `close()` is not blocked by the `LQL-4063` check. A transaction that you started inside the handle with the Spring API (such as `REQUIRES_NEW` with `PlatformTransactionManager.getTransaction(...)`) must end before you close the handle.
If you close the outer handle while the inner transaction is active, `close()` ends without an error, but the resources of the inner transaction are also released from the thread. After that, the commit of the inner transaction fails with `IllegalStateException`, and one connection does not go back to the pool (measured).
lambdaQL does not check this case. The reason is that whichever transaction it cleans up, the resources of the other one remain.

Example code: [`ManualKotlinBeansTest.kt`](https://github.com/lambdaql/lambdaql/blob/main/spring-data-jpa/src/test/kotlin/org/lambdaql/spring/ManualKotlinBeansTest.kt) (`tx-spring`, `beans`).

<a id="145-independent-transactions"></a>
## 14.5 Cautions for independent transactions

A handle is a new transaction, separate from the transaction of the caller. When you open a handle inside an outer transaction, check the following.

- **Self-deadlock.** If the handle updates a row that the outer transaction has locked, the handle waits for the outer transaction to end, and the outer transaction waits for the handle to end. Both stop until the lock wait timeout. The timeout follows the default of the database: 50 seconds on MySQL, and no limit on PostgreSQL and Oracle (based on the database documentation, not measured).
- **Conditions without an index.** In the default isolation level of MySQL and MariaDB (REPEATABLE READ), an `UPDATE` with a condition on a column that has no index locks all the rows it read and the gaps between them. If the outer transaction does such an update, the handle also waits when it updates other rows or inserts new rows (measured: MariaDB 10.11, MySQL 8.4). If the update conditions of both transactions use the primary key, updates of different rows and inserts of new rows do not wait (measured).
- **Isolation.** A local mode handle does not read changes that the outer transaction has not committed (measured). Changes committed in the handle stay even if the outer transaction rolls back.
- **Number of connections.** If you open a handle inside `@Transactional`, one thread uses 2 connections ([14.7](#147-virtual-threads-and-connections)).
- **open-in-view.** In Spring mode, in a request with no actual transaction, the handle shares the persistence context of the request ([14.4](#spring-mode)).

<a id="146-jta"></a>
## 14.6 JTA

A Spring mode handle also works with `JtaTransactionManager`. The outer transaction is suspended by `REQUIRES_NEW` and resumed when the handle ends (measured with Spring Boot 4.1.2, Atomikos 6.0.1, MariaDB 10.11 XA).
The DML check of a read-only handle (`LQL-4058`) is the same.

Local mode cannot be used with a JTA persistence unit. `begin()` fails with `LQL-4059`. In a Spring application, use the bean of the auto-configuration or `@Transactional`.

**Isolation level.** With JTA, lambdaQL does not set the isolation level on the connection. It only passes it in the transaction definition (measured).

| `JtaTransactionManager` setting | `begin(TxOptions)` with an isolation level |
|---|---|
| Default | Passes on `InvalidIsolationLevelException` as it is |
| Only `setAllowCustomIsolationLevels(true)` | Ignored without an exception |

To apply the isolation level, you need all three of the following (measured with Spring Boot 4, Atomikos 6.0.1, MariaDB XA). This result was measured in a setup outside the repository, and the tests of the repository do not reproduce it.

1. `JtaTransactionManager.setAllowCustomIsolationLevels(true)`.
2. Code in the DataSource layer that sets the value of `TransactionSynchronizationManager.getCurrentTransactionIsolationLevel()` on the connection when it is taken, and restores the original value when the connection is closed.
3. The Hibernate connection handling mode `DELAYED_ACQUISITION_AND_RELEASE_BEFORE_TRANSACTION_COMPLETION` (`hibernate.connection.handling_mode`).

In a setup with all three, the given isolation level applied only to the inner `REQUIRES_NEW` transaction, and the next transaction was back at the original level (measured).

**Connection handling mode.** On MariaDB XA, the connection handling mode of item 3 was needed regardless of handles. Without this setting, the second statement of a JTA transaction failed with `XAER_INVAL`, and JPA code that does not use lambdaQL failed in the same way (measured).

<a id="147-virtual-threads-and-connections"></a>
## 14.7 Virtual threads and the number of connections

A local mode handle works on virtual threads (measured). The example in [14.8](#148-coroutines) runs coroutines on a virtual thread dispatcher.
A Spring transaction is bound to each virtual thread separately, so it also works on virtual threads (measured with `@Transactional` and `PlatformTransactionManager`). Opening a Spring mode handle on a virtual thread was not measured.

- A handle uses one connection until it is closed. Virtual threads greatly increase the number of tasks at the same time, so the threads beyond the size of the connection pool wait for a connection.
- If you open a handle inside `@Transactional`, one thread uses 2 connections. If all threads hold an outer connection and wait for a handle connection, the pool runs out, so decide the pool size and the number of tasks at the same time together.
- Within what was checked with JFR (`jdk.VirtualThreadPinned`) on JDK 21.0.7, there was no pinning from lambdaQL, the JDBC driver or HikariCP (measured on H2, MariaDB and PostgreSQL. Oracle and MySQL not measured).

<a id="148-coroutines"></a>
## 14.8 Coroutines

A coroutine can resume on another thread after a suspension point. A Spring transaction is bound to a thread, so how you use it depends on the kind of transaction.

| Way | Suspend calls inside the transaction | Spring repositories join |
|---|---|---|
| A local mode handle (`QueryBuilder(emf).begin().use { }`) | Yes (stays valid when resumed on another thread) | No |
| Spring way 1: call a blocking `@Transactional` function (not suspend) from a coroutine | No | Yes |
| Spring way 2: a dispatcher fixed to one virtual thread per transaction | Yes (resumes on the same thread) | Yes |

<a id="coroutines-local-mode"></a>
### A local mode handle

<!-- region: KotlinTransactionTest.kt#tx-use -->
```kotlin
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
```

- You can call suspend functions such as `delay` inside the block, and the handle uses the same session even when it resumes on another thread.
- If the coroutine is cancelled or `withTimeout` ends with a timeout, the exception passes through `use` and closes the handle, so it rolls back (measured).

<a id="coroutines-spring-blocking"></a>
### Spring way 1: a blocking function

Keep the transaction inside a `@Transactional` function that is not suspend. The coroutine only calls that function.

<!-- region: KotlinTransactionTest.kt#tx-spring-service -->
```kotlin
@Transactional
open fun raiseActive(delta: Double): Int =
    qb.update(Order::class.java).set { it.price = it.price + delta }.where { it.isActive }.execute()
```

<!-- region: KotlinTransactionTest.kt#tx-spring-blocking -->
```kotlin
// pattern 1: the transaction is in a blocking function (@Transactional, not suspend); the coroutine only calls it
Executors.newVirtualThreadPerTaskExecutor().asCoroutineDispatcher().use { virtual ->
    runBlocking {
        withContext(virtual) { priceService.raiseActive(5.0) }
    }
}
```

The whole function runs on one thread, so you cannot call suspend functions inside the transaction.
The combination of a suspend function with `@Transactional` and `JpaTransactionManager` was not checked (not measured).

<a id="coroutines-spring-single-thread"></a>
### Spring way 2: one thread per transaction

Make a dispatcher with one virtual thread for each transaction, and start and end the transaction on that dispatcher. The coroutine always resumes on the same thread, so you can call suspend functions inside the transaction.

<!-- region: KotlinTransactionTest.kt#tx-spring-pattern2 -->
```kotlin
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
```

- `springQb` is a builder made with the Spring shared `EntityManager`. It joins the Spring transaction of the same thread.
- If the work throws an exception or the coroutine is cancelled, it rolls back (measured). `NonCancellable` is used so that the rollback also runs in a cancelled coroutine.
- Opening a Spring mode handle (`qb.begin().use { }`) inside the same dispatcher was not measured.

Example code: [`KotlinTransactionTest.kt`](https://github.com/lambdaql/lambdaql/blob/main/query/src/test/kotlin/org/lambdaql/query/KotlinTransactionTest.kt) (`tx-use`, `tx-spring-service`, `tx-spring-blocking`, `tx-spring-pattern2`).

<a id="149-errors"></a>
## 14.9 Errors

All of them are `IllegalStateException`. The messages are in [11. Errors and languages](../11-errors-and-languages.md#error-codes).

| Code | Case |
|---|---|
| `LQL-4057` | Using a completed or closed handle, or running a query object after the handle ended |
| `LQL-4058` | `update`, `delete`, `insert` or `upsert` in a read-only transaction (before SQL is sent) |
| `LQL-4059` | Local mode `begin()` on a JTA persistence unit |
| `LQL-4060` | Using a Spring mode handle on another thread |
| `LQL-4061` | Closing Spring mode handles in an order that is not the reverse order (after the handles opened later and this handle are rolled back) |
| `LQL-4062` | The Spring transaction manager cannot be narrowed to one |
| `LQL-4063` | The transaction of a Spring mode handle is not the current transaction of the thread |
| `LQL-4064` | The transaction manager of Spring mode does not manage the persistence unit of the builder (after the started transaction is rolled back) |

If the database or the transaction manager rejects the isolation level, its exception is passed on as it is.

---

[Kotlin track](README.md) | Previous: [13. Spring Boot 3 and 4](../13-spring-boot-versions.md) | [Java version of this page](../java/14-transactions.md)
