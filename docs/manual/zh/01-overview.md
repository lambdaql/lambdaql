<a id="1-overview"></a>
# 1. 概述

[手册首页](README.md) | 路线：[Java](java/README.md) | [Kotlin](kotlin/README.md) | 下一章：2. 入门（[Java](java/02-getting-started.md) | [Kotlin](kotlin/02-getting-started.md)）

本页适用于两种语言。代码分别展示在 **Java** 和 **Kotlin** 两个小节中。

<a id="what-is-lambdaql"></a>
## lambdaQL 是什么？

lambdaQL 是运行在 JPA 和 Hibernate 之上、面向 Java 和 Kotlin 的查询库。

- lambdaQL 利用 **Lambda 表达式**来表达和编写 JPA 查询。
- 不执行 Lambda 表达式部分，而是**分析并转换为查询**。
- lambdaQL 把方法和 Lambda 表达式的执行结果生成为 **HQL（JPQL）** 查询。

### Java

<!-- region: ManualSharedTest.java#overview-first -->
```java
long minPrice = 100;

SelectQuery<Order> q = qb.from(Order.class)
        .where(o -> o.getStatus() == 1 || o.getCustomer().getName().equals("Kim"))
        .where(o -> o.getPrice() > minPrice);
assertEquals("select e0 from Order e0 left join e0.customer j1"
        + " where (e0.status = 1 or j1.name = 'Kim') and e0.price > :p1", q.toHql().hql());
List<Order> rows = q.toList();
```

### Kotlin

<!-- region: ManualKotlinSharedTest.kt#overview-first -->
```kotlin
val minPrice = 100.0

val q = qb.from(Order::class.java)
    .where { it.status.toInt() == 1 || it.customer!!.name == "Kim" }
    .where { it.price > minPrice }
assertEquals("select e0 from Order e0 left join e0.customer j1"
    + " where (e0.status = 1 or j1.name = 'Kim') and e0.price > :p1", q.toHql().hql())
val rows = q.toList()
```

<a id="hql-the-same-for-both"></a>
### HQL（两种语言相同）

```
select e0 from Order e0 left join e0.customer j1
where (e0.status = 1 or j1.name = 'Kim') and e0.price > :p1
```

**各数据库的 SQL**

<!-- sql: overview-first -->
```sql
-- H2, MariaDB, MySQL, PostgreSQL, Oracle (same)
select …
from orders o1_0
left join customers c1_0 on c1_0.id=o1_0.customer_id
where (o1_0.status=1 or c1_0.name='Kim') and o1_0.price>?
```

- 两次 `where` 调用以 `AND` 连接。
- 常量 `"Kim"` 作为字面量写入查询，捕获的 `minPrice` 作为绑定参数（`:p1`）处理。
- 在 `where` 中像 `o.getCustomer().getName()` 这样使用关联实体的属性时，lambdaQL 会连接客户表。
  没有客户的订单可能满足条件时为 `left join`，不可能满足时为 inner `join`。
  - 上面的示例中，status 为 1 的订单即使没有客户也满足条件，因此为 `left join`。
  - 如果 Where 条件只有 `o.getCustomer().getName().equals("Kim")` 一个，则为 inner `join`。

Lambda 表达式看起来像普通的 Java 或 Kotlin 代码。
但在 lambdaQL 中，Lambda 表达式是用 Java 或 Kotlin 语法编写的**查询语言**。
`o.getCustomer().getName()`（Kotlin 中为 `it.customer?.name`）不会调用 getter，而是**作为列名求值**。

示例代码：[`ManualSharedTest.java`](https://github.com/lambdaql/lambdaql/blob/main/query/src/test/java/org/lambdaql/query/ManualSharedTest.java)（`overview-first`）、[`ManualKotlinSharedTest.kt`](https://github.com/lambdaql/lambdaql/blob/main/query/src/test/kotlin/org/lambdaql/query/ManualKotlinSharedTest.kt)（`overview-first`）。

<a id="why-lambdaql"></a>
## 为什么选择 lambdaQL？

| 目标 | lambdaQL 的做法 |
|---|---|
| 类型安全 | 编译器检查 Lambda 表达式。在 IDE 中重命名属性时，查询中的名称也随之改变。 |
| 无需生成代码 | 不需要元模型生成器或 Q 类。lambdaQL 使用 Hibernate 在运行时已有的 JPA Metamodel。 |
| 熟悉的语法 | 使用已经熟悉的 `==`、`&&`、`\|\|`、`!`、getter 或属性，以及方法调用。 |
| 安全的值 | 捕获的值和计算出的值始终成为绑定参数。只有编译进代码的常量才写入查询文本（单引号会被转义）。 |
| 分析并转换 Lambda 表达式 | 不执行 Lambda 表达式部分，而是进行分析。不创建实体对象，也不调用 getter，因此能生成直观的查询语句。 |

<a id="how-it-works-5-steps"></a>
## 工作原理（5 个步骤）

```
 your lambda ──► 1. find body ──► 2. read bytecode ──► 3. rebuild condition
                                                              │
     result ◄── 5. run with Hibernate ◄── 4. build HQL ◄──────┘
```

| 步骤 | 内容 |
|---|---|
| 1. 找到 Lambda 表达式主体 | lambdaQL 找到 Lambda 表达式主体被编译到的位置，以及 Lambda 表达式捕获的值。 |
| 2. 读取字节码 opcode | lambdaQL 读取第 1 步找到的 Lambda 表达式主体的编译代码（字节码 opcode）。不执行代码。在 Java 21~23 上使用 ASM，在 Java 24 及以上版本上使用 JDK 的 `java.lang.classfile`。 |
| 3. 重建条件 | Java 和 Kotlin 把 `&&`、`\|\|`、`!` 编译为跳转 opcode。lambdaQL 根据这些跳转 opcode 重建原始的逻辑树。 |
| 4. 构建 HQL | getter 和属性变成 JPA 属性路径（`o.getPrice()` 或 `it.price` → `e0.price`）。Lambda 表达式中的常量变成字面量，捕获的值变成参数（`:p1`）。 |
| 5. 执行 | lambdaQL 绑定参数，并通过 Hibernate 执行 HQL。每个 Lambda 表达式的分析结果都会被缓存，因此字节码 opcode 只读取一次。 |

lambdaQL 按 Lambda 表达式缓存分析结果，因此字节码 opcode 只读取和分析一次。  
新 JVM 的首次调用因分析 Lambda 表达式比 JPQL 多花约 26ms，此后每次查询增加的开销约为 0.5~3µs，非常小（H2 实测，[基准测试](../../design/BENCHMARK.md)）。

查询语句还会缓存 HQL 文本和参数布局。
相同形态的下一次调用只计算捕获值并填入参数。
HQL 随捕获值变化的情况（`null` 比较、空的 IN 列表等）会单独生成 HQL。

update、delete、insert、keyset 分页、派生表、CTE、`union` 不使用该缓存。
排序方面，用 Lambda 表达式创建的 `SortSpec`、`orderBy(key, Direction)` 和外部排序（用路径字符串创建的 `SortSpec`、Spring `Sort`）都会被缓存。
外部排序按持久化单元最多缓存 1,000 个实体、路径和方向的组合。此后的新组合不使用缓存直接执行。
不含任何 Lambda 表达式的查询（例如只有外部排序的查询）不会被缓存。
设置 JVM 系统属性 `-Dlambdaql.hqlCache=false` 可关闭该缓存（默认开启）。

传给 lambdaQL 的 Kotlin Lambda 表达式字面量，会被编译为与 Java Lambda 表达式同类的可序列化 Lambda 表达式。
因此一个引擎可以同时读取两种语言。

<a id="usage-examples"></a>
## 使用示例

<a id="usage-select"></a>
### 查询（`select`）

#### Java

<!-- region: ManualSharedTest.java#usage-select -->
```java
List<OrderView> views = qb.from(Order.class)
        .where(o -> o.isActive())
        .orderBy(o -> desc(o.getPrice()))
        .select(o -> new OrderView(o.getId(), o.getPrice()))
        .toList();
```

#### Kotlin

<!-- region: ManualKotlinSharedTest.kt#usage-select -->
```kotlin
val views = qb.from(Order::class.java)
    .where { it.isActive }
    .orderBy { o -> desc(o.price) }
    .select { OrderView(it.id, it.price) }
    .toList()
```

以下示例只用 Kotlin 编写。Java 示例见 [Java 路线](java/README.md)的各章。

<a id="usage-join-and-dml"></a>
### 连接、更新、删除、插入

<!-- region: ManualKotlinSharedTest.kt#usage -->
```kotlin
// join: an entity compared with an entity is compared by the id
val kimOrders = qb.from(Order::class.java)
    .join(Customer::class.java) { o, c -> o.customer == c }
    .where { _, c -> c.name == "Kim" }
    .toList()

// update, delete, insert
val changed = qb.update(Order::class.java).set { it.status = 2 }.where { it.status.toInt() == 1 }.execute()
val deleted = qb.delete(Order::class.java).where { it.status.toInt() == 3 }.execute()
val inserted = qb.insert(Customer::class.java).values { it.id = 3; it.name = "Park" }.execute()
```

<a id="usage-subquery"></a>
### 子查询

<!-- region: ManualKotlinSubqueryTest.kt#usage-subquery -->
```kotlin
// orders without items: a subquery written with sub.from(...)
val noItems = qb.from(Order::class.java)
    .where { o, sub -> !sub.from(Item::class.java).where { i -> i.order == o }.exists() }
    .toList()
```

<a id="usage-cte"></a>
### 分组与 CTE

<!-- region: ManualKotlinSelectTest.kt#usage-cte -->
```kotlin
// group by, then a CTE (with) that the outer query reads like a table
val totals = qb.from(Order::class.java)
    .where { it.customer != null }
    .groupBy { it.customer?.id }
    .select { CustomerTotal(it.customer?.id, Agg.count(), Agg.sum(it.price)) }
val regulars = qb.from(qb.with(totals)).where { r -> r.cnt >= 2 }.toList()
```

<a id="usage-upsert"></a>
### Upsert

<!-- region: ManualKotlinDmlTest.kt#usage-upsert -->
```kotlin
// upsert: insert the row, or update the row with the same @Id
val saved = qb.upsert(Archive::class.java).values { it.id = 200L; it.price = 3.0 }.execute()
```

<a id="usage-keyset"></a>
### keyset 分页

<!-- region: KotlinKeysetPagingTest.kt#usage-keyset -->
```kotlin
// keyset paging: the next page starts after the last row of the page before
val nextPage = qb.from(Order::class.java).orderBy { o -> asc(o.price) }.after(page1.last()).limit(20).toList()
```

<a id="usage-procedure"></a>
### 存储过程与数据库函数

<!-- region: ManualKotlinProcedureTest.kt#usage-procedure -->
```kotlin
// a stored procedure declared as a method of an interface with @SqlProcedure
val calculated: Double? = qb.call(OrderProcs::class.java) { it.calc(customerId, rate) }.execute()
```

<!-- region: ManualKotlinFunctionTest.kt#usage-function -->
```kotlin
// a database function declared with @SqlFunction, used in a condition
val discounted = qb.from(Order::class.java).where { OrderFns.discount(it.price)!! > 100 }.toList()
```

<a id="usage-spring"></a>
### 与 Spring Data JPA 集成

<!-- region: ManualKotlinRepositoryTest.kt#usage-spring -->
```kotlin
// interface KtMemberRepository : JpaRepository<Member, Long>, LambdaQlExecutor<Member>
val active: List<Member> = repository.findAll { it.isActive }
val page: Page<Member> = repository.findAll({ it.isActive }, PageRequest.of(0, 20, Sort.by("name")))
```

示例代码：[`ManualSharedTest.java`](https://github.com/lambdaql/lambdaql/blob/main/query/src/test/java/org/lambdaql/query/ManualSharedTest.java)（`usage-select`）、[`ManualKotlinSharedTest.kt`](https://github.com/lambdaql/lambdaql/blob/main/query/src/test/kotlin/org/lambdaql/query/ManualKotlinSharedTest.kt)（`usage-select`、`usage`）、[`ManualKotlinRepositoryTest.kt`](https://github.com/lambdaql/lambdaql/blob/main/spring-data-jpa/src/test/kotlin/org/lambdaql/spring/ManualKotlinRepositoryTest.kt)（`usage-spring`）、[`ManualKotlinSubqueryTest.kt`](https://github.com/lambdaql/lambdaql/blob/main/query/src/test/kotlin/org/lambdaql/query/ManualKotlinSubqueryTest.kt)（`usage-subquery`）、[`ManualKotlinSelectTest.kt`](https://github.com/lambdaql/lambdaql/blob/main/query/src/test/kotlin/org/lambdaql/query/ManualKotlinSelectTest.kt)（`usage-cte`）、[`ManualKotlinDmlTest.kt`](https://github.com/lambdaql/lambdaql/blob/main/query/src/test/kotlin/org/lambdaql/query/ManualKotlinDmlTest.kt)（`usage-upsert`）、[`KotlinKeysetPagingTest.kt`](https://github.com/lambdaql/lambdaql/blob/main/query/src/test/kotlin/org/lambdaql/query/KotlinKeysetPagingTest.kt)（`usage-keyset`）、[`ManualKotlinProcedureTest.kt`](https://github.com/lambdaql/lambdaql/blob/main/query/src/test/kotlin/org/lambdaql/query/ManualKotlinProcedureTest.kt)（`usage-procedure`）、[`ManualKotlinFunctionTest.kt`](https://github.com/lambdaql/lambdaql/blob/main/query/src/test/kotlin/org/lambdaql/query/ManualKotlinFunctionTest.kt)（`usage-function`）。

<a id="comparison-with-other-approaches"></a>
## 与其他方式的比较

| | JPQL / HQL 字符串 | JPA Criteria API | QueryDSL | lambdaQL |
|---|---|---|---|---|
| 查询的编写方式 | 字符串中的文本 | Java 构建器对象 | 生成的 Q 类 | Lambda 表达式 |
| 编译器检查 | ❌（由 Hibernate 在运行时检查） | ✅ | ✅ | ✅ |
| 需要生成代码 | ❌ | 可选（静态元模型） | ✅（Q 类） | ❌ |
| IDE 中重命名安全 | ❌ | 使用静态元模型时 | ✅ | ✅ |
| 外观 | SQL | Java 构建器代码 | 类似 SQL 的 Java 方法 | 类似 SQL 的 Java / Kotlin Lambda 表达式 |
| Kotlin | 字符串 | 可用，但冗长 | 可用 | 支持 |

<a id="next"></a>
## 下一步

- 2. 入门：构建 lambdaQL 并编写第一个查询。[Java](java/02-getting-started.md) | [Kotlin](kotlin/02-getting-started.md)
- [手册首页](README.md)
