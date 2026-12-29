<a id="14-transactions-kotlin"></a>
# 14. トランザクションハンドル（Kotlin）

[Kotlin トラック](README.md) | [マニュアルのホーム](../README.md) | 前: [13. Spring Boot 3 と 4](../13-spring-boot-versions.md) | [このページの Java 版](../java/14-transactions.md)

---

トランザクションハンドルは、lambdaQL が開いて閉じるトランザクションです。`qb.begin()` がハンドル（`TxQueryBuilder`）を返し、ハンドルのクエリはすべてそのトランザクションで実行されます。
Spring がなくても複数の文を 1 つのトランザクションにまとめられ、ローカルモードのハンドルは、コルーチンが別のスレッドで再開しても維持されます。

Kotlin では `qb.begin().use { tx -> ... }` が基本の形です。`use` は inline 関数なので、ブロックの中で suspend 関数を呼べます。

| 手段 | 用途 | 節 |
|---|---|---|
| `qb.begin().use { tx -> ... }` | ハンドルを開き、ブロックが終わると閉じる | [14.1](#141-opening-and-closing-a-handle) |
| `qb.transaction<R, E> { ... }`、`qb.runTransaction<E> { ... }` | 処理をラムダ式で渡すと、コミット、ロールバック、クローズを lambdaQL が行う。型引数が必要 | [14.2](#142-callbacks) |
| `TxOptions` | 分離レベルと読み取り専用 | [14.3](#143-options) |

ハンドルが開くトランザクションは、ビルダーによってローカルモードまたは Spring モードで動きます（[14.4](#144-local-mode-and-spring-mode)）。

<a id="141-opening-and-closing-a-handle"></a>
## 14.1 ハンドルの開始とクローズ（`begin().use`）

<!-- region: KotlinTransactionTest.kt#tx-use-basic -->
```kotlin
qb.begin().use { tx ->
    tx.update(Order::class.java).set { it.price = 99.0 }.where { it.price == 10.0 }.execute()
    // JPA calls in the same transaction
    tx.entityManager().persist(Customer(7, "c7", null))
    tx.commit()
}
```

- ハンドルは、`QueryBuilder` と同じクエリのメソッド（`from`、`update`、`delete`、`insert`、`upsert`、`call`、`exec`、`with`）を持ちます。共通のインターフェースは `Queries` です。
- `entityManager()` は、ハンドルのトランザクションの `EntityManager` を返します。lambdaQL にない JPA の呼び出し（`persist` など）に使います。
- `use` は、ブロックが終わるとハンドルを閉じます。`commit()` を呼ばずに閉じるとロールバックします。例外やコルーチンのキャンセルでブロックを抜けた場合も同じです。

<!-- region: KotlinTransactionTest.kt#tx-use-close -->
```kotlin
qb.begin().use { tx ->
    tx.delete(Order::class.java).where { it.price > 30.0 }.execute()
}   // closed without commit(): rolled back, nothing is deleted
```

`entityManager()` が返した `EntityManager` は、ハンドルが進行中の間だけ有効です。この `EntityManager` を直接閉じず、ハンドルを閉じます。
直接閉じると、lambdaQL が分離レベルを戻す前に接続がプールに返ります。この場合に元に戻るかどうかは、接続プールの動作によります。

<a id="handle-states"></a>
### ハンドルの状態

| 状態 | クエリのメソッド | `commit()` | `rollback()` | `close()` |
|---|---|---|---|---|
| 進行中 | 実行 | コミット -> 終了 | ロールバック -> 終了 | ロールバック後にリソースを解放 -> クローズ済み |
| 終了（コミットまたはロールバック） | `LQL-4057` | `LQL-4057` | `LQL-4057` | リソースを解放 -> クローズ済み |
| クローズ済み | `LQL-4057` | `LQL-4057` | `LQL-4057` | 何もしない |

- コミットが失敗すると例外が発生し、ハンドルは終了の状態になります。その後の `close()` はリソースの解放だけを行います。
- 終了したハンドルでは、`entityManager()` も `LQL-4057` です。
- ハンドルが進行中のときに作ったクエリオブジェクトも、ハンドルが終わった後に実行すると、SQL を送る前に `LQL-4057` が発生します。ローカルモードと Spring モードで同じです。
- ハンドルが進行中のときに開いた `toStream()` のストリームは、開くときだけチェックします。トランザクションが終わった後にストリームを読む使い方はサポートしません。ストリームは、ハンドルの中で読んで閉じなければなりません。

ハンドルには `begin()` がありません。同じセッションでトランザクションをもう一度始めるコードはコンパイルできません。
別のトランザクションがさらに必要なら、`qb.begin()` でハンドルをもう 1 つ開きます（[14.5](#145-independent-transactions)）。

1 つのハンドルは、一度に 1 つのスレッドまたは 1 つのコルーチンだけで使います。順番に使うことはローカルモードで可能ですが、同時に使うことはサポートしません（チェックはしない）。

<a id="queries-interface"></a>
### 共通インターフェース `Queries`

`QueryBuilder` とハンドルは、どちらも `Queries` を実装します。パラメーターを `Queries` で受け取る関数には、ビルダーもハンドルも渡せます。

<!-- region: KotlinTransactionTest.kt#tx-queries -->
```kotlin
/** A helper written against Queries: it takes the builder and a handle. */
private fun activeCount(q: Queries): Long = q.from(Order::class.java).where { it.isActive }.count()
```

コード例: [`KotlinTransactionTest.kt`](https://github.com/lambdaql/lambdaql/blob/main/query/src/test/kotlin/org/lambdaql/query/KotlinTransactionTest.kt)（`tx-use-basic`、`tx-use-close`、`tx-queries`）。

<a id="142-callbacks"></a>
## 14.2 コールバック（`transaction`、`runTransaction`）

`transaction` と `runTransaction` は、処理が投げる例外の型 `E` を型引数で受け取る Java のメソッドです。Kotlin は `E` を推論できないので、型引数を自分で書かなければなりません。

<!-- region: KotlinTransactionTest.kt#tx-typed -->
```kotlin
// Kotlin cannot infer the exception type E of the Java callback: write the type arguments
val moved = qb.transaction<Int, RuntimeException> { tx ->
    tx.update(Order::class.java).set { it.price = it.price + 1.0 }.where { it.isActive }.execute()
}
qb.runTransaction<RuntimeException> { tx ->
    tx.delete(Order::class.java).where { it.price > 55.0 }.execute()
}
```

2 つのメソッドのルールは同じです。

- 処理が正常に終わり、ハンドルが進行中ならコミットします。
- 処理の中で `tx.commit()` または `tx.rollback()` を呼んでいれば、もう一度コミットはしません。処理の中のロールバックはエラーではありません。
- 処理が例外を投げると、ロールバックして同じ例外をもう一度投げます。ロールバック中の例外は、元の例外の suppressed に付きます。
- ハンドルは常に閉じます。

処理は Java の関数型インターフェースなのでインライン化されず、処理の中で suspend 関数は呼べません。コルーチンでは `begin().use { }` を使います。

コード例: [`KotlinTransactionTest.kt`](https://github.com/lambdaql/lambdaql/blob/main/query/src/test/kotlin/org/lambdaql/query/KotlinTransactionTest.kt)（`tx-typed`）。

<a id="143-options"></a>
## 14.3 オプション（`TxOptions`）

`TxOptions` は、分離レベルと読み取り専用を指定します。変更できないオブジェクトなので、各メソッドは新しいオブジェクトを返し、定数に置いて共有できます。
オプションのない形は `TxOptions.of()`（データベースのデフォルトの分離レベル、読み取り専用ではない）と同じです。

<!-- region: KotlinTransactionTest.kt#tx-read-only -->
```kotlin
qb.begin(TxOptions.of().isolation(Isolation.READ_COMMITTED).readOnly()).use { tx ->
    assertEquals(3, tx.from(Order::class.java).where { it.isActive }.toList().size)
    // UPDATE, DELETE, INSERT and upsert fail before any SQL is sent (LQL-4058)
    assertThrows(IllegalStateException::class.java) { tx.delete(Order::class.java).all().execute() }
    tx.commit()
}
```

<a id="isolation-level"></a>
### 分離レベル

`Isolation` の値は `READ_UNCOMMITTED`、`READ_COMMITTED`、`REPEATABLE_READ`、`SERIALIZABLE` です。

- データベースやトランザクションマネージャーがサポートしないレベルなら、そのエラーをそのまま渡します。たとえば Oracle は `READ_COMMITTED` と `SERIALIZABLE` だけをサポートします（Oracle のドキュメントに基づく）。
- ローカルモードは、ハンドルの接続に分離レベルを設定し、ハンドルを閉じるときに同じ接続を前のレベルに戻してから接続を返します。接続プールが元に戻さなくても、前のレベルに戻ります（5 つの DB で実測）。
- Spring モードは、分離レベルをトランザクション定義に渡します。適用と復元はトランザクションマネージャーが行います。`JpaTransactionManager` は接続に設定し、トランザクションが終わると元に戻します（1 つの物理接続で実測）。
- JTA では、トランザクションマネージャーと DataSource の設定によって結果が異なります（[14.6](#146-jta)）。

<a id="read-only"></a>
### 読み取り専用

- 読み取り専用トランザクションで `update`、`delete`、`insert`、`upsert` を実行すると、SQL を送る前に `LQL-4058` が発生します。ローカルモードと Spring モード（JTA を含む）で同じです。
- プロシージャと DB 関数の呼び出し（`call`、`exec`）はチェックしません。呼び出しが何を変えるかを lambdaQL は知ることができないからです。
- ローカルモードで読んだエンティティは読み取り専用で、flush しないので、エンティティを変えても保存されません。

コード例: [`KotlinTransactionTest.kt`](https://github.com/lambdaql/lambdaql/blob/main/query/src/test/kotlin/org/lambdaql/query/KotlinTransactionTest.kt)（`tx-read-only`）。

<a id="144-local-mode-and-spring-mode"></a>
## 14.4 ローカルモードと Spring モード

| | ローカルモード | Spring モード |
|---|---|---|
| 対象のビルダー | `QueryBuilder(emf)`、`QueryBuilder(em)`、`SpringQueryBuilder` ではない、自分で定義した `QueryBuilder` の Bean | lambdaQL の Spring Boot 自動構成の `QueryBuilder` の Bean と、自分で作った `SpringQueryBuilder` |
| トランザクション | 新しいセッションのローカルトランザクション | Spring の `REQUIRES_NEW` トランザクション（JPA、JTA）。open-in-view ではリクエストの永続コンテキストを共有 |
| Spring のリポジトリー、`@Transactional(REQUIRED)` 関数の参加 | 参加しない | 参加する |
| コルーチンのスレッドの切り替え | 維持される | サポートしない（別のスレッドでの使用は `LQL-4060`）。[14.8](#148-coroutines) のレシピを使う |
| 仮想スレッド | 動く | 未測定（Spring のトランザクション自体は仮想スレッドで動く、実測） |
| JTA の永続化ユニット | `LQL-4059` | 動く |
| 分離レベル | データベースに従う | トランザクションマネージャーと DataSource の設定に従う |

<a id="local-mode"></a>
### ローカルモード

`begin()` は、ビルダーの `EntityManagerFactory`（`QueryBuilder(em)` なら `em` のファクトリー）から常に新しいセッションを開き、ローカルトランザクションを始めます。
ハンドルはセッションを参照で持つので、スレッドに結び付きません。セッションは、閉じるまで接続を 1 つ保持します。

`QueryBuilder(em)` の `em` に開いているトランザクションがあっても、ハンドルはそのトランザクションに参加しません。

<a id="spring-mode"></a>
### Spring モード

lambdaQL の Spring Boot 自動構成の `QueryBuilder` の Bean は `SpringQueryBuilder` です。この Bean の `begin()` は、アプリケーションの `PlatformTransactionManager` で `REQUIRES_NEW` トランザクションを始めます。

<!-- region: ManualKotlinBeansTest.kt#tx-spring -->
```kotlin
qb.begin().use { tx ->
    tx.update(Member::class.java).set { it.grade = 9 }.where { it.name == "Kim" }.execute()
    // a Spring Data repository joins the transaction of the handle
    repository.save(Member("Yoon", true, 2, null))
    tx.commit()
}
```

- ハンドルの中の lambdaQL のクエリ、Spring Data のリポジトリー、`@Transactional(REQUIRED)` 関数は、すべてハンドルのトランザクションに参加します。
- `@Transactional` の中で `qb.begin()` を呼ぶと、Spring が外側のトランザクションを中断し、ハンドルが終わると再開します。外側のトランザクションがロールバックされても、ハンドルでコミットした変更は残ります。
- トランザクションマネージャーは、コンテキストに 1 つだけあるもの、または `@Primary` のものを使います。1 つに決められなければ、`begin()` で `LQL-4062` が発生します。
- トランザクションマネージャーは、ビルダーの永続化ユニットを管理していなければなりません。管理していなければ（`DataSourceTransactionManager`、別の永続化ユニットの `JpaTransactionManager`）、`begin()` は、始めたトランザクションをロールバックし、`LQL-4064` が発生します。
  永続化ユニットが 2 つ以上なら、`SpringQueryBuilder(共有 EntityManager, PlatformTransactionManager)` でそのユニットのトランザクションマネージャーを指定します（[12.8](12-spring-data-jpa.md#128-the-querybuilder-bean)）。
- `transaction(...)` と `runTransaction(...)` も、同じ Spring のトランザクションで実行されます。
- ハンドルに参加したコードがトランザクションをロールバック専用（rollback-only）にすると、コミットするときに Spring がロールバックし、`UnexpectedRollbackException` を投げます（実測）。`TransactionTemplate` と同じです。

**自分で定義した `QueryBuilder` の Bean。** `QueryBuilder` の Bean を自分で定義すると、自動構成の Bean は作られません。その Bean が `QueryBuilder(共有 EntityManager)` なら、クエリは現在のトランザクションに参加しますが、`begin()` はローカルモードです。
自分で定義した Bean で Spring モードを使うには、`SpringQueryBuilder` を作ります。上の例の `qb` は、[12.5](12-spring-data-jpa.md#sort-policy-with-spring) の `KtLambdaQlConfig` にある `queryBuilder` の Bean（`SpringQueryBuilder`）です。

**open-in-view。** open-in-view のリクエストで、実際のトランザクションなしに `qb.begin()` を呼ぶと、Spring はリクエストの `EntityManager` でハンドルのトランザクションを実行します（実測）。
ハンドルはリクエストの永続コンテキストを共有し、ハンドルをコミットするときに、リクエストでそれより前に変更したエンティティも flush されます。Spring の `@Transactional(REQUIRES_NEW)` と同じ動作です。

<a id="spring-mode-rules"></a>
### Spring モードのルール

Spring のトランザクションはスレッドに結び付くので、Spring モードのハンドルには次のルールがあります。ローカルモードのハンドルには当てはまりません。

| ルール | 違反した場合 |
|---|---|
| ハンドルを開いたスレッドだけで使います。クエリのメソッド、`entityManager()`、`commit()`、`rollback()`、`close()` と、ハンドルで作ったクエリオブジェクトの実行をすべてチェックします | `LQL-4060`。別のスレッドの `close()` は、開いたスレッドに結び付いた Spring のリソースを解放できないのでエラーになるだけで、リソースは残ることがあります |
| ハンドルのトランザクションがスレッドの現在のトランザクションであるときだけ使います。ハンドルの中で始めた別のトランザクション（後で開いたハンドル、`@Transactional(REQUIRES_NEW)`、`TransactionTemplate`）や `NOT_SUPPORTED` の範囲が進行中なら、それを先に終えなければなりません | `LQL-4063`。クエリのメソッド、クエリオブジェクトの実行、`entityManager()`、`commit()`、`rollback()` は、何も変えずに失敗します。ハンドルのトランザクションに参加するコード（`REQUIRED`）では使えます |
| 1 つのスレッドのハンドルは、開いた順の逆順に閉じます（`use`） | 後で開いたハンドルが開いたまま `close()` を呼ぶと、後で開いたハンドルからロールバックし、このハンドルもロールバックした後に `LQL-4061` が発生します。スレッドに Spring のトランザクションのリソースは残りません |

`close()` の解放処理は、`LQL-4063` のチェックでは止めません。ハンドルの中で Spring の API で始めたトランザクション（`PlatformTransactionManager.getTransaction(...)` の `REQUIRES_NEW` など）は、ハンドルを閉じる前に終えなければなりません。
内側のトランザクションが進行中のときに外側のハンドルを閉じると、`close()` はエラーなしで終わりますが、内側のトランザクションのリソースもスレッドから解放されます。その後の内側のトランザクションのコミットは `IllegalStateException` で失敗し、接続が 1 つプールに戻りません（実測）。
lambdaQL はこの場合をチェックしません。どちらのトランザクションを片付けても、もう一方のトランザクションのリソースが残るからです。

コード例: [`ManualKotlinBeansTest.kt`](https://github.com/lambdaql/lambdaql/blob/main/spring-data-jpa/src/test/kotlin/org/lambdaql/spring/ManualKotlinBeansTest.kt)（`tx-spring`、`beans`）。

<a id="145-independent-transactions"></a>
## 14.5 独立したトランザクションの注意点

ハンドルは、呼び出し側のトランザクションとは別の新しいトランザクションです。外側のトランザクションの中でハンドルを開くときは、次の点を確認しなければなりません。

- **自己デッドロック。** 外側のトランザクションがロックした行をハンドルで更新すると、ハンドルは外側のトランザクションが終わるのを待ち、外側のトランザクションはハンドルが終わるのを待ちます。ロック待ちの制限時間まで止まります。制限はデータベースのデフォルトに従い、MySQL は 50 秒、PostgreSQL と Oracle は制限がありません（データベースのドキュメントに基づく、未測定）。
- **インデックスのない条件。** MySQL と MariaDB のデフォルトの分離レベル（REPEATABLE READ）で、インデックスのないカラムを条件にした `UPDATE` は、読んだ行とその間のギャップをすべてロックします。外側のトランザクションがこのような更新をすると、ハンドルは別の行を更新するときや新しい行を挿入するときも待ちます（実測: MariaDB 10.11、MySQL 8.4）。2 つのトランザクションの更新の条件をどちらも主キーにすれば、互いに異なる行の更新と新しい行の挿入は待ちません（実測）。
- **分離。** ローカルモードのハンドルは、外側のトランザクションがコミットしていない変更を読みません（実測）。ハンドルでコミットした変更は、外側のトランザクションがロールバックされても残ります。
- **接続の数。** `@Transactional` の中でハンドルを開くと、1 つのスレッドが接続を 2 つ使います（[14.7](#147-virtual-threads-and-connections)）。
- **open-in-view。** Spring モードで、実際のトランザクションがないリクエストなら、ハンドルがリクエストの永続コンテキストを共有します（[14.4](#spring-mode)）。

<a id="146-jta"></a>
## 14.6 JTA

Spring モードのハンドルは、`JtaTransactionManager` でも動きます。外側のトランザクションは `REQUIRES_NEW` で中断され、ハンドルが終わると再開します（Spring Boot 4.1.2、Atomikos 6.0.1、MariaDB 10.11 XA で実測）。
読み取り専用のハンドルの DML のチェック（`LQL-4058`）も同じです。

ローカルモードは、JTA の永続化ユニットでは使えません。`begin()` が `LQL-4059` で失敗します。Spring のアプリケーションでは、自動構成の Bean または `@Transactional` を使います。

**分離レベル。** JTA では、lambdaQL は接続に分離レベルを設定せず、トランザクション定義に渡すだけです（実測）。

| `JtaTransactionManager` の設定 | 分離レベルを指定した `begin(TxOptions)` |
|---|---|
| デフォルト | `InvalidIsolationLevelException` をそのまま渡す |
| `setAllowCustomIsolationLevels(true)` だけを設定 | 例外なしで無視される |

分離レベルを適用するには、次の 3 つがすべて必要です（Spring Boot 4、Atomikos 6.0.1、MariaDB XA で実測）。この結果はリポジトリの外の構成で実測したもので、リポジトリのテストでは再現しません。

1. `JtaTransactionManager.setAllowCustomIsolationLevels(true)`。
2. DataSource の層で接続を受け取るときに `TransactionSynchronizationManager.getCurrentTransactionIsolationLevel()` の値を接続に設定し、接続を閉じるときに元の値に戻す処理。
3. Hibernate の接続処理モード `DELAYED_ACQUISITION_AND_RELEASE_BEFORE_TRANSACTION_COMPLETION`（`hibernate.connection.handling_mode`）。

3 つの条件をそろえた構成では、指定した分離レベルは `REQUIRES_NEW` の内側のトランザクションにだけ適用され、次のトランザクションでは元のレベルに戻りました（実測）。

**接続処理モード。** MariaDB XA では、ハンドルとは関係なく、3 番の接続処理モードが必要でした。この設定がないと、JTA のトランザクションの 2 番目の文が `XAER_INVAL` で失敗し、lambdaQL を使わない JPA のコードでも同じでした（実測）。

<a id="147-virtual-threads-and-connections"></a>
## 14.7 仮想スレッドと接続の数

ローカルモードのハンドルは仮想スレッドで動きます（実測）。[14.8](#148-coroutines) の例は、コルーチンを仮想スレッドのディスパッチャーで実行します。
Spring のトランザクションは仮想スレッドごとに別々に結び付くので、仮想スレッドでも動きます（`@Transactional` と `PlatformTransactionManager` で実測）。Spring モードのハンドルを仮想スレッドで開いた場合は測定していません。

- ハンドルは、閉じるまで接続を 1 つ使います。仮想スレッドは同時に実行する処理の数を大きく増やすので、接続プールのサイズを超えるスレッドは接続を待ちます。
- `@Transactional` の中でハンドルを開くと、1 つのスレッドが接続を 2 つ使います。すべてのスレッドが外側の接続を持ったままハンドルの接続を待つとプールが枯渇するので、プールのサイズと同時に実行する処理の数を一緒に決めなければなりません。
- JDK 21.0.7 で JFR（`jdk.VirtualThreadPinned`）によって確認した範囲では、lambdaQL、JDBC ドライバー、HikariCP で発生した pinning はありませんでした（H2、MariaDB、PostgreSQL で実測。Oracle、MySQL は未測定）。

<a id="148-coroutines"></a>
## 14.8 コルーチン

コルーチンは、中断点の後に別のスレッドで再開することがあります。Spring のトランザクションはスレッドに結び付くので、トランザクションの手段によって使い方が異なります。

| 方法 | トランザクションの中の suspend 呼び出し | Spring のリポジトリーの参加 |
|---|---|---|
| ローカルモードのハンドル（`QueryBuilder(emf).begin().use { }`） | 可能（別のスレッドで再開しても維持） | 参加しない |
| Spring の方法 1: `@Transactional` のブロッキング関数（suspend ではない）をコルーチンから呼ぶ | 不可 | 参加する |
| Spring の方法 2: トランザクションごとに 1 つの仮想スレッドに固定したディスパッチャー | 可能（同じスレッドで再開） | 参加する |

<a id="coroutines-local-mode"></a>
### ローカルモードのハンドル

<!-- region: KotlinTransactionTest.kt#tx-use -->
```kotlin
// the dispatcher runs every resumption of the coroutine on a new virtual thread
Executors.newVirtualThreadPerTaskExecutor().asCoroutineDispatcher().use { virtual ->
    runBlocking {
        withContext(virtual) {
            // use closes the handle (a rollback when it is not committed); it is inline, so suspend calls are allowed
            qb.begin().use { tx ->
                tx.update(Order::class.java).set { it.price = 99.0 }.where { it.price == 10.0 }.execute()
                delay(10)                       // the coroutine may resume on another thread
                yield()
                // the handle is a reference to its session: it still works on the new thread
                tx.update(Order::class.java).set { it.price = 98.0 }.where { it.price == 20.0 }.execute()
                tx.commit()
            }
        }
    }
}
```

- ブロックの中で `delay` のような suspend 関数を呼べます。別のスレッドで再開しても、ハンドルは同じセッションを使います。
- コルーチンがキャンセルされるか、`withTimeout` がタイムアウトで終わると、例外が `use` を通るときにハンドルを閉じるので、ロールバックします（実測）。

<a id="coroutines-spring-blocking"></a>
### Spring の方法 1: ブロッキング関数

トランザクションは、suspend ではない `@Transactional` 関数の中に置きます。コルーチンはその関数を呼ぶだけです。

<!-- region: KotlinTransactionTest.kt#tx-spring-service -->
```kotlin
@Transactional
open fun raiseActive(delta: Double): Int =
    qb.update(Order::class.java).set { it.price = it.price + delta }.where { it.isActive }.execute()
```

<!-- region: KotlinTransactionTest.kt#tx-spring-blocking -->
```kotlin
// pattern 1: the transaction is in a blocking function (@Transactional, not suspend); the coroutine only calls it
Executors.newVirtualThreadPerTaskExecutor().asCoroutineDispatcher().use { virtual ->
    runBlocking {
        withContext(virtual) { priceService.raiseActive(5.0) }
    }
}
```

関数全体が 1 つのスレッドで実行されるので、トランザクションの中では suspend 関数を呼べません。
`@Transactional` を付けた suspend 関数と `JpaTransactionManager` の組み合わせは確認していません（未測定）。

<a id="coroutines-spring-single-thread"></a>
### Spring の方法 2: トランザクションごとに 1 つのスレッド

トランザクションごとに 1 つの仮想スレッドのディスパッチャーを作り、そのディスパッチャーでトランザクションを始めて終えます。コルーチンは常に同じスレッドで再開するので、トランザクションの中で suspend 関数を呼べます。

<!-- region: KotlinTransactionTest.kt#tx-spring-pattern2 -->
```kotlin
// pattern 2: one virtual thread for the whole transaction. The Spring transaction is bound to that thread, so
// the coroutine may suspend inside it and always resumes on the same thread.
suspend fun <T> inTransaction(work: suspend () -> T): T =
    Executors.newSingleThreadExecutor(Thread.ofVirtual().factory()).asCoroutineDispatcher().use { single ->
        withContext(single) {
            val status = txManager.getTransaction(DefaultTransactionDefinition())
            try {
                val result = work()
                txManager.commit(status)
                result
            } catch (e: Throwable) {
                // a cancelled coroutine must still roll back: NonCancellable lets the cleanup run
                withContext(NonCancellable) { if (!status.isCompleted) txManager.rollback(status) }
                throw e
            }
        }
    }

runBlocking {
    inTransaction {
        // springQb uses the shared entity manager of Spring: it joins the transaction of this thread
        springQb.update(Order::class.java).set { it.price = 99.0 }.where { it.price == 10.0 }.execute()
        delay(10)
        yield()
        springQb.update(Order::class.java).set { it.price = 98.0 }.where { it.price == 20.0 }.execute()
    }
}
```

- `springQb` は、Spring の共有 `EntityManager` で作ったビルダーです。同じスレッドの Spring のトランザクションに参加します。
- 処理が例外を投げるか、コルーチンがキャンセルされると、ロールバックします（実測）。キャンセルされたコルーチンでもロールバックが実行されるように、`NonCancellable` を使います。
- 同じディスパッチャーの中で Spring モードのハンドル（`qb.begin().use { }`）を開く形は測定していません（未測定）。

コード例: [`KotlinTransactionTest.kt`](https://github.com/lambdaql/lambdaql/blob/main/query/src/test/kotlin/org/lambdaql/query/KotlinTransactionTest.kt)（`tx-use`、`tx-spring-service`、`tx-spring-blocking`、`tx-spring-pattern2`）。

<a id="149-errors"></a>
## 14.9 エラー

すべて `IllegalStateException` です。メッセージは [11. エラーと言語](../11-errors-and-languages.md#error-codes) にあります。

| コード | 場合 |
|---|---|
| `LQL-4057` | 終了した、または閉じたハンドルの使用、ハンドルが終わった後のクエリオブジェクトの実行 |
| `LQL-4058` | 読み取り専用トランザクションの `update`、`delete`、`insert`、`upsert`（SQL を送る前） |
| `LQL-4059` | JTA の永続化ユニットでのローカルモードの `begin()` |
| `LQL-4060` | Spring モードのハンドルを別のスレッドで使用 |
| `LQL-4061` | Spring モードのハンドルを逆順ではない順序で閉じた（後で開いたハンドルとこのハンドルをロールバックした後） |
| `LQL-4062` | Spring のトランザクションマネージャーを 1 つに決められない |
| `LQL-4063` | Spring モードのハンドルのトランザクションが、スレッドの現在のトランザクションではない |
| `LQL-4064` | Spring モードのトランザクションマネージャーが、ビルダーの永続化ユニットを管理していない（始めたトランザクションをロールバックした後） |

データベースやトランザクションマネージャーが拒否した分離レベルは、その例外をそのまま渡します。

---

[Kotlin トラック](README.md) | 前: [13. Spring Boot 3 と 4](../13-spring-boot-versions.md) | [このページの Java 版](../java/14-transactions.md)
