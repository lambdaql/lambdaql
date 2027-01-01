<a id="3-conditions-where-kotlin"></a>
# 3. 条件（`where`）（Kotlin）

[Kotlin 路线](README.md) | [手册首页](../README.md) | 上一章：[2. 入门](02-getting-started.md) | 下一章：[4. 排序与分页](04-order-paging.md) | [本页的 Java 版本](../java/03-where.md)

公共页面：[1. 概述](../01-overview.md) · [11. 错误与语言](../11-errors-and-languages.md)

---

<a id="31-the-idea-in-one-sentence"></a>
## 3.1 概述

**lambdaQL 的 Lambda 表达式不是代码，而是查询表达式。** lambdaQL 不调用 Lambda 表达式，而是分析其字节 opcode。
因此，处理实体的部分不适用 Kotlin 的执行规则（`===` 的对象同一性、编译器添加的 null 检查）。
只由捕获值构成的表达式先在 Kotlin 中计算（见 [3.4.2](#342-captured-values)）。
lambdaQL 使用它自己的规则。本章解释这些规则。

如果 lambdaQL 无法把 Lambda 表达式分析为查询，会抛出带错误码的异常（见 [3.15](#315-what-is-rejected)）。

<a id="32-example-entities"></a>
## 3.2 示例实体

所有示例都使用示例实体（Java 类）。详情见 [2. 入门](02-getting-started.md#example-entities)。

| 实体 | 本章使用的属性（Java 类型） |
|---|---|
| `Order` | `Long id`、`double price`、`short status`、`boolean active`（在 Kotlin 中为 `isActive`）、`String description`、`Integer cnt`、`String custName`、`LocalDateTime updateAt`、`Kind kind`、`Customer customer`、`Address address` |
| `Customer` | `int id`、`String name`、`Integer grade` |
| `Item` | `Long id`、`Order order`、`Double price`、`int qty` |
| `Coded` | `Long id`、`String code`（通过 `@Convert` 反转后存储）、`Boolean vip`（可为 NULL，`YesNoConverter`） |

`price`、`status`、`active`、`qty` 是基本类型，因此不会为 NULL。引用类型的属性可能为 NULL，在 Kotlin 中是平台类型。
`status` 是 `Short`，因此示例写成 `it.status.toInt() == 1`。lambdaQL 会忽略这个转换。

<a id="33-basic-form"></a>
## 3.3 基本形式

<!-- region: ManualKotlinStartTest.kt#first-query -->
```kotlin
val q = qb.from(Order::class.java).where { it.status.toInt() == 1 && it.price > 100.0 }
assertEquals("select e0 from Order e0 where e0.status = 1 and e0.price > 100.0", q.toHql().hql())
val orders: List<Order> = q.toList()
```

`qb` 是 `QueryBuilder`（见 [2. 入门](02-getting-started.md#create-a-querybuilder)）。

**各数据库的 SQL**

<!-- sql: to-hql -->
```sql
-- H2, MariaDB, MySQL, PostgreSQL, Oracle (same)
select …
from orders o1_0
where o1_0.status=1 and o1_0.price>100.0
```

用 Java 编写的同一查询示例见[本页的 Java 版本](../java/03-where.md)。

可以多次调用 `where()`。这些条件以 `AND` 连接。

<!-- region: ManualKotlinWhereTest.kt#many-where -->
```kotlin
val q = qb.from(Order::class.java)
    .where { it.status.toInt() == 1 }
    .where { it.isActive }
assertEquals("select e0 from Order e0 where e0.status = 1 and e0.active = true", q.toHql().hql())
```

**各数据库的 SQL**

<!-- sql: many-where -->
```sql
-- H2, MariaDB, MySQL, PostgreSQL, Oracle (same)
select …
from orders o1_0
where o1_0.status=1 and o1_0.active=true
```

**`!!` 是给编译器看的。** 如果 Kotlin 实体的属性像 `Double?` 这样可空，Kotlin 无法编译 `it.price > 100.0`，因此要写 `it.price!! > 100.0`。lambdaQL 会忽略 `!!`。

<!-- region: ManualKotlinWhereTest.kt#bang -->
```kotlin
// !! is only for the compiler: lambdaQL ignores it, and rows with a NULL cnt are not returned
val q = qb.from(Order::class.java).where { it.cnt!! > 1 }
assertEquals("select e0 from Order e0 where e0.cnt > 1", q.toHql().hql())
```

注：示例中 `cnt` 列的值为 NULL 的行不会返回。

示例代码：[`ManualKotlinStartTest.kt`](https://github.com/lambdaql/lambdaql/blob/main/query/src/test/kotlin/org/lambdaql/query/ManualKotlinStartTest.kt)（`first-query`）、[`ManualKotlinWhereTest.kt`](https://github.com/lambdaql/lambdaql/blob/main/query/src/test/kotlin/org/lambdaql/query/ManualKotlinWhereTest.kt)（`many-where`、`bang`）。

<a id="34-literals-and-captured-values"></a>
## 3.4 字面量与捕获值

Lambda 表达式中的值根据其来源以不同方式进入 HQL。
直接写在 Lambda 表达式中的常量成为**字面量**，Lambda 表达式外部的值以及不使用实体值计算出的值成为**绑定参数**。

| 值 | 在 HQL 中 | 示例 |
|---|---|---|
| 直接写在 Lambda 表达式中的常量：数字（包括小数）、字符串、`true`/`false`、`null`、enum 常量、`const val` | **字面量** | `it.price > 100.0` → `e0.price > 100.0` |
| 捕获值：局部 `val` 或 `var`、属性、函数参数 | **绑定参数** | `it.price > minPrice` → `e0.price > :p1` |
| 计算出的值（不使用实体值的表达式）：`BigDecimal("1.5")`、`form.text.trim()`、`LocalDateTime.of(...)` | **绑定参数** | `:p1` |

<a id="341-literals"></a>
### 3.4.1 字面量

<!-- region: ManualKotlinWhereTest.kt#literal -->
```kotlin
// constants written in the lambda: literals in the HQL, no parameter
val q = qb.from(Order::class.java).where { it.status.toInt() == 1 && it.description == "O'Brien" }
assertEquals("select e0 from Order e0 where e0.status = 1 and e0.description = 'O''Brien'", q.toHql().hql())
assertEquals(emptyMap<String, Any>(), q.toHql().parameters())
```

- 常量在每次调用时都相同。因此 SQL 语句不会改变，数据库在制定执行计划时也能看到这个值。
- 字符串中的单引号会被转义（`'O''Brien'`）。该字符串不是用户输入，而是编译进类里的常量，因此没有 SQL 注入风险。
- `const val` 也是字面量。这是因为编译器把值复制到 Lambda 表达式中。
- enum 常量带完整类名写入（`e0.kind = org.lambdaql.query.Order$Kind.RUSH`）。SQL 中写入与映射对应的存储值（`@Enumerated(STRING)` 时为 `'RUSH'`）。

示例代码：[`ManualKotlinWhereTest.kt`](https://github.com/lambdaql/lambdaql/blob/main/query/src/test/kotlin/org/lambdaql/query/ManualKotlinWhereTest.kt)（`literal`）。

<a id="342-captured-values"></a>
### 3.4.2 捕获值

<!-- region: KotlinSelectTest.kt#captured -->
```kotlin
val min = 100.0
val q = qb.from(Order::class.java).where { it.price > min && it.status.toInt() == 1 }
assertEquals("select e0 from Order e0 where e0.price > :p1 and e0.status = 1", q.toHql().hql())
```

- Lambda 表达式外部的值可能来自用户，因此不直接写入 SQL，而是作为绑定参数发送。每次调用只有值会变化，SQL 语句保持不变。
- Lambda 表达式只分析一次，结果会被缓存。每次执行查询时都重新读取捕获值。
- 与整数列比较的小数捕获值，会朝不改变结果的方向向上或向下取整后绑定（参阅 [3.6](#36-numbers) 的"整数列与小数值"）。

除局部值外，还可以使用类的属性、捕获对象的属性，以及不使用实体的函数调用。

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

`defaultStatus` 是构建查询的类的属性（`Short`），`filter` 是捕获的 `PriceFilter` 对象。

| 捕获的内容 | lambdaQL 的使用方式 |
|---|---|
| `val`（`Long?`、`String` 等也一样） | 绑定参数 |
| `var` | 绑定参数。**每次执行查询时**读取其值 |
| 外围类的属性（`private` 也一样） | 每次执行查询时读取 |
| `companion object` 的 `val`、顶层 `val`、`object` 的 `val` | 绑定参数 |
| `const val` | 作为字面量写入 HQL |
| 在 Lambda 表达式内部写入捕获的变量（`n++`） | **拒绝** |

- 不使用实体的部分会在每次执行查询时在应用程序中计算，结果成为绑定参数。只有实体部分会变成 SQL。
- 捕获值为 `null` 时的行为见 [3.12.4](#3124-captured-null-values)。

示例代码：[`KotlinSelectTest.kt`](https://github.com/lambdaql/lambdaql/blob/main/query/src/test/kotlin/org/lambdaql/query/KotlinSelectTest.kt)（`captured`）、[`ManualKotlinWhereTest.kt`](https://github.com/lambdaql/lambdaql/blob/main/query/src/test/kotlin/org/lambdaql/query/ManualKotlinWhereTest.kt)（`captured-kinds`）。

<a id="35-comparisons"></a>
## 3.5 比较运算

| Kotlin | HQL | 说明 |
|---|---|---|
| `it.status == 1` | `e0.status = 1` | |
| `it.status != 1` | `e0.status <> 1` | NULL 行不返回（见 [3.12](#312-null-rules)） |
| `it.price!! > p` | `e0.price > :p1` | `<`、`<=`、`>=` 也一样 |
| `it.updateAt!! > since` | `e0.updateAt > :p1` | 在 Kotlin 中日期用 `<`、`>` 比较 |
| `it.updateAt!!.isAfter(since)` | `e0.updateAt > :p1` | `isBefore` 生成 `<`，`isEqual` 生成 `=` |
| `it.description!! < "m"` | `e0.description < 'm'` | `BigDecimal`、`LocalDate`、`BigInteger` 也一样 |
| `it.status!!.compareTo(3) > 0` | `e0.status > 3` | `compareTo(..) op 0` 变为 `op` |

<!-- region: KotlinTimeCompareTest.kt#is-after -->
```kotlin
val after = qb.from(Order::class.java).where { it.updateAt!!.isAfter(since) }
assertEquals("select e0 from Order e0 where e0.updateAt > :p1", after.toHql().hql())

val before = qb.from(Order::class.java).where { it.updateAt!!.isBefore(since) }
assertEquals("select e0 from Order e0 where e0.updateAt < :p1", before.toHql().hql())

val same = qb.from(Order::class.java).where { it.updateAt!!.isEqual(since) }
assertEquals("select e0 from Order e0 where e0.updateAt = :p1", same.toHql().hql())
```

与可空列的比较遵循 **SQL 语义**。

注：示例中 `price`、`updateAt`、`description` 列的值为 NULL 的行不会返回。

示例代码：[`KotlinTimeCompareTest.kt`](https://github.com/lambdaql/lambdaql/blob/main/query/src/test/kotlin/org/lambdaql/query/KotlinTimeCompareTest.kt)（`is-after`）。

<a id="351-date-functions"></a>
### 3.5.1 日期和时间函数

对实体的 `LocalDate`、`LocalDateTime` 值调用的方法会变成 HQL 标准函数。
可以在 `where`、`select`、`groupBy`、`orderBy`、`set` 中使用。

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

`plus` 和 `minus` 支持 `Weeks`、`Days`、`Hours`、`Minutes`、`Seconds`。
`Months` 和 `Years` 只在 `LocalDate` 上支持。`LocalDateTime` 请写成 `toLocalDate().plusMonths(n)`。

- `x` 为 NULL 时，Kotlin 中会抛出 `NullPointerException`，而 SQL 函数的结果是 NULL。该行不满足条件。
- `OffsetDateTime`、`ZonedDateTime`、`Instant` 的结果随时区而不同，因此不支持（`LQL-3008`）。
- 不支持 `LocalDateTime` 的 `plusMonths` 和 `plusYears`（包括 `minus`）（`LQL-3008`）。原因是 Hibernate 为 Oracle 生成的 SQL 会把时刻变成 `00:00`（实测）。比较时请在值一侧计算月份。
- 不支持 `toLocalTime()`、`dayOfWeek`、`dayOfYear`、`nano`（`LQL-3008`）。

**索引。**在 `where` 中对列应用日期函数时，该列的普通索引无法使用。
lambdaQL 以 `WARN` 级别记录 `LQL-5001`，在 `SargableMode.STRICT` 下分析失败（`LQL-3066`）。
按年或月筛选行时建议使用范围条件（`it.updateAt!! >= from && it.updateAt!! < to`），做日期加法时建议在值一侧计算（`it.updateAt!! < now.minusDays(30)`）。

示例代码：[`KotlinCalculationTest.kt`](https://github.com/lambdaql/lambdaql/blob/main/query/src/test/kotlin/org/lambdaql/query/KotlinCalculationTest.kt)（`date`）。

<a id="36-numbers"></a>
## 3.6 数字

**算术运算。** 支持 `+`、`-`、`*`、`/` 和一元 `-`。`%` 写作 `mod`。
`/` 也可以使用，但请避免涉及列的整数 `/`。它在 SQL 中计算，因此列侧 `/` 的结果取决于数据库（MariaDB 给出 `5/2 = 2.5`，Kotlin 给出 `2`）。lambdaQL 原样写出 `/`，不统一结果。
捕获值之间的计算（下面的 `n / 2.0`）在查询之前由 Kotlin 代码完成，因此没有这种差异。

下面示例中的 `cnt` 是 `Order` 的整数列（`Integer cnt`）。

**列上的算术运算与索引**。像 `it.cnt * 2 > n` 这样对列做算术运算时，无法使用索引。lambdaQL 以 `WARN` 级别记录 `LQL-5012`，在 `SargableMode.STRICT` 下分析失败（`LQL-3066`）。
把运算移到值一侧时，请像 `it.cnt > n / 2.0` 这样用小数相除。整数除法 `n / 2` 会舍去小数部分，因此在 `>=`、`=`、`<` 和负数 `n` 时会得到不同的行。详见 [10.2](10-rules-and-limits.md#db-functions-on-a-column)。

**整数列与小数值**。把整数列与小数值比较时，lambdaQL 按写出的值比较，不做舍入，也不排除值。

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

- Lambda 表达式中写的常量保持为字面量（`e0.cnt >= 2.5`）。
- 捕获值作为绑定参数发送，并朝不改变结果的方向取整：`>=` 和 `<` 向上取整，`>` 和 `<=` 向下取整。`cnt >= 2.5` 变为 `cnt >= :p1`（值为 3）。
- 将整数计算式或聚合（`it.cnt * 2`、`Agg.count()`）与捕获的小数值比较时，计算式会转换为 `Double`（`cast((e0.cnt * 2) as Double) > :p1`）。值改变时 HQL 不变。
- `=` 没有匹配的行（`1=0`），`<>` 匹配所有有值的行（`cnt is not null`）。超出列类型范围的值（`1e20`）也会变成结果已确定的条件。
- IN 列表中不是整数的元素不可能匹配，因此会被去掉。
- 结果行与数据库直接与该值比较的结果相同。值变化时 SQL 语句不变，因此可以继续使用查询计划缓存。

**浮点数：** 对于 `Float`/`Double` 列，lambdaQL 不保证与 Kotlin 逐位一致的结果。
捕获的 `NaN` 或 `Infinity` 值会在查询执行时被拒绝。

示例代码：[`ManualKotlinWhereTest.kt`](https://github.com/lambdaql/lambdaql/blob/main/query/src/test/kotlin/org/lambdaql/query/ManualKotlinWhereTest.kt)（`whole-number`）。

<a id="361-bigdecimal"></a>
### 3.6.1 `BigDecimal` 计算

`BigDecimal` 的运算符会变成 SQL 运算符。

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
| `n.toBigDecimal()`（`Int`, `Long`） | `cast(n as BigDecimal)`。另一侧是小数时为 `n` |
| `a.toDouble()` | `cast(a as Double)` |

- 参与计算的捕获值写成 `cast(:p1 as BigDecimal(38,10))`。不写类型时，数据库可能把该值缩减为旁边列的小数位数。例如 `numeric(12,2)` 列旁的 `1.001` 变成 `1.00`。
- 小数位超过 10 或整数位超过 28 的捕获值按原值写成字面量。此时 SQL 语句随值而不同。
- 结果的小数位数（scale）由数据库决定。比较结果时请使用 `compareTo`。
- 不支持 `/`、`%`、`setScale`、`toInt()`、`Double.toBigDecimal()`（`LQL-3008`）。

示例代码：[`KotlinCalculationTest.kt`](https://github.com/lambdaql/lambdaql/blob/main/query/src/test/kotlin/org/lambdaql/query/KotlinCalculationTest.kt)（`decimal`）。

<a id="37-strings"></a>
## 3.7 字符串

- 字符串上的 `==` 和 `equals` 使用**数据库的排序规则（collation）**。
  - MariaDB 的 `_ci` 排序规则会忽略大小写和尾随空格。
  - Oracle 把 `''`（空字符串）存储为 NULL。因此在 Oracle 上，`it.description == ""` 与 Kotlin 的行为不同。
**`startsWith`、`endsWith`、`contains`** 会变为 `like`。搜索词中的 `%` 和 `_` 不是通配符，而是按字面字符查找。

<!-- region: KotlinLikeTest.kt#like -->
```kotlin
// % and _ in the text are not wildcards: only "50%_off sale" matches, not "50x off"
val starts = qb.from(Order::class.java).where { it.description.startsWith(p) }
assertEquals("select e0 from Order e0 where e0.description like :p1 escape '!'", starts.toHql().hql())
// ignoreCase = true: both sides in lower case
val any = qb.from(Order::class.java).where { it.description.contains("all", ignoreCase = true) }
assertEquals("select e0 from Order e0 where lower(e0.description) like '%all%' escape '!'", any.toHql().hql())
```

- 常量按原样写入 HQL，捕获的值成为绑定参数。
- `ignoreCase = true` 会把两侧改为 `lower(...)`。这样无法使用列上的普通索引，因此以 `WARN` 级别记录 `LQL-5013`。
- `endsWith` 和 `contains` 的模式以 `%` 开头，因此无法使用列上的普通索引。
- 在 MariaDB 和 MySQL 的默认排序规则下，`like` 不区分大小写。因此结果可能与 Kotlin 的 `startsWith` 不同。
- 用作搜索词的捕获值为 `null` 时会报错（`LQL-4047`）。
- `lowercase()`、`trim()`、字符串模板等函数会变为 SQL 函数（[3.7.1](#371-string-functions)）。
- 没有同等含义 SQL 函数的函数（`padStart()` 等）会被拒绝（`LQL-3008`）。

<!-- region: ManualKotlinWhereTest.kt#string-rejected -->
```kotlin
// a string function that has no SQL function of the same meaning is not translated
val f = assertThrows<LambdaQLException> {
    qb.from(Order::class.java).where { it.description!!.padStart(5) == "a" }.toHql()
}
assertTrue(f.message!!.startsWith("[LQL-3008]"))
```

示例代码：[`ManualKotlinWhereTest.kt`](https://github.com/lambdaql/lambdaql/blob/main/query/src/test/kotlin/org/lambdaql/query/ManualKotlinWhereTest.kt)（`string-rejected`）、[`KotlinLikeTest.kt`](https://github.com/lambdaql/lambdaql/blob/main/query/src/test/kotlin/org/lambdaql/query/KotlinLikeTest.kt)（`like`）。

<a id="371-string-functions"></a>
### 3.7.1 字符串函数

实体值上的字符串函数会变为 HQL 标准函数。

<!-- region: KotlinStringFunctionTest.kt#lowercase -->
```kotlin
val q = qb.from(Order::class.java).where { it.description?.lowercase() == "park" }
assertEquals("select e0 from Order e0 where lower(e0.description) = 'park'", q.toHql().hql())
```

| Kotlin | HQL |
|---|---|
| `lowercase()`、`uppercase()` | `lower(x)`、`upper(x)` |
| `trim()` | `trim(x)` |
| `length` | `length(x)` |
| `isEmpty()` | `length(x) = 0` |
| `isNullOrEmpty()` | `x is null or length(x) = 0` |
| `isBlank()` | `length(trim(x)) = 0` |
| `isNullOrBlank()` | `x is null or length(trim(x)) = 0` |
| `equals(s, ignoreCase = true)` | `lower(x) = lower(s)` |
| `substring(a)`、`substring(a, b)` | `substring(x, a + 1)`、`substring(x, a + 1, b - a)` |
| `indexOf(s)` | `locate(s, x) - 1` |
| `replace(a, b)` | `replace(x, a, b)` |
| `+`、字符串模板 | `concat(...)` |

<!-- region: KotlinStringFunctionTest.kt#trim-length -->
```kotlin
val trimmed = qb.from(Order::class.java).where { it.description?.trim() == "Kim" }
assertEquals("select e0 from Order e0 where trim(e0.description) = 'Kim'", trimmed.toHql().hql())

val longer = qb.from(Order::class.java).where { it.description!!.length > 3 }
assertEquals("select e0 from Order e0 where length(e0.description) > 3", longer.toHql().hql())
```

**各数据库的 SQL**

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

**各数据库的 SQL**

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

Kotlin 从 0 开始计算位置，SQL 从 1 开始。lambdaQL 会把位置平移 1。

<!-- region: KotlinStringFunctionTest.kt#substring-index-replace -->
```kotlin
val head = qb.from(Order::class.java).where { it.description!!.substring(0, 3) == "lee" }
assertEquals("select e0 from Order e0 where substring(e0.description, 1, 3) = 'lee'", head.toHql().hql())

val dash = qb.from(Order::class.java).where { it.description!!.indexOf("-") == 3 }
assertEquals("select e0 from Order e0 where (locate('-', e0.description) - 1) = 3", dash.toHql().hql())

val replaced = qb.from(Order::class.java).where { it.description!!.replace("-", "_") == "lee_01" }
assertEquals("select e0 from Order e0 where replace(e0.description, '-', '_') = 'lee_01'", replaced.toHql().hql())
```

**各数据库的 SQL**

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

字符串模板和 `+` 会变为 `concat(...)`。非字符串的值用 `str(x)` 转换。

<!-- region: KotlinStringFunctionTest.kt#template -->
```kotlin
val prefix = "A-"
val q = qb.from(Order::class.java).where { "$prefix${it.description}!" == "A-PARK!" }
assertEquals("select e0 from Order e0 where concat(:p1, e0.description, '!') = 'A-PARK!'", q.toHql().hql())

val labels = qb.from(Order::class.java).where { it.status.toInt() == 2 }.select { it.description + "#" + it.status }
assertEquals("select concat(e0.description, '#', str(e0.status)) from Order e0 where e0.status = 2", labels.toHql().hql())
```

**各数据库的 SQL**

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

只使用捕获值的模板会在 Kotlin 中构建字符串后绑定。

<!-- region: KotlinStringFunctionTest.kt#template-captured -->
```kotlin
// only captured values: the text is made in Kotlin and bound
val a = "lee"
val b = "01"
val q = qb.from(Order::class.java).where { "$a-$b" == it.description }
assertEquals("select e0 from Order e0 where e0.description = :p1", q.toHql().hql())
```

字符串函数也可以用在 `select`、排序键和 `set` 值中。

<!-- region: KotlinStringFunctionTest.kt#select-sort-set -->
```kotlin
val upper = qb.from(Order::class.java).where { it.status.toInt() == 2 }.select { it.description?.uppercase() }
assertEquals("select upper(e0.description) from Order e0 where e0.status = 2", upper.toHql().hql())

val sorted = qb.from(Order::class.java).orderBy { asc(it.description?.length).asc(it.id) }
assertEquals("select e0 from Order e0 order by length(e0.description) asc nulls first, e0.id asc", sorted.toHql().hql())

val trim = qb.update(Order::class.java).set { it.description = it.description?.trim() }.all()
assertEquals("update Order e0 set e0.description = trim(e0.description)", trim.toHql().hql())
```

结果与 Kotlin 不同的情况：

- 文本为 NULL 时，SQL 函数返回 NULL。该行不满足条件。
- 模板或 `+` 中含有 NULL 时，Kotlin 得到 `"null"`，SQL 得到 NULL。Oracle 把 NULL 当作空字符串拼接。
- 在 `equals(s, ignoreCase = true)` 中两侧都为 `null` 时，Kotlin 为 `true`，而在 SQL 中没有匹配的行。
- `substring` 的范围超过文本长度时，Kotlin 抛出异常，而 SQL 只返回现有的部分。
- Kotlin 的 `trim()` 和 `isBlank()` 会去掉所有 Unicode 空白字符，而 SQL `trim` 只删除空格。
- 长度在 Kotlin 中按 UTF-16 单元计算，在数据库中按字符数计算（MySQL、MariaDB、PostgreSQL 以 `character_length` 执行，Oracle 以 `length` 执行）。对表情符号等增补字符，值可能不同。
- 大小写转换和比较遵循数据库的规则和排序规则。
- Oracle 把 `''` 存为 NULL，因此在 Oracle 中没有满足 `isEmpty()` 和 `isBlank()` 的行。

在 `where` 中用函数包裹列时，无法使用该列上的普通索引。
这种情况下 lambdaQL 以 `WARN` 级别记录 `LQL-5001`，在 `SargableMode.STRICT` 下分析失败。
Oracle 和 PostgreSQL 中存在相同表达式的基于函数的索引（`lower(description)`）时不记录。

示例代码：[`KotlinStringFunctionTest.kt`](https://github.com/lambdaql/lambdaql/blob/main/query/src/test/kotlin/org/lambdaql/query/KotlinStringFunctionTest.kt)（`lowercase`、`trim-length`、`empty-blank`、`ignore-case`、`substring-index-replace`、`template`、`template-captured`、`select-sort-set`）。

<a id="38-boolean-columns"></a>
## 3.8 布尔列

`Order` 的 `active` 是基本类型 `boolean`（不为 NULL，Kotlin 属性名为 `isActive`）。
出现 `vip` 的行针对的是 `Coded` 中可为 NULL 的 `Boolean vip` 列。

| Kotlin | HQL | NULL 行 |
|---|---|---|
| `it.isActive` | `e0.active = true` | –（不为 NULL） |
| `it.vip == true` | `e0.vip = true` | 不返回 |
| `it.vip != true` | `e0.vip <> true` | **不返回**（SQL 语义；Kotlin 会返回） |
| `it.vip == false` | `e0.vip = false` | 不返回（NULL 不是 false） |
| `it.vip ?: false` | `e0.vip is not null and e0.vip = true` | 不返回 |
| `!(it.vip ?: false)` | `e0.vip is null or e0.vip = false` | **返回** |

说明：

- lambdaQL 不使用 `is not true` 或 `coalesce(flag, false)`。它们在 Oracle 上会失败（ORA-00932）。
- 对较大条件的取反总是写作 `not (...)`。lambdaQL 不会把条件包裹成 `(...) = false` 或 `(...) is null`，因为 Oracle 23 在 `WHERE` 中对它们的求值是错误的。
- `it.vip ?: false` **在条件中**没有问题。作为值或排序键时会被拒绝。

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

示例代码：[`ManualKotlinWhereTest.kt`](https://github.com/lambdaql/lambdaql/blob/main/query/src/test/kotlin/org/lambdaql/query/ManualKotlinWhereTest.kt)（`nullable-boolean`）。

<a id="39-collections-in"></a>
## 3.9 集合（`IN`）

在 Lambda 表达式**外部**构建集合，并使用 `in`。

<!-- region: ManualKotlinWhereTest.kt#in-ids -->
```kotlin
val ids = seeded.toList()        // two order ids, built outside the lambda

val inList = qb.from(Order::class.java).where { it.id in ids }
assertEquals("select e0 from Order e0 where e0.id in (:p1)", inList.toHql().hql())

val notInList = qb.from(Order::class.java).where { it.id !in ids }
assertEquals("select e0 from Order e0 where e0.id not in (:p1)", notInList.toHql().hql())
```

`seeded` 是预先保存的两个订单的 id。

**各数据库的 SQL**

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

`statuses` 是捕获的 `listOf<Short>(1, 3)`。

`!in` 变为 `not in`。  
值为 NULL 的行不匹配 `not in`，lambdaQL 以 `DEBUG` 级别记录 `LQL-5009`。Kotlin 的 `!in` 对 NULL 值为 true，因此要保留这些行，请像 `it.description == null || it.description !in descs` 这样写出 null 检查。

| 情况 | 结果 |
|---|---|
| 集合是捕获的 `List`、`Set` 或其他 `Collection` | 支持 |
| 捕获的数组（`Array<Short>`、`IntArray` 等） | 支持 |
| 集合中有 `null` 元素 | 查询执行时抛出异常 |
| 空集合 | `in` 为 FALSE，`!in` 为 TRUE（Hibernate 生成 `1=0` / `1=1`）。对于用 `!!` 或不加标记经过关联的路径，`!in` 只保留有关联的行（`e0.customer is not null`） |
| 1,500 个元素 | 在 H2、MariaDB 和 Oracle 23ai 上用一条语句即可运行（较旧的 Oracle 版本有 1,000 个的限制；未验证） |
| 集合是实体集合：`item in it.items` | **拒绝**。请使用 `exists()` 子查询（[5. 子查询](05-subquery.md)） |
| 在 Lambda 表达式内部创建的集合和数组：`it.cnt in listOf(1, 2)`、`setOf(...)`、`arrayOf(...)`、`intArrayOf(...)` | 支持。与捕获的集合一样，在查询执行时于 Kotlin 中创建并绑定 |

在 Lambda 表达式内部创建的集合也生成与捕获集合相同的 SQL。

<!-- region: KotlinInListTest.kt#in-made-in-lambda -->
```kotlin
// a collection made in the lambda is computed in Kotlin and bound like a captured collection
val list = qb.from(Order::class.java).where { it.cnt in listOf(1, 2) }
assertEquals("select e0 from Order e0 where e0.cnt in (:p1)", list.toHql().hql())

val notIn = qb.from(Order::class.java).where { it.description !in setOf("a", "b") }
assertEquals("select e0 from Order e0 where e0.description not in (:p1)", notIn.toHql().hql())
```

数组也可以像集合一样使用。

<!-- region: KotlinInListTest.kt#in-array -->
```kotlin
// an array works like a collection: captured, or made in the lambda
val captured = qb.from(Order::class.java).where { it.status in codes }
assertEquals("select e0 from Order e0 where e0.status in (:p1)", captured.toHql().hql())

val made = qb.from(Order::class.java).where { it.description in arrayOf("a", "c") }
assertEquals("select e0 from Order e0 where e0.description in (:p1)", made.toHql().hql())
```

Kotlin 还有区间（`it.status in 1..5`）和使用常量的 `when`。见 [3.9.1](#391-ranges) 和 [3.11.1](#3111-when)。

示例代码：[`ManualKotlinWhereTest.kt`](https://github.com/lambdaql/lambdaql/blob/main/query/src/test/kotlin/org/lambdaql/query/ManualKotlinWhereTest.kt)（`in-ids`）、[`KotlinSelectTest.kt`](https://github.com/lambdaql/lambdaql/blob/main/query/src/test/kotlin/org/lambdaql/query/KotlinSelectTest.kt)（`in`）、[`KotlinInListTest.kt`](https://github.com/lambdaql/lambdaql/blob/main/query/src/test/kotlin/org/lambdaql/query/KotlinInListTest.kt)（`in-made-in-lambda`、`in-array`）。

<a id="391-ranges"></a>
### 3.9.1 区间（`in a..b`）

Kotlin 编译器把以不可为 NULL 的数字和字符串为主体的区间编译为两个比较。lambdaQL 按原样写出这些比较（不是 `between`）。
对于上界为常量的 `a..b`，编译器会改写为 `< b+1`。例如 `in 1..2` 变为 `e0.status < 3`。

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

| 区间写法 | 是否支持 |
|---|---|
| `a..b`、`a until b`、`a..<b`（主体为 `Int`、`Double`、`String`） | 是。两个比较 |
| `!in` | 是。反转比较并用 `or` 连接 |
| 捕获值作边界（`lo..hi`） | 是。绑定参数 |
| 日期·时间及其他 `Comparable` 的区间（`LocalDate`、`LocalDateTime`、`BigDecimal`）、捕获的区间（`val period = from..to`） | 是。两个比较 |
| 可空主体（`Int?`、通过 `?.` 得到的值） | 是。包含 Kotlin 写入的 null 检查（`x is not null and …`） |
| `downTo`、`step` | 是。展开值并以 `in (:p1)` 绑定 |

**可能为 NULL 的主体。** Java 实体的 `Integer` 属性（`cnt`）是平台类型，编译器把它编译为两个比较。lambdaQL **不会**添加 null 守卫。
通过 `?.` 得到的 `Int?` 主体由 Kotlin 写入 null 检查，因此 `in` 和 `!in` 的结果都与 Kotlin 相同。`null !in 1..5` 为真，所以使用 `!in` 时，没有客户或等级为 NULL 的订单也会出现在结果中。

注：示例中 `cnt` 列的值为 NULL 的行不会返回。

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

**日期和时间的区间。** `LocalDate`、`LocalDateTime` 等的区间也会变为两个比较。`..<` 不包含终点。
捕获的区间在查询执行时读取两端并绑定。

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

时间区间建议使用不含终点的 `from..<to`。用 `from..to` 选取一天或一个月时，终点时刻的小数秒部分可能被漏掉。

如果需要 `it.updateAt.isBetween(from, to)` 这样的扩展函数，请自己编写为 `inline`。`inline` 函数的函数体会作为 Lambda 表达式的一部分被读取。

<!-- region: KotlinTimeCompareTest.kt#own-extension -->
```kotlin
// your own inline extension: its body is read as part of the lambda (the compiler writes two compareTo calls)
val own = qb.from(Order::class.java).where { it.updateAt.isBetween(from, to) }
assertEquals("select e0 from Order e0 where e0.updateAt >= :p1 and e0.updateAt <= :p2", own.toHql().hql())
```

示例代码：[`ManualKotlinWhereTest.kt`](https://github.com/lambdaql/lambdaql/blob/main/query/src/test/kotlin/org/lambdaql/query/ManualKotlinWhereTest.kt)（`ranges`、`range-nullable`）、[`KotlinTimeCompareTest.kt`](https://github.com/lambdaql/lambdaql/blob/main/query/src/test/kotlin/org/lambdaql/query/KotlinTimeCompareTest.kt)（`range`、`own-extension`）。

<a id="310-and-or-not"></a>
## 3.10 AND、OR、NOT

| Kotlin | HQL |
|---|---|
| `a && b` | `a and b` |
| `a \|\| b` | `a or b` |
| `!a` | `not (a)` |
| 括号 | 按需保留 |

<!-- region: ManualKotlinWhereTest.kt#and-or-not -->
```kotlin
val both = qb.from(Order::class.java).where { (it.status.toInt() == 1 || it.isActive) && it.price > minPrice }
assertEquals("select e0 from Order e0 where (e0.status = 1 or e0.active = true) and e0.price > :p1", both.toHql().hql())

// the compiler moves the ! inside (De Morgan): the rows are the same
val not = qb.from(Order::class.java).where { !(it.status.toInt() == 1 && it.price > minPrice) }
assertEquals("select e0 from Order e0 where e0.status <> 1 or e0.price <= :p1", not.toHql().hql())
```

规则：

- 结果遵循 **SQL 三值逻辑**（TRUE / FALSE / UNKNOWN）。lambdaQL 已经确认，这种方式在 H2、MariaDB 和 Oracle 上返回相同的行。
- 编译器有时会移动 `!` 的位置（德摩根定律，`!(x > y)` 变为 `x <= y`）。这不会改变结果。
- lambdaQL **不会简化条件**。写 `it.price!! > p || it.price!! <= p` 时，按原样发送。
- 请使用 `&&` 和 `||`。中缀函数 `and`、`or`、`xor` 会被拒绝（它们不做短路求值）。

注：示例中 `price` 列的值为 NULL 的行不会返回。

**给出 `true`/`false` 的 `if` 和 `when`。** 只允许以下简短写法。它们分别等同于 `AND`、`OR`。

| Kotlin | 等同于 |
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

只用捕获值和常量选择值的 `if`（`it.status.toInt() == (if (flag) 1 else 2)`）会在执行查询时于 Kotlin 中计算，并作为绑定参数传递。
用实体值选择值的 `if` 和 `when` 会成为 SQL `case when … end`（见 [3.11](#311-values-chosen-by-a-condition)）。
其他布尔 `if (c) x else y` 会被拒绝。

<!-- region: ManualKotlinWhereTest.kt#value-before -->
```kotlin
// an if of captured values and constants: computed in Kotlin, bound as :p1
val q = qb.from(Order::class.java).where { it.status.toInt() == (if (flag) 1 else 2) }
assertEquals("select e0 from Order e0 where e0.status = :p1", q.toHql().hql())

// an if that reads the entity becomes case when
val c = qb.from(Order::class.java).where { it.status.toInt() == (if (it.isActive) 1 else 2) }
assertEquals("select e0 from Order e0 where e0.status = case when e0.active = true then 1 else 2 end", c.toHql().hql())
```

示例代码：[`ManualKotlinWhereTest.kt`](https://github.com/lambdaql/lambdaql/blob/main/query/src/test/kotlin/org/lambdaql/query/ManualKotlinWhereTest.kt)（`and-or-not`、`if-when`、`value-before`）。

<a id="311-values-chosen-by-a-condition"></a>
## 3.11 按条件选择的值（`case when`）

用实体值选择值的 `if (c) x else y`、`if … else if … else` 以及没有主体的 `when { }` 会成为一个 SQL `case when … end` 表达式。
条件中可以混用 `&&`、`||`、`!`。

`select` 的查询值（[6.2](06-select-group.md#values-chosen-by-a-condition)）、`groupBy` 键（[6.5](06-select-group.md#keys-chosen-by-a-condition)）、排序键（[4.5](04-order-paging.md#45-what-a-sort-key-can-be)）、`update` 的赋值（[7.7](07-dml.md#77-kotlin-notes-for-dml)）也可以使用同样的形式。

<!-- region: KotlinCaseWhenTest.kt#case-where -->
```kotlin
val q = qb.from(Order::class.java).where { it.status.toInt() == if (it.isActive) 1 else 2 }
assertEquals("select e0 from Order e0 where e0.status = case when e0.active = true then 1 else 2 end", q.toHql().hql())
```

规则：

- `case` 从上到下依次检查分支。因此第二个及之后分支的条件就是 Lambda 表达式中写的条件本身。
- 在 `where` 中参与比较的 `case` 按行计算，因此数据库无法使用其中列的索引。这时 lambdaQL 以 `WARN` 级别记录 `LQL-5013`。
- 有主体的 `when (x)` 遵循 [3.11.1](#3111-when) 的规则。不支持 `takeIf`。

示例代码：[`KotlinCaseWhenTest.kt`](https://github.com/lambdaql/lambdaql/blob/main/query/src/test/kotlin/org/lambdaql/query/KotlinCaseWhenTest.kt)（`case-where`）。

<a id="3111-when"></a>
### 3.11.1 `when`

`when` **作为条件**时受支持。每个分支都必须以 `true` 或 `false`（或一个条件）结尾。
lambdaQL 会把它转换为比较、`OR` 和 `AND`。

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

注：示例中 `description`、`status` 列的值为 NULL 的行不会返回。如果执行 Kotlin 代码，会进入 `else`。

编译器把 `when` 编译为 `switch` 时，目前还不支持（`LQL-2010`）。常量有两个及以上的 `Int` 主体、常量有三个及以上的 `String` 主体属于这种情况。enum 主体也不支持。
这类条件请写成用 `||` 连接的比较，或使用捕获集合的 `in`（[3.9](#39-collections-in)）。
用实体值选择值的无主体 `when { }` 会成为 `case when`（见 [3.11](#311-values-chosen-by-a-condition)）。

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

请改用 `&&` 和 `||` 来写条件。

示例代码：[`ManualKotlinWhereTest.kt`](https://github.com/lambdaql/lambdaql/blob/main/query/src/test/kotlin/org/lambdaql/query/ManualKotlinWhereTest.kt)（`when`、`when-rejected`）。

<a id="312-null-rules"></a>
## 3.12 NULL 规则

这是最重要的部分。有三条简单的原则。

1. **在写了 null 检查的地方，lambdaQL 使用该检查。**（`== null`、`!= null`、`?.`、`?:`）
2. **在没有写的地方，lambdaQL 使用 SQL 语义。** 列为 NULL 时，比较结果为 UNKNOWN，该行不会被返回。
   实体值之间的 `==`、`!=` 也适用同样的规则。
   当结果可能与 Kotlin 不同时，lambdaQL 以 `DEBUG` 级别记录 `LQL-5009`。
3. **捕获的值先被计算，比较同样遵循 SQL 语义。** 捕获的 `null` 以 NULL 绑定，因此 `= :p1` 和 `<> :p1` 不匹配任何行。
   这时 lambdaQL 在执行时以 `WARN` 级别记录 `LQL-4045`。要查找 NULL，请写 `x == null`（变为 `is null`）。
   对捕获值调用方法的表达式（`text.trim()`、转换为其他基本类型的 `min.toInt()` 等）会先被计算，因此值为 `null` 时会像 Kotlin 一样抛出异常（`LQL-4012`）。
   捕获值的 `!!` 和拆箱为其自身基本类型（`min!!`）不会被执行。值为 `null` 时绑定 NULL，并以 `DEBUG` 级别记录 `LQL-4045`。

Kotlin 编译器会在字节 opcode 中添加**隐藏的** null 检查（例如与捕获的 `id: Long` 比较的 `it.id == id`）。只有源代码中的 null 检查才有意义。见 [3.12.2](#3122--compares-values)。

<a id="3121-rule-table"></a>
### 3.12.1 规则表

| # | Kotlin 写法 | HQL | NULL 行为 |
|---|---|---|---|
| R12 | 不可能为 NULL 的列与非空值：`it.id == id`（`id: Long`） | `e0.id = :p1` | 去掉编译器添加的 null 检查 |
| R1 | 大小比较：`it.price > p`、`it.cnt!! > 1` | `e0.price > :p1`、`e0.cnt > 1` | SQL 语义 |
| R11 | 可空列与可空的捕获值：`it.cnt == n`（`n: Int?`）、`it.description == text`（`String?`）、enum `==` | `e0.cnt = :p1` | 值比较。列为 NULL 时该行不返回。捕获的 `null`：没有匹配的行（`LQL-4045`） |
| R11 | `it.cnt != c` | `e0.cnt <> :p1` | SQL 语义。列为 NULL 时该行**不**返回（Kotlin 会返回）。捕获的 `null`：没有匹配的行（`LQL-4045`） |
| R11 | 两个实体值：`it.description == it.custName` | `e0.description = e0.custName` | SQL 语义。任一侧为 NULL 时该行不返回（NULL 与 NULL 也一样） |
| R3 | `x == null`、`x != null` | `x is null`、`x is not null` | |
| R17 | `===`、`!==` | 与 `==`、`!=` 相同 | 值比较，而不是对象同一性 |
| R9 | 捕获的值 | 绑定参数 | 见 [3.12.4](#3124-captured-null-values) |

<a id="3122--compares-values"></a>
### 3.12.2 `==` 比较的是值

Kotlin 的 `==` 本来就比较值。在 lambdaQL 中，`===` 也比较**值**。
查询中没有对象同一性。两个值相同的不同 `Long` 装箱对象是相等的。

<!-- region: ManualKotlinWhereTest.kt#captured-eq -->
```kotlin
val n: Int? = 3
val q = qb.from(Order::class.java).where { it.cnt == n }
assertEquals("select e0 from Order e0 where e0.cnt = :p1", q.toHql().hql())

// a captured null matches no row: "= NULL" is never true (WARN LQL-4045)
val none: Int? = null
assertEquals(0, qb.from(Order::class.java).where { it.cnt == none }.toList().size)
```

要查找 `cnt` 为 NULL 的行，请写出 null 检查。`it.cnt == null` 变为 `e0.cnt is null`。

列不会被函数包裹，因此数据库可以使用索引（见 [10.2](10-rules-and-limits.md#102-sargable-rule-index-friendly-sql)）。

<!-- region: ManualKotlinWhereTest.kt#string-eq -->
```kotlin
val eq = qb.from(Order::class.java).where { it.description == text }
assertEquals("select e0 from Order e0 where e0.description = :p1", eq.toHql().hql())

// a NULL description matches neither = nor <> (SQL meaning)
val ne = qb.from(Order::class.java).where { it.description != text }
assertEquals("select e0 from Order e0 where e0.description <> :p1", ne.toHql().hql())
```

**不可能为 NULL 的列：`it.id == id`。** 示例实体的 `id` 是 `Long`，在 Kotlin 中是平台类型。Kotlin 把 `it.id == id`（捕获的 `id: Long`）编译为一个 null 检查加一个比较。

直接翻译这段字节 opcode 会得到 `not (e0.id is null or e0.id <> :p1)`。结果是正确的，但数据库难以很好地使用索引。
id 不可能为 NULL，因此对 id 的 `is null` 总是假。lambdaQL 去掉这个检查，写成 `e0.id = :p1`。

同样的规则也适用于基本类型属性和 `nullable = false` 的列，但只在路径**没有关联步骤**时适用。存在没有客户的订单，所以 `it.customer?.id` 可能为 NULL，这条路径的 null 检查会保留。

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
> **Kotlin 的非空类型不能作为证据。** `var code: String` 属性中也可能有来自数据库的 NULL。
> 因为 Hibernate 会不加检查地把列值写入字段。
> lambdaQL 看的是 JPA 元数据，而不是 Kotlin 类型。

<a id="3123-write-your-null-checks-yourself"></a>
### 3.12.3 自己编写 null 检查

在 Kotlin 中，`null != 3` 为 `true`。在 lambdaQL 中则不同。下面的 `it.cnt != c` **不会**返回 `cnt` 为 NULL 的行，因为没有写 null 检查。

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
> 这与执行 Kotlin 代码不同。要保留 NULL 行，请像 `it.cnt == null || it.cnt != c` 这样自己写出 null 检查。

可能出现这种差异时，lambdaQL 以 `DEBUG` 级别记录 `LQL-5009`（每个条件一次）。

对 `String?` 使用 `it.description.equals(text)` 与 `==` 相同。

**实体值的 SQL 语义**。两个实体值的比较以及可为 NULL 的 `Boolean` 比较也遵循 SQL 语义。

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

关于 `?.`、`?:` 和 `!!` 的更多内容：[9. Kotlin 说明](09-kotlin-notes.md)。

<a id="3124-captured-null-values"></a>
### 3.12.4 捕获的 null 值

| 写法 | 捕获的值为 `null` 时 |
|---|---|
| 与捕获的值进行 `==`、`!=` 比较：`it.cnt == n`、`it.description != text` | 执行：绑定 NULL 的 `= :p1` / `<> :p1`，因此**没有**匹配的行。`WARN` 级别 `LQL-4045` |
| 大小比较：`it.price!! > min!!`，以及所有 `<`、`<=`、`>`、`>=` | 执行：`e0.price > :p1` 绑定 NULL，**没有**匹配的行。`DEBUG` 级别 `LQL-4045`。`min!!` 和拆箱为其自身基本类型不会被执行 |
| 对捕获值调用方法：`text.trim()`、转换为其他基本类型的 `min.toInt()` | 查询执行时**抛出异常**（`LQL-4012`）。因为它们会先被计算 |
| 与 `in` 一起使用的集合中有 null 元素 | 查询执行时**抛出异常** |

原因：Lambda 表达式中的比较遵循 SQL 语义。在 SQL 中，与 NULL 的 `=`、`<>` 不会为真。
捕获的值是否为 null 只有在查询执行时才知道，因此 lambdaQL 在执行时记录警告。

对捕获值调用方法的表达式是在查询之前计算的值。`text.trim()`、转换为其他基本类型的 `min.toInt()` 属于这种情况，值为 `null` 时会像 Kotlin 一样抛出异常（`LQL-4012`）。
捕获值的 `!!` 和拆箱为其自身基本类型不会被执行，而是绑定装箱值。值为 `null` 时没有匹配的行，并以 `DEBUG` 级别记录 `LQL-4045`。
要查找 NULL 行，请写 `x == null`。

**用 null 守卫省略过滤。** 对同一个捕获值做了 null 检查时，如果该值为 null，这个条件会消失，不做任何过滤。

<!-- region: ManualKotlinWhereTest.kt#captured-null-guard -->
```kotlin
fun byMinPrice(min: Double?) = qb.from(Order::class.java).where { min == null || it.price > min }

val all = byMinPrice(null)
assertEquals("select e0 from Order e0", all.toHql().hql())               // no filter
val some = byMinPrice(100.0)
assertEquals("select e0 from Order e0 where e0.price > :p1", some.toHql().hql())
```

**各数据库的 SQL**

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

工作方式：

- 只使用捕获值和常量的部分，会在查询执行时在应用程序中决定。与 Kotlin 一样，从左到右并以短路方式（short-circuit）求值。
- `min == null` 时，守卫为真，所以整个条件为真。没有过滤。与 `min` 的比较不会写入 HQL（Kotlin 也不会执行这个比较）。
- `min = 100.0` 时，守卫为假，所以只剩下 `e0.price > :p1`。
- Lambda 表达式仍然只分析一次。随值变化的只有 HQL 文本。
- 这种情况下守卫的位置不影响结果。`min == null` 时，`it.price > min!! || min == null` 同样没有过滤，因为 `min!!` 和拆箱不会被执行（Kotlin 会抛出 `NullPointerException`）。
- 对捕获值调用方法的比较（`it.description == text.trim()`）不同。守卫写在后面时，`text.trim()` 会先被计算，因此 `text == null` 时抛出异常（`LQL-4012`）。

<a id="3125-converted-attributes-convert"></a>
### 3.12.5 转换属性（`@Convert`）

带有 JPA `AttributeConverter` 的属性按 Kotlin 值比较。Hibernate（7.4，以前的 6.6 也是）会转换与这种属性比较的字面量，也会转换绑定参数（已在 H2、MariaDB 和 Oracle 上确认）。

<!-- region: ManualKotlinWhereTest.kt#convert -->
```kotlin
// code is stored reversed ("abc" as "cba"): Hibernate converts the literal
val q = qb.from(Coded::class.java).where { it.code == "abc" }
assertEquals("select e0 from Coded e0 where e0.code = 'abc'", q.toHql().hql())
```

示例代码：[`ManualKotlinWhereTest.kt`](https://github.com/lambdaql/lambdaql/blob/main/query/src/test/kotlin/org/lambdaql/query/ManualKotlinWhereTest.kt)（`captured-eq`、`string-eq`、`never-null`、`null-check`、`sql-meaning`、`captured-null-guard`、`convert`）。

<a id="313-association-paths"></a>
## 3.13 关联路径

lambdaQL 不执行 `it.customer?.name`。这条路径只是指代“关联客户的 `name` 列”。
lambdaQL 用 JPA Metamodel 检查每一步。

| 路径步骤 | HQL | 示例 |
|---|---|---|
| 对一关联（`@ManyToOne`、`@OneToOne`） | 带别名的 `join` 或 `left join`（见下文） | `it.customer?.name` -> `join e0.customer j1` ... `j1.name` |
| 嵌入（`@Embedded`） | 同一张表，不需要 join。值对象整体的相等比较按列展开（见下文） | 如果 `Order` 有嵌入的 `address`：`it.address.city` -> `e0.address.city` |
| 以目标 `@Id` 结尾的路径 | 外键列，不需要 join | `it.customer?.id` -> `e0.customer.id` |
| 关联本身与 `null` 比较 | 外键列，不需要 join | `it.customer == null` -> `e0.customer is null` |
| 关联与实体比较 | 比较外键与 id，不需要 join（见下文） | `it.customer == c` -> `e0.customer = :p1` |
| 集合（`@OneToMany`、`@ManyToMany`） | **拒绝** | `it.items...` -> 请使用 `exists()` 子查询 |

**实体的比较。** 实体之间的 `==` 是 id 比较。即使实体类重写了 `equals`，SQL 中也比较 id。
`!=` 遵循 SQL 语义。

<!-- region: KotlinEntityCompareTest.kt#entity-captured -->
```kotlin
// an entity compared with a captured entity: compared by the id, with no join
val q = qb.from(Order::class.java).where { it.customer == c }
assertEquals("select e0 from Order e0 where e0.customer = :p1", q.toHql().hql())
// != follows the SQL meaning: an order without a customer is not returned
val other = qb.from(Order::class.java).where { it.customer != c }
assertEquals("select e0 from Order e0 where e0.customer <> :p1", other.toHql().hql())
```

**各数据库的 SQL**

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

参考：示例中 `customer` 列的值为 NULL 的行，用 `!=` 时不会返回。

被 join 的实体也以同样的方式比较。

<!-- region: KotlinEntityCompareTest.kt#entity-join -->
```kotlin
// the entity of a join compared with an association
val q = qb.from(Order::class.java)
    .join(Customer::class.java) { o, c -> o.customer == c }
    .where { _, c -> c.name == "Kim" }
assertEquals("select e0 from Order e0 join Customer e1 on e0.customer = e1 where e1.name = 'Kim'",
    q.toHql().hql())
```

**各数据库的 SQL**

<!-- sql: entity-join -->
```sql
-- H2, MariaDB, MySQL, PostgreSQL, Oracle (same)
select …
from orders o1_0
join customers c1_0 on o1_0.customer_id=c1_0.id
where c1_0.name='Kim'
```

- 捕获的实体为 `null` 时会绑定 NULL，因此没有匹配的行（[3.12.4](#3124-captured-null-values)）。没有客户的订单请用 `it.customer == null` 查找。
- 与尚未保存、没有 id 的实体比较时，执行查询会报错（`LQL-4048`）。

示例代码：[`KotlinEntityCompareTest.kt`](https://github.com/lambdaql/lambdaql/blob/main/query/src/test/kotlin/org/lambdaql/query/KotlinEntityCompareTest.kt)（`entity-captured`、`entity-join`）。

**值对象整体的比较。** 对嵌入的值对象（`@Embedded`）整体做相等比较时，lambdaQL 把它展开为每列一个比较。
`it.address == addr` 变为 `e0.address.city = :p1 and e0.address.zip = :p2`。

- 取反（`it.address != addr`）为 `e0.address.city <> :p1 or e0.address.zip <> :p2`。
- `it.address == null` 为 `e0.address.city is null and e0.address.zip is null`，`!= null` 为 `e0.address.city is not null or e0.address.zip is not null`。
- 每一列都遵循 SQL 语义。为 NULL 的列既不匹配 `=`，也不匹配 `<>`。例如 (Seoul, NULL) 行既不匹配相等比较，也不匹配取反（在三种数据库上实测）。
- 捕获的值对象的每个属性都在查询执行时读取并绑定。捕获的对象为 `null` 时，所有列都绑定 NULL，因此没有匹配的行，并且每列都以 `WARN` 级别记录 `LQL-4045`。
- 嵌套的值对象也会展开。
- 大小比较（`<` 等）以及与其他类型的比较仍然是 `LQL-3012` 错误。请比较字段。

<!-- region: KotlinQueryTest.kt#embedded-compare -->
```kotlin
// address is @Embedded (city, zip): == with a value object compares each column
val addr = Address("Seoul", "04524")
val same = qb.from(Order::class.java).where { it.address == addr }
assertEquals("select e0 from Order e0 where e0.address.city = :p1 and e0.address.zip = :p2", same.toHql().hql())
val none = qb.from(Order::class.java).where { it.address == null }
assertEquals("select e0 from Order e0 where e0.address.city is null and e0.address.zip is null", none.toHql().hql())
```

`it.customer?.name`、`it.customer!!.name` 以及（对于 Java 实体）`it.customer.name` 都表示**同一个列** `j1.name`。
在 `where` 中，连接类型由整个条件决定。没有客户的订单可能满足条件时为 `left join`，不可能满足时为内连接 `join`。
结果与对列表执行同一 Lambda 表达式的结果相同。`&&` 和 `||` 的短路求值也会被考虑。

对没有客户的订单，各比较按经过关联步骤的方式如下求值。

| 在 `where` 中经过关联步骤的方式 | 对没有客户的订单的比较 |
|---|---|
| `!!`，或不加标记（非空类型 `customer: Customer`、Java 实体的平台类型） | 不为真。只在有客户的订单上为真 |
| `?.` | 把客户的列视为 NULL，按 SQL 语义比较。`j1.name = 'Kim'` 不为真，`j1.name is null` 为真 |

无论哪种情况，值的比较都遵循 SQL 语义。例如 `it.customer?.name != "Kim"` 不匹配没有客户的订单。
`?.` 和 `!!`（或不加标记）可以在同一个条件中混用。

**成为内连接的情况。** 如果没有客户的订单不可能满足条件，即使用 `?.` 书写也是内连接。结果相同。

<!-- region: ManualKotlinStartTest.kt#join-path -->
```kotlin
val name = "Kim"
val q = qb.from(Order::class.java).where { it.customer?.name == name }
assertEquals("select e0 from Order e0 join e0.customer j1 where j1.name = :p1", q.toHql().hql())
```

**各数据库的 SQL**

<!-- sql: inner-join -->
```sql
-- H2, MariaDB, MySQL, PostgreSQL, Oracle (same)
select …
from orders o1_0
join customers c1_0 on c1_0.id=o1_0.customer_id
where c1_0.name=?
```

- **没有客户的订单**不在结果中。因为没有可以连接的客户行。
- lambdaQL 不会替你添加 null 检查。不需要在路径前面写 `it.customer != null &&`。

<!-- region: KotlinQueryTest.kt#safe-call-and -->
```kotlin
// no order without a customer can match: an inner join, also with ?.
val q = qb.from(Order::class.java).where { it.customer?.name == "Kim" && it.price > 100.0 }
assertEquals("select e0 from Order e0 join e0.customer j1 where j1.name = 'Kim' and e0.price > 100.0", q.toHql().hql())
```

**`?.` 与 `||`。** status 为 1 的订单即使没有客户也满足条件，因此是 `left join`。
status 为 1 且没有客户的订单也保留在结果中。这与在 Kotlin 中执行同一条件的结果相同。

<!-- region: KotlinQueryTest.kt#safe-call-or -->
```kotlin
// ?. says the customer may be missing: an order without a customer stays when the rest of the OR is true
val q = qb.from(Order::class.java).where { it.status.toInt() == 1 || it.customer?.name == "Kim" }
assertEquals("select e0 from Order e0 left join e0.customer j1 where e0.status = 1 or j1.name = 'Kim'", q.toHql().hql())
```

**各数据库的 SQL**

<!-- sql: safe-call-or -->
```sql
-- H2, MariaDB, MySQL, PostgreSQL, Oracle (same)
select …
from orders o1_0
left join customers c1_0 on c1_0.id=o1_0.customer_id
where o1_0.status=1 or c1_0.name='Kim'
```

**`?.` 与 `== null`。** `it.customer?.name == null` 与 Kotlin 一样，既查找没有客户的订单，也查找客户没有名字的订单。
用 `!!` 写的 `it.customer!!.name == null` 只在有客户的订单上为真，因此是内连接，只查找客户没有名字的订单。

<!-- region: KotlinQueryTest.kt#safe-call-null -->
```kotlin
// "no customer, or a customer without a name": a left join, as in Kotlin
val q = qb.from(Order::class.java).where { it.customer?.name == null }
assertEquals("select e0 from Order e0 left join e0.customer j1 where j1.name is null", q.toHql().hql())
```

**各数据库的 SQL**

<!-- sql: safe-call-null -->
```sql
-- H2, MariaDB, MySQL, PostgreSQL, Oracle (same)
select …
from orders o1_0
left join customers c1_0 on c1_0.id=o1_0.customer_id
where c1_0.name is null
```

**null 守卫。** `it.customer == null || ...` 中没有客户的订单满足条件，因此是 `left join`，没有客户的订单会保留。用 `?.` 写还是用 `!!` 写都一样。
`it.customer != null && ...` 中没有客户的订单不可能满足条件，因此是内连接。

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

下面第一个 SQL 由用 `!!` 写的第二种形式生成，第二个 SQL 由用 `&&` 写的第三种形式生成。

**各数据库的 SQL**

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

Hibernate 把 `e0.customer is null` 写成 `c1_0.id is null`。在内连接之后，这个条件不会为真。

**`!!` 与 `||`。** 用 `!!` 经过的比较只在有客户的订单上为真。
在 Kotlin 中，`||` 在到达 `!!` 之前就结束的行（status 1、没有客户）会保留。这一行满足条件，因此 lambdaQL 也使用 `left join` 并保留该行。

<!-- region: KotlinQueryTest.kt#not-null-assert -->
```kotlin
// !! counts only for orders with a customer; || stops before it, so the status 1 order without a customer
// stays, as in Kotlin: a left join
val q = qb.from(Order::class.java).where { it.status.toInt() == 1 || it.customer!!.name == "Kim" }
assertEquals("select e0 from Order e0 left join e0.customer j1 where e0.status = 1 or j1.name = 'Kim'", q.toHql().hql())
```

**混用 `?.` 和 `!!` 的情况。** 同一关联步骤可以在一处用 `?.` 经过，在另一处用 `!!` 或不加标记经过。每个比较都适用上表的求值。
第一个示例中，任何一侧都不可能在没有客户的订单上为真，因此是内连接。第二个示例中，`?.` 一侧在没有客户的订单上为真，因此是 `left join`。
在 `left join` 中，如果用 `!!` 或不加标记写出像 `j1.grade is null` 这样在 NULL 列上可能为真的比较（`is null`、`coalesce`），lambdaQL 只给该比较加上 `e0.customer is not null`。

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

- 路径有多个步骤时（`Item` 的 `it.order?.customer?.name`），每一步都按同样的规则决定连接类型。

要查找**没有**客户的订单，请比较关联本身。这会检查外键列，不需要 join。

<!-- region: ManualKotlinWhereTest.kt#no-customer -->
```kotlin
val q = qb.from(Order::class.java).where { it.customer == null }
assertEquals("select e0 from Order e0 where e0.customer is null", q.toHql().hql())
```

**各数据库的 SQL**

<!-- sql: no-association -->
```sql
-- H2, MariaDB, MySQL, PostgreSQL, Oracle (same)
select …
from orders o1_0
where o1_0.customer_id is null
```

补充说明：

- 同一条路径只得到一个别名。`where`、`orderBy` 和 `select` 共用这个别名。
- `it.customer?.id == 5L` 使用外键列 `e0.customer.id`。不需要 join。
- **只**在 `orderBy` 或 `select` 中使用的路径是 `left join`，因此那里不会丢失行。有 `!!` 时也一样。如果 `where` 也使用同一条路径，`orderBy` 和 `select` 会使用 `where` 的连接。
- 这一连接规则适用于查询、`count`、子查询和连接查询的 `where`。显式连接的 `on` 中的路径仍像现在一样是 `left join`。必需关联（`optional = false`）是内连接。如果前一步是 `left join`，必需关联也是 `left join`。

示例代码：[`KotlinQueryTest.kt`](https://github.com/lambdaql/lambdaql/blob/main/query/src/test/kotlin/org/lambdaql/query/KotlinQueryTest.kt)（`embedded-compare`、`safe-call-and`、`safe-call-or`、`safe-call-null`、`not-null-assert`、`safe-and-assert`）、[`ManualKotlinStartTest.kt`](https://github.com/lambdaql/lambdaql/blob/main/query/src/test/kotlin/org/lambdaql/query/ManualKotlinStartTest.kt)（`join-path`）、[`ManualKotlinWhereTest.kt`](https://github.com/lambdaql/lambdaql/blob/main/query/src/test/kotlin/org/lambdaql/query/ManualKotlinWhereTest.kt)（`null-guard`、`no-customer`）。

<a id="314-errors-that-depend-on-order-of-evaluation"></a>
## 3.14 取决于求值顺序的错误

SQL 不保证 `AND`/`OR` 从左到右求值。因此像下面这样的“守卫”在 SQL 中并不安全。
lambdaQL 不拒绝这种守卫，而是按原样写入 HQL。如果数据库先计算除法再计算 `e0.qty <> 0`，可能出现除以零错误。

<!-- region: ManualKotlinWhereTest.kt#division-guard -->
```kotlin
// lambdaQL sends the guard as written; SQL does not promise to check qty <> 0 first
val q = qb.from(Item::class.java).where { it.qty != 0 && it.price!! / it.qty > 2 }
assertEquals("select e0 from Item e0 where e0.qty <> 0 and (e0.price / e0.qty) > 2.0", q.toHql().hql())

// the same rows when qty is positive, without a division
val safe = qb.from(Item::class.java).where { it.qty > 0 && it.price!! > 2.0 * it.qty }
assertEquals("select e0 from Item e0 where e0.qty > 0 and e0.price > (2.0 * e0.qty)", safe.toHql().hql())
```

请不用除法来写条件。`qty` 为正数时，第二个查询返回与第一个查询相同的行。

示例代码：[`ManualKotlinWhereTest.kt`](https://github.com/lambdaql/lambdaql/blob/main/query/src/test/kotlin/org/lambdaql/query/ManualKotlinWhereTest.kt)（`division-guard`）。

<a id="315-what-is-rejected"></a>
## 3.15 会被拒绝的内容

分析失败时，lambdaQL 会抛出带有错误码 `[LQL-xxxx]` 和源代码行号的异常。
大多数写法在分析 Lambda 表达式时（首次使用时）被发现。有问题的捕获值（调用了方法的 `null`、NaN、含有 `null` 元素的集合）在查询执行时被发现。
见 [11. 错误与语言](../11-errors-and-languages.md)。

| 写法 | 示例 | 解决方法 |
|---|---|---|
| 局部 `val`/`var`、循环、包含多条语句的代码块 | `{ val x = 1; it.status == x }` | 写成一个表达式 |
| 一般的 `if (c) x else y` | | 使用 [3.10](#310-and-or-not) 中允许的写法 |
| 中缀 `and`、`or`、`xor` | `it.isActive and (it.price > 100.0)` | 使用 `&&`、`\|\|` |
| Lambda 表达式中的 Lambda 表达式 | `ids.any { id -> id == it.id }` | 使用 `in`（[3.9](#39-collections-in)）或子查询 |
| 没有同等含义 SQL 函数的字符串函数和其他标准库函数（`LQL-3008`）。支持的函数见 [3.7.1](#371-string-functions) | `it.description!!.padStart(5)`、`split(",")` | 直接比较 |
| 编译为 `switch` 的 `when`（`LQL-2010`） | `when (it.status.toInt()) { 1, 2 -> true; else -> false }` | 用 `\|\|` 连接的比较（[3.11.1](#3111-when)） |
| 自己写的非 inline 扩展函数 | `it.isOpen()` | 改为 `inline fun`，或直接写出条件 |
| 实体上的其他方法 | `it.calcSomething()` | 只使用属性 |
| 实体集合路径 | `it.items.size > 0` | `exists()` 子查询 |
| 值对象的大小比较、与其他类型的比较（`LQL-3012`） | `it.address > a`（`Address` 为 `Comparable` 时） | 比较字段。支持 `==`、`!=` |
| 捕获的 `NaN` / `Infinity` 值 | `it.price!! > Double.NaN` | 不要发送 NaN |
| `isNaN()` | `it.price!!.isNaN()` | – |
| 写入捕获的变量 | `{ n++; it.isActive }` | 在 Lambda 表达式外部计算 |
| 匿名对象、函数类型的值 | 用 `val f: (Order) -> Boolean` 调用 `where(f)` | 传入 Lambda 表达式字面量 |

异常类型（都继承自 `LambdaQLException`）：

| 异常 | 何时抛出 |
|---|---|
| `LambdaAnalysisException` | 无法读取 Lambda 表达式时（不是可序列化的 Lambda 表达式、被编译为类等） |
| `UnsupportedLambdaShapeException` | 不支持的写法（循环、有主体的 `when` 的 `switch` 等） |
| `TranslationException` | 无法翻译其含义时（未知函数、集合路径等） |

所有 Kotlin 限制：[9. Kotlin 说明](09-kotlin-notes.md#914-kotlin-limits-kc1-to-kc21)。所有规则：[10. 规则与限制](10-rules-and-limits.md)。

---

[Kotlin 路线](README.md) | 上一章：[2. 入门](02-getting-started.md) | 下一章：[4. 排序与分页](04-order-paging.md) | [本页的 Java 版本](../java/03-where.md)
