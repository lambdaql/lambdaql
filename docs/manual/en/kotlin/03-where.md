<a id="3-conditions-where-kotlin"></a>
# 3. Conditions (`where`) (Kotlin)

[Kotlin track](README.md) | [Manual home](../README.md) | Previous: [2. Getting started](02-getting-started.md) | Next: [4. Sorting and paging](04-order-paging.md) | [Java version of this page](../java/03-where.md)

Common pages: [1. Overview](../01-overview.md) · [11. Errors and languages](../11-errors-and-languages.md)

---

<a id="31-the-idea-in-one-sentence"></a>
## 3.1 Overview

**A lambdaQL lambda is a query expression, not code.** lambdaQL does not call the lambda. It reads the bytecode opcodes.
So the Kotlin run-time rules (object identity for `===`, null checks that the compiler adds) do not apply to the parts that use entities.
An expression made only of captured values is computed in Kotlin first (see [3.4.2](#342-captured-values)).
lambdaQL uses its own rules. This chapter explains them.

If lambdaQL cannot read a lambda as a query, it throws an exception with a code (see [3.15](#315-what-is-rejected)).

<a id="32-example-entities"></a>
## 3.2 Example entities

All examples use the example entities (Java classes). The details are in [2. Getting started](02-getting-started.md#example-entities).

| Entity | Properties used in this chapter (Java types) |
|---|---|
| `Order` | `Long id`, `double price`, `short status`, `boolean active` (`isActive` in Kotlin), `String description`, `Integer cnt`, `String custName`, `LocalDateTime updateAt`, `Kind kind`, `Customer customer`, `Address address` |
| `Customer` | `int id`, `String name`, `Integer grade` |
| `Item` | `Long id`, `Order order`, `Double price`, `int qty` |
| `Coded` | `Long id`, `String code` (stored reversed by `@Convert`), `Boolean vip` (can be NULL, `YesNoConverter`) |

`price`, `status`, `active` and `qty` are primitive types, so they can never be NULL. Properties of reference types can be NULL, and in Kotlin they are platform types.
`status` is a `Short`, so the examples write `it.status.toInt() == 1`. lambdaQL ignores this conversion.

<a id="33-basic-form"></a>
## 3.3 Basic form

<!-- region: ManualKotlinStartTest.kt#first-query -->
```kotlin
val q = qb.from(Order::class.java).where { it.status.toInt() == 1 && it.price > 100.0 }
assertEquals("select e0 from Order e0 where e0.status = 1 and e0.price > 100.0", q.toHql().hql())
val orders: List<Order> = q.toList()
```

`qb` is a `QueryBuilder` (see [2. Getting started](02-getting-started.md#create-a-querybuilder)).

**SQL by database**

<!-- sql: to-hql -->
```sql
-- H2, MariaDB, MySQL, PostgreSQL, Oracle (same)
select …
from orders o1_0
where o1_0.status=1 and o1_0.price>100.0
```

The same query written in Java is in the [Java version of this page](../java/03-where.md).

You can call `where()` more than once. The conditions are joined with `AND`.

<!-- region: ManualKotlinWhereTest.kt#many-where -->
```kotlin
val q = qb.from(Order::class.java)
    .where { it.status.toInt() == 1 }
    .where { it.isActive }
assertEquals("select e0 from Order e0 where e0.status = 1 and e0.active = true", q.toHql().hql())
```

**SQL by database**

<!-- sql: many-where -->
```sql
-- H2, MariaDB, MySQL, PostgreSQL, Oracle (same)
select …
from orders o1_0
where o1_0.status=1 and o1_0.active=true
```

**`!!` is for the compiler.** If a property of a Kotlin entity is nullable, such as `Double?`, Kotlin does not compile `it.price > 100.0`, so you write `it.price!! > 100.0`. lambdaQL ignores `!!`.

<!-- region: ManualKotlinWhereTest.kt#bang -->
```kotlin
// !! is only for the compiler: lambdaQL ignores it, and rows with a NULL cnt are not returned
val q = qb.from(Order::class.java).where { it.cnt!! > 1 }
assertEquals("select e0 from Order e0 where e0.cnt > 1", q.toHql().hql())
```

Note: in the example, rows where the `cnt` column is NULL are not returned.

Example code: [`ManualKotlinStartTest.kt`](https://github.com/lambdaql/lambdaql/blob/main/query/src/test/kotlin/org/lambdaql/query/ManualKotlinStartTest.kt) (`first-query`), [`ManualKotlinWhereTest.kt`](https://github.com/lambdaql/lambdaql/blob/main/query/src/test/kotlin/org/lambdaql/query/ManualKotlinWhereTest.kt) (`many-where`, `bang`).

<a id="34-literals-and-captured-values"></a>
## 3.4 Literals and captured values

A value in a lambda goes into the HQL in a different way, depending on where the value comes from.
A constant written directly in the lambda becomes a **literal**. A value from outside the lambda, and a value computed without an entity value, becomes a **bind parameter**.

| Value | In the HQL | Example |
|---|---|---|
| A constant written directly in the lambda: a number (also with decimals), a string, `true`/`false`, `null`, an enum constant, a `const val` | **Literal** | `it.price > 100.0` → `e0.price > 100.0` |
| A captured value: a local `val` or `var`, a property, a function parameter | **Bind parameter** | `it.price > minPrice` → `e0.price > :p1` |
| A computed value (an expression without an entity value): `BigDecimal("1.5")`, `form.text.trim()`, `LocalDateTime.of(...)` | **Bind parameter** | `:p1` |

<a id="341-literals"></a>
### 3.4.1 Literals

<!-- region: ManualKotlinWhereTest.kt#literal -->
```kotlin
// constants written in the lambda: literals in the HQL, no parameter
val q = qb.from(Order::class.java).where { it.status.toInt() == 1 && it.description == "O'Brien" }
assertEquals("select e0 from Order e0 where e0.status = 1 and e0.description = 'O''Brien'", q.toHql().hql())
assertEquals(emptyMap<String, Any>(), q.toHql().parameters())
```

- A constant is the same on every call. So the SQL statement does not change, and the database can see the value when it makes the query plan.
- A single quote in a string is escaped (`'O''Brien'`). The string is a constant compiled into the class, not user input, so there is no SQL injection risk.
- A `const val` is also a literal, because the compiler copies the value into the lambda.
- An enum constant is written with its full class name (`e0.kind = org.lambdaql.query.Order$Kind.RUSH`). The SQL gets the stored value that matches the mapping (`'RUSH'` with `@Enumerated(STRING)`).

Example code: [`ManualKotlinWhereTest.kt`](https://github.com/lambdaql/lambdaql/blob/main/query/src/test/kotlin/org/lambdaql/query/ManualKotlinWhereTest.kt) (`literal`).

<a id="342-captured-values"></a>
### 3.4.2 Captured values

<!-- region: KotlinSelectTest.kt#captured -->
```kotlin
val min = 100.0
val q = qb.from(Order::class.java).where { it.price > min && it.status.toInt() == 1 }
assertEquals("select e0 from Order e0 where e0.price > :p1 and e0.status = 1", q.toHql().hql())
```

- A value from outside the lambda can come from a user, so it is not written into the SQL. It is sent as a bind parameter. Only the value changes on each call, and the SQL statement stays the same.
- The lambda is analyzed once, and the result is cached. Captured values are read again each time the query runs.
- A decimal captured value compared with an integer column is rounded to a whole number in the direction that keeps the result, and bound ([3.6](#36-numbers), "Integer columns and decimal values").

Besides local values, you can use properties of the class, properties of a captured object, and function calls that do not use the entity.

<!-- region: ManualKotlinWhereTest.kt#captured-kinds -->
```kotlin
val since = LocalDateTime.of(2026, 1, 1, 0, 0)
val local = qb.from(Order::class.java).where { it.updateAt > since }                     // a local val
assertEquals("select e0 from Order e0 where e0.updateAt > :p1", local.toHql().hql())

val property = qb.from(Order::class.java).where { it.status == defaultStatus }           // a property of this class
assertEquals("select e0 from Order e0 where e0.status = :p1", property.toHql().hql())

val objectProperty = qb.from(Order::class.java).where { it.price > filter.minPrice!! }   // a property of a captured object
assertEquals("select e0 from Order e0 where e0.price > :p1", objectProperty.toHql().hql())

val call = qb.from(Order::class.java).where { it.updateAt > LocalDateTime.of(2026, 1, 1, 0, 0) }   // a call without the entity
assertEquals("select e0 from Order e0 where e0.updateAt > :p1", call.toHql().hql())
```

`defaultStatus` is a property (`Short`) of the class that builds the query, and `filter` is a captured `PriceFilter` object.

| What is captured | How lambdaQL uses it |
|---|---|
| `val` (also `Long?`, `String`, ...) | Bind parameter |
| `var` | Bind parameter. The value is read **each time the query runs** |
| A property of the outer class (also `private`) | Read each time the query runs |
| A `val` of a `companion object`, a top-level `val`, a `val` of an `object` | Bind parameter |
| `const val` | Written into the HQL as a literal |
| Writing to a captured variable inside the lambda (`n++`) | **Rejected** |

- The parts that do not use the entity are computed in the application each time the query runs. The result is bound. Only the entity parts become SQL.
- What happens when a captured value is `null` is in [3.12.4](#3124-captured-null-values).

Example code: [`KotlinSelectTest.kt`](https://github.com/lambdaql/lambdaql/blob/main/query/src/test/kotlin/org/lambdaql/query/KotlinSelectTest.kt) (`captured`), [`ManualKotlinWhereTest.kt`](https://github.com/lambdaql/lambdaql/blob/main/query/src/test/kotlin/org/lambdaql/query/ManualKotlinWhereTest.kt) (`captured-kinds`).

<a id="35-comparisons"></a>
## 3.5 Comparisons

| Kotlin | HQL | Notes |
|---|---|---|
| `it.status == 1` | `e0.status = 1` | |
| `it.status != 1` | `e0.status <> 1` | NULL rows are not returned (see [3.12](#312-null-rules)) |
| `it.price!! > p` | `e0.price > :p1` | Also `<`, `<=`, `>=` |
| `it.updateAt!! > since` | `e0.updateAt > :p1` | In Kotlin, dates are compared with `<` and `>` |
| `it.updateAt!!.isAfter(since)` | `e0.updateAt > :p1` | `isBefore` is `<`, `isEqual` is `=` |
| `it.description!! < "m"` | `e0.description < 'm'` | Also `BigDecimal`, `LocalDate`, `BigInteger` |
| `it.status!!.compareTo(3) > 0` | `e0.status > 3` | `compareTo(..) op 0` becomes `op` |

<!-- region: KotlinTimeCompareTest.kt#is-after -->
```kotlin
val after = qb.from(Order::class.java).where { it.updateAt!!.isAfter(since) }
assertEquals("select e0 from Order e0 where e0.updateAt > :p1", after.toHql().hql())

val before = qb.from(Order::class.java).where { it.updateAt!!.isBefore(since) }
assertEquals("select e0 from Order e0 where e0.updateAt < :p1", before.toHql().hql())

val same = qb.from(Order::class.java).where { it.updateAt!!.isEqual(since) }
assertEquals("select e0 from Order e0 where e0.updateAt = :p1", same.toHql().hql())
```

A comparison with a nullable column follows the **SQL meaning**.

Note: in the example, rows where the `price`, `updateAt` or `description` column is NULL are not returned.

Example code: [`KotlinTimeCompareTest.kt`](https://github.com/lambdaql/lambdaql/blob/main/query/src/test/kotlin/org/lambdaql/query/KotlinTimeCompareTest.kt) (`is-after`).

<a id="351-date-functions"></a>
### 3.5.1 Date and time functions

Methods on the `LocalDate` and `LocalDateTime` values of an entity become standard HQL functions.
You can use them in `where`, `select`, `groupBy`, `orderBy` and `set`.

<!-- region: KotlinCalculationTest.kt#date -->
```kotlin
val q = qb.from(Order::class.java)
    .where { it.updateAt!!.year == 2026 }
    .groupBy { it.updateAt!!.year to it.updateAt!!.monthValue }
    .select { Month(it.updateAt!!.year, it.updateAt!!.monthValue, Agg.count()) }
assertEquals("select year(e0.updateAt), month(e0.updateAt), count(*) from Order e0 where year(e0.updateAt) = 2026" +
    " group by year(e0.updateAt), month(e0.updateAt)", q.toHql().hql())
```

| Kotlin | HQL |
|---|---|
| `year` | `year(x)` |
| `monthValue` | `month(x)` |
| `dayOfMonth` | `day(x)` |
| `hour`, `minute` | `hour(x)`, `minute(x)` |
| `second` | `cast(floor(second(x)) as Integer)` |
| `toLocalDate()` | `cast(trunc(x, day) as LocalDate)` |
| `plusDays(n)` | `timestampadd(day, n, x)` |
| `minusDays(n)` | `timestampadd(day, -n, x)` |

`plus` and `minus` support `Weeks`, `Days`, `Hours`, `Minutes` and `Seconds`.
`Months` and `Years` are supported only on `LocalDate`. For a `LocalDateTime`, write `toLocalDate().plusMonths(n)`.

- If `x` is NULL, Kotlin throws `NullPointerException`, but the result of the SQL function is NULL. That row does not match the condition.
- `OffsetDateTime`, `ZonedDateTime` and `Instant` are not supported (`LQL-3008`), because the result depends on the time zone.
- `plusMonths` and `plusYears` (and `minus`) of `LocalDateTime` are not supported (`LQL-3008`), because the Hibernate SQL for Oracle changes the time of day to `00:00` (measured). In a comparison, compute the months on the value side.
- `toLocalTime()`, `dayOfWeek`, `dayOfYear` and `nano` are not supported (`LQL-3008`).

**Indexes.** If you apply a date function to a column in `where`, the plain index of that column cannot be used.
lambdaQL logs `LQL-5001` at `WARN` level, and with `SargableMode.STRICT` the analysis fails (`LQL-3066`).
To pick rows by year or month, prefer a range condition (`it.updateAt!! >= from && it.updateAt!! < to`). To add days, prefer computing on the value side (`it.updateAt!! < now.minusDays(30)`).

Example code: [`KotlinCalculationTest.kt`](https://github.com/lambdaql/lambdaql/blob/main/query/src/test/kotlin/org/lambdaql/query/KotlinCalculationTest.kt) (`date`).

<a id="36-numbers"></a>
## 3.6 Numbers

**Arithmetic.** `+`, `-`, `*`, `/` and unary `-` are supported. `%` is written as `mod`.
You can use `/`, but avoid integer `/` that involves a column. It is computed in SQL, so the result of `/` on the column side follows the database (MariaDB gives `5/2 = 2.5`, Kotlin gives `2`). lambdaQL writes `/` as it is and does not make the results match.
Arithmetic between captured values (`n / 2.0` below) is done in Kotlin code before the query, so it does not have this difference.

In the examples below, `cnt` is an integer column of `Order` (`Integer cnt`).

**Arithmetic on a column and indexes**. If you put arithmetic on a column, as in `it.cnt * 2 > n`, the index cannot be used. lambdaQL logs `LQL-5012` at `WARN` level, and with `SargableMode.STRICT` the analysis fails (`LQL-3066`).
When you move the arithmetic to the value side, divide by a decimal, as in `it.cnt > n / 2.0`. The integer division `n / 2` drops the fraction, so it gives different rows with `>=`, `=`, `<` and a negative `n`. For details, see [10.2](10-rules-and-limits.md#db-functions-on-a-column).

**Integer columns and decimal values**. When you compare an integer column with a decimal value, lambdaQL compares the value as written. It does not round the value or drop it.

<!-- region: ManualKotlinWhereTest.kt#whole-number -->
```kotlin
// cnt is an integer column: the rows are the same as the database gives for 2.5
val literal = qb.from(Order::class.java).where { it.cnt >= 2.5 }
assertEquals("select e0 from Order e0 where e0.cnt >= 2.5", literal.toHql().hql())

val v = 2.5
val captured = qb.from(Order::class.java).where { it.cnt >= v }
assertEquals("select e0 from Order e0 where e0.cnt >= :p1", captured.toHql().hql())
assertEquals(mapOf("p1" to 3), captured.toHql().parameters())          // cnt >= 2.5 is cnt >= 3
```

- A constant written in the lambda stays a literal (`e0.cnt >= 2.5`).
- A captured value is sent as a bind parameter, rounded to a whole number in the direction that keeps the result: up for `>=` and `<`, down for `>` and `<=`. `cnt >= 2.5` becomes `cnt >= :p1` (value 3).
- When an integer calculation or aggregate (`it.cnt * 2`, `Agg.count()`) is compared with a captured decimal value, the calculation is converted to `Double` (`cast((e0.cnt * 2) as Double) > :p1`). The HQL is the same for every value.
- `=` matches no row (`1=0`), and `<>` matches every row with a value (`cnt is not null`). A value out of the range of the column type (`1e20`) also becomes a decided condition.
- In an IN list, an element that is not a whole number can never match, so it is left out.
- The rows are the same as the database gives when it compares with the value itself. The SQL text stays the same when the value changes, so the query plan caches are reused.

**Floating point:** for `Float`/`Double` columns, lambdaQL does not promise results that are the same as Kotlin down to the bit.
A captured `NaN` or `Infinity` value is rejected when the query runs.

Example code: [`ManualKotlinWhereTest.kt`](https://github.com/lambdaql/lambdaql/blob/main/query/src/test/kotlin/org/lambdaql/query/ManualKotlinWhereTest.kt) (`whole-number`).

<a id="361-bigdecimal"></a>
### 3.6.1 `BigDecimal` calculations

The operators of `BigDecimal` become SQL operators.

<!-- region: KotlinCalculationTest.kt#decimal -->
```kotlin
val rate = BigDecimal("1.001")
// the operators + - * and unary - on BigDecimal become SQL operators
val q = qb.from(Ledger::class.java)
    .where { it.amount!! * rate - BigDecimal.ONE > BigDecimal("19") }
    .select { Line(it.id, it.amount!! * it.cnt!!.toBigDecimal()) }
assertEquals("select e0.id, (e0.amount * e0.cnt) from Ledger e0" +
    " where ((e0.amount * cast(:p1 as BigDecimal(38,10))) - cast(:p2 as BigDecimal(38,10))) > :p3", q.toHql().hql())
```

| Kotlin | HQL |
|---|---|
| `a + b`, `a - b`, `a * b` | `a + b`, `a - b`, `a * b` |
| `-a` | `-a` |
| `n.toBigDecimal()` (`Int`, `Long`) | `cast(n as BigDecimal)`. `n` if the other side is a decimal |
| `a.toDouble()` | `cast(a as Double)` |

- A captured value used in a calculation is written as `cast(:p1 as BigDecimal(38,10))`. Without the type, the database may reduce the value to the scale of the column next to it. For example, `1.001` next to a `numeric(12,2)` column becomes `1.00`.
- A captured value with more than 10 decimal places or more than 28 integer digits is written as a literal, as it is. In that case the SQL statement differs for each value.
- The database decides the scale of the result. Use `compareTo` to compare results.
- `/`, `%`, `setScale`, `toInt()` and `Double.toBigDecimal()` are not supported (`LQL-3008`).

Example code: [`KotlinCalculationTest.kt`](https://github.com/lambdaql/lambdaql/blob/main/query/src/test/kotlin/org/lambdaql/query/KotlinCalculationTest.kt) (`decimal`).

<a id="37-strings"></a>
## 3.7 Strings

- `==` and `equals` on strings use the **database collation**.
  - MariaDB's `_ci` collations ignore case and trailing spaces.
  - Oracle stores `''` (the empty string) as NULL. So on Oracle, `it.description == ""` works differently from Kotlin.
**`startsWith`, `endsWith`, `contains`** become `like`. `%` and `_` in the search text are matched as plain characters, not as wildcards.

<!-- region: KotlinLikeTest.kt#like -->
```kotlin
// % and _ in the text are not wildcards: only "50%_off sale" matches, not "50x off"
val starts = qb.from(Order::class.java).where { it.description.startsWith(p) }
assertEquals("select e0 from Order e0 where e0.description like :p1 escape '!'", starts.toHql().hql())
// ignoreCase = true: both sides in lower case
val any = qb.from(Order::class.java).where { it.description.contains("all", ignoreCase = true) }
assertEquals("select e0 from Order e0 where lower(e0.description) like '%all%' escape '!'", any.toHql().hql())
```

- A constant is written into the HQL as it is, and a captured value becomes a bind parameter.
- `ignoreCase = true` wraps both sides in `lower(...)`. The normal index of the column cannot be used, so `LQL-5013` is logged at `WARN` level.
- `endsWith` and `contains` put `%` in front of the pattern, so the normal index of the column cannot be used.
- On MariaDB and MySQL, `like` does not tell upper and lower case apart with the default collation. So the result can differ from Kotlin's `startsWith`.
- A captured value used as search text that is `null` is an error (`LQL-4047`).
- Functions such as `lowercase()`, `trim()` and string templates become SQL functions ([3.7.1](#371-string-functions)).
- Functions that have no SQL function of the same meaning (`padStart()` and others) are rejected (`LQL-3008`).

<!-- region: ManualKotlinWhereTest.kt#string-rejected -->
```kotlin
// a string function that has no SQL function of the same meaning is not translated
val f = assertThrows<LambdaQLException> {
    qb.from(Order::class.java).where { it.description!!.padStart(5) == "a" }.toHql()
}
assertTrue(f.message!!.startsWith("[LQL-3008]"))
```

Example code: [`ManualKotlinWhereTest.kt`](https://github.com/lambdaql/lambdaql/blob/main/query/src/test/kotlin/org/lambdaql/query/ManualKotlinWhereTest.kt) (`string-rejected`), [`KotlinLikeTest.kt`](https://github.com/lambdaql/lambdaql/blob/main/query/src/test/kotlin/org/lambdaql/query/KotlinLikeTest.kt) (`like`).

<a id="371-string-functions"></a>
### 3.7.1 String functions

String functions on entity values become HQL standard functions.

<!-- region: KotlinStringFunctionTest.kt#lowercase -->
```kotlin
val q = qb.from(Order::class.java).where { it.description?.lowercase() == "park" }
assertEquals("select e0 from Order e0 where lower(e0.description) = 'park'", q.toHql().hql())
```

| Kotlin | HQL |
|---|---|
| `lowercase()`, `uppercase()` | `lower(x)`, `upper(x)` |
| `trim()` | `trim(x)` |
| `length` | `length(x)` |
| `isEmpty()` | `length(x) = 0` |
| `isNullOrEmpty()` | `x is null or length(x) = 0` |
| `isBlank()` | `length(trim(x)) = 0` |
| `isNullOrBlank()` | `x is null or length(trim(x)) = 0` |
| `equals(s, ignoreCase = true)` | `lower(x) = lower(s)` |
| `substring(a)`, `substring(a, b)` | `substring(x, a + 1)`, `substring(x, a + 1, b - a)` |
| `indexOf(s)` | `locate(s, x) - 1` |
| `replace(a, b)` | `replace(x, a, b)` |
| `+`, string templates | `concat(...)` |

<!-- region: KotlinStringFunctionTest.kt#trim-length -->
```kotlin
val trimmed = qb.from(Order::class.java).where { it.description?.trim() == "Kim" }
assertEquals("select e0 from Order e0 where trim(e0.description) = 'Kim'", trimmed.toHql().hql())

val longer = qb.from(Order::class.java).where { it.description!!.length > 3 }
assertEquals("select e0 from Order e0 where length(e0.description) > 3", longer.toHql().hql())
```

**SQL by database**

<!-- sql: str-length -->
```sql
-- H2, MariaDB, MySQL, PostgreSQL
select …
from orders o1_0
where character_length(o1_0.description)>3

-- Oracle
select …
from orders o1_0
where length(o1_0.description)>3
```

<!-- region: KotlinStringFunctionTest.kt#empty-blank -->
```kotlin
val empty = qb.from(Order::class.java).where { it.description!!.isEmpty() }
assertEquals("select e0 from Order e0 where length(e0.description) = 0", empty.toHql().hql())

// isNullOrEmpty() is inline: a null check and a length check
val nullOrEmpty = qb.from(Order::class.java).where { it.description.isNullOrEmpty() }
assertEquals("select e0 from Order e0 where e0.description is null or length(e0.description) = 0", nullOrEmpty.toHql().hql())

val blank = qb.from(Order::class.java).where { it.description!!.isBlank() }
assertEquals("select e0 from Order e0 where length(trim(e0.description)) = 0", blank.toHql().hql())
```

**SQL by database**

<!-- sql: str-blank -->
```sql
-- H2, MariaDB, MySQL, PostgreSQL
select …
from orders o1_0
where character_length(trim(BOTH from o1_0.description))=0

-- Oracle
select …
from orders o1_0
where length(trim(BOTH from o1_0.description))=0
```

<!-- region: KotlinStringFunctionTest.kt#ignore-case -->
```kotlin
val name = "Park"
val q = qb.from(Order::class.java).where { it.description.equals(name, ignoreCase = true) }
assertEquals("select e0 from Order e0 where lower(e0.description) = lower(:p1)", q.toHql().hql())
```

Kotlin counts positions from 0, and SQL counts them from 1. lambdaQL moves the positions by 1.

<!-- region: KotlinStringFunctionTest.kt#substring-index-replace -->
```kotlin
val head = qb.from(Order::class.java).where { it.description!!.substring(0, 3) == "lee" }
assertEquals("select e0 from Order e0 where substring(e0.description, 1, 3) = 'lee'", head.toHql().hql())

val dash = qb.from(Order::class.java).where { it.description!!.indexOf("-") == 3 }
assertEquals("select e0 from Order e0 where (locate('-', e0.description) - 1) = 3", dash.toHql().hql())

val replaced = qb.from(Order::class.java).where { it.description!!.replace("-", "_") == "lee_01" }
assertEquals("select e0 from Order e0 where replace(e0.description, '-', '_') = 'lee_01'", replaced.toHql().hql())
```

**SQL by database**

<!-- sql: str-substring -->
```sql
-- H2, MariaDB, MySQL
select …
from orders o1_0
where substring(o1_0.description,1,3)='lee'

-- PostgreSQL, Oracle
select …
from orders o1_0
where substr(o1_0.description,1,3)='lee'
```

<!-- sql: str-index-of -->
```sql
-- H2, MariaDB, MySQL
select …
from orders o1_0
where (locate('-',o1_0.description)-1)=3

-- PostgreSQL
select …
from orders o1_0
where (position('-' in o1_0.description)-1)=3

-- Oracle
select …
from orders o1_0
where (instr(o1_0.description,'-')-1)=3
```

String templates and `+` become `concat(...)`. A value that is not a string is converted with `str(x)`.

<!-- region: KotlinStringFunctionTest.kt#template -->
```kotlin
val prefix = "A-"
val q = qb.from(Order::class.java).where { "$prefix${it.description}!" == "A-PARK!" }
assertEquals("select e0 from Order e0 where concat(:p1, e0.description, '!') = 'A-PARK!'", q.toHql().hql())

val labels = qb.from(Order::class.java).where { it.status.toInt() == 2 }.select { it.description + "#" + it.status }
assertEquals("select concat(e0.description, '#', str(e0.status)) from Order e0 where e0.status = 2", labels.toHql().hql())
```

**SQL by database**

<!-- sql: str-concat -->
```sql
-- H2, PostgreSQL, Oracle
select …
from orders o1_0
where (?||o1_0.description||'!')='A-PARK!'

-- MariaDB, MySQL
select …
from orders o1_0
where concat(?,o1_0.description,'!')='A-PARK!'
```

A template that uses only captured values is built as a string in Kotlin and bound.

<!-- region: KotlinStringFunctionTest.kt#template-captured -->
```kotlin
// only captured values: the text is made in Kotlin and bound
val a = "lee"
val b = "01"
val q = qb.from(Order::class.java).where { "$a-$b" == it.description }
assertEquals("select e0 from Order e0 where e0.description = :p1", q.toHql().hql())
```

String functions can also be used in `select`, in sort keys and in `set` values.

<!-- region: KotlinStringFunctionTest.kt#select-sort-set -->
```kotlin
val upper = qb.from(Order::class.java).where { it.status.toInt() == 2 }.select { it.description?.uppercase() }
assertEquals("select upper(e0.description) from Order e0 where e0.status = 2", upper.toHql().hql())

val sorted = qb.from(Order::class.java).orderBy { asc(it.description?.length).asc(it.id) }
assertEquals("select e0 from Order e0 order by length(e0.description) asc nulls first, e0.id asc", sorted.toHql().hql())

val trim = qb.update(Order::class.java).set { it.description = it.description?.trim() }.all()
assertEquals("update Order e0 set e0.description = trim(e0.description)", trim.toHql().hql())
```

Cases where the result differs from Kotlin:

- If the text is NULL, the SQL function gives NULL. That row does not match the condition.
- If NULL goes into a template or `+`, Kotlin gives `"null"`, and SQL gives NULL. Oracle joins NULL as if it were an empty string.
- In `equals(s, ignoreCase = true)`, if both sides are `null`, Kotlin gives `true`, but in SQL no rows match.
- If the range of `substring` goes past the length of the text, Kotlin throws an exception, but SQL returns only what is there.
- Kotlin's `trim()` and `isBlank()` remove all Unicode whitespace characters, but SQL `trim` removes only spaces.
- Length is counted in UTF-16 units in Kotlin and in characters in the database (run as `character_length` on MySQL, MariaDB and PostgreSQL, and as `length` on Oracle). The values can differ for supplementary characters such as emoji.
- Case conversion and comparison follow the database rules and collation.
- Oracle stores `''` as NULL, so on Oracle no rows match `isEmpty()` and `isBlank()`.

When a function wraps a column in `where`, a normal index on that column cannot be used.
In this case lambdaQL logs `LQL-5001` at `WARN` level, and in `SargableMode.STRICT` the analysis fails.
It is not logged when Oracle or PostgreSQL has a function-based index on the same expression (`lower(description)`).

Example code: [`KotlinStringFunctionTest.kt`](https://github.com/lambdaql/lambdaql/blob/main/query/src/test/kotlin/org/lambdaql/query/KotlinStringFunctionTest.kt) (`lowercase`, `trim-length`, `empty-blank`, `ignore-case`, `substring-index-replace`, `template`, `template-captured`, `select-sort-set`).

<a id="38-boolean-columns"></a>
## 3.8 Boolean columns

`active` of `Order` is a primitive `boolean` (not NULL, Kotlin property name `isActive`).
The rows with `vip` use the `Boolean vip` column of `Coded`, which can be NULL.

| Kotlin | HQL | NULL rows |
|---|---|---|
| `it.isActive` | `e0.active = true` | – (not NULL) |
| `it.vip == true` | `e0.vip = true` | Not returned |
| `it.vip != true` | `e0.vip <> true` | **Not returned** (SQL meaning. Kotlin would return them) |
| `it.vip == false` | `e0.vip = false` | Not returned (NULL is not false) |
| `it.vip ?: false` | `e0.vip is not null and e0.vip = true` | Not returned |
| `!(it.vip ?: false)` | `e0.vip is null or e0.vip = false` | **Returned** |

Notes:

- lambdaQL does not use `is not true` or `coalesce(flag, false)`. They fail on Oracle (ORA-00932).
- The negation of a bigger condition is always written as `not (...)`. lambdaQL does not wrap a condition as `(...) = false` or `(...) is null`, because Oracle 23 evaluates this wrongly in `WHERE`.
- `it.vip ?: false` is fine **inside a condition**. As a value or a sort key, it is rejected.

<!-- region: ManualKotlinWhereTest.kt#nullable-boolean -->
```kotlin
// vip is a Boolean column that can be NULL
val yes = qb.from(Coded::class.java).where { it.vip == true }
assertEquals("select e0 from Coded e0 where e0.vip = true", yes.toHql().hql())

val notYes = qb.from(Coded::class.java).where { it.vip != true }
assertEquals("select e0 from Coded e0 where e0.vip <> true", notYes.toHql().hql())

val elvis = qb.from(Coded::class.java).where { it.vip ?: false }
assertEquals("select e0 from Coded e0 where e0.vip is not null and e0.vip = true", elvis.toHql().hql())

val notElvis = qb.from(Coded::class.java).where { !(it.vip ?: false) }
assertEquals("select e0 from Coded e0 where e0.vip is null or e0.vip = false", notElvis.toHql().hql())
```

Example code: [`ManualKotlinWhereTest.kt`](https://github.com/lambdaql/lambdaql/blob/main/query/src/test/kotlin/org/lambdaql/query/ManualKotlinWhereTest.kt) (`nullable-boolean`).

<a id="39-collections-in"></a>
## 3.9 Collections (`IN`)

Build the collection **outside** the lambda and use `in`.

<!-- region: ManualKotlinWhereTest.kt#in-ids -->
```kotlin
val ids = seeded.toList()        // two order ids, built outside the lambda

val inList = qb.from(Order::class.java).where { it.id in ids }
assertEquals("select e0 from Order e0 where e0.id in (:p1)", inList.toHql().hql())

val notInList = qb.from(Order::class.java).where { it.id !in ids }
assertEquals("select e0 from Order e0 where e0.id not in (:p1)", notInList.toHql().hql())
```

`seeded` holds the ids of two orders saved in advance.

**SQL by database**

<!-- sql: not-in -->
```sql
-- H2, MariaDB, MySQL, PostgreSQL, Oracle (same)
select …
from orders o1_0
where o1_0.id not in (?,?)
```

<!-- region: KotlinSelectTest.kt#in -->
```kotlin
val q = qb.from(Order::class.java).where { it.status in statuses }
assertEquals("select e0 from Order e0 where e0.status in (:p1)", q.toHql().hql())
```

`statuses` is a captured `listOf<Short>(1, 3)`.

`!in` becomes `not in`.
Rows whose value is NULL do not match `not in`, and lambdaQL logs `LQL-5009` at `DEBUG` level. Kotlin's `!in` is true for a NULL value, so to keep such rows, write a null check, as in `it.description == null || it.description !in descs`.

| Case | Result |
|---|---|
| The collection is a captured `List`, `Set` or other `Collection` | Supported |
| A captured array (`Array<Short>`, `IntArray` and others) | Supported |
| The collection has a `null` element | Exception when the query runs |
| Empty collection | `in` is FALSE, `!in` is TRUE (Hibernate writes `1=0` / `1=1`). For a path through an association written with `!!` or without a mark, `!in` keeps only rows that have the association (`e0.customer is not null`) |
| 1,500 elements | Works as one statement on H2, MariaDB and Oracle 23ai (older Oracle versions have a limit of 1,000. Not verified) |
| The collection is an entity collection: `item in it.items` | **Rejected**. Use an `exists()` subquery ([5. Subqueries](05-subquery.md)) |
| A collection or array built inside the lambda: `it.cnt in listOf(1, 2)`, `setOf(...)`, `arrayOf(...)`, `intArrayOf(...)` | Supported. Like a captured collection, it is built in Kotlin and bound when the query runs |

A collection built inside the lambda gives the same SQL as a captured collection.

<!-- region: KotlinInListTest.kt#in-made-in-lambda -->
```kotlin
// a collection made in the lambda is computed in Kotlin and bound like a captured collection
val list = qb.from(Order::class.java).where { it.cnt in listOf(1, 2) }
assertEquals("select e0 from Order e0 where e0.cnt in (:p1)", list.toHql().hql())

val notIn = qb.from(Order::class.java).where { it.description !in setOf("a", "b") }
assertEquals("select e0 from Order e0 where e0.description not in (:p1)", notIn.toHql().hql())
```

An array is used like a collection.

<!-- region: KotlinInListTest.kt#in-array -->
```kotlin
// an array works like a collection: captured, or made in the lambda
val captured = qb.from(Order::class.java).where { it.status in codes }
assertEquals("select e0 from Order e0 where e0.status in (:p1)", captured.toHql().hql())

val made = qb.from(Order::class.java).where { it.description in arrayOf("a", "c") }
assertEquals("select e0 from Order e0 where e0.description in (:p1)", made.toHql().hql())
```

Kotlin also has ranges (`it.status in 1..5`) and `when` with constants. See [3.9.1](#391-ranges) and [3.11.1](#3111-when).

Example code: [`ManualKotlinWhereTest.kt`](https://github.com/lambdaql/lambdaql/blob/main/query/src/test/kotlin/org/lambdaql/query/ManualKotlinWhereTest.kt) (`in-ids`), [`KotlinSelectTest.kt`](https://github.com/lambdaql/lambdaql/blob/main/query/src/test/kotlin/org/lambdaql/query/KotlinSelectTest.kt) (`in`), [`KotlinInListTest.kt`](https://github.com/lambdaql/lambdaql/blob/main/query/src/test/kotlin/org/lambdaql/query/KotlinInListTest.kt) (`in-made-in-lambda`, `in-array`).

<a id="391-ranges"></a>
### 3.9.1 Ranges (`in a..b`)

The Kotlin compiler compiles a range on a number or string subject that can never be NULL into two comparisons. lambdaQL writes these comparisons as they are (not `between`).
For `a..b` with a constant upper bound, the compiler changes it to `< b+1`. For example, `in 1..2` becomes `e0.status < 3`.

<!-- region: ManualKotlinWhereTest.kt#ranges -->
```kotlin
val closed = qb.from(Order::class.java).where { it.status.toInt() in 1..2 }
assertEquals("select e0 from Order e0 where 1 <= e0.status and e0.status < 3", closed.toHql().hql())

val outside = qb.from(Order::class.java).where { it.status.toInt() !in 1..2 }
assertEquals("select e0 from Order e0 where 1 > e0.status or e0.status >= 3", outside.toHql().hql())

val until = qb.from(Order::class.java).where { it.status.toInt() in 1 until 3 }
assertEquals("select e0 from Order e0 where 1 <= e0.status and e0.status < 3", until.toHql().hql())

val open = qb.from(Order::class.java).where { it.status.toInt() in 1..<3 }
assertEquals("select e0 from Order e0 where 1 <= e0.status and e0.status < 3", open.toHql().hql())

val captured = qb.from(Order::class.java).where { it.cnt in lo..hi }                  // lo, hi: captured values
assertEquals("select e0 from Order e0 where :p1 <= e0.cnt and e0.cnt <= :p2", captured.toHql().hql())

val prices = qb.from(Order::class.java).where { it.price in 100.0..200.0 }
assertEquals("select e0 from Order e0 where 100.0 <= e0.price and e0.price <= 200.0", prices.toHql().hql())

val texts = qb.from(Order::class.java).where { it.description in "a".."m" }
assertEquals("select e0 from Order e0 where e0.description >= 'a' and e0.description <= 'm'", texts.toHql().hql())
```

| Range form | Supported |
|---|---|
| `a..b`, `a until b`, `a..<b` (on `Int`, `Double`, `String`) | Yes. Two comparisons |
| `!in` | Yes. The comparisons are reversed and joined with `or` |
| Captured bounds (`lo..hi`) | Yes. Bind parameters |
| Ranges of dates and times and other `Comparable` values (`LocalDate`, `LocalDateTime`, `BigDecimal`), a captured range (`val period = from..to`) | Yes. Two comparisons |
| A nullable subject (`Int?`, a value from `?.`) | Yes, with the null check written by Kotlin (`x is not null and …`) |
| `downTo`, `step` | Yes. The values are expanded and bound as `in (:p1)` |

**A subject that can be NULL.** An `Integer` property of a Java entity (`cnt`) is a platform type, so the compiler compiles it into two comparisons. lambdaQL does **not** add a null guard.
An `Int?` subject from `?.` gets a null check written by Kotlin, so `in` and `!in` both give the same result as Kotlin. `null !in 1..5` is true, so with `!in`, orders without a customer or with a NULL grade are in the result too.

Note: in the example, rows where the `cnt` column is NULL are not returned.

<!-- region: ManualKotlinWhereTest.kt#range-nullable -->
```kotlin
// a nullable subject (it.customer?.grade): Kotlin writes the null check, so in and !in keep the Kotlin meaning
val inRange = qb.from(Order::class.java).where { it.customer?.grade in 1..5 }
assertEquals("select e0 from Order e0 join e0.customer j1 where j1.grade is not null and 1 <= j1.grade and j1.grade <= 5",
    inRange.toHql().hql())

// null !in 1..5 is true: an order without a customer, or with a NULL grade, matches
val outside = qb.from(Order::class.java).where { it.customer?.grade !in 1..5 }
assertEquals("select e0 from Order e0 left join e0.customer j1 where j1.grade is null or 1 > j1.grade or j1.grade > 5",
    outside.toHql().hql())
```

**Ranges of dates and times.** Ranges of `LocalDate`, `LocalDateTime` and similar types also become two comparisons. `..<` leaves out the end.
For a captured range, both ends are read and bound when the query runs.

<!-- region: KotlinTimeCompareTest.kt#range -->
```kotlin
// a range of dates: two comparisons; ..< leaves out the end
val closed = qb.from(Order::class.java).where { it.updateAt in from..to }
assertEquals("select e0 from Order e0 where :p1 <= e0.updateAt and e0.updateAt <= :p2", closed.toHql().hql())

val halfOpen = qb.from(Order::class.java).where { it.updateAt in from..<to }
assertEquals("select e0 from Order e0 where :p1 <= e0.updateAt and e0.updateAt < :p2", halfOpen.toHql().hql())

// a captured range: its ends are read when the query runs
val period = from..to
val captured = qb.from(Order::class.java).where { it.updateAt in period }
assertEquals("select e0 from Order e0 where :p1 <= e0.updateAt and e0.updateAt <= :p2", captured.toHql().hql())
```

For time ranges, `from..<to`, which leaves out the end, is recommended. If you choose a day or a month with `from..to`, the fractional seconds of the end time can be left out.

If you need an extension function such as `it.updateAt.isBetween(from, to)`, write your own as `inline`. The body of an `inline` function is read as part of the lambda.

<!-- region: KotlinTimeCompareTest.kt#own-extension -->
```kotlin
// your own inline extension: its body is read as part of the lambda (the compiler writes two compareTo calls)
val own = qb.from(Order::class.java).where { it.updateAt.isBetween(from, to) }
assertEquals("select e0 from Order e0 where e0.updateAt >= :p1 and e0.updateAt <= :p2", own.toHql().hql())
```

Example code: [`ManualKotlinWhereTest.kt`](https://github.com/lambdaql/lambdaql/blob/main/query/src/test/kotlin/org/lambdaql/query/ManualKotlinWhereTest.kt) (`ranges`, `range-nullable`), [`KotlinTimeCompareTest.kt`](https://github.com/lambdaql/lambdaql/blob/main/query/src/test/kotlin/org/lambdaql/query/KotlinTimeCompareTest.kt) (`range`, `own-extension`).

<a id="310-and-or-not"></a>
## 3.10 AND, OR, NOT

| Kotlin | HQL |
|---|---|
| `a && b` | `a and b` |
| `a \|\| b` | `a or b` |
| `!a` | `not (a)` |
| Parentheses | Kept as needed |

<!-- region: ManualKotlinWhereTest.kt#and-or-not -->
```kotlin
val both = qb.from(Order::class.java).where { (it.status.toInt() == 1 || it.isActive) && it.price > minPrice }
assertEquals("select e0 from Order e0 where (e0.status = 1 or e0.active = true) and e0.price > :p1", both.toHql().hql())

// the compiler moves the ! inside (De Morgan): the rows are the same
val not = qb.from(Order::class.java).where { !(it.status.toInt() == 1 && it.price > minPrice) }
assertEquals("select e0 from Order e0 where e0.status <> 1 or e0.price <= :p1", not.toHql().hql())
```

Rules:

- The result follows **SQL three-valued logic** (TRUE / FALSE / UNKNOWN). lambdaQL checked that this returns the same rows on H2, MariaDB and Oracle.
- The compiler sometimes moves `!` (De Morgan, `!(x > y)` to `x <= y`). The result still does not change.
- lambdaQL **does not simplify conditions**. If you write `it.price!! > p || it.price!! <= p`, it sends it as written.
- Use `&&` and `||`. The infix functions `and`, `or` and `xor` are rejected (they do not short-circuit).

Note: in the example, rows where the `price` column is NULL are not returned.

**`if` and `when` that give `true`/`false`.** Only these short forms are allowed. They are the same as `AND` and `OR`.

| Kotlin | Same meaning |
|---|---|
| `if (c) x else false` | `c && x` |
| `if (c) true else x` | `c \|\| x` |
| `when { a -> true; b -> true; else -> false }` | `a \|\| b` |

<!-- region: ManualKotlinWhereTest.kt#if-when -->
```kotlin
val ifAnd = qb.from(Order::class.java).where { if (it.isActive) it.price > 100.0 else false }
assertEquals("select e0 from Order e0 where e0.active = true and e0.price > 100.0", ifAnd.toHql().hql())

val ifOr = qb.from(Order::class.java).where { if (it.isActive) true else it.price > 100.0 }
assertEquals("select e0 from Order e0 where e0.active = true or e0.price > 100.0", ifOr.toHql().hql())

val whenOr = qb.from(Order::class.java).where { when { it.status.toInt() == 3 -> true; it.price > 200.0 -> true; else -> false } }
assertEquals("select e0 from Order e0 where e0.status = 3 or e0.price > 200.0", whenOr.toHql().hql())
```

An `if` that picks a value only from captured values and constants (`it.status.toInt() == (if (flag) 1 else 2)`) is computed in Kotlin when the query runs, and it is passed as a bind parameter.
An `if` or `when` that picks a value from entity values becomes an SQL `case when … end` (see [3.11](#311-values-chosen-by-a-condition)).
Any other boolean `if (c) x else y` is rejected.

<!-- region: ManualKotlinWhereTest.kt#value-before -->
```kotlin
// an if of captured values and constants: computed in Kotlin, bound as :p1
val q = qb.from(Order::class.java).where { it.status.toInt() == (if (flag) 1 else 2) }
assertEquals("select e0 from Order e0 where e0.status = :p1", q.toHql().hql())

// an if that reads the entity becomes case when
val c = qb.from(Order::class.java).where { it.status.toInt() == (if (it.isActive) 1 else 2) }
assertEquals("select e0 from Order e0 where e0.status = case when e0.active = true then 1 else 2 end", c.toHql().hql())
```

Example code: [`ManualKotlinWhereTest.kt`](https://github.com/lambdaql/lambdaql/blob/main/query/src/test/kotlin/org/lambdaql/query/ManualKotlinWhereTest.kt) (`and-or-not`, `if-when`, `value-before`).

<a id="311-values-chosen-by-a-condition"></a>
## 3.11 Values chosen by a condition (`case when`)

An `if (c) x else y`, an `if … else if … else` or a `when { }` without a subject that picks a value from entity values becomes one SQL `case when … end` expression.
You can mix `&&`, `||` and `!` in the conditions.

The same form also works for a selected value in `select` ([6.2](06-select-group.md#values-chosen-by-a-condition)), a `groupBy` key ([6.5](06-select-group.md#keys-chosen-by-a-condition)), a sort key ([4.5](04-order-paging.md#45-what-a-sort-key-can-be)), and an assigned value in `update` ([7.7](07-dml.md#77-kotlin-notes-for-dml)).

<!-- region: KotlinCaseWhenTest.kt#case-where -->
```kotlin
val q = qb.from(Order::class.java).where { it.status.toInt() == if (it.isActive) 1 else 2 }
assertEquals("select e0 from Order e0 where e0.status = case when e0.active = true then 1 else 2 end", q.toHql().hql())
```

Rules:

- `case` checks the branches in order from the top. So the condition of the second and later branches is the condition as written in the lambda.
- A `case` compared in `where` is computed for each row, so the database cannot use the index of a column inside it. lambdaQL logs `LQL-5013` at `WARN` level in this case.
- A `when (x)` with a subject follows the rules in [3.11.1](#3111-when). `takeIf` is not supported.

Example code: [`KotlinCaseWhenTest.kt`](https://github.com/lambdaql/lambdaql/blob/main/query/src/test/kotlin/org/lambdaql/query/KotlinCaseWhenTest.kt) (`case-where`).

<a id="3111-when"></a>
### 3.11.1 `when`

`when` is supported **as a condition**. Every branch must end with `true` or `false` (or a condition).
lambdaQL turns it into comparisons, `OR` and `AND`.

<!-- region: ManualKotlinWhereTest.kt#when -->
```kotlin
val twoTexts = qb.from(Order::class.java).where { when (it.description) { "a", "b" -> true; else -> false } }
assertEquals("select e0 from Order e0 where e0.description = 'a' or e0.description = 'b'", twoTexts.toHql().hql())

val oneValue = qb.from(Order::class.java).where { when (it.status.toInt()) { 1 -> true; else -> false } }
assertEquals("select e0 from Order e0 where e0.status = 1", oneValue.toHql().hql())

val range = qb.from(Order::class.java).where { when (it.status.toInt()) { in 1..2 -> true; else -> false } }
assertEquals("select e0 from Order e0 where 1 <= e0.status and e0.status < 3", range.toHql().hql())

val condition = qb.from(Order::class.java).where { when (it.status.toInt()) { 1 -> it.isActive; else -> false } }
assertEquals("select e0 from Order e0 where e0.status = 1 and e0.active = true", condition.toHql().hql())
```

Note: in the example, rows where the `description` or `status` column is NULL are not returned. If the Kotlin code ran, it would go to `else`.

If the compiler compiles the `when` into a `switch`, it is not supported yet (`LQL-2010`). This covers an `Int` subject with two or more constants and a `String` subject with three or more constants. An enum subject is not supported either.
Write such conditions as comparisons joined with `||`, or as `in` with a captured collection ([3.9](#39-collections-in)).
A `when { }` without a subject that picks a value from entity values becomes a `case when` (see [3.11](#311-values-chosen-by-a-condition)).

<!-- region: ManualKotlinWhereTest.kt#when-rejected -->
```kotlin
// when compiled to a switch is not supported yet (LQL-2010): two or more Int values, three or more strings
val ints = assertThrows<LambdaQLException> {
    qb.from(Order::class.java).where { when (it.status.toInt()) { 1, 2 -> true; else -> false } }.toHql()
}
assertTrue(ints.message!!.startsWith("[LQL-2010]"))

val texts = assertThrows<LambdaQLException> {
    qb.from(Order::class.java).where { when (it.description) { "a", "b", "c" -> true; else -> false } }.toHql()
}
assertTrue(texts.message!!.startsWith("[LQL-2010]"))

// an enum subject is not supported either
assertThrows<LambdaQLException> {
    qb.from(Order::class.java).where { when (it.kind) { Order.Kind.RUSH -> true; else -> false } }.toHql()
}
```

Write the condition with `&&` and `||` instead.

Example code: [`ManualKotlinWhereTest.kt`](https://github.com/lambdaql/lambdaql/blob/main/query/src/test/kotlin/org/lambdaql/query/ManualKotlinWhereTest.kt) (`when`, `when-rejected`).

<a id="312-null-rules"></a>
## 3.12 NULL rules

This is the most important part. There are three simple principles.

1. **Where you write a null check, lambdaQL uses it.** (`== null`, `!= null`, `?.`, `?:`)
2. **Where you do not write one, lambdaQL uses the SQL meaning.** If the column is NULL, the comparison is UNKNOWN and the row is not returned.
   The same rule applies to `==` and `!=` between entity values.
   If the result can differ from Kotlin, lambdaQL logs `LQL-5009` at `DEBUG` level.
3. **Captured values are computed first, and the comparison also follows the SQL meaning.** A captured `null` is bound as NULL, so `= :p1` and `<> :p1` match no row.
   In this case lambdaQL logs `LQL-4045` at `WARN` level when the query runs. To find NULL, write `x == null` (it becomes `is null`).
   An expression that calls a method on a captured value (`text.trim()`, `min.toInt()` that turns it into another primitive type, and so on) is computed first, so if the value is `null`, it throws an exception (`LQL-4012`), as in Kotlin.
   `!!` on a captured value and unboxing to its own primitive type (`min!!`) are not run. If the value is `null`, NULL is bound and `LQL-4045` is logged at `DEBUG` level.

The Kotlin compiler adds **hidden** null checks to the bytecode opcodes (for example, `it.id == id` compared with a captured `id: Long`). Only the null checks in the source code have meaning. See [3.12.2](#3122--compares-values).

<a id="3121-rule-table"></a>
### 3.12.1 Rule table

| # | Kotlin form | HQL | NULL behavior |
|---|---|---|---|
| R12 | A column that can never be NULL and a non-null value: `it.id == id` (`id: Long`) | `e0.id = :p1` | The null check that the compiler added is removed |
| R1 | Ordering comparison: `it.price > p`, `it.cnt!! > 1` | `e0.price > :p1`, `e0.cnt > 1` | SQL meaning |
| R11 | A nullable column and a nullable captured value: `it.cnt == n` (`n: Int?`), `it.description == text` (`String?`), enum `==` | `e0.cnt = :p1` | Value comparison. If the column is NULL, the row is not returned. Captured `null`: no row matches (`LQL-4045`) |
| R11 | `it.cnt != c` | `e0.cnt <> :p1` | SQL meaning. If the column is NULL, the row is **not** returned (Kotlin would return it). Captured `null`: no row matches (`LQL-4045`) |
| R11 | Two entity values: `it.description == it.custName` | `e0.description = e0.custName` | SQL meaning. If either side is NULL, the row is not returned (also NULL and NULL) |
| R3 | `x == null`, `x != null` | `x is null`, `x is not null` | |
| R17 | `===`, `!==` | Same as `==`, `!=` | Value comparison, not object identity |
| R9 | Captured value | Bind parameter | See [3.12.4](#3124-captured-null-values) |

<a id="3122--compares-values"></a>
### 3.12.2 `==` compares values

In Kotlin, `==` compares values anyway. In lambdaQL, `===` also compares **values**.
A query has no object identity. Two different `Long` boxes with the same value are equal.

<!-- region: ManualKotlinWhereTest.kt#captured-eq -->
```kotlin
val n: Int? = 3
val q = qb.from(Order::class.java).where { it.cnt == n }
assertEquals("select e0 from Order e0 where e0.cnt = :p1", q.toHql().hql())

// a captured null matches no row: "= NULL" is never true (WARN LQL-4045)
val none: Int? = null
assertEquals(0, qb.from(Order::class.java).where { it.cnt == none }.toList().size)
```

To find rows where `cnt` is NULL, write a null check. `it.cnt == null` becomes `e0.cnt is null`.

The column is not wrapped in a function, so the database can use an index (see [10.2](10-rules-and-limits.md#102-sargable-rule-index-friendly-sql)).

<!-- region: ManualKotlinWhereTest.kt#string-eq -->
```kotlin
val eq = qb.from(Order::class.java).where { it.description == text }
assertEquals("select e0 from Order e0 where e0.description = :p1", eq.toHql().hql())

// a NULL description matches neither = nor <> (SQL meaning)
val ne = qb.from(Order::class.java).where { it.description != text }
assertEquals("select e0 from Order e0 where e0.description <> :p1", ne.toHql().hql())
```

**A column that can never be NULL: `it.id == id`.** The `id` of the example entity is a `Long`, and in Kotlin it is a platform type. Kotlin compiles `it.id == id` (captured `id: Long`) into a null check and a comparison.

If lambdaQL copied these bytecode opcodes as they are, it would get `not (e0.id is null or e0.id <> :p1)`. The result is correct, but it is hard for the database to use the index well.
An id can never be NULL, so `is null` on the id is always false. lambdaQL removes this check and writes `e0.id = :p1`.

The same rule applies to primitive properties and `nullable = false` columns. But it applies **only when the path has no association step**. There are orders without a customer, so `it.customer?.id` can be NULL, and the null check on this path is kept.

<!-- region: ManualKotlinWhereTest.kt#never-null -->
```kotlin
// the id can never be NULL: the null check that Kotlin adds is dropped
val byId = qb.from(Order::class.java).where { it.id == id }
assertEquals("select e0 from Order e0 where e0.id = :p1", byId.toHql().hql())

val noId = qb.from(Order::class.java).where { it.id == null }
assertEquals("select e0 from Order e0 where 1=0", noId.toHql().hql())

// a path through an association can be NULL: the check stays
val noCustomerId = qb.from(Order::class.java).where { it.customer?.id == null }
assertEquals("select e0 from Order e0 where e0.customer.id is null", noCustomerId.toHql().hql())
```

> [!WARNING]
> **A Kotlin non-null type is not proof.** A `var code: String` property can also hold a NULL that came from the database.
> This is because Hibernate writes the column value to the field without a check.
> lambdaQL looks at the JPA metadata, not at the Kotlin type.

<a id="3123-write-your-null-checks-yourself"></a>
### 3.12.3 Write your null checks yourself

In Kotlin, `null != 3` is `true`. In lambdaQL it is different. `it.cnt != c` below does **not** return rows where `cnt` is NULL, because you did not write a null check.

<!-- region: ManualKotlinWhereTest.kt#null-check -->
```kotlin
val c: Int? = 3
// rows with a NULL cnt are left out (SQL meaning); Kotlin would keep them
val ne = qb.from(Order::class.java).where { it.cnt != c }
assertEquals("select e0 from Order e0 where e0.cnt <> :p1", ne.toHql().hql())

// to keep the NULL rows, write the null check
val keep = qb.from(Order::class.java).where { it.cnt == null || it.cnt != c }
assertEquals("select e0 from Order e0 where e0.cnt is null or e0.cnt <> :p1", keep.toHql().hql())
```

> [!IMPORTANT]
> This is different from running Kotlin code. To keep NULL rows, write the null check yourself, as in `it.cnt == null || it.cnt != c`.

When such a difference can happen, lambdaQL logs `LQL-5009` at `DEBUG` level, once per condition.

`it.description.equals(text)` on a `String?` is the same as `==`.

**SQL meaning for entity values**. A comparison of two entity values and a comparison of a `Boolean` that can be NULL also follow the SQL meaning.

<!-- region: ManualKotlinWhereTest.kt#sql-meaning -->
```kotlin
// two entity values: = as in SQL; a row with a NULL on either side does not match
val same = qb.from(Order::class.java).where { it.description == it.custName }
assertEquals("select e0 from Order e0 where e0.description = e0.custName", same.toHql().hql())

// to keep the NULL rows, say so in the lambda
val keep = qb.from(Order::class.java).where { it.description == null || it.description != text }
assertEquals("select e0 from Order e0 where e0.description is null or e0.description <> :p1", keep.toHql().hql())

// a NULL Boolean is not false
val notVip = qb.from(Coded::class.java).where { it.vip == false }
assertEquals("select e0 from Coded e0 where e0.vip = false", notVip.toHql().hql())
```

Details on `?.`, `?:` and `!!`: [9. Kotlin notes](09-kotlin-notes.md).

<a id="3124-captured-null-values"></a>
### 3.12.4 Captured null values

| Form | When the captured value is `null` |
|---|---|
| `==`, `!=` with a captured value: `it.cnt == n`, `it.description != text` | Runs: `= :p1` / `<> :p1` with NULL bound, so **no** row matches. `LQL-4045` at `WARN` level |
| Ordering comparison: `it.price!! > min!!`, all of `<`, `<=`, `>`, `>=` | Runs: NULL bound to `e0.price > :p1`, **no** row matches. `LQL-4045` at `DEBUG` level. `min!!` and unboxing to its own primitive type are not run |
| A method call on a captured value: `text.trim()`, `min.toInt()` that turns it into another primitive type | **Exception** when the query runs (`LQL-4012`), because it is computed first |
| A null element in a collection used with `in` | **Exception** when the query runs |

Why: a comparison inside a lambda follows the SQL meaning. In SQL, `=` and `<>` with NULL are never true.
lambdaQL can know if a captured value is null only when the query runs, so it logs the warning when the query runs.

An expression that calls a method on a captured value is a value computed before the query. This covers `text.trim()` and `min.toInt()` that turns it into another primitive type. If the value is `null`, it throws an exception (`LQL-4012`), as in Kotlin.
`!!` on a captured value and unboxing to its own primitive type are not run, and the boxed value is bound. If the value is `null`, no row matches and `LQL-4045` is logged at `DEBUG` level.
To find NULL rows, write `x == null`.

**Skip a filter with a null guard.** If you null-check the same captured value, the condition disappears with no filter when the value is null.

<!-- region: ManualKotlinWhereTest.kt#captured-null-guard -->
```kotlin
fun byMinPrice(min: Double?) = qb.from(Order::class.java).where { min == null || it.price > min }

val all = byMinPrice(null)
assertEquals("select e0 from Order e0", all.toHql().hql())               // no filter
val some = byMinPrice(100.0)
assertEquals("select e0 from Order e0 where e0.price > :p1", some.toHql().hql())
```

**SQL by database**

<!-- sql: captured-null-guard -->
```sql
-- H2, MariaDB, MySQL, PostgreSQL, Oracle (same)
select …
from orders o1_0
```

<!-- sql: captured-null-guard#2 -->
```sql
-- H2, MariaDB, MySQL, PostgreSQL, Oracle (same)
select …
from orders o1_0
where o1_0.price>?
```

How it works:

- The parts that use only captured values and constants are decided in the application when the query runs. They are handled from left to right, with short-circuit evaluation, as in Kotlin.
- If `min == null`, the guard is true, so the whole condition is true. There is no filter. The comparison with `min` is not written into the HQL (Kotlin does not run this comparison either).
- If `min = 100.0`, the guard is false, so only `e0.price > :p1` stays.
- The lambda is still read only once. Only the HQL text depends on the value.
- In this case, the position of the guard does not change the result. When `min == null`, `it.price > min!! || min == null` also has no filter, because `min!!` and unboxing are not run (Kotlin would throw `NullPointerException`).
- A comparison that calls a method on a captured value (`it.description == text.trim()`) is different. If the guard comes after it, `text.trim()` is computed first, so it throws an exception (`LQL-4012`) when `text == null`.

<a id="3125-converted-attributes-convert"></a>
### 3.12.5 Converted attributes (`@Convert`)

An attribute with a JPA `AttributeConverter` is compared with Kotlin values. Hibernate (7.4, and also the earlier 6.6) converts literals compared with such an attribute, and it also converts bind parameters (checked on H2, MariaDB and Oracle).

<!-- region: ManualKotlinWhereTest.kt#convert -->
```kotlin
// code is stored reversed ("abc" as "cba"): Hibernate converts the literal
val q = qb.from(Coded::class.java).where { it.code == "abc" }
assertEquals("select e0 from Coded e0 where e0.code = 'abc'", q.toHql().hql())
```

Example code: [`ManualKotlinWhereTest.kt`](https://github.com/lambdaql/lambdaql/blob/main/query/src/test/kotlin/org/lambdaql/query/ManualKotlinWhereTest.kt) (`captured-eq`, `string-eq`, `never-null`, `null-check`, `sql-meaning`, `captured-null-guard`, `convert`).

<a id="313-association-paths"></a>
## 3.13 Association paths

lambdaQL does not run `it.customer?.name`. This path only names "the `name` column of the joined customer".
lambdaQL checks each step with the JPA Metamodel.

| Path step | HQL | Example |
|---|---|---|
| To-one association (`@ManyToOne`, `@OneToOne`) | `join` or `left join` with an alias (see below) | `it.customer?.name` -> `join e0.customer j1` ... `j1.name` |
| Embedded (`@Embedded`) | Same table, no join. An equality comparison of a whole value object is expanded per column (see below) | If `Order` has an embedded `address`: `it.address.city` -> `e0.address.city` |
| A path that ends with the target's `@Id` | Foreign key column, no join | `it.customer?.id` -> `e0.customer.id` |
| The association itself compared with `null` | Foreign key column, no join | `it.customer == null` -> `e0.customer is null` |
| The association compared with an entity | Foreign key compared with the id, no join (see below) | `it.customer == c` -> `e0.customer = :p1` |
| Collection (`@OneToMany`, `@ManyToMany`) | **Rejected** | `it.items...` -> use an `exists()` subquery |

**Comparing entities.** `==` between entities is an id comparison. Even if the entity class overrides `equals`, the SQL compares the ids.
`!=` follows the SQL meaning.

<!-- region: KotlinEntityCompareTest.kt#entity-captured -->
```kotlin
// an entity compared with a captured entity: compared by the id, with no join
val q = qb.from(Order::class.java).where { it.customer == c }
assertEquals("select e0 from Order e0 where e0.customer = :p1", q.toHql().hql())
// != follows the SQL meaning: an order without a customer is not returned
val other = qb.from(Order::class.java).where { it.customer != c }
assertEquals("select e0 from Order e0 where e0.customer <> :p1", other.toHql().hql())
```

**SQL by database**

<!-- sql: entity-captured -->
```sql
-- H2, MariaDB, MySQL, PostgreSQL, Oracle (same)
select …
from orders o1_0
where o1_0.customer_id=?
```

<!-- sql: entity-not-equal -->
```sql
-- H2, MariaDB, MySQL, PostgreSQL, Oracle (same)
select …
from orders o1_0
where o1_0.customer_id<>?
```

Note: in the example, rows whose `customer` column is NULL are not returned by `!=`.

A joined entity is compared in the same way.

<!-- region: KotlinEntityCompareTest.kt#entity-join -->
```kotlin
// the entity of a join compared with an association
val q = qb.from(Order::class.java)
    .join(Customer::class.java) { o, c -> o.customer == c }
    .where { _, c -> c.name == "Kim" }
assertEquals("select e0 from Order e0 join Customer e1 on e0.customer = e1 where e1.name = 'Kim'",
    q.toHql().hql())
```

**SQL by database**

<!-- sql: entity-join -->
```sql
-- H2, MariaDB, MySQL, PostgreSQL, Oracle (same)
select …
from orders o1_0
join customers c1_0 on o1_0.customer_id=c1_0.id
where c1_0.name='Kim'
```

- If the captured entity is `null`, NULL is bound, so no row matches (see [3.12.4](#3124-captured-null-values)). To find orders without a customer, use `it.customer == null`.
- Comparing with an entity that was not saved and has no id is an error when the query runs (`LQL-4048`).

Example code: [`KotlinEntityCompareTest.kt`](https://github.com/lambdaql/lambdaql/blob/main/query/src/test/kotlin/org/lambdaql/query/KotlinEntityCompareTest.kt) (`entity-captured`, `entity-join`).

**Comparing a whole value object.** If you compare a whole embedded value object (`@Embedded`) for equality, lambdaQL expands it into one comparison per column.
`it.address == addr` becomes `e0.address.city = :p1 and e0.address.zip = :p2`.

- The negation (`it.address != addr`) is `e0.address.city <> :p1 or e0.address.zip <> :p2`.
- `it.address == null` is `e0.address.city is null and e0.address.zip is null`, and `!= null` is `e0.address.city is not null or e0.address.zip is not null`.
- Each column follows the SQL meaning. A NULL column matches neither `=` nor `<>`. For example, a (Seoul, NULL) row matches neither the equality nor the negation (measured on three databases).
- Each property of a captured value object is read and bound when the query runs. If the captured object is `null`, NULL is bound to all columns, so no row matches, and `LQL-4045` is logged at `WARN` level for each column.
- Nested value objects are expanded too.
- Ordering comparisons (`<` and so on) and comparisons with other types are still the error `LQL-3012`. Compare the fields.

<!-- region: KotlinQueryTest.kt#embedded-compare -->
```kotlin
// address is @Embedded (city, zip): == with a value object compares each column
val addr = Address("Seoul", "04524")
val same = qb.from(Order::class.java).where { it.address == addr }
assertEquals("select e0 from Order e0 where e0.address.city = :p1 and e0.address.zip = :p2", same.toHql().hql())
val none = qb.from(Order::class.java).where { it.address == null }
assertEquals("select e0 from Order e0 where e0.address.city is null and e0.address.zip is null", none.toHql().hql())
```

`it.customer?.name`, `it.customer!!.name` and (for a Java entity) `it.customer.name` all mean the **same column** `j1.name`.
In `where`, the whole condition decides the join type. If an order without a customer can match the condition, it is a `left join`. If it cannot, it is an inner `join`.
The result is the same as running the same lambda on a list. It also reflects the short-circuit evaluation of `&&` and `||`.

For an order without a customer, each comparison is evaluated as follows, depending on how it passes the association step.

| How the association step is passed in `where` | Comparison for an order without a customer |
|---|---|
| `!!`, or no mark (a non-null type `customer: Customer`, the platform type of a Java entity) | Not true. True only for orders that have a customer |
| `?.` | The customer's columns are treated as NULL and compared with the SQL meaning. `j1.name = 'Kim'` is not true, and `j1.name is null` is true |

The value comparison follows the SQL meaning in both cases. For example, `it.customer?.name != "Kim"` does not match an order without a customer.
You can mix `?.` and `!!` (or no mark) in one condition.

**When it becomes an inner join.** If an order without a customer cannot match the condition, it is an inner join even if you write `?.`. The result is the same.

<!-- region: ManualKotlinStartTest.kt#join-path -->
```kotlin
val name = "Kim"
val q = qb.from(Order::class.java).where { it.customer?.name == name }
assertEquals("select e0 from Order e0 join e0.customer j1 where j1.name = :p1", q.toHql().hql())
```

**SQL by database**

<!-- sql: inner-join -->
```sql
-- H2, MariaDB, MySQL, PostgreSQL, Oracle (same)
select …
from orders o1_0
join customers c1_0 on c1_0.id=o1_0.customer_id
where c1_0.name=?
```

- **Orders without a customer** are not in the result, because there is no customer row to join.
- lambdaQL does not add a null check for you. You do not need to write `it.customer != null &&` in front of the path.

<!-- region: KotlinQueryTest.kt#safe-call-and -->
```kotlin
// no order without a customer can match: an inner join, also with ?.
val q = qb.from(Order::class.java).where { it.customer?.name == "Kim" && it.price > 100.0 }
assertEquals("select e0 from Order e0 join e0.customer j1 where j1.name = 'Kim' and e0.price > 100.0", q.toHql().hql())
```

**`?.` and `||`.** An order with status 1 matches the condition even without a customer, so it is a `left join`.
Orders with status 1 and no customer also stay in the result. This is the same as running the same condition in Kotlin.

<!-- region: KotlinQueryTest.kt#safe-call-or -->
```kotlin
// ?. says the customer may be missing: an order without a customer stays when the rest of the OR is true
val q = qb.from(Order::class.java).where { it.status.toInt() == 1 || it.customer?.name == "Kim" }
assertEquals("select e0 from Order e0 left join e0.customer j1 where e0.status = 1 or j1.name = 'Kim'", q.toHql().hql())
```

**SQL by database**

<!-- sql: safe-call-or -->
```sql
-- H2, MariaDB, MySQL, PostgreSQL, Oracle (same)
select …
from orders o1_0
left join customers c1_0 on c1_0.id=o1_0.customer_id
where o1_0.status=1 or c1_0.name='Kim'
```

**`?.` and `== null`.** `it.customer?.name == null` finds both orders without a customer and orders whose customer has no name, as in Kotlin.
`it.customer!!.name == null`, written with `!!`, is true only for orders that have a customer, so it is an inner join, and it finds only orders whose customer has no name.

<!-- region: KotlinQueryTest.kt#safe-call-null -->
```kotlin
// "no customer, or a customer without a name": a left join, as in Kotlin
val q = qb.from(Order::class.java).where { it.customer?.name == null }
assertEquals("select e0 from Order e0 left join e0.customer j1 where j1.name is null", q.toHql().hql())
```

**SQL by database**

<!-- sql: safe-call-null -->
```sql
-- H2, MariaDB, MySQL, PostgreSQL, Oracle (same)
select …
from orders o1_0
left join customers c1_0 on c1_0.id=o1_0.customer_id
where c1_0.name is null
```

**Null guard.** With `it.customer == null || ...`, orders without a customer match the condition, so it is a `left join`, and orders without a customer stay. It is the same whether you write `?.` or `!!`.
With `it.customer != null && ...`, orders without a customer cannot match the condition, so it is an inner join.

<!-- region: ManualKotlinWhereTest.kt#null-guard -->
```kotlin
// the null guard keeps orders without a customer: a left join (?. or !! give the same)
val safe = qb.from(Order::class.java).where { it.customer == null || it.customer?.name == name }
assertEquals("select e0 from Order e0 left join e0.customer j1 where e0.customer is null or j1.name = :p1",
    safe.toHql().hql())
val sure = qb.from(Order::class.java).where { it.customer == null || it.customer!!.name == name }
assertEquals("select e0 from Order e0 left join e0.customer j1 where e0.customer is null or j1.name = :p1",
    sure.toHql().hql())

// no order without a customer can match: an inner join
val and = qb.from(Order::class.java).where { it.customer != null && it.customer?.name == name }
assertEquals("select e0 from Order e0 join e0.customer j1 where e0.customer is not null and j1.name = :p1",
    and.toHql().hql())
```

The first SQL below comes from the second form, written with `!!`. The second SQL comes from the third form, written with `&&`.

**SQL by database**

<!-- sql: null-guard -->
```sql
-- H2, MariaDB, MySQL, PostgreSQL, Oracle (same)
select …
from orders o1_0
left join customers c1_0 on c1_0.id=o1_0.customer_id
where c1_0.id is null or c1_0.name=?
```

<!-- sql: null-guard#2 -->
```sql
-- H2, MariaDB, MySQL, PostgreSQL, Oracle (same)
select …
from orders o1_0
join customers c1_0 on c1_0.id=o1_0.customer_id
where c1_0.id is not null and c1_0.name=?
```

Hibernate writes `e0.customer is null` as `c1_0.id is null`. After an inner join, this condition is never true.

**`!!` and `||`.** A comparison that passes through `!!` is true only for orders that have a customer.
In Kotlin, a row where `||` ends before it reaches `!!` (status 1, no customer) stays. This row matches the condition, so lambdaQL also uses a `left join` and keeps the row.

<!-- region: KotlinQueryTest.kt#not-null-assert -->
```kotlin
// !! counts only for orders with a customer; || stops before it, so the status 1 order without a customer
// stays, as in Kotlin: a left join
val q = qb.from(Order::class.java).where { it.status.toInt() == 1 || it.customer!!.name == "Kim" }
assertEquals("select e0 from Order e0 left join e0.customer j1 where e0.status = 1 or j1.name = 'Kim'", q.toHql().hql())
```

**Mixing `?.` and `!!`.** You can pass the same association step with `?.` in one place and with `!!` or no mark in another. The evaluation in the table above applies to each comparison.
In the first example, neither side can be true for an order without a customer, so it is an inner join. In the second example, the `?.` side is true for an order without a customer, so it is a `left join`.
In a `left join`, if you write a comparison that can be true on a NULL column (`is null`, `coalesce`), such as `j1.grade is null`, with `!!` or no mark, lambdaQL adds `e0.customer is not null` to that comparison only.

<!-- region: KotlinQueryTest.kt#safe-and-assert -->
```kotlin
// the same association with ?. in one place and !! in another: neither side can match an order without
// a customer, so an inner join (no warning)
val q = qb.from(Order::class.java).where { it.customer?.name == "Kim" || it.customer!!.grade!! > 3 }
assertEquals("select e0 from Order e0 join e0.customer j1 where j1.name = 'Kim' or j1.grade > 3", q.toHql().hql())
// ?. side true without a customer: a left join, and the !! side counts only with a customer
val keep = qb.from(Order::class.java).where { it.customer?.name == null || it.customer!!.grade == null }
assertEquals("select e0 from Order e0 left join e0.customer j1"
    + " where j1.name is null or (e0.customer is not null and j1.grade is null)", keep.toHql().hql())
```

- If the path has several steps (`it.order?.customer?.name` of `Item`), the join type of each step is decided by the same rule.

To find orders **without** a customer, compare the association itself. This checks the foreign key column, with no join.

<!-- region: ManualKotlinWhereTest.kt#no-customer -->
```kotlin
val q = qb.from(Order::class.java).where { it.customer == null }
assertEquals("select e0 from Order e0 where e0.customer is null", q.toHql().hql())
```

**SQL by database**

<!-- sql: no-association -->
```sql
-- H2, MariaDB, MySQL, PostgreSQL, Oracle (same)
select …
from orders o1_0
where o1_0.customer_id is null
```

More notes:

- The same path gets one alias. `where`, `orderBy` and `select` share this alias.
- `it.customer?.id == 5L` uses the foreign key column `e0.customer.id`. No join is needed.
- A path used **only** in `orderBy` or `select` is a `left join`, so no rows are lost there. This is also true with `!!`. If the same path is also used in `where`, `orderBy` and `select` use the join of `where`.
- This join rule applies to `where` in selects, `count`, subqueries and join queries. A path inside the `on` of an explicit join is a `left join`, as before. A required association (`optional = false`) is an inner join. After a step that is a `left join`, it is a `left join` too.

Example code: [`KotlinQueryTest.kt`](https://github.com/lambdaql/lambdaql/blob/main/query/src/test/kotlin/org/lambdaql/query/KotlinQueryTest.kt) (`embedded-compare`, `safe-call-and`, `safe-call-or`, `safe-call-null`, `not-null-assert`, `safe-and-assert`), [`ManualKotlinStartTest.kt`](https://github.com/lambdaql/lambdaql/blob/main/query/src/test/kotlin/org/lambdaql/query/ManualKotlinStartTest.kt) (`join-path`), [`ManualKotlinWhereTest.kt`](https://github.com/lambdaql/lambdaql/blob/main/query/src/test/kotlin/org/lambdaql/query/ManualKotlinWhereTest.kt) (`null-guard`, `no-customer`).

<a id="314-errors-that-depend-on-order-of-evaluation"></a>
## 3.14 Errors that depend on order of evaluation

SQL does not promise to evaluate `AND`/`OR` from left to right. So a "guard" like the one below is not safe in SQL.
lambdaQL does not reject this guard. It writes it into the HQL as written. If the database computes the division before `e0.qty <> 0`, a division-by-zero error can happen.

<!-- region: ManualKotlinWhereTest.kt#division-guard -->
```kotlin
// lambdaQL sends the guard as written; SQL does not promise to check qty <> 0 first
val q = qb.from(Item::class.java).where { it.qty != 0 && it.price!! / it.qty > 2 }
assertEquals("select e0 from Item e0 where e0.qty <> 0 and (e0.price / e0.qty) > 2.0", q.toHql().hql())

// the same rows when qty is positive, without a division
val safe = qb.from(Item::class.java).where { it.qty > 0 && it.price!! > 2.0 * it.qty }
assertEquals("select e0 from Item e0 where e0.qty > 0 and e0.price > (2.0 * e0.qty)", safe.toHql().hql())
```

Write the condition without division. The second query returns the same rows as the first query when `qty` is positive.

Example code: [`ManualKotlinWhereTest.kt`](https://github.com/lambdaql/lambdaql/blob/main/query/src/test/kotlin/org/lambdaql/query/ManualKotlinWhereTest.kt) (`division-guard`).

<a id="315-what-is-rejected"></a>
## 3.15 What is rejected

If the analysis fails, lambdaQL throws an exception with a code `[LQL-xxxx]` and the source line number.
Most shapes are found when the lambda is analyzed (on first use). Bad captured values (a `null` with a method call, NaN, a collection with a `null` element) are found when the query runs.
See [11. Errors and languages](../11-errors-and-languages.md).

| Form | Example | How to fix |
|---|---|---|
| Local `val`/`var`, loops, a block with several statements | `{ val x = 1; it.status == x }` | Write one expression |
| A general `if (c) x else y` | | Use the allowed forms in [3.10](#310-and-or-not) |
| Infix `and`, `or`, `xor` | `it.isActive and (it.price > 100.0)` | Use `&&`, `\|\|` |
| A lambda inside the lambda | `ids.any { id -> id == it.id }` | Use `in` ([3.9](#39-collections-in)) or a subquery |
| String functions that have no SQL function of the same meaning and other stdlib functions (`LQL-3008`). For the supported functions, see [3.7.1](#371-string-functions) | `it.description!!.padStart(5)`, `split(",")` | Compare directly |
| A `when` compiled to a `switch` (`LQL-2010`) | `when (it.status.toInt()) { 1, 2 -> true; else -> false }` | Comparisons joined with `\|\|` ([3.11.1](#3111-when)) |
| Your own non-inline extension function | `it.isOpen()` | Make it an `inline fun` or write the condition directly |
| Other methods of the entity | `it.calcSomething()` | Use properties only |
| An entity collection path | `it.items.size > 0` | An `exists()` subquery |
| Ordering comparison of a value object, comparison with another type (`LQL-3012`) | `it.address > a` (when `Address` is `Comparable`) | Compare the fields. `==` and `!=` are supported |
| A `NaN` / `Infinity` captured value | `it.price!! > Double.NaN` | Do not send NaN |
| `isNaN()` | `it.price!!.isNaN()` | – |
| Writing to a captured variable | `{ n++; it.isActive }` | Compute it outside the lambda |
| Anonymous objects, function type values | `where(f)` with `val f: (Order) -> Boolean` | Pass a lambda literal |

Exception types (all extend `LambdaQLException`):

| Exception | When |
|---|---|
| `LambdaAnalysisException` | The lambda cannot be read (not a serializable lambda, compiled to a class, and so on) |
| `UnsupportedLambdaShapeException` | The shape is not supported (loops, the `switch` of a `when` with a subject, ...) |
| `TranslationException` | The meaning cannot be translated (unknown function, collection path, ...) |

All Kotlin limits: [9. Kotlin notes](09-kotlin-notes.md#914-kotlin-limits-kc1-to-kc21). All rules: [10. Rules and limits](10-rules-and-limits.md).

---

[Kotlin track](README.md) | Previous: [2. Getting started](02-getting-started.md) | Next: [4. Sorting and paging](04-order-paging.md) | [Java version of this page](../java/03-where.md)
