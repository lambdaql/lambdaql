<a id="4-sorting-and-paging-kotlin"></a>
# 4. Sorting and paging (Kotlin)

[Kotlin track](README.md) | [Manual home](../README.md) | Previous: [3. Conditions (`where`)](03-where.md) | Next: [5. Subqueries](05-subquery.md) | [Java version of this page](../java/04-order-paging.md)

Common pages: [1. Overview](../01-overview.md) · [11. Errors and languages](../11-errors-and-languages.md)

---

<a id="41-one-lambda-for-the-whole-sort"></a>
## 4.1 Sorting with a lambda

You write the sort as **one lambda**. The lambda takes the entity and describes the keys and directions with the sort functions of the class `By`.
Chain `desc(...)` and `asc(...)` to add keys.

<!-- region: KotlinQueryTest.kt#sort -->
```kotlin
import org.lambdaql.query.By.desc

val q = qb.from(Order::class.java)
    .where { it.isActive }
    .orderBy { o -> desc(o.price).asc(o.customer?.name) }
    .limit(3)
assertEquals("select e0 from Order e0 left join e0.customer j1 where e0.active = true"
    + " order by e0.price desc, j1.name asc nulls first, e0.id asc", q.toHql().hql())
```

The examples use the example entities written in Java (`Order`, `Customer`, `Item`, `OrderLine`). `price` is a primitive `double`, so it has no `nulls` part, and the getter of `active` is `isActive()` (Kotlin `it.isActive`).
If you use `limit`, lambdaQL adds `e0.id asc` as the last sort key (see [Tie-breaker](#tie-breaker-automatic-id)).

- The sort functions are static methods of `By`: `asc(key)`, `desc(key)`, `asc(key, Nulls.FIRST)`, `desc(key, Nulls.LAST)`, `sort(key, Direction)`.
- lambdaQL does not call the lambda. It reads the bytecode opcodes. The sort functions only describe the order. If you call one outside a sort lambda, it throws `IllegalStateException` (`LQL-4046`).

Example code: [`KotlinQueryTest.kt`](https://github.com/lambdaql/lambdaql/blob/main/query/src/test/kotlin/org/lambdaql/query/KotlinQueryTest.kt) (`sort`).

<a id="42-the-short-forms-one-key"></a>
## 4.2 The short forms (one key)

If there is only one key, you can return just the key, with no sort function.

| Kotlin | HQL |
|---|---|
| `orderBy { it.price }` | `order by e0.price asc` |
| `orderBy({ it.updateAt }, Direction.DESC)` | `order by e0.updateAt desc nulls last` |

<!-- region: ManualKotlinSortTest.kt#short-form -->
```kotlin
// one key: the key alone, ascending unless a Direction is given
val byPrice = qb.from(Order::class.java).orderBy { it.price }
assertEquals("select e0 from Order e0 order by e0.price asc", byPrice.toHql().hql())
val newest = qb.from(Order::class.java).orderBy({ it.updateAt }, Direction.DESC)
assertEquals("select e0 from Order e0 order by e0.updateAt desc nulls last", newest.toHql().hql())
```

Without a `Direction`, the short form sorts in ascending order (`ASC`).
The `Direction` argument is only for one key. If you use a sort function together with a `Direction` argument, as in `orderBy({ o -> desc(o.price) }, Direction.ASC)`, it is rejected with `LQL-3069`. If you need to take the direction as an argument, use `orderBy { o -> sort(o.price, direction) }`.

Example code: [`ManualKotlinSortTest.kt`](https://github.com/lambdaql/lambdaql/blob/main/query/src/test/kotlin/org/lambdaql/query/ManualKotlinSortTest.kt) (`short-form`).

## 4.3 `Direction`

`Direction` has six values.

| Value | Meaning | NULL position |
|---|---|---|
| `ASC` | Ascending | NULL **first** (default policy) |
| `DESC` | Descending | NULL **last** (default policy) |
| `ASC_NULLS_FIRST` | Ascending | NULL first. Same as `ASC` |
| `ASC_NULLS_LAST` | Ascending | NULL last |
| `DESC_NULLS_FIRST` | Descending | NULL first |
| `DESC_NULLS_LAST` | Descending | NULL last. Same as `DESC` |

`Direction` also has two helper methods.

- `Direction.parse(text)` reads a direction from text, such as a request parameter. Case does not matter, and `-`, `_` and spaces are treated the same: `Direction.parse("desc-nulls-last")` is `DESC_NULLS_LAST`. Unknown text throws `IllegalArgumentException`.
- `reversed()` returns the opposite direction. The NULL position is reversed too, so the whole order is turned around: `Direction.ASC.reversed()` is `DESC`, and `Direction.ASC_NULLS_LAST.reversed()` is `DESC_NULLS_FIRST`.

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

**When the direction comes from a variable**, use `sort(key, direction)` with a captured `Direction`.

<!-- region: ManualKotlinSortTest.kt#nulls-and-direction -->
```kotlin
// the second argument: true = NULL first, false = NULL last
val nullsLast = qb.from(Order::class.java).orderBy { o -> asc(o.description, Nulls.LAST).asc(o.id) }
assertEquals("select e0 from Order e0 order by e0.description asc nulls last, e0.id asc", nullsLast.toHql().hql())
// a direction from a variable: choose it outside the lambda
val dir = if (newestFirst) Direction.DESC else Direction.ASC
val byDate = qb.from(Order::class.java).orderBy { o -> sort(o.updateAt, dir).asc(o.id) }
assertEquals("select e0 from Order e0 order by e0.updateAt desc nulls last, e0.id asc", byDate.toHql().hql())
// the short form with a NULL position
val byName = qb.from(Order::class.java).orderBy({ it.customer?.name }, Direction.DESC_NULLS_LAST)
assertEquals("select e0 from Order e0 left join e0.customer j1 order by j1.name desc nulls last", byName.toHql().hql())
```

The lambda is analyzed only once. `dir` is read each time the query runs. If you pass another direction to the same lambda, the HQL and the result rows follow that direction. If the direction is `null`, an exception is thrown when the query runs.

Choose `dir` **outside** the lambda. An `if` inside a sort lambda is rejected (see [4.6](#46-rules-for-the-lambda-body)).

Example code: [`ManualKotlinSortTest.kt`](https://github.com/lambdaql/lambdaql/blob/main/query/src/test/kotlin/org/lambdaql/query/ManualKotlinSortTest.kt) (`nulls-and-direction`).

<a id="44-null-ordering-is-the-same-on-every-database"></a>
## 4.4 NULL ordering is the same on every database

The position of NULL differs by database.

| | H2 | MariaDB | Oracle |
|---|---|---|---|
| `ASC` default | NULL first | NULL first | NULL **last** |
| `DESC` default | NULL last | NULL last | NULL **first** |
| `NULLS FIRST/LAST` in SQL | Supported | **Not supported (syntax error)** | Supported |

lambdaQL solves this with one policy: **NULL is the smallest value**.

- `ASC` = `ASC_NULLS_FIRST`
- `DESC` = `DESC_NULLS_LAST`

This is the same as the Kotlin comparator `nullsFirst(naturalOrder())`.
With this policy, all three databases return the same order (for numbers and dates).

**How lambdaQL writes it.** For a key that can be NULL, lambdaQL always writes the NULL position in the HQL. Example: `e0.description asc nulls first`.
A key that can never be NULL (a JVM primitive such as `active: Boolean` or `qty: Int`, or the `@Id`) has no `nulls` part.
lambdaQL looks at the JPA metadata, not at the Kotlin type. So `id`, the `@Id` (`Long?` in Kotlin), has no `nulls` part, and `description` (`String?`) gets one (see [4.10](#410-reusable-and-external-sorts)).
A column after an association gets one, because it is NULL when there is no association (there can be orders without a customer). It does not get one if every association step of the path is required (`optional = false`) and the value can never be NULL.

Then Hibernate writes the SQL for each database. If the position is the same as the database default, it leaves out this clause.
MariaDB has no `NULLS` syntax, so Hibernate writes a non-default position as a `CASE` expression.

The SQL that is made:

| What you write | H2 | MariaDB | Oracle |
|---|---|---|---|
| `asc(key)`, `desc(key)` (`ASC`, `DESC`) | No extra clause (already the default) | No extra clause | Adds `nulls first` / `nulls last` |
| A NULL position that is the same as the database default (`asc(key, nulls)`, `desc(key, nulls)`, `*_NULLS_*`) | No extra clause | No extra clause | No extra clause |
| A NULL position that is **not** the database default | `nulls first/last` | Hibernate writes `case when x is null ...` | `nulls first/last` |
| A key that can never be NULL (any direction) | No extra clause | No extra clause | No extra clause |

> [!TIP]
> On MariaDB, `asc(key, Nulls.LAST)` (`ASC_NULLS_LAST`) and `desc(key, Nulls.FIRST)` (`DESC_NULLS_FIRST`) become a `CASE` expression. The database cannot use an index for this sort. If you can, use `asc(key)` / `desc(key)`.

<a id="45-what-a-sort-key-can-be"></a>
## 4.5 What a sort key can be

| Key | Allowed | Notes |
|---|---|---|
| Column: `o.price` | Yes | Nullable keys (`Double?`, `String?`) are fine |
| To-one path: `o.customer?.name`, `o.customer!!.name` | Yes | `left join` (inner join for a required association), see below |
| `@Lob` column | Yes | Oracle rejects it. `LQL-5010` at `DEBUG` level, see below |
| `@Enumerated(EnumType.STRING)` enum column | Yes | Sorted by name (not by declaration order). `LQL-5011` at `DEBUG` level, see below |
| Arithmetic: `o.price * 2`, `+`, `-` | Yes | `(e0.price * 2.0)` |
| Widening conversion: `o.status.toLong()` | Yes | The conversion does not appear in the HQL |
| Elvis on a non-boolean value: `o.description ?: ""` | Yes | `coalesce(e0.description, '') asc nulls first` |
| A value that does not use the entity: `asc(1)`, a captured value | **Rejected** | See [4.6](#46-rules-for-the-lambda-body) |
| `if` inside the key value: `asc(if (o.isActive) 0 else 1)` | Yes | `case when` ([3.11](03-where.md#311-values-chosen-by-a-condition)) |
| `if` that picks a sort function | **Rejected** (`LQL-2023`) | See [4.6](#46-rules-for-the-lambda-body) |

<!-- region: ManualKotlinSortTest.kt#sort-keys -->
```kotlin
// arithmetic, a widening conversion and the Elvis operator of a value
assertEquals("select e0 from Order e0 order by (e0.price * 2.0) asc",
    qb.from(Order::class.java).orderBy { o -> asc(o.price * 2) }.toHql().hql())
assertEquals("select e0 from Order e0 order by e0.status asc",
    qb.from(Order::class.java).orderBy { o -> asc(o.status.toLong()) }.toHql().hql())
val elvis = qb.from(Order::class.java).orderBy { o -> asc(o.description ?: "").asc(o.id) }
assertEquals("select e0 from Order e0 order by coalesce(e0.description, '') asc nulls first, e0.id asc", elvis.toHql().hql())
```

An `if` inside a key value becomes `case when`.

<!-- region: KotlinCaseWhenTest.kt#case-sort -->
```kotlin
// active orders first, then by price
val q = qb.from(Order::class.java).orderBy { o -> asc(if (o.isActive) 0 else 1).asc(o.price) }.limit(10)
assertEquals("select e0 from Order e0 order by case when e0.active = true then 0 else 1 end asc, e0.price asc, e0.id asc",
    q.toHql().hql())
```

**Association paths use `left join`.** In HQL, the simple path `order by o.customer.name` becomes an inner join on all three databases. Orders without a customer disappear.
lambdaQL adds a `left join` instead. Orders without a customer also stay in the result. For such orders, `j1.name` is NULL, so they come first with `asc`.

<!-- region: ManualKotlinSortTest.kt#sort-path -->
```kotlin
// a path used only for sorting is a left join: the orders without a customer stay
val q = qb.from(Order::class.java).orderBy { o -> asc(o.customer?.name).asc(o.id) }
assertEquals("select e0 from Order e0 left join e0.customer j1 order by j1.name asc nulls first, e0.id asc", q.toHql().hql())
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

You can see the NULL policy in the SQL. H2 and MariaDB leave out the clause when it is the same as their own default. Oracle's own default is the opposite, so it writes `asc nulls first` / `desc nulls last`. MariaDB has no `NULLS` syntax, so for a non-default position it first sorts by `case when … is null then … end`.

**A required association uses an inner join.** For an association mapped with `optional = false` (for example, `@ManyToOne(optional = false)`), the target always exists, so an inner join loses no rows.
If the step before is an optional association, or the path starts at an entity joined with `leftJoin`, the required association is a `left join` too. This keeps the rows where the step before has no target.
So such an association uses `join`, even for a path used only in a sort or select. Other associations use `left join`, as above.
If every association step of the path is required and the value can never be NULL, the sort does not get `nulls first/last` either.

The `order` of the example entity `OrderLine` is `@ManyToOne(optional = false)`.

<!-- region: ManualKotlinSortTest.kt#required-association -->
```kotlin
// order is optional = false: a sort or select path through it cannot lose rows, so it is an inner join
val sorted = qb.from(OrderLine::class.java).orderBy { l -> asc(l.order.price) }
assertEquals("select e0 from OrderLine e0 join e0.order j1 order by j1.price asc", sorted.toHql().hql())
val prices = qb.from(OrderLine::class.java).select { it.order.price }
assertEquals("select j1.price from OrderLine e0 join e0.order j1", prices.toHql().hql())
```

**Sorting a `@Lob` column.** If you use a `@Lob` column in `orderBy`, `distinct` or `groupBy`, H2 and MariaDB run it, but Oracle rejects it (ORA-22848, ORA-22849, measured). An `=` comparison works on all three databases.
lambdaQL does not change the query. It logs `LQL-5010` at `DEBUG` level once per column and use.

Each of the three queries below logs `LQL-5010` once.

<!-- region: ManualKotlinSortTest.kt#lob -->
```kotlin
// memo is @Lob: H2 and MariaDB sort it, group it and make it distinct, Oracle rejects it (ORA-22848, ORA-22849).
// lambdaQL keeps the query and logs LQL-5010 at DEBUG
qb.from(OrderLine::class.java).orderBy { l -> asc(l.memo) }.toHql()
qb.from(OrderLine::class.java).groupBy { it.memo }.select { it.memo }.toHql()
qb.from(OrderLine::class.java).select { it.memo }.distinct().toHql()
```

**Sorting an `EnumType.STRING` enum.** For an enum column mapped with `@Enumerated(EnumType.STRING)`, the database sorts by the string order of the constant **names**. A Java enum comparison follows the declaration order, so the result order can differ.
lambdaQL does not change the query. It logs `LQL-5011` at `DEBUG` level once per column. `ORDINAL` (or no `@Enumerated`) sorts by declaration order, so it is not logged.

The query below logs `LQL-5011` once.

<!-- region: ManualKotlinSortTest.kt#enum-string-sort -->
```kotlin
// kind is @Enumerated(EnumType.STRING): the database sorts by name, Kotlin by declaration order (LQL-5011, DEBUG)
val q = qb.from(Order::class.java).orderBy { o -> asc(o.kind) }
assertEquals("select e0 from Order e0 order by e0.kind asc nulls first", q.toHql().hql())
```

The alias is shared with `where`. If `where` already joined the same path, the sort uses that join.
If `where` used this path with an inner join, orders without a customer are already gone. If `where` used the path with a `left join`, the sort also uses that `left join` (see [3.13](03-where.md#313-association-paths)).

Example code: [`ManualKotlinSortTest.kt`](https://github.com/lambdaql/lambdaql/blob/main/query/src/test/kotlin/org/lambdaql/query/ManualKotlinSortTest.kt) (`sort-keys`, `sort-path`, `required-association`, `lob`, `enum-string-sort`), [`KotlinCaseWhenTest.kt`](https://github.com/lambdaql/lambdaql/blob/main/query/src/test/kotlin/org/lambdaql/query/KotlinCaseWhenTest.kt) (`case-sort`).

<a id="46-rules-for-the-lambda-body"></a>
## 4.6 Rules for the lambda body

The body must be **one key** or a **straight chain of `By` functions**.

<!-- region: ManualKotlinSortTest.kt#lambda-rules -->
```kotlin
// allowed: a straight chain of by calls
qb.from(Order::class.java).orderBy { o -> desc(o.price).asc(o.id) }
// rejected when orderBy is called: sort functions chosen by a condition (a condition inside one key is allowed)
val branch = assertThrows(LambdaQLException::class.java) {
    qb.from(Order::class.java).orderBy { o -> if (flag) desc(o.price) else asc(o.id) }
}
assertEquals("LQL-2023", branch.code())
// rejected: a key that does not use the entity
val constant = assertThrows(LambdaQLException::class.java) {
    qb.from(Order::class.java).orderBy { _ -> asc(1) }
}
assertEquals("LQL-3031", constant.code())
```

lambdaQL checks this when you call `orderBy` and throws `LambdaQLException` (`LQL-2023` for a sort function chosen by a condition, `LQL-3031` for a key that does not use the entity).
Every key must use the entity. A key made only of constants or captured values is rejected.

If you need to change the direction at run time, pass it as a variable: `sort(key, dir)`. If you need to change the key itself, build a query in each of two branches of normal Kotlin code.

Example code: [`ManualKotlinSortTest.kt`](https://github.com/lambdaql/lambdaql/blob/main/query/src/test/kotlin/org/lambdaql/query/ManualKotlinSortTest.kt) (`lambda-rules`).

<a id="47-order-of-calls"></a>
## 4.7 Order of calls

Write a query in the order `from(...).where { }.orderBy { }.limit(...).offset(...)`.
If you use only `limit` or `offset` without `orderBy`, no `order by` is added (see [4.8](#48-paging)).

<a id="48-paging"></a>
## 4.8 Paging

<!-- region: ManualKotlinSortTest.kt#page -->
```kotlin
val page = qb.from(Order::class.java)
    .where { it.status.toInt() == 1 }
    .orderBy { o -> desc(o.price) }
    .limit(2)      // page size
    .offset(2)     // skip 2 rows (page 2)
// limit and offset go to Hibernate; the id is added as the last key
assertEquals("select e0 from Order e0 where e0.status = 1 order by e0.price desc, e0.id asc", page.toHql().hql())
```

`limit` and `offset` are passed to Hibernate (`setMaxResults`, `setFirstResult`). The `status` of the example entity is a `short`, so the example compares with `it.status.toInt() == 1`. lambdaQL ignores this conversion.

`limit` and `offset` take a value of 0 or more. A negative value throws `IllegalArgumentException`.

lambdaQL does not write `LIMIT` in the HQL. Hibernate writes the right SQL for each database.

| Database | SQL |
|---|---|
| H2 | `offset ? rows fetch first ? rows only` |
| MariaDB | `limit ?, ?` |
| Oracle | `offset ? rows fetch first ? rows only` |

**Paging without `orderBy`.** If you call `limit` and `offset` without `orderBy`, no `order by` is added. The database decides which rows go on which page. To split pages in a stable way, use `orderBy`.

<!-- region: ManualKotlinSortTest.kt#page-only -->
```kotlin
// paging without orderBy: no order by, so which rows come is up to the database; use orderBy for stable pages
val q = qb.from(Order::class.java).where { it.isActive }.limit(2)
assertEquals("select e0 from Order e0 where e0.active = true", q.toHql().hql())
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

The paging SQL differs by database. H2 and Oracle take `fetch first ? rows only`, and MariaDB takes `limit ?`. With an offset, H2 and Oracle add `offset ? rows`, and MariaDB writes `limit ?,?`.

**First row and total count.**

- `orderBy { ... }.first()` returns the first row in that order as an `Optional`. It reads only one row. The `offset` is kept: `orderBy { ... }.offset(1).first()` returns the second row.
- `count()` counts all rows that match the condition. For a paged screen, keep the where-stage query in a value. Call `count()` on that value to get the total, and then call `orderBy { ... }.limit(...).toList()` to get the page.

<!-- region: ManualKotlinSortTest.kt#first-and-count -->
```kotlin
// keep the where step in a value: count() gives the number of all rows, orderBy ... limit gives one page
val active = qb.from(Order::class.java).where { it.isActive }
val total = active.count()
val page = active.orderBy { o -> desc(o.price) }.limit(2).toList()
// first() reads one row; offset(1).first() is the second row
val second = active.orderBy { o -> desc(o.price) }.offset(1).first()
```

See [Getting the result](02-getting-started.md#getting-the-result).

<a id="tie-breaker-automatic-id"></a>
### Tie-breaker (automatic `id`)

At the end of the HQL above there is `e0.id asc`, which lambdaQL added. The reasons are:

- Many rows can have the same `price`. The database can return such rows **in any order**. Oracle really does this (measured).
- Then the same row can appear twice on page 2 and page 3, or a row can be missing.

The rule: **if you use `orderBy` together with paging and the sort keys have no id, lambdaQL adds the root `@Id asc` as the last key.**

- It is added only once. If the keys already have the id (for example, `desc(o.id)`), it is not added.
- If the sort keys have a unique column of the main entity that can never be NULL, it is not added. This covers `@Column(unique = true)` with `nullable = false`, Hibernate `@NaturalId` and `@Id`, because this key alone decides the order of all rows.
  A unique column that can be NULL does not count, because NULL can be in many rows.
- Without `orderBy`, or without `limit` and `offset`, nothing is added.
- If there are explicit joins (`join`, `leftJoin`, `crossJoin`), the ids of all joined entities are also added, in join order (see [6.8](06-select-group.md#68-explicit-joins)).

The `code` of the example entity `OrderLine` is `@Column(unique = true, nullable = false)`.

<!-- region: ManualKotlinSortTest.kt#unique-key -->
```kotlin
// code is @Column(unique = true, nullable = false): it orders every row, so paging adds no id tie-breaker
assertEquals("select e0 from OrderLine e0 order by e0.code asc",
    qb.from(OrderLine::class.java).orderBy { l -> asc(l.code) }.limit(2).toHql().hql())
// a key that is not unique still gets the id tie-breaker
assertEquals("select e0 from OrderLine e0 join e0.order j1 order by j1.price asc, e0.id asc",
    qb.from(OrderLine::class.java).orderBy { l -> asc(l.order.price) }.limit(2).toHql().hql())
```

Example code: [`ManualKotlinSortTest.kt`](https://github.com/lambdaql/lambdaql/blob/main/query/src/test/kotlin/org/lambdaql/query/ManualKotlinSortTest.kt) (`page`, `page-only`, `first-and-count`, `unique-key`).

<a id="keyset-paging"></a>
### Keyset paging (`after`, `before`)

<!-- region: KotlinKeysetPagingTest.kt#keyset-after -->
```kotlin
// the next page: the rows after the last row of the page before
val next = qb.from(Order::class.java)
    .orderBy { o -> asc(o.price) }
    .after(page1.last())
    .limit(3)
assertEquals("select e0 from Order e0 where e0.price >= :p1 and (e0.price > :p1 or e0.id > :p2)"
    + " order by e0.price asc, e0.id asc", next.toHql().hql())

// the page before: the rows just before the first row of a page, still in the query order
val previous = qb.from(Order::class.java)
    .orderBy { o -> asc(o.price) }
    .before(whole[6])
    .limit(3)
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

`after(row)` returns the rows that come after that row, and `before(row)` returns the rows that come before it. lambdaQL reads the sort key values from the row and makes the condition.

- Unlike `offset`, it does not read and throw away the rows before the page, so a later page costs the same as an early page.
- If rows are added or deleted near the front, the rows of the next page do not shift.
- The tie-breaker id ([section above](#tie-breaker-automatic-id)) is the last key, so every row has exactly one place.
- If the first key can never be NULL, the condition starts with `e0.price >= :p1 and (...)`. The database can read the index of the first key as a range.
- `limit` and `offset` apply from that place. `before` reads in reverse order in SQL and returns the result in the original query order.

**A place given by values.** When you get values instead of a row, such as request parameters, and for `select` results, use `afterKeys` and `beforeKeys`.
Pass one value per sort key, in order. If the sort keys have no id, pass the id last. For a join query, pass the ids of the joined entities after it, in join order.

<!-- region: KotlinKeysetPagingTest.kt#keyset-keys -->
```kotlin
// the place given by values: one value per sort key, and the id last
val next = qb.from(Order::class.java)
    .orderBy { o -> desc(o.price) }
    .afterKeys(price, id)
    .limit(3)

// selected values have no row to read, so the place is given by values
val views = qb.from(Order::class.java)
    .orderBy { o -> desc(o.price) }
    .select { OrderView(it.id, it.price) }
    .afterKeys(price, id)
    .limit(3)
assertEquals("select e0.id, e0.price from Order e0 where e0.price <= :p1 and (e0.price < :p1 or e0.id > :p2)"
    + " order by e0.price desc, e0.id asc", views.toHql().hql())
```

**NULL keys.** NULL also has a place in the order. With `asc`, NULL comes first, so all values come after NULL.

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

Cases that are errors:

- Without `orderBy`, it is `IllegalStateException` (`LQL-4049`).
- If the number of values differs from the number of sort keys, it is `IllegalArgumentException` (`LQL-4050`).
- Only paths of the main entity can be read from a row. For a key that is a function or a calculation, or a key of a joined entity, pass values with `afterKeys` and `beforeKeys` (`LQL-4051`).
  A key that goes through a lazy association (`o.customer?.name`) also cannot be read after the persistence context is closed (`LQL-4051`).
- In a query on a derived table or CTE, you cannot use `before` and `beforeKeys` (`LQL-4052`). You can use `after` and `afterKeys`.

Example code: [`KotlinKeysetPagingTest.kt`](https://github.com/lambdaql/lambdaql/blob/main/query/src/test/kotlin/org/lambdaql/query/KotlinKeysetPagingTest.kt) (`keyset-after`, `keyset-keys`).

<a id="49-strings-and-special-values"></a>
## 4.9 Strings and special values

- String order follows the database collation. MariaDB `_ci` ignores case. Oracle uses `NLS_SORT`, which follows the JVM locale (for example, German order for `de_DE`). On Oracle, `NLS_SORT=BINARY` is recommended.
- Oracle stores `''` as NULL, so an empty string sorts like NULL.
- The order of `NaN` differs by database.

<a id="410-reusable-and-external-sorts"></a>
## 4.10 Reusable and external sorts

**`SortSpec`: a sort you can keep.** `SortSpec` is a sort that you keep in a value and use in many queries.
Make it like this: `SortSpec.of(Order::class.java) { o -> desc(o.id) }`. The lambda is the same as the lambda of `orderBy { o -> ... }`, so the same rules apply (see [4.6](#46-rules-for-the-lambda-body)).
Then pass it to `orderBy(spec)`.

<!-- region: ManualKotlinSortTest.kt#sort-spec -->
```kotlin
// keep it in a value (for example at the top level or in a companion object) and use it in many queries
val byDescription = SortSpec.of(Order::class.java) { o -> desc(o.description).asc(o.id) }
val q = qb.from(Order::class.java).where { it.isActive }.orderBy(byDescription)
assertEquals("select e0 from Order e0 where e0.active = true order by e0.description desc nulls last, e0.id asc",
    q.toHql().hql())
```

- A `SortSpec` cannot be changed. `then()` and `reversed()` return a new spec. So many queries and threads can safely share one spec. For example, you can keep it in a top-level `val`.
- lambdaQL checks the lambda when the spec is used in `orderBy`. Each lambda is analyzed only once.
- A captured value is the value at the moment the lambda was made. A spec in a top-level `val` keeps that value. If you need to change the direction at run time, use `orderBy { o -> sort(key, dir) }` (see [4.3](#43-direction)).
- You can also page after `orderBy(spec)`: `limit`, `offset`, `toList()`, `first()`.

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

The SQL is the same as when you write the same sort with `orderBy { o -> ... }`. Oracle's default for `desc` is the opposite, so it adds `nulls last` (see [4.4](#44-null-ordering-is-the-same-on-every-database)).

**`then()`: add keys after the existing keys.** `a.then(b)` sorts first by the keys of `a`. Rows with the same values are then sorted by the keys of `b`.
`then()` takes another `SortSpec` or a sort lambda.

<!-- region: ManualKotlinSortTest.kt#sort-spec-then -->
```kotlin
val byStatus = SortSpec.of(Order::class.java) { o -> asc(o.status) }
val byPrice = SortSpec.of(Order::class.java) { o -> desc(o.price) }
val q = qb.from(Order::class.java).orderBy(byStatus.then(byPrice))
assertEquals("select e0 from Order e0 order by e0.status asc, e0.price desc", q.toHql().hql())
// then() also takes a sort lambda
assertEquals("select e0 from Order e0 order by e0.status asc, e0.id desc",
    qb.from(Order::class.java).orderBy(byStatus.then { o -> desc(o.id) }).toHql().hql())
```

`status` (`short`) and `price` (`double`) can never be NULL, so the HQL has no `nulls` part.

**`reversed()`: reverse all keys.** `spec.reversed()` turns every key around. The NULL position is reversed too: `asc` (NULL first) becomes `desc` (NULL last). So the whole row order is turned around exactly.
This is the same as `Direction.reversed()` (see [4.3](#43-direction)). `spec.reversed().reversed()` gives back the original order.

<!-- region: ManualKotlinSortTest.kt#sort-spec-reversed -->
```kotlin
val spec = SortSpec.of(Order::class.java) { o -> asc(o.description).asc(o.id) }
// every key is reversed, the NULL position too: asc nulls first -> desc nulls last
val q = qb.from(Order::class.java).orderBy(spec.reversed())
assertEquals("select e0 from Order e0 order by e0.description desc nulls last, e0.id desc", q.toHql().hql())
```

The result rows of `reversed()` are in exactly the reverse of the original order.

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

H2 and MariaDB already put NULL last for `desc`, so they write no extra syntax. Oracle adds `nulls last`.

**`SortSpec.ofPath`: a sort made from a property name.** `SortSpec.ofPath(Order::class.java, "customer.name", Direction.DESC)` makes a spec from a property path. Use it for sort keys that come as strings from outside the code. The Spring module turns a Spring `Sort` into a spec in this way (see [12.5](12-spring-data-jpa.md#125-spring-sort-and-pageable)).
Each part of the path must be a persistent attribute, and the last part must be a basic value. Other paths are an error.
The sort policy decides which names are allowed (see [Sort policy](#sort-policy) below). If there is no policy and no `@Sortable` field, any persistent attribute is accepted, and lambdaQL logs `LQL-5003` (the default level is `INFO`).
<!-- region: ManualKotlinSortTest.kt#sort-spec-path -->
```kotlin
// for sorts chosen outside the code (the Spring module uses it); only real properties are accepted
val byName = SortSpec.ofPath(Order::class.java, "customer.name", Direction.DESC)
    .then(SortSpec.ofPath(Order::class.java, "id", Direction.ASC))
val q = qb.from(Order::class.java).orderBy(byName)
assertEquals("select e0 from Order e0 left join e0.customer j1 order by j1.name desc nulls last, e0.id asc", q.toHql().hql())
assertThrows(IllegalArgumentException::class.java) {
    qb.from(Order::class.java).orderBy(SortSpec.ofPath(Order::class.java, "price; drop table x", Direction.ASC))
}
```

<a id="sort-policy"></a>
### Sort policy: allowed external names

**Implemented**.

A sort name that comes from outside the code (a request parameter, a Spring `Sort` or `Pageable`) can point to any persistent attribute.
A **sort policy** decides which names are allowed.

- `SortRules<T>` is the list of allowed names for one entity. Each column is given as a lambda.
- `SortPolicy` holds the rules for each entity and the mode (`SortMode`). You register one policy per `EntityManagerFactory`, that is, per persistence unit. Every `QueryBuilder` and repository that uses that factory uses this policy.
- You can give rules without code with `@Sortable` on entity fields (see [`@Sortable` rules](#rules-from-sortable) below).

The rules of an entity come from **one place** only, in this order: the `SortRules` of the policy (in code or a Spring `SortPolicy` bean), the Spring Boot properties `lambdaql.sort.*` (see [12.5](12-spring-data-jpa.md#sort-policy-with-spring)), and the `@Sortable` fields of the entity.
Rules from two places are not merged.

**What is checked.** Only sorts made from strings are checked: `SortSpec.ofPath`, and Spring `Sort` or `Pageable` (the Spring module uses `ofPath`, see [12.5](12-spring-data-jpa.md#sort-policy-with-spring)).
Sort lambdas (`orderBy { o -> ... }`, `SortSpec.of`) are developer code, so they are not checked.

| Rule | Allowed external name |
|---|---|
| `allow { it.price }` | `price` (the path of the column) |
| `allow { it.customer?.name }` | `customer.name`. A path through an association is allowed only when you name it like this |
| `alias("newest") { it.updateAt }` | `newest`. The sort key is `updateAt`. The path `updateAt` itself is **not** an external name, so the property name is not shown to the client |

A rule must be a column of the entity.
Other keys (for example, `allow { it.price * 2 }`) are rejected with `LQL-4041` when the rule is first used.

| `SortMode` | What happens to a name that the rules do not allow |
|---|---|
| `OFF` | The sort runs. No check |
| `INFO` | The sort runs, and `LQL-5003` is logged at `INFO` level once per entity and name. At most 1,000 names are logged per policy. **This is the default:** if no policy is registered, `INFO` is used, and the rules come only from `@Sortable` |
| `WARN` | Same as `INFO`, but the log level is `WARN` |
| `STRICT` | Rejected with `SortNotAllowedException` (`LQL-4040`). For an entity with no rules and no `@Sortable` field, every name is rejected |

So before you register a policy, `LQL-5003` is logged once per entity for each external sort name that `@Sortable` does not allow.
To reject unknown names, register a policy with `STRICT`. To turn off the check, register one with `OFF`.

| Method | What it does |
|---|---|
| `SortPolicy.of(mode, rules...)` | Makes a policy from a mode and rules per entity |
| `SortPolicy.register(emf, policy)` | Registers the policy of a persistence unit. Replaces the earlier policy |
| `SortPolicy.unregister(emf)` | Removes the policy. Goes back to the default (`INFO`, only `@Sortable` rules) |
| `SortPolicy.find(emf)` | Returns the registered policy (`Optional`) |
| `SortPolicy.effective(emf)` | Returns the policy in effect. The default if no policy is registered |

In Spring Boot, define a `SortPolicy` bean instead of calling `register` (see [12.5](12-spring-data-jpa.md#sort-policy-with-spring)).

A registered policy keeps applying to all queries of that persistence unit. When you no longer need the policy, remove it with `SortPolicy.unregister(emf)`.

<!-- region: ManualKotlinSortTest.kt#policy -->
```kotlin
val orderRules = SortRules.of(Order::class.java)
    .allow { it.price }                      // the name "price"
    .allow { it.customer?.name }             // an association path: allowed only when listed
    .alias("newest") { it.updateAt }         // the outside name "newest" sorts by updateAt
SortPolicy.register(emf, SortPolicy.of(SortMode.STRICT, orderRules))

val newest = qb.from(Order::class.java).orderBy(SortSpec.ofPath(Order::class.java, "newest", Direction.DESC))
assertEquals("select e0 from Order e0 order by e0.updateAt desc nulls last", newest.toHql().hql())
// not in the rules, and the path behind an alias: SortNotAllowedException when orderBy is called
for (name in listOf("description", "updateAt")) {
    val e = assertThrows(SortNotAllowedException::class.java) {
        qb.from(Order::class.java).orderBy(SortSpec.ofPath(Order::class.java, name, Direction.ASC))
    }
    assertEquals("LQL-4040", e.code())
}
// a sort lambda is your code: never checked
assertEquals("select e0 from Order e0 order by e0.description asc nulls first",
    qb.from(Order::class.java).orderBy { o -> asc(o.description) }.toHql().hql())
```

<a id="rules-from-sortable"></a>
**`@Sortable` rules.** `@org.lambdaql.Sortable` on a field or getter of the entity also makes a rule.

| Annotation | Allowed external name |
|---|---|
| `@Sortable` on the field `name` | `name` |
| `@Sortable("level")` on the field `grade` | `level`. The sort key is `grade` (alias) |
| `@Sortable(path = "name")` on the association field `customer` | `customer.name` |

- lambdaQL reads only the annotations of the entity given in `from(...)`. Annotations of other entities do not allow association paths, so give `path` on the association field.
- The annotations are used only when the policy has no rules for that entity (code, Spring bean, Spring Boot properties).
- They also work in the default `INFO` mode with no registered policy.

The example entity `Customer` (a Java class) has `@Sortable` on `name` and `@Sortable("level")` on `grade`. The example runs with a registered `STRICT` policy that has rules only for `Order`.

<!-- region: ManualKotlinSortTest.kt#annotation -->
```kotlin
// Customer has no rules in the policy, so its @Sortable fields are the rules:
//   @Sortable private String name;   @Sortable("level") private Integer grade;
val byLevel = qb.from(Customer::class.java).orderBy(SortSpec.ofPath(Customer::class.java, "level", Direction.DESC))
assertEquals("select e0 from Customer e0 order by e0.grade desc nulls last", byLevel.toHql().hql())
assertThrows(SortNotAllowedException::class.java) {
    qb.from(Customer::class.java).orderBy(SortSpec.ofPath(Customer::class.java, "id", Direction.ASC))
}
```

<a id="rules-as-strings"></a>
**Rules as strings.** `allowPath(String...)` and `aliasPath(name, path)` take property paths as strings. They are for configuration files, and the Spring Boot properties in [12.5](12-spring-data-jpa.md#sort-policy-with-spring) use this form.
The paths are checked against the entity when the rule is first used. In code, use the lambda forms `allow` and `alias`.

<!-- region: ManualKotlinSortTest.kt#string-paths -->
```kotlin
// the string forms used by configuration files (lambdaql.sort.allow / lambdaql.sort.alias)
SortPolicy.register(emf, SortPolicy.of(SortMode.STRICT,
    SortRules.of(Order::class.java).allowPath("price", "customer.name").aliasPath("newest", "updateAt")))
assertEquals("select e0 from Order e0 order by e0.updateAt desc nulls last",
    qb.from(Order::class.java).orderBy(SortSpec.ofPath(Order::class.java, "newest", Direction.DESC)).toHql().hql())
// in STRICT mode a name that is not in the rules is rejected, even when it is not a property
assertThrows(SortNotAllowedException::class.java) {
    qb.from(Order::class.java).orderBy(SortSpec.ofPath(Order::class.java, "noSuchName", Direction.ASC))
}
```

- The check happens when the spec is passed to `orderBy`, before the path is read.
  So in `STRICT` mode, a name that is not in the rules throws `SortNotAllowedException` even if it is not an attribute.
- Rules belong to one entity class. If you pass `SortRules` for the same class twice, the last one is used.
- `SortNotAllowedException` is a `LambdaQLException` (see [11. Errors and languages](../11-errors-and-languages.md#exceptions)).
  lambdaQL has no web dependency. For an example HTTP 400 response, see [12.5](12-spring-data-jpa.md#sort-policy-with-spring).
- If you take a name and a direction from a request, read the direction with `Direction.parse` (see [4.3](#43-direction)) and the name with `SortSpec.ofPath`.

Example code: [`ManualKotlinSortTest.kt`](https://github.com/lambdaql/lambdaql/blob/main/query/src/test/kotlin/org/lambdaql/query/ManualKotlinSortTest.kt) (`sort-spec`, `sort-spec-then`, `sort-spec-reversed`, `sort-spec-path`, `policy`, `annotation`, `string-paths`).

<a id="411-sorting-inside-subqueries"></a>
## 4.11 Sorting inside subqueries

A sort inside a subquery is kept only when it is used with `limit` (top-1 or top-N).
Without `limit`, it does not change the result, so lambdaQL removes the sort and logs a warning.
See [5. Subqueries](05-subquery.md#59-sorting-inside-a-subquery).

<a id="412-rules-summary-s1-to-s14"></a>
## 4.12 Rules summary (S1 to S14)

| # | Rule | Status |
|---|---|---|
| S1 | A sort is one lambda: one key (`{ it.price }`, with an optional `Direction`) or keys made with the functions of `By` (`{ o -> desc(...) }`). For a join, `{ o, c -> ... }` | Implemented. The join form `{ o, c -> }` is also implemented |
| S2 | A key must use a value of the entity (Kotlin nullable keys are allowed). The entity itself cannot be a key | Implemented |
| S3 | The direction is set with `asc` / `desc` or `sort(key, Direction)`. `asc(key)`/`desc(key)` (`ASC`/`DESC`) use the NULL policy, and `asc(key, nulls)`, `desc(key, nulls)` and `*_NULLS_*` are used as written | Implemented |
| S4 | The body is only one key or a straight chain of `By` functions. No `if` or `when` that picks a sort function, and no loops. An `if` inside a key value becomes `case when` | Implemented |
| S5 | `orderBy` once per query. No `where` after `orderBy`. No `orderBy` after `limit` | Implemented |
| S6 | Reuse with `SortSpec` (`of`, `ofPath`, `then`, `reversed`, `orderBy(spec)`). External strings are checked by the sort policy of the persistence unit (`SortRules`, `SortPolicy`, `SortMode`, see [4.10](#sort-policy)) | Implemented |
| S7 | Keys: columns, to-one paths, `+ - *`, widening conversions. An `if` inside a key value becomes `case when`. Kotlin `?.` is read as a path | Implemented |
| S8 | An association path used only in `orderBy` uses a `left join`, so rows without the association are kept. A required association (`optional = false`) loses no rows, so it is an inner join (A4). If the same path is used in `where`, the sort uses the join of `where` | Implemented |
| S9 | With `orderBy` and paging together, the root `@Id asc` is added when the keys have no id. Without `orderBy`, no `order by` is added. The ids of explicitly joined entities are added too. If the keys have a unique column that can never be NULL (`unique = true` and `nullable = false`, `@NaturalId`), it is not added (A5) | Implemented |
| S10 | The analysis result is cached per lambda. A captured `Direction` is read on each call | Implemented |
| S11 | A Spring `Sort.Order` maps 1:1 to a `Direction` (Spring module, see [12.5](12-spring-data-jpa.md#125-spring-sort-and-pageable)). Property names go through the check of the sort policy, and aliases are passed as they are | Implemented (`ignoreCase` is not supported). Also works with the sort policy |
| S12 | Join queries use the same shape: from `{ o, c -> }` up to 10 entities | Implemented (see [6.8](06-select-group.md#68-explicit-joins)) |
| S14 | Subquery sort: kept with `limit`, removed with a warning without it (see chapter 5) | Implemented |

<a id="413-fetching-associations"></a>
## 4.13 Fetching associations (`fetch`)

`fetch { path }` reads associations of the result entities in the same run.
If you read a lazy (`LAZY`) association for each row, as many extra SQL statements run as there are rows (N+1). An association named by `fetch` is read when the query runs, so these SQL statements are gone, and you can read the association even after the persistence context is closed.

<!-- region: KotlinFetchQueryTest.kt#fetch-to-one -->
```kotlin
// read the orders and their customers with one query (left join fetch)
val orders = qb.from(Order::class.java)
    .fetch { it.customer }
    .toList()
val names = orders.map { it.customer?.name }   // no query per order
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

The path rules are:

- A path is a chain of properties that starts at the entity argument (`{ it.customer }`, `{ it.customer?.orders }`). You can use `?.`.
- Every middle step must be a to-one association. The last step is a to-one association or a collection.
- A path that goes on after a collection (`{ it.orders.first().customer }`) is not allowed.
- To name many paths, call `fetch` again for each one. If you name the same path many times, it is read only once.
- The collection path `{ it.customer?.orders }` also reads its first part, `it.customer`.
- `fetch` applies to the run no matter at which stage you call it: `where`, `orderBy` or `limit`.
- `fetch` changes the query object that you call it on. Like hints, it is shared with the earlier stages, so if you later reuse the same base query for a `select` that holds only values or for `groupBy`, `LQL-3075` or `LQL-3076` is thrown.

<a id="fetch-execution-and-sql-count"></a>
### How it runs, and the number of SQL statements

| End of the path | How it runs | Number of SQL statements |
|---|---|---|
| To-one association | Adds `left join fetch` to the main query. If a condition or a sort joins the same path, the fetch is added to that join. | 1 |
| Collection | After the main query, collects the owner entities of the collection and runs `select x from Customer x left join fetch x.orders where x in :owners`. | 1 for the main query + 1 per collection path (per 500 owners) |

A to-one path used only in `fetch` is a `left join`, so rows without the association (orders without a customer) stay in the result.

If the same path is used in a condition, `fetch` is added to the inner join of the condition. There is one alias.

<!-- region: KotlinFetchQueryTest.kt#fetch-where-join -->
```kotlin
// the condition joins the customer with an inner join, and the fetch uses that join (one alias, no left join)
val query = qb.from(Order::class.java)
    .where { it.customer?.name == "Kim" }
    .fetch { it.customer }
assertEquals("select e0 from Order e0 join fetch e0.customer j1 where j1.name = 'Kim'", query.toHql().hql())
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

A collection path runs one more query after the main query. The example below runs 2 SQL statements, no matter how many orders there are.

<!-- region: KotlinFetchQueryTest.kt#fetch-collection -->
```kotlin
// read the orders and their customers, then the orders of those customers with one more query
val orders = qb.from(Order::class.java)
    .fetch { it.customer?.orders }
    .toList()
```

The collection query works as follows.

- The owners come from the result rows. For a collection of the root, the owner is the entity of the row. For a collection after a to-one association, it is the entity at the end of that path. In the example above, the owner is the customer of the order.
- Null owners are left out, and an owner that appears in many rows is passed only once, by identity. If one customer appears in many order rows, the orders of that customer are not duplicated.
- If there are more than 500 owners, one query runs per 500 owners. The reason is the limit of 1000 elements in an IN list on Oracle and the limit of 2100 parameters on SQL Server.
- The result of this query is not used. Hibernate fills the collections of the owner entities in the persistence context.
- Entity collections (`@OneToMany`), `@ElementCollection` lists and `Map` collections are read in the same way.

The reasons why the collection is not read with `join fetch` in the main query are:

- If one owner appears in many rows of the result, the elements of a `List` collection are duplicated. When `o.customer.orders` was read with `join fetch` in one query on a list of orders, a customer with 2 orders was read with 3, and a customer with 3 orders was read with 5. Adding `distinct` gave the same result (measured on H2, Hibernate 7.4 and 6.6).
- Together with paging, Hibernate reads all rows and then cuts the page in memory. Hibernate reports this behavior with the warning `HHH90003004`. It was not measured in lambdaQL.

<a id="fetch-and-paging"></a>
### Paging and result functions

- A to-one `fetch` does not add rows. `limit`, `offset`, `first()`, `one()`, keyset (`after`, `before`) and the tie-breaker id ([4.8](#tie-breaker-automatic-id)) are the same as without `fetch`.
- With a collection `fetch`, the page of the main query is decided first, and the collection query runs only for the owners on that page. `limit(2)` returns 2 customers, and all orders of both customers are read.
- If `one()` has a collection `fetch` and there are 2 or more rows, `NonUniqueResultException` is thrown after the collections of two rows are read. One more query runs only in this error case.
- `count()` and `exists()` ignore `fetch`, because the result is the same.

<a id="fetch-in-select"></a>
### Using it with `select`

If `select` holds an entity (the entity itself, an association path, or a data class or `Pair` that takes an entity), you can read the associations of that entity with `fetch`. Call `fetch` before `select`.

<!-- region: KotlinFetchQueryTest.kt#fetch-projection -->
```kotlin
// the data class holds the customer entity: its orders are read with one more query, before the rows are made
val views = qb.from(Order::class.java)
    .fetch { it.customer?.orders }
    .select { o -> OrderView(o.id, o.customer) }
    .toList()
```

<!-- region: KotlinFetchQueryTest.kt#fetch-pair -->
```kotlin
// a Pair can hold the entity too
val pairs = qb.from(Order::class.java)
    .fetch { it.customer?.orders }
    .select { o -> o.id to o.customer }
    .toList()
```

- The `fetch` path must pass through a selected entity. In the example above, the selected `o.customer` is the first part of the path `it.customer?.orders`.
- If the path after the selected entity is a collection, the collection query runs before the data classes are made. An entity that appears in many rows or many columns is passed only once.
- If the path after the selected entity is to-one, `join fetch` is added to that entity and it is read in the same query. For example, the HQL of `fetch { it.customer }` with `select { o -> o.id to o }` is `select e0.id, e0 from Order e0 left join fetch e0.customer j1`, and there is one SQL statement.
- If the selected entity is the whole path (`fetch { it.customer }` with `select { it.customer }`), the entity is already read, so there is no extra work.

With `fetch`, the result rows are the same as without `fetch`.

<a id="fetch-in-join-queries"></a>
### Explicit join queries

In an explicit join query ([6.8](06-select-group.md#68-explicit-joins)), the `fetch` lambda takes all entity arguments of that stage. A path can start at any argument.

<!-- region: KotlinFetchQueryTest.kt#fetch-join -->
```kotlin
// the fetch lambda gets all entities of the join; the result is the main entity, so the path starts at o
val orders = qb.from(Order::class.java)
    .join(Customer::class.java) { o, c -> o.customer?.id == c.id }
    .where { _, c -> c.name == "c3" }
    .fetch { o, _ -> o.customer }
    .toList()
```

- The result of `toList()` is the main entity (`o`), so the path starts at `o`.
- A path that starts at a joined entity (`c`) is for when you put `c` into the result with `select { o, c -> ... }`. If `c` is not in the result, it is an error (`LQL-3075`).
- A `fetch` called before `join` also applies to the join query. A path added after `join` does not affect the query before `join`.

<a id="fetch-entity-manager"></a>
### Persistence context and transactions

A collection `fetch` must run the main query and the collection query in the same persistence context. lambdaQL runs them as follows, depending on the `EntityManager` of the builder. If you name only to-one paths, there is one query, so it runs in the same way as without `fetch`.

| `EntityManager` of the builder | How it runs |
|---|---|
| `QueryBuilder(emf)` | Runs both queries in one new `EntityManager` and closes it. The returned entities are detached, and their collections are filled. |
| A plain `EntityManager` | Runs both queries in that `EntityManager`. No transaction is needed. |
| A Spring shared `EntityManager`, inside a transaction or with a bound `EntityManager` (open-in-view, `SUPPORTS`) | Runs both queries in the bound `EntityManager`. The returned entities are in that persistence context, so inside a transaction, changes to the entities are saved. |
| A Spring shared `EntityManager`, with no bound `EntityManager` (outside a transaction) | Runs both queries in one new `EntityManager` and closes it. The returned entities are detached, and their collections are filled. |
| Any other `EntityManager` whose persistence context changes on each call | If `EntityManager.contains` does not confirm the first entity of the main query, the main query runs again in a new `EntityManager`, and then the collection query runs. In this case the main query runs twice. |

Hints and flush work as follows.

- `readOnly()`, `fetchSize(n)` and `hint(...)` also apply to the collection query. The collection elements of a read-only query are read-only too.
- Hints for entity graphs (`jakarta.persistence.fetchgraph`, `loadgraph`), the query cache (`org.hibernate.cacheable` and so on) and locks (`org.hibernate.lockMode` and so on) are not passed to the collection query.
  The reasons are that an entity graph is for the entities of the main query, that a query answered from the cache may not fill the collections, and that the main query has already taken the locks. These reasons are the basis of the implementation, and they were not measured.
- If the main query has `jakarta.persistence.fetchgraph`, the collection query gets an empty fetch graph of the parent entity.
  The collection query reads the parents again, so without a graph the other EAGER associations of the parents would be loaded again (measured: 3 extra selects for 3 parents with an EAGER `@ManyToOne`).
- The flush mode is not changed. With the default `AUTO`, new elements that are not flushed yet are written before the collection query and are included in the collection.

**Changes at the same time.** If another transaction changes the collection between the main query and the collection query, the collection has the content at the time of the collection query. The result rows (the page) have the content at the time of the main query.

<a id="fetch-and-tostream"></a>
### Using it with `toStream()`

- A to-one `fetch` is a join of the main query, so a stream also reads it with one cursor. To use an association while you read a stream, name it with a to-one `fetch` (see [`toStream()`](02-getting-started.md#tostream)).
- With a collection `fetch`, `toStream()` reads all rows and collections first, as `toList()` does, and then passes them on as a stream. The queries run when you call `toStream()`, not when you consume the stream, and no cursor is opened, so no transaction is needed.
- When another query ran in the same `EntityManager` while a cursor was open, the stream was closed outside a transaction (except on MariaDB with the default fetch size), and in MySQL streaming mode it failed inside a transaction too (measured on five databases, Hibernate 6 and 7). So the collection query runs after all rows are read without a cursor.

<a id="fetch-errors"></a>
### Errors

All errors are `TranslationException`.

| Case | Code | When |
|---|---|---|
| The last step is not an association (`{ it.price }`, an embedded value) | `LQL-3072` | Calling `fetch` |
| An expression that is not a path (the entity itself `{ it }`, a calculation, a condition) | `LQL-3073` | Calling `fetch` |
| A path that goes on after a collection | `LQL-3074` | Calling `fetch` |
| The result has no entity that the path passes through: a `select` that holds only values, a `select` that holds only entities outside the path, or a path that starts at a joined entity with `toList()` of a join query | `LQL-3075` | Running the query, `toHql()` |
| A `groupBy` result | `LQL-3076` | Running the query, `toHql()` |

`LQL-3075` and `LQL-3076` are thrown when you run the query or call `toHql()`, not when you call `fetch` or `select`. The reason is that the `fetch` list is shared between stages, so a path can be added at an earlier stage even after `select`.
`toStream()` also runs the query, so it throws these errors too.

Example code: [`KotlinFetchQueryTest.kt`](https://github.com/lambdaql/lambdaql/blob/main/query/src/test/kotlin/org/lambdaql/query/KotlinFetchQueryTest.kt) (`fetch-to-one`, `fetch-where-join`, `fetch-collection`, `fetch-projection`, `fetch-pair`, `fetch-join`).

<a id="414-lazy-others"></a>
## 4.14 Keeping other EAGER associations lazy (`lazyOthers()`)

`lazyOthers()` reads only the associations named by `fetch`, and leaves the other associations that are mapped EAGER on the entity lazy for this query.
Use it when an entity model has many EAGER associations and you want to make one query lighter without changing the mapping.

The example entity `Crate` has a customer (`@ManyToOne`, EAGER because no fetch type is written) and a list of tags (`@ElementCollection`).

<!-- region: KotlinLazyOthersTest.kt#lazy-others -->
```kotlin
// the crates only: the customer, mapped EAGER, stays lazy for this query
val crates = qb.from(Crate::class.java)
    .lazyOthers()
    .orderBy { asc(it.id) }
    .toList()
```

<!-- region: KotlinLazyOthersTest.kt#lazy-others-fetch -->
```kotlin
// the customer is named by fetch, so it is read with a join; other EAGER associations stay lazy
val crates = qb.from(Crate::class.java)
    .fetch { it.customer }
    .lazyOthers()
    .toList()
```

### Associations read and the number of SQL statements

For 3 `Crate` rows (measured on H2, Hibernate 7.4 and 6.6).

| Query | Associations read | Number of SQL statements |
|---|---|---|
| `from(Crate::class.java).toList()` | The customer (EAGER) | One more select per customer |
| `.lazyOthers()` | None | 1 |
| `.fetch(customer).lazyOthers()` | The customer (join) | 1 |
| `.fetch(tags).lazyOthers()` | The tags | 2 (the main query and the collection query) |

- When the query runs, the main query gets the JPA hint `jakarta.persistence.fetchgraph`. The graph is a graph of the entity given to `from`, and its attributes are only the inverse one-to-one associations. The graph applies to all selected entities (measured), and the HQL does not change.
- A to-one association named by `fetch` is read with a join of the main query, and a collection is read with the collection query. The collection query also leaves the other EAGER associations of the parent lazy (see [4.13](#fetch-entity-manager)).
- It also applies to `select` results that hold entities and to the result entities of join queries. It has no effect on a `select` that picks only values.
- It also applies to `toStream()`.
- You can call it before or after `where`, `orderBy` and `join`, and before `select`. It applies to the whole query (the query after `select` or `groupBy` does not have it). Like hints, it changes the same query object as the earlier stages.

### Inverse one-to-one

An inverse `@OneToOne(mappedBy)` cannot be made lazy without bytecode enhancement.
If it is left as it is, a select runs for each row (N+1), so `lazyOthers()` puts this association into the graph and reads it with one join (measured: 4 SQL statements for 3 rows became 1).
An inverse one-to-one is recognized from the Hibernate mapping model, so one mapped in `orm.xml` is joined too. An inverse one-to-one in a subclass or inside an embedded value, and one of an entity read with `fetch`, are not joined, and a select runs for each row. In a build that uses bytecode enhancement, an inverse one-to-one that could really be lazy is joined too.

### Cautions

- If you read an association that was left lazy after the transaction or the `EntityManager` is closed, Hibernate throws `LazyInitializationException`. An EAGER mapping is often used to avoid this exception, so use `lazyOthers()` for queries that do not use the association or that read it inside a transaction.
- The number of columns does not go down. Without bytecode enhancement, all columns of the entity are read (measured). To read fewer columns, pick only the values you need with `select(...)`.
- Entities that are already in the persistence context stay in their loaded state.
- By the specification, a JPA provider may read more than the graph. The behavior above is the result measured on Hibernate 7.4 and 6.6.

### Errors

| Case | Code | When |
|---|---|---|
| `lazyOthers()` used together with an entity graph hint (`jakarta.persistence.fetchgraph`, `loadgraph`, also with the `javax` names) | `LQL-4065` (`IllegalStateException`) | Running the query, before SQL is sent |

It is not clear which of the two graphs to follow, so you cannot use both together. Name the associations to keep with `fetch`.

Example code: [`KotlinLazyOthersTest.kt`](https://github.com/lambdaql/lambdaql/blob/main/query/src/test/kotlin/org/lambdaql/query/KotlinLazyOthersTest.kt) (`lazy-others`, `lazy-others-fetch`).

<a id="415-lazy-path"></a>
## 4.15 Making only the named EAGER associations lazy (`lazy(path)`)

`lazy(path)` makes only the named associations lazy in this query, and reads the other EAGER-mapped associations as they are read without `lazy`.
Where `lazyOthers()` of [4.14](#414-lazy-others) reads only the named associations, `lazy(path)` leaves out only the named ones.

The `Pallet` of the example has a zone (`zone`), a carrier (`carrier`) and a label (`label`) as EAGER.
The zone in turn has a site (`site`) and a list of bins (`bins`, `@OneToMany(fetch = EAGER)`) as EAGER.

<!-- region: KotlinLazyPathTest.kt#lazy-path -->
```kotlin
// the carrier stays lazy; the zone with its site and bins, and the label are read as mapped
val pallets = qb.from(Pallet::class.java)
    .lazy { it.carrier }
    .orderBy { asc(it.id) }
    .toList()
```

### Associations read and the number of SQL statements

These numbers are for 3 `Pallet` rows (measured on H2 with Hibernate 7.4 and 6.6).

| Query | Lazy associations | SQL statements |
|---|---|---|
| `from(Pallet::class.java).toList()` | none | 7 |
| `.lazy({ it.carrier })` | carrier | 2 (the main query and the bins query) |
| `.lazy({ it.zone.site })` | site of the zone | 2 |
| `.lazy({ it.zone.bins })` | bins | 1 |

- The path rules are the same as for `fetch`. The middle steps are to-one associations, and the last step is a to-one association or a collection.
- A long path (`{ it.zone.site }`) makes only the association at the end of the path lazy. The zone in the middle of the path is read.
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

Example code: [`KotlinLazyPathTest.kt`](https://github.com/lambdaql/lambdaql/blob/main/query/src/test/kotlin/org/lambdaql/query/KotlinLazyPathTest.kt) (`lazy-path`).

---

[Kotlin track](README.md) | Previous: [3. Conditions (`where`)](03-where.md) | Next: [5. Subqueries](05-subquery.md) | [Java version of this page](../java/04-order-paging.md)
