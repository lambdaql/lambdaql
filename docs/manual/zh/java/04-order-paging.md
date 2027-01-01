<a id="4-sorting-and-paging-java"></a>
# 4. 排序与分页（Java）

[Java 路线](README.md) | [手册首页](../README.md) | 上一章：[3. 条件（`where`）](03-where.md) | 下一章：[5. 子查询](05-subquery.md) | [本页的 Kotlin 版本](../kotlin/04-order-paging.md)

公共页面：[1. 概述](../01-overview.md) · [11. 错误与语言](../11-errors-and-languages.md)

---

<a id="41-one-lambda-for-the-whole-sort"></a>
## 4.1 用一个 Lambda 表达式表达整个排序

排序用**一个 Lambda 表达式**编写。Lambda 表达式接收实体，并用类 `By` 的排序函数描述排序键和方向。
连接 `desc(...)`、`asc(...)` 来添加排序键。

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

- 排序函数是 `By` 的 static 方法：`asc(key)`、`desc(key)`、`asc(key, Nulls.FIRST)`、`desc(key, Nulls.LAST)`、`sort(key, Direction)`。
- lambdaQL 不调用排序 Lambda 表达式，而是分析其字节码 opcode。排序函数只描述顺序。在排序 Lambda 表达式之外调用会抛出 `IllegalStateException`（`LQL-4046`）。

`assertEquals` 中的字符串就是 lambdaQL 生成的 HQL。
本章示例在 H2、MariaDB、MySQL、PostgreSQL、Oracle 上返回的行顺序，与在 Java 中用同一排序得到的结果相同。
`price`（`double`）、`status`（`short`）、`id` 不能为 NULL，所以 HQL 中没有 `nulls` 部分。可以为 NULL 的排序键（`description`、`updateAt`、客户 `name`）会加上 `nulls first` 或 `nulls last`（见 [4.4](#44-null-ordering-is-the-same-on-every-database)）。

<!-- region: SortQueryTest.java#sort-basic -->
```java
RenderedQuery q = qb.from(Order.class)
        .where(o -> o.isActive())
        .orderBy(o -> desc(o.getPrice()).asc(o.getId()))
        .toHql();
// price and id can never be NULL, so there is no "nulls" part
assertEquals("select e0 from Order e0 where e0.active = true order by e0.price desc, e0.id asc", q.hql());
```

**各数据库的 SQL**

<!-- sql: sort-basic -->
```sql
-- H2, MariaDB, MySQL, PostgreSQL, Oracle (same)
select …
from orders o1_0
where o1_0.active=true
order by o1_0.price desc,o1_0.id
```

`toHql()` 不执行查询，只返回 HQL。`toList()` 执行查询。

示例代码：[`ManualJavaSortTest.java`](https://github.com/lambdaql/lambdaql/blob/main/query/src/test/java/org/lambdaql/query/ManualJavaSortTest.java)（`sort-overview`）、[`SortQueryTest.java`](https://github.com/lambdaql/lambdaql/blob/main/query/src/test/java/org/lambdaql/query/SortQueryTest.java)（`sort-basic`）。

<a id="42-the-short-forms-one-key"></a>
## 4.2 简短写法（一个排序键）

只有一个排序键时，可以不用排序函数，直接返回排序键。

| Java | HQL |
|---|---|
| `orderBy(o -> o.getPrice())` | `order by e0.price asc nulls first` |
| `orderBy(o -> o.getUpdateAt(), Direction.DESC)` | `order by e0.updateAt desc nulls last` |
| `orderBy(Order::getPrice)` | `order by e0.price asc nulls first` |
| `orderBy(Order::getPrice, Direction.DESC)` | `order by e0.price desc nulls last` |

没有 `Direction` 时，简短写法按升序（`ASC`）排序。

`Direction` 参数只用于单个排序键。像 `orderBy(o -> desc(o.getPrice()), Direction.ASC)` 这样同时使用排序函数和 `Direction` 参数，会以 `LQL-3069` 被拒绝。如果方向需要作为参数传入，请使用 `orderBy(o -> sort(o.getPrice(), direction))`。

凡是使用单个排序键的地方都可以使用方法引用。方法引用必须是实体的 getter，例如 `Order::getPrice`。static 方法、带参数的方法、绑定到对象的引用会被拒绝。

示例实体中 `price` 是 `double`，所以没有 `nulls` 部分：

<!-- region: SortQueryTest.java#sort-key -->
```java
assertEquals("select e0 from Order e0 order by e0.price asc",
        qb.from(Order.class).orderBy(o -> o.getPrice()).toHql().hql());
assertEquals("select e0 from Order e0 order by e0.price desc",
        qb.from(Order.class).orderBy(Order::getPrice, Direction.DESC).toHql().hql());
```

**各数据库的 SQL**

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

示例代码：[`SortQueryTest.java`](https://github.com/lambdaql/lambdaql/blob/main/query/src/test/java/org/lambdaql/query/SortQueryTest.java)（`sort-key`）。

<a id="43-direction"></a>
## 4.3 `Direction`

`Direction` 有六个值。

| 值 | 含义 | NULL 位置 |
|---|---|---|
| `ASC` | 升序 | NULL 在**最前**（默认策略） |
| `DESC` | 降序 | NULL 在**最后**（默认策略） |
| `ASC_NULLS_FIRST` | 升序 | NULL 在最前。与 `ASC` 相同 |
| `ASC_NULLS_LAST` | 升序 | NULL 在最后 |
| `DESC_NULLS_FIRST` | 降序 | NULL 在最前 |
| `DESC_NULLS_LAST` | 降序 | NULL 在最后。与 `DESC` 相同 |

`Direction` 还有两个辅助方法。

- `Direction.parse(text)` 从请求参数等文本中读取方向。不区分大小写，`-`、`_`、空格视为相同：`Direction.parse("desc-nulls-last")` 是 `DESC_NULLS_LAST`。未知文本会抛出 `IllegalArgumentException`。
- `reversed()` 返回相反的方向。NULL 位置也一起反转，因此整个顺序完全颠倒：`ASC.reversed()` 是 `DESC`，`ASC_NULLS_LAST.reversed()` 是 `DESC_NULLS_FIRST`。

**要选择 NULL 位置，** 请用 enum `Nulls` 作为第二个参数：`asc(key, Nulls.LAST)`、`desc(key, Nulls.FIRST)`。
`Nulls.FIRST` 表示“NULL 在最前”，`Nulls.LAST` 表示“NULL 在最后”。
没有第二个参数时，`asc(key)` 和 `desc(key)` 使用默认 NULL 策略（见 [4.4](#44-null-ordering-is-the-same-on-every-database)）。

| 写法 | 等同于 |
|---|---|
| `asc(key)` | `ASC`（NULL 在最前，默认策略） |
| `desc(key)` | `DESC`（NULL 在最后，默认策略） |
| `asc(key, Nulls.FIRST)` | `ASC_NULLS_FIRST` |
| `asc(key, Nulls.LAST)` | `ASC_NULLS_LAST` |
| `desc(key, Nulls.FIRST)` | `DESC_NULLS_FIRST` |
| `desc(key, Nulls.LAST)` | `DESC_NULLS_LAST` |

`description` 是可以为 NULL 的 `String`，`id` 不能为 NULL：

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

**各数据库的 SQL**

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

SQL 中可以看到 NULL 策略。H2 和 MariaDB 在与自身默认值相同时省略该子句。Oracle 的默认值相反，所以写出 `asc nulls first` / `desc nulls last`。MariaDB 没有 `NULLS` 语法，非默认的位置先用 `case when … is null then … end` 排序。

**方向来自变量时，** 请把捕获的 `Direction` 与 `sort(key, direction)` 一起使用。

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

这里的三元运算符 `newestFirst ? ... : ...` 没有问题，因为它在 Lambda 表达式**之外**执行。

<!-- region: SortQueryTest.java#sort-dynamic -->
```java
Direction dir = Direction.parse(text);           // for example from a request parameter
OrderedSelectQuery<Order> q = qb.from(Order.class)
        .orderBy(o -> sort(o.getDescription(), dir).asc(o.getId()));
```

**各数据库的 SQL**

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

`text` 为 `"desc"` 时，HQL 是 `... order by e0.description desc nulls last, e0.id asc`。
`text` 为 `"asc_nulls_last"` 时，是 `... order by e0.description asc nulls last, e0.id asc`。
Lambda 表达式只分析一次。每次执行查询时读取 `dir`。方向为 `null` 时，执行查询时会抛出异常。

示例代码：[`SortQueryTest.java`](https://github.com/lambdaql/lambdaql/blob/main/query/src/test/java/org/lambdaql/query/SortQueryTest.java)（`sort-nulls`、`sort-dynamic`）、[`ManualJavaSortTest.java`](https://github.com/lambdaql/lambdaql/blob/main/query/src/test/java/org/lambdaql/query/ManualJavaSortTest.java)（`sort-direction`）。

<a id="44-null-ordering-is-the-same-on-every-database"></a>
## 4.4 NULL 顺序在所有数据库上相同

各数据库中 NULL 的位置不同。

| | H2 | MariaDB | Oracle |
|---|---|---|---|
| `ASC` 默认值 | NULL 在最前 | NULL 在最前 | NULL 在**最后** |
| `DESC` 默认值 | NULL 在最后 | NULL 在最后 | NULL 在**最前** |
| SQL 中的 `NULLS FIRST/LAST` | 支持 | **不支持（语法错误）** | 支持 |

lambdaQL 用一个策略解决这个问题：**NULL 是最小的值。**

- `ASC` = `ASC_NULLS_FIRST`
- `DESC` = `DESC_NULLS_LAST`

这与 Java 的 `Comparator.nullsFirst(Comparator.naturalOrder())` 相同。
有了这个策略，三种数据库返回相同的顺序（对数字和日期而言）。

**lambdaQL 的写法。** 对可以为 NULL 的排序键，lambdaQL 总是在 HQL 中写出 NULL 位置。例如：`e0.description asc nulls first`。
不能为 NULL 的排序键（`double` 这样的基本类型列或 `@Id`）没有 `nulls` 部分。
关联之后的列在没有关联时会成为 NULL（可能有没有客户的订单），所以会加上。路径中所有关联步骤都是必需的（`optional = false`）且值不能为 NULL 时，不会加上。

然后由 Hibernate 写出各数据库的 SQL。与数据库默认值相同时，省略该子句。
MariaDB 没有 `NULLS` 语法，非默认的位置由 Hibernate 写成 `CASE` 表达式。

生成的 SQL：

| 写法 | H2 | MariaDB | Oracle |
|---|---|---|---|
| `asc(key)`、`desc(key)`（`ASC`、`DESC`） | 无额外子句（已是默认值） | 无额外子句 | 添加 `nulls first` / `nulls last` |
| 与数据库默认值相同的 NULL 位置（`asc(key, Nulls.X)`、`desc(key, Nulls.X)`、`*_NULLS_*`） | 无额外子句 | 无额外子句 | 无额外子句 |
| **不是**数据库默认值的 NULL 位置 | `nulls first/last` | Hibernate 写出 `case when x is null ...` | `nulls first/last` |
| 不能为 NULL 的排序键（与方向无关） | 无额外子句 | 无额外子句 | 无额外子句 |

> [!TIP]
> 在 MariaDB 上，`asc(key, Nulls.LAST)`（`ASC_NULLS_LAST`）和 `desc(key, Nulls.FIRST)`（`DESC_NULLS_FIRST`）会变成 `CASE` 表达式。数据库无法对这种排序使用索引。尽可能使用 `asc(key)` / `desc(key)`。

<a id="45-what-a-sort-key-can-be"></a>
## 4.5 可以作为排序键的内容

| 排序键 | 是否允许 | 说明 |
|---|---|---|
| 列：`o.getPrice()` | 允许 | |
| 对一路径：`o.getCustomer().getName()` | 允许 | `left join`（必需关联使用 inner join），见下文 |
| `@Lob` 列 | 允许 | Oracle 会拒绝。`DEBUG` 级别 `LQL-5010`，见下文 |
| `@Enumerated(EnumType.STRING)` enum 列 | 允许 | 按名称排序（不是声明顺序）。`DEBUG` 级别 `LQL-5011`，见下文 |
| 算术：`o.getPrice() * 2`、`+`、`-` | 允许 | 见下面的示例 |
| 拓宽转换（`short` 到 `long` 等） | 允许 | 不转换，直接按列排序。见下面的示例 |
| 不使用实体的值：`asc(1)`、捕获的值 | **被拒绝** | 见 [4.6](#46-rules-for-the-lambda-body) |
| 列上的函数：`lower(name)` | 不支持 | |

即使实体类实现了 `Comparable`，lambdaQL 在读取 Lambda 表达式时也会拒绝把它用作排序键。

算术排序键按表达式本身排序。拓宽转换（`(long) o.getStatus()`）在 HQL 中消失，按列排序。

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

**关联路径使用 `left join`。** HQL 中的简单路径 `order by o.customer.name` 在三种数据库上都会变成 inner join，没有客户的订单会消失。
lambdaQL 改为添加 `left join`。没有客户的订单也留在结果中。这类订单的 `j1.name` 为 NULL，因此在 `asc` 中排在最前。

<!-- region: SortQueryTest.java#sort-path -->
```java
RenderedQuery q = qb.from(Order.class)
        .orderBy(o -> asc(o.getCustomer().getName()).asc(o.getId()))
        .toHql();
// a path used only for sorting is a LEFT JOIN: the order without a customer stays
assertEquals("select e0 from Order e0 left join e0.customer j1 order by j1.name asc nulls first, e0.id asc", q.hql());
```

**各数据库的 SQL**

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

**必需关联使用 inner join。** 用 `optional = false` 映射的关联（例如 `@ManyToOne(optional = false)`）目标总是存在，因此 inner join 不会丢失行。
如果前一步是可选关联，或者路径从用 `leftJoin` 连接的实体开始，必需关联也是 `left join`。这是为了保留前一步没有目标的行。
所以即使路径只用于排序或 select，这类关联也使用 `join`。其他关联像上面一样使用 `left join`。
路径中所有关联步骤都是必需的且值不能为 NULL 时，排序也不加 `nulls first/last`。

示例实体 `OrderLine` 的 `@ManyToOne(optional = false) Order order`：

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

**`@Lob` 列的排序。** 在 `orderBy`、`distinct`、`groupBy` 中使用 `@Lob` 列时，H2 和 MariaDB 会执行，但 Oracle 会拒绝（ORA-22848、ORA-22849，实测）。`=` 比较在三种数据库上都可以执行。
lambdaQL 不修改查询，按列和用途各以 `DEBUG` 级别记录一次 `LQL-5010`。

`OrderLine.memo` 是 `@Lob`：

<!-- region: MappingRulesTest.java#lob -->
```java
// memo is @Lob: H2 and MariaDB sort and group it, Oracle rejects it (ORA-22848, ORA-22849).
// lambdaQL keeps the query and logs LQL-5010 at DEBUG
qb.from(OrderLine.class).orderBy(l -> asc(l.getMemo())).toHql();
qb.from(OrderLine.class).groupBy(l -> l.getMemo()).select(l -> l.getMemo()).toHql();
qb.from(OrderLine.class).select(l -> l.getMemo()).distinct().toHql();
```

**`EnumType.STRING` enum 的排序。** 用 `@Enumerated(EnumType.STRING)` 映射的 enum 列，数据库按常量**名称**的字符串顺序排序。Java 的 enum 比较按声明顺序，因此结果顺序可能不同。
lambdaQL 不修改查询，按列以 `DEBUG` 级别记录一次 `LQL-5011`。`ORDINAL`（或没有 `@Enumerated`）按声明顺序排序，因此不记录。

<!-- region: MappingRulesTest.java#enum-string-sort -->
```java
// kind is @Enumerated(EnumType.STRING): the database sorts by name, Java by declaration order (LQL-5011, DEBUG)
assertEquals("select e0 from Order e0 order by e0.kind asc nulls first",
        qb.from(Order.class).orderBy(o -> asc(o.getKind())).toHql().hql());
```

别名与 `where` 共用。如果 `where` 已经 join 了同一路径，排序就使用该 join。
下面的条件只在有客户的订单上为真，所以这个 join 是 inner join，没有客户的订单已经被排除（见 [3.13](03-where.md#313-association-paths)）。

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

**各数据库的 SQL**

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

示例代码：[`ManualJavaSortTest.java`](https://github.com/lambdaql/lambdaql/blob/main/query/src/test/java/org/lambdaql/query/ManualJavaSortTest.java)（`sort-arith`）、[`SortQueryTest.java`](https://github.com/lambdaql/lambdaql/blob/main/query/src/test/java/org/lambdaql/query/SortQueryTest.java)（`sort-path`、`sort-path-where`）、[`MappingRulesTest.java`](https://github.com/lambdaql/lambdaql/blob/main/query/src/test/java/org/lambdaql/query/MappingRulesTest.java)（`required-association`、`lob`、`enum-string-sort`）。

<a id="46-rules-for-the-lambda-body"></a>
## 4.6 Lambda 表达式主体的规则

主体必须是**单个排序键，或 `By` 函数的简单调用链**。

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

lambdaQL 在调用 `orderBy` 时检查这一点，并抛出 `LambdaQLException`（例如，按条件选择的排序函数为 `LQL-2023`，不使用实体的排序键为 `LQL-3031`）。
所有排序键都必须使用实体。只由常量或捕获值构成的排序键会被拒绝。
排序键值中的三元运算符（`asc(o.isActive() ? 0 : 1)`）会变成 `case when`（见 [3.11](03-where.md#311-values-chosen-by-a-condition)）。

<!-- region: CaseWhenTest.java#case-sort -->
```java
// active orders first, then by price
OrderedSelectQuery<Order> q = qb.from(Order.class).orderBy(o -> asc(o.isActive() ? 0 : 1).asc(o.getPrice())).limit(10);
assertEquals("select e0 from Order e0 order by case when e0.active = true then 0 else 1 end asc, e0.price asc, e0.id asc",
        q.toHql().hql());
```

如果需要在运行时改变方向，请用变量传入：`sort(key, dir)`。如果需要改变排序键本身，请在普通 Java 代码的两个分支中分别构建查询。

示例代码：[`ManualJavaSortTest.java`](https://github.com/lambdaql/lambdaql/blob/main/query/src/test/java/org/lambdaql/query/ManualJavaSortTest.java)（`sort-body`）、[`CaseWhenTest.java`](https://github.com/lambdaql/lambdaql/blob/main/query/src/test/java/org/lambdaql/query/CaseWhenTest.java)（`case-sort`）。

<a id="47-order-of-calls"></a>
## 4.7 调用顺序

查询按 `from(...).where(...).orderBy(...).limit(...).offset(...)` 的顺序编写。
不使用 `orderBy` 而只使用 `limit` 或 `offset` 时，不会加上 `order by`（见 [4.8](#48-paging)）。

<a id="48-paging"></a>
## 4.8 分页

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

`limit` 和 `offset` 不写入 HQL，而是传给 Hibernate（`setMaxResults` / `setFirstResult`）。排序键中没有 id，所以 lambdaQL 添加了 `e0.id asc`（见[下一节](#tie-breaker-automatic-id)）。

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

**各数据库的 SQL**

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

分页 SQL 因数据库而异。H2 和 Oracle 得到 `offset ? rows fetch first ? rows only`，MariaDB 得到 `limit ?,?`。没有 offset 时，只写 `fetch first ? rows only` 或 `limit ?`（见下面的 `page-only`）。

`limit` 和 `offset` 接受 0 以上的值。传入负数会抛出 `IllegalArgumentException`。

lambdaQL 不在 HQL 中写 `LIMIT`。Hibernate 为各数据库写出正确的 SQL。

| 数据库 | SQL |
|---|---|
| H2 | `offset ? rows fetch first ? rows only` |
| MariaDB | `limit ?, ?` |
| Oracle | `offset ? rows fetch first ? rows only` |

**没有 `orderBy` 的分页。** 不调用 `orderBy` 而调用 `limit` 和 `offset` 时，不加 `order by`。哪一行出现在哪一页由数据库决定。要稳定地分页，请使用 `orderBy`。

<!-- region: SortQueryTest.java#page-only -->
```java
// paging without orderBy: no order by, so which rows come is up to the database; use orderBy for stable pages
RenderedQuery q = qb.from(Order.class).where(o -> o.isActive()).limit(2).toHql();
assertEquals("select e0 from Order e0 where e0.active = true", q.hql());
```

**各数据库的 SQL**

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

**第一行与总数。**

- `orderBy(...).first()` 以 `Optional` 返回该顺序中的第一行。只读取一行。`offset` 会保留：`orderBy(...).offset(1).first()` 返回第二行。
- `count()` 统计满足条件的全部行。在分页界面中，请把 where 阶段的查询保存在变量中。在该变量上调用 `count()` 得到总数，再调用 `orderBy(...).limit(...).toList()` 得到当前页。

详情见[获取结果](02-getting-started.md#getting-the-result)。

<a id="tie-breaker-automatic-id"></a>
### 决胜键（自动添加 `id`）

上面 HQL 的末尾有 lambdaQL 添加的 `e0.id asc`。原因如下。

- 多行可能有相同的 `status` 或 `price`。数据库可以按**任意顺序**返回这些行。Oracle 实际上就是这样（已测量）。
- 这样第 2 页和第 3 页可能出现同一行两次，或者漏掉某行。

规则：**同时使用 `orderBy` 和分页且排序键中没有 id 时，lambdaQL 把根实体的 `@Id asc` 添加为最后一个排序键。**

- 只添加一次。排序键中已有 id 时（例如 `desc(o.getId())`）不添加。
- 排序键中有主实体的唯一且不能为 NULL 的列时不添加。`nullable = false` 的 `@Column(unique = true)`、Hibernate `@NaturalId`、`@Id` 属于这种情况，因为仅凭这个排序键就能确定所有行的顺序。
  可以为 NULL 的唯一列不属于这种情况，因为 NULL 可能出现在多行中。
- 没有 `orderBy`，或没有 `limit` 和 `offset` 时，不添加任何内容。
- 有显式 join（`join`、`leftJoin`、`crossJoin`）时，也按 join 顺序添加所有被 join 实体的 id（见 [6.8](06-select-group.md#68-explicit-joins)）。

`OrderLine.code` 是 `@Column(unique = true, nullable = false)`：

<!-- region: MappingRulesTest.java#unique-key -->
```java
// code is @Column(unique = true, nullable = false): it orders every row, so paging adds no id tie-breaker
assertEquals("select e0 from OrderLine e0 order by e0.code asc",
        qb.from(OrderLine.class).orderBy(l -> asc(l.getCode())).limit(2).toHql().hql());
// a key that is not unique still gets the id tie-breaker
assertEquals("select e0 from OrderLine e0 join e0.order j1 order by j1.price asc, e0.id asc",
        qb.from(OrderLine.class).orderBy(l -> asc(l.getOrder().getPrice())).limit(2).toHql().hql());
```

示例代码：[`ManualJavaSortTest.java`](https://github.com/lambdaql/lambdaql/blob/main/query/src/test/java/org/lambdaql/query/ManualJavaSortTest.java)（`page`）、[`SortQueryTest.java`](https://github.com/lambdaql/lambdaql/blob/main/query/src/test/java/org/lambdaql/query/SortQueryTest.java)（`sort-page`、`page-only`）、[`MappingRulesTest.java`](https://github.com/lambdaql/lambdaql/blob/main/query/src/test/java/org/lambdaql/query/MappingRulesTest.java)（`unique-key`）。

<a id="keyset-paging"></a>
### keyset 分页（`after`、`before`）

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

**各数据库的 SQL**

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

`after(row)` 返回该行之后的行。lambdaQL 从该行读取排序键的值来构造条件。

- 与 `offset` 不同，它不会读取并丢弃前面的行，因此后面的页与前面的页开销相同。
- 即使前面增加或删除了行，下一页的行也不会移位。
- 用于决胜的 id（[上文](#tie-breaker-automatic-id)）会作为最后一个键加入，因此每一行的位置都是唯一确定的。
- 第一个键不能为 NULL 时，条件以 `e0.price >= :p1 and (...)` 开头。数据库可以用第一个键的索引做范围读取。
- `limit` 和 `offset` 从该位置之后开始应用。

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

**各数据库的 SQL**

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

`before(row)` 返回该行之前的行。在 SQL 中按相反的顺序读取，结果按原来的查询顺序返回。
`offset` 从该行开始反向计数。`first()` 是该行之前的行中按查询顺序的第一行。

**用值指定位置。** 像请求参数那样得到的是值而不是行时，使用 `afterKeys` 和 `beforeKeys`。
按顺序为每个排序键传入一个值。排序键中没有 id 时，最后传入 id。连接查询则在其后按连接顺序传入被连接实体的 id。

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

`select` 的结果中没有可以读取值的行，因此只能使用 `afterKeys` 和 `beforeKeys`。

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

**NULL 键。** NULL 也是顺序中的一个位置。在 `asc` 中 NULL 排在最前，因此所有值都在 NULL 之后。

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

**各数据库的 SQL**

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

以下情况会报错：

- 没有 `orderBy` 时抛出 `IllegalStateException`（`LQL-4049`）。
- 值的个数与排序键的个数不同时抛出 `IllegalArgumentException`（`LQL-4050`）。
- 能从行中读取的键只有主实体的路径。函数或计算表达式的键、被连接实体的键，请用 `afterKeys`、`beforeKeys` 传入值（`LQL-4051`）。
  经过延迟加载关联的键（`o.getCustomer().getName()`）在持久化上下文关闭后也无法读取（`LQL-4051`）。
- 在派生表或 CTE 的查询中不能使用 `before` 和 `beforeKeys`（`LQL-4052`）。可以使用 `after` 和 `afterKeys`。

示例代码：[`KeysetPagingTest.java`](https://github.com/lambdaql/lambdaql/blob/main/query/src/test/java/org/lambdaql/query/KeysetPagingTest.java)（`keyset-after`、`keyset-before`、`keyset-keys`、`keyset-values`、`keyset-nulls`）。

<a id="49-strings-and-special-values"></a>
## 4.9 字符串与特殊值

- 字符串顺序遵循数据库排序规则（collation）。MariaDB `_ci` 忽略大小写。Oracle 使用 `NLS_SORT`，它跟随 JVM 区域设置（例如 `de_DE` 是德语顺序）。Oracle 建议使用 `NLS_SORT=BINARY`。
- Oracle 把 `''` 存为 NULL，因此空字符串按 NULL 排序。
- `NaN` 在各数据库中的排序位置不同。

<a id="410-reusable-and-external-sorts"></a>
## 4.10 可重用排序与外部排序

**`SortSpec`：可以保存的排序。** `SortSpec` 是保存在变量或字段中、供多个查询使用的排序。
用 `SortSpec.of(Order.class, o -> desc(...))` 创建。Lambda 表达式与 `orderBy(o -> ...)` 的 Lambda 表达式相同，因此适用同样的规则（见 [4.6](#46-rules-for-the-lambda-body)）。
然后传给 `orderBy(spec)`。

- `SortSpec` 不可变。`then()` 和 `reversed()` 返回新的 spec。因此一个 spec 可以被多个查询和线程安全地共用，例如可以放在 `static final` 字段中。
- lambdaQL 在 spec 用于 `orderBy` 时检查 Lambda 表达式。每个 Lambda 表达式只分析一次。
- 捕获的值是 Lambda 表达式创建那一刻的值。`static final` 字段中的 spec 一直保持该值。如果需要在运行时改变方向，请使用 `orderBy(o -> sort(key, dir))`（见 [4.3](#43-direction)）。
- `orderBy(spec)` 之后也可以分页：`limit`、`offset`、`toList()`、`first()`。

<!-- region: SortQueryTest.java#sort-spec -->
```java
// keep it, for example as a static final field, and use it in many queries
SortSpec<Order> byDescription = SortSpec.of(Order.class, o -> desc(o.getDescription()).asc(o.getId()));
RenderedQuery q = qb.from(Order.class).where(o -> o.isActive()).orderBy(byDescription).toHql();
assertEquals("select e0 from Order e0 where e0.active = true order by e0.description desc nulls last, e0.id asc", q.hql());
```

**各数据库的 SQL**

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

SQL 与用 `orderBy(o -> ...)` 编写同一排序时相同。Oracle 的 `desc` 默认值相反，因此加上 `nulls last`（见 [4.4](#44-null-ordering-is-the-same-on-every-database)）。

**`then()`：在已有排序键之后添加排序键。** `a.then(b)` 先按 `a` 的排序键排序，值相同的行再按 `b` 的排序键排序。
`then()` 接受另一个 `SortSpec` 或排序 Lambda 表达式。

示例实体中 `status` 和 `price` 不能为 NULL，所以没有 `nulls` 部分：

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

**各数据库的 SQL**

<!-- sql: sort-spec-then -->
```sql
-- H2, MariaDB, MySQL, PostgreSQL, Oracle (same)
select …
from orders o1_0
order by o1_0.status,o1_0.price desc
```

**`reversed()`：反转所有排序键。** `spec.reversed()` 反转所有排序键。NULL 位置也一起反转：`asc`（NULL 在前）变成 `desc`（NULL 在后）。因此整个行顺序正好颠倒。
这与 `Direction.reversed()` 相同（见 [4.3](#43-direction)）。`spec.reversed().reversed()` 回到原来的顺序。

<!-- region: SortQueryTest.java#sort-spec-reversed -->
```java
SortSpec<Order> spec = SortSpec.of(Order.class, o -> asc(o.getDescription()).asc(o.getId()));
// every key is reversed, the NULL position too: asc nulls first -> desc nulls last
assertEquals("select e0 from Order e0 order by e0.description desc nulls last, e0.id desc",
        qb.from(Order.class).orderBy(spec.reversed()).toHql().hql());
```

**各数据库的 SQL**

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

H2 和 MariaDB 在 `desc` 中已经把 NULL 放在后面，因此不写额外语法。Oracle 加上 `nulls last`。

**`SortSpec.ofPath`：用属性名创建排序。** 排序键有时以字符串形式从代码外部传入。Spring `Sort` 就是一例，Spring 模块用 `ofPath` 转换 Spring `Sort`（见 [12.5](12-spring-data-jpa.md#125-spring-sort-and-pageable)）。
`SortSpec.ofPath(Order.class, "customer.name", Direction.DESC)` 用属性路径和 `Direction` 创建 spec。

- 路径是用 `.` 连接属性名的字符串。每一部分都必须是持久化属性：中间是对一关联或嵌入值，末尾是基本值。
- 其他路径是错误（把 spec 传给 `orderBy` 时抛出 `IllegalArgumentException`）。因此字符串不会被转换成其他 HQL。
- 允许的名称由持久化单元的排序策略决定（见下面的[排序策略](#sort-policy)）。
  既没有策略也没有 `@Sortable` 字段时，接受**任何**持久化属性，lambdaQL 记录 `LQL-5003`（默认级别为 `INFO`）。
- 关联路径与排序 Lambda 表达式一样使用 `left join`（必需关联使用 inner join）。可以用 `then()` 连接 `ofPath` spec 和 Lambda 表达式 spec。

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
### 排序策略：允许的外部名称

**已实现**。

来自代码外部的排序名称（请求参数、Spring `Sort` 或 `Pageable`）可以指向任何持久化属性。
**排序策略**决定允许哪些名称。

- `SortRules<T>` 是一个实体的允许名称列表。每一列用 Lambda 表达式指定。
- `SortPolicy` 保存各实体的规则和模式（`SortMode`）。每个 `EntityManagerFactory`（即每个持久化单元）注册一个策略。使用该工厂的所有 `QueryBuilder` 和 repository 都使用这个策略。
- 在实体字段上加 `@Sortable`，无需代码即可指定规则（见下面的 [`@Sortable` 规则](#rules-from-sortable)）。

一个实体的规则按以下顺序只从**一个**地方获取：策略中的 `SortRules`（代码或 Spring `SortPolicy` bean）、Spring Boot 属性 `lambdaql.sort.*`（见 [12.5](12-spring-data-jpa.md#sort-policy-with-spring)）、实体的 `@Sortable` 字段。
不会合并两个地方的规则。

**检查对象。** 只检查由字符串创建的排序：`SortSpec.ofPath`，以及 Spring `Sort` 或 `Pageable`（Spring 模块使用 `ofPath`，见 [12.5](12-spring-data-jpa.md#sort-policy-with-spring)）。
排序 Lambda 表达式（`orderBy(o -> ...)`、`SortSpec.of`）是开发者的代码，因此不检查。

| 规则 | 允许的外部名称 |
|---|---|
| `allow(o -> o.getPrice())` | `price`（列的路径） |
| `allow(o -> o.getCustomer().getName())` | `customer.name`。经过关联的路径只有这样明确指定时才允许 |
| `alias("newest", o -> o.getUpdateAt())` | `newest`。排序依据是 `updateAt`。此时路径 `updateAt` 本身**不是**外部名称，因此不会向客户端暴露属性名 |

规则必须是实体的列。
其他排序键在第一次使用规则时以 `LQL-4041` 被拒绝。

<!-- region: ManualJavaSortTest.java#rule-not-column -->
```java
// a rule that is not a column of the entity is rejected when the rules are first used
SortPolicy.register(emf, SortPolicy.of(SortMode.STRICT,
        SortRules.of(Order.class).allow(o -> o.getPrice() * 2)));
LambdaQLException e = assertThrows(LambdaQLException.class,
        () -> qb.from(Order.class).orderBy(SortSpec.ofPath(Order.class, "price", Direction.ASC)).toHql());
assertEquals("LQL-4041", e.code());
```

| `SortMode` | 对规则不允许的名称的处理 |
|---|---|
| `OFF` | 执行排序，不检查 |
| `INFO` | 执行排序，并按实体和名称各以 `INFO` 级别记录一次 `LQL-5003`。每个策略最多记录 1,000 个名称。**这是默认值：**没有注册策略时使用 `INFO`，规则只来自 `@Sortable` |
| `WARN` | 与 `INFO` 相同，只是日志级别为 `WARN` |
| `STRICT` | 以 `SortNotAllowedException`（`LQL-4040`）拒绝。既没有规则也没有 `@Sortable` 字段的实体会拒绝所有名称 |

因此，在注册策略之前，每个 `@Sortable` 不允许的外部排序名称都会按实体记录一次 `LQL-5003`。
要拒绝未知名称，请以 `STRICT` 注册策略；要关闭检查，请以 `OFF` 注册策略。

| 方法 | 功能 |
|---|---|
| `SortPolicy.of(mode, rules...)` | 用模式和各实体的规则创建策略 |
| `SortPolicy.register(emf, policy)` | 注册持久化单元的策略。替换之前的策略 |
| `SortPolicy.unregister(emf)` | 移除策略。恢复默认值（`INFO`，只使用 `@Sortable` 规则） |
| `SortPolicy.find(emf)` | 返回已注册的策略（`Optional`） |
| `SortPolicy.effective(emf)` | 返回正在生效的策略。没有注册策略时返回默认值 |

在 Spring Boot 中，请定义 `SortPolicy` bean，而不是调用 `register`（见 [12.5](12-spring-data-jpa.md#sort-policy-with-spring)）。

<!-- region: SortPolicyTest.java#rules -->
```java
SortRules<Order> orderRules = SortRules.of(Order.class)
        .allow(o -> o.getPrice())                        // the name "price"
        .allow(o -> o.getCustomer().getName())           // an association path: allowed only when listed
        .alias("newest", o -> o.getUpdateAt());          // the outside name "newest" sorts by updateAt
```

把规则放入策略，并注册到持久化单元。

<!-- region: SortPolicyTest.java#strict -->
```java
SortPolicy.register(emf, SortPolicy.of(SortMode.STRICT, orderRules));
```

下面示例中的 `hql(name, direction)` 是示例的辅助方法。
它返回 `qb.from(Order.class).orderBy(SortSpec.ofPath(Order.class, name, direction)).toHql().hql()`。

<!-- region: SortPolicyTest.java#allowed -->
```java
assertEquals("select e0 from Order e0 order by e0.price asc", hql("price", Direction.ASC));
assertEquals("select e0 from Order e0 left join e0.customer j1 order by j1.name asc nulls first", hql("customer.name", Direction.ASC));
// the alias: the client sends "newest", lambdaQL sorts by updateAt
assertEquals("select e0 from Order e0 order by e0.updateAt desc nulls last", hql("newest", Direction.DESC));
```

`STRICT` 模式：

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
**`@Sortable` 规则。** 在实体的字段或 getter 上标注 `@org.lambdaql.Sortable` 也会成为规则。

| 注解 | 允许的外部名称 |
|---|---|
| 字段 `name` 上的 `@Sortable` | `name` |
| 字段 `grade` 上的 `@Sortable("level")` | `level`。排序依据是 `grade`（别名） |
| 关联字段 `customer` 上的 `@Sortable(path = "name")` | `customer.name` |

- lambdaQL 只读取 `from(...)` 中指定的实体上的注解。其他实体上的注解不会允许关联路径，因此请在关联字段上指定 `path`。
- 只有策略中没有该实体的规则（代码、Spring bean、Spring Boot 属性）时才使用注解。
- 在没有注册策略的默认 `INFO` 模式下也有效。

上面的 `STRICT` 策略只有 `Order` 的规则：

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
**字符串规则。** `allowPath(String...)` 和 `aliasPath(name, path)` 以字符串接收属性路径。它们用于配置文件，[12.5](12-spring-data-jpa.md#sort-policy-with-spring) 中的 Spring Boot 属性使用这种形式。
路径在第一次使用规则时与实体对照。在代码中请使用 Lambda 表达式形式 `allow` 和 `alias`。

<!-- region: SortPolicyTest.java#string-paths -->
```java
// the string forms used by configuration files (lambdaql.sort.allow / lambdaql.sort.alias)
SortPolicy.register(emf, SortPolicy.of(SortMode.STRICT,
        SortRules.of(Order.class).allowPath("price", "customer.name").aliasPath("newest", "updateAt")));
assertEquals("select e0 from Order e0 order by e0.updateAt desc nulls last", hql("newest", Direction.DESC));
assertThrows(SortNotAllowedException.class, () -> hql("description", Direction.ASC));
```

- 检查发生在把 spec 传给 `orderBy` 时，在读取路径之前。
  因此在 `STRICT` 模式下，不在规则中的名称即使不是属性，也会抛出 `SortNotAllowedException`。
- 规则属于一个实体类。同一个类的 `SortRules` 传入两次时，使用最后一个。
- `SortNotAllowedException` 是 `LambdaQLException`（见 [11. 错误与语言](../11-errors-and-languages.md#exceptions)）。
  lambdaQL 没有 Web 依赖。HTTP 400 响应示例见 [12.5](12-spring-data-jpa.md#sort-policy-with-spring)。

外部字符串中的名称和方向请分别读取：方向用 `Direction.parse`（见 [4.3](#43-direction)），名称用 `SortSpec.ofPath`。

示例代码：[`SortQueryTest.java`](https://github.com/lambdaql/lambdaql/blob/main/query/src/test/java/org/lambdaql/query/SortQueryTest.java)（`sort-spec`、`sort-spec-then`、`sort-spec-reversed`、`sort-spec-path`）、[`ManualJavaSortTest.java`](https://github.com/lambdaql/lambdaql/blob/main/query/src/test/java/org/lambdaql/query/ManualJavaSortTest.java)（`rule-not-column`）、[`SortPolicyTest.java`](https://github.com/lambdaql/lambdaql/blob/main/query/src/test/java/org/lambdaql/query/SortPolicyTest.java)（`rules`、`strict`、`allowed`、`rejected`、`warn`、`annotation`、`string-paths`）。

<a id="411-sorting-inside-subqueries"></a>
## 4.11 子查询内部的排序

子查询内部的排序只有与 `limit` 一起使用时（top-1 或 top-N）才保留。
没有 `limit` 时排序不影响结果，因此 lambdaQL 删除排序并记录警告。
见 [5. 子查询](05-subquery.md#59-sorting-inside-a-subquery)。

<a id="412-rules-summary-s1-to-s14"></a>
## 4.12 规则汇总（S1~S14）

| # | 规则 | 状态 |
|---|---|---|
| S1 | 排序是一个 Lambda 表达式：单个排序键（`o -> o.getPrice()`，可选 `Direction`）或用 `By` 的函数构成的排序键（`o -> desc(...)`）。join 时为 `(o, c) -> ...` | 已实现。join 写法 `(o, c) -> ...` 也已实现 |
| S2 | 排序键必须使用实体的值。实体本身不能作为排序键 | 已实现 |
| S3 | 方向由 `asc` / `desc` 或 `sort(key, Direction)` 决定。`asc(key)`/`desc(key)`（`ASC`/`DESC`）使用 NULL 策略，`asc(key, Nulls.X)`、`desc(key, Nulls.X)`、`*_NULLS_*` 按写法使用 | 已实现 |
| S4 | 主体只能是单个排序键或 `By` 函数的简单调用链。不能用 `if`、三元运算符选择排序函数，也不能用循环。排序键值中的三元运算符变成 `case when` | 已实现 |
| S5 | 每个查询只能调用一次 `orderBy`。`orderBy` 之后不能调用 `where`。`limit` 之后不能调用 `orderBy` | 已实现 |
| S6 | 用 `SortSpec`（`of`、`ofPath`、`then`、`reversed`、`orderBy(spec)`）重用。外部字符串由持久化单元的排序策略（`SortRules`、`SortPolicy`、`SortMode`，见 [4.10](#sort-policy)）检查 | 已实现 |
| S7 | 排序键：列、对一路径、`+ - *`、拓宽转换。排序键值中的三元运算符变成 `case when` | 已实现 |
| S8 | 只在 `orderBy` 中使用的关联路径使用 `left join`，因此没有关联的行也会保留。必需关联（`optional = false`）不会丢失行，因此使用 inner join（A4）。`where` 中使用同一路径时，排序使用 `where` 的 join | 已实现 |
| S9 | 同时使用 `orderBy` 和分页且排序键中没有 id 时，添加根实体的 `@Id asc`。没有 `orderBy` 时不加 `order by`。排序键中有唯一且不能为 NULL 的列（`unique = true` 且 `nullable = false`、`@NaturalId`）时不添加（A5） | 已实现（根实体 id 和显式 join 实体的 id） |
| S10 | 分析结果按 Lambda 表达式缓存。捕获的 `Direction` 每次调用时读取 | 已实现 |
| S11 | Spring `Sort.Order` 与 `Direction` 一一对应（Spring 模块，见 [12.5](12-spring-data-jpa.md#125-spring-sort-and-pageable)）。属性名经过排序策略检查，别名按原样传递 | Spring `Sort` 已实现（不支持 `ignoreCase`）。与排序策略一起使用也可以 |
| S12 | join 查询使用相同的形式：从 `(o, c) -> ...` 到 10 个实体 | 已实现（见 [6.8](06-select-group.md#68-explicit-joins)） |
| S13 | 在所有排序写法中，方法引用都可以作为单个排序键使用。能编译但含义错误的方法引用会被拒绝（见 [9. Java 说明](09-java-notes.md#99-method-references)） | 已实现（getter 引用） |
| S14 | 子查询排序：有 `limit` 时保留，没有时删除并发出警告。数据库差异由 lambdaQL 处理（见第 5 章） | 已实现 |

<a id="413-fetching-associations"></a>
## 4.13 一并读取关联（`fetch`）

`fetch(path)` 在同一次执行中一并读取结果实体的关联。
逐行读取延迟加载（`LAZY`）关联时，会多执行与行数相同数量的 SQL（N+1）。用 `fetch` 指定的关联在执行查询时预先读取，因此不再有这些 SQL，并且在持久化上下文关闭之后也可以读取。

<!-- region: FetchQueryTest.java#fetch-to-one -->
```java
// read the orders and their customers with one query (left join fetch)
List<Order> orders = qb.from(Order.class)
        .fetch(o -> o.getCustomer())
        .toList();
List<String> names = orders.stream().map(o -> o.getCustomer().getName()).toList();   // no query per order
```

**各数据库的 SQL**

<!-- sql: fetch-to-one -->
```sql
-- H2, MariaDB, MySQL, PostgreSQL, Oracle (same)
select o1_0.id,o1_0.active,o1_0.city,o1_0.zip,o1_0.cnt,o1_0.create_at,o1_0.cust_name,c1_0.id,c1_0.grade,c1_0.name,o1_0.description,o1_0.image,o1_0.kind,o1_0.price,o1_0.product_id,o1_0.status,o1_0.tex,o1_0.total,o1_0.update_at
from orders o1_0
left join customers c1_0 on c1_0.id=o1_0.customer_id
```

HQL 是 `select e0 from Order e0 left join fetch e0.customer j1`。select 列表中同时包含客户的列（`c1_0.id`、`c1_0.grade`、`c1_0.name`）。

路径规则如下。

- 路径是从实体参数开始的 getter 链（`o -> o.getCustomer()`、`o -> o.getCustomer().getOrders()`）。也可以使用 getter 引用（`Order::getCustomer`）。
- 中间的步骤都必须是 to-one 关联。最后一步是 to-one 关联或集合。
- 不能使用在集合之后继续延伸的路径（`c -> c.getOrders()` 的下一步）。
- 多个路径通过连续调用 `fetch` 来指定。多次指定同一路径时只读取一次。
- 集合路径 `o -> o.getCustomer().getOrders()` 也会一并读取前面的部分 `o.getCustomer()`。
- 无论在 `where`、`orderBy`、`limit` 的哪个阶段调用 `fetch`，都会应用到执行中。
- `fetch` 会修改被调用的查询对象。它与提示一样和前面的阶段共享，因此以后把同一个基础查询再用于只包含值的 `select` 或 `groupBy` 时，会产生 `LQL-3075` 或 `LQL-3076`。

<a id="fetch-execution-and-sql-count"></a>
### 执行方式与 SQL 数量

| 路径的终点 | 执行 | SQL 数量 |
|---|---|---|
| to-one 关联 | 在主查询中加上 `left join fetch`。条件或排序连接了同一路径时，加在该连接上。 | 1 |
| 集合 | 在主查询之后收集集合的所有者实体，执行 `select x from Customer x left join fetch x.orders where x in :owners`。 | 主查询 1 + 每个集合路径 1（以 500 个所有者为单位） |

只在 `fetch` 中使用的 to-one 路径是 `left join`，因此没有关联的行（没有客户的订单）也留在结果中。

在条件中使用同一路径时，会在条件的 inner join 上加 `fetch`。别名只有一个。

<!-- region: FetchQueryTest.java#fetch-where-join -->
```java
// the condition joins the customer with an inner join, and the fetch uses that join (one alias, no left join)
SelectQuery<Order> query = qb.from(Order.class)
        .where(o -> o.getCustomer().getName().equals("Kim"))
        .fetch(o -> o.getCustomer());
assertEquals("select e0 from Order e0 join fetch e0.customer j1 where j1.name = 'Kim'", query.toHql().hql());
```

**各数据库的 SQL**

<!-- sql: fetch-where-join -->
```sql
-- H2, MariaDB, MySQL, PostgreSQL, Oracle (same)
select o1_0.id,o1_0.active,o1_0.city,o1_0.zip,o1_0.cnt,o1_0.create_at,o1_0.cust_name,c1_0.id,c1_0.grade,c1_0.name,o1_0.description,o1_0.image,o1_0.kind,o1_0.price,o1_0.product_id,o1_0.status,o1_0.tex,o1_0.total,o1_0.update_at
from orders o1_0
join customers c1_0 on c1_0.id=o1_0.customer_id
where c1_0.name='Kim'
```

集合路径会在主查询之后再执行一个查询。下面的示例无论有多少客户，都执行 2 条 SQL。

<!-- region: FetchQueryTest.java#fetch-collection -->
```java
// read the customers, then the orders of all of them with one more query (not one query per customer)
List<Customer> customers = qb.from(Customer.class)
        .fetch(c -> c.getOrders())
        .orderBy(c -> asc(c.getId()))
        .toList();
```

集合查询的行为如下。

- 所有者从结果行中获取。如果是根实体的集合，则为行的实体；如果是 to-one 之后的集合，则为沿路径到达的实体。
- 排除为 null 的所有者。在多行中出现的所有者按同一性（identity）只传递一次。
- 所有者超过 500 个时，每 500 个执行一个查询。这是因为 Oracle 的 IN 列表限制为 1000 个，SQL Server 的参数限制为 2100 个。
- 不使用查询结果。Hibernate 会填充持久化上下文中所有者实体的集合。
- 实体集合（`@OneToMany`）、`@ElementCollection` 列表和 `Map` 集合以相同方式读取。

不在主查询中对集合做 `join fetch` 的原因如下。

- 一个所有者出现在结果的多行中时，`List` 集合的元素会重复。在订单列表中用一个查询对 `o.customer.orders` 做 `join fetch` 时，有 2 个订单的客户读到 3 个，有 3 个订单的客户读到 5 个，加上 `distinct` 也一样（在 H2、Hibernate 7.4 和 6.6 上实测）。
- 与分页一起使用时，Hibernate 会读取所有行，然后在内存中截取页。Hibernate 以警告 `HHH90003004` 提示这种行为，lambdaQL 没有对其进行测量。

<a id="fetch-and-paging"></a>
### 分页与结果函数

- to-one `fetch` 不增加行数。`limit`、`offset`、`first()`、`one()`、keyset（`after`、`before`）、决胜用的 id（[4.8](#tie-breaker-automatic-id)）都与没有 `fetch` 时相同。
- 集合 `fetch` 先确定主查询的页，然后只针对该页的所有者执行集合查询。`limit(2)` 返回 2 个客户，并读取这两个客户的所有订单。
- `one()` 带有集合 `fetch` 且有 2 行以上时，会在读取两行的集合之后抛出 `NonUniqueResultException`。只有在出错的情况下才会多执行一个查询。
- `count()` 和 `exists()` 忽略 `fetch`，因为结果相同。

<a id="fetch-in-select"></a>
### 与 `select` 一起使用

`select` 包含实体时（实体本身、关联路径、接收实体的 record），可以用 `fetch` 读取该实体的关联。`fetch` 在 `select` 之前调用。

<!-- region: FetchQueryTest.java#fetch-projection -->
```java
// the record holds the customer entity: its orders are read with one more query, before the records are made
List<OrderView> views = qb.from(Order.class)
        .fetch(o -> o.getCustomer().getOrders())
        .select(o -> new OrderView(o.getId(), o.getCustomer()))
        .toList();
```

- `fetch` 路径必须经过所选的实体。在上面的示例中，所选的 `o.getCustomer()` 是路径 `o.getCustomer().getOrders()` 的前面部分。
- 所选实体之后的路径是集合时，在创建 record 之前执行集合查询。同一实体出现在多行或多列中时，也只传递一次。
- 所选实体之后的路径是 to-one 时，在该实体上加 `join fetch`，用同一个查询读取。
- 所选实体与整个路径相同时（`fetch(o -> o.getCustomer())` 与 `select(o -> o.getCustomer())`），实体已经被读取，因此没有额外工作。

<!-- region: FetchQueryTest.java#fetch-projection-to-one -->
```java
// the record holds the order entity: its customer is read by the same query (a fetch join on the order)
List<ItemView> views = qb.from(Item.class)
        .fetch(i -> i.getOrder().getCustomer())
        .select(i -> new ItemView(i.getId(), i.getOrder()))
        .toList();
```

这个查询的 HQL 是 `select e0.id, j1 from Item e0 left join e0.order j1 left join fetch j1.customer j2`，SQL 只有一条。
所选的订单是 `left join` 别名，因此没有订单的明细也会保留（[6.8 关联路径上的实体](06-select-group.md#select-association)）。使用 `fetch` 时，结果行也与没有 `fetch` 时相同。

<a id="fetch-in-join-queries"></a>
### 显式连接查询

在显式连接查询（[6.8](06-select-group.md#68-explicit-joins)）中，`fetch` Lambda 接收该阶段的所有实体参数。路径可以从任意一个参数开始。

<!-- region: FetchQueryTest.java#fetch-join -->
```java
// the fetch lambda gets all entities of the join; the result is the main entity, so the path starts at o
List<Order> orders = qb.from(Order.class)
        .join(Customer.class, (o, c) -> o.getCustomer() == c)
        .where((o, c) -> c.getName().equals("c2"))
        .fetch((o, c) -> o.getCustomer())
        .toList();
```

- `toList()` 的结果是主实体（`o`），因此路径从 `o` 开始。
- 从被连接实体（`c`）开始的路径，用于以 `select((o, c) -> ...)` 把 `c` 放入结果的情况。结果中没有 `c` 时会报错（`LQL-3075`）。
- 在 `join` 之前调用的 `fetch` 也会应用到连接查询。在 `join` 之后添加的路径不影响 `join` 之前的查询。

<a id="fetch-entity-manager"></a>
### 持久化上下文与事务

集合 `fetch` 必须在同一个持久化上下文中执行主查询和集合查询。lambdaQL 根据构建器的 `EntityManager` 按以下方式执行。只指定 to-one 时查询只有一个，因此执行方式与没有 `fetch` 时相同。

| 构建器的 `EntityManager` | 执行 |
|---|---|
| `new QueryBuilder(emf)` | 在一个新的 `EntityManager` 中执行两个查询，然后关闭。返回的实体处于游离（detached）状态，集合已填充。 |
| 普通 `EntityManager` | 在该 `EntityManager` 中执行两个查询。不需要事务。 |
| Spring 共享 `EntityManager`，在事务内或绑定了 `EntityManager` 的情况（open-in-view、`SUPPORTS`） | 在绑定的 `EntityManager` 中执行两个查询。返回的实体位于该持久化上下文中，因此在事务内时，对实体的更改会被保存。 |
| Spring 共享 `EntityManager`，没有绑定的 `EntityManager`（事务外） | 在一个新的 `EntityManager` 中执行两个查询，然后关闭。返回的实体处于游离（detached）状态，集合已填充。 |
| 其他每次调用都更换持久化上下文的 `EntityManager` | 如果 `EntityManager.contains` 不能确认主查询的第一个实体，则在新的 `EntityManager` 中重新执行主查询，然后执行集合查询。此时主查询会执行两次。 |

提示与 flush 的规则如下。

- `readOnly()`、`fetchSize(n)`、`hint(...)` 也应用于集合查询。只读查询的集合元素也是只读的。
- entity graph（`jakarta.persistence.fetchgraph`、`loadgraph`）、查询缓存（`org.hibernate.cacheable` 等）、锁（`org.hibernate.lockMode` 等）提示不会传递给集合查询。
  原因是 entity graph 针对主查询的实体，由缓存应答的查询可能不会填充集合，而锁已经由主查询加上。这些理由是实现时的判断依据，未经测量。
- 主查询有 `jakarta.persistence.fetchgraph` 时，给集合查询传入父实体的空 fetch graph。
  集合查询会重新读取父实体，因此没有图时会重新加载父实体的其他 EAGER 关联（实测：在 3 个有 EAGER `@ManyToOne` 的父实体上多出 3 条 select）。
- 不改变 flush 模式。在默认值 `AUTO` 下，尚未 flush 的新元素会在集合查询之前写入，并包含在集合中。

**并发更改。** 如果另一个事务在主查询与集合查询之间更改了集合，集合是集合查询时刻的内容。结果行（页）是主查询时刻的内容。

<a id="fetch-and-tostream"></a>
### 与 `toStream()` 一起使用

- to-one `fetch` 是主查询的连接，因此流也用一个游标读取。要在读取流期间使用关联，请指定 to-one `fetch`（见 [`toStream()`](02-getting-started.md#tostream)）。
- 有集合 `fetch` 时，`toStream()` 与 `toList()` 一样先读取所有行和集合，再以流的形式传递。查询不是在消费流时执行，而是在调用 `toStream()` 时执行；由于不打开游标，因此不需要事务。
- 在游标打开的状态下用同一个 `EntityManager` 执行其他查询时，在事务外流会被关闭（使用默认 fetch size 的 MariaDB 除外），而在 MySQL 流模式下即使在事务内也会失败（在五种数据库、Hibernate 6 和 7 上实测）。因此集合查询在不使用游标读取完所有行之后执行。

<a id="fetch-errors"></a>
### 错误

所有错误都是 `TranslationException`。

| 情况 | 代码 | 时机 |
|---|---|---|
| 最后一步不是关联（`o -> o.getPrice()`、嵌入值） | `LQL-3072` | 调用 `fetch` 时 |
| 不是路径的表达式（实体本身 `o -> o`、计算、条件） | `LQL-3073` | 调用 `fetch` 时 |
| 在集合之后继续延伸的路径 | `LQL-3074` | 调用 `fetch` 时 |
| 结果中没有路径经过的实体：只包含值的 `select`、只包含路径之外实体的 `select`、对连接查询的 `toList()` 使用从被连接实体开始的路径 | `LQL-3075` | 执行、`toHql()` |
| `groupBy` 的结果 | `LQL-3076` | 执行、`toHql()` |

`LQL-3075` 和 `LQL-3076` 不是在调用 `fetch` 或 `select` 时产生，而是在执行查询或调用 `toHql()` 时产生。因为 `fetch` 列表在各阶段之间共享，在 `select` 之后仍可能向前面的阶段添加路径。
`toStream()` 也是执行，因此同样会产生这些错误。

示例代码：[`FetchQueryTest.java`](https://github.com/lambdaql/lambdaql/blob/main/query/src/test/java/org/lambdaql/query/FetchQueryTest.java)（`fetch-to-one`、`fetch-where-join`、`fetch-collection`、`fetch-projection`、`fetch-projection-to-one`、`fetch-join`）。

<a id="414-lazy-others"></a>
## 4.14 延迟其余 EAGER 关联（`lazyOthers()`）

`lazyOthers()` 只读取用 `fetch` 指定的关联，实体中映射为 EAGER 的其余关联在该查询中保持延迟加载。
用于在 EAGER 关联很多的实体模型中，不改变映射而只减轻特定查询的负担。

示例中的 `Crate` 有客户（`@ManyToOne`，没有写 fetch 类型，因此是 EAGER）和标签列表（`@ElementCollection`）。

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

### 读取的关联与 SQL 数量

以 3 个 `Crate` 为准（在 H2、Hibernate 7.4 和 6.6 上实测）。

| 查询 | 读取的关联 | SQL 数量 |
|---|---|---|
| `from(Crate.class).toList()` | 客户（EAGER） | 每个客户增加一条 select |
| `.lazyOthers()` | 无 | 1 |
| `.fetch(客户).lazyOthers()` | 客户（连接） | 1 |
| `.fetch(标签).lazyOthers()` | 标签 | 2（主查询和集合查询） |

- 执行查询时，向主查询传入 JPA 提示 `jakarta.persistence.fetchgraph`。该图是传给 `from` 的实体的图，属性只包含反向一对一。图应用于所有被选择的实体（实测），HQL 不变。
- 用 `fetch` 指定的 to-one 关联通过主查询的连接读取，集合通过集合查询读取。集合查询也让父实体的其他 EAGER 关联保持延迟（见 [4.13](#fetch-entity-manager)）。
- 也应用于包含实体的 `select` 结果和连接查询的结果实体。对只选择值的 `select` 没有效果。
- 也应用于 `toStream()`。
- 无论在 `where`、`orderBy`、`join` 的前后还是在 `select` 之前调用，都应用于整个查询（`select` 或 `groupBy` 之后的查询没有这个方法）。与提示一样，它修改与前面阶段相同的查询对象。

### 反向一对一

反向 `@OneToOne(mappedBy)` 在没有字节码增强（bytecode enhancement）时无法改为延迟加载。
如果放任不管，每行都会执行一条 select（N+1），因此 `lazyOthers()` 把这种关联放入图中，用一个连接读取（实测：3 行时 SQL 从 4 条减少到 1 条）。
反向一对一从 Hibernate 映射模型中判断，因此用 `orm.xml` 映射的反向一对一也会被连接。子类或嵌入对象中的反向一对一、用 `fetch` 读取的实体的反向一对一不会被连接，每行都会执行一条 select。在使用字节码增强的构建中，实际上可以延迟的反向一对一也会被连接。

### 注意事项

- 在事务或 `EntityManager` 关闭之后读取被延迟的关联时，会产生 Hibernate 的 `LazyInitializationException`。使用 EAGER 映射往往是为了避免这个异常，因此请把它用于不使用关联的查询，或在事务内读取关联的查询。
- 列不会减少。没有字节码增强时，会读取实体的所有列（实测）。要减少列，请用 `select(...)` 只选择需要的值。
- 已在持久化上下文中的实体保持其已加载的状态。
- 按照规范，JPA 提供者可以读取比图更多的内容。上述行为是在 Hibernate 7.4 和 6.6 上测量的结果。

### 错误

| 情况 | 代码 | 时机 |
|---|---|---|
| 同时使用 `lazyOthers()` 和 entity graph 提示（`jakarta.persistence.fetchgraph`、`loadgraph`，包括 `javax` 名称） | `LQL-4065`（`IllegalStateException`） | 执行时。发送 SQL 之前 |

由于无法明确应遵循哪一个图，这两种方法不能一起使用。要保留的关联请用 `fetch` 指定。

示例代码：[`LazyOthersTest.java`](https://github.com/lambdaql/lambdaql/blob/main/query/src/test/java/org/lambdaql/query/LazyOthersTest.java)（`lazy-others`、`lazy-others-fetch`）。

<a id="415-lazy-path"></a>
## 4.15 仅将指定的 EAGER 延迟加载（`lazy(path)`）

`lazy(path)` 只让指定的关联在本查询中延迟加载，其余映射为 EAGER 的关联与没有 `lazy` 时一样读取。
[4.14](#414-lazy-others) 的 `lazyOthers()` 只读取指定的关联，而 `lazy(path)` 只有指定的关联不读取。

示例中的 `Pallet` 以 EAGER 持有区域（`zone`）、运输据点（`carrier`）和标签（`label`）。
区域又以 EAGER 持有站点（`site`）和货位列表（`bins`，`@OneToMany(fetch = EAGER)`）。

<!-- region: LazyPathTest.java#lazy-path -->
```java
// the carrier stays lazy; the zone with its site and bins, and the label are read as mapped
List<Pallet> pallets = qb.from(Pallet.class)
        .lazy(p -> p.getCarrier())
        .orderBy(p -> asc(p.getId()))
        .toList();
```

### 读取的关联与 SQL 数量

以 3 条 `Pallet` 为准（H2，在 Hibernate 7.4 和 6.6 上实测）。

| 查询 | 延迟加载的关联 | SQL 数量 |
|---|---|---|
| `from(Pallet.class).toList()` | 无 | 7 |
| `.lazy(p -> p.getCarrier())` | 运输据点 | 2（主查询和货位列表查询） |
| `.lazy(p -> p.getZone().getSite())` | 区域的站点 | 2 |
| `.lazy(p -> p.getZone().getBins())` | 货位列表 | 1 |

- 路径规则与 `fetch` 相同。中间是 to-one 关联，末端是 to-one 关联或集合。
- 长路径（`p -> p.getZone().getSite()`）只让路径末端的关联延迟加载。路径中间的区域会被读取。
- 有多条路径时，再次调用 `lazy`。

### 读取方式

- 执行查询时，给主查询加上 JPA 提示 `jakarta.persistence.fetchgraph`。
- 图中放入未指定的 EAGER to-one 关联，这些实体的 EAGER to-one 关联也作为子图继续放入。这些关联通过主查询的连接读取。
- 未指定的 EAGER 集合不放入图中，而是像 `fetch` 的集合一样用集合查询读取（见 [4.13](#fetch-entity-manager)）。
  - 因此 `limit` 和 `offset` 计算的是本实体的行数。
  - 如果把集合放入图中，Hibernate 6.6 不在 SQL 上限制行数，而是在内存中分页（实测）。
- 关联是否为 EAGER 从 Hibernate 映射模型中读取。`orm.xml` 映射也会反映。
- 适用于实体结果（`toList()`、`first()`、`one()`、分页、`toStream()`）以及连接查询的结果实体。
- 有 EAGER 集合时，`toStream()` 与集合 `fetch` 一样，先读取行，再以流返回。
- 对只选择值的 `select` 没有效果。不能用于包含实体的 `select`（`LQL-3085`）。
- 在连接查询中，只接受从主实体（Lambda 的第一个参数）开始的路径。
- 在 `where`、`orderBy`、`join` 前后以及 `select` 之前的任何位置调用，都对整个查询生效。像提示一样，修改的是与前一步相同的查询对象。

### 与没有 `lazy` 时不同的关联

以下关联即使未用 `lazy` 指定，也会延迟加载。

| 关联 | 例 |
|---|---|
| 再次遇到路径中已经过的实体类型的关联（循环） | 同一类型的上级地区（`Region.parent`） |
| 集合元素的 EAGER 集合 | 货位（`Bin`）持有 EAGER 集合时的该集合 |
| 嵌入值内的 EAGER 关联、只存在于子类的 EAGER 关联 | - |

- 如果不在循环处停止，图会无限加深。没有 `lazy` 时，Hibernate 会发送更多 SQL，把这类关联一直读到链的末端（实测）。
- 反向 `@OneToOne(mappedBy)` 在没有字节码增强时无法延迟加载。因此即使用 `lazy` 指定，也通过连接读取，只让该实体的关联延迟加载。循环处的反向一对一也通过连接读取。

### 注意事项

- 在事务或 `EntityManager` 关闭后读取延迟加载的关联，会抛出 Hibernate 的 `LazyInitializationException`。
- 列不会减少。没有字节码增强时，读取实体的所有列。
- 已在持久化上下文中的实体保持已加载的状态。

### 错误

| 情况 | 代码 | 时机 |
|---|---|---|
| 违反路径规则（末端不是关联、不是 getter 链的表达式、集合之后的路径） | `LQL-3072`~`LQL-3074`（`TranslationException`） | 调用 `lazy` 时 |
| 在连接查询中从被连接实体开始的路径 | `LQL-3084`（`TranslationException`） | 调用 `lazy` 时 |
| 与 `lazyOthers()` 一起使用 | `LQL-4067`（`IllegalStateException`） | 第二次调用时 |
| `fetch` 路径与 `lazy` 路径相同或经过 `lazy` 路径 | `LQL-3083`（`TranslationException`） | 执行时。发送 SQL 之前 |
| 包含实体的 `select` | `LQL-3085`（`TranslationException`） | 执行时。发送 SQL 之前 |
| 与 entity graph 提示（`jakarta.persistence.fetchgraph`、`loadgraph`，包括 `javax` 名称）一起使用 | `LQL-4068`（`IllegalStateException`） | 执行时。发送 SQL 之前 |

示例代码：[`LazyPathTest.java`](https://github.com/lambdaql/lambdaql/blob/main/query/src/test/java/org/lambdaql/query/LazyPathTest.java)（`lazy-path`）。

---

[Java 路线](README.md) | 上一章：[3. 条件（`where`）](03-where.md) | 下一章：[5. 子查询](05-subquery.md) | [本页的 Kotlin 版本](../kotlin/04-order-paging.md)
