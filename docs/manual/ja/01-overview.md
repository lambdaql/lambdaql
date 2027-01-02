<a id="1-overview"></a>
# 1. 概要

[マニュアルのホーム](README.md) | トラック: [Java](java/README.md) | [Kotlin](kotlin/README.md) | 次: 2. はじめよう（[Java](java/02-getting-started.md) | [Kotlin](kotlin/02-getting-started.md)）

このページは両方の言語向けです。コードは **Java** と **Kotlin** のセクションに分けて載せています。

<a id="what-is-lambdaql"></a>
## lambdaQL とは

lambdaQL は、JPA と Hibernate の上で動く Java・Kotlin 用のクエリライブラリです。

- lambdaQL は JPA クエリを **ラムダ式** で表現し、記述します。
- ラムダ式の部分は実行せず、**解析してクエリに変換します**。
- lambdaQL はメソッドとラムダ式の実行結果を **HQL（JPQL）** クエリにします。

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
### HQL（両方の言語で同じ）

```
select e0 from Order e0 left join e0.customer j1
where (e0.status = 1 or j1.name = 'Kim') and e0.price > :p1
```

**データベースごとの SQL**

<!-- sql: overview-first -->
```sql
-- H2, MariaDB, MySQL, PostgreSQL, Oracle (same)
select …
from orders o1_0
left join customers c1_0 on c1_0.id=o1_0.customer_id
where (o1_0.status=1 or c1_0.name='Kim') and o1_0.price>?
```

- 2 つの `where` 呼び出しは `AND` で結合されます。
- 定数 `"Kim"` はリテラルとしてクエリに書かれ、キャプチャした `minPrice` はバインドパラメーター（`:p1`）として扱われます。
- `where` で `o.getCustomer().getName()` のように関連エンティティのプロパティを使うと、lambdaQL は顧客テーブルを結合します。
  顧客のない注文が条件に合いうる場合は `left join`、合いえない場合は内部結合の `join` です。
  - 上の例では、status が 1 の注文は顧客がなくても条件に合うので `left join` です。
  - Where 条件が `o.getCustomer().getName().equals("Kim")` だけなら、内部結合の `join` です。

ラムダ式は普通の Java や Kotlin のコードに見えます。
しかし lambdaQL では、ラムダ式は Java や Kotlin の構文で書いた **クエリ言語** です。
`o.getCustomer().getName()`（Kotlin では `it.customer?.name`）は getter を呼び出さず、**カラム名として評価されます**。

コード例: [`ManualSharedTest.java`](https://github.com/lambdaql/lambdaql/blob/main/query/src/test/java/org/lambdaql/query/ManualSharedTest.java)（`overview-first`）、[`ManualKotlinSharedTest.kt`](https://github.com/lambdaql/lambdaql/blob/main/query/src/test/kotlin/org/lambdaql/query/ManualKotlinSharedTest.kt)（`overview-first`）。

<a id="why-lambdaql"></a>
## なぜ lambdaQL なのか

| 目的 | lambdaQL の方法 |
|---|---|
| 型安全 | コンパイラーがラムダ式をチェックします。IDE でプロパティの名前を変えると、クエリの中の名前も一緒に変わります。 |
| コード生成なし | メタモデルジェネレーターや Q クラスは不要です。lambdaQL は、Hibernate が実行時にすでに持っている JPA Metamodel を使います。 |
| なじみのある構文 | すでに知っている `==`、`&&`、`\|\|`、`!`、getter やプロパティ、メソッド呼び出しを使います。 |
| 安全な値 | キャプチャした値と計算した値は必ずバインドパラメーターになります。クエリのテキストに書くのは、コードにコンパイルされた定数だけです（シングルクォートはエスケープします）。 |
| ラムダ式を解析して変換 | ラムダ式の部分は実行せずに解析します。エンティティのオブジェクトを作らず、getter も呼び出さないので、直感的なクエリ文を作れます。 |

<a id="how-it-works-5-steps"></a>
## 動作のしくみ（5 ステップ）

```
 your lambda ──► 1. find body ──► 2. read bytecode ──► 3. rebuild condition
                                                              │
     result ◄── 5. run with Hibernate ◄── 4. build HQL ◄──────┘
```

| ステップ | 内容 |
|---|---|
| 1. ラムダ式の本体を見つける | lambdaQL は、ラムダ式の本体がコンパイルされた場所と、ラムダ式がキャプチャした値を見つけます。 |
| 2. バイトコードを読む | lambdaQL は、ステップ 1 で見つけたラムダ式本体のコンパイル済みコード（バイトコード）を読みます。コードは実行しません。Java 21〜23 では ASM を、Java 24 以上では JDK の `java.lang.classfile` を使います。 |
| 3. 条件を組み立て直す | Java と Kotlin は `&&`、`\|\|`、`!` をジャンプ命令にコンパイルします。lambdaQL はこのジャンプ命令から元の論理ツリーを組み立て直します。 |
| 4. HQL を作る | getter とプロパティは JPA のプロパティパスになります（`o.getPrice()` または `it.price` → `e0.price`）。ラムダ式の中の定数はリテラルになり、キャプチャした値はパラメーター（`:p1`）になります。 |
| 5. 実行する | lambdaQL はパラメーターをバインドし、Hibernate で HQL を実行します。各ラムダ式の解析結果はキャッシュされるので、バイトコードを読むのは 1 回だけです。 |

lambdaQL はラムダ式ごとに解析結果をキャッシュするので、バイトコードを読んで解析するのは 1 回だけです。
新しい JVM での最初の呼び出しはラムダ式の解析のため JPQL より約 26ms 長くかかりますが、その後クエリごとに加わるコストは約 0.5〜3µs とごくわずかです（H2 での実測、[ベンチマーク](../../design/BENCHMARK.md)）。

検索クエリは HQL のテキストとパラメーターの配置もキャッシュします。
同じ形の次の呼び出しは、キャプチャした値だけを計算してパラメーターに設定します。
キャプチャした値によって HQL が変わる場合（`null` との比較、空の IN リストなど）は、HQL を別に作ります。

update、delete、insert、keyset ページング、派生テーブル、CTE、`union` には、このキャッシュを使いません。
ソートでは、ラムダ式で作った `SortSpec`、`orderBy(key, Direction)`、外部ソート（パス文字列で作った `SortSpec`、Spring の `Sort`）をすべてキャッシュします。
外部ソートは、エンティティ、パス、方向の組み合わせを永続化ユニットごとに 1,000 個までキャッシュします。それ以降の新しい組み合わせは、キャッシュなしで実行します。
ラムダ式を一つも含まないクエリ（例: 外部ソートだけのクエリ）はキャッシュしません。
JVM のシステムプロパティ `-Dlambdaql.hqlCache=false` を指定すると、このキャッシュは無効になります（デフォルトは有効）。

lambdaQL に渡す Kotlin のラムダ式リテラルは、Java のラムダ式と同じ種類のシリアライズ可能なラムダ式にコンパイルされます。
そのため、1 つのエンジンで両方の言語を読めます。

<a id="usage-examples"></a>
## 使用例

<a id="usage-select"></a>
### 取得（`select`）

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

以下の例は Kotlin だけで書いています。Java の例は [Java トラック](java/README.md) の各章にあります。

<a id="usage-join-and-dml"></a>
### 結合、更新、削除、挿入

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
### サブクエリ

<!-- region: ManualKotlinSubqueryTest.kt#usage-subquery -->
```kotlin
// orders without items: a subquery written with sub.from(...)
val noItems = qb.from(Order::class.java)
    .where { o, sub -> !sub.from(Item::class.java).where { i -> i.order == o }.exists() }
    .toList()
```

<a id="usage-cte"></a>
### グループ化と CTE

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
### upsert

<!-- region: ManualKotlinDmlTest.kt#usage-upsert -->
```kotlin
// upsert: insert the row, or update the row with the same @Id
val saved = qb.upsert(Archive::class.java).values { it.id = 200L; it.price = 3.0 }.execute()
```

<a id="usage-keyset"></a>
### keyset ページング

<!-- region: KotlinKeysetPagingTest.kt#usage-keyset -->
```kotlin
// keyset paging: the next page starts after the last row of the page before
val nextPage = qb.from(Order::class.java).orderBy { o -> asc(o.price) }.after(page1.last()).limit(20).toList()
```

<a id="usage-procedure"></a>
### プロシージャと DB 関数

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
### Spring Data JPA との連携

<!-- region: ManualKotlinRepositoryTest.kt#usage-spring -->
```kotlin
// interface KtMemberRepository : JpaRepository<Member, Long>, LambdaQlExecutor<Member>
val active: List<Member> = repository.findAll { it.isActive }
val page: Page<Member> = repository.findAll({ it.isActive }, PageRequest.of(0, 20, Sort.by("name")))
```

コード例: [`ManualSharedTest.java`](https://github.com/lambdaql/lambdaql/blob/main/query/src/test/java/org/lambdaql/query/ManualSharedTest.java)（`usage-select`）、[`ManualKotlinSharedTest.kt`](https://github.com/lambdaql/lambdaql/blob/main/query/src/test/kotlin/org/lambdaql/query/ManualKotlinSharedTest.kt)（`usage-select`、`usage`）、[`ManualKotlinRepositoryTest.kt`](https://github.com/lambdaql/lambdaql/blob/main/spring-data-jpa/src/test/kotlin/org/lambdaql/spring/ManualKotlinRepositoryTest.kt)（`usage-spring`）、[`ManualKotlinSubqueryTest.kt`](https://github.com/lambdaql/lambdaql/blob/main/query/src/test/kotlin/org/lambdaql/query/ManualKotlinSubqueryTest.kt)（`usage-subquery`）、[`ManualKotlinSelectTest.kt`](https://github.com/lambdaql/lambdaql/blob/main/query/src/test/kotlin/org/lambdaql/query/ManualKotlinSelectTest.kt)（`usage-cte`）、[`ManualKotlinDmlTest.kt`](https://github.com/lambdaql/lambdaql/blob/main/query/src/test/kotlin/org/lambdaql/query/ManualKotlinDmlTest.kt)（`usage-upsert`）、[`KotlinKeysetPagingTest.kt`](https://github.com/lambdaql/lambdaql/blob/main/query/src/test/kotlin/org/lambdaql/query/KotlinKeysetPagingTest.kt)（`usage-keyset`）、[`ManualKotlinProcedureTest.kt`](https://github.com/lambdaql/lambdaql/blob/main/query/src/test/kotlin/org/lambdaql/query/ManualKotlinProcedureTest.kt)（`usage-procedure`）、[`ManualKotlinFunctionTest.kt`](https://github.com/lambdaql/lambdaql/blob/main/query/src/test/kotlin/org/lambdaql/query/ManualKotlinFunctionTest.kt)（`usage-function`）。

<a id="comparison-with-other-approaches"></a>
## ほかの方法との比較

| | JPQL / HQL 文字列 | JPA Criteria API | QueryDSL | lambdaQL |
|---|---|---|---|---|
| クエリの書き方 | 文字列の中のテキスト | Java のビルダーオブジェクト | 生成された Q クラス | ラムダ式 |
| コンパイラーによるチェック | ❌（実行時に Hibernate がチェック） | ✅ | ✅ | ✅ |
| コード生成が必要 | ❌ | 任意（静的メタモデル） | ✅（Q クラス） | ❌ |
| IDE での名前変更に強い | ❌ | 静的メタモデルを使う場合 | ✅ | ✅ |
| 見た目 | SQL | Java のビルダーコード | SQL に似た Java のメソッド | SQL に似た Java / Kotlin のラムダ式 |
| Kotlin | 文字列 | 動くが冗長 | 動く | サポート |

<a id="next"></a>
## 次へ

- 2. はじめよう: lambdaQL をビルドして最初のクエリを書きます。[Java](java/02-getting-started.md) | [Kotlin](kotlin/02-getting-started.md)
- [マニュアルのホーム](README.md)
