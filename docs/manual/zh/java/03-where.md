<a id="3-conditions-where-java"></a>
# 3. 条件（`where`）（Java）

[Java 路线](README.md) | [手册首页](../README.md) | 上一章：[2. 入门](02-getting-started.md) | 下一章：[4. 排序与分页](04-order-paging.md) | [本页的 Kotlin 版本](../kotlin/03-where.md)

公共页面：[1. 概述](../01-overview.md) · [11. 错误与语言](../11-errors-and-languages.md)

---

<a id="31-the-idea-in-one-sentence"></a>
## 3.1 概述

**lambdaQL 的 Lambda 表达式是查询表达式，不是代码。** lambdaQL 不调用条件 Lambda 表达式，而是分析其字节 opcode。
只有仅由捕获值组成的表达式才会先在 Java 中计算（参阅 [3.4.2](#342-captured-values)）。
因此，处理实体的部分不适用 Java 的执行规则（对象同一性、装箱缓存）。
lambdaQL 使用自己的规则。本章说明这些规则。

lambdaQL 无法把 Lambda 表达式分析为查询时，会抛出带代码的异常（参阅 [3.15](#315-what-is-rejected)）。

<a id="32-example-entities"></a>
## 3.2 示例实体

示例使用示例实体 `Order`、`Customer`、`Item`。属性列表见 [2. 入门中的示例实体](02-getting-started.md#example-entities)。

本章常用的属性如下。

- `Order.price`（`double`）和 `Order.status`（`short`）是基本类型，不能为 NULL。
- `Order.cnt`（`Integer`）、`Order.total`（`Double`）、`Order.description`（`String`）可以为 NULL。
- `Order.customer` 是指向 `Customer` 的 `@ManyToOne` 关联，`Order.kind` 是 enum `Order.Kind`（`NORMAL`、`RUSH`）。

<a id="33-basic-form"></a>
## 3.3 基本形式

<!-- region: SelectQueryTest.java#to-list -->
```java
QueryBuilder qb = new QueryBuilder(emf);
List<Order> orders = qb.from(Order.class)
        .where(o -> o.getStatus() == 1 && o.getPrice() > 100)
        .toList();
```

**各数据库的 SQL**

<!-- sql: to-hql -->
```sql
-- H2, MariaDB, MySQL, PostgreSQL, Oracle (same)
select …
from orders o1_0
where o1_0.status=1 and o1_0.price>100.0
```

本章的示例在 H2、MariaDB、MySQL、PostgreSQL、Oracle 上返回的行，与在 Java 中应用相同过滤的结果一致。

`toHql()` 不执行查询，而是返回 HQL 和参数。`assertEquals` 中的字符串就是 lambdaQL 生成的 HQL。
<!-- region: SelectQueryTest.java#to-hql -->
```java
RenderedQuery q = qb.from(Order.class)
        .where(o -> o.getStatus() == 1 && o.getPrice() > 100)
        .toHql();
// constants written in the lambda are literals
assertEquals("select e0 from Order e0 where e0.status = 1 and e0.price > 100.0", q.hql());
assertEquals(Map.of(), q.parameters());

double minPrice = 100;
RenderedQuery q2 = qb.from(Order.class)
        .where(o -> o.getStatus() == 1 && o.getPrice() > minPrice)
        .toHql();
// captured values are bind parameters
assertEquals("select e0 from Order e0 where e0.status = 1 and e0.price > :p1", q2.hql());
assertEquals(Map.of("p1", 100.0), q2.parameters());
```

**各数据库的 SQL**

<!-- sql: to-hql -->
```sql
-- H2, MariaDB, MySQL, PostgreSQL, Oracle (same)
select …
from orders o1_0
where o1_0.status=1 and o1_0.price>100.0
```

<!-- sql: to-hql#2 -->
```sql
-- H2, MariaDB, MySQL, PostgreSQL, Oracle (same)
select …
from orders o1_0
where o1_0.status=1 and o1_0.price>?
```

`where()` 可以多次调用。条件用 `AND` 连接。
<!-- region: SelectQueryTest.java#where-many -->
```java
RenderedQuery q = qb.from(Order.class)
        .where(o -> o.getStatus() == 1 || o.getStatus() == 3)
        .where(o -> o.isActive())
        .toHql();
assertEquals("select e0 from Order e0 where (e0.status = 1 or e0.status = 3) and e0.active = true", q.hql());
```

**各数据库的 SQL**

<!-- sql: where-many -->
```sql
-- H2, MariaDB, MySQL, PostgreSQL, Oracle (same)
select …
from orders o1_0
where (o1_0.status=1 or o1_0.status=3) and o1_0.active=true
```

`where` 中不能使用方法引用。`where(Order::isActive)` 会以 `LQL-1009` 被拒绝，请写成 `where(o -> o.isActive())`（参阅 [9.9](09-java-notes.md#99-method-references)）。

示例代码：[`SelectQueryTest.java`](https://github.com/lambdaql/lambdaql/blob/main/query/src/test/java/org/lambdaql/query/SelectQueryTest.java)（`to-list`、`to-hql`、`where-many`）。

<a id="34-literals-and-captured-values"></a>
## 3.4 字面量与捕获值

Lambda 表达式中的值根据其来源以不同方式进入 HQL。
直接写在 Lambda 表达式中的常量成为**字面量**，Lambda 表达式外部的值以及不使用实体值计算出的值成为**绑定参数**。

| 值 | 在 HQL 中 | 示例 |
|---|---|---|
| 直接写在 Lambda 表达式中的常量：数字（包括小数）、字符串、`true`/`false`、`null`、enum 常量、编译期 `static final` 常量 | **字面量** | `o.getPrice() > 100` → `e0.price > 100.0` |
| 捕获值：局部变量、字段、方法参数 | **绑定参数** | `o.getPrice() > minPrice` → `e0.price > :p1` |
| 计算出的值（不使用实体值的表达式）：`new BigDecimal("1.5")`、`form.text().trim()`、`LocalDateTime.of(...)` | **绑定参数** | `:p1` |

<a id="341-literals"></a>
### 3.4.1 字面量

<!-- region: ManualJavaWhereTest.java#literal -->
```java
// constants written in the lambda: literals in the HQL, no parameter
SelectQuery<Order> q = qb.from(Order.class).where(o -> o.getStatus() == 1 && o.getDescription().equals("O'Brien"));
assertEquals("select e0 from Order e0 where e0.status = 1 and e0.description = 'O''Brien'", q.toHql().hql());
assertEquals(Map.of(), q.toHql().parameters());
```

- 常量每次调用都相同。因此 SQL 语句不变，数据库在制定查询计划时可以看到值。
- 字符串中的单引号会被转义（`'O''Brien'`）。该字符串不是用户输入，而是编译进类中的常量，因此没有 SQL 注入风险。
- 编译期常量（`static final int MAX = 5;`）也是字面量。这是因为 javac 把值复制到 Lambda 表达式中。
- enum 常量使用完整类名（`e0.kind = org.lambdaql.query.Order$Kind.RUSH`）。SQL 中写入与映射对应的存储值（`@Enumerated(STRING)` 时为 `'RUSH'`）。

示例代码：[`ManualJavaWhereTest.java`](https://github.com/lambdaql/lambdaql/blob/main/query/src/test/java/org/lambdaql/query/ManualJavaWhereTest.java)（`literal`）。

<a id="342-captured-values"></a>
### 3.4.2 捕获值

<!-- region: ManualJavaWhereTest.java#captured -->
```java
// values from outside the lambda: bind parameters, read again on every run
short status = 1;
String name = "O'Brien";
SelectQuery<Order> q = qb.from(Order.class).where(o -> o.getStatus() == status && o.getDescription().equals(name));
assertEquals("select e0 from Order e0 where e0.status = :p1 and e0.description = :p2", q.toHql().hql());
assertEquals(Map.of("p1", (short) 1, "p2", "O'Brien"), q.toHql().parameters());
```

- Lambda 表达式外部的值可能来自用户，因此不直接写入 SQL，而是作为绑定参数发送。每次调用只有值变化，SQL 语句保持不变。
- Lambda 表达式只分析一次，结果会被缓存。每次执行查询时都重新读取捕获值。
- 与整数列比较的小数捕获值，会朝不改变结果的方向向上或向下取整后绑定（参阅 [3.6](#36-numbers) 的"整数列与小数值"）。

除局部变量外，还可以使用字段、捕获对象的方法以及由捕获值计算的表达式。

<!-- region: ManualJavaWhereTest.java#captured-forms -->
```java
LocalDateTime since = LocalDateTime.of(2026, 1, 1, 0, 0);
Filter filter = new Filter(60.0);
Form form = new Form(" a ");
SelectQuery<Order> query = qb.from(Order.class)
        .where(o -> o.getUpdateAt().compareTo(since) > 0)            // a local variable
        .where(o -> o.getStatus() == this.defaultStatus)             // a field of this
        .where(o -> o.getPrice() > filter.minPrice())                // a method of a captured object
        .where(o -> o.getDescription().equals(form.text().trim()));  // computed in Java
assertEquals("select e0 from Order e0 where e0.updateAt > :p1 and e0.status = :p2"
        + " and e0.price > :p3 and e0.description = :p4", query.toHql().hql());
```

- 不使用实体的部分在每次执行查询时于 Java 中计算，其结果成为绑定参数。
- 只有实体部分成为 SQL。`form.text().trim()` 在 Java 中计算，对实体值的 `o.getDescription().trim()` 变成 SQL `trim(e0.description)`（[3.7.1](#371-string-functions)）。
- Java 中捕获的局部变量必须是事实上的 final。如果值会变化，请在 Lambda 表达式之前计算到新变量中。
- 使用字段的 Lambda 表达式会捕获 `this`。请参阅 [9.8](09-java-notes.md#98-lambdas-in-instance-methods-capture-this)。
- 捕获值为 `null` 时的行为见 [3.12.4](#3124-captured-null-values)。

示例代码：[`ManualJavaWhereTest.java`](https://github.com/lambdaql/lambdaql/blob/main/query/src/test/java/org/lambdaql/query/ManualJavaWhereTest.java)（`captured`、`captured-forms`）。

<a id="35-comparisons"></a>
## 3.5 比较运算

| Java | HQL | 说明 |
|---|---|---|
| `o.getStatus() == 1` | `e0.status = 1` | |
| `o.getStatus() != 1` | `e0.status <> 1` | |
| `o.getPrice() > p` | `e0.price > :p1` | `<`、`<=`、`>=` 同理 |
| `o.getUpdateAt().compareTo(since) > 0` | `e0.updateAt > :p1` | 日期和时间也用 `compareTo` 比较 |
| `o.getUpdateAt().isAfter(since)` | `e0.updateAt > :p1` | `isBefore` 生成 `<`，`isEqual` 生成 `=` |
| `between(o.getUpdateAt(), from, to)` | `:p1 <= e0.updateAt and e0.updateAt <= :p2` | `org.lambdaql.Cond.between`。包含两端（与 SQL `between` 相同） |
| `o.getDescription().compareTo("m") < 0` | `e0.description < 'm'` | `compareTo(..) op 0` 变成 `op` |

<!-- region: TimeCompareTest.java#is-after -->
```java
SelectQuery<Order> after = qb.from(Order.class).where(o -> o.getUpdateAt().isAfter(since));
assertEquals("select e0 from Order e0 where e0.updateAt > :p1", after.toHql().hql());

SelectQuery<Order> before = qb.from(Order.class).where(o -> o.getUpdateAt().isBefore(since));
assertEquals("select e0 from Order e0 where e0.updateAt < :p1", before.toHql().hql());

SelectQuery<Order> same = qb.from(Order.class).where(o -> o.getUpdateAt().isEqual(since));
assertEquals("select e0 from Order e0 where e0.updateAt = :p1", same.toHql().hql());
```

`isAfter`、`isBefore`、`isEqual` 可用于 `java.time` 的日期和时间类型（`LocalDate`、`LocalDateTime`、`OffsetDateTime`、`Instant` 等）的比较。

**范围。** `Cond.between(x, from, to)` 是包含两端的范围。除日期和时间外，也可用于数字、字符串等 `Comparable` 值。

<!-- region: TimeCompareTest.java#between -->
```java
// Cond.between(x, from, to): both ends included, like SQL between
SelectQuery<Order> q = qb.from(Order.class).where(o -> between(o.getUpdateAt(), from, to));
assertEquals("select e0 from Order e0 where :p1 <= e0.updateAt and e0.updateAt <= :p2", q.toHql().hql());
```

时间范围建议使用不含终点的形式（`!o.getUpdateAt().isBefore(from) && o.getUpdateAt().isBefore(to)`）。用 `between` 选取一天或一个月时，终点时刻的小数秒部分可能被漏掉。

与数字的比较（像 `== 1` 或 `> 100.0` 这样一侧是基本类型）遵循 **SQL 语义**。

注：示例中 `updateAt`、`description` 列的值为 NULL 的行不会返回。

示例代码：[`TimeCompareTest.java`](https://github.com/lambdaql/lambdaql/blob/main/query/src/test/java/org/lambdaql/query/TimeCompareTest.java)（`is-after`、`between`）。

<a id="351-date-functions"></a>
### 3.5.1 日期和时间函数

对实体的 `LocalDate`、`LocalDateTime` 值调用的方法会变成 HQL 标准函数。
可以在 `where`、`select`、`groupBy`、`orderBy`、`set` 中使用。

<!-- region: DateFunctionTest.java#date-where -->
```java
SelectQuery<Order> q = qb.from(Order.class).where(o -> o.getUpdateAt().getYear() == 2026 && o.getUpdateAt().getMonthValue() >= 2);
assertEquals("select e0 from Order e0 where year(e0.updateAt) = 2026 and month(e0.updateAt) >= 2", q.toHql().hql());
```

| Java | HQL |
|---|---|
| `getYear()` | `year(x)` |
| `getMonthValue()` | `month(x)` |
| `getDayOfMonth()` | `day(x)` |
| `getHour()`, `getMinute()` | `hour(x)`, `minute(x)` |
| `getSecond()` | `cast(floor(second(x)) as Integer)` |
| `toLocalDate()` | `cast(trunc(x, day) as LocalDate)` |
| `plusDays(n)` | `timestampadd(day, n, x)` |
| `minusDays(n)` | `timestampadd(day, -n, x)` |

`plus` 和 `minus` 支持 `Weeks`、`Days`、`Hours`、`Minutes`、`Seconds`。
`Months` 和 `Years` 只在 `LocalDate` 上支持。`LocalDateTime` 请写成 `toLocalDate().plusMonths(n)`。

按月聚合时，在 `groupBy` 键和 `select` 中写相同的值。

<!-- region: DateFunctionTest.java#date-group -->
```java
ValueQuery<Month> q = qb.from(Order.class)
        .where(o -> o.getUpdateAt() != null)
        .groupBy(o -> List.of(o.getUpdateAt().getYear(), o.getUpdateAt().getMonthValue()))
        .select(o -> new Month(o.getUpdateAt().getYear(), o.getUpdateAt().getMonthValue(), Agg.count()));
assertEquals("select year(e0.updateAt), month(e0.updateAt), count(*) from Order e0 where e0.updateAt is not null"
        + " group by year(e0.updateAt), month(e0.updateAt)", q.toHql().hql());
```

<!-- region: DateFunctionTest.java#to-local-date -->
```java
SelectQuery<Order> q = qb.from(Order.class).where(o -> o.getUpdateAt().toLocalDate().equals(day));
assertEquals("select e0 from Order e0 where cast(trunc(e0.updateAt, day) as LocalDate) = :p1", q.toHql().hql());
```

<!-- region: DateFunctionTest.java#plus-days -->
```java
// orders whose 30 days are over
SelectQuery<Order> q = qb.from(Order.class).where(o -> o.getUpdateAt().plusDays(30).isBefore(now));
assertEquals("select e0 from Order e0 where timestampadd(day, 30, e0.updateAt) < :p1", q.toHql().hql());
```

- `x` 为 NULL 时，Java 中会抛出 `NullPointerException`，而 SQL 函数的结果是 NULL。该行不满足条件。
- `OffsetDateTime`、`ZonedDateTime`、`Instant` 的结果随时区而不同，因此不支持（`LQL-3008`）。
- 不支持 `LocalDateTime` 的 `plusMonths` 和 `plusYears`（包括 `minus`）（`LQL-3008`）。原因是 Hibernate 为 Oracle 生成的 SQL 会把时刻变成 `00:00`（实测）。比较时请在值一侧计算月份。
- 不支持 `toLocalTime()`、`getDayOfWeek()`、`getDayOfYear()`、`getNano()`（`LQL-3008`）。

**索引。**在 `where` 中对列应用日期函数时，该列的普通索引无法使用。
lambdaQL 以 `WARN` 级别记录 `LQL-5001`，在 `SargableMode.STRICT` 下分析失败（`LQL-3066`）。
按年或月筛选行时建议使用范围条件（`!o.getUpdateAt().isBefore(from) && o.getUpdateAt().isBefore(to)`），做日期加法时建议在值一侧计算（`o.getUpdateAt().isBefore(now.minusDays(30))`）。

示例代码：[`DateFunctionTest.java`](https://github.com/lambdaql/lambdaql/blob/main/query/src/test/java/org/lambdaql/query/DateFunctionTest.java)（`date-where`、`date-group`、`to-local-date`、`plus-days`）。

<a id="36-numbers"></a>
## 3.6 数字

可以使用 `+`、`-`、`*`、`/` 的简单算术。
请避免包含列的整数 `/`。它在 SQL 中计算，因此各数据库结果不同（MariaDB 中 `5/2 = 2.5`）。
捕获值之间的计算（下面的 `n / 2.0`）在查询前于 Java 中完成，因此没有这种差异。

下面示例中的 `cnt` 是 `Order` 的整数列（`Integer cnt`）。

**对列的算术运算与索引**。像 `o.getCnt() * 2 > n` 这样对列做算术运算时，无法使用索引。lambdaQL 以 `WARN` 级别记录 `LQL-5012`，在 `SargableMode.STRICT` 下分析失败（`LQL-3066`）。
移到值一侧时，请像 `o.getCnt() > n / 2.0` 这样用小数相除。整数除法 `n / 2` 会舍去小数部分，因此在 `>=`、`=`、`<` 和负数 `n` 时会得到不同的行。如果乘的是负数，请反转比较方向。详情请参阅 [10.2](10-rules-and-limits.md#db-functions-on-a-column)。

**整数列与小数值**。把整数列与小数值比较时，lambdaQL 按写出的值进行比较。不做四舍五入，也不排除该值。

<!-- region: SqlMeaningTest.java#whole-number -->
```java
// cnt is an integer column: the rows are the same as the database gives for 2.5
RenderedQuery literal = qb.from(Order.class).where(o -> o.getCnt() >= 2.5).toHql();
assertEquals("select e0 from Order e0 where e0.cnt >= 2.5", literal.hql());

double half = 2.5;
RenderedQuery captured = qb.from(Order.class).where(o -> o.getCnt() >= half).toHql();
assertEquals("select e0 from Order e0 where e0.cnt >= :p1", captured.hql());
assertEquals(Map.of("p1", 3), captured.parameters());          // cnt >= 2.5 is cnt >= 3
```

- Lambda 表达式中写的常量保持为字面量（`e0.cnt >= 2.5`）。
- 捕获值作为绑定参数发送，并朝不改变结果的方向取整：`>=` 和 `<` 向上取整，`>` 和 `<=` 向下取整。`cnt >= 2.5` 变为 `cnt >= :p1`（值为 3）。
- 将整数计算式或聚合（`o.getCnt() * 2`、`Agg.count()`）与捕获的小数值比较时，计算式会转换为 `Double`（`cast((e0.cnt * 2) as Double) > :p1`）。值改变时 HQL 不变。
- `=` 没有匹配的行（`1=0`），`<>` 匹配所有有值的行（`cnt is not null`）。超出列类型范围的值（`1e20`）也会变成结果已确定的条件。
- IN 列表中不是整数的元素不可能匹配，因此会被去掉。
- 结果行与数据库直接与该值比较的结果相同。值变化时 SQL 语句不变，因此可以继续使用查询计划缓存。

**浮点数：** 对于 `float`/`double` 列，lambdaQL 不保证与 Java 逐位相同的结果。
捕获的 `NaN` 或 `Infinity` 值会在执行查询时被拒绝。

示例代码：[`SqlMeaningTest.java`](https://github.com/lambdaql/lambdaql/blob/main/query/src/test/java/org/lambdaql/query/SqlMeaningTest.java)（`whole-number`）。

<a id="361-bigdecimal"></a>
### 3.6.1 `BigDecimal` 计算

`BigDecimal` 的计算方法会变成 SQL 运算符。

<!-- region: BigDecimalTest.java#decimal-where -->
```java
BigDecimal fee = new BigDecimal("0.5"), limit = new BigDecimal("20.5");
// BigDecimal methods become SQL operators; compareTo is the comparison. The cast keeps all decimals of fee
SelectQuery<Ledger> q = qb.from(Ledger.class).where(l -> l.getAmount().add(fee).compareTo(limit) >= 0);
assertEquals("select e0 from Ledger e0 where (e0.amount + cast(:p1 as BigDecimal(38,10))) >= :p2", q.toHql().hql());
```

| Java | HQL |
|---|---|
| `a.add(b)`, `a.subtract(b)`, `a.multiply(b)` | `a + b`, `a - b`, `a * b` |
| `a.negate()` | `-a` |
| `BigDecimal.valueOf(n)`（`int`, `long`） | `cast(n as BigDecimal)`。另一侧是小数时为 `n` |
| `a.doubleValue()` | `cast(a as Double)` |

金额与数量的乘积可以用在 `select`、`orderBy`、聚合和 `set` 中。

<!-- region: BigDecimalTest.java#decimal-select -->
```java
// a whole-number column becomes a BigDecimal with BigDecimal.valueOf
ValueQuery<Line> q = qb.from(Ledger.class)
        .orderBy(l -> desc(l.getAmount().multiply(BigDecimal.valueOf(l.getCnt()))))
        .select(l -> new Line(l.getId(), l.getAmount().multiply(BigDecimal.valueOf(l.getCnt()))));
assertEquals("select e0.id, (e0.amount * e0.cnt) from Ledger e0 order by (e0.amount * e0.cnt) desc nulls last", q.toHql().hql());
```

<!-- region: BigDecimalTest.java#decimal-sum -->
```java
ValueQuery<Money> sum = qb.from(Ledger.class)
        .select(l -> new Money(Agg.sum(l.getAmount().multiply(BigDecimal.valueOf(l.getCnt())))));
assertEquals("select sum((e0.amount * e0.cnt)) from Ledger e0", sum.toHql().hql());
```

<!-- region: BigDecimalTest.java#decimal-update -->
```java
BigDecimal rate = new BigDecimal("1.1");
ExecutableUpdate<Ledger> u = qb.update(Ledger.class)
        .set(l -> l.setAmount(l.getAmount().multiply(rate)))
        .where(l -> l.getCnt() >= 2);
assertEquals("update Ledger e0 set e0.amount = (e0.amount * cast(:p1 as BigDecimal(38,10))) where e0.cnt >= 2", u.toHql().hql());
```

- 参与计算的捕获值写成 `cast(:p1 as BigDecimal(38,10))`。不写类型时，数据库可能把该值缩减为旁边列的小数位数。例如 `numeric(12,2)` 列旁的 `1.001` 变成 `1.00`。
- 小数位超过 10 或整数位超过 28 的捕获值按原值写成字面量。此时 SQL 语句随值而不同。
- 结果的小数位数（scale）由数据库决定。比较结果时请使用 `compareTo`。
- 不支持 `divide`、`setScale`、`intValue()`、`BigDecimal.valueOf(double)`（`LQL-3008`）。`divide` 的结果位数和舍入规则因数据库而异。

示例代码：[`BigDecimalTest.java`](https://github.com/lambdaql/lambdaql/blob/main/query/src/test/java/org/lambdaql/query/BigDecimalTest.java)（`decimal-where`、`decimal-select`、`decimal-sum`、`decimal-update`）。

<a id="37-strings"></a>
## 3.7 字符串

- 字符串上的 `equals`、`Objects.equals`、`==` 使用**数据库排序规则（collation）**。
  - MariaDB 的 `_ci` 排序规则忽略大小写和末尾空格。
  - Oracle 把 `''`（空字符串）存为 NULL。因此在 Oracle 上 `"".equals(o.getDescription())` 的行为与 Java 不同。
- 两个字符串上的 `==` 是值比较，不是同一性比较。请参阅 [9.4](09-java-notes.md#94-strings)。
- Lambda 表达式中的字符串常量写成字面量。单引号会被转义（`''`）。

<!-- region: SelectQueryTest.java#string-literal -->
```java
RenderedQuery q = qb.from(Order.class).where(o -> o.getDescription().equals("O'Brien")).toHql();
assertEquals("select e0 from Order e0 where e0.description = 'O''Brien'", q.hql());
```

**各数据库的 SQL**

<!-- sql: string-literal -->
```sql
-- H2, MariaDB, MySQL, PostgreSQL, Oracle (same)
select …
from orders o1_0
where o1_0.description='O''Brien'
```

**`startsWith`、`endsWith`、`contains`** 变成 `like`。检索词中的 `%` 和 `_` 不是通配符，而是按字面查找。

<!-- region: LikeTest.java#like -->
```java
// % and _ in the text are not wildcards: only "50%_off sale" matches, not "50x off"
SelectQuery<Order> q = qb.from(Order.class).where(o -> o.getDescription().startsWith(p));
assertEquals("select e0 from Order e0 where e0.description like :p1 escape '!'", q.toHql().hql());
assertEquals("50!%!_%", q.toHql().parameters().get("p1"));
// a constant is written in the HQL
SelectQuery<Order> ends = qb.from(Order.class).where(o -> o.getDescription().endsWith("all"));
assertEquals("select e0 from Order e0 where e0.description like '%all' escape '!'", ends.toHql().hql());
```

- 常量直接写入 HQL，捕获值成为绑定参数。
- `endsWith` 和 `contains` 的模式以 `%` 开头，因此无法使用列的普通索引。
- MariaDB 和 MySQL 在默认排序规则下 `like` 不区分大小写。因此结果可能与 Java 的 `startsWith` 不同。
- 用作检索词的捕获值为 `null` 时报错（`LQL-4047`）。
- `trim()`、`toLowerCase()`、字符串 `+` 等方法变成 SQL 函数（[3.7.1](#371-string-functions)）。
- 没有同等含义 SQL 函数的方法（`strip()` 等）会被拒绝（`LQL-3008`）。

<!-- region: ManualJavaWhereTest.java#rejected-forms -->
```java
// a String method that has no SQL function of the same meaning
assertEquals("LQL-3008", assertThrows(LambdaQLException.class,
        () -> qb.from(Order.class).where(o -> o.getDescription().strip().equals("a"))).code());
// operators without short-circuit
assertEquals("LQL-2013", assertThrows(LambdaQLException.class,
        () -> qb.from(Order.class).where(o -> o.isActive() & o.getStatus() == 1)).code());
```

示例代码：[`SelectQueryTest.java`](https://github.com/lambdaql/lambdaql/blob/main/query/src/test/java/org/lambdaql/query/SelectQueryTest.java)（`string-literal`）、[`ManualJavaWhereTest.java`](https://github.com/lambdaql/lambdaql/blob/main/query/src/test/java/org/lambdaql/query/ManualJavaWhereTest.java)（`rejected-forms`）、[`LikeTest.java`](https://github.com/lambdaql/lambdaql/blob/main/query/src/test/java/org/lambdaql/query/LikeTest.java)（`like`）。

<a id="371-string-functions"></a>
### 3.7.1 字符串函数

对实体值调用的字符串方法变成 HQL 标准函数。

<!-- region: StringFunctionTest.java#lower -->
```java
SelectQuery<Order> q = qb.from(Order.class).where(o -> o.getDescription().toLowerCase().equals("park"));
assertEquals("select e0 from Order e0 where lower(e0.description) = 'park'", q.toHql().hql());
```

| Java | HQL |
|---|---|
| `toLowerCase()`、`toUpperCase()` | `lower(x)`、`upper(x)` |
| `trim()` | `trim(x)` |
| `length()` | `length(x)` |
| `isEmpty()` | `length(x) = 0` |
| `isBlank()` | `length(trim(x)) = 0` |
| `equalsIgnoreCase(s)` | `lower(x) = lower(s)` |
| `substring(a)`、`substring(a, b)` | `substring(x, a + 1)`、`substring(x, a + 1, b - a)` |
| `indexOf(s)` | `locate(s, x) - 1` |
| `replace(a, b)` | `replace(x, a, b)` |
| `+`、`concat(s)` | `concat(...)` |

<!-- region: StringFunctionTest.java#trim-length -->
```java
SelectQuery<Order> trimmed = qb.from(Order.class).where(o -> o.getDescription().trim().equals("Kim"));
assertEquals("select e0 from Order e0 where trim(e0.description) = 'Kim'", trimmed.toHql().hql());

SelectQuery<Order> longer = qb.from(Order.class).where(o -> o.getDescription().length() > 3);
assertEquals("select e0 from Order e0 where length(e0.description) > 3", longer.toHql().hql());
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

<!-- region: StringFunctionTest.java#empty-blank -->
```java
SelectQuery<Order> empty = qb.from(Order.class).where(o -> o.getDescription().isEmpty());
assertEquals("select e0 from Order e0 where length(e0.description) = 0", empty.toHql().hql());

SelectQuery<Order> blank = qb.from(Order.class).where(o -> o.getDescription().isBlank());
assertEquals("select e0 from Order e0 where length(trim(e0.description)) = 0", blank.toHql().hql());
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

<!-- region: StringFunctionTest.java#ignore-case -->
```java
String name = "Park";
SelectQuery<Order> q = qb.from(Order.class).where(o -> o.getDescription().equalsIgnoreCase(name));
assertEquals("select e0 from Order e0 where lower(e0.description) = lower(:p1)", q.toHql().hql());
```

Java 从 0 开始计算位置，SQL 从 1 开始。lambdaQL 会把位置平移 1。

<!-- region: StringFunctionTest.java#substring -->
```java
// Java counts from 0, SQL from 1: substring(0, 3) is the first three characters
SelectQuery<Order> q = qb.from(Order.class).where(o -> o.getDescription().substring(0, 3).equals("lee"));
assertEquals("select e0 from Order e0 where substring(e0.description, 1, 3) = 'lee'", q.toHql().hql());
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

<!-- region: StringFunctionTest.java#index-of -->
```java
// Java gives -1 when not found and SQL locate gives 0, so 1 is taken away
SelectQuery<Order> q = qb.from(Order.class).where(o -> o.getDescription().indexOf("-") == 3);
assertEquals("select e0 from Order e0 where (locate('-', e0.description) - 1) = 3", q.toHql().hql());
```

**各数据库的 SQL**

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

<!-- region: StringFunctionTest.java#replace -->
```java
SelectQuery<Order> q = qb.from(Order.class).where(o -> o.getDescription().replace("-", "_").equals("lee_01"));
assertEquals("select e0 from Order e0 where replace(e0.description, '-', '_') = 'lee_01'", q.toHql().hql());
```

字符串 `+` 变成 `concat(...)`。非字符串的值用 `str(x)` 转换。

<!-- region: StringFunctionTest.java#concat -->
```java
String prefix = "A-";
SelectQuery<Order> q = qb.from(Order.class).where(o -> (prefix + o.getDescription() + "!").equals("A-PARK!"));
assertEquals("select e0 from Order e0 where concat(:p1, e0.description, '!') = 'A-PARK!'", q.toHql().hql());

// a number is converted with str()
ValueQuery<String> labels = qb.from(Order.class).where(o -> o.getStatus() == 2).select(o -> o.getDescription() + "#" + o.getStatus());
assertEquals("select concat(e0.description, '#', str(e0.status)) from Order e0 where e0.status = 2", labels.toHql().hql());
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

只拼接捕获值时，在 Java 中构造字符串后绑定。

<!-- region: StringFunctionTest.java#concat-captured -->
```java
// only captured values: the text is made in Java and bound
String code = "01";
SelectQuery<Order> q = qb.from(Order.class).where(o -> o.getDescription().equals("lee-" + code));
assertEquals("select e0 from Order e0 where e0.description = :p1", q.toHql().hql());
```

字符串函数也可以用在 `select`、排序键和 `set` 值中。

<!-- region: StringFunctionTest.java#select-sort-set -->
```java
ValueQuery<String> upper = qb.from(Order.class).where(o -> o.getStatus() == 2).select(o -> o.getDescription().toUpperCase());
assertEquals("select upper(e0.description) from Order e0 where e0.status = 2", upper.toHql().hql());

OrderedSelectQuery<Order> sorted = qb.from(Order.class).orderBy(o -> asc(o.getDescription().length()).asc(o.getId()));
assertEquals("select e0 from Order e0 order by length(e0.description) asc nulls first, e0.id asc", sorted.toHql().hql());

ExecutableUpdate<Order> trim = qb.update(Order.class).set(o -> o.setDescription(o.getDescription().trim())).all();
assertEquals("update Order e0 set e0.description = trim(e0.description)", trim.toHql().hql());
```

结果与 Java 不同的情况：

- 文本为 NULL 时，Java 抛出 `NullPointerException`，而 SQL 函数返回 NULL。该行不满足条件。
- 用 `+` 拼接 NULL 时，Java 得到 `"null"`，SQL 得到 NULL。Oracle 把 NULL 当作空字符串拼接。
- `substring` 的范围超过文本长度时，Java 抛出异常，而 SQL 只返回现有的部分。
- Java 的 `trim()` 删除代码 32 及以下的所有字符，而 SQL `trim` 只删除空格。
- 长度在 Java 中按 UTF-16 单元计算，在数据库中按字符数计算（MySQL、MariaDB、PostgreSQL 以 `character_length` 执行，Oracle 以 `length` 执行）。对表情符号等增补字符，值可能不同。
- `toLowerCase(Locale)` 的 `Locale` 不起作用。大小写转换和比较遵循数据库的规则和排序规则。
- Oracle 把 `''` 存为 NULL，因此在 Oracle 中没有满足 `isEmpty()` 和 `isBlank()` 的行。

在 `where` 中用函数包裹列时，无法使用该列的普通索引。
这种情况下 lambdaQL 以 `WARN` 级别记录 `LQL-5001`，在 `SargableMode.STRICT` 下分析失败。
Oracle 和 PostgreSQL 中存在相同表达式的基于函数的索引（`lower(description)`）时不记录。

示例代码：[`StringFunctionTest.java`](https://github.com/lambdaql/lambdaql/blob/main/query/src/test/java/org/lambdaql/query/StringFunctionTest.java)（`lower`、`trim-length`、`empty-blank`、`ignore-case`、`substring`、`index-of`、`replace`、`concat`、`concat-captured`、`select-sort-set`）。

<a id="38-boolean-columns"></a>
## 3.8 boolean 列

示例实体中的 `active` 是基本类型 `boolean`（getter `isActive()`）。
出现 `getActive()` 的行是 nullable `Boolean` 列的情况。

| Java | HQL | NULL 行 |
|---|---|---|
| `o.isActive()` | `e0.active = true` | –（基本类型 `boolean` 不能为 NULL） |
| `!o.isActive()` | `e0.active = false` | –（基本类型 `boolean` 不能为 NULL） |
| `Boolean.TRUE.equals(o.getActive())`（nullable `Boolean`） | `e0.active = :p1`（`:p1` 是 `true`） | 不返回 |
| `!Boolean.TRUE.equals(o.getActive())` | `e0.active <> :p1` | **不返回**（SQL 语义。Java 会返回） |
| `!o.getActive()`（nullable `Boolean`） | `e0.active = false` | **不返回**（SQL 语义：NULL 不是 false） |

<!-- region: SelectQueryTest.java#boolean -->
```java
assertEquals("select e0 from Order e0 where e0.active = true",
        qb.from(Order.class).where(o -> o.isActive()).toHql().hql());
assertEquals("select e0 from Order e0 where e0.active = false",       // primitive boolean: never NULL
        qb.from(Order.class).where(o -> !o.isActive()).toHql().hql());
```

**各数据库的 SQL**

<!-- sql: boolean -->
```sql
-- H2, MariaDB, MySQL, PostgreSQL, Oracle (same)
select …
from orders o1_0
where o1_0.active=true
```

<!-- sql: boolean#2 -->
```sql
-- H2, MariaDB, MySQL, PostgreSQL, Oracle (same)
select …
from orders o1_0
where o1_0.active=false
```

Hibernate 7.4 在三种数据库的 SQL 中都写 `true` / `false`。Hibernate 6.6 在 MariaDB 和 Oracle 上写 `1` / `0`。

说明：

- 对 nullable `Boolean` 列的 `!o.getActive()` 在 Java 中是拆箱调用（为 NULL 时 NullPointerException）。lambdaQL 使用 SQL 语义。
- lambdaQL 不使用 `is not true` 或 `coalesce(active, false)`。它们在 Oracle 上会失败（ORA-00932）。
- 更大条件的取反总是写成 `not (...)`。lambdaQL 不把条件包装成 `(...) = false` 或 `(...) is null`。因为 Oracle 23 在 `WHERE` 中会错误地求值这些形式。

注：示例中 `active` 列的值为 NULL 的行不会返回。

**boolean 列与条件的比较**（`o.isActive() == (o.getStatus() > s)`）中，条件一侧变成 `case when … then true else false end`。
该 `case` 按行计算，因此数据库无法使用 `status` 索引（`WARN` 级别 `LQL-5013`）。
需要索引时，请用 `&&` 和 `||` 把两种情况分开写。这种形式会写成 `AND`/`OR`。

<!-- region: ManualJavaWhereTest.java#boolean-compare -->
```java
int s = 1;
// a boolean column compared with a condition: the condition becomes case when
SelectQuery<Order> compared = qb.from(Order.class).where(o -> o.isActive() == (o.getStatus() > s));
assertEquals("select e0 from Order e0 where e0.active = case when e0.status > :p1 then true else false end",
        compared.toHql().hql());
// the same rows with && and ||: plain comparisons that an index can serve
SelectQuery<Order> query = qb.from(Order.class)
        .where(o -> (o.isActive() && o.getStatus() > s) || (!o.isActive() && o.getStatus() <= s));
assertEquals("select e0 from Order e0 where (e0.active = true and e0.status > :p1)"
        + " or (e0.active = false and e0.status <= :p2)", query.toHql().hql());
```

示例代码：[`SelectQueryTest.java`](https://github.com/lambdaql/lambdaql/blob/main/query/src/test/java/org/lambdaql/query/SelectQueryTest.java)（`boolean`）、[`ManualJavaWhereTest.java`](https://github.com/lambdaql/lambdaql/blob/main/query/src/test/java/org/lambdaql/query/ManualJavaWhereTest.java)（`boolean-compare`）。

<a id="39-collections-in"></a>
## 3.9 集合（`IN`）

请在 Lambda 表达式**外部**创建集合，并调用该集合的 `contains`。集合成为一个绑定参数。
示例实体的 status 是 `short`：

<!-- region: SelectQueryTest.java#in -->
```java
List<Short> statuses = List.of((short) 2, (short) 3);
RenderedQuery q = qb.from(Order.class).where(o -> statuses.contains(o.getStatus())).toHql();
assertEquals("select e0 from Order e0 where e0.status in (:p1)", q.hql());
```

**各数据库的 SQL**

<!-- sql: in -->
```sql
-- H2, MariaDB, MySQL, PostgreSQL, Oracle (same)
select …
from orders o1_0
where o1_0.status in (?,?)
```

`!contains` 变成 `not in`。可以为 NULL 的列也是简单的 `not in`（SQL 语义）。
值为 NULL 的行不匹配 `not in`，lambdaQL 以 `DEBUG` 级别记录 `LQL-5009`。Java 的 `!contains` 对 NULL 值为 true，因此要保留这些行，请像 `o.getDescription() == null || !descs.contains(o.getDescription())` 这样写 null 检查。
<!-- region: SelectQueryTest.java#not-in -->
```java
List<Long> ids = List.of(1L, 2L);
// the id can never be NULL: a plain NOT IN
assertEquals("select e0 from Order e0 where e0.id not in (:p1)",
        qb.from(Order.class).where(o -> !ids.contains(o.getId())).toHql().hql());
// a column that can be NULL: the SQL meaning, a NULL value is not "not in" the list (DEBUG LQL-5009);
// to keep those rows, write o.getDescription() == null || !descs.contains(o.getDescription())
List<String> descs = Arrays.asList("a", "b");
assertEquals("select e0 from Order e0 where e0.description not in (:p1)",
        qb.from(Order.class).where(o -> !descs.contains(o.getDescription())).toHql().hql());
```

**各数据库的 SQL**

<!-- sql: not-in -->
```sql
-- H2, MariaDB, MySQL, PostgreSQL, Oracle (same)
select …
from orders o1_0
where o1_0.id not in (?,?)
```

<!-- sql: not-in#2 -->
```sql
-- H2, MariaDB, MySQL, PostgreSQL, Oracle (same)
select …
from orders o1_0
where o1_0.description not in (?,?)
```

| 情况 | 结果 |
|---|---|
| 接收对象是捕获的 `Collection`、`List`、`Set` | 支持 |
| 集合中有 `null` 元素 | 执行查询时抛出异常 |
| 空集合 | `contains` 为 FALSE，`!contains` 为 TRUE（Hibernate 写 `1=0` / `1=1`）。对经过关联的路径，`!contains` 只保留有关联的行（`e0.customer is not null`） |
| 1,500 个元素 | 在 H2、MariaDB、Oracle 23ai 上以一条语句运行（旧版 Oracle 有 1,000 个的限制。旧版未确认） |
| 接收对象是实体集合：`c.getOrders().contains(order)` | **被拒绝**。请使用 `exists` 子查询（[5. 子查询](05-subquery.md)） |
| 在 Lambda 表达式中创建的集合：`List.of(1, 2).contains(o.getCnt())`、`Arrays.asList(...)` | 支持。与捕获的集合一样，在执行查询时于 Java 中创建并绑定 |

在 Lambda 表达式中创建的集合也生成与捕获集合相同的 SQL。

<!-- region: InListTest.java#in-made-in-lambda -->
```java
// a collection made in the lambda is computed in Java and bound like a captured collection
SelectQuery<Order> listOf = qb.from(Order.class).where(o -> List.of(1, 2).contains(o.getCnt()));
assertEquals("select e0 from Order e0 where e0.cnt in (:p1)", listOf.toHql().hql());

SelectQuery<Order> asList = qb.from(Order.class).where(o -> Arrays.asList("a", "b").contains(o.getDescription()));
assertEquals("select e0 from Order e0 where e0.description in (:p1)", asList.toHql().hql());
```

元素会转换为列的类型并按值比较。例如，对 `short` 列的 `List.of(1, 2).contains(o.getStatus())` 变成 `status in (1, 2)`。在 Java 中 `Short` 与 `Integer` 用 `equals` 比较不相等，结果总是 false。

示例代码：[`SelectQueryTest.java`](https://github.com/lambdaql/lambdaql/blob/main/query/src/test/java/org/lambdaql/query/SelectQueryTest.java)（`in`、`not-in`）、[`InListTest.java`](https://github.com/lambdaql/lambdaql/blob/main/query/src/test/java/org/lambdaql/query/InListTest.java)（`in-made-in-lambda`）。

<a id="310-and-or-not"></a>
## 3.10 AND、OR、NOT

| Java | HQL |
|---|---|
| `a && b` | `a and b` |
| `a \|\| b` | `a or b` |
| `!a` | `not (a)` |
| 括号 | 按需保留 |

<!-- region: ManualJavaWhereTest.java#and-or-not -->
```java
double minPrice = 100;
SelectQuery<Order> both = qb.from(Order.class)
        .where(o -> (o.getStatus() == 1 || o.isActive()) && o.getPrice() > minPrice);
assertEquals("select e0 from Order e0 where (e0.status = 1 or e0.active = true) and e0.price > :p1",
        both.toHql().hql());
SelectQuery<Order> not = qb.from(Order.class)
        .where(o -> !(o.getStatus() == 1 && o.getPrice() > minPrice));
// the NOT is pushed into the comparisons: the same rows (status and price are never NULL)
assertEquals("select e0 from Order e0 where e0.status <> 1 or e0.price <= :p1", not.toHql().hql());
```

规则：

- 结果遵循 **SQL 三值逻辑**（TRUE / FALSE / UNKNOWN）。lambdaQL 已确认这种方式在 H2、MariaDB、Oracle 上返回相同的行。
- javac 和 lambdaQL 可能移动 `!` 的位置（德摩根定律，`!(x > y)` 变为 `x <= y`）。上例中的 `!(... && ...)` 变成 `e0.status <> 1 or e0.price <= :p1`。两列都不能为 NULL，因此结果与 `not (...)` 相同。
- lambdaQL **不简化条件**。写成 `o.getPrice() > p || o.getPrice() <= p` 时按原样发送。
- 请使用 `&&` 和 `||`。不做短路求值的运算符 `&`、`|`、`^` 会被拒绝。

注：示例中 `price` 列的值为 NULL 的行不会返回。

**boolean 三元运算符。** 只允许三种简短形式。它们分别等同于 `AND`、`OR`、`NOT`。

| Java | 等价写法 |
|---|---|
| `c ? x : false` | `c && x` |
| `c ? true : x` | `c \|\| x` |
| `c ? false : true` | `!c` |

只用捕获值和常量选择值的三元运算符（`o.getStatus() == (flag ? 1 : 2)`）在执行查询时于 Java 中计算，并作为绑定参数传递。
用实体值选择值的三元运算符（`o.getStatus() == (o.isActive() ? 1 : 2)`）变成 SQL `case when … end`（参阅 [3.11](#311-values-chosen-by-a-condition)）。
其他 boolean 三元运算符（`c ? x : y`）会被拒绝（`LQL-2021`）。

<!-- region: ManualJavaWhereTest.java#ternary-outside -->
```java
// a ternary of captured values and constants: computed in Java, bound as :p1
SelectQuery<Order> query = qb.from(Order.class).where(o -> o.getStatus() == (flag ? 1 : 2));
assertEquals("select e0 from Order e0 where e0.status = :p1", query.toHql().hql());
// a ternary that reads the entity becomes case when
SelectQuery<Order> byEntity = qb.from(Order.class).where(o -> o.getStatus() == (o.isActive() ? 1 : 2));
assertEquals("select e0 from Order e0 where e0.status = case when e0.active = true then 1 else 2 end",
        byEntity.toHql().hql());
```

示例代码：[`ManualJavaWhereTest.java`](https://github.com/lambdaql/lambdaql/blob/main/query/src/test/java/org/lambdaql/query/ManualJavaWhereTest.java)（`and-or-not`、`ternary-outside`）。

<a id="311-values-chosen-by-a-condition"></a>
## 3.11 按条件选择的值（`case when`）

用实体值选择值的三元运算符会变成一个 SQL `case when … end` 表达式。
条件中可以混用 `&&`、`||`、`!`。连续使用三元运算符（`a ? x : b ? y : z`）时，变成一个带多个分支的 `case`。

`select` 的查询值（[6.2](06-select-group.md#values-chosen-by-a-condition)）、`groupBy` 键（[6.5](06-select-group.md#keys-chosen-by-a-condition)）、排序键（[4.6](04-order-paging.md#46-rules-for-the-lambda-body)）、`update` 的赋值（[7.7](07-dml.md#77-java-notes-for-dml)）也可以使用同样的形式。

<!-- region: CaseWhenTest.java#case-where -->
```java
SelectQuery<Order> q = qb.from(Order.class).where(o -> o.getStatus() == (o.isActive() ? 1 : 2));
assertEquals("select e0 from Order e0 where e0.status = case when e0.active = true then 1 else 2 end", q.toHql().hql());
```

规则：

- `case` 从上到下依次检查分支。因此第二个及之后分支的条件就是 Lambda 表达式中写的条件本身。
- 在 `where` 中比较的 `case` 按行计算，因此数据库无法使用其中列的索引。此时 lambdaQL 以 `WARN` 级别记录 `LQL-5013`。

示例代码：[`CaseWhenTest.java`](https://github.com/lambdaql/lambdaql/blob/main/query/src/test/java/org/lambdaql/query/CaseWhenTest.java)（`case-where`）。

<a id="312-null-rules"></a>
## 3.12 NULL 规则

这是最重要的部分。有两条简单的原则。

1. **实体值按 SQL 语义比较**。对象之间的 `==`、`equals`、`Objects.equals`、`!=` 变成 `=` 和 `<>`。
   值为 NULL 的行两边都不匹配。
   结果可能与 Java 不同时，lambdaQL 以 `DEBUG` 级别记录 `LQL-5009`。
2. **捕获值先在 Java 中计算，比较同样遵循 SQL 语义。** 捕获值 `null` 绑定为 NULL，因此 `= :p1` 和 `<> :p1` 不匹配任何行。
   此时 lambdaQL 在执行时以 `WARN` 级别记录 `LQL-4045`。要查找 NULL，请写 `x == null`（变成 `is null`）。
   仅由捕获值组成的表达式（`p.trim()`、转换为其他基本类型的 `min.intValue()` 等）是在 Java 中计算的值，因此接收对象为 `null` 时会像 Java 一样抛出异常（`LQL-4012`）。
   拆箱为自身基本类型（`min.doubleValue()`）与 javac 的自动拆箱是相同的字节 opcode，因此不执行，而是直接绑定装箱值（参阅 [3.12.4](#3124-captured-null-values)）。

lambdaQL **只处理显式写出的 null**（`== null`、`!= null`）。
它不会代为添加隐藏的 null 检查。

<a id="3121-rule-table"></a>
### 3.12.1 规则表

| # | Java 写法 | HQL | NULL 行为 |
|---|---|---|---|
| R1 | 一侧是基本类型：`o.getStatus() == 1`、`o.getPrice() > p` | `e0.status = 1`、`e0.price > :p1` | SQL 语义。列为 NULL 时不返回该行 |
| R2 | 两侧都是对象：`o.getCnt() == wanted`（`Integer == Integer`）、`String == String`、enum | `e0.cnt = :p1` | **值比较。** 列为 NULL 时不返回该行。捕获值 `null`：没有匹配的行（`LQL-4045`） |
| R2 | `o.getCnt() != wanted`（对象） | `e0.cnt <> :p1` | SQL 语义。列为 NULL 时**不**返回该行（Java 会返回）。捕获值 `null`：没有匹配的行（`LQL-4045`） |
| R2 | 两个实体值：`o.getDescription() == o.getCustName()` | `e0.description = e0.custName` | SQL 语义。任意一侧为 NULL 时不返回该行（NULL 与 NULL 也是如此） |
| R3 | `x == null`、`x != null` | `x is null`、`x is not null` | |
| R4 | `o.getDescription().equals(p)` | `e0.description = :p1` | SQL 语义。列为 NULL 时不返回该行。`p == null` 时没有匹配的行（`LQL-4045`） |
| R5 | `Objects.equals(a, b)`、`"x".equals(a)`、`Boolean.TRUE.equals(a)` | 与 R2 相同：`a = b`、`a = :p1` | 与 R2 相同 |
| R9 | 捕获值 | 绑定参数 | 参阅 [3.12.4](#3124-captured-null-values) |

哪些 Java 类型属于 R1、哪些属于 R2，在 [9. Java 说明](09-java-notes.md#93-equality-of-boxed-values) 中说明。

<a id="3122--on-objects-compares-values"></a>
### 3.12.2 对象上的 `==` 比较值

在 Java 中，两个 `Integer`、`Long`、`String` 对象上的 `==` 检查**对象同一性**。
在 lambdaQL 中它是**值比较**。大于 127 的 `Long` 值或 `new String(...)` 也一样。
Lambda 表达式是查询，因此 Java 的内存规则不适用。

<!-- region: ManualJavaWhereTest.java#boxed-equals -->
```java
// cnt is an Integer column; Integer == Integer compares values, not objects
Integer wanted = 3;
SelectQuery<Order> three = qb.from(Order.class).where(o -> o.getCnt() == wanted);
assertEquals("select e0 from Order e0 where e0.cnt = :p1", three.toHql().hql());
// a captured null is bound as NULL: "= NULL" matches no row (WARN LQL-4045)
Integer none = null;
SelectQuery<Order> noRow = qb.from(Order.class).where(o -> o.getCnt() == none);
assertEquals("select e0 from Order e0 where e0.cnt = :p1", noRow.toHql().hql());
// to find NULL, write the null check
SelectQuery<Order> nullCnt = qb.from(Order.class).where(o -> o.getCnt() == null);
assertEquals("select e0 from Order e0 where e0.cnt is null", nullCnt.toHql().hql());
```

要查找 cnt 为 NULL 的行，请像上例最后一个查询那样写 null 检查。

列没有被函数包裹，因此数据库可以使用索引。

lambdaQL 在执行查询时绑定捕获值。`null` 绑定为 NULL，没有可匹配的行，因此 lambdaQL 以 `WARN` 级别记录 `LQL-4045`。
<!-- region: SelectQueryTest.java#null-safe -->
```java
// the SQL meaning: = NULL matches no row; lambdaQL logs LQL-4045 at WARN when it runs with a null
String d = null;
RenderedQuery q = qb.from(Order.class).where(o -> Objects.equals(o.getDescription(), d)).toHql();
assertEquals("select e0 from Order e0 where e0.description = :p1", q.hql());
// to find NULL, write the null check
RenderedQuery q3 = qb.from(Order.class).where(o -> o.getDescription() == null).toHql();
assertEquals("select e0 from Order e0 where e0.description is null", q3.hql());

String d2 = "a";
RenderedQuery q2 = qb.from(Order.class).where(o -> Objects.equals(o.getDescription(), d2)).toHql();
assertEquals("select e0 from Order e0 where e0.description = :p1", q2.hql());
```

**各数据库的 SQL**

<!-- sql: null-safe -->
```sql
-- H2, MariaDB, MySQL, PostgreSQL, Oracle (same)
select …
from orders o1_0
where o1_0.description=?
```

<!-- sql: null-safe#2 -->
```sql
-- H2, MariaDB, MySQL, PostgreSQL, Oracle (same)
select …
from orders o1_0
where o1_0.description=?
```

> [!TIP]
> **IDE 警告。** IntelliJ 会对这种写法显示 "Number objects compared using `==`"。
> 在 lambdaQL 的 Lambda 表达式中这是预期的行为。可以在方法上声明 `@SuppressWarnings("NumberEquality")` 来消除警告。

**不能为 NULL 的列。** id、基本类型列、`nullable = false` 列不能为 NULL。
这类列的 `is null` 总是为假，因此 lambdaQL 把该检查折叠为常量并移除。

- `o.getId() == null` 变成 `1=0`（没有行）。
- `o.getId() != null && o.getId() == id` 变成 `e0.id = :p1`。null 检查消失，因此数据库可以使用索引。

针对 `Long?` id 的 Kotlin `it.id == id` 也编译为相同的字节 opcode，因此 Kotlin 写法同样变成简单的 `e0.id = :p1`。

此规则只在路径中**没有关联步骤时**适用。对用 `leftJoin` 连接的实体也不适用（没有匹配时 id 也为 NULL，因此 `c.getId() == null` 是 `e1.id is null`）。存在没有客户的订单，因此 `o.getCustomer().getId()` 可能为 NULL，该路径上的 null 检查会保留。

<!-- region: SelectQueryTest.java#never-null -->
```java
// the id can never be NULL, so the null check is dropped (this is what Kotlin's it.id == id compiles to)
assertEquals("select e0 from Order e0 where e0.id = :p1",
        qb.from(Order.class).where(o -> o.getId() != null && o.getId() == id).toHql().hql());
assertEquals("select e0 from Order e0 where 1=0", qb.from(Order.class).where(o -> o.getId() == null).toHql().hql());
// through an association the row may have no customer, so the check stays
assertEquals("select e0 from Order e0 where e0.customer.id is null",
        qb.from(Order.class).where(o -> Objects.equals(o.getCustomer().getId(), null)).toHql().hql());
```

<a id="3123-write-your-null-checks-yourself"></a>
### 3.12.3 自己编写 null 检查

<!-- region: ManualJavaWhereTest.java#null-check -->
```java
// only rows where cnt is not NULL and not 1
SelectQuery<Order> notOne = qb.from(Order.class).where(o -> o.getCnt() != 1);
assertEquals("select e0 from Order e0 where e0.cnt <> 1", notOne.toHql().hql());
// rows where cnt is NULL too
SelectQuery<Order> notOneOrNull = qb.from(Order.class).where(o -> o.getCnt() == null || o.getCnt() != 1);
assertEquals("select e0 from Order e0 where e0.cnt is null or e0.cnt <> 1", notOneOrNull.toHql().hql());
```

`equals()` 和 `Objects.equals()` 变成相同的比较（`=`）。取反的 `!Objects.equals(...)` 变成 `<>`，值为 NULL 的行不会返回。

<!-- region: ManualJavaWhereTest.java#equals-forms -->
```java
String text = "a";
assertEquals("select e0 from Order e0 where e0.description = :p1",
        qb.from(Order.class).where(o -> o.getDescription().equals(text)).toHql().hql());
// the same comparison; when text is null, no row matches
assertEquals("select e0 from Order e0 where e0.description = :p1",
        qb.from(Order.class).where(o -> Objects.equals(o.getDescription(), text)).toHql().hql());
// rows where cnt is NULL are not returned (the SQL meaning)
SelectQuery<Order> notOne = qb.from(Order.class).where(o -> !Objects.equals(o.getCnt(), 1));
assertEquals("select e0 from Order e0 where e0.cnt <> 1", notOne.toHql().hql());
```

**实体值的 SQL 语义**。两个实体值之间的比较，以及实体值与值的 `!=` 比较，都遵循 SQL。值为 NULL 的行既不匹配 `=`，也不匹配 `<>`。

在 Java 中，`!text.equals(null)` 为 true，`Objects.equals(null, null)` 也为 true，因此 Java 会返回这些行。
可能出现这种差异时，lambdaQL 对每个条件以 `DEBUG` 级别记录一次 `LQL-5009`。要保留 NULL 行，请在 Lambda 表达式中直接写 null 检查。

H2、MariaDB、Oracle。行是 description/custName 对 `a/a`、`a/b`、`null/a`、`null/null`、`b/null`，`text` 是 `"a"`：

<!-- region: SqlMeaningTest.java#sql-meaning -->
```java
// two entity values: = and <> as in SQL; a row with a NULL on either side matches neither
SelectQuery<Order> same = qb.from(Order.class).where(o -> Objects.equals(o.getDescription(), o.getCustName()));
assertEquals("select e0 from Order e0 where e0.description = e0.custName", same.toHql().hql());
assertEquals(List.of("a/a"), pairs(same.toList()));                    // null/null is not "equal" in SQL
SelectQuery<Order> different = qb.from(Order.class).where(o -> !Objects.equals(o.getDescription(), o.getCustName()));
assertEquals(List.of("a/b"), pairs(different.toList()));               // rows with a NULL are left out
// an entity value and a value: a NULL column does not match <>
SelectQuery<Order> notA = qb.from(Order.class).where(o -> !text.equals(o.getDescription()));
assertEquals("select e0 from Order e0 where e0.description <> :p1", notA.toHql().hql());
assertEquals(List.of("b/null"), pairs(notA.toList()));
// to keep the NULL rows, say so in the lambda
SelectQuery<Order> notAOrNull = qb.from(Order.class).where(o -> o.getDescription() == null || !text.equals(o.getDescription()));
assertEquals(List.of("b/null", "null/a", "null/null"), pairs(notAOrNull.toList()));
// a NULL Boolean is not false
assertEquals(List.of("f"), qb.from(Coded.class).where(c -> !c.getVip()).toList().stream().map(Coded::getCode).toList());
```

<a id="3124-captured-null-values"></a>
### 3.12.4 null 捕获值

| 写法 | 捕获值为 `null` 时 |
|---|---|
| 与捕获值的 `==`、`!=`、`Objects.equals(...)`、`o.getDescription().equals(p)` | 执行：绑定 NULL 的 `= :p1` / `<> :p1`，因此**没有**匹配的行。`WARN` 级别 `LQL-4045` |
| `p.equals(o.getDescription())`（`p` 是接收对象） | 同上：`e0.description = :p1`（NULL），**没有**匹配的行。`WARN` 级别 `LQL-4045`。不抛出异常 |
| Java 会拆箱值的比较：`o.getPrice() > p`（`Double p`）、`i.getQty() == q`（`int qty`、`Integer q`） | 执行：`e0.price > :p1` 绑定 NULL，**没有**匹配的行。`DEBUG` 级别 `LQL-4045`。拆箱为自身基本类型（`p.doubleValue()`）不执行 |
| 转换为其他基本类型的拆箱（`p.intValue()`、`Double p`）和方法调用（`p.trim()`） | 执行查询时抛出**异常**（`LQL-4012`）。因为值在 Java 中计算 |

**不推荐 `p.equals(o.getDescription())` 写法。** 在 SQL 中它与 `o.getDescription().equals(p)` 是相同的比较（`e0.description = :p1`），因此即使 `p` 为 `null` 也不会抛出异常。
但作为 Java 代码阅读时，`null.equals(...)` 看起来像 NullPointerException，因此请写成实体值在前的 `o.getDescription().equals(p)`。

原因：Lambda 表达式中的比较遵循 SQL 语义。在 SQL 中，与 NULL 的 `=`、`<>` 不会为真。
捕获值是否为 null 只有在执行查询时才能知道，因此 lambdaQL 在执行时记录警告。

仅由捕获值组成的表达式是在查询前于 Java 中计算的值。`p.trim()` 这类方法调用以及转换为其他基本类型的拆箱（`p.intValue()`、`Double p`）属于此类，为 `null` 时会像 Java 一样抛出异常（`LQL-4012`）。
但拆箱为自身基本类型（`Double.doubleValue()`、`Integer.intValue()`、`Long.longValue()` 等，包括其后的拓宽转换）不计算。
javac 的自动拆箱与手写的调用是相同的字节 opcode，因此 lambdaQL 把它视为自动拆箱并绑定装箱值。为 `null` 时没有匹配的行，并以 `DEBUG` 级别记录 `LQL-4045`。
要查找 NULL 行，请写 `x == null`。

**用 null 守卫省略过滤。** 对同一个捕获值做 null 检查时，值为 null 时该条件会作为无过滤而消失。
<!-- region: SelectQueryTest.java#captured-null-guard -->
```java
Double min = null;                                       // for example an empty search field
RenderedQuery q = qb.from(Order.class).where(o -> min == null || o.getPrice() > min).toHql();
// the guard is decided in Java when the query runs: no filter at all
assertEquals("select e0 from Order e0", q.hql());

Double min2 = 100.0;
RenderedQuery q2 = qb.from(Order.class).where(o -> min2 == null || o.getPrice() > min2).toHql();
assertEquals("select e0 from Order e0 where e0.price > :p1", q2.hql());
assertEquals(Map.of("p1", 100.0), q2.parameters());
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

- 只使用捕获值和常量的部分在执行查询时于 Java 中决定。像 Java 一样从左到右、以短路求值（short-circuit）处理。
- `min == null` 时守卫为真，因此整个条件为真。没有过滤。比较 `o.getPrice() > min` 不写入 HQL（Java 也不执行这个比较）。
- `min = 100.0` 时守卫为假，因此只剩下 `e0.price > :p1`。
- Lambda 表达式仍只分析一次。随值变化的只有 HQL 文本。
- 这种情况下守卫的位置不影响结果。`min == null` 时 `o.getPrice() > min || min == null` 同样没有过滤。因为比较部分的拆箱不在 Java 中执行（在 Java 中会是 NullPointerException）。
- 对捕获值调用方法的比较（`o.getDescription().equals(p.trim())`）则不同。守卫在后面时会先计算 `p.trim()`，因此 `p == null` 时抛出异常（`LQL-4012`）。
- 在 `&&` 中守卫的作用相反。`min == null` 时 `min != null && o.getPrice() > min` 不返回行（`where 1=0`）。

<a id="3125-converted-attributes-convert"></a>
### 3.12.5 转换属性（`@Convert`）

带有 JPA `AttributeConverter` 的属性按 Java 值比较。Hibernate（7.4，之前的 6.6 也是）会转换与这类属性比较的字面量，也会转换绑定参数。

因此即使用 Java 值写条件，也能找到存储的行（已在 H2、MariaDB、Oracle 上确认）。

<!-- region: ConvertTest.java#convert -->
```java
// code is stored reversed ("abc" as "cba"); vip is stored as 'Y'/'N' (YesNoConverter)
SelectQuery<Coded> literal = qb.from(Coded.class).where(c -> c.getCode().equals("abc"));
assertEquals("select e0 from Coded e0 where e0.code = 'abc'", literal.toHql().hql());
assertEquals(List.of("abc"), codes(literal.toList()));       // Hibernate converts the literal
```

示例代码：[`ManualJavaWhereTest.java`](https://github.com/lambdaql/lambdaql/blob/main/query/src/test/java/org/lambdaql/query/ManualJavaWhereTest.java)（`boxed-equals`、`null-check`、`equals-forms`）、[`SelectQueryTest.java`](https://github.com/lambdaql/lambdaql/blob/main/query/src/test/java/org/lambdaql/query/SelectQueryTest.java)（`null-safe`、`never-null`、`captured-null-guard`）、[`SqlMeaningTest.java`](https://github.com/lambdaql/lambdaql/blob/main/query/src/test/java/org/lambdaql/query/SqlMeaningTest.java)（`sql-meaning`）、[`ConvertTest.java`](https://github.com/lambdaql/lambdaql/blob/main/query/src/test/java/org/lambdaql/query/ConvertTest.java)（`convert`）。

<a id="313-association-paths"></a>
## 3.13 关联路径

lambdaQL **不调用** `o.getCustomer().getName()`。该表达式指代"所连接客户的 `name` 列"。
lambdaQL 通过 JPA Metamodel 确认每一步。

| 路径步骤 | HQL | 示例 |
|---|---|---|
| to-one 关联（`@ManyToOne`、`@OneToOne`） | 带别名的 `join` 或 `left join`（见下文） | `o.getCustomer().getName()` -> `join e0.customer j1` ... `j1.name` |
| 嵌入（`@Embedded`） | 同一张表，没有连接。值对象整体的相等比较按列展开（见下文） | `o.getAddress().getCity()` -> `e0.address.city` |
| 以目标的 `@Id` 结尾的路径 | 外键列，没有连接 | `o.getCustomer().getId()` -> `e0.customer.id` |
| 把关联本身与 `null` 比较 | 外键列，没有连接 | `o.getCustomer() == null` -> `e0.customer is null` |
| 把关联与实体比较 | 外键与 id 的比较，没有连接（见下文） | `o.getCustomer() == c` -> `e0.customer = :p1` |
| 集合（`@OneToMany`、`@ManyToMany`） | **被拒绝** | `c.getOrders()...` -> 使用 `exists` 子查询 |

**实体的比较。** 实体之间的比较就是 id 的比较。
`==`、`equals`、`Objects.equals` 都变成相同的查询。即使实体类重写了 `equals`，在 SQL 中也比较 id。

<!-- region: EntityCompareTest.java#entity-captured -->
```java
// an entity compared with a captured entity: compared by the id, with no join
SelectQuery<Order> q = qb.from(Order.class).where(o -> o.getCustomer() == c);
assertEquals("select e0 from Order e0 where e0.customer = :p1", q.toHql().hql());
// equals and Objects.equals give the same query
assertEquals("select e0 from Order e0 where e0.customer = :p1",
        qb.from(Order.class).where(o -> o.getCustomer().equals(c)).toHql().hql());
assertEquals("select e0 from Order e0 where e0.customer = :p1",
        qb.from(Order.class).where(o -> Objects.equals(o.getCustomer(), c)).toHql().hql());
```

**各数据库的 SQL**

<!-- sql: entity-captured -->
```sql
-- H2, MariaDB, MySQL, PostgreSQL, Oracle (same)
select …
from orders o1_0
where o1_0.customer_id=?
```

`!=` 遵循 SQL 语义。

<!-- region: EntityCompareTest.java#entity-not-equal -->
```java
// != follows the SQL meaning: an order without a customer is not returned
SelectQuery<Order> q = qb.from(Order.class).where(o -> o.getCustomer() != c);
assertEquals("select e0 from Order e0 where e0.customer <> :p1", q.toHql().hql());
```

**各数据库的 SQL**

<!-- sql: entity-not-equal -->
```sql
-- H2, MariaDB, MySQL, PostgreSQL, Oracle (same)
select …
from orders o1_0
where o1_0.customer_id<>?
```

注：在示例中，不返回 `customer` 列值为 NULL 的行。

被连接的实体、其他关联以及查询的实体本身也以相同方式比较。

<!-- region: EntityCompareTest.java#entity-join -->
```java
// the entity of a join compared with an association
SelectJoinQuery<Order, Customer> q = qb.from(Order.class)
        .join(Customer.class, (o, c) -> o.getCustomer() == c)
        .where((o, c) -> c.getName().equals("Kim"));
assertEquals("select e0 from Order e0 join Customer e1 on e0.customer = e1 where e1.name = 'Kim'",
        q.toHql().hql());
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

<!-- region: EntityCompareTest.java#entity-paths -->
```java
// two associations compared with each other, and the entity of the query itself
SelectQuery<Item> q = qb.from(Item.class).where(i -> i.getOrder().getCustomer() == c);
assertEquals("select e0 from Item e0 join e0.order j1 where j1.customer = :p1", q.toHql().hql());

SelectQuery<Customer> self = qb.from(Customer.class).where(x -> x == c);
assertEquals("select e0 from Customer e0 where e0 = :p1", self.toHql().hql());
```

- 捕获的实体为 `null` 时绑定 NULL，因此没有匹配的行（[3.12.4](#3124-captured-null-values)）。没有客户的订单用 `o.getCustomer() == null` 查找。
- 与尚未保存、没有 id 的实体比较时，执行查询时会报错（`LQL-4048`）。

示例代码：[`EntityCompareTest.java`](https://github.com/lambdaql/lambdaql/blob/main/query/src/test/java/org/lambdaql/query/EntityCompareTest.java)（`entity-captured`、`entity-not-equal`、`entity-join`、`entity-paths`）。

**值对象整体的比较。** 对嵌入值对象（`@Embedded`）整体做相等比较时，lambdaQL 把它展开为每列一个比较。
`o.getAddress().equals(addr)`、`Objects.equals(o.getAddress(), addr)`、`addr.equals(o.getAddress())` 都变成 `e0.address.city = :p1 and e0.address.zip = :p2`。

- 取反（`!o.getAddress().equals(addr)`）是 `e0.address.city <> :p1 or e0.address.zip <> :p2`。
- `o.getAddress() == null` 是 `e0.address.city is null and e0.address.zip is null`，`!= null` 是 `e0.address.city is not null or e0.address.zip is not null`。
- 每列遵循 SQL 语义。NULL 列既不匹配 `=`，也不匹配 `<>`。例如 (Seoul, NULL) 行既不匹配相等比较，也不匹配取反（在三种数据库上实测）。
- 捕获值对象的每个属性在执行查询时读取并绑定。捕获的对象为 `null` 时，所有列都绑定 NULL，因此没有匹配的行，并对每列以 `WARN` 级别记录 `LQL-4045`。
- 嵌套的值对象也会展开。
- 大小比较（`<` 等）以及与其他类型的比较仍是 `LQL-3012` 错误。请比较字段。

<!-- region: MappingRulesTest.java#embedded-compare -->
```java
// address is @Embedded (city, zip): comparing the whole value object compares each column
Address addr = new Address("Seoul", "04524");
SelectQuery<Order> same = qb.from(Order.class).where(o -> o.getAddress().equals(addr));
assertEquals("select e0 from Order e0 where e0.address.city = :p1 and e0.address.zip = :p2", same.toHql().hql());
assertEquals(Map.of("p1", "Seoul", "p2", "04524"), same.toHql().parameters());
// Objects.equals and addr.equals(...) are the same comparison
assertEquals(same.toHql().hql(), qb.from(Order.class).where(o -> Objects.equals(o.getAddress(), addr)).toHql().hql());
// null checks each column: "no address" means every column is NULL
SelectQuery<Order> none = qb.from(Order.class).where(o -> o.getAddress() == null);
assertEquals("select e0 from Order e0 where e0.address.city is null and e0.address.zip is null", none.toHql().hql());
SelectQuery<Order> some = qb.from(Order.class).where(o -> o.getAddress() != null);
assertEquals("select e0 from Order e0 where e0.address.city is not null or e0.address.zip is not null",
        some.toHql().hql());
// each column follows the SQL meaning: a NULL column matches neither = nor <>
SelectQuery<Order> other = qb.from(Order.class).where(o -> !o.getAddress().equals(addr));
assertEquals("select e0 from Order e0 where e0.address.city <> :p1 or e0.address.zip <> :p2", other.toHql().hql());
```

在 `where` 中，关联路径的连接类型由整个条件决定。
如果没有客户的订单可能满足条件，则是 `left join`；不可能满足时是 **inner join**。
结果与在订单列表上执行同一个 Lambda 表达式的结果相同。
经过 `o.getCustomer().getName()` 的比较只对有客户的订单为真。下面的条件只有这一个比较，因此是 inner join。
<!-- region: SelectQueryTest.java#inner-join -->
```java
String name = "Kim";
RenderedQuery q = qb.from(Order.class).where(o -> o.getCustomer().getName().equals(name)).toHql();
assertEquals("select e0 from Order e0 join e0.customer j1 where j1.name = :p1", q.hql());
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

- **没有客户的订单**不在结果中。因为它们不可能满足条件。
- lambdaQL 不会代为添加 null 检查。不需要在路径前写 `o.getCustomer() != null &&`。

**null 守卫会保留没有客户的订单。** `o.getCustomer() == null || ...` 中没有客户的订单也满足条件，因此变成 `left join`。
`o.getCustomer() != null && ...` 中没有客户的订单不可能满足条件，因此是 inner join。
<!-- region: SelectQueryTest.java#null-guard -->
```java
String name = "Kim";
// the null guard keeps orders without a customer, as in Java: a left join
RenderedQuery q = qb.from(Order.class)
        .where(o -> o.getCustomer() == null || o.getCustomer().getName().equals(name))
        .toHql();
assertEquals("select e0 from Order e0 left join e0.customer j1 where e0.customer is null or j1.name = :p1", q.hql());

// no order without a customer can match: an inner join
RenderedQuery q2 = qb.from(Order.class)
        .where(o -> o.getCustomer() != null && o.getCustomer().getName().equals(name))
        .toHql();
assertEquals("select e0 from Order e0 join e0.customer j1 where e0.customer is not null and j1.name = :p1", q2.hql());
```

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

Hibernate 把 `e0.customer is null` 写成 `c1_0.id is null`。

- `||` 的其他部分也一样。`o.getStatus() == 1 || o.getCustomer().getName().equals(name)` 在 status 为 1 时即使没有客户也满足，因此是 `left join`，这些订单也会返回。
- 在 NULL 列上可能为真的比较（`is null`、`coalesce`）经过路径时，lambdaQL 只为该比较添加 `e0.customer is not null`。因此这个比较也只对有客户的订单为真。
  `o.getCustomer() == null || o.getCustomer().getName() == null` 变成 `left join ... where e0.customer is null or (e0.customer is not null and j1.name is null)`。
- 与值的比较遵循 SQL 语义。`!o.getCustomer().getName().equals(name)` 不返回没有客户的订单。
- 以 `optional = false` 映射的必需关联是 inner join。前一步是 `left join` 时，必需关联也是 `left join`。

要查找**没有**客户的订单，请比较关联本身。不连接，直接检查外键列。
<!-- region: SelectQueryTest.java#no-association -->
```java
RenderedQuery q = qb.from(Order.class).where(o -> o.getCustomer() == null).toHql();
assertEquals("select e0 from Order e0 where e0.customer is null", q.hql());
```

**各数据库的 SQL**

<!-- sql: no-association -->
```sql
-- H2, MariaDB, MySQL, PostgreSQL, Oracle (same)
select …
from orders o1_0
where o1_0.customer_id is null
```

以关联实体的 `@Id` 结尾的路径是外键列。不需要连接。
<!-- region: SelectQueryTest.java#fk-path -->
```java
RenderedQuery q = qb.from(Order.class).where(o -> o.getCustomer().getId() == 1).toHql();
assertEquals("select e0 from Order e0 where e0.customer.id = 1", q.hql());
```

**各数据库的 SQL**

<!-- sql: fk-path -->
```sql
-- H2, MariaDB, MySQL, PostgreSQL, Oracle (same)
select …
from orders o1_0
where o1_0.customer_id=1
```

补充：

- 相同的路径获得一个别名。`where`、`orderBy`、`select` 共用该别名。
- **只**在 `orderBy` 或 `select` 中使用的路径是 `left join`，因此在那里不会丢失行。同一路径也在 `where` 中使用时，`orderBy` 和 `select` 使用 `where` 的连接。

示例代码：[`MappingRulesTest.java`](https://github.com/lambdaql/lambdaql/blob/main/query/src/test/java/org/lambdaql/query/MappingRulesTest.java)（`embedded-compare`）、[`SelectQueryTest.java`](https://github.com/lambdaql/lambdaql/blob/main/query/src/test/java/org/lambdaql/query/SelectQueryTest.java)（`inner-join`、`null-guard`、`no-association`、`fk-path`）。

<a id="314-errors-that-depend-on-order-of-evaluation"></a>
## 3.14 取决于求值顺序的错误

SQL 不保证从左到右求值 `AND`/`OR`。因此下面这样的"守卫"在 SQL 中并不安全。
lambdaQL 按原样把守卫写入 HQL。如果数据库先计算除法，在 `qty` 为 0 的行上可能出现除以零错误。

<!-- region: ManualJavaWhereTest.java#guard -->
```java
// the guard is written as it is; SQL does not promise to check "qty <> 0" before the division
assertEquals("select e0 from Item e0 where e0.qty <> 0 and (e0.price / e0.qty) > 2.0",
        qb.from(Item.class).where(i -> i.getQty() != 0 && i.getPrice() / i.getQty() > 2).toHql().hql());
// compare without the division
SelectQuery<Item> query = qb.from(Item.class).where(i -> i.getQty() > 0 && i.getPrice() > 2 * i.getQty());
assertEquals("select e0 from Item e0 where e0.qty > 0 and e0.price > (2 * e0.qty)", query.toHql().hql());
```

不要依赖守卫，请改为不含除法的比较：`i.getQty() > 0 && i.getPrice() > 2 * i.getQty()`。

示例代码：[`ManualJavaWhereTest.java`](https://github.com/lambdaql/lambdaql/blob/main/query/src/test/java/org/lambdaql/query/ManualJavaWhereTest.java)（`guard`）。

<a id="315-what-is-rejected"></a>
## 3.15 会被拒绝的内容

lambdaQL 分析失败时，抛出包含代码 `[LQL-xxxx]` 和源代码行号的异常。
大多数形式在分析 Lambda 表达式时（首次使用时）被发现。错误的捕获值（调用了方法的 `null`、NaN、含 `null` 元素的集合）在执行查询时被发现。
请参阅 [11. 错误与语言](../11-errors-and-languages.md)。

| 写法 | 示例 | 解决方法 |
|---|---|---|
| 块 Lambda 表达式中的循环、`switch`、局部变量 | `o -> { int x = 1; return ...; }` | 写成一个表达式 |
| 一般的 boolean 三元运算符 | `c ? x : y` | 使用 [3.10](#310-and-or-not) 中允许的形式 |
| 不做短路求值的运算符（`LQL-2013`） | `a & b`、`a \| b`、`a ^ b` | 使用 `&&`、`\|\|` |
| Lambda 表达式中的 Lambda 表达式或 stream | `o -> list.stream().anyMatch(...)` | 使用 `contains`（[3.9](#39-collections-in)）或子查询 |
| 没有同等含义 SQL 函数的字符串方法（`LQL-3008`） | `o.getDescription().strip()`（支持的方法见 [3.7.1](#371-string-functions)） | 不支持 |
| 实体的其他方法 | `o.calcSomething()` | 只使用 getter |
| 实体集合路径 | `c.getOrders().size() > 0`（`Customer.orders`） | `exists` 子查询 |
| 值对象的大小比较、与其他类型的比较（`LQL-3012`） | `o.getAddress().compareTo(a) > 0`（`Address` 为 `Comparable` 时） | 比较字段。支持相等比较 |
| 调用方法的 null 捕获值 | `p == null` 时的 `o.getDescription().equals(p.trim())`、`o.getStatus() > p.intValue()`（`Double p`） | 在前面写 null 守卫（`p == null \|\| ...`），或在查询前检查 `p` |
| `NaN` / `Infinity` 捕获值 | `o.getPrice() > Double.NaN` | 不要传入 NaN |
| 匿名类、不是 `Serializable` 的 Lambda 表达式 | `new Where<Order>() { ... }`、`java.util.function.Predicate` | 使用 Lambda 表达式 |

异常类型（都继承 `LambdaQLException`）：

| 异常 | 发生时机 |
|---|---|
| `LambdaAnalysisException` | 无法读取 Lambda 表达式时（不是可序列化的 Lambda 表达式等） |
| `UnsupportedLambdaShapeException` | 不支持的形式（循环、`switch`、...） |
| `TranslationException` | 无法翻译含义时（未知方法、集合路径、...） |

Java 专有的细节见 [9. Java 说明](09-java-notes.md)。要在一处查看所有规则：[10. 规则与限制](10-rules-and-limits.md)。

---

[Java 路线](README.md) | 上一章：[2. 入门](02-getting-started.md) | 下一章：[4. 排序与分页](04-order-paging.md) | [本页的 Kotlin 版本](../kotlin/03-where.md)
