# lambdaQL

**Manual:** [English](docs/manual/en/README.md) | [한국어](docs/manual/ko/README.md) | [日本語](docs/manual/ja/README.md) | [简体中文](docs/manual/zh/README.md)

## What is lambdaQL?

lambdaQL is a query library for Java and Kotlin that runs on top of JPA and Hibernate.

- lambdaQL expresses and writes JPA queries with **lambda expressions**.
- It does not run the lambda expression parts. It **analyzes them and converts them into a query**.
- lambdaQL turns the methods and the results of the lambda expressions into an **HQL (JPQL)** query.

### Java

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

```kotlin
val minPrice = 100.0

val q = qb.from(Order::class.java)
    .where { it.status.toInt() == 1 || it.customer!!.name == "Kim" }
    .where { it.price > minPrice }
assertEquals("select e0 from Order e0 left join e0.customer j1"
    + " where (e0.status = 1 or j1.name = 'Kim') and e0.price > :p1", q.toHql().hql())
val rows = q.toList()
```

### HQL (the same for both languages)

```
select e0 from Order e0 left join e0.customer j1
where (e0.status = 1 or j1.name = 'Kim') and e0.price > :p1
```

**SQL by database**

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

## Why lambdaQL?

| Goal | How lambdaQL does it |
|---|---|
| Type safety | The compiler checks the lambda expressions. When you rename a property in the IDE, the name in the query changes too. |
| No generated code | You do not need a metamodel generator or Q-classes. lambdaQL uses the JPA Metamodel that Hibernate already has at run time. |
| Familiar syntax | You use what you already know: `==`, `&&`, `\|\|`, `!`, getters or properties, and method calls. |
| Safe values | Captured values and computed values always become bind parameters. Only constants compiled into the code are written into the query text (single quotes are escaped). |
| Analyze and convert the lambda expression | lambdaQL analyzes the lambda expression parts without running them. It does not create entity objects and does not call getters, so it can build intuitive queries. |

## Usage examples

### Select (`select`)

#### Java

```java
List<OrderView> views = qb.from(Order.class)
        .where(o -> o.isActive())
        .orderBy(o -> desc(o.getPrice()))
        .select(o -> new OrderView(o.getId(), o.getPrice()))
        .toList();
```

#### Kotlin

```kotlin
val views = qb.from(Order::class.java)
    .where { it.isActive }
    .orderBy { o -> desc(o.price) }
    .select { OrderView(it.id, it.price) }
    .toList()
```

### Join, update, delete and insert

#### Java

```java
// join: an entity compared with an entity is compared by the id
List<Order> kimOrders = qb.from(Order.class)
        .join(Customer.class, (o, c) -> o.getCustomer() == c)
        .where((o, c) -> c.getName().equals("Kim"))
        .toList();

// update, delete, insert
int changed = qb.update(Order.class).set(o -> o.setStatus((short) 2)).where(o -> o.getStatus() == 1).execute();
int deleted = qb.delete(Order.class).where(o -> o.getStatus() == 3).execute();
int inserted = qb.insert(Customer.class).values(c -> { c.setId(3); c.setName("Park"); }).execute();
```

#### Kotlin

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

### Subquery

#### Java

```java
// orders without items: a subquery written with sub.from(...)
List<Order> noItems = qb.from(Order.class)
        .where((o, sub) -> !sub.from(Item.class).where(i -> i.getOrder() == o).exists())
        .toList();
```

#### Kotlin

```kotlin
// orders without items: a subquery written with sub.from(...)
val noItems = qb.from(Order::class.java)
    .where { o, sub -> !sub.from(Item::class.java).where { i -> i.order == o }.exists() }
    .toList()
```

### Group by and CTE

#### Java

```java
// group by, then a CTE (with) that the outer query reads like a table
ValueQuery<Stat> totals = qb.from(Order.class)
        .where(o -> o.getCustomer() != null)
        .groupBy(o -> o.getCustomer().getId())
        .select(o -> new Stat(o.getCustomer().getId(), Agg.count(), Agg.sum(o.getPrice())));
List<Stat> regulars = qb.from(qb.with(totals)).where(r -> r.cnt() >= 2).toList();
```

#### Kotlin

```kotlin
// group by, then a CTE (with) that the outer query reads like a table
val totals = qb.from(Order::class.java)
    .where { it.customer != null }
    .groupBy { it.customer?.id }
    .select { CustomerTotal(it.customer?.id, Agg.count(), Agg.sum(it.price)) }
val regulars = qb.from(qb.with(totals)).where { r -> r.cnt >= 2 }.toList()
```

### Upsert

#### Java

```java
// upsert: insert the row, or update the row with the same @Id
int saved = qb.upsert(Archive.class).values(a -> { a.setId(200L); a.setPrice(3.0); }).execute();
```

#### Kotlin

```kotlin
// upsert: insert the row, or update the row with the same @Id
val saved = qb.upsert(Archive::class.java).values { it.id = 200L; it.price = 3.0 }.execute()
```

### Keyset paging

#### Java

```java
// keyset paging: the next page starts after the last row of the page before
List<Order> nextPage = qb.from(Order.class).orderBy(o -> asc(o.getPrice())).after(page1.getLast()).limit(20).toList();
```

#### Kotlin

```kotlin
// keyset paging: the next page starts after the last row of the page before
val nextPage = qb.from(Order::class.java).orderBy { o -> asc(o.price) }.after(page1.last()).limit(20).toList()
```

### Procedures and database functions

#### Java

```java
// a stored procedure declared as a method of an interface with @SqlProcedure
Double calculated = qb.call(OrderProcs.class, p -> p.calc(customerId, rate)).execute();
```

#### Kotlin

```kotlin
// a stored procedure declared as a method of an interface with @SqlProcedure
val calculated: Double? = qb.call(OrderProcs::class.java) { it.calc(customerId, rate) }.execute()
```

#### Java

```java
// a database function declared with @SqlFunction, used in a condition
List<Order> discounted = qb.from(Order.class).where(o -> OrderFns.discount(o.getPrice()) > 100).toList();
```

#### Kotlin

```kotlin
// a database function declared with @SqlFunction, used in a condition
val discounted = qb.from(Order::class.java).where { OrderFns.discount(it.price)!! > 100 }.toList()
```

### Spring Data JPA

#### Java

```java
// interface MemberRepository extends JpaRepository<Member, Long>, LambdaQlExecutor<Member>
List<Member> active = repository.findAll(m -> m.isActive());
Page<Member> page = repository.findAll(m -> m.isActive(), PageRequest.of(0, 20, Sort.by("name")));
```

#### Kotlin

```kotlin
// interface KtMemberRepository : JpaRepository<Member, Long>, LambdaQlExecutor<Member>
val active: List<Member> = repository.findAll { it.isActive }
val page: Page<Member> = repository.findAll({ it.isActive }, PageRequest.of(0, 20, Sort.by("name")))
```

## Comparison with other approaches

| | JPQL / HQL strings | JPA Criteria API | QueryDSL | lambdaQL |
|---|---|---|---|---|
| How you write a query | Text in a string | Java builder objects | Generated Q-classes | Lambda expressions |
| Compiler checks | ❌ (Hibernate checks at run time) | ✅ | ✅ | ✅ |
| Needs generated code | ❌ | Optional (static metamodel) | ✅ (Q-classes) | ❌ |
| Safe for IDE renames | ❌ | With the static metamodel | ✅ | ✅ |
| Looks like | SQL | Java builder code | SQL-like Java methods | SQL-like Java / Kotlin lambda expressions |
| Kotlin | Strings | Works, but verbose | Works | Supported |

## Supported environment

| Item | Version |
|---|---|
| Java | 21 or later |
| Kotlin | 2.x or later |
| Hibernate ORM | 6.6 or 7.4 (tested with 6.6.53 and 7.4.13) |
| Verified databases | H2 2.3, MariaDB 10.11, MySQL 8.4, PostgreSQL 17, Oracle 23.26 (23ai) |
| Spring Boot (optional) | 3.5 or 4.1 (tested with 3.5.16 and 4.1.2). See [13. Spring Boot 3 and 4](docs/manual/en/13-spring-boot-versions.md) |

## Getting started

The artifacts are on Maven Central (groupId `io.github.lambdaql`).

| Artifact | Use it when |
|---|---|
| `lambdaql` | JPA (Hibernate 6.6 or 7.4) without Spring |
| `lambdaql-spring-boot-starter-boot4` | Spring Boot 4 |
| `lambdaql-spring-boot-starter-boot3` | Spring Boot 3 |
| `lambdaql-spring-data-jpa` | Spring Data JPA without Spring Boot |

The Spring artifacts bring in `lambdaql` too.

Gradle (Groovy DSL):

```groovy
dependencies {
    implementation 'io.github.lambdaql:lambdaql:1.0.0'
    // or, with Spring Boot 4
    implementation 'io.github.lambdaql:lambdaql-spring-boot-starter-boot4:1.0.0'
}
```

Gradle (Kotlin DSL):

```kotlin
dependencies {
    implementation("io.github.lambdaql:lambdaql:1.0.0")
}
```

Maven:

```xml
<dependency>
  <groupId>io.github.lambdaql</groupId>
  <artifactId>lambdaql</artifactId>
  <version>1.0.0</version>
</dependency>
```

Then write the first query: [Java](docs/manual/en/java/02-getting-started.md) | [Kotlin](docs/manual/en/kotlin/02-getting-started.md).
For the Spring setup, see [12. Spring Data JPA](docs/manual/en/java/12-spring-data-jpa.md) and [13. Spring Boot 3 and 4](docs/manual/en/13-spring-boot-versions.md).
For the whole manual, see the [manual home](docs/manual/en/README.md).

## License

[Apache License 2.0](LICENSE)
