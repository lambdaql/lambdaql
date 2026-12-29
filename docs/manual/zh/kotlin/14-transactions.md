<a id="14-transactions-kotlin"></a>
# 14. 事务句柄（Kotlin）

[Kotlin 路线](README.md) | [手册首页](../README.md) | 上一章：[13. Spring Boot 3 与 4](../13-spring-boot-versions.md) | [本页的 Java 版本](../java/14-transactions.md)

---

事务句柄是由 lambdaQL 打开和关闭的事务。`qb.begin()` 返回句柄（`TxQueryBuilder`），句柄的所有查询都在该事务中执行。
不使用 Spring 也可以把多条语句放在一个事务中，并且本地模式的句柄在协程于其他线程恢复时仍然有效。

在 Kotlin 中，`qb.begin().use { tx -> ... }` 是基本形式。`use` 是 inline 函数，因此可以在代码块中调用 suspend 函数。

| 方式 | 用途 | 小节 |
|---|---|---|
| `qb.begin().use { tx -> ... }` | 打开句柄，代码块结束时关闭 | [14.1](#141-opening-and-closing-a-handle) |
| `qb.transaction<R, E> { ... }`、`qb.runTransaction<E> { ... }` | 以 Lambda 表达式传入任务，由 lambdaQL 处理提交、回滚和关闭。需要类型参数 | [14.2](#142-callbacks) |
| `TxOptions` | 隔离级别和只读 | [14.3](#143-options) |

句柄打开的事务根据构建器的不同，以本地模式或 Spring 模式工作（[14.4](#144-local-mode-and-spring-mode)）。

<a id="141-opening-and-closing-a-handle"></a>
## 14.1 打开和关闭句柄（`begin().use`）

<!-- region: KotlinTransactionTest.kt#tx-use-basic -->
```kotlin
qb.begin().use { tx ->
    tx.update(Order::class.java).set { it.price = 99.0 }.where { it.price == 10.0 }.execute()
    // JPA calls in the same transaction
    tx.entityManager().persist(Customer(7, "c7", null))
    tx.commit()
}
```

- 句柄具有与 `QueryBuilder` 相同的查询方法（`from`、`update`、`delete`、`insert`、`upsert`、`call`、`exec`、`with`）。公共接口是 `Queries`。
- `entityManager()` 返回句柄事务的 `EntityManager`。用于 lambdaQL 没有提供的 JPA 调用（`persist` 等）。
- `use` 在代码块结束时关闭句柄。没有调用 `commit()` 就关闭时会回滚。因异常或协程取消而离开代码块时也一样。

<!-- region: KotlinTransactionTest.kt#tx-use-close -->
```kotlin
qb.begin().use { tx ->
    tx.delete(Order::class.java).where { it.price > 30.0 }.execute()
}   // closed without commit(): rolled back, nothing is deleted
```

`entityManager()` 返回的 `EntityManager` 只在句柄进行中有效。不要直接关闭这个 `EntityManager`，而要关闭句柄。
如果直接关闭，数据库连接会在 lambdaQL 恢复隔离级别之前返回连接池。此时能否恢复取决于连接池的行为。

<a id="handle-states"></a>
### 句柄的状态

| 状态 | 查询方法 | `commit()` | `rollback()` | `close()` |
|---|---|---|---|---|
| 进行中 | 执行 | 提交 -> 已结束 | 回滚 -> 已结束 | 回滚后清理资源 -> 已关闭 |
| 已结束（提交或回滚） | `LQL-4057` | `LQL-4057` | `LQL-4057` | 清理资源 -> 已关闭 |
| 已关闭 | `LQL-4057` | `LQL-4057` | `LQL-4057` | 什么都不做 |

- 提交失败时会抛出异常，句柄变为已结束状态。之后的 `close()` 只清理资源。
- 在已结束的句柄上，`entityManager()` 也是 `LQL-4057`。
- 句柄进行中创建的查询对象，如果在句柄结束后执行，也会在发送 SQL 之前发生 `LQL-4057`。本地模式和 Spring 模式相同。
- 句柄进行中打开的 `toStream()` 流只在打开时检查。不支持在事务结束后读取流。必须在句柄内读取并关闭流。

句柄没有 `begin()`。在同一个会话中重新启动事务的代码无法编译。
还需要另外的事务时，请用 `qb.begin()` 再打开一个句柄（[14.5](#145-independent-transactions)）。

一个句柄同一时间只能在一个线程或一个协程中使用。在本地模式下可以依次使用，不支持并发使用（不做检查）。

<a id="queries-interface"></a>
### 公共接口 `Queries`

`QueryBuilder` 和句柄都实现 `Queries`。对于以 `Queries` 为参数的函数，构建器和句柄都可以传入。

<!-- region: KotlinTransactionTest.kt#tx-queries -->
```kotlin
/** A helper written against Queries: it takes the builder and a handle. */
private fun activeCount(q: Queries): Long = q.from(Order::class.java).where { it.isActive }.count()
```

示例代码：[`KotlinTransactionTest.kt`](https://github.com/lambdaql/lambdaql/blob/main/query/src/test/kotlin/org/lambdaql/query/KotlinTransactionTest.kt)（`tx-use-basic`、`tx-use-close`、`tx-queries`）。

<a id="142-callbacks"></a>
## 14.2 回调（`transaction`、`runTransaction`）

`transaction` 和 `runTransaction` 是以任务抛出的异常类型 `E` 为类型参数的 Java 方法。Kotlin 无法推断 `E`，因此必须直接写出类型参数。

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

两个方法的规则相同。

- 任务正常结束且句柄仍在进行中时提交。
- 如果在任务中调用过 `tx.commit()` 或 `tx.rollback()`，则不会再次提交。任务中的回滚不是错误。
- 任务抛出异常时回滚，并重新抛出同一个异常。回滚过程中的异常作为 suppressed 附加到原异常上。
- 句柄总会被关闭。

任务是 Java 函数式接口，因此不会被 inline，不能在任务中调用 suspend 函数。在协程中请使用 `begin().use { }`。

示例代码：[`KotlinTransactionTest.kt`](https://github.com/lambdaql/lambdaql/blob/main/query/src/test/kotlin/org/lambdaql/query/KotlinTransactionTest.kt)（`tx-typed`）。

<a id="143-options"></a>
## 14.3 选项（`TxOptions`）

`TxOptions` 指定隔离级别和只读。它是不可变对象，因此每个方法都返回新对象，可以放在常量中共享。
不带选项的形式与 `TxOptions.of()`（数据库的默认隔离级别，非只读）相同。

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
### 隔离级别

`Isolation` 的值有 `READ_UNCOMMITTED`、`READ_COMMITTED`、`REPEATABLE_READ`、`SERIALIZABLE`。

- 如果是数据库或事务管理器不支持的级别，则原样传递其错误。例如，Oracle 只支持 `READ_COMMITTED` 和 `SERIALIZABLE`（依据 Oracle 文档）。
- 本地模式在句柄的数据库连接上设置隔离级别，关闭句柄时在同一个连接上恢复之前的级别，然后归还连接。即使连接池不做恢复，也会回到之前的级别（五种数据库实测）。
- Spring 模式把隔离级别传给事务定义。应用和恢复由事务管理器处理。`JpaTransactionManager` 在连接上设置，并在事务结束时恢复（用一个物理连接实测）。
- 在 JTA 中，结果因事务管理器和 DataSource 的配置而异（[14.6](#146-jta)）。

<a id="read-only"></a>
### 只读

- 在只读事务中执行 `update`、`delete`、`insert`、`upsert` 时，会在发送 SQL 之前发生 `LQL-4058`。本地模式和 Spring 模式（包括 JTA）相同。
- 不检查存储过程和数据库函数调用（`call`、`exec`），因为 lambdaQL 无法知道调用会改变什么。
- 在本地模式下读取的实体是只读的，并且不会 flush，因此即使修改实体也不会保存。

示例代码：[`KotlinTransactionTest.kt`](https://github.com/lambdaql/lambdaql/blob/main/query/src/test/kotlin/org/lambdaql/query/KotlinTransactionTest.kt)（`tx-read-only`）。

<a id="144-local-mode-and-spring-mode"></a>
## 14.4 本地模式与 Spring 模式

| | 本地模式 | Spring 模式 |
|---|---|---|
| 对应的构建器 | `QueryBuilder(emf)`、`QueryBuilder(em)`、自行定义且不是 `SpringQueryBuilder` 的 `QueryBuilder` bean | lambdaQL Spring Boot 自动配置的 `QueryBuilder` bean 和自行创建的 `SpringQueryBuilder` |
| 事务 | 新会话的本地事务 | Spring `REQUIRES_NEW` 事务（JPA、JTA）。在 open-in-view 中共享请求的持久化上下文 |
| Spring repository、`@Transactional(REQUIRED)` 函数的加入 | 不加入 | 加入 |
| 协程的线程切换 | 保持有效 | 不支持（在其他线程中使用为 `LQL-4060`）。请使用 [14.8](#148-coroutines) 的做法 |
| 虚拟线程 | 可以工作 | 未测量（Spring 事务本身可以在虚拟线程中工作，实测） |
| JTA 持久化单元 | `LQL-4059` | 可以工作 |
| 隔离级别 | 遵循数据库 | 遵循事务管理器和 DataSource 的配置 |

<a id="local-mode"></a>
### 本地模式

`begin()` 总是从构建器的 `EntityManagerFactory`（`QueryBuilder(em)` 时为 `em` 的工厂）打开新会话，并启动本地事务。
句柄以引用的方式持有会话，因此不绑定到线程。会话在关闭之前一直保持一个数据库连接。

即使 `QueryBuilder(em)` 的 `em` 上有已打开的事务，句柄也不会加入该事务。

<a id="spring-mode"></a>
### Spring 模式

lambdaQL Spring Boot 自动配置的 `QueryBuilder` bean 是 `SpringQueryBuilder`。这个 bean 的 `begin()` 用应用的 `PlatformTransactionManager` 启动 `REQUIRES_NEW` 事务。

<!-- region: ManualKotlinBeansTest.kt#tx-spring -->
```kotlin
qb.begin().use { tx ->
    tx.update(Member::class.java).set { it.grade = 9 }.where { it.name == "Kim" }.execute()
    // a Spring Data repository joins the transaction of the handle
    repository.save(Member("Yoon", true, 2, null))
    tx.commit()
}
```

- 句柄中的 lambdaQL 查询、Spring Data repository、`@Transactional(REQUIRED)` 函数都加入句柄的事务。
- 在 `@Transactional` 中调用 `qb.begin()` 时，Spring 会挂起外层事务，并在句柄结束后恢复。即使外层事务回滚，在句柄中提交的更改也会保留。
- 使用上下文中唯一的事务管理器，或标有 `@Primary` 的事务管理器。无法确定唯一的一个时，`begin()` 会发生 `LQL-4062`。
- 事务管理器必须管理构建器的持久化单元。如果不管理（`DataSourceTransactionManager`、其他持久化单元的 `JpaTransactionManager`），`begin()` 会回滚已启动的事务，并发生 `LQL-4064`。
  有两个及以上持久化单元时，请用 `SpringQueryBuilder(共享 EntityManager, PlatformTransactionManager)` 指定该单元的事务管理器（[12.8](12-spring-data-jpa.md#128-the-querybuilder-bean)）。
- `transaction(...)` 和 `runTransaction(...)` 也在同样的 Spring 事务中执行。
- 如果加入句柄的代码把事务标记为仅回滚（rollback-only），提交时 Spring 会回滚并抛出 `UnexpectedRollbackException`（实测）。这与 `TransactionTemplate` 相同。

**自行定义的 `QueryBuilder` bean。** 自行定义 `QueryBuilder` bean 时，不会创建自动配置的 bean。如果该 bean 是 `QueryBuilder(共享 EntityManager)`，查询会加入当前事务，但 `begin()` 是本地模式。
要在自行定义的 bean 中使用 Spring 模式，请创建 `SpringQueryBuilder`。上面示例中的 `qb` 是 [12.5](12-spring-data-jpa.md#sort-policy-with-spring) 的 `KtLambdaQlConfig` 中的 `queryBuilder` bean（`SpringQueryBuilder`）。

**open-in-view。** 在 open-in-view 请求中没有实际事务时调用 `qb.begin()`，Spring 会用请求的 `EntityManager` 执行句柄的事务（实测）。
句柄共享请求的持久化上下文，提交句柄时，之前在请求中修改的实体也会被 flush。这与 Spring 的 `@Transactional(REQUIRES_NEW)` 行为相同。

<a id="spring-mode-rules"></a>
### Spring 模式的规则

Spring 事务绑定到线程，因此 Spring 模式的句柄有以下规则。这些规则不适用于本地模式的句柄。

| 规则 | 违反时 |
|---|---|
| 只在打开句柄的线程中使用。查询方法、`entityManager()`、`commit()`、`rollback()`、`close()` 以及用句柄创建的查询对象的执行都会检查 | `LQL-4060`。其他线程中的 `close()` 无法清理绑定在打开线程上的 Spring 资源，因此只会报错，资源可能残留 |
| 只在句柄的事务是线程的当前事务时使用。如果在句柄中启动的其他事务（之后打开的句柄、`@Transactional(REQUIRES_NEW)`、`TransactionTemplate`）或 `NOT_SUPPORTED` 范围仍在进行中，必须先结束它 | `LQL-4063`。查询方法、查询对象的执行、`entityManager()`、`commit()`、`rollback()` 不做任何更改就失败。在加入句柄事务的代码（`REQUIRED`）中可以使用 |
| 同一线程中的句柄按打开顺序的相反顺序关闭（`use`） | 在之后打开的句柄仍处于打开状态时调用 `close()`，会从之后打开的句柄开始回滚，再回滚这个句柄，然后发生 `LQL-4061`。线程中不会残留 Spring 事务资源 |

`LQL-4063` 检查不会阻止 `close()` 的清理。在句柄中用 Spring API 启动的事务（`PlatformTransactionManager.getTransaction(...)` 的 `REQUIRES_NEW` 等）必须在关闭句柄之前结束。
如果在内层事务进行中时关闭外层句柄，`close()` 会正常结束而不报错，但内层事务的资源也会从线程上解除。之后内层事务的提交会以 `IllegalStateException` 失败，并且有一个连接不会返回连接池（实测）。
lambdaQL 不检查这种情况，因为无论清理哪一个事务，另一个事务的资源都会残留。

示例代码：[`ManualKotlinBeansTest.kt`](https://github.com/lambdaql/lambdaql/blob/main/spring-data-jpa/src/test/kotlin/org/lambdaql/spring/ManualKotlinBeansTest.kt)（`tx-spring`、`beans`）。

<a id="145-independent-transactions"></a>
## 14.5 独立事务的注意事项

句柄是与调用方的事务相互独立的新事务。在外层事务中打开句柄时，需要确认以下几点。

- **自身死锁。** 在句柄中更新外层事务已锁定的行时，句柄等待外层事务结束，而外层事务等待句柄结束。程序会一直停住，直到锁等待超时。超时遵循数据库的默认值，MySQL 为 50 秒，PostgreSQL 和 Oracle 没有限制（依据数据库文档，未测量）。
- **没有索引的条件。** 在 MySQL 和 MariaDB 的默认隔离级别（REPEATABLE READ）下，以没有索引的列为条件的 `UPDATE` 会锁定读取的所有行以及它们之间的间隙。如果外层事务执行了这样的更新，句柄在更新其他行或插入新行时也会等待（实测：MariaDB 10.11、MySQL 8.4）。如果两个事务的更新条件都使用主键，则更新不同的行以及插入新行都不会等待（实测）。
- **隔离。** 本地模式的句柄不会读取外层事务尚未提交的更改（实测）。即使外层事务回滚，在句柄中提交的更改也会保留。
- **连接数。** 在 `@Transactional` 中打开句柄时，一个线程使用 2 个数据库连接（[14.7](#147-virtual-threads-and-connections)）。
- **open-in-view。** 在 Spring 模式下，如果请求没有实际事务，句柄会共享请求的持久化上下文（[14.4](#spring-mode)）。

<a id="146-jta"></a>
## 14.6 JTA

Spring 模式的句柄也可以在 `JtaTransactionManager` 上工作。外层事务由 `REQUIRES_NEW` 挂起，并在句柄结束后恢复（Spring Boot 4.1.2、Atomikos 6.0.1、MariaDB 10.11 XA 实测）。
只读句柄的 DML 检查（`LQL-4058`）也相同。

本地模式不能在 JTA 持久化单元上使用。`begin()` 会以 `LQL-4059` 失败。在 Spring 应用中，请使用自动配置的 bean 或 `@Transactional`。

**隔离级别。** 在 JTA 中，lambdaQL 不在连接上设置隔离级别，只把它传给事务定义（实测）。

| `JtaTransactionManager` 的配置 | 指定了隔离级别的 `begin(TxOptions)` |
|---|---|
| 默认值 | 原样传递 `InvalidIsolationLevelException` |
| 只设置 `setAllowCustomIsolationLevels(true)` | 不抛出异常，被忽略 |

要应用隔离级别，以下三项都是必需的（Spring Boot 4、Atomikos 6.0.1、MariaDB XA 实测）。这一结果是在仓库之外的配置中实测的，仓库中的测试不会重现它。

1. `JtaTransactionManager.setAllowCustomIsolationLevels(true)`。
2. 在 DataSource 层取得连接时，把 `TransactionSynchronizationManager.getCurrentTransactionIsolationLevel()` 的值设置到连接上，并在关闭连接时恢复原值的处理。
3. Hibernate 连接处理模式 `DELAYED_ACQUISITION_AND_RELEASE_BEFORE_TRANSACTION_COMPLETION`（`hibernate.connection.handling_mode`）。

在满足这三个条件的配置中，指定的隔离级别只应用于 `REQUIRES_NEW` 的内层事务，下一个事务恢复为原来的级别（实测）。

**连接处理模式。** 在 MariaDB XA 中，无论是否使用句柄，都需要第 3 项的连接处理模式。没有这个设置时，JTA 事务的第二条语句以 `XAER_INVAL` 失败，不使用 lambdaQL 的 JPA 代码也一样（实测）。

<a id="147-virtual-threads-and-connections"></a>
## 14.7 虚拟线程与连接数

本地模式的句柄可以在虚拟线程中工作（实测）。[14.8](#148-coroutines) 的示例在虚拟线程调度器上执行协程。
Spring 事务分别绑定到每个虚拟线程，因此在虚拟线程中也可以工作（`@Transactional` 和 `PlatformTransactionManager` 实测）。没有测量在虚拟线程中打开 Spring 模式句柄的情况。

- 句柄在关闭之前使用一个数据库连接。虚拟线程会大幅增加并发任务数，因此超过连接池大小的线程会等待连接。
- 在 `@Transactional` 中打开句柄时，一个线程使用 2 个连接。如果所有线程都持有外层连接并等待句柄的连接，连接池就会耗尽，因此必须同时确定连接池大小和并发任务数。
- 在 JDK 21.0.7 上用 JFR（`jdk.VirtualThreadPinned`）确认的范围内，lambdaQL、JDBC 驱动、HikariCP 没有发生 pinning（H2、MariaDB、PostgreSQL 实测。Oracle、MySQL 未测量）。

<a id="148-coroutines"></a>
## 14.8 协程

协程在挂起点之后可能在其他线程中恢复。Spring 事务绑定到线程，因此使用方法因事务方式而异。

| 方法 | 事务中的 suspend 调用 | Spring repository 的加入 |
|---|---|---|
| 本地模式的句柄（`QueryBuilder(emf).begin().use { }`） | 可以（在其他线程中恢复时仍然有效） | 不加入 |
| Spring 方法 1：在协程中调用 `@Transactional` 阻塞函数（非 suspend） | 不可以 | 加入 |
| Spring 方法 2：每个事务固定使用一个虚拟线程的调度器 | 可以（在同一线程中恢复） | 加入 |

<a id="coroutines-local-mode"></a>
### 本地模式的句柄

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

- 可以在代码块中调用 `delay` 这样的 suspend 函数，即使在其他线程中恢复，句柄也使用同一个会话。
- 协程被取消或 `withTimeout` 因超时结束时，异常会经过 `use` 并关闭句柄，因此会回滚（实测）。

<a id="coroutines-spring-blocking"></a>
### Spring 方法 1：阻塞函数

把事务放在非 suspend 的 `@Transactional` 函数中。协程只调用该函数。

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

整个函数在一个线程中执行，因此不能在事务中调用 suspend 函数。
没有确认加了 `@Transactional` 的 suspend 函数与 `JpaTransactionManager` 的组合（未测量）。

<a id="coroutines-spring-single-thread"></a>
### Spring 方法 2：每个事务一个线程

为每个事务创建由一个虚拟线程构成的调度器，并在该调度器中启动和结束事务。协程总是在同一个线程中恢复，因此可以在事务中调用 suspend 函数。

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

- `springQb` 是用 Spring 共享 `EntityManager` 创建的构建器。它加入同一线程的 Spring 事务。
- 任务抛出异常或协程被取消时回滚（实测）。为了在被取消的协程中也能执行回滚，使用 `NonCancellable`。
- 没有测量在同一个调度器中打开 Spring 模式句柄（`qb.begin().use { }`）的形式（未测量）。

示例代码：[`KotlinTransactionTest.kt`](https://github.com/lambdaql/lambdaql/blob/main/query/src/test/kotlin/org/lambdaql/query/KotlinTransactionTest.kt)（`tx-use`、`tx-spring-service`、`tx-spring-blocking`、`tx-spring-pattern2`）。

<a id="149-errors"></a>
## 14.9 错误

全部是 `IllegalStateException`。消息见 [11. 错误与语言](../11-errors-and-languages.md#error-codes)。

| 错误码 | 情况 |
|---|---|
| `LQL-4057` | 使用已结束或已关闭的句柄，在句柄结束后执行查询对象 |
| `LQL-4058` | 只读事务中的 `update`、`delete`、`insert`、`upsert`（发送 SQL 之前） |
| `LQL-4059` | 在 JTA 持久化单元上使用本地模式的 `begin()` |
| `LQL-4060` | 在其他线程中使用 Spring 模式的句柄 |
| `LQL-4061` | 没有按相反顺序关闭 Spring 模式的句柄（在回滚之后打开的句柄和这个句柄之后） |
| `LQL-4062` | 无法确定唯一的 Spring 事务管理器 |
| `LQL-4063` | Spring 模式句柄的事务不是线程的当前事务 |
| `LQL-4064` | Spring 模式的事务管理器不管理构建器的持久化单元（在回滚已启动的事务之后） |

数据库或事务管理器拒绝的隔离级别，会原样传递其异常。

---

[Kotlin 路线](README.md) | 上一章：[13. Spring Boot 3 与 4](../13-spring-boot-versions.md) | [本页的 Java 版本](../java/14-transactions.md)
