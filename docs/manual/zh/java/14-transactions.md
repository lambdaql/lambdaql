<a id="14-transactions-java"></a>
# 14. 事务句柄（Java）

[Java 路线](README.md) | [手册首页](../README.md) | 上一章：[13. Spring Boot 3 与 4](../13-spring-boot-versions.md) | [本页的 Kotlin 版本](../kotlin/14-transactions.md)

---

事务句柄是由 lambdaQL 打开和关闭的事务。`qb.begin()` 返回句柄（`TxQueryBuilder`），句柄的所有查询都在该事务中执行。
不使用 Spring 时，也可以把多条语句合并到一个事务中；在 Spring 应用中，它是与 `TransactionTemplate` 处于同一位置的编程式手段。

| 手段 | 用途 | 小节 |
|---|---|---|
| `qb.begin()`、`qb.begin(TxOptions)` | 打开句柄，并自己调用 `commit()`、`rollback()`、`close()` | [14.1](#141-opening-and-closing-a-handle) |
| `qb.transaction(...)`、`qb.runTransaction(...)` | 以 Lambda 传入工作，由 lambdaQL 处理提交、回滚和关闭 | [14.2](#142-callbacks) |
| `TxOptions` | 隔离级别和只读 | [14.3](#143-options) |

句柄打开的事务根据构建器以本地模式或 Spring 模式工作（[14.4](#144-local-mode-and-spring-mode)）。

<a id="141-opening-and-closing-a-handle"></a>
## 14.1 打开和关闭句柄（`begin`）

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

- 句柄拥有与 `QueryBuilder` 相同的查询方法（`from`、`update`、`delete`、`insert`、`upsert`、`call`、`exec`、`with`）。公共接口是 `Queries`。
- 句柄在提交之前也能查询到自己的更改。
- `entityManager()` 返回句柄事务的 `EntityManager`。用于 lambdaQL 没有的 JPA 调用（`persist` 等）。
- 不调用 `commit()` 就关闭时会回滚。必须始终用 try-with-resources 打开句柄。

<!-- region: LocalTransactionTest.java#tx-rollback -->
```java
try (TxQueryBuilder tx = qb.begin()) {
    tx.delete(Order.class).where(o -> o.getStatus() == 2).execute();
    tx.rollback();                  // nothing is deleted
}
```

`entityManager()` 返回的 `EntityManager` 只在句柄进行中时有效。不要直接关闭这个 `EntityManager`，而应关闭句柄。
直接关闭时，连接会在 lambdaQL 恢复隔离级别之前返回连接池。这种情况下能否恢复取决于连接池的行为。

<a id="handle-states"></a>
### 句柄的状态

| 状态 | 查询方法 | `commit()` | `rollback()` | `close()` |
|---|---|---|---|---|
| 进行中 | 执行 | 提交 -> 已结束 | 回滚 -> 已结束 | 回滚后清理资源 -> 已关闭 |
| 已结束（提交或回滚） | `LQL-4057` | `LQL-4057` | `LQL-4057` | 清理资源 -> 已关闭 |
| 已关闭 | `LQL-4057` | `LQL-4057` | `LQL-4057` | 什么都不做 |

- 提交失败时抛出异常，句柄变为已结束状态。之后的 `close()` 只清理资源。
- 在已结束的句柄上，`entityManager()` 也是 `LQL-4057`。
- 在句柄进行中时创建的查询对象，如果在句柄结束之后执行，也会在发送 SQL 之前产生 `LQL-4057`。本地模式和 Spring 模式相同。
- 在句柄进行中时打开的 `toStream()` 流只在打开时检查。不支持在事务结束之后读取流。必须在句柄内读取并关闭流。

句柄没有 `begin()`。在同一会话中重新启动事务的代码无法编译。
如果还需要一个单独的事务，请用 `qb.begin()` 再打开一个句柄（[14.5](#145-independent-transactions)）。

一个句柄同一时间只能在一个线程中使用。本地模式下可以由多个线程依次使用，不支持同时使用（不做检查）。

<a id="queries-interface"></a>
### 公共接口 `Queries`

`QueryBuilder` 和句柄都实现 `Queries`。参数类型为 `Queries` 的方法既可以接收构建器，也可以接收句柄。

<!-- region: QueriesTest.java#helper -->
```java
/** A helper written against the interface, not against a concrete builder. */
static long activeCount(Queries q) {
    return q.from(Order.class).where(o -> o.isActive()).count();
}
```

示例代码：[`LocalTransactionTest.java`](https://github.com/lambdaql/lambdaql/blob/main/query/src/test/java/org/lambdaql/query/LocalTransactionTest.java)（`tx-begin`、`tx-rollback`）、[`QueriesTest.java`](https://github.com/lambdaql/lambdaql/blob/main/query/src/test/java/org/lambdaql/query/QueriesTest.java)（`helper`）。

<a id="142-callbacks"></a>
## 14.2 回调（`transaction`、`runTransaction`）

以 Lambda 传入工作时，lambdaQL 会打开句柄，在工作结束后提交并关闭。有结果的工作使用 `transaction`，没有结果的工作使用 `runTransaction`。

<!-- region: TransactionCallbackTest.java#tx-callback -->
```java
int n = qb.transaction(tx ->
        tx.update(Order.class).set(o -> o.setPrice(99)).where(o -> o.getStatus() <= 2).execute());
```

<!-- region: TransactionCallbackTest.java#tx-run -->
```java
qb.runTransaction(tx -> tx.delete(Order.class).where(o -> o.getStatus() == 3).execute());
```

两个方法的规则相同。

- 工作正常结束且句柄仍在进行中时提交。
- 在工作内部调用过 `tx.commit()` 或 `tx.rollback()` 时，不会再次提交。工作内部的回滚不是错误。
- 工作抛出异常时回滚，并重新抛出同一个异常。回滚过程中的异常作为 suppressed 附加到原来的异常上。
- 句柄总是会被关闭。

<!-- region: TransactionCallbackTest.java#tx-rollback-inside -->
```java
int n = qb.transaction(tx -> {
    int updated = tx.update(Order.class).set(o -> o.setPrice(99)).where(o -> o.getStatus() == 1).execute();
    tx.rollback();                  // the work decides: no commit, no exception
    return updated;
});
```

**checked 异常。** 工作抛出的 checked 异常的类型由 Java 从 Lambda 主体推断。
没有 checked 异常时，调用方不需要 `try` 或 `throws`；有 checked 异常时，会原样收到该异常。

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

示例代码：[`TransactionCallbackTest.java`](https://github.com/lambdaql/lambdaql/blob/main/query/src/test/java/org/lambdaql/query/TransactionCallbackTest.java)（`tx-callback`、`tx-run`、`tx-rollback-inside`、`tx-checked`）。

<a id="143-options"></a>
## 14.3 选项（`TxOptions`）

`TxOptions` 指定隔离级别和只读。它是不可变对象，因此每个方法都返回新对象，也可以放在常量中共享。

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

把它传给 `begin(TxOptions)`、`transaction(TxOptions, ...)`、`runTransaction(TxOptions, ...)`。没有选项的形式等同于 `TxOptions.of()`（数据库的默认隔离级别，非只读）。

<!-- region: TransactionCallbackTest.java#tx-isolation -->
```java
int n = qb.transaction(TxOptions.of().isolation(Isolation.READ_COMMITTED),
        tx -> tx.update(Order.class).set(o -> o.setPrice(99)).where(o -> o.getStatus() == 1).execute());
```

<a id="isolation-level"></a>
### 隔离级别

`Isolation` 的值有 `READ_UNCOMMITTED`、`READ_COMMITTED`、`REPEATABLE_READ`、`SERIALIZABLE`。

- 数据库或事务管理器不支持某个级别时，会原样传递其错误。例如 Oracle 只支持 `READ_COMMITTED` 和 `SERIALIZABLE`（依据 Oracle 文档）。
- 本地模式在句柄的连接上设置隔离级别，关闭句柄时在同一连接上恢复之前的级别，然后归还连接。即使连接池不做恢复，也会回到之前的级别（在五种数据库上实测）。
- Spring 模式把隔离级别传递给事务定义。应用和恢复由事务管理器处理。`JpaTransactionManager` 在连接上设置，并在事务结束时恢复（用一个物理连接实测）。
- 在 JTA 中，结果因事务管理器和 DataSource 的设置而异（[14.6](#146-jta)）。

<a id="read-only"></a>
### 只读

<!-- region: LocalTransactionTest.java#tx-read-only -->
```java
try (TxQueryBuilder tx = qb.begin(TxOptions.of().readOnly())) {
    List<Order> rows = tx.from(Order.class).orderBy(o -> asc(o.getPrice())).toList();
    assertEquals(3, rows.size());
    tx.commit();
}
```

- 在只读事务中执行 `update`、`delete`、`insert`、`upsert` 时，会在发送 SQL 之前产生 `LQL-4058`。本地模式和 Spring 模式（包括 JTA）相同。
- 不检查存储过程和数据库函数的调用（`call`、`exec`），因为 lambdaQL 无法知道调用会修改什么。
- 在本地模式下读取的实体是只读的，并且不做 flush，因此即使修改实体也不会保存。

示例代码：[`TxQueryBuilderStateTest.java`](https://github.com/lambdaql/lambdaql/blob/main/query/src/test/java/org/lambdaql/query/TxQueryBuilderStateTest.java)（`tx-options`）、[`TransactionCallbackTest.java`](https://github.com/lambdaql/lambdaql/blob/main/query/src/test/java/org/lambdaql/query/TransactionCallbackTest.java)（`tx-isolation`）、[`LocalTransactionTest.java`](https://github.com/lambdaql/lambdaql/blob/main/query/src/test/java/org/lambdaql/query/LocalTransactionTest.java)（`tx-read-only`）。

<a id="144-local-mode-and-spring-mode"></a>
## 14.4 本地模式与 Spring 模式

| | 本地模式 | Spring 模式 |
|---|---|---|
| 适用的构建器 | `new QueryBuilder(emf)`、`new QueryBuilder(em)`、自行定义且不是 `SpringQueryBuilder` 的 `QueryBuilder` bean | lambdaQL Spring Boot 自动配置的 `QueryBuilder` bean 和自己创建的 `SpringQueryBuilder` |
| 事务 | 新会话的本地事务 | Spring `REQUIRES_NEW` 事务（JPA、JTA）。在 open-in-view 中共享请求的持久化上下文 |
| Spring repository、`@Transactional(REQUIRED)` 方法的加入 | 不加入 | 加入 |
| 线程 | 可以由多个线程依次使用（协程、响应式） | 只能在打开它的线程中使用（`LQL-4060`） |
| 虚拟线程 | 可以工作 | 未测量（Spring 事务本身可以在虚拟线程中工作，实测） |
| JTA 持久化单元 | `LQL-4059` | 可以工作 |
| 隔离级别 | 取决于数据库 | 取决于事务管理器和 DataSource 的设置 |

<a id="local-mode"></a>
### 本地模式

`begin()` 总是从构建器的 `EntityManagerFactory`（`new QueryBuilder(em)` 时为 `em` 的工厂）打开新会话，并启动本地事务。
句柄以引用的方式持有会话，因此不绑定到线程。会话在关闭之前一直保持一个连接。

即使 `new QueryBuilder(em)` 的 `em` 有已打开的事务，句柄也不会加入该事务。

<a id="spring-mode"></a>
### Spring 模式

lambdaQL Spring Boot 自动配置的 `QueryBuilder` bean 是 `SpringQueryBuilder`。这个 bean 的 `begin()` 用应用的 `PlatformTransactionManager` 启动 `REQUIRES_NEW` 事务。
`qb` 是注入的 bean：

<!-- region: SpringTransactionTest.java#tx-spring -->
```java
try (TxQueryBuilder tx = qb.begin()) {
    tx.update(Member.class).set(m -> m.setGrade(9)).where(m -> m.getName().equals("Kim")).execute();
    // a Spring Data repository joins the transaction of the handle
    members.save(new Member("Yoon", true, 2, null));
    tx.commit();
}
```

- 句柄内的 lambdaQL 查询、Spring Data repository、`@Transactional(REQUIRED)` 方法都加入句柄的事务。
- 在 `@Transactional` 内调用 `qb.begin()` 时，Spring 会挂起外层事务，并在句柄结束后恢复。即使外层事务回滚，在句柄中提交的更改也会保留。
- 事务管理器使用上下文中唯一的那个，或标有 `@Primary` 的那个。无法确定唯一的事务管理器时，`begin()` 产生 `LQL-4062`。
- 事务管理器必须管理构建器的持久化单元。如果不管理（`DataSourceTransactionManager`、其他持久化单元的 `JpaTransactionManager`），`begin()` 会回滚已启动的事务，并产生 `LQL-4064`。
  有两个及以上持久化单元时，请用 `new SpringQueryBuilder(共享 EntityManager, PlatformTransactionManager)` 指定该单元的事务管理器（[12.8](12-spring-data-jpa.md#128-the-querybuilder-bean)）。
- `transaction(...)` 和 `runTransaction(...)` 也使用 `begin(TxOptions)`，因此在同样的 Spring 事务中执行。
- 加入句柄的代码把事务标记为仅回滚（rollback-only）时，Spring 会在提交时回滚，并抛出 `UnexpectedRollbackException`（实测）。与 `TransactionTemplate` 相同。

**自行定义的 `QueryBuilder` bean。** 自行定义 `QueryBuilder` bean 时，不会创建自动配置的 bean。如果该 bean 是 `new QueryBuilder(共享 EntityManager)`，查询会加入当前事务，但 `begin()` 是本地模式。
要在自行定义的 bean 中使用 Spring 模式，请创建 `SpringQueryBuilder`。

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

**open-in-view。** 在 open-in-view 请求中没有实际事务而调用 `qb.begin()` 时，Spring 用请求的 `EntityManager` 执行句柄的事务（实测）。
句柄共享请求的持久化上下文，提交句柄时，请求中之前修改过的实体也会被 flush。这与 Spring 的 `@Transactional(REQUIRES_NEW)` 行为相同。

<a id="spring-mode-rules"></a>
### Spring 模式的规则

Spring 事务绑定到线程，因此 Spring 模式的句柄有以下规则。这些规则不适用于本地模式的句柄。

| 规则 | 违反时 |
|---|---|
| 只在打开句柄的线程中使用。查询方法、`entityManager()`、`commit()`、`rollback()`、`close()` 以及用句柄创建的查询对象的执行都会检查 | `LQL-4060`。其他线程的 `close()` 无法清理绑定在打开线程上的 Spring 资源，因此只产生错误，资源可能残留 |
| 只在句柄的事务是线程的当前事务时使用。在句柄内启动的其他事务（后打开的句柄、`@Transactional(REQUIRES_NEW)`、`TransactionTemplate`）或 `NOT_SUPPORTED` 范围仍在进行中时，必须先结束它 | `LQL-4063`。查询方法、查询对象的执行、`entityManager()`、`commit()`、`rollback()` 会失败，且不做任何更改。在加入句柄事务的代码（`REQUIRED`）中可以使用 |
| 一个线程的句柄按打开顺序的逆序关闭（try-with-resources） | 在后打开的句柄仍未关闭时调用 `close()`，会先回滚后打开的句柄，再回滚此句柄，然后产生 `LQL-4061`。线程上不会残留 Spring 事务资源 |

`close()` 的清理不会被 `LQL-4063` 检查阻止。在句柄内用 Spring API 启动的事务（`PlatformTransactionManager.getTransaction(...)` 的 `REQUIRES_NEW` 等）必须在关闭句柄之前结束。
在内层事务进行中时关闭外层句柄，`close()` 会没有错误地结束，但内层事务的资源也会从线程上解除。之后内层事务的提交会以 `IllegalStateException` 失败，并且有一个连接不会返回连接池（实测）。
lambdaQL 不检查这种情况。因为无论清理哪一方的事务，另一方事务的资源都会残留。

示例代码：[`SpringTransactionTest.java`](https://github.com/lambdaql/lambdaql/blob/main/spring-data-jpa/src/test/java/org/lambdaql/spring/SpringTransactionTest.java)（`tx-spring`）、[`ManualJavaSpringTest.java`](https://github.com/lambdaql/lambdaql/blob/main/spring-data-jpa/src/test/java/org/lambdaql/spring/ManualJavaSpringTest.java)（`spring-query-builder`）。

<a id="145-independent-transactions"></a>
## 14.5 独立事务的注意事项

句柄是与调用方事务相互独立的新事务。在外层事务内打开句柄时，必须确认以下几点。

- **自我死锁。** 在句柄中修改外层事务锁定的行时，句柄等待外层事务结束，而外层事务等待句柄结束。这会一直停顿到锁等待超时。超时遵循数据库的默认值，MySQL 为 50 秒，PostgreSQL 和 Oracle 没有限制（依据数据库文档，未测量）。
- **没有索引的条件。** 在 MySQL 和 MariaDB 的默认隔离级别（REPEATABLE READ）下，以没有索引的列为条件的 `UPDATE` 会锁定读取的所有行及其之间的间隙。外层事务执行这种更新时，句柄即使修改其他行或插入新行也要等待（实测：MariaDB 10.11、MySQL 8.4）。如果两个事务的更新条件都使用主键，修改彼此不同的行以及插入新行都不会等待（实测）。
- **隔离。** 本地模式的句柄不会读取外层事务尚未提交的更改（实测）。在句柄中提交的更改，即使外层事务回滚也会保留。
- **连接数。** 在 `@Transactional` 内打开句柄时，一个线程使用 2 个连接（[14.7](#147-virtual-threads-and-connections)）。
- **open-in-view。** 在 Spring 模式下，如果请求没有实际事务，句柄会共享请求的持久化上下文（[14.4](#spring-mode)）。

<a id="146-jta"></a>
## 14.6 JTA

Spring 模式的句柄在 `JtaTransactionManager` 中也可以工作。外层事务以 `REQUIRES_NEW` 被挂起，并在句柄结束后恢复（在 Spring Boot 4.1.2、Atomikos 6.0.1、MariaDB 10.11 XA 上实测）。
只读句柄的 DML 检查（`LQL-4058`）也相同。

本地模式不能在 JTA 持久化单元中使用。`begin()` 会以 `LQL-4059` 失败。在 Spring 应用中，请使用自动配置的 bean 或 `@Transactional`。

**隔离级别。** 在 JTA 中，lambdaQL 不在连接上设置隔离级别，只把它传递给事务定义（实测）。

| `JtaTransactionManager` 设置 | 指定隔离级别的 `begin(TxOptions)` |
|---|---|
| 默认值 | 原样传递 `InvalidIsolationLevelException` |
| 只设置 `setAllowCustomIsolationLevels(true)` | 没有异常，被忽略 |

要应用隔离级别，以下三项缺一不可（在 Spring Boot 4、Atomikos 6.0.1、MariaDB XA 上实测）。这个结果是在仓库之外的配置中实测的，仓库中的测试不会重现它。

1. `JtaTransactionManager.setAllowCustomIsolationLevels(true)`。
2. 在 DataSource 层获取连接时，把 `TransactionSynchronizationManager.getCurrentTransactionIsolationLevel()` 的值设置到连接上，并在关闭连接时恢复为原来的值的处理。
3. Hibernate 连接处理模式 `DELAYED_ACQUISITION_AND_RELEASE_BEFORE_TRANSACTION_COMPLETION`（`hibernate.connection.handling_mode`）。

在满足这三个条件的配置中，指定的隔离级别只应用于 `REQUIRES_NEW` 的内层事务，在下一个事务中恢复为原来的级别（实测）。

**连接处理模式。** 在 MariaDB XA 中，无论是否使用句柄，都需要第 3 项的连接处理模式。没有这项设置时，JTA 事务的第二条语句以 `XAER_INVAL` 失败，不使用 lambdaQL 的 JPA 代码也一样（实测）。

<a id="147-virtual-threads-and-connections"></a>
## 14.7 虚拟线程与连接数

本地模式的句柄可以在虚拟线程中工作（实测）。
Spring 事务分别绑定到每个虚拟线程，因此在虚拟线程中也可以工作（`@Transactional` 和 `PlatformTransactionManager` 实测）。没有测量在虚拟线程中打开 Spring 模式句柄的情况。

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

- 句柄在关闭之前一直使用一个连接。虚拟线程会大幅增加并发工作数，因此超过连接池大小的线程会等待连接。
- 在 `@Transactional` 内打开句柄时，一个线程使用 2 个连接。如果所有线程都占着外层连接等待句柄的连接，连接池就会耗尽，因此必须同时确定连接池大小和并发工作数。
- 在 JDK 21.0.7 上用 JFR（`jdk.VirtualThreadPinned`）确认的范围内，没有由 lambdaQL、JDBC 驱动、HikariCP 引起的 pinning（在 H2、MariaDB、PostgreSQL 上实测。Oracle、MySQL 未测量）。

示例代码：[`VirtualThreadTransactionTest.java`](https://github.com/lambdaql/lambdaql/blob/main/query/src/test/java/org/lambdaql/query/VirtualThreadTransactionTest.java)（`tx-virtual-threads`）。

<a id="148-webflux"></a>
## 14.8 WebFlux

响应式流的每个请求都可能在不同的线程中执行，因此使用本地模式的句柄。在订阅时打开句柄，在流完成、取消或失败时关闭。

<!-- region: ReactiveStreamTest.java#tx-flux -->
```java
// the handle is opened per subscriber and closed when the flux completes, is cancelled or fails
Flux<Double> prices = Flux.using(() -> qb.begin(TxOptions.of().readOnly()),
                tx -> Flux.fromStream(tx.from(Order.class).orderBy(o -> asc(o.getPrice()))
                        .select(o -> o.getPrice()).fetchSize(500).toStream()),
                TxQueryBuilder::close)
        .subscribeOn(Schedulers.boundedElastic());      // the handle may move between threads (local mode)
```

- 上面示例中的 `qb` 是 `new QueryBuilder(emf)`。Spring 模式的句柄必须在打开它的线程中关闭，因此不适合这种形式。
- 返回 `Flux` 的 `@Transactional` 方法，其事务在方法返回时结束。之后消费 `Flux` 时，游标已经关闭（依据 Spring 的行为，未测量）。

示例代码：[`ReactiveStreamTest.java`](https://github.com/lambdaql/lambdaql/blob/main/query/src/test/java/org/lambdaql/query/ReactiveStreamTest.java)（`tx-flux`）。

<a id="149-errors"></a>
## 14.9 错误

全部是 `IllegalStateException`。消息见 [11. 错误与语言](../11-errors-and-languages.md#error-codes)。

| 代码 | 情况 |
|---|---|
| `LQL-4057` | 使用已结束或已关闭的句柄，在句柄结束之后执行查询对象 |
| `LQL-4058` | 只读事务中的 `update`、`delete`、`insert`、`upsert`（发送 SQL 之前） |
| `LQL-4059` | 在 JTA 持久化单元中使用本地模式的 `begin()` |
| `LQL-4060` | 在其他线程中使用 Spring 模式的句柄 |
| `LQL-4061` | 没有按逆序关闭 Spring 模式的句柄（在回滚后打开的句柄和此句柄之后） |
| `LQL-4062` | 无法确定唯一的 Spring 事务管理器 |
| `LQL-4063` | Spring 模式句柄的事务不是线程的当前事务 |
| `LQL-4064` | Spring 模式的事务管理器不管理构建器的持久化单元（在回滚已启动的事务之后） |

数据库或事务管理器拒绝的隔离级别，会原样传递其异常。

---

[Java 路线](README.md) | 上一章：[13. Spring Boot 3 与 4](../13-spring-boot-versions.md) | [本页的 Kotlin 版本](../kotlin/14-transactions.md)
