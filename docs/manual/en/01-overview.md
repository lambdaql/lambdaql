<a id="1-overview"></a>
# 1. Overview

[Manual home](README.md) | Tracks: [Java](java/README.md) | [Kotlin](kotlin/README.md) | Next: 2. Getting started ([Java](java/02-getting-started.md) | [Kotlin](kotlin/02-getting-started.md))

This page is for both languages. It shows code in separate **Java** and **Kotlin** sections.

<a id="what-is-lambdaql"></a>
## What is lambdaQL?

lambdaQL is a query library for Java and Kotlin that runs on top of JPA and Hibernate.

- lambdaQL expresses and writes JPA queries with **lambda expressions**.
- It does not run the lambda expression parts. It **analyzes them and converts them into a query**.
- lambdaQL turns the methods and the results of the lambda expressions into an **HQL (JPQL)** query.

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
### HQL (the same for both languages)

```
select e0 from Order e0 left join e0.customer j1
where (e0.status = 1 or j1.name = 'Kim') and e0.price > :p1
```

**SQL by database**

<!-- sql: overview-first -->
```sql
-- H2, MariaDB, MySQL, PostgreSQL, Oracle (same)
select …
from orders o1_0
left join customers c1_0 on c1_0.id=o1_0.customer_id
where (o1_0.status=1 or c1_0.name='Kim') and o1_0.price>?
```

- The two `where` calls are combined with `AND`.
- The constant `"Kim"` is written into the query as a literal, and the captured `minPrice` becomes a bind parameter (`:p1`).
- When you use a property of an associated entity in `where`, like `o.getCustomer().getName()`, lambdaQL joins the customer table.
  If an order without a customer can match the condition, it is a `left join`. If it cannot match, it is an inner `join`.
  - In the example above, an order with status 1 matches even without a customer, so it is a `left join`. 
  - If the only where condition is `o.getCustomer().getName().equals("Kim")`, it is an inner `join`.

A lambda expression looks like normal Java or Kotlin code.
But in lambdaQL, a lambda expression is a **query language** written in Java or Kotlin syntax.
`o.getCustomer().getName()` (`it.customer?.name` in Kotlin) does not call a getter. It is **evaluated as a column name**.

Example code: [`ManualSharedTest.java`](https://github.com/lambdaql/lambdaql/blob/main/query/src/test/java/org/lambdaql/query/ManualSharedTest.java) (`overview-first`), [`ManualKotlinSharedTest.kt`](https://github.com/lambdaql/lambdaql/blob/main/query/src/test/kotlin/org/lambdaql/query/ManualKotlinSharedTest.kt) (`overview-first`).

<a id="why-lambdaql"></a>
## Why lambdaQL?

| Goal | How lambdaQL does it |
|---|---|
| Type safety | The compiler checks the lambda expressions. When you rename a property in the IDE, the name in the query changes too. |
| No generated code | You do not need a metamodel generator or Q-classes. lambdaQL uses the JPA Metamodel that Hibernate already has at run time. |
| Familiar syntax | You use what you already know: `==`, `&&`, `\|\|`, `!`, getters or properties, and method calls. |
| Safe values | Captured values and computed values always become bind parameters. Only constants compiled into the code are written into the query text (single quotes are escaped). |
| Analyze and convert the lambda expression | lambdaQL analyzes the lambda expression parts without running them. It does not create entity objects and does not call getters, so it can build intuitive queries. |

<a id="how-it-works-5-steps"></a>
## How it works (5 steps)

```
 your lambda ──► 1. find body ──► 2. read bytecode ──► 3. rebuild condition
                                                              │
     result ◄── 5. run with Hibernate ◄── 4. build HQL ◄──────┘
```

| Step | What it does |
|---|---|
| 1. Find the lambda expression body | lambdaQL finds where the body of the lambda expression is compiled and the values that the lambda expression captures. |
| 2. Read the bytecode opcodes | lambdaQL reads the compiled code (bytecode opcodes) of the lambda expression body found in step 1. It does not run the code. It uses ASM on Java 21 to 23, and the JDK's `java.lang.classfile` on Java 24 or later. |
| 3. Rebuild the condition | Java and Kotlin compile `&&`, `\|\|` and `!` into jump opcodes. lambdaQL rebuilds the original logic tree from these jump opcodes. |
| 4. Build the HQL | Getters and properties become JPA property paths (`o.getPrice()` or `it.price` → `e0.price`). Constants in the lambda expression become literals, and captured values become parameters (`:p1`). |
| 5. Run | lambdaQL binds the parameters and runs the HQL with Hibernate. The analysis result of each lambda expression is cached, so the bytecode opcodes are read only once. |

lambdaQL caches the analysis result per lambda expression, so it reads and analyzes the bytecode opcodes only once.   
The first call in a new JVM takes about 26 ms longer than JPQL because of the lambda expression analysis. After that, the cost added to each query is very small, about 0.5 to 3 µs (measured on H2, [benchmark](../../design/BENCHMARK.md)).


A Kotlin lambda expression literal that you pass to lambdaQL is compiled into the same kind of serializable lambda expression as a Java lambda expression.
So one engine can read both languages.

<a id="usage-examples"></a>
## Usage examples

<a id="usage-select"></a>
### Select (`select`)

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

The examples below are in Kotlin only. The Java examples are in each chapter of the [Java track](java/README.md).

<a id="usage-join-and-dml"></a>
### Join, update, delete and insert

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

<a id="usage-spring"></a>
### Spring Data JPA

<!-- region: ManualKotlinRepositoryTest.kt#usage-spring -->
```kotlin
// interface KtMemberRepository : JpaRepository<Member, Long>, LambdaQlExecutor<Member>
val active: List<Member> = repository.findAll { it.isActive }
val page: Page<Member> = repository.findAll({ it.isActive }, PageRequest.of(0, 20, Sort.by("name")))
```

Example code: [`ManualSharedTest.java`](https://github.com/lambdaql/lambdaql/blob/main/query/src/test/java/org/lambdaql/query/ManualSharedTest.java) (`usage-select`), [`ManualKotlinSharedTest.kt`](https://github.com/lambdaql/lambdaql/blob/main/query/src/test/kotlin/org/lambdaql/query/ManualKotlinSharedTest.kt) (`usage-select`, `usage`), [`ManualKotlinRepositoryTest.kt`](https://github.com/lambdaql/lambdaql/blob/main/spring-data-jpa/src/test/kotlin/org/lambdaql/spring/ManualKotlinRepositoryTest.kt) (`usage-spring`).

<a id="comparison-with-other-approaches"></a>
## Comparison with other approaches

| | JPQL / HQL strings | JPA Criteria API | QueryDSL | lambdaQL |
|---|---|---|---|---|
| How you write a query | Text in a string | Java builder objects | Generated Q-classes | Lambda expressions |
| Compiler checks | ❌ (Hibernate checks at run time) | ✅ | ✅ | ✅ |
| Needs generated code | ❌ | Optional (static metamodel) | ✅ (Q-classes) | ❌ |
| Safe for IDE renames | ❌ | With the static metamodel | ✅ | ✅ |
| Looks like | SQL | Java builder code | SQL-like Java methods | SQL-like Java / Kotlin lambda expressions |
| Kotlin | Strings | Works, but verbose | Works | Supported |

<a id="next"></a>
## Next

- 2. Getting started: build lambdaQL and write your first query. [Java](java/02-getting-started.md) | [Kotlin](kotlin/02-getting-started.md)
- [Manual home](README.md)
