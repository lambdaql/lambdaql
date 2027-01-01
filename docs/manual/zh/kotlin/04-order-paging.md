<a id="4-sorting-and-paging-kotlin"></a>
# 4. 排序与分页（Kotlin）

[Kotlin 路线](README.md) | [手册首页](../README.md) | 上一章：[3. 条件（`where`）](03-where.md) | 下一章：[5. 子查询](05-subquery.md) | [本页的 Java 版本](../java/04-order-paging.md)

公共页面：[1. 概述](../01-overview.md) · [11. 错误与语言](../11-errors-and-languages.md)

---

<a id="41-one-lambda-for-the-whole-sort"></a>
## 4.1 用 Lambda 表达式表达排序

排序用**一个 Lambda 表达式**编写。Lambda 表达式接收实体，并用类 `By` 的排序函数描述排序键和方向。
连续调用 `desc(...)`、`asc(...)` 来添加排序键。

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

示例使用以 Java 编写的示例实体（`Order`、`Customer`、`Item`、`OrderLine`）。`price` 是基本类型 `double`，因此没有 `nulls` 部分；`active` 的 getter 是 `isActive()`（Kotlin 中为 `it.isActive`）。
使用 `limit` 时，lambdaQL 会把 `e0.id asc` 添加为最后一个排序键（见[同序处理](#tie-breaker-automatic-id)）。

- 排序函数是 `By` 的 static 方法：`asc(key)`、`desc(key)`、`asc(key, Nulls.FIRST)`、`desc(key, Nulls.LAST)`、`sort(key, Direction)`。
- lambdaQL 不调用 Lambda 表达式，而是分析字节码 opcode。排序函数只描述顺序。在排序 Lambda 表达式之外调用时会抛出 `IllegalStateException`（`LQL-4046`）。

示例代码：[`KotlinQueryTest.kt`](https://github.com/lambdaql/lambdaql/blob/main/query/src/test/kotlin/org/lambdaql/query/KotlinQueryTest.kt)（`sort`）。

<a id="42-the-short-forms-one-key"></a>
## 4.2 简短写法（一个排序键）

只有一个排序键时，可以不用排序函数，只返回排序键。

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

不指定 `Direction` 时，简短写法按升序（`ASC`）排序。
`Direction` 参数只用于单个排序键。像 `orderBy({ o -> desc(o.price) }, Direction.ASC)` 这样同时使用排序函数和 `Direction` 参数，会以 `LQL-3069` 被拒绝。如果方向需要作为参数传入，请使用 `orderBy { o -> sort(o.price, direction) }`。

示例代码：[`ManualKotlinSortTest.kt`](https://github.com/lambdaql/lambdaql/blob/main/query/src/test/kotlin/org/lambdaql/query/ManualKotlinSortTest.kt)（`short-form`）。

## 4.3 `Direction`

`Direction` 有六个值。

| 值 | 含义 | NULL 的位置 |
|---|---|---|
| `ASC` | 升序 | NULL 在**前**（默认策略） |
| `DESC` | 降序 | NULL 在**后**（默认策略） |
| `ASC_NULLS_FIRST` | 升序 | NULL 在前。与 `ASC` 相同 |
| `ASC_NULLS_LAST` | 升序 | NULL 在后 |
| `DESC_NULLS_FIRST` | 降序 | NULL 在前 |
| `DESC_NULLS_LAST` | 降序 | NULL 在后。与 `DESC` 相同 |

`Direction` 还有两个辅助方法。

- `Direction.parse(text)` 从请求参数之类的文本读取方向。大小写无关，`-`、`_` 和空格视为相同：`Direction.parse("desc-nulls-last")` 是 `DESC_NULLS_LAST`。未知的文本会抛出 `IllegalArgumentException`。
- `reversed()` 返回相反的方向。NULL 的位置也一起翻转，因此整个顺序都会反过来：`Direction.ASC.reversed()` 是 `DESC`，`Direction.ASC_NULLS_LAST.reversed()` 是 `DESC_NULLS_FIRST`。

**要选择 NULL 的位置**，请用枚举 `Nulls` 作为第二个参数：`asc(key, Nulls.LAST)`、`desc(key, Nulls.FIRST)`。
`Nulls.FIRST` 表示"NULL 在前"，`Nulls.LAST` 表示"NULL 在后"。
没有第二个参数时，`asc(key)` 和 `desc(key)` 使用默认的 NULL 策略（见 [4.4](#44-null-ordering-is-the-same-on-every-database)）。

| 写法 | 等同于 |
|---|---|
| `asc(key)` | `ASC`（NULL 在前，默认策略） |
| `desc(key)` | `DESC`（NULL 在后，默认策略） |
| `asc(key, Nulls.FIRST)` | `ASC_NULLS_FIRST` |
| `asc(key, Nulls.LAST)` | `ASC_NULLS_LAST` |
| `desc(key, Nulls.FIRST)` | `DESC_NULLS_FIRST` |
| `desc(key, Nulls.LAST)` | `DESC_NULLS_LAST` |

**当方向来自变量时**，请使用 `sort(key, direction)` 并传入捕获的 `Direction`。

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

Lambda 表达式只分析一次。每次执行查询时都会读取 `dir`。为同一个 Lambda 表达式传入不同的方向时，HQL 和结果行会随之改变。方向为 `null` 时，执行查询时会抛出异常。

请在 Lambda 表达式**外部**选择 `dir`。排序 Lambda 表达式内部的 `if` 会被拒绝（见 [4.6](#46-rules-for-the-lambda-body)）。

示例代码：[`ManualKotlinSortTest.kt`](https://github.com/lambdaql/lambdaql/blob/main/query/src/test/kotlin/org/lambdaql/query/ManualKotlinSortTest.kt)（`nulls-and-direction`）。

<a id="44-null-ordering-is-the-same-on-every-database"></a>
## 4.4 NULL 的排序在每个数据库上都相同

各数据库对 NULL 的位置并不一致。

| | H2 | MariaDB | Oracle |
|---|---|---|---|
| `ASC` 默认 | NULL 在前 | NULL 在前 | NULL 在**后** |
| `DESC` 默认 | NULL 在后 | NULL 在后 | NULL 在**前** |
| SQL 中的 `NULLS FIRST/LAST` | 支持 | **不支持（语法错误）** | 支持 |

lambdaQL 用一条策略解决这个问题：**NULL 是最小的值**。

- `ASC` = `ASC_NULLS_FIRST`
- `DESC` = `DESC_NULLS_LAST`

这与 Kotlin 的比较器 `nullsFirst(naturalOrder())` 相同。
使用这条策略，三种数据库都会返回相同的顺序（对于数字和日期）。

**lambdaQL 的写法。** 对于可能为 NULL 的排序键，lambdaQL 总是把 NULL 的位置写入 HQL，例如 `e0.description asc nulls first`。
不会为 NULL 的排序键（像 `active: Boolean` 或 `qty: Int` 这样的 JVM 基本类型，或者 `@Id`）没有 `nulls` 部分。
lambdaQL 看的是 JPA 元数据，而不是 Kotlin 类型。因此带 `@Id` 的 `id`（Kotlin 中为 `Long?`）没有 `nulls` 部分，而 `description`（`String?`）有（见 [4.10](#410-reusable-and-external-sorts)）。
关联后面的列在没有关联时为 NULL（订单可能没有客户），因此会带上这一部分。如果路径上的每一步关联都是必需的（`optional = false`），并且值不会为 NULL，就不会带上。

然后 Hibernate 为每种数据库生成 SQL。与数据库默认值相同时，会省略这个子句。
MariaDB 没有 `NULLS` 语法，因此对于不是默认值的位置，Hibernate 会写出 `CASE` 表达式。

生成的 SQL：

| 写法 | H2 | MariaDB | Oracle |
|---|---|---|---|
| `asc(key)`、`desc(key)`（`ASC`、`DESC`） | 没有额外子句（本来就是默认值） | 没有额外子句 | 添加 `nulls first` / `nulls last` |
| 与数据库默认值一致的 NULL 位置（`asc(key, nulls)`、`desc(key, nulls)`、`*_NULLS_*`） | 没有额外子句 | 没有额外子句 | 没有额外子句 |
| 与数据库默认值**不**一致的 NULL 位置 | `nulls first/last` | Hibernate 生成 `case when x is null ...` | `nulls first/last` |
| 不会为 NULL 的排序键（与方向无关） | 没有额外子句 | 没有额外子句 | 没有额外子句 |

> [!TIP]
> 在 MariaDB 上，`asc(key, Nulls.LAST)`（`ASC_NULLS_LAST`）和 `desc(key, Nulls.FIRST)`（`DESC_NULLS_FIRST`）会变成 `CASE` 表达式。数据库无法为这种排序使用索引。请尽量使用 `asc(key)` / `desc(key)`。

<a id="45-what-a-sort-key-can-be"></a>
## 4.5 排序键可以是什么

| 排序键 | 是否允许 | 说明 |
|---|---|---|
| 列：`o.price` | 是 | 可空排序键（`Double?`、`String?`）也可以 |
| 对一路径：`o.customer?.name`、`o.customer!!.name` | 是 | `left join`（必需关联使用 inner join），见下文 |
| `@Lob` 列 | 是 | Oracle 会拒绝。`DEBUG` 级别的 `LQL-5010`，见下文 |
| `@Enumerated(EnumType.STRING)` 枚举列 | 是 | 按名称排序（不是声明顺序）。`DEBUG` 级别的 `LQL-5011`，见下文 |
| 算术运算：`o.price * 2`、`+`、`-` | 是 | `(e0.price * 2.0)` |
| 拓宽转换：`o.status.toLong()` | 是 | 转换不出现在 HQL 中 |
| 非布尔值上的 Elvis：`o.description ?: ""` | 是 | `coalesce(e0.description, '') asc nulls first` |
| 不使用实体的值：`asc(1)`、捕获的值 | **会被拒绝** | 见 [4.6](#46-rules-for-the-lambda-body) |
| 排序键值中的 `if`：`asc(if (o.isActive) 0 else 1)` | 是 | `case when`（[3.11](03-where.md#311-values-chosen-by-a-condition)） |
| 选择排序函数的 `if` | **会被拒绝**（`LQL-2023`） | 见 [4.6](#46-rules-for-the-lambda-body) |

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

排序键值中的 `if` 会变成 `case when`。

<!-- region: KotlinCaseWhenTest.kt#case-sort -->
```kotlin
// active orders first, then by price
val q = qb.from(Order::class.java).orderBy { o -> asc(if (o.isActive) 0 else 1).asc(o.price) }.limit(10)
assertEquals("select e0 from Order e0 order by case when e0.active = true then 0 else 1 end asc, e0.price asc, e0.id asc",
    q.toHql().hql())
```

**关联路径使用 `left join`。** 在 HQL 中，普通路径 `order by o.customer.name` 在三种数据库上都会变成 inner join。没有客户的订单会消失。
lambdaQL 改为添加 `left join`。没有客户的订单也会保留在结果中。这些订单的 `j1.name` 为 NULL，因此在 `asc` 时排在最前面。

<!-- region: ManualKotlinSortTest.kt#sort-path -->
```kotlin
// a path used only for sorting is a left join: the orders without a customer stay
val q = qb.from(Order::class.java).orderBy { o -> asc(o.customer?.name).asc(o.id) }
assertEquals("select e0 from Order e0 left join e0.customer j1 order by j1.name asc nulls first, e0.id asc", q.toHql().hql())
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

在 SQL 中可以看到 NULL 策略。H2 和 MariaDB 在与自身默认值相同时省略该子句。Oracle 的默认值正好相反，所以写出 `asc nulls first` / `desc nulls last`。MariaDB 没有 `NULLS` 语法，所以对于不是默认值的位置，先按 `case when … is null then … end` 排序。

**必需关联使用 inner join。** 用 `optional = false` 映射的关联（例如 `@ManyToOne(optional = false)`）总有目标，因此 inner join 不会丢失行。
如果前一步是可选关联，或者路径从用 `leftJoin` 连接的实体开始，必需关联也是 `left join`。这是为了保留前一步没有目标的行。
所以即使路径只用于排序或 select，这类关联也使用 `join`。其他关联像上面一样使用 `left join`。
如果路径上的每一步关联都是必需的，并且值不会为 NULL，排序也不会带 `nulls first/last`。

示例实体 `OrderLine` 的 `order` 是 `@ManyToOne(optional = false)`。

<!-- region: ManualKotlinSortTest.kt#required-association -->
```kotlin
// order is optional = false: a sort or select path through it cannot lose rows, so it is an inner join
val sorted = qb.from(OrderLine::class.java).orderBy { l -> asc(l.order.price) }
assertEquals("select e0 from OrderLine e0 join e0.order j1 order by j1.price asc", sorted.toHql().hql())
val prices = qb.from(OrderLine::class.java).select { it.order.price }
assertEquals("select j1.price from OrderLine e0 join e0.order j1", prices.toHql().hql())
```

**`@Lob` 列的排序。** 在 `orderBy`、`distinct`、`groupBy` 中使用 `@Lob` 列时，H2 和 MariaDB 会执行，Oracle 会拒绝（ORA-22848、ORA-22849，实测）。`=` 比较在三种数据库上都可以执行。
lambdaQL 不修改查询，而是对每个列和每种用法以 `DEBUG` 级别记录一次 `LQL-5010`。

下面三个查询各记录一次 `LQL-5010`。

<!-- region: ManualKotlinSortTest.kt#lob -->
```kotlin
// memo is @Lob: H2 and MariaDB sort it, group it and make it distinct, Oracle rejects it (ORA-22848, ORA-22849).
// lambdaQL keeps the query and logs LQL-5010 at DEBUG
qb.from(OrderLine::class.java).orderBy { l -> asc(l.memo) }.toHql()
qb.from(OrderLine::class.java).groupBy { it.memo }.select { it.memo }.toHql()
qb.from(OrderLine::class.java).select { it.memo }.distinct().toHql()
```

**`EnumType.STRING` 枚举的排序。** 对于用 `@Enumerated(EnumType.STRING)` 映射的枚举列，数据库按常量**名称**的字符串顺序排序。Java 的枚举比较遵循声明顺序，因此结果的顺序可能不同。
lambdaQL 不修改查询，而是对每个列以 `DEBUG` 级别记录一次 `LQL-5011`。`ORDINAL`（或没有 `@Enumerated`）按声明顺序排序，因此不记录。

下面的查询记录一次 `LQL-5011`。

<!-- region: ManualKotlinSortTest.kt#enum-string-sort -->
```kotlin
// kind is @Enumerated(EnumType.STRING): the database sorts by name, Kotlin by declaration order (LQL-5011, DEBUG)
val q = qb.from(Order::class.java).orderBy { o -> asc(o.kind) }
assertEquals("select e0 from Order e0 order by e0.kind asc nulls first", q.toHql().hql())
```

别名与 `where` 共用。如果 `where` 已经 join 了同一条路径，排序就使用那个 join。
如果 `where` 以 inner join 使用这条路径，没有客户的订单已经被排除。如果 `where` 以 `left join` 使用这条路径，排序也使用那个 `left join`（见 [3.13](03-where.md#313-association-paths)）。

示例代码：[`ManualKotlinSortTest.kt`](https://github.com/lambdaql/lambdaql/blob/main/query/src/test/kotlin/org/lambdaql/query/ManualKotlinSortTest.kt)（`sort-keys`、`sort-path`、`required-association`、`lob`、`enum-string-sort`）、[`KotlinCaseWhenTest.kt`](https://github.com/lambdaql/lambdaql/blob/main/query/src/test/kotlin/org/lambdaql/query/KotlinCaseWhenTest.kt)（`case-sort`）。

<a id="46-rules-for-the-lambda-body"></a>
## 4.6 Lambda 表达式主体的规则

主体必须是**一个排序键**，或者是**一条直接的 `By` 函数调用链**。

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

lambdaQL 在调用 `orderBy` 时检查这一点，并抛出 `LambdaQLException`（按条件选择的排序函数为 `LQL-2023`，不使用实体的排序键为 `LQL-3031`）。
每个排序键都必须使用实体。只由常量或捕获值构成的排序键会被拒绝。

如果方向需要在运行时改变，请作为变量传入：`sort(key, dir)`。如果排序键本身需要改变，请在普通 Kotlin 代码的两个分支中分别构建查询。

示例代码：[`ManualKotlinSortTest.kt`](https://github.com/lambdaql/lambdaql/blob/main/query/src/test/kotlin/org/lambdaql/query/ManualKotlinSortTest.kt)（`lambda-rules`）。

<a id="47-order-of-calls"></a>
## 4.7 调用顺序

查询按 `from(...).where { }.orderBy { }.limit(...).offset(...)` 的顺序编写。
只使用 `limit` 或 `offset` 而没有 `orderBy` 时，不会加上 `order by`（见 [4.8](#48-paging)）。

<a id="48-paging"></a>
## 4.8 分页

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

`limit` 和 `offset` 会传给 Hibernate（`setMaxResults`、`setFirstResult`）。示例实体的 `status` 是 `short`，因此用 `it.status.toInt() == 1` 比较。lambdaQL 忽略这个转换。

`limit` 和 `offset` 接受 0 或更大的值。传入负值会抛出 `IllegalArgumentException`。

lambdaQL 不把 `LIMIT` 写入 HQL。Hibernate 为每种数据库生成合适的 SQL。

| 数据库 | SQL |
|---|---|
| H2 | `offset ? rows fetch first ? rows only` |
| MariaDB | `limit ?, ?` |
| Oracle | `offset ? rows fetch first ? rows only` |

**不带 `orderBy` 的分页。** 不调用 `orderBy` 而调用 `limit` 和 `offset` 时，不会加上 `order by`。哪些行出现在哪一页由数据库决定。要稳定地分页，请使用 `orderBy`。

<!-- region: ManualKotlinSortTest.kt#page-only -->
```kotlin
// paging without orderBy: no order by, so which rows come is up to the database; use orderBy for stable pages
val q = qb.from(Order::class.java).where { it.isActive }.limit(2)
assertEquals("select e0 from Order e0 where e0.active = true", q.toHql().hql())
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

分页 SQL 在各数据库上不同。H2 和 Oracle 接受 `fetch first ? rows only`，MariaDB 接受 `limit ?`。有 offset 时，H2 和 Oracle 会加上 `offset ? rows`，MariaDB 写成 `limit ?,?`。

**第一行与总行数。**

- `orderBy { ... }.first()` 以 `Optional` 返回按该顺序排列的第一行。只读取一行。`offset` 会保留：`orderBy { ... }.offset(1).first()` 返回第二行。
- `count()` 统计所有匹配条件的行。在分页画面中，请把 where 阶段的查询保存在一个值中。在这个值上调用 `count()` 得到总数，再调用 `orderBy { ... }.limit(...).toList()` 得到这一页。

<!-- region: ManualKotlinSortTest.kt#first-and-count -->
```kotlin
// keep the where step in a value: count() gives the number of all rows, orderBy ... limit gives one page
val active = qb.from(Order::class.java).where { it.isActive }
val total = active.count()
val page = active.orderBy { o -> desc(o.price) }.limit(2).toList()
// first() reads one row; offset(1).first() is the second row
val second = active.orderBy { o -> desc(o.price) }.offset(1).first()
```

见[获取结果](02-getting-started.md#getting-the-result)。

<a id="tie-breaker-automatic-id"></a>
### 同序处理（自动添加 `id`）

上面 HQL 的末尾有 lambdaQL 添加的 `e0.id asc`。原因如下。

- 多行可能有相同的 `price`。数据库可能以**任意顺序**返回这些行。Oracle 确实会这样（已实测）。
- 这样第 2 页和第 3 页可能会把同一行显示两次，或者漏掉某一行。

规则：**同时使用 `orderBy` 和分页且排序键中没有 id 时，lambdaQL 会把根实体的 `@Id asc` 添加为最后一个排序键。**

- 只添加一次。排序键中已有 id 时（例如 `desc(o.id)`）不添加。
- 排序键中有主实体上唯一且不为 NULL 的列时不添加。`nullable = false` 的 `@Column(unique = true)`、Hibernate `@NaturalId`、`@Id` 都属于这种列，因为仅凭这个键就能确定所有行的顺序。
  可以为 NULL 的唯一列不属于这种列，因为多行可能都是 NULL。
- 没有 `orderBy`，或者没有 `limit` 和 `offset` 时，什么都不添加。
- 有显式 join（`join`、`leftJoin`、`crossJoin`）时，也会按 join 的顺序添加每个被 join 实体的 id（见 [6.8](06-select-group.md#68-explicit-joins)）。

示例实体 `OrderLine` 的 `code` 是 `@Column(unique = true, nullable = false)`。

<!-- region: ManualKotlinSortTest.kt#unique-key -->
```kotlin
// code is @Column(unique = true, nullable = false): it orders every row, so paging adds no id tie-breaker
assertEquals("select e0 from OrderLine e0 order by e0.code asc",
    qb.from(OrderLine::class.java).orderBy { l -> asc(l.code) }.limit(2).toHql().hql())
// a key that is not unique still gets the id tie-breaker
assertEquals("select e0 from OrderLine e0 join e0.order j1 order by j1.price asc, e0.id asc",
    qb.from(OrderLine::class.java).orderBy { l -> asc(l.order.price) }.limit(2).toHql().hql())
```

示例代码：[`ManualKotlinSortTest.kt`](https://github.com/lambdaql/lambdaql/blob/main/query/src/test/kotlin/org/lambdaql/query/ManualKotlinSortTest.kt)（`page`、`page-only`、`first-and-count`、`unique-key`）。

<a id="keyset-paging"></a>
### keyset 分页（`after`、`before`）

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

`after(row)` 返回该行之后的行，`before(row)` 返回该行之前的行。lambdaQL 从行中读取排序键的值来生成条件。

- 与 `offset` 不同，它不会读取并丢弃前面的行，因此后面的页与前面的页开销相同。
- 即使前面有行被添加或删除，下一页的行也不会移位。
- 用于同序处理的 id（[上一节](#tie-breaker-automatic-id)）会作为最后一个键加入，因此每一行的位置都是唯一确定的。
- 第一个键不可能为 NULL 时，条件以 `e0.price >= :p1 and (...)` 开头。数据库可以按范围读取第一个键的索引。
- `limit` 和 `offset` 从该位置开始应用。`before` 在 SQL 中以相反的顺序读取，返回的结果则是原来的查询顺序。

**用值指定位置。** 像请求参数那样收到的是值而不是行时，以及对于 `select` 结果，请使用 `afterKeys` 和 `beforeKeys`。
按顺序为每个排序键传入一个值。排序键中没有 id 时，最后传入 id。join 查询在其后按 join 的顺序传入被 join 实体的 id。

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

**NULL 键。** NULL 也是顺序中的一个位置。在 `asc` 中 NULL 排在最前，因此 NULL 之后是所有的值。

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

会报错的情况：

- 没有 `orderBy` 时，抛出 `IllegalStateException`（`LQL-4049`）。
- 值的个数与排序键的个数不同时，抛出 `IllegalArgumentException`（`LQL-4050`）。
- 能从行中读取的键只有主实体的路径。函数或计算表达式的键、被 join 实体的键，请用 `afterKeys`、`beforeKeys` 传入值（`LQL-4051`）。
  经过延迟加载关联的键（`o.customer?.name`）在持久化上下文关闭之后也无法读取（`LQL-4051`）。
- 在派生表或 CTE 的查询中不能使用 `before` 和 `beforeKeys`（`LQL-4052`）。可以使用 `after` 和 `afterKeys`。

示例代码：[`KotlinKeysetPagingTest.kt`](https://github.com/lambdaql/lambdaql/blob/main/query/src/test/kotlin/org/lambdaql/query/KotlinKeysetPagingTest.kt)（`keyset-after`、`keyset-keys`）。

<a id="49-strings-and-special-values"></a>
## 4.9 字符串与特殊值

- 字符串的顺序遵循数据库的排序规则（collation）。MariaDB 的 `_ci` 忽略大小写。Oracle 使用跟随 JVM locale 的 `NLS_SORT`（例如 `de_DE` 时为德语顺序）。对于 Oracle，推荐使用 `NLS_SORT=BINARY`。
- Oracle 把 `''` 存储为 NULL，因此空字符串会像 NULL 一样排序。
- 各数据库对 `NaN` 的排序不同。

<a id="410-reusable-and-external-sorts"></a>
## 4.10 可重用的排序与外部排序

**`SortSpec`：可以保存起来的排序。** `SortSpec` 是保存在值中、在多个查询中使用的排序。
用 `SortSpec.of(Order::class.java) { o -> desc(o.id) }` 这样的方式创建。这个 Lambda 表达式与 `orderBy { o -> ... }` 的 Lambda 表达式相同，因此适用同样的规则（见 [4.6](#46-rules-for-the-lambda-body)）。
然后传给 `orderBy(spec)`。

<!-- region: ManualKotlinSortTest.kt#sort-spec -->
```kotlin
// keep it in a value (for example at the top level or in a companion object) and use it in many queries
val byDescription = SortSpec.of(Order::class.java) { o -> desc(o.description).asc(o.id) }
val q = qb.from(Order::class.java).where { it.isActive }.orderBy(byDescription)
assertEquals("select e0 from Order e0 where e0.active = true order by e0.description desc nulls last, e0.id asc",
    q.toHql().hql())
```

- `SortSpec` 不能修改。`then()` 和 `reversed()` 返回新的 spec。因此一个 spec 可以安全地在多个查询和线程之间共享，例如可以放在顶层 `val` 中。
- lambdaQL 在 spec 用于 `orderBy` 时检查 Lambda 表达式。每个 Lambda 表达式只分析一次。
- 捕获的值是创建 Lambda 表达式那一刻的值。顶层 `val` 中的 spec 会一直保留这些值。如果方向需要在执行时改变，请使用 `orderBy { o -> sort(key, dir) }`（见 [4.3](#43-direction)）。
- `orderBy(spec)` 之后也可以分页：`limit`、`offset`、`toList()`、`first()`。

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

SQL 与用 `orderBy { o -> ... }` 写出同样的排序时相同。Oracle 对 `desc` 的默认值正好相反，因此加上 `nulls last`（见 [4.4](#44-null-ordering-is-the-same-on-every-database)）。

**`then()`：在已有排序键之后追加排序键。** `a.then(b)` 先按 `a` 的排序键排序。值相同的行再按 `b` 的排序键排序。
`then()` 接受另一个 `SortSpec` 或排序 Lambda 表达式。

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

`status`（`short`）和 `price`（`double`）不会为 NULL，因此 HQL 中没有 `nulls` 部分。

**`reversed()`：把所有排序键反过来。** `spec.reversed()` 反转所有排序键。NULL 的位置也一起反转：`asc`（NULL 在前）变成 `desc`（NULL 在后）。因此整个行顺序正好完全颠倒。
这与 `Direction.reversed()` 相同（见 [4.3](#43-direction)）。`spec.reversed().reversed()` 会回到原来的顺序。

<!-- region: ManualKotlinSortTest.kt#sort-spec-reversed -->
```kotlin
val spec = SortSpec.of(Order::class.java) { o -> asc(o.description).asc(o.id) }
// every key is reversed, the NULL position too: asc nulls first -> desc nulls last
val q = qb.from(Order::class.java).orderBy(spec.reversed())
assertEquals("select e0 from Order e0 order by e0.description desc nulls last, e0.id desc", q.toHql().hql())
```

`reversed()` 的结果行正好是原来顺序的倒序。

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

H2 和 MariaDB 对 `desc` 本来就把 NULL 放在后面，因此不写额外的子句。Oracle 会加上 `nulls last`。

**`SortSpec.ofPath`：根据属性名创建的排序。** `SortSpec.ofPath(Order::class.java, "customer.name", Direction.DESC)` 根据属性路径创建 spec。用于以字符串形式来自代码外部的排序键，Spring 模块就是这样转换 Spring `Sort` 的（见 [12.5](12-spring-data-jpa.md#125-spring-sort-and-pageable)）。
路径的每一部分都必须是持久化属性，最后一部分必须是基本值。其他路径都是错误。
允许哪些名称由排序策略决定（见下面的[排序策略](#sort-policy)）。既没有策略也没有 `@Sortable` 字段时，任何持久化属性都会被接受，并且 lambdaQL 会记录 `LQL-5003`（默认级别为 `INFO`）。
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
### 排序策略：允许哪些外部名称

**已实现**。

来自代码外部的排序名称（请求参数、Spring `Sort` 或 `Pageable`）可以指向任何持久化属性。
**排序策略**决定允许哪些名称。

- `SortRules<T>` 是一个实体允许的名称列表。每一列都用 Lambda 表达式指定。
- `SortPolicy` 保存各实体的规则和模式（`SortMode`）。每个 `EntityManagerFactory`（即每个 persistence unit）注册一个策略。使用该工厂的所有 `QueryBuilder` 和 repository 都使用这个策略。
- 在实体字段上加 `@Sortable`，无需代码即可指定规则（见下面的 [`@Sortable` 规则](#rules-from-sortable)）。

一个实体的规则按以下顺序只从**一个地方**获取：策略中的 `SortRules`（代码或 Spring `SortPolicy` bean）、Spring Boot 属性 `lambdaql.sort.*`（见 [12.5](12-spring-data-jpa.md#sort-policy-with-spring)）、实体的 `@Sortable` 字段。
不会合并两个地方的规则。

**检查对象。** 只检查由字符串创建的排序：`SortSpec.ofPath`，以及 Spring `Sort` 或 `Pageable`（Spring 模块使用 `ofPath`，见 [12.5](12-spring-data-jpa.md#sort-policy-with-spring)）。
排序 Lambda 表达式（`orderBy { o -> ... }`、`SortSpec.of`）是开发者的代码，因此不检查。

| 规则 | 允许的外部名称 |
|---|---|
| `allow { it.price }` | `price`（列的路径） |
| `allow { it.customer?.name }` | `customer.name`。经过关联的路径只有像这样明确指定时才允许 |
| `alias("newest") { it.updateAt }` | `newest`。排序依据是 `updateAt`。此时路径 `updateAt` 本身**不是**外部名称，因此客户端看不到属性名 |

规则必须是实体的列。
其他排序键（例如 `allow { it.price * 2 }`）会在第一次使用规则时以 `LQL-4041` 被拒绝。

| `SortMode` | 对规则不允许的名称的处理 |
|---|---|
| `OFF` | 执行排序，不做检查 |
| `INFO` | 执行排序，并按实体和名称各以 `INFO` 级别记录一次 `LQL-5003`。每个策略最多记录 1,000 个名称。**这是默认值：**没有注册策略时使用 `INFO`，规则只来自 `@Sortable` |
| `WARN` | 与 `INFO` 相同，只是日志级别为 `WARN` |
| `STRICT` | 以 `SortNotAllowedException`（`LQL-4040`）拒绝。既没有规则也没有 `@Sortable` 字段的实体，所有名称都会被拒绝 |

因此在注册策略之前，`@Sortable` 不允许的每个外部排序名称都会按实体记录一次 `LQL-5003`。
要拒绝未知名称，请以 `STRICT` 注册策略；要关闭检查，请以 `OFF` 注册。

| 方法 | 功能 |
|---|---|
| `SortPolicy.of(mode, rules...)` | 用模式和各实体的规则创建策略 |
| `SortPolicy.register(emf, policy)` | 注册 persistence unit 的策略。替换之前的策略 |
| `SortPolicy.unregister(emf)` | 移除策略。恢复默认值（`INFO`，只使用 `@Sortable` 规则） |
| `SortPolicy.find(emf)` | 返回已注册的策略（`Optional`） |
| `SortPolicy.effective(emf)` | 返回生效中的策略。没有已注册的策略时返回默认值 |

在 Spring Boot 中，请定义 `SortPolicy` bean，而不是调用 `register`（见 [12.5](12-spring-data-jpa.md#sort-policy-with-spring)）。

已注册的策略会一直应用于该 persistence unit 的所有查询。不再需要策略时，请用 `SortPolicy.unregister(emf)` 移除。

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
**`@Sortable` 规则。** 在实体的字段或 getter 上加 `@org.lambdaql.Sortable` 也会成为规则。

| 注解 | 允许的外部名称 |
|---|---|
| 字段 `name` 上的 `@Sortable` | `name` |
| 字段 `grade` 上的 `@Sortable("level")` | `level`。排序依据是 `grade`（别名） |
| 关联字段 `customer` 上的 `@Sortable(path = "name")` | `customer.name` |

- lambdaQL 只读取 `from(...)` 中指定的实体的注解。其他实体上的注解不会允许关联路径，因此请在关联字段上指定 `path`。
- 只有当策略中没有该实体的规则（代码、Spring bean、Spring Boot 属性）时，才使用注解。
- 在没有注册策略的默认 `INFO` 模式下也有效。

示例实体 `Customer`（Java 类）的 `name` 上有 `@Sortable`，`grade` 上有 `@Sortable("level")`。示例在注册了只包含 `Order` 规则的 `STRICT` 策略的状态下执行。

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
**字符串形式的规则。** `allowPath(String...)` 和 `aliasPath(name, path)` 以字符串接收属性路径。它们用于配置文件，[12.5](12-spring-data-jpa.md#sort-policy-with-spring) 中的 Spring Boot 属性就使用这种形式。
路径在第一次使用规则时与实体核对。在代码中请使用 Lambda 表达式形式 `allow` 和 `alias`。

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

- 检查发生在把 spec 传给 `orderBy` 时，在读取路径之前。
  因此在 `STRICT` 模式下，不在规则中的名称即使不是属性，也会抛出 `SortNotAllowedException`。
- 规则属于一个实体类。为同一个类传入两次 `SortRules` 时，使用最后一个。
- `SortNotAllowedException` 是 `LambdaQLException`（见 [11. 错误与语言](../11-errors-and-languages.md#exceptions)）。
  lambdaQL 没有 Web 依赖。HTTP 400 响应的示例见 [12.5](12-spring-data-jpa.md#sort-policy-with-spring)。
- 从请求中接收名称和方向时，请用 `Direction.parse`（见 [4.3](#43-direction)）读取方向，用 `SortSpec.ofPath` 读取名称。

示例代码：[`ManualKotlinSortTest.kt`](https://github.com/lambdaql/lambdaql/blob/main/query/src/test/kotlin/org/lambdaql/query/ManualKotlinSortTest.kt)（`sort-spec`、`sort-spec-then`、`sort-spec-reversed`、`sort-spec-path`、`policy`、`annotation`、`string-paths`）。

<a id="411-sorting-inside-subqueries"></a>
## 4.11 子查询内部的排序

子查询内部的排序只有与 `limit` 一起使用时（top-1 或 top-N）才会保留。
没有 `limit` 时排序不会改变结果，因此 lambdaQL 会移除排序并记录一条警告日志。
见 [5. 子查询](05-subquery.md#59-sorting-inside-a-subquery)。

<a id="412-rules-summary-s1-to-s14"></a>
## 4.12 规则总结（S1 到 S14）

| # | 规则 | 状态 |
|---|---|---|
| S1 | 排序是一个 Lambda 表达式：一个排序键（`{ it.price }`，可选 `Direction`），或用 `By` 的函数创建的排序键（`{ o -> desc(...) }`）。join 时为 `{ o, c -> ... }` | 已实现。join 写法 `{ o, c -> }` 也已实现 |
| S2 | 排序键必须使用实体的值（允许 Kotlin 可空排序键）。实体本身不能作为排序键 | 已实现 |
| S3 | 方向由 `asc` / `desc` 或 `sort(key, Direction)` 决定。`asc(key)`/`desc(key)`（`ASC`/`DESC`）使用 NULL 策略，`asc(key, nulls)`、`desc(key, nulls)`、`*_NULLS_*` 按写法使用 | 已实现 |
| S4 | 主体只能是一个排序键或一条直接的 `By` 函数调用链。不能有选择排序函数的 `if`、`when` 或循环。排序键值中的 `if` 会变成 `case when` | 已实现 |
| S5 | 每个查询只调用一次 `orderBy`。`orderBy` 之后不能调用 `where`。`limit` 之后不能调用 `orderBy` | 已实现 |
| S6 | 用 `SortSpec`（`of`、`ofPath`、`then`、`reversed`、`orderBy(spec)`）重用。外部字符串由 persistence unit 的排序策略（`SortRules`、`SortPolicy`、`SortMode`，见 [4.10](#sort-policy)）检查 | 已实现 |
| S7 | 排序键：列、对一路径、`+ - *`、拓宽转换。排序键值中的 `if` 会变成 `case when`。Kotlin 的 `?.` 被当作路径读取 | 已实现 |
| S8 | 只在 `orderBy` 中使用的关联路径使用 `left join`，因此没有关联的行也会保留。必需关联（`optional = false`）不会丢失行，因此使用 inner join（A4）。`where` 使用同一条路径时，排序使用 `where` 的 join | 已实现 |
| S9 | 同时使用 `orderBy` 和分页且排序键中没有 id 时，添加根实体的 `@Id asc`。没有 `orderBy` 时不加 `order by`。显式 join 的实体的 id 也会添加。排序键中有唯一且不为 NULL 的列（`unique = true` 且 `nullable = false`、`@NaturalId`）时不添加（A5） | 已实现 |
| S10 | 分析结果按 Lambda 表达式缓存。捕获的 `Direction` 每次调用时读取 | 已实现 |
| S11 | Spring `Sort.Order` 与 `Direction` 一一对应（Spring 模块，见 [12.5](12-spring-data-jpa.md#125-spring-sort-and-pageable)）。属性名经过排序策略检查，别名按原样传递 | 已实现（不支持 `ignoreCase`）。与排序策略一起使用也可以 |
| S12 | join 查询也使用相同的形式：从 `{ o, c -> }` 到 10 个实体 | 已实现（见 [6.8](06-select-group.md#68-explicit-joins)） |
| S14 | 子查询的排序：有 `limit` 时保留，没有时移除并发出警告（见第 5 章） | 已实现 |

<a id="413-fetching-associations"></a>
## 4.13 一起读取关联（`fetch`）

`fetch { path }` 在同一次执行中一起读取结果实体的关联。
逐行读取延迟加载（`LAZY`）关联时，会多执行与行数相同的 SQL（N+1）。用 `fetch` 指定的关联在执行查询时就预先读取，因此不再有这些 SQL，在持久化上下文关闭之后也可以读取。

<!-- region: KotlinFetchQueryTest.kt#fetch-to-one -->
```kotlin
// read the orders and their customers with one query (left join fetch)
val orders = qb.from(Order::class.java)
    .fetch { it.customer }
    .toList()
val names = orders.map { it.customer?.name }   // no query per order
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

- 路径是从实体参数开始的属性链（`{ it.customer }`、`{ it.customer?.orders }`）。可以使用 `?.`。
- 中间的每一步都必须是 to-one 关联。最后一步是 to-one 关联或集合。
- 不能使用越过集合继续的路径（`{ it.orders.first().customer }`）。
- 多条路径通过连续调用 `fetch` 来指定。同一条路径指定多次时只读取一次。
- 集合路径 `{ it.customer?.orders }` 也会一起读取前面的部分 `it.customer`。
- `fetch` 无论在 `where`、`orderBy`、`limit` 的哪个阶段调用，都会应用到执行中。
- `fetch` 会改变调用它的查询对象。它像提示一样与前面的阶段共享，因此之后把同一个基础查询再用于只包含值的 `select` 或 `groupBy` 时，会发生 `LQL-3075` 或 `LQL-3076`。

<a id="fetch-execution-and-sql-count"></a>
### 执行方式与 SQL 数量

| 路径的结尾 | 执行 | SQL 数量 |
|---|---|---|
| to-one 关联 | 在主查询上加 `left join fetch`。条件或排序 join 了同一条路径时，加在那个 join 上。 | 1 |
| 集合 | 在主查询之后收集集合的所有者实体，执行 `select x from Customer x left join fetch x.orders where x in :owners`。 | 主查询 1 + 每条集合路径 1（以 500 个所有者为单位） |

只用于 `fetch` 的 to-one 路径是 `left join`，因此没有关联的行（没有客户的订单）也会保留在结果中。

在条件中使用同一条路径时，会在条件的内连接上加 `fetch`。别名只有一个。

<!-- region: KotlinFetchQueryTest.kt#fetch-where-join -->
```kotlin
// the condition joins the customer with an inner join, and the fetch uses that join (one alias, no left join)
val query = qb.from(Order::class.java)
    .where { it.customer?.name == "Kim" }
    .fetch { it.customer }
assertEquals("select e0 from Order e0 join fetch e0.customer j1 where j1.name = 'Kim'", query.toHql().hql())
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

集合路径在主查询之后再执行一个查询。下面的示例无论订单数量多少，都执行 2 条 SQL。

<!-- region: KotlinFetchQueryTest.kt#fetch-collection -->
```kotlin
// read the orders and their customers, then the orders of those customers with one more query
val orders = qb.from(Order::class.java)
    .fetch { it.customer?.orders }
    .toList()
```

集合查询的行为如下。

- 所有者从结果行中取得。根实体的集合时是行的实体，to-one 之后的集合时是沿路径到达的实体。上例的所有者是订单的客户。
- 排除为 null 的所有者，出现在多行中的所有者按同一性（identity）只传入一次。即使一个客户出现在多个订单行中，该客户的订单也不会重复。
- 所有者超过 500 个时，每 500 个执行一个查询。原因是 Oracle 的 IN 列表限制为 1000 个，SQL Server 的参数限制为 2100 个。
- 不使用查询结果。由 Hibernate 填充持久化上下文中所有者实体的集合。
- 实体集合（`@OneToMany`）、`@ElementCollection` 列表和 `Map` 集合以相同的方式读取。

不在主查询中对集合做 `join fetch` 的原因如下。

- 同一个所有者出现在结果的多行中时，`List` 集合的元素会重复。在订单列表中用一个查询对 `o.customer.orders` 做 `join fetch` 时，有 2 个订单的客户读到 3 个，有 3 个订单的客户读到 5 个，加上 `distinct` 也一样（H2，Hibernate 7.4 和 6.6 实测）。
- 与分页一起使用时，Hibernate 会读取所有行，然后在内存中截取页。这是 Hibernate 以警告 `HHH90003004` 提示的行为，未在 lambdaQL 中测量。

<a id="fetch-and-paging"></a>
### 分页与结果函数

- to-one `fetch` 不增加行数。`limit`、`offset`、`first()`、`one()`、keyset（`after`、`before`）、同序处理的 id（[4.8](#tie-breaker-automatic-id)）都与没有 `fetch` 时相同。
- 集合 `fetch` 先确定主查询的页，只对该页的所有者执行集合查询。`limit(2)` 返回 2 个客户，并读取这两个客户的所有订单。
- `one()` 带有集合 `fetch` 且有 2 行或更多时，会在读取两行的集合之后抛出 `NonUniqueResultException`。只有出错时才会多执行一个查询。
- `count()` 和 `exists()` 忽略 `fetch`，因为结果相同。

<a id="fetch-in-select"></a>
### 与 `select` 一起使用

`select` 包含实体时（实体本身、关联路径、接收实体的 data class 或 `Pair`），可以用 `fetch` 读取该实体的关联。`fetch` 在 `select` 之前调用。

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

- `fetch` 路径必须经过 select 的实体。在上例中，select 的 `o.customer` 是路径 `it.customer?.orders` 的前面部分。
- select 的实体之后的路径是集合时，在创建 data class 之前执行集合查询。同一个实体出现在多行或多列中时也只传入一次。
- select 的实体之后的路径是 to-one 时，在该实体上加 `join fetch`，用同一个查询读取。例如，`fetch { it.customer }` 与 `select { o -> o.id to o }` 的 HQL 是 `select e0.id, e0 from Order e0 left join fetch e0.customer j1`，SQL 只有一条。
- select 的实体与整条路径相同时（`fetch { it.customer }` 与 `select { it.customer }`），实体已经被读取，因此没有额外的工作。

使用 `fetch` 时，结果行与没有 `fetch` 时相同。

<a id="fetch-in-join-queries"></a>
### 显式 join 查询

在显式 join 查询（[6.8](06-select-group.md#68-explicit-joins)）中，`fetch` 的 Lambda 表达式接收该阶段的所有实体参数。路径可以从任何一个参数开始。

<!-- region: KotlinFetchQueryTest.kt#fetch-join -->
```kotlin
// the fetch lambda gets all entities of the join; the result is the main entity, so the path starts at o
val orders = qb.from(Order::class.java)
    .join(Customer::class.java) { o, c -> o.customer?.id == c.id }
    .where { _, c -> c.name == "c3" }
    .fetch { o, _ -> o.customer }
    .toList()
```

- `toList()` 的结果是主实体（`o`），因此路径从 `o` 开始。
- 从被 join 的实体（`c`）开始的路径，用于通过 `select { o, c -> ... }` 把 `c` 放入结果的情况。结果中没有 `c` 时报错（`LQL-3075`）。
- 在 `join` 之前调用的 `fetch` 也会应用到 join 查询。在 `join` 之后添加的路径不影响 `join` 之前的查询。

<a id="fetch-entity-manager"></a>
### 持久化上下文与事务

集合 `fetch` 必须在同一个持久化上下文中执行主查询和集合查询。根据构建器的 `EntityManager`，lambdaQL 按如下方式执行。只指定 to-one 时只有一个查询，因此与没有 `fetch` 时的执行方式相同。

| 构建器的 `EntityManager` | 执行 |
|---|---|
| `QueryBuilder(emf)` | 在一个新的 `EntityManager` 中执行两个查询，然后关闭。返回的实体处于 detached 状态，集合已填充。 |
| 普通 `EntityManager` | 在该 `EntityManager` 中执行两个查询。不需要事务。 |
| Spring 共享 `EntityManager`，在事务中或绑定了 `EntityManager`（open-in-view、`SUPPORTS`） | 在绑定的 `EntityManager` 中执行两个查询。返回的实体位于该持久化上下文中，因此在事务中时，对实体的更改会被保存。 |
| Spring 共享 `EntityManager`，没有绑定的 `EntityManager`（事务外） | 在一个新的 `EntityManager` 中执行两个查询，然后关闭。返回的实体处于 detached 状态，集合已填充。 |
| 其他每次调用都更换持久化上下文的 `EntityManager` | 如果 `EntityManager.contains` 无法确认主查询的第一个实体，就在新的 `EntityManager` 中重新执行主查询，然后执行集合查询。此时主查询执行两次。 |

提示与 flush 如下。

- `readOnly()`、`fetchSize(n)`、`hint(...)` 也应用于集合查询。只读查询的集合元素也是只读的。
- 实体图（`jakarta.persistence.fetchgraph`、`loadgraph`）、查询缓存（`org.hibernate.cacheable` 等）、锁（`org.hibernate.lockMode` 等）的提示不会传给集合查询。
  原因是实体图针对的是主查询的实体，由缓存应答的查询可能不会填充集合，而锁已经由主查询加上。这些原因是实现时的判断依据，未经测量。
- 主查询带有 `jakarta.persistence.fetchgraph` 时，会给集合查询提供父实体的空 fetch graph。
  集合查询会重新读取父实体，因此没有该图时会再次加载父实体的其他 EAGER 关联（实测：对于有 EAGER `@ManyToOne` 的 3 个父实体，多出 3 条 select）。
- 不改变 flush 模式。在默认值 `AUTO` 下，尚未 flush 的新元素会在集合查询之前写入，因此包含在集合中。

**并发更改。** 如果其他事务在主查询与集合查询之间更改了集合，集合的内容是集合查询时刻的内容。结果行（页）是主查询时刻的内容。

<a id="fetch-and-tostream"></a>
### 与 `toStream()` 一起使用

- to-one `fetch` 是主查询的 join，因此流也用一个游标读取。要在读取流期间使用关联，请指定 to-one `fetch`（见 [`toStream()`](02-getting-started.md#tostream)）。
- 有集合 `fetch` 时，`toStream()` 与 `toList()` 一样先读完行和集合，再以流的形式传递。查询在调用 `toStream()` 时执行，而不是在消费流时执行；由于不打开游标，因此不需要事务。
- 在游标打开的状态下用同一个 `EntityManager` 执行其他查询时，在事务外流会被关闭（使用默认 fetch size 的 MariaDB 除外），在 MySQL 流式模式下即使在事务中也会失败（五种数据库，Hibernate 6 和 7 实测）。因此集合查询在不使用游标读完所有行之后执行。

<a id="fetch-errors"></a>
### 错误

所有错误都是 `TranslationException`。

| 情况 | 错误码 | 时机 |
|---|---|---|
| 最后一步不是关联（`{ it.price }`、嵌入值） | `LQL-3072` | 调用 `fetch` 时 |
| 不是路径的表达式（实体本身 `{ it }`、计算、条件） | `LQL-3073` | 调用 `fetch` 时 |
| 越过集合继续的路径 | `LQL-3074` | 调用 `fetch` 时 |
| 结果中没有路径经过的实体：只包含值的 `select`、只包含路径外实体的 `select`、join 查询的 `toList()` 中从被 join 的实体开始的路径 | `LQL-3075` | 执行时、`toHql()` |
| `groupBy` 结果 | `LQL-3076` | 执行时、`toHql()` |

`LQL-3075` 和 `LQL-3076` 不是在调用 `fetch` 或 `select` 时发生，而是在执行查询或调用 `toHql()` 时发生。这是因为 `fetch` 列表在各阶段之间共享，在 `select` 之后前面的阶段仍可能添加路径。
`toStream()` 也是执行，因此同样会发生这些错误。

示例代码：[`KotlinFetchQueryTest.kt`](https://github.com/lambdaql/lambdaql/blob/main/query/src/test/kotlin/org/lambdaql/query/KotlinFetchQueryTest.kt)（`fetch-to-one`、`fetch-where-join`、`fetch-collection`、`fetch-projection`、`fetch-pair`、`fetch-join`）。

<a id="414-lazy-others"></a>
## 4.14 其余 EAGER 关联的延迟（`lazyOthers()`）

`lazyOthers()` 只读取用 `fetch` 指定的关联，并让实体中映射为 EAGER 的其余关联在这个查询中延迟加载。
用于在有许多 EAGER 关联的实体模型中，不改变映射而只让特定查询变轻。

示例中的 `Crate` 有客户（`@ManyToOne`，没有写 fetch 类型，因此为 EAGER）和标签列表（`@ElementCollection`）。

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

### 读取的关联与 SQL 数量

以 3 个 `Crate` 为准（H2，Hibernate 7.4 和 6.6 实测）。

| 查询 | 读取的关联 | SQL 数量 |
|---|---|---|
| `from(Crate::class.java).toList()` | 客户（EAGER） | 每个客户增加一条 select |
| `.lazyOthers()` | 无 | 1 |
| `.fetch(客户).lazyOthers()` | 客户（join） | 1 |
| `.fetch(标签).lazyOthers()` | 标签 | 2（主查询和集合查询） |

- 执行查询时，给主查询加上 JPA 提示 `jakarta.persistence.fetchgraph`。该图是传给 `from` 的实体的图，属性只包含反向一对一。图应用于所有被选择的实体（实测），HQL 不变。
- 用 `fetch` 指定的 to-one 关联通过主查询的 join 读取，集合通过集合查询读取。集合查询也让父实体的其他 EAGER 关联保持延迟（见 [4.13](#fetch-entity-manager)）。
- 也应用于包含实体的 `select` 结果和 join 查询的结果实体。对只选择值的 `select` 没有效果。
- 也应用于 `toStream()`。
- 无论在 `where`、`orderBy`、`join` 的前后还是 `select` 之前调用，都应用于整个查询（`select` 或 `groupBy` 之后的查询没有这个方法）。它像提示一样，改变与前面阶段相同的查询对象。

### 反向一对一

没有字节码增强（bytecode enhancement）时，反向 `@OneToOne(mappedBy)` 不能改为延迟加载。
如果不处理，每行都会执行一条 select（N+1），因此 `lazyOthers()` 把这个关联放入图中，用一个 join 读取（实测：3 行时 SQL 从 4 条减少到 1 条）。
反向一对一从 Hibernate 映射模型中判断，因此用 `orm.xml` 映射的反向一对一也会被连接。子类或嵌入对象中的反向一对一、用 `fetch` 读取的实体的反向一对一不会被连接，每行都会执行一条 select。在使用字节码增强的构建中，实际上可以延迟的反向一对一也会被连接。

### 注意事项

- 在事务或 `EntityManager` 关闭之后读取被延迟的关联时，会发生 Hibernate 的 `LazyInitializationException`。EAGER 映射常常就是为了避免这个异常，因此请把它用于不使用关联的查询，或在事务中读取关联的查询。
- 列不会减少。没有字节码增强时，会读取实体的所有列（实测）。要减少列，请用 `select(...)` 只选择需要的值。
- 已经在持久化上下文中的实体保持其已加载的状态。
- 按照规范，JPA 提供者可以读取比图更多的内容。以上行为是在 Hibernate 7.4 和 6.6 上测量的结果。

### 错误

| 情况 | 错误码 | 时机 |
|---|---|---|
| 同时使用 `lazyOthers()` 和实体图提示（`jakarta.persistence.fetchgraph`、`loadgraph`，包括 `javax` 名称） | `LQL-4065`（`IllegalStateException`） | 执行时。发送 SQL 之前 |

两种方法一起使用时，无法明确应遵循哪一个图，因此不能同时使用。要保留的关联请用 `fetch` 指定。

示例代码：[`KotlinLazyOthersTest.kt`](https://github.com/lambdaql/lambdaql/blob/main/query/src/test/kotlin/org/lambdaql/query/KotlinLazyOthersTest.kt)（`lazy-others`、`lazy-others-fetch`）。

<a id="415-lazy-path"></a>
## 4.15 仅将指定的 EAGER 延迟加载（`lazy(path)`）

`lazy(path)` 只让指定的关联在本查询中延迟加载，其余映射为 EAGER 的关联与没有 `lazy` 时一样读取。
[4.14](#414-lazy-others) 的 `lazyOthers()` 只读取指定的关联，而 `lazy(path)` 只有指定的关联不读取。

示例中的 `Pallet` 以 EAGER 持有区域（`zone`）、运输据点（`carrier`）和标签（`label`）。
区域又以 EAGER 持有站点（`site`）和货位列表（`bins`，`@OneToMany(fetch = EAGER)`）。

<!-- region: KotlinLazyPathTest.kt#lazy-path -->
```kotlin
// the carrier stays lazy; the zone with its site and bins, and the label are read as mapped
val pallets = qb.from(Pallet::class.java)
    .lazy { it.carrier }
    .orderBy { asc(it.id) }
    .toList()
```

### 读取的关联与 SQL 数量

以 3 条 `Pallet` 为准（H2，在 Hibernate 7.4 和 6.6 上实测）。

| 查询 | 延迟加载的关联 | SQL 数量 |
|---|---|---|
| `from(Pallet::class.java).toList()` | 无 | 7 |
| `.lazy({ it.carrier })` | 运输据点 | 2（主查询和货位列表查询） |
| `.lazy({ it.zone.site })` | 区域的站点 | 2 |
| `.lazy({ it.zone.bins })` | 货位列表 | 1 |

- 路径规则与 `fetch` 相同。中间是 to-one 关联，末端是 to-one 关联或集合。
- 长路径（`{ it.zone.site }`）只让路径末端的关联延迟加载。路径中间的区域会被读取。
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

示例代码：[`KotlinLazyPathTest.kt`](https://github.com/lambdaql/lambdaql/blob/main/query/src/test/kotlin/org/lambdaql/query/KotlinLazyPathTest.kt)（`lazy-path`）。

---

[Kotlin 路线](README.md) | 上一章：[3. 条件（`where`）](03-where.md) | 下一章：[5. 子查询](05-subquery.md) | [本页的 Java 版本](../java/04-order-paging.md)
