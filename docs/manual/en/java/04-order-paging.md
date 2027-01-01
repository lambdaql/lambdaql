<a id="4-sorting-and-paging-java"></a>
# 4. Sorting and paging (Java)

[Java track](README.md) | [Manual home](../README.md) | Previous: [3. Conditions (`where`)](03-where.md) | Next: [5. Subqueries](05-subquery.md) | [Kotlin version of this page](../kotlin/04-order-paging.md)

Common pages: [1. Overview](../01-overview.md) · [11. Errors and languages](../11-errors-and-languages.md)

---

<a id="41-one-lambda-for-the-whole-sort"></a>
## 4.1 One lambda expression for the whole sort

You write the sort as **one lambda expression**. The lambda expression takes the entity and describes the keys and directions with the sort functions of the class `By`.
Chain `desc(...)` and `asc(...)` to add keys.

<!-- region: ManualJavaSortTest.java#sort-overview -->
```java
import static org.lambdaql.query.By.desc;

OrderedSelectQuery<Order> page = qb.from(Order.class)
        .where(o -> o.isActive())
        .orderBy(o -> desc(o.getPrice()).asc(o.getCustomer().getName()).asc(o.getId()))
        .limit(2).offset(2);
assertEquals("select e0 from Order e0 left join e0.customer j1 where e0.active = true"
        + " order by e0.price desc, j1.name asc nulls first, e0.id asc", page.toHql().hql());
List<Order> rows = page.toList();
```

- The sort functions are static methods of `By`: `asc(key)`, `desc(key)`, `asc(key, Nulls.FIRST)`, `desc(key, Nulls.LAST)`, `sort(key, Direction)`.
- lambdaQL does not call the sort lambda expression. It analyzes its bytecode opcodes. The sort functions only describe the order. If you call them outside a sort lambda expression, you get an `IllegalStateException` (`LQL-4046`).

The string in `assertEquals` is the HQL that lambdaQL builds.
The examples in this chapter return rows on H2, MariaDB, MySQL, PostgreSQL and Oracle in the same order as the same sort applied in Java.
`price` (`double`), `status` (`short`) and `id` cannot be NULL, so the HQL has no `nulls` part. Keys that can be NULL (`description`, `updateAt`, the customer `name`) get `nulls first` or `nulls last` (see [4.4](#44-null-ordering-is-the-same-on-every-database)).

<!-- region: SortQueryTest.java#sort-basic -->
```java
RenderedQuery q = qb.from(Order.class)
        .where(o -> o.isActive())
        .orderBy(o -> desc(o.getPrice()).asc(o.getId()))
        .toHql();
// price and id can never be NULL, so there is no "nulls" part
assertEquals("select e0 from Order e0 where e0.active = true order by e0.price desc, e0.id asc", q.hql());
```

**SQL by database**

<!-- sql: sort-basic -->
```sql
-- H2, MariaDB, MySQL, PostgreSQL, Oracle (same)
select …
from orders o1_0
where o1_0.active=true
order by o1_0.price desc,o1_0.id
```

`toHql()` returns the HQL without running the query. `toList()` runs the query.

Example code: [`ManualJavaSortTest.java`](https://github.com/lambdaql/lambdaql/blob/main/query/src/test/java/org/lambdaql/query/ManualJavaSortTest.java) (`sort-overview`), [`SortQueryTest.java`](https://github.com/lambdaql/lambdaql/blob/main/query/src/test/java/org/lambdaql/query/SortQueryTest.java) (`sort-basic`).

<a id="42-the-short-forms-one-key"></a>
## 4.2 The short forms (one key)

If there is only one key, you can return just the key without a sort function.

| Java | HQL |
|---|---|
| `orderBy(o -> o.getPrice())` | `order by e0.price asc nulls first` |
| `orderBy(o -> o.getUpdateAt(), Direction.DESC)` | `order by e0.updateAt desc nulls last` |
| `orderBy(Order::getPrice)` | `order by e0.price asc nulls first` |
| `orderBy(Order::getPrice, Direction.DESC)` | `order by e0.price desc nulls last` |

Without a `Direction`, the short forms sort in ascending order (`ASC`).

Use the `Direction` argument only with one key. If you use a sort function together with a `Direction` argument, like `orderBy(o -> desc(o.getPrice()), Direction.ASC)`, it is rejected with `LQL-3069`. If you need to take the direction as an argument, write `orderBy(o -> sort(o.getPrice(), direction))`.

You can use a method reference anywhere one key is used. The method reference must be a getter of the entity, like `Order::getPrice`. Static methods, methods with arguments and references bound to an object are rejected.

In the example entity, `price` is a `double`, so there is no `nulls` part:

<!-- region: SortQueryTest.java#sort-key -->
```java
assertEquals("select e0 from Order e0 order by e0.price asc",
        qb.from(Order.class).orderBy(o -> o.getPrice()).toHql().hql());
assertEquals("select e0 from Order e0 order by e0.price desc",
        qb.from(Order.class).orderBy(Order::getPrice, Direction.DESC).toHql().hql());
```

**SQL by database**

<!-- sql: sort-key -->
```sql
-- H2, MariaDB, MySQL, PostgreSQL, Oracle (same)
select …
from orders o1_0
order by o1_0.price
```

<!-- sql: sort-key#2 -->
```sql
-- H2, MariaDB, MySQL, PostgreSQL, Oracle (same)
select …
from orders o1_0
order by o1_0.price desc
```

Example code: [`SortQueryTest.java`](https://github.com/lambdaql/lambdaql/blob/main/query/src/test/java/org/lambdaql/query/SortQueryTest.java) (`sort-key`).

<a id="43-direction"></a>
## 4.3 `Direction`

`Direction` has six values.

| Value | Meaning | NULL position |
|---|---|---|
| `ASC` | Ascending | NULL **first** (default policy) |
| `DESC` | Descending | NULL **last** (default policy) |
| `ASC_NULLS_FIRST` | Ascending | NULL first. The same as `ASC` |
| `ASC_NULLS_LAST` | Ascending | NULL last |
| `DESC_NULLS_FIRST` | Descending | NULL first |
| `DESC_NULLS_LAST` | Descending | NULL last. The same as `DESC` |

`Direction` also has two helper methods.

- `Direction.parse(text)` reads a direction from text such as a request parameter. Case does not matter, and `-`, `_` and spaces are treated the same: `Direction.parse("desc-nulls-last")` is `DESC_NULLS_LAST`. Unknown text throws `IllegalArgumentException`.
- `reversed()` returns the opposite direction. The NULL position is flipped too, so the whole order is reversed: `ASC.reversed()` is `DESC`, and `ASC_NULLS_LAST.reversed()` is `DESC_NULLS_FIRST`.

**To choose the NULL position**, use the enum `Nulls` as the second argument: `asc(key, Nulls.LAST)`, `desc(key, Nulls.FIRST)`.
`Nulls.FIRST` means "NULL first", and `Nulls.LAST` means "NULL last".
Without the second argument, `asc(key)` and `desc(key)` use the default NULL policy (see [4.4](#44-null-ordering-is-the-same-on-every-database)).

| What you write | Same meaning |
|---|---|
| `asc(key)` | `ASC` (NULL first, default policy) |
| `desc(key)` | `DESC` (NULL last, default policy) |
| `asc(key, Nulls.FIRST)` | `ASC_NULLS_FIRST` |
| `asc(key, Nulls.LAST)` | `ASC_NULLS_LAST` |
| `desc(key, Nulls.FIRST)` | `DESC_NULLS_FIRST` |
| `desc(key, Nulls.LAST)` | `DESC_NULLS_LAST` |

`description` is a `String` that can be NULL, and `id` cannot be NULL:

<!-- region: SortQueryTest.java#sort-nulls -->
```java
// default: asc puts NULL first, desc puts NULL last (the same on every database)
assertEquals("select e0 from Order e0 order by e0.description asc nulls first, e0.id asc",
        qb.from(Order.class).orderBy(o -> asc(o.getDescription()).asc(o.getId())).toHql().hql());
// the second argument chooses: true = NULL first, false = NULL last
assertEquals("select e0 from Order e0 order by e0.description asc nulls last, e0.id asc",
        qb.from(Order.class).orderBy(o -> asc(o.getDescription(), Nulls.LAST).asc(o.getId())).toHql().hql());
assertEquals("select e0 from Order e0 order by e0.description desc nulls first, e0.id asc",
        qb.from(Order.class).orderBy(o -> desc(o.getDescription(), Nulls.FIRST).asc(o.getId())).toHql().hql());
```

**SQL by database**

<!-- sql: sort-nulls -->
```sql
-- H2, MariaDB, MySQL
select …
from orders o1_0
order by o1_0.description,o1_0.id

-- PostgreSQL, Oracle
select …
from orders o1_0
order by o1_0.description asc nulls first,o1_0.id
```

<!-- sql: sort-nulls#2 -->
```sql
-- H2
select …
from orders o1_0
order by o1_0.description asc nulls last,o1_0.id

-- MariaDB, MySQL
select …
from orders o1_0
order by case when (o1_0.description) is null then 1 else 0 end,o1_0.description,o1_0.id

-- PostgreSQL, Oracle
select …
from orders o1_0
order by o1_0.description,o1_0.id
```

<!-- sql: sort-nulls#3 -->
```sql
-- H2
select …
from orders o1_0
order by o1_0.description desc nulls first,o1_0.id

-- MariaDB, MySQL
select …
from orders o1_0
order by case when (o1_0.description) is null then 0 else 1 end,o1_0.description desc,o1_0.id

-- PostgreSQL, Oracle
select …
from orders o1_0
order by o1_0.description desc,o1_0.id
```

You can see the NULL policy in the SQL. H2 and MariaDB leave out the clause when it is the same as their default. Oracle's default is the opposite, so it writes `asc nulls first` / `desc nulls last`. MariaDB has no `NULLS` syntax, so a position that is not the default is sorted first by `case when … is null then … end`.

**When the direction comes from a variable**, use `sort(key, direction)` with a captured `Direction`.

<!-- region: ManualJavaSortTest.java#sort-direction -->
```java
// the second argument: false = NULL last
OrderedSelectQuery<Order> nullsLast = qb.from(Order.class)
        .orderBy(o -> desc(o.getDescription(), Nulls.LAST).asc(o.getId()));
assertEquals("select e0 from Order e0 order by e0.description desc nulls last, e0.id asc",
        nullsLast.toHql().hql());
// a direction from a variable: the ternary runs outside the lambda
Direction dir = newestFirst ? Direction.DESC : Direction.ASC;
OrderedSelectQuery<Order> newest = qb.from(Order.class)
        .orderBy(o -> sort(o.getUpdateAt(), dir).asc(o.getId()));   // dir is read on every call
assertEquals("select e0 from Order e0 order by e0.updateAt desc nulls last, e0.id asc", newest.toHql().hql());
```

The ternary operator `newestFirst ? ... : ...` is fine here, because it runs **outside** the lambda expression.

<!-- region: SortQueryTest.java#sort-dynamic -->
```java
Direction dir = Direction.parse(text);           // for example from a request parameter
OrderedSelectQuery<Order> q = qb.from(Order.class)
        .orderBy(o -> sort(o.getDescription(), dir).asc(o.getId()));
```

**SQL by database**

<!-- sql: sort-dynamic -->
```sql
-- H2, MariaDB, MySQL
select …
from orders o1_0
order by o1_0.description desc,o1_0.id

-- PostgreSQL, Oracle
select …
from orders o1_0
order by o1_0.description desc nulls last,o1_0.id
```

<!-- sql: sort-dynamic#2 -->
```sql
-- H2
select …
from orders o1_0
order by o1_0.description asc nulls last,o1_0.id

-- MariaDB, MySQL
select …
from orders o1_0
order by case when (o1_0.description) is null then 1 else 0 end,o1_0.description,o1_0.id

-- PostgreSQL, Oracle
select …
from orders o1_0
order by o1_0.description,o1_0.id
```

If `text` is `"desc"`, the HQL is `... order by e0.description desc nulls last, e0.id asc`.
If `text` is `"asc_nulls_last"`, it is `... order by e0.description asc nulls last, e0.id asc`.
The lambda expression is analyzed only once. `dir` is read each time the query runs. If the direction is `null`, an exception is thrown when the query runs.

Example code: [`SortQueryTest.java`](https://github.com/lambdaql/lambdaql/blob/main/query/src/test/java/org/lambdaql/query/SortQueryTest.java) (`sort-nulls`, `sort-dynamic`), [`ManualJavaSortTest.java`](https://github.com/lambdaql/lambdaql/blob/main/query/src/test/java/org/lambdaql/query/ManualJavaSortTest.java) (`sort-direction`).

<a id="44-null-ordering-is-the-same-on-every-database"></a>
## 4.4 NULL ordering is the same on every database

Each database puts NULL in a different place.

| | H2 | MariaDB | Oracle |
|---|---|---|---|
| `ASC` default | NULL first | NULL first | NULL **last** |
| `DESC` default | NULL last | NULL last | NULL **first** |
| `NULLS FIRST/LAST` in SQL | Supported | **Not supported (syntax error)** | Supported |

lambdaQL solves this with one policy: **NULL is the smallest value.**

- `ASC` = `ASC_NULLS_FIRST`
- `DESC` = `DESC_NULLS_LAST`

This is the same as Java's `Comparator.nullsFirst(Comparator.naturalOrder())`.
With this policy, all three databases return the same order (for numbers and dates).

**How lambdaQL writes it.** For keys that can be NULL, lambdaQL always writes the NULL position in the HQL. Example: `e0.description asc nulls first`.
Keys that cannot be NULL (primitive columns such as `double`, or the `@Id`) have no `nulls` part.
A column after an association becomes NULL when there is no association (there can be orders without a customer), so it gets the part. It does not get the part when every association step of the path is required (`optional = false`) and the value cannot be NULL.

Then Hibernate writes the SQL for each database. It leaves out the clause when it is the same as the database default.
MariaDB has no `NULLS` syntax, so Hibernate writes a position that is not the default as a `CASE` expression.

The generated SQL:

| What you write | H2 | MariaDB | Oracle |
|---|---|---|---|
| `asc(key)`, `desc(key)` (`ASC`, `DESC`) | No extra clause (already the default) | No extra clause | Adds `nulls first` / `nulls last` |
| A NULL position that is the same as the database default (`asc(key, Nulls.X)`, `desc(key, Nulls.X)`, `*_NULLS_*`) | No extra clause | No extra clause | No extra clause |
| A NULL position that is **not** the database default | `nulls first/last` | Hibernate writes `case when x is null ...` | `nulls first/last` |
| A key that cannot be NULL (any direction) | No extra clause | No extra clause | No extra clause |

> [!TIP]
> On MariaDB, `asc(key, Nulls.LAST)` (`ASC_NULLS_LAST`) and `desc(key, Nulls.FIRST)` (`DESC_NULLS_FIRST`) become a `CASE` expression. The database cannot use an index for this sort. When possible, use `asc(key)` / `desc(key)`.

<a id="45-what-a-sort-key-can-be"></a>
## 4.5 What a sort key can be

| Key | Allowed | Notes |
|---|---|---|
| A column: `o.getPrice()` | Allowed | |
| A to-one path: `o.getCustomer().getName()` | Allowed | `left join` (an inner join for a required association), see below |
| A `@Lob` column | Allowed | Oracle rejects it. `LQL-5010` at `DEBUG` level, see below |
| An enum column with `@Enumerated(EnumType.STRING)` | Allowed | Sorted by name (not by declaration order). `LQL-5011` at `DEBUG` level, see below |
| Arithmetic: `o.getPrice() * 2`, `+`, `-` | Allowed | See the example below |
| A widening conversion (`short` to `long` and others) | Allowed | Sorted by the column without a conversion. See the example below |
| A value that does not use the entity: `asc(1)`, a captured value | **Rejected** | See [4.6](#46-rules-for-the-lambda-body) |
| A function on a column: `lower(name)` | Not supported | |

Even if an entity class implements `Comparable`, lambdaQL rejects it as a key when it reads the lambda expression.

An arithmetic key is sorted by the expression as it is. A widening conversion (`(long) o.getStatus()`) disappears from the HQL, and the sort is by the column.

<!-- region: ManualJavaSortTest.java#sort-arith -->
```java
// arithmetic on columns
OrderedSelectQuery<Order> doubled = qb.from(Order.class)
        .orderBy(o -> desc(o.getPrice() * 2).asc(o.getId()));
assertEquals("select e0 from Order e0 order by (e0.price * 2.0) desc, e0.id asc", doubled.toHql().hql());
// a widening conversion (short to long)
OrderedSelectQuery<Order> widened = qb.from(Order.class)
        .orderBy(o -> asc((long) o.getStatus()).asc(o.getId()));
assertEquals("select e0 from Order e0 order by e0.status asc, e0.id asc", widened.toHql().hql());
```

**Association paths use `left join`.** The simple HQL path `order by o.customer.name` becomes an inner join on all three databases. Orders without a customer disappear.
lambdaQL adds a `left join` instead. Orders without a customer stay in the result. For those orders `j1.name` is NULL, so they come first with `asc`.

<!-- region: SortQueryTest.java#sort-path -->
```java
RenderedQuery q = qb.from(Order.class)
        .orderBy(o -> asc(o.getCustomer().getName()).asc(o.getId()))
        .toHql();
// a path used only for sorting is a LEFT JOIN: the order without a customer stays
assertEquals("select e0 from Order e0 left join e0.customer j1 order by j1.name asc nulls first, e0.id asc", q.hql());
```

**SQL by database**

<!-- sql: sort-path -->
```sql
-- H2, MariaDB, MySQL
select …
from orders o1_0
left join customers c1_0 on c1_0.id=o1_0.customer_id
order by c1_0.name,o1_0.id

-- PostgreSQL, Oracle
select …
from orders o1_0
left join customers c1_0 on c1_0.id=o1_0.customer_id
order by c1_0.name asc nulls first,o1_0.id
```

**Required associations use an inner join.** An association mapped with `optional = false` (for example `@ManyToOne(optional = false)`) always has a target, so an inner join does not lose rows.
If the step before is an optional association, or the path starts at an entity joined with `leftJoin`, the required association is a `left join` too. This keeps the rows where the step before has no target.
So such an association uses `join` even in a path used only in the sort or the select. Other associations use `left join` as above.
If every association step of the path is required and the value cannot be NULL, the sort does not get `nulls first/last` either.

`@ManyToOne(optional = false) Order order` of the example entity `OrderLine`:

<!-- region: MappingRulesTest.java#required-association -->
```java
// order is optional = false: a sort or select path through it cannot lose rows, so it is an inner join
OrderedSelectQuery<OrderLine> sorted = qb.from(OrderLine.class).orderBy(l -> asc(l.getOrder().getPrice()));
assertEquals("select e0 from OrderLine e0 join e0.order j1 order by j1.price asc", sorted.toHql().hql());
ValueQuery<Double> values = qb.from(OrderLine.class).select(l -> l.getOrder().getPrice());
assertEquals("select j1.price from OrderLine e0 join e0.order j1", values.toHql().hql());
// an association that can be missing keeps the left join (Order.customer)
assertEquals("select e0 from Order e0 left join e0.customer j1 order by j1.name asc nulls first",
        qb.from(Order.class).orderBy(o -> asc(o.getCustomer().getName())).toHql().hql());
```

**Sorting by a `@Lob` column.** When you use a `@Lob` column in `orderBy`, `distinct` or `groupBy`, H2 and MariaDB run it, but Oracle rejects it (ORA-22848, ORA-22849, measured). An `=` comparison works on all three databases.
lambdaQL does not change the query. It logs `LQL-5010` at `DEBUG` level, once per column and use.

`OrderLine.memo` is a `@Lob`:

<!-- region: MappingRulesTest.java#lob -->
```java
// memo is @Lob: H2 and MariaDB sort and group it, Oracle rejects it (ORA-22848, ORA-22849).
// lambdaQL keeps the query and logs LQL-5010 at DEBUG
qb.from(OrderLine.class).orderBy(l -> asc(l.getMemo())).toHql();
qb.from(OrderLine.class).groupBy(l -> l.getMemo()).select(l -> l.getMemo()).toHql();
qb.from(OrderLine.class).select(l -> l.getMemo()).distinct().toHql();
```

**Sorting by an `EnumType.STRING` enum.** For an enum column mapped with `@Enumerated(EnumType.STRING)`, the database sorts by the string order of the constant **names**. Java's enum comparison follows the declaration order, so the result order can differ.
lambdaQL does not change the query. It logs `LQL-5011` at `DEBUG` level, once per column. `ORDINAL` (or no `@Enumerated`) sorts by declaration order, so it is not logged.

<!-- region: MappingRulesTest.java#enum-string-sort -->
```java
// kind is @Enumerated(EnumType.STRING): the database sorts by name, Java by declaration order (LQL-5011, DEBUG)
assertEquals("select e0 from Order e0 order by e0.kind asc nulls first",
        qb.from(Order.class).orderBy(o -> asc(o.getKind())).toHql().hql());
```

The alias is shared with `where`. If `where` has already joined the same path, the sort uses that join.
The condition below is true only for orders that have a customer, so this join is an inner join, and orders without a customer are already left out (see [3.13](03-where.md#313-association-paths)).

<!-- region: SortQueryTest.java#sort-path-where -->
```java
String name = "Kim";
RenderedQuery q = qb.from(Order.class)
        .where(o -> o.getCustomer().getName().equals(name))
        .orderBy(o -> desc(o.getCustomer().getName()).desc(o.getPrice()))
        .toHql();
// the condition already joined the customer, so the sort uses the same inner join
assertEquals("select e0 from Order e0 join e0.customer j1 where j1.name = :p1"
        + " order by j1.name desc nulls last, e0.price desc", q.hql());
```

**SQL by database**

<!-- sql: sort-path-where -->
```sql
-- H2, MariaDB, MySQL
select …
from orders o1_0
join customers c1_0 on c1_0.id=o1_0.customer_id
where c1_0.name=?
order by c1_0.name desc,o1_0.price desc

-- PostgreSQL, Oracle
select …
from orders o1_0
join customers c1_0 on c1_0.id=o1_0.customer_id
where c1_0.name=?
order by c1_0.name desc nulls last,o1_0.price desc
```

Example code: [`ManualJavaSortTest.java`](https://github.com/lambdaql/lambdaql/blob/main/query/src/test/java/org/lambdaql/query/ManualJavaSortTest.java) (`sort-arith`), [`SortQueryTest.java`](https://github.com/lambdaql/lambdaql/blob/main/query/src/test/java/org/lambdaql/query/SortQueryTest.java) (`sort-path`, `sort-path-where`), [`MappingRulesTest.java`](https://github.com/lambdaql/lambdaql/blob/main/query/src/test/java/org/lambdaql/query/MappingRulesTest.java) (`required-association`, `lob`, `enum-string-sort`).

<a id="46-rules-for-the-lambda-body"></a>
## 4.6 Rules for the lambda expression body

The body must be **one key or a simple chain of `By` functions**.

<!-- region: ManualJavaSortTest.java#sort-body -->
```java
// allowed: a simple chain of by calls
assertEquals("select e0 from Order e0 order by e0.price desc, e0.id asc",
        qb.from(Order.class).orderBy(o -> desc(o.getPrice()).asc(o.getId())).toHql().hql());
// rejected: sort functions chosen by a condition (a condition inside one key is allowed)
LambdaQLException choice = assertThrows(LambdaQLException.class,
        () -> qb.from(Order.class).orderBy(o -> flag ? desc(o.getPrice()) : asc(o.getId())));
assertEquals("LQL-2023", choice.code());
// rejected: a key without the entity
LambdaQLException constant = assertThrows(LambdaQLException.class,
        () -> qb.from(Order.class).orderBy(o -> asc(1)));
assertEquals("LQL-3031", constant.code());
```

lambdaQL checks this when `orderBy` is called and throws a `LambdaQLException` (for example, `LQL-2023` for a sort function chosen by a condition, and `LQL-3031` for a key that does not use the entity).
Every key must use the entity. A key made only of constants or captured values is rejected.
A ternary operator inside a key value (`asc(o.isActive() ? 0 : 1)`) becomes `case when` (see [3.11](03-where.md#311-values-chosen-by-a-condition)).

<!-- region: CaseWhenTest.java#case-sort -->
```java
// active orders first, then by price
OrderedSelectQuery<Order> q = qb.from(Order.class).orderBy(o -> asc(o.isActive() ? 0 : 1).asc(o.getPrice())).limit(10);
assertEquals("select e0 from Order e0 order by case when e0.active = true then 0 else 1 end asc, e0.price asc, e0.id asc",
        q.toHql().hql());
```

If you need to change the direction at run time, pass it as a variable: `sort(key, dir)`. If you need to change the key itself, build the query separately in two branches of normal Java code.

Example code: [`ManualJavaSortTest.java`](https://github.com/lambdaql/lambdaql/blob/main/query/src/test/java/org/lambdaql/query/ManualJavaSortTest.java) (`sort-body`), [`CaseWhenTest.java`](https://github.com/lambdaql/lambdaql/blob/main/query/src/test/java/org/lambdaql/query/CaseWhenTest.java) (`case-sort`).

<a id="47-order-of-calls"></a>
## 4.7 Order of calls

Write a query in the order `from(...).where(...).orderBy(...).limit(...).offset(...)`.
If you use only `limit` or `offset` without `orderBy`, no `order by` is added (see [4.8](#48-paging)).

<a id="48-paging"></a>
## 4.8 Paging

<!-- region: ManualJavaSortTest.java#page -->
```java
OrderedSelectQuery<Order> page = qb.from(Order.class)
        .where(o -> o.getStatus() == 1)
        .orderBy(o -> desc(o.getPrice()))
        .limit(2)       // page size
        .offset(2);     // skip 2 rows (page 2)
assertEquals("select e0 from Order e0 where e0.status = 1 order by e0.price desc, e0.id asc",
        page.toHql().hql());
List<Order> rows = page.toList();
```

`limit` and `offset` are not written into the HQL. They are passed to Hibernate (`setMaxResults` / `setFirstResult`). The sort keys have no id, so lambdaQL added `e0.id asc` (see [the next section](#tie-breaker-automatic-id)).

<!-- region: SortQueryTest.java#sort-page -->
```java
OrderedSelectQuery<Order> page = qb.from(Order.class)
        .orderBy(o -> asc(o.getStatus()))
        .limit(2)
        .offset(2);
// status has ties, so the id is added as the last key and rows do not move between pages
assertEquals("select e0 from Order e0 order by e0.status asc, e0.id asc", page.toHql().hql());
List<Order> rows = page.toList();
```

**SQL by database**

<!-- sql: sort-page -->
```sql
-- H2, PostgreSQL, Oracle
select …
from orders o1_0
order by o1_0.status,o1_0.id
offset ? rows
fetch first ? rows only

-- MariaDB, MySQL
select …
from orders o1_0
order by o1_0.status,o1_0.id
limit ?,?
```

The paging SQL is different on each database. H2 and Oracle take `offset ? rows fetch first ? rows only`, and MariaDB takes `limit ?,?`. Without an offset, only `fetch first ? rows only` or `limit ?` is written (see `page-only` below).

`limit` and `offset` take values of 0 or more. A negative value throws `IllegalArgumentException`.

lambdaQL does not write `LIMIT` in the HQL. Hibernate writes the correct SQL for each database.

| Database | SQL |
|---|---|
| H2 | `offset ? rows fetch first ? rows only` |
| MariaDB | `limit ?, ?` |
| Oracle | `offset ? rows fetch first ? rows only` |

**Paging without `orderBy`.** If you call `limit` and `offset` without `orderBy`, no `order by` is added. The database decides which rows come on which page. To split pages in a stable way, use `orderBy`.

<!-- region: SortQueryTest.java#page-only -->
```java
// paging without orderBy: no order by, so which rows come is up to the database; use orderBy for stable pages
RenderedQuery q = qb.from(Order.class).where(o -> o.isActive()).limit(2).toHql();
assertEquals("select e0 from Order e0 where e0.active = true", q.hql());
```

**SQL by database**

<!-- sql: page-only -->
```sql
-- H2, PostgreSQL, Oracle
select …
from orders o1_0
where o1_0.active=true
fetch first ? rows only

-- MariaDB, MySQL
select …
from orders o1_0
where o1_0.active=true
limit ?
```

**The first row and the total count.**

- `orderBy(...).first()` returns the first row in that order as an `Optional`. It reads only one row. The `offset` is kept: `orderBy(...).offset(1).first()` returns the second row.
- `count()` counts all rows that match the condition. For a paged screen, keep the query of the where stage in a variable. Call `count()` on that variable to get the total, then call `orderBy(...).limit(...).toList()` to get the page.

For details, see [Getting the result](02-getting-started.md#getting-the-result).

<a id="tie-breaker-automatic-id"></a>
### Tie-breaker (automatic `id`)

At the end of the HQL above is `e0.id asc`, which lambdaQL added. The reasons are:

- Many rows can have the same `status` or `price`. The database can return such rows **in any order**. Oracle really does this (measured).
- Then the same row can appear twice on pages 2 and 3, or a row can be missing.

Rule: **when you use `orderBy` together with paging and the sort keys have no id, lambdaQL adds the root `@Id asc` as the last key.**

- It is added only once. If the keys already have the id (for example `desc(o.getId())`), it is not added.
- It is not added when the sort keys have a unique column of the main entity that cannot be NULL. This covers `@Column(unique = true)` with `nullable = false`, Hibernate `@NaturalId` and `@Id`, because this key alone sets the order of all rows.
  A unique column that can be NULL does not count, because NULL can be in many rows.
- Without `orderBy`, or without `limit` and `offset`, nothing is added.
- If there are explicit joins (`join`, `leftJoin`, `crossJoin`), the ids of all joined entities are also added, in join order (see [6.8](06-select-group.md#68-explicit-joins)).

`OrderLine.code` is `@Column(unique = true, nullable = false)`:

<!-- region: MappingRulesTest.java#unique-key -->
```java
// code is @Column(unique = true, nullable = false): it orders every row, so paging adds no id tie-breaker
assertEquals("select e0 from OrderLine e0 order by e0.code asc",
        qb.from(OrderLine.class).orderBy(l -> asc(l.getCode())).limit(2).toHql().hql());
// a key that is not unique still gets the id tie-breaker
assertEquals("select e0 from OrderLine e0 join e0.order j1 order by j1.price asc, e0.id asc",
        qb.from(OrderLine.class).orderBy(l -> asc(l.getOrder().getPrice())).limit(2).toHql().hql());
```

Example code: [`ManualJavaSortTest.java`](https://github.com/lambdaql/lambdaql/blob/main/query/src/test/java/org/lambdaql/query/ManualJavaSortTest.java) (`page`), [`SortQueryTest.java`](https://github.com/lambdaql/lambdaql/blob/main/query/src/test/java/org/lambdaql/query/SortQueryTest.java) (`sort-page`, `page-only`), [`MappingRulesTest.java`](https://github.com/lambdaql/lambdaql/blob/main/query/src/test/java/org/lambdaql/query/MappingRulesTest.java) (`unique-key`).

<a id="keyset-paging"></a>
### Keyset paging (`after`, `before`)

<!-- region: KeysetPagingTest.java#keyset-after -->
```java
// the next page: the rows after the last row of the page before
OrderedSelectQuery<Order> next = qb.from(Order.class)
        .orderBy(o -> asc(o.getPrice()))
        .after(page1.getLast())
        .limit(3);
assertEquals("select e0 from Order e0 where e0.price >= :p1 and (e0.price > :p1 or e0.id > :p2)"
        + " order by e0.price asc, e0.id asc", next.toHql().hql());
```

**SQL by database**

<!-- sql: keyset-after -->
```sql
-- H2, PostgreSQL, Oracle
select …
from orders o1_0
where o1_0.price>=? and (o1_0.price>? or o1_0.id>?)
order by o1_0.price,o1_0.id
fetch first ? rows only

-- MariaDB, MySQL
select …
from orders o1_0
where o1_0.price>=? and (o1_0.price>? or o1_0.id>?)
order by o1_0.price,o1_0.id
limit ?
```

`after(row)` returns the rows that come after that row. lambdaQL reads the values of the sort keys from the row and builds the condition.

- Unlike `offset`, it does not read and throw away the rows before, so a late page costs the same as an early page.
- If rows are added or deleted at the front, the rows of the next page do not shift.
- The tie-breaker id ([the section above](#tie-breaker-automatic-id)) is added as the last key, so every row has exactly one place.
- If the first key cannot be NULL, the condition starts with `e0.price >= :p1 and (...)`. The database can read the index of the first key as a range.
- `limit` and `offset` apply from the row after that place.

<!-- region: KeysetPagingTest.java#keyset-before -->
```java
// the page before: the rows just before the first row of a page, still in the query order
OrderedSelectQuery<Order> previous = qb.from(Order.class)
        .orderBy(o -> asc(o.getPrice()))
        .before(firstOfPage3)
        .limit(3);
assertEquals("select e0 from Order e0 where e0.price <= :p1 and (e0.price < :p1 or e0.id < :p2)"
        + " order by e0.price desc, e0.id desc", previous.toHql().hql());
```

**SQL by database**

<!-- sql: keyset-before -->
```sql
-- H2, PostgreSQL, Oracle
select …
from orders o1_0
where o1_0.price<=? and (o1_0.price<? or o1_0.id<?)
order by o1_0.price desc,o1_0.id desc
fetch first ? rows only

-- MariaDB, MySQL
select …
from orders o1_0
where o1_0.price<=? and (o1_0.price<? or o1_0.id<?)
order by o1_0.price desc,o1_0.id desc
limit ?
```

`before(row)` returns the rows that come before that row. The SQL reads in the reverse order, and the result is returned in the original query order.
`offset` counts backwards from that row. `first()` is the first row, in query order, of the rows before that row.

**A place given by values.** When you receive values instead of a row, for example from request parameters, use `afterKeys` and `beforeKeys`.
Pass one value per sort key, in order. If the sort keys have no id, pass the id last. For a join query, pass the ids of the joined entities after it, in join order.

<!-- region: KeysetPagingTest.java#keyset-keys -->
```java
// the place given by values, for example from a request: one value per sort key, and the id last
OrderedSelectQuery<Order> next = qb.from(Order.class)
        .orderBy(o -> asc(o.getPrice()))
        .afterKeys(price, id)
        .limit(3);
assertEquals("select e0 from Order e0 where e0.price >= :p1 and (e0.price > :p1 or e0.id > :p2)"
        + " order by e0.price asc, e0.id asc", next.toHql().hql());

OrderedSelectQuery<Order> previous = qb.from(Order.class)
        .orderBy(o -> asc(o.getPrice()))
        .beforeKeys(price, id)
        .limit(3);
```

A `select` result has no row to read the values from, so it has only `afterKeys` and `beforeKeys`.

<!-- region: KeysetPagingTest.java#keyset-values -->
```java
// selected values have no row to read, so the place is given by values
ValueQuery<OrderView> next = qb.from(Order.class)
        .orderBy(o -> desc(o.getPrice()))
        .select(o -> new OrderView(o.getId(), o.getPrice()))
        .afterKeys(price, id)
        .limit(3);
assertEquals("select e0.id, e0.price from Order e0 where e0.price <= :p1 and (e0.price < :p1 or e0.id > :p2)"
        + " order by e0.price desc, e0.id asc", next.toHql().hql());
```

**NULL keys.** NULL is also a place in the order. With `asc`, NULL comes first, so every value comes after NULL.

<!-- region: KeysetPagingTest.java#keyset-nulls -->
```java
// NULL is a place in the order too: with asc, NULL comes first, so every value comes after it
OrderedSelectQuery<Order> next = qb.from(Order.class)
        .orderBy(o -> asc(o.getDescription()).desc(o.getPrice()))
        .after(nullDescription)
        .limit(3);
assertEquals("select e0 from Order e0 where e0.description is not null or (e0.description is null"
        + " and (e0.price < :p1 or (e0.price = :p1 and e0.id > :p2)))"
        + " order by e0.description asc nulls first, e0.price desc, e0.id asc", next.toHql().hql());
```

**SQL by database**

<!-- sql: keyset-nulls -->
```sql
-- H2
select …
from orders o1_0
where o1_0.description is not null or (o1_0.description is null and (o1_0.price<? or (o1_0.price=? and o1_0.id>?)))
order by o1_0.description,o1_0.price desc,o1_0.id
fetch first ? rows only

-- MariaDB, MySQL
select …
from orders o1_0
where o1_0.description is not null or (o1_0.description is null and (o1_0.price<? or (o1_0.price=? and o1_0.id>?)))
order by o1_0.description,o1_0.price desc,o1_0.id
limit ?

-- PostgreSQL, Oracle
select …
from orders o1_0
where o1_0.description is not null or (o1_0.description is null and (o1_0.price<? or (o1_0.price=? and o1_0.id>?)))
order by o1_0.description asc nulls first,o1_0.price desc,o1_0.id
fetch first ? rows only
```

These cases are errors:

- Without `orderBy`, it is an `IllegalStateException` (`LQL-4049`).
- If the number of values differs from the number of sort keys, it is an `IllegalArgumentException` (`LQL-4050`).
- Only paths of the main entity can be read from a row. For a key that is a function or a calculation, or a key of a joined entity, pass the values with `afterKeys` or `beforeKeys` (`LQL-4051`).
  A key that goes through a lazy association (`o.getCustomer().getName()`) also cannot be read after the persistence context is closed (`LQL-4051`).
- In the query of a derived table or CTE, you cannot use `before` and `beforeKeys` (`LQL-4052`). You can use `after` and `afterKeys`.

Example code: [`KeysetPagingTest.java`](https://github.com/lambdaql/lambdaql/blob/main/query/src/test/java/org/lambdaql/query/KeysetPagingTest.java) (`keyset-after`, `keyset-before`, `keyset-keys`, `keyset-values`, `keyset-nulls`).

<a id="49-strings-and-special-values"></a>
## 4.9 Strings and special values

- String order follows the database collation. MariaDB `_ci` ignores case. Oracle uses `NLS_SORT`, which follows the JVM locale (for example, `de_DE` gives German order). For Oracle, `NLS_SORT=BINARY` is recommended.
- Oracle stores `''` as NULL, so an empty string sorts like NULL.
- `NaN` sorts differently on each database.

<a id="410-reusable-and-external-sorts"></a>
## 4.10 Reusable and external sorts

**`SortSpec`: a sort you can keep.** A `SortSpec` is a sort that you keep in a variable or field and use in many queries.
Create it with `SortSpec.of(Order.class, o -> desc(...))`. The lambda expression is the same as the lambda expression of `orderBy(o -> ...)`, so the same rules apply (see [4.6](#46-rules-for-the-lambda-body)).
Then pass it to `orderBy(spec)`.

- A `SortSpec` cannot be changed. `then()` and `reversed()` return a new spec. So many queries and threads can safely share one spec. For example, you can keep it in a `static final` field.
- lambdaQL checks the lambda expression when the spec is used in `orderBy`. Each lambda expression is analyzed only once.
- Captured values are the values at the moment the lambda expression was created. A spec in a `static final` field keeps those values. If you need to change the direction at run time, use `orderBy(o -> sort(key, dir))` (see [4.3](#43-direction)).
- You can page after `orderBy(spec)` too: `limit`, `offset`, `toList()`, `first()`.

<!-- region: SortQueryTest.java#sort-spec -->
```java
// keep it, for example as a static final field, and use it in many queries
SortSpec<Order> byDescription = SortSpec.of(Order.class, o -> desc(o.getDescription()).asc(o.getId()));
RenderedQuery q = qb.from(Order.class).where(o -> o.isActive()).orderBy(byDescription).toHql();
assertEquals("select e0 from Order e0 where e0.active = true order by e0.description desc nulls last, e0.id asc", q.hql());
```

**SQL by database**

<!-- sql: sort-spec -->
```sql
-- H2, MariaDB, MySQL
select …
from orders o1_0
where o1_0.active=true
order by o1_0.description desc,o1_0.id

-- PostgreSQL, Oracle
select …
from orders o1_0
where o1_0.active=true
order by o1_0.description desc nulls last,o1_0.id
```

The SQL is the same as when you write the same sort with `orderBy(o -> ...)`. Oracle's default for `desc` is the opposite, so it adds `nulls last` (see [4.4](#44-null-ordering-is-the-same-on-every-database)).

**`then()`: add keys after the existing keys.** `a.then(b)` sorts by the keys of `a` first. Rows with the same values are then sorted by the keys of `b`.
`then()` takes another `SortSpec` or a sort lambda expression.

In the example entity, `status` and `price` cannot be NULL, so there is no `nulls` part:

<!-- region: SortQueryTest.java#sort-spec-then -->
```java
SortSpec<Order> byStatus = SortSpec.of(Order.class, o -> asc(o.getStatus()));
SortSpec<Order> byPrice = SortSpec.of(Order.class, o -> desc(o.getPrice()));
assertEquals("select e0 from Order e0 order by e0.status asc, e0.price desc",
        qb.from(Order.class).orderBy(byStatus.then(byPrice)).toHql().hql());
// then() also takes a lambda
assertEquals("select e0 from Order e0 order by e0.status asc, e0.id desc",
        qb.from(Order.class).orderBy(byStatus.then(o -> desc(o.getId()))).toHql().hql());
```

**SQL by database**

<!-- sql: sort-spec-then -->
```sql
-- H2, MariaDB, MySQL, PostgreSQL, Oracle (same)
select …
from orders o1_0
order by o1_0.status,o1_0.price desc
```

**`reversed()`: reverse all keys.** `spec.reversed()` flips every key. The NULL position is flipped too: `asc` (NULL first) becomes `desc` (NULL last). So the whole row order is exactly reversed.
This is the same as `Direction.reversed()` (see [4.3](#43-direction)). `spec.reversed().reversed()` gives back the original order.

<!-- region: SortQueryTest.java#sort-spec-reversed -->
```java
SortSpec<Order> spec = SortSpec.of(Order.class, o -> asc(o.getDescription()).asc(o.getId()));
// every key is reversed, the NULL position too: asc nulls first -> desc nulls last
assertEquals("select e0 from Order e0 order by e0.description desc nulls last, e0.id desc",
        qb.from(Order.class).orderBy(spec.reversed()).toHql().hql());
```

**SQL by database**

<!-- sql: sort-spec-reversed -->
```sql
-- H2, MariaDB, MySQL
select …
from orders o1_0
order by o1_0.description desc,o1_0.id desc

-- PostgreSQL, Oracle
select …
from orders o1_0
order by o1_0.description desc nulls last,o1_0.id desc
```

H2 and MariaDB already put NULL last with `desc`, so they write no extra syntax. Oracle adds `nulls last`.

**`SortSpec.ofPath`: a sort built from property names.** Sometimes the sort keys come from outside the code as strings. Spring `Sort` is an example, and the Spring module converts a Spring `Sort` with `ofPath` (see [12.5](12-spring-data-jpa.md#125-spring-sort-and-pageable)).
`SortSpec.ofPath(Order.class, "customer.name", Direction.DESC)` builds a spec from a property path and a `Direction`.

- The path is a string of property names joined with `.`. Each part must be a persistent property. To-one associations or embedded values come in the middle, and a basic value comes at the end.
- Any other path is an error (`IllegalArgumentException` when the spec is passed to `orderBy`). So a string is never turned into different HQL.
- The sort policy of the persistence unit decides which names are allowed (see [Sort policy](#sort-policy) below).
  With no policy and no `@Sortable` field, **any** persistent property is accepted, and lambdaQL logs `LQL-5003` (the default level is `INFO`).
- An association path uses a `left join` (an inner join for a required association), the same as a sort lambda expression. You can chain an `ofPath` spec and a lambda expression spec with `then()`.

<!-- region: SortQueryTest.java#sort-spec-path -->
```java
// for sorts chosen outside the code (Spring Sort uses this); only real properties are accepted
SortSpec<Order> byName = SortSpec.ofPath(Order.class, "customer.name", Direction.DESC)
        .then(SortSpec.ofPath(Order.class, "id", Direction.ASC));
assertEquals("select e0 from Order e0 left join e0.customer j1 order by j1.name desc nulls last, e0.id asc",
        qb.from(Order.class).orderBy(byName).toHql().hql());
assertThrows(IllegalArgumentException.class,
        () -> qb.from(Order.class).orderBy(SortSpec.ofPath(Order.class, "price; drop table x", Direction.ASC)));
```

<a id="sort-policy"></a>
### Sort policy: allowed outside names

**Implemented**.

A sort name that comes from outside the code (a request parameter, a Spring `Sort` or `Pageable`) can point to any persistent property.
The **sort policy** decides which names are allowed.

- `SortRules<T>` is the list of allowed names for one entity. Each column is given with a lambda expression.
- `SortPolicy` holds the rules per entity and a mode (`SortMode`). You register one policy per `EntityManagerFactory`, that is, per persistence unit. Every `QueryBuilder` and repository that uses that factory uses this policy.
- With `@Sortable` on entity fields, you can give rules without code (see [`@Sortable` rules](#rules-from-sortable) below).

The rules of an entity come from **one place only**, in this order: the `SortRules` of the policy (code or a Spring `SortPolicy` bean), the Spring Boot properties `lambdaql.sort.*` (see [12.5](12-spring-data-jpa.md#sort-policy-with-spring)), and the `@Sortable` fields of the entity.
Rules from two places are not merged.

**What is checked.** Only sorts built from strings are checked: `SortSpec.ofPath`, and Spring `Sort` or `Pageable` (the Spring module uses `ofPath`, see [12.5](12-spring-data-jpa.md#sort-policy-with-spring)).
Sort lambda expressions (`orderBy(o -> ...)`, `SortSpec.of`) are developer code, so they are not checked.

| Rule | Allowed outside name |
|---|---|
| `allow(o -> o.getPrice())` | `price` (the path of the column) |
| `allow(o -> o.getCustomer().getName())` | `customer.name`. A path through an association is allowed only when you name it like this |
| `alias("newest", o -> o.getUpdateAt())` | `newest`. The sort is by `updateAt`. The path `updateAt` itself is **not** an outside name here, so the property name is not shown to the client |

A rule must be a column of the entity.
Any other key is rejected with `LQL-4041` when the rule is first used.

<!-- region: ManualJavaSortTest.java#rule-not-column -->
```java
// a rule that is not a column of the entity is rejected when the rules are first used
SortPolicy.register(emf, SortPolicy.of(SortMode.STRICT,
        SortRules.of(Order.class).allow(o -> o.getPrice() * 2)));
LambdaQLException e = assertThrows(LambdaQLException.class,
        () -> qb.from(Order.class).orderBy(SortSpec.ofPath(Order.class, "price", Direction.ASC)).toHql());
assertEquals("LQL-4041", e.code());
```

| `SortMode` | What happens to a name that the rules do not allow |
|---|---|
| `OFF` | The sort runs. Nothing is checked |
| `INFO` | The sort runs, and `LQL-5003` is logged at `INFO` level, once per entity and name. At most 1,000 names are logged per policy. **This is the default:** without a registered policy, `INFO` is used, and the rules come only from `@Sortable` |
| `WARN` | The same as `INFO`, but the log level is `WARN` |
| `STRICT` | Rejected with `SortNotAllowedException` (`LQL-4040`). For an entity with no rules and no `@Sortable` fields, every name is rejected |

So before you register a policy, `LQL-5003` is logged once per entity for each outside sort name that `@Sortable` does not allow.
To reject unknown names, register a policy with `STRICT`. To turn off the check, register one with `OFF`.

| Method | What it does |
|---|---|
| `SortPolicy.of(mode, rules...)` | Creates a policy from a mode and rules per entity |
| `SortPolicy.register(emf, policy)` | Registers the policy of a persistence unit. Replaces the previous policy |
| `SortPolicy.unregister(emf)` | Removes the policy. Goes back to the default (`INFO`, only `@Sortable` rules) |
| `SortPolicy.find(emf)` | Returns the registered policy (`Optional`) |
| `SortPolicy.effective(emf)` | Returns the policy in effect. The default if no policy is registered |

In Spring Boot, define a `SortPolicy` bean instead of calling `register` (see [12.5](12-spring-data-jpa.md#sort-policy-with-spring)).

<!-- region: SortPolicyTest.java#rules -->
```java
SortRules<Order> orderRules = SortRules.of(Order.class)
        .allow(o -> o.getPrice())                        // the name "price"
        .allow(o -> o.getCustomer().getName())           // an association path: allowed only when listed
        .alias("newest", o -> o.getUpdateAt());          // the outside name "newest" sorts by updateAt
```

Put the rules into a policy and register it for the persistence unit.

<!-- region: SortPolicyTest.java#strict -->
```java
SortPolicy.register(emf, SortPolicy.of(SortMode.STRICT, orderRules));
```

`hql(name, direction)` in the next example is a helper method of the example.
It returns `qb.from(Order.class).orderBy(SortSpec.ofPath(Order.class, name, direction)).toHql().hql()`.

<!-- region: SortPolicyTest.java#allowed -->
```java
assertEquals("select e0 from Order e0 order by e0.price asc", hql("price", Direction.ASC));
assertEquals("select e0 from Order e0 left join e0.customer j1 order by j1.name asc nulls first", hql("customer.name", Direction.ASC));
// the alias: the client sends "newest", lambdaQL sorts by updateAt
assertEquals("select e0 from Order e0 order by e0.updateAt desc nulls last", hql("newest", Direction.DESC));
```

`STRICT` mode:

<!-- region: SortPolicyTest.java#rejected -->
```java
// not in the rules, an unlisted association path, the path behind an alias, an entity without rules
for (String name : new String[]{"description", "customer.grade", "updateAt"}) {
    assertEquals("LQL-4040", assertThrows(SortNotAllowedException.class, () -> hql(name, Direction.ASC)).code());
}
assertThrows(SortNotAllowedException.class,
        () -> qb.from(Item.class).orderBy(SortSpec.ofPath(Item.class, "qty", Direction.ASC)).toHql());
// a sort written as a lambda is code, not outside input: never checked
assertEquals("select e0 from Order e0 order by e0.description asc nulls first",
        qb.from(Order.class).orderBy(o -> asc(o.getDescription())).toHql().hql());
```

<!-- region: SortPolicyTest.java#warn -->
```java
// INFO (the default) and WARN: the sort runs and LQL-5003 is logged once per entity and name
SortPolicy.register(emf, SortPolicy.of(SortMode.WARN));
assertEquals("select e0 from Order e0 order by e0.description asc nulls first", hql("description", Direction.ASC));
```

<a id="rules-from-sortable"></a>
**`@Sortable` rules.** `@org.lambdaql.Sortable` on a field or getter of the entity also becomes a rule.

| Annotation | Allowed outside name |
|---|---|
| `@Sortable` on the field `name` | `name` |
| `@Sortable("level")` on the field `grade` | `level`. The sort is by `grade` (alias) |
| `@Sortable(path = "name")` on the association field `customer` | `customer.name` |

- lambdaQL reads only the annotations of the entity given to `from(...)`. Annotations on another entity do not allow an association path, so give `path` on the association field.
- The annotations are used only when the policy has no rules for that entity (code, Spring bean, Spring Boot properties).
- They also work in the default `INFO` mode without a registered policy.

The `STRICT` policy above has rules only for `Order`:

<!-- region: SortPolicyTest.java#annotation -->
```java
// Customer has no rules in the policy, so its @Sortable fields are the rules:
//   @Sortable private String name;   @Sortable("level") private Integer grade;
assertEquals("select e0 from Customer e0 order by e0.name asc nulls first",
        qb.from(Customer.class).orderBy(SortSpec.ofPath(Customer.class, "name", Direction.ASC)).toHql().hql());
assertEquals("select e0 from Customer e0 order by e0.grade desc nulls last",
        qb.from(Customer.class).orderBy(SortSpec.ofPath(Customer.class, "level", Direction.DESC)).toHql().hql());
assertThrows(SortNotAllowedException.class,
        () -> qb.from(Customer.class).orderBy(SortSpec.ofPath(Customer.class, "id", Direction.ASC)).toHql());
```

<a id="rules-as-strings"></a>
**Rules as strings.** `allowPath(String...)` and `aliasPath(name, path)` take property paths as strings. They are for configuration files, and the Spring Boot properties in [12.5](12-spring-data-jpa.md#sort-policy-with-spring) use this form.
The paths are checked against the entity when the rule is first used. In code, use the lambda expression forms `allow` and `alias`.

<!-- region: SortPolicyTest.java#string-paths -->
```java
// the string forms used by configuration files (lambdaql.sort.allow / lambdaql.sort.alias)
SortPolicy.register(emf, SortPolicy.of(SortMode.STRICT,
        SortRules.of(Order.class).allowPath("price", "customer.name").aliasPath("newest", "updateAt")));
assertEquals("select e0 from Order e0 order by e0.updateAt desc nulls last", hql("newest", Direction.DESC));
assertThrows(SortNotAllowedException.class, () -> hql("description", Direction.ASC));
```

- The check happens when the spec is passed to `orderBy`, before the path is read.
  So in `STRICT` mode, a name that is not in the rules raises `SortNotAllowedException` even if it is not a property.
- Rules belong to one entity class. If you pass `SortRules` for the same class twice, the last one is used.
- `SortNotAllowedException` is a `LambdaQLException` (see [11. Errors and languages](../11-errors-and-languages.md#exceptions)).
  lambdaQL has no web dependency. For an example of an HTTP 400 response, see [12.5](12-spring-data-jpa.md#sort-policy-with-spring).

Read the name and the direction of an outside string separately. Read the direction with `Direction.parse` (see [4.3](#43-direction)), and the name with `SortSpec.ofPath`.

Example code: [`SortQueryTest.java`](https://github.com/lambdaql/lambdaql/blob/main/query/src/test/java/org/lambdaql/query/SortQueryTest.java) (`sort-spec`, `sort-spec-then`, `sort-spec-reversed`, `sort-spec-path`), [`ManualJavaSortTest.java`](https://github.com/lambdaql/lambdaql/blob/main/query/src/test/java/org/lambdaql/query/ManualJavaSortTest.java) (`rule-not-column`), [`SortPolicyTest.java`](https://github.com/lambdaql/lambdaql/blob/main/query/src/test/java/org/lambdaql/query/SortPolicyTest.java) (`rules`, `strict`, `allowed`, `rejected`, `warn`, `annotation`, `string-paths`).

<a id="411-sorting-inside-subqueries"></a>
## 4.11 Sorting inside subqueries

A sort inside a subquery is kept only when it is used with `limit` (top-1 or top-N).
Without `limit`, it does not change the result, so lambdaQL removes the sort and logs a warning.
See [5. Subqueries](05-subquery.md#59-sorting-inside-a-subquery).

<a id="412-rules-summary-s1-to-s14"></a>
## 4.12 Rules summary (S1 to S14)

| # | Rule | Status |
|---|---|---|
| S1 | A sort is one lambda expression: one key (`o -> o.getPrice()`, with an optional `Direction`) or keys built with the functions of `By` (`o -> desc(...)`). For joins, `(o, c) -> ...` | Implemented. The join form `(o, c) -> ...` is also implemented |
| S2 | A key must use a value of the entity. The entity itself cannot be a key | Implemented |
| S3 | The direction is set with `asc` / `desc` or `sort(key, Direction)`. `asc(key)`/`desc(key)` (`ASC`/`DESC`) use the NULL policy, and `asc(key, Nulls.X)`, `desc(key, Nulls.X)` and `*_NULLS_*` are used as written | Implemented |
| S4 | The body is only one key or a simple chain of `By` functions. No `if` or ternary operator that chooses sort functions, and no loops. A ternary operator inside a key value becomes `case when` | Implemented |
| S5 | `orderBy` once per query. No `where` after `orderBy`. No `orderBy` after `limit` | Implemented |
| S6 | Reuse with `SortSpec` (`of`, `ofPath`, `then`, `reversed`, `orderBy(spec)`). Outside strings are checked by the sort policy of the persistence unit (`SortRules`, `SortPolicy`, `SortMode`, see [4.10](#sort-policy)) | Implemented |
| S7 | Keys: columns, to-one paths, `+ - *`, widening conversions. A ternary operator inside a key value becomes `case when` | Implemented |
| S8 | An association path used only in `orderBy` uses a `left join`, so rows without the association are kept. A required association (`optional = false`) does not lose rows, so it is an inner join (A4). If the same path is used in `where`, the sort uses the join of `where` | Implemented |
| S9 | When `orderBy` is used together with paging and the keys have no id, the root `@Id asc` is added. Without `orderBy`, no `order by` is added. It is not added when the keys have a unique column that cannot be NULL (`unique = true` and `nullable = false`, `@NaturalId`) (A5) | Implemented (the root id and the ids of explicitly joined entities) |
| S10 | The analysis result is cached per lambda expression. A captured `Direction` is read on each call | Implemented |
| S11 | Spring `Sort.Order` maps 1:1 to `Direction` (Spring module, see [12.5](12-spring-data-jpa.md#125-spring-sort-and-pageable)). Property names go through the check of the sort policy, and aliases are passed as they are | Spring `Sort` is implemented (`ignoreCase` is not supported). Also works with the sort policy |
| S12 | Join queries use the same form: from `(o, c) -> ...` up to 10 entities | Implemented (see [6.8](06-select-group.md#68-explicit-joins)) |
| S13 | A method reference can be used as one key in every sort form. Method references that compile but have a wrong meaning are rejected (see [9. Java notes](09-java-notes.md#99-method-references)) | Implemented (getter references) |
| S14 | Subquery sort: kept with `limit`, removed with a warning without it. lambdaQL handles the differences between databases (see chapter 5) | Implemented |

<a id="413-fetching-associations"></a>
## 4.13 Fetching associations (`fetch`)

`fetch(path)` reads an association of the result entity together, in the same run.
If you read a lazy (`LAZY`) association for each row, as many extra SQL statements run as there are rows (N+1). An association named with `fetch` is read in advance when the query runs, so these statements are gone, and you can read the association even after the persistence context is closed.

<!-- region: FetchQueryTest.java#fetch-to-one -->
```java
// read the orders and their customers with one query (left join fetch)
List<Order> orders = qb.from(Order.class)
        .fetch(o -> o.getCustomer())
        .toList();
List<String> names = orders.stream().map(o -> o.getCustomer().getName()).toList();   // no query per order
```

**SQL by database**

<!-- sql: fetch-to-one -->
```sql
-- H2, MariaDB, MySQL, PostgreSQL, Oracle (same)
select o1_0.id,o1_0.active,o1_0.city,o1_0.zip,o1_0.cnt,o1_0.create_at,o1_0.cust_name,c1_0.id,c1_0.grade,c1_0.name,o1_0.description,o1_0.image,o1_0.kind,o1_0.price,o1_0.product_id,o1_0.status,o1_0.tex,o1_0.total,o1_0.update_at
from orders o1_0
left join customers c1_0 on c1_0.id=o1_0.customer_id
```

The HQL is `select e0 from Order e0 left join fetch e0.customer j1`. The select list also has the customer columns (`c1_0.id`, `c1_0.grade`, `c1_0.name`).

The rules for a path are:

- A path is a getter chain that starts at an entity argument (`o -> o.getCustomer()`, `o -> o.getCustomer().getOrders()`). You can also use a getter reference (`Order::getCustomer`).
- Every step in the middle must be a to-one association. The last step is a to-one association or a collection.
- A path that continues after a collection (a step after `c -> c.getOrders()`) cannot be used.
- To name several paths, call `fetch` several times in a row. If you name the same path more than once, it is read only once.
- The collection path `o -> o.getCustomer().getOrders()` also reads its first part, `o.getCustomer()`.
- `fetch` applies to the run no matter at which stage you call it: `where`, `orderBy` or `limit`.
- `fetch` changes the query object it is called on. Like hints, it is shared with the earlier stages. So if you later reuse the same base query with a `select` that has only values, or with `groupBy`, you get `LQL-3075` or `LQL-3076`.

<a id="fetch-execution-and-sql-count"></a>
### How it runs, and the number of SQL statements

| End of the path | How it runs | SQL statements |
|---|---|---|
| A to-one association | Adds `left join fetch` to the main query. If the condition or the sort joins the same path, `fetch` is added to that join. | 1 |
| A collection | After the main query, collects the owner entities of the collection and runs `select x from Customer x left join fetch x.orders where x in :owners`. | 1 for the main query + 1 per collection path (per 500 owners) |

A to-one path used only in `fetch` is a `left join`, so rows without the association (orders without a customer) also stay in the result.

If you use the same path in the condition, `fetch` is added to the inner join of the condition. There is one alias.

<!-- region: FetchQueryTest.java#fetch-where-join -->
```java
// the condition joins the customer with an inner join, and the fetch uses that join (one alias, no left join)
SelectQuery<Order> query = qb.from(Order.class)
        .where(o -> o.getCustomer().getName().equals("Kim"))
        .fetch(o -> o.getCustomer());
assertEquals("select e0 from Order e0 join fetch e0.customer j1 where j1.name = 'Kim'", query.toHql().hql());
```

**SQL by database**

<!-- sql: fetch-where-join -->
```sql
-- H2, MariaDB, MySQL, PostgreSQL, Oracle (same)
select o1_0.id,o1_0.active,o1_0.city,o1_0.zip,o1_0.cnt,o1_0.create_at,o1_0.cust_name,c1_0.id,c1_0.grade,c1_0.name,o1_0.description,o1_0.image,o1_0.kind,o1_0.price,o1_0.product_id,o1_0.status,o1_0.tex,o1_0.total,o1_0.update_at
from orders o1_0
join customers c1_0 on c1_0.id=o1_0.customer_id
where c1_0.name='Kim'
```

A collection path runs one more query after the main query. The example below runs 2 SQL statements, no matter how many customers there are.

<!-- region: FetchQueryTest.java#fetch-collection -->
```java
// read the customers, then the orders of all of them with one more query (not one query per customer)
List<Customer> customers = qb.from(Customer.class)
        .fetch(c -> c.getOrders())
        .orderBy(c -> asc(c.getId()))
        .toList();
```

The collection query works as follows.

- The owners come from the result rows. For a collection of the root, the owner is the entity of the row. For a collection after a to-one association, it is the entity reached by following the path.
- Null owners are left out, and an owner that appears in several rows is passed only once, based on identity.
- If there are more than 500 owners, one query runs for each 500. This is because of the limit of 1000 elements in an IN list on Oracle and the limit of 2100 parameters on SQL Server.
- The result of the query is not used. Hibernate fills the collections of the owner entities that are in the persistence context.
- Entity collections (`@OneToMany`), `@ElementCollection` lists and `Map` collections are read in the same way.

The collection is not read with `join fetch` in the main query, for these reasons.

- If one owner appears in several rows of the result, the elements of a `List` collection are duplicated. When `o.customer.orders` was read with `join fetch` in one query for a list of orders, a customer with 2 orders was read with 3, and a customer with 3 orders was read with 5. Adding `distinct` gave the same result (measured on H2, Hibernate 7.4 and 6.6).
- Together with paging, Hibernate reads all rows and then cuts the page in memory. Hibernate reports this behavior with the warning `HHH90003004`. It was not measured in lambdaQL.

<a id="fetch-and-paging"></a>
### Paging and result functions

- A to-one `fetch` does not add rows. `limit`, `offset`, `first()`, `one()`, keyset (`after`, `before`) and the tie-breaker id ([4.8](#tie-breaker-automatic-id)) are the same as without `fetch`.
- With a collection `fetch`, the page of the main query is decided first, and the collection query runs only for the owners of that page. `limit(2)` returns 2 customers, and all orders of both customers are read.
- If `one()` has a collection `fetch` and there are two or more rows, `NonUniqueResultException` is raised after the collections of the two rows are read. One more query runs only when the error occurs.
- `count()` and `exists()` ignore `fetch`, because the result is the same.

<a id="fetch-in-select"></a>
### Using it with `select`

If a `select` holds an entity (the entity itself, an association path, or a record that takes an entity), you can read associations of that entity with `fetch`. Call `fetch` before `select`.

<!-- region: FetchQueryTest.java#fetch-projection -->
```java
// the record holds the customer entity: its orders are read with one more query, before the records are made
List<OrderView> views = qb.from(Order.class)
        .fetch(o -> o.getCustomer().getOrders())
        .select(o -> new OrderView(o.getId(), o.getCustomer()))
        .toList();
```

- The `fetch` path must go through the selected entity. In the example above, the selected `o.getCustomer()` is the first part of the path `o.getCustomer().getOrders()`.
- If the path after the selected entity is a collection, the collection query runs before the records are made. Even if the same entity appears in several rows or several columns, it is passed only once.
- If the path after the selected entity is to-one, `join fetch` is added to that entity and it is read by the same query.
- If the selected entity is the same as the whole path (`fetch(o -> o.getCustomer())` and `select(o -> o.getCustomer())`), the entity is already read, so there is no extra work.

<!-- region: FetchQueryTest.java#fetch-projection-to-one -->
```java
// the record holds the order entity: its customer is read by the same query (a fetch join on the order)
List<ItemView> views = qb.from(Item.class)
        .fetch(i -> i.getOrder().getCustomer())
        .select(i -> new ItemView(i.getId(), i.getOrder()))
        .toList();
```

The HQL of this query is `select e0.id, j1 from Item e0 left join e0.order j1 left join fetch j1.customer j2`, and there is one SQL statement.
The chosen order is a `left join` alias, so items without an order also stay ([6.8 Entities of an association path](06-select-group.md#select-association)). With `fetch`, the result rows are the same as without `fetch`.

<a id="fetch-in-join-queries"></a>
### Explicit join queries

In an explicit join query ([6.8](06-select-group.md#68-explicit-joins)), the `fetch` lambda expression takes all entity arguments of that stage. A path can start at any argument.

<!-- region: FetchQueryTest.java#fetch-join -->
```java
// the fetch lambda gets all entities of the join; the result is the main entity, so the path starts at o
List<Order> orders = qb.from(Order.class)
        .join(Customer.class, (o, c) -> o.getCustomer() == c)
        .where((o, c) -> c.getName().equals("c2"))
        .fetch((o, c) -> o.getCustomer())
        .toList();
```

- The result of `toList()` is the main entity (`o`), so the path starts at `o`.
- Use a path that starts at the joined entity (`c`) when you put `c` into the result with `select((o, c) -> ...)`. If the result has no `c`, it is an error (`LQL-3075`).
- A `fetch` called before `join` also applies to the join query. A path added after `join` does not affect the query before `join`.

<a id="fetch-entity-manager"></a>
### Persistence context and transactions

A collection `fetch` must run the main query and the collection query in the same persistence context. lambdaQL runs them as follows, depending on the `EntityManager` of the builder. If you name only to-one paths, there is one query, so it runs in the same way as without `fetch`.

| `EntityManager` of the builder | How it runs |
|---|---|
| `new QueryBuilder(emf)` | Runs both queries in one new `EntityManager` and closes it. The returned entities are detached, and their collections are filled. |
| A plain `EntityManager` | Runs both queries in that `EntityManager`. No transaction is needed. |
| The Spring shared `EntityManager`, inside a transaction or with a bound `EntityManager` (open-in-view, `SUPPORTS`) | Runs both queries in the bound `EntityManager`. The returned entities are in that persistence context, so inside a transaction, changes to the entities are saved. |
| The Spring shared `EntityManager`, no bound `EntityManager` (outside a transaction) | Runs both queries in one new `EntityManager` and closes it. The returned entities are detached, and their collections are filled. |
| Any other `EntityManager` whose persistence context changes on each call | If `EntityManager.contains` does not confirm the first entity of the main query, the main query runs again in a new `EntityManager`, and then the collection query runs. In this case the main query runs twice. |

Hints and flush work as follows.

- `readOnly()`, `fetchSize(n)` and `hint(...)` also apply to the collection query. The collection elements of a read-only query are read-only too.
- Hints for an entity graph (`jakarta.persistence.fetchgraph`, `loadgraph`), the query cache (`org.hibernate.cacheable` and others) and locks (`org.hibernate.lockMode` and others) are not passed to the collection query.
  This is because an entity graph is for the entities of the main query, a query answered from the cache may not fill the collections, and the main query has already taken the locks. These reasons are the basis of the implementation decision and were not measured.
- If the main query has `jakarta.persistence.fetchgraph`, the collection query gets an empty fetch graph of the parent entity.
  The collection query reads the parent again, so without the graph, the other EAGER associations of the parent are loaded again (measured: 3 more selects for 3 parents with an EAGER `@ManyToOne`).
- The flush mode is not changed. With the default `AUTO`, new elements that are not flushed yet are written before the collection query, so they are in the collection.

**Concurrent changes.** If another transaction changes a collection between the main query and the collection query, the collection has the content at the time of the collection query. The result rows (the page) have the content at the time of the main query.

<a id="fetch-and-tostream"></a>
### Using it with `toStream()`

- A to-one `fetch` is a join of the main query, so a stream also reads it with one cursor. To use an association while you read a stream, name a to-one `fetch` (see [`toStream()`](02-getting-started.md#tostream)).
- With a collection `fetch`, `toStream()` reads all rows and collections first, as `toList()` does, and then hands them over as a stream. The queries run when you call `toStream()`, not when you consume the stream. No cursor is opened, so no transaction is needed.
- When another query ran in the same `EntityManager` while a cursor was open, the stream was closed outside a transaction (except on MariaDB with the default fetch size), and in the MySQL streaming mode it failed even inside a transaction (measured on five databases, Hibernate 6 and 7). So the collection query runs after all rows are read without a cursor.

<a id="fetch-errors"></a>
### Errors

All errors are `TranslationException`.

| Case | Code | When |
|---|---|---|
| The last step is not an association (`o -> o.getPrice()`, an embedded value) | `LQL-3072` | On the `fetch` call |
| An expression that is not a path (the entity itself `o -> o`, a calculation, a condition) | `LQL-3073` | On the `fetch` call |
| A path that continues after a collection | `LQL-3074` | On the `fetch` call |
| The result has no entity that the path goes through: a `select` with only values, a `select` with only entities outside the path, or `toList()` of a join query with a path that starts at the joined entity | `LQL-3075` | On the run, `toHql()` |
| A `groupBy` result | `LQL-3076` | On the run, `toHql()` |

`LQL-3075` and `LQL-3076` are raised when you run the query or call `toHql()`, not when you call `fetch` or `select`. This is because the `fetch` list is shared between stages, so a path can be added to an earlier stage even after `select`.
`toStream()` is also a run, so it raises these errors.

Example code: [`FetchQueryTest.java`](https://github.com/lambdaql/lambdaql/blob/main/query/src/test/java/org/lambdaql/query/FetchQueryTest.java) (`fetch-to-one`, `fetch-where-join`, `fetch-collection`, `fetch-projection`, `fetch-projection-to-one`, `fetch-join`).

<a id="414-lazy-others"></a>
## 4.14 Keeping other EAGER associations lazy (`lazyOthers()`)

`lazyOthers()` reads only the associations named with `fetch`, and leaves the other associations that the entity maps as EAGER lazy for this query.
Use it to make a particular query lighter without changing the mapping, in an entity model with many EAGER associations.

`Crate` in the examples has a customer (`@ManyToOne` with no fetch type written, so it is EAGER) and a list of tags (`@ElementCollection`).

<!-- region: LazyOthersTest.java#lazy-others -->
```java
// the crates only: the customer, mapped EAGER, stays lazy for this query
List<Crate> crates = qb.from(Crate.class)
        .lazyOthers()
        .orderBy(k -> asc(k.getId()))
        .toList();
```

<!-- region: LazyOthersTest.java#lazy-others-fetch -->
```java
// the customer is named by fetch, so it is read with a join; other EAGER associations stay lazy
List<Crate> crates = qb.from(Crate.class)
        .fetch(k -> k.getCustomer())
        .lazyOthers()
        .toList();
```

### Associations read and the number of SQL statements

For 3 `Crate` rows (measured on H2, Hibernate 7.4 and 6.6):

| Query | Associations read | SQL statements |
|---|---|---|
| `from(Crate.class).toList()` | The customer (EAGER) | One more select for each customer |
| `.lazyOthers()` | None | 1 |
| `.fetch(customer).lazyOthers()` | The customer (join) | 1 |
| `.fetch(tags).lazyOthers()` | The tags | 2 (the main query and the collection query) |

- When the query runs, the main query gets the JPA hint `jakarta.persistence.fetchgraph`. The graph is a graph of the entity given to `from`, and its only attributes are inverse one-to-one associations. The graph applies to all selected entities (measured), and the HQL does not change.
- A to-one association named with `fetch` is read by a join of the main query, and a collection is read by the collection query. The collection query also leaves the other EAGER associations of the parent lazy (see [4.13](#fetch-entity-manager)).
- It also applies to the entities in a `select` result and to the result entities of a join query. It has no effect on a `select` that chooses only values.
- It also applies to `toStream()`.
- You can call it anywhere before or after `where`, `orderBy` and `join`, and before `select`, and it applies to the whole query (the query after `select` or `groupBy` does not have it). Like hints, it changes the same query object as the earlier stages.

### Inverse one-to-one

An inverse `@OneToOne(mappedBy)` cannot be made lazy without bytecode enhancement.
If it is left as it is, one select runs per row (N+1), so `lazyOthers()` puts this association into the graph and reads it with one join (measured: for 3 rows, 4 SQL statements went down to 1).
An inverse one-to-one is recognized from the Hibernate mapping model, so one mapped in `orm.xml` is joined too. An inverse one-to-one in a subclass or an embeddable, and one of an entity read with `fetch`, are not joined, and one select runs per row. In a build that uses bytecode enhancement, an inverse one-to-one that could really be lazy is joined too.

### Cautions

- If you read a lazy association after the transaction or the `EntityManager` is closed, Hibernate raises `LazyInitializationException`. EAGER mappings are often used to avoid this exception, so use `lazyOthers()` for queries that do not use the association, or that read it inside a transaction.
- The number of columns does not go down. Without bytecode enhancement, all columns of the entity are read (measured). To read fewer columns, choose only the values you need with `select(...)`.
- An entity that is already in the persistence context stays as it was loaded.
- By the specification, a JPA provider may read more than the graph. The behavior above is the result measured on Hibernate 7.4 and 6.6.

### Errors

| Case | Code | When |
|---|---|---|
| `lazyOthers()` used together with an entity graph hint (`jakarta.persistence.fetchgraph`, `loadgraph`, including the `javax` names) | `LQL-4065` (`IllegalStateException`) | On the run, before any SQL is sent |

The two cannot be used together, because it would be unclear which graph to follow. Name the associations to keep with `fetch`.

Example code: [`LazyOthersTest.java`](https://github.com/lambdaql/lambdaql/blob/main/query/src/test/java/org/lambdaql/query/LazyOthersTest.java) (`lazy-others`, `lazy-others-fetch`).

<a id="415-lazy-path"></a>
## 4.15 Making only the named EAGER associations lazy (`lazy(path)`)

`lazy(path)` makes only the named associations lazy in this query, and reads the other EAGER-mapped associations as they are read without `lazy`.
Where `lazyOthers()` of [4.14](#414-lazy-others) reads only the named associations, `lazy(path)` leaves out only the named ones.

The `Pallet` of the example has a zone (`zone`), a carrier (`carrier`) and a label (`label`) as EAGER.
The zone in turn has a site (`site`) and a list of bins (`bins`, `@OneToMany(fetch = EAGER)`) as EAGER.

<!-- region: LazyPathTest.java#lazy-path -->
```java
// the carrier stays lazy; the zone with its site and bins, and the label are read as mapped
List<Pallet> pallets = qb.from(Pallet.class)
        .lazy(p -> p.getCarrier())
        .orderBy(p -> asc(p.getId()))
        .toList();
```

### Associations read and the number of SQL statements

These numbers are for 3 `Pallet` rows (measured on H2 with Hibernate 7.4 and 6.6).

| Query | Lazy associations | SQL statements |
|---|---|---|
| `from(Pallet.class).toList()` | none | 7 |
| `.lazy(p -> p.getCarrier())` | carrier | 2 (the main query and the bins query) |
| `.lazy(p -> p.getZone().getSite())` | site of the zone | 2 |
| `.lazy(p -> p.getZone().getBins())` | bins | 1 |

- The path rules are the same as for `fetch`. The middle steps are to-one associations, and the last step is a to-one association or a collection.
- A long path (`p -> p.getZone().getSite()`) makes only the association at the end of the path lazy. The zone in the middle of the path is read.
- For several paths, call `lazy` again.

### How the associations are read

- When the query runs, the main query gets the JPA hint `jakarta.persistence.fetchgraph`.
- The graph contains the EAGER to-one associations that you did not name, and the EAGER to-one associations of those entities follow as subgraphs. These associations are read by joins of the main query.
- The EAGER collections that you did not name are not put into the graph. They are read by collection queries, like the collections of `fetch` (see [4.13](#fetch-entity-manager)).
  - So `limit` and `offset` count the rows of this entity.
  - If a collection is put into the graph, Hibernate 6.6 does not limit the rows in SQL and pages in memory (measured).
- Whether an association is EAGER is read from the Hibernate mapping model. `orm.xml` mappings count too.
- It applies to entity results (`toList()`, `first()`, `one()`, pages, `toStream()`) and to the result entities of join queries.
- With an EAGER collection, `toStream()` reads the rows first and then returns them as a stream, like a collection `fetch`.
- It has no effect on a `select` of values only. It cannot be used with a `select` that holds an entity (`LQL-3085`).
- A join query accepts only paths that start at the root entity (the first argument of the lambda).
- Whether you call it before or after `where`, `orderBy` or `join`, anywhere before `select`, it applies to the whole query. Like a hint, it changes the same query object as the earlier step.

### Associations that differ from a query without `lazy`

The following associations become lazy even if you do not name them in `lazy`.

| Association | Example |
|---|---|
| An association that meets an entity type the path has already passed (a cycle) | A parent region of the same type (`Region.parent`) |
| An EAGER collection of a collection element | That collection, when a bin (`Bin`) has an EAGER collection |
| An EAGER association inside an embedded value, or one that only a subclass has | - |

- Without stopping at a cycle, the graph would grow without end. Without `lazy`, Hibernate reads such associations to the end of the chain with extra SQL (measured).
- An inverse `@OneToOne(mappedBy)` cannot be made lazy without bytecode enhancement. So even if you name it in `lazy`, it is read by a join, and only the associations of that entity are lazy. An inverse one-to-one at the point of a cycle is read by a join too.

### Things to watch

- If you read a lazy association after the transaction or the `EntityManager` is closed, Hibernate throws `LazyInitializationException`.
- The columns are not reduced. Without bytecode enhancement, all columns of the entity are read.
- An entity that is already in the persistence context stays as it was loaded.

### Errors

| Case | Code | When |
|---|---|---|
| A path rule is broken (the end is not an association, an expression that is not a getter chain, a path after a collection) | `LQL-3072` to `LQL-3074` (`TranslationException`) | The `lazy` call |
| A path that starts at a joined entity in a join query | `LQL-3084` (`TranslationException`) | The `lazy` call |
| Used together with `lazyOthers()` | `LQL-4067` (`IllegalStateException`) | The second call |
| A `fetch` path equals a `lazy` path or passes through it | `LQL-3083` (`TranslationException`) | Running, before SQL is sent |
| A `select` that holds an entity | `LQL-3085` (`TranslationException`) | Running, before SQL is sent |
| Used together with an entity graph hint (`jakarta.persistence.fetchgraph`, `loadgraph`, including the `javax` names) | `LQL-4068` (`IllegalStateException`) | Running, before SQL is sent |

Example code: [`LazyPathTest.java`](https://github.com/lambdaql/lambdaql/blob/main/query/src/test/java/org/lambdaql/query/LazyPathTest.java) (`lazy-path`).

---

[Java track](README.md) | Previous: [3. Conditions (`where`)](03-where.md) | Next: [5. Subqueries](05-subquery.md) | [Kotlin version of this page](../kotlin/04-order-paging.md)
