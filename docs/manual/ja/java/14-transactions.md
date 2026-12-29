<a id="14-transactions-java"></a>
# 14. トランザクションハンドル（Java）

[Java トラック](README.md) | [マニュアルのホーム](../README.md) | 前: [13. Spring Boot 3 と 4](../13-spring-boot-versions.md) | [このページの Kotlin 版](../kotlin/14-transactions.md)

---

トランザクションハンドルは、lambdaQL が開いて閉じるトランザクションです。`qb.begin()` がハンドル（`TxQueryBuilder`）を返し、ハンドルのクエリはすべてそのトランザクションで実行されます。
Spring なしでも複数の文を 1 つのトランザクションにまとめられ、Spring のアプリケーションでは、`TransactionTemplate` と同じ位置付けのプログラムによる手段になります。

| 手段 | 用途 | 節 |
|---|---|---|
| `qb.begin()`、`qb.begin(TxOptions)` | ハンドルを開き、`commit()`、`rollback()`、`close()` を直接呼び出す | [14.1](#141-opening-and-closing-a-handle) |
| `qb.transaction(...)`、`qb.runTransaction(...)` | 処理をラムダ式で渡すと、コミット、ロールバック、クローズを lambdaQL が行う | [14.2](#142-callbacks) |
| `TxOptions` | 分離レベルと読み取り専用 | [14.3](#143-options) |

ハンドルが開くトランザクションは、ビルダーによってローカルモードまたは Spring モードで動作します（[14.4](#144-local-mode-and-spring-mode)）。

<a id="141-opening-and-closing-a-handle"></a>
## 14.1 ハンドルを開く、閉じる（`begin`）

<!-- region: LocalTransactionTest.java#tx-begin -->
```java
try (TxQueryBuilder tx = qb.begin()) {
    tx.update(Order.class).set(o -> o.setPrice(99)).where(o -> o.getStatus() == 1).execute();
    // the handle sees its own change before the commit
    List<Order> changed = tx.from(Order.class).where(o -> o.getPrice() == 99).toList();
    assertEquals(1, changed.size());
    // JPA calls in the same transaction
    tx.entityManager().persist(new Customer(7, "c7", null));
    tx.commit();
}
```

- ハンドルは、`QueryBuilder` と同じクエリのメソッド（`from`、`update`、`delete`、`insert`、`upsert`、`call`、`exec`、`with`）を持ちます。共通のインターフェースは `Queries` です。
- ハンドルは、コミットの前でも自分の変更を参照します。
- `entityManager()` は、ハンドルのトランザクションの `EntityManager` を返します。lambdaQL にない JPA の呼び出し（`persist` など）に使います。
- `commit()` を呼び出さずに閉じるとロールバックします。ハンドルは必ず try-with-resources で開く必要があります。

<!-- region: LocalTransactionTest.java#tx-rollback -->
```java
try (TxQueryBuilder tx = qb.begin()) {
    tx.delete(Order.class).where(o -> o.getStatus() == 2).execute();
    tx.rollback();                  // nothing is deleted
}
```

`entityManager()` が返した `EntityManager` は、ハンドルが進行中のときだけ有効です。この `EntityManager` を直接閉じず、ハンドルを閉じます。
直接閉じると、lambdaQL が分離レベルを元に戻す前に接続がプールへ返ります。この場合に元に戻るかどうかは、接続プールの動作によります。

<a id="handle-states"></a>
### ハンドルの状態

| 状態 | クエリのメソッド | `commit()` | `rollback()` | `close()` |
|---|---|---|---|---|
| 進行中 | 実行 | コミット -> 終了済み | ロールバック -> 終了済み | ロールバックしてからリソースを解放 -> クローズ済み |
| 終了済み（コミットまたはロールバック） | `LQL-4057` | `LQL-4057` | `LQL-4057` | リソースを解放 -> クローズ済み |
| クローズ済み | `LQL-4057` | `LQL-4057` | `LQL-4057` | 何もしない |

- コミットが失敗すると例外が発生し、ハンドルは終了済みの状態になります。その後の `close()` はリソースを解放するだけです。
- 終了したハンドルでは、`entityManager()` も `LQL-4057` です。
- ハンドルが進行中のときに作ったクエリオブジェクトも、ハンドルが終わった後に実行すると、SQL を送る前に `LQL-4057` が発生します。ローカルモードと Spring モードで同じです。
- ハンドルが進行中のときに開いた `toStream()` のストリームは、開くときだけ検査します。トランザクションが終わった後にストリームを読む使い方はサポートしません。ストリームはハンドルの中で読み、閉じる必要があります。

ハンドルには `begin()` がありません。同じセッションでトランザクションを再び開始するコードはコンパイルできません。
別のトランザクションがさらに必要なら、`qb.begin()` でハンドルをもう 1 つ開きます（[14.5](#145-independent-transactions)）。

1 つのハンドルは、一度に 1 つのスレッドだけで使います。複数のスレッドが順番に使うことはローカルモードで可能で、同時に使うことはサポートしません（検査しません）。

<a id="queries-interface"></a>
### 共通のインターフェース `Queries`

`QueryBuilder` とハンドルは、どちらも `Queries` を実装します。パラメーターを `Queries` で受け取るメソッドには、ビルダーもハンドルも渡せます。

<!-- region: QueriesTest.java#helper -->
```java
/** A helper written against the interface, not against a concrete builder. */
static long activeCount(Queries q) {
    return q.from(Order.class).where(o -> o.isActive()).count();
}
```

コード例: [`LocalTransactionTest.java`](https://github.com/lambdaql/lambdaql/blob/main/query/src/test/java/org/lambdaql/query/LocalTransactionTest.java)（`tx-begin`、`tx-rollback`）、[`QueriesTest.java`](https://github.com/lambdaql/lambdaql/blob/main/query/src/test/java/org/lambdaql/query/QueriesTest.java)（`helper`）。

<a id="142-callbacks"></a>
## 14.2 コールバック（`transaction`、`runTransaction`）

処理をラムダ式で渡すと、lambdaQL がハンドルを開き、処理が終わるとコミットして閉じます。結果のある処理には `transaction`、結果のない処理には `runTransaction` を使います。

<!-- region: TransactionCallbackTest.java#tx-callback -->
```java
int n = qb.transaction(tx ->
        tx.update(Order.class).set(o -> o.setPrice(99)).where(o -> o.getStatus() <= 2).execute());
```

<!-- region: TransactionCallbackTest.java#tx-run -->
```java
qb.runTransaction(tx -> tx.delete(Order.class).where(o -> o.getStatus() == 3).execute());
```

2 つのメソッドのルールは同じです。

- 処理が正常に終わり、ハンドルが進行中ならコミットします。
- 処理の中で `tx.commit()` または `tx.rollback()` を呼び出していれば、再びコミットすることはありません。処理の中のロールバックはエラーではありません。
- 処理が例外を投げると、ロールバックして同じ例外を再び投げます。ロールバック中の例外は、元の例外の suppressed として付きます。
- ハンドルは必ず閉じます。

<!-- region: TransactionCallbackTest.java#tx-rollback-inside -->
```java
int n = qb.transaction(tx -> {
    int updated = tx.update(Order.class).set(o -> o.setPrice(99)).where(o -> o.getStatus() == 1).execute();
    tx.rollback();                  // the work decides: no commit, no exception
    return updated;
});
```

**checked 例外。** 処理が投げる checked 例外の型は、Java がラムダ式の本体から推論します。
checked 例外がなければ、呼び出し側に `try` や `throws` は必要なく、checked 例外があれば、その例外をそのまま受け取ります。

<!-- region: TransactionCallbackTest.java#tx-checked -->
```java
try {
    qb.runTransaction(tx -> {
        tx.update(Order.class).set(o -> o.setPrice(99)).where(o -> o.getStatus() == 1).execute();
        throw failure;
    });
} catch (IOException e) {
    // the work failed: the update was rolled back, and the same exception comes out
    caught = e;
}
```

コード例: [`TransactionCallbackTest.java`](https://github.com/lambdaql/lambdaql/blob/main/query/src/test/java/org/lambdaql/query/TransactionCallbackTest.java)（`tx-callback`、`tx-run`、`tx-rollback-inside`、`tx-checked`）。

<a id="143-options"></a>
## 14.3 オプション（`TxOptions`）

`TxOptions` は、分離レベルと読み取り専用を指定します。変更できないオブジェクトなので、各メソッドは新しいオブジェクトを返し、定数に置いて共有できます。

<!-- region: TxQueryBuilderStateTest.java#tx-options -->
```java
TxOptions base = TxOptions.of();
TxOptions options = base.isolation(Isolation.SERIALIZABLE).readOnly();
assertEquals(Isolation.SERIALIZABLE, options.isolationLevel());
assertTrue(options.isReadOnly());
// each method returns a new object; the first one is unchanged
assertNull(base.isolationLevel());
assertTrue(!base.isReadOnly());
```

`begin(TxOptions)`、`transaction(TxOptions, ...)`、`runTransaction(TxOptions, ...)` に渡します。オプションのない形は、`TxOptions.of()`（データベースのデフォルトの分離レベル、読み取り専用ではない）と同じです。

<!-- region: TransactionCallbackTest.java#tx-isolation -->
```java
int n = qb.transaction(TxOptions.of().isolation(Isolation.READ_COMMITTED),
        tx -> tx.update(Order.class).set(o -> o.setPrice(99)).where(o -> o.getStatus() == 1).execute());
```

<a id="isolation-level"></a>
### 分離レベル

`Isolation` の値は `READ_UNCOMMITTED`、`READ_COMMITTED`、`REPEATABLE_READ`、`SERIALIZABLE` です。

- データベースやトランザクションマネージャーがサポートしないレベルなら、そのエラーをそのまま渡します。たとえば Oracle は `READ_COMMITTED` と `SERIALIZABLE` だけをサポートします（Oracle のドキュメントに基づく）。
- ローカルモードは、ハンドルの接続に分離レベルを設定し、ハンドルを閉じるときに同じ接続を以前のレベルに戻してから接続を返します。接続プールが元に戻さなくても、以前のレベルに戻ります（5 つの DB で実測）。
- Spring モードは、分離レベルをトランザクションの定義に渡します。適用と復元はトランザクションマネージャーが行います。`JpaTransactionManager` は接続に設定し、トランザクションが終わると元に戻します（1 つの物理接続で実測）。
- JTA では、トランザクションマネージャーと DataSource の設定によって結果が異なります（[14.6](#146-jta)）。

<a id="read-only"></a>
### 読み取り専用

<!-- region: LocalTransactionTest.java#tx-read-only -->
```java
try (TxQueryBuilder tx = qb.begin(TxOptions.of().readOnly())) {
    List<Order> rows = tx.from(Order.class).orderBy(o -> asc(o.getPrice())).toList();
    assertEquals(3, rows.size());
    tx.commit();
}
```

- 読み取り専用のトランザクションで `update`、`delete`、`insert`、`upsert` を実行すると、SQL を送る前に `LQL-4058` が発生します。ローカルモードと Spring モード（JTA を含む）で同じです。
- プロシージャと DB 関数の呼び出し（`call`、`exec`）は検査しません。呼び出しが何を変更するかを lambdaQL が知ることはできないからです。
- ローカルモードで読んだエンティティは読み取り専用で、flush しないので、エンティティを変更しても保存されません。

コード例: [`TxQueryBuilderStateTest.java`](https://github.com/lambdaql/lambdaql/blob/main/query/src/test/java/org/lambdaql/query/TxQueryBuilderStateTest.java)（`tx-options`）、[`TransactionCallbackTest.java`](https://github.com/lambdaql/lambdaql/blob/main/query/src/test/java/org/lambdaql/query/TransactionCallbackTest.java)（`tx-isolation`）、[`LocalTransactionTest.java`](https://github.com/lambdaql/lambdaql/blob/main/query/src/test/java/org/lambdaql/query/LocalTransactionTest.java)（`tx-read-only`）。

<a id="144-local-mode-and-spring-mode"></a>
## 14.4 ローカルモードと Spring モード

| | ローカルモード | Spring モード |
|---|---|---|
| 対象のビルダー | `new QueryBuilder(emf)`、`new QueryBuilder(em)`、`SpringQueryBuilder` ではない、自分で定義した `QueryBuilder` の Bean | lambdaQL の Spring Boot 自動構成の `QueryBuilder` の Bean と、自分で作った `SpringQueryBuilder` |
| トランザクション | 新しいセッションのローカルトランザクション | Spring の `REQUIRES_NEW` トランザクション（JPA、JTA）。open-in-view ではリクエストの永続コンテキストを共有 |
| Spring のリポジトリ、`@Transactional(REQUIRED)` のメソッドの参加 | 参加しない | 参加する |
| スレッド | 順番に複数のスレッドで使用可能（コルーチン、リアクティブ） | 開いたスレッドだけで使用（`LQL-4060`） |
| 仮想スレッド | 動作する | 未測定（Spring のトランザクション自体は仮想スレッドで動作する、実測） |
| JTA の永続化ユニット | `LQL-4059` | 動作する |
| 分離レベル | データベースに従う | トランザクションマネージャーと DataSource の設定に従う |

<a id="local-mode"></a>
### ローカルモード

`begin()` は、ビルダーの `EntityManagerFactory`（`new QueryBuilder(em)` なら `em` のファクトリー）から常に新しいセッションを開き、ローカルトランザクションを開始します。
ハンドルはセッションを参照として持つので、スレッドに結び付きません。セッションは、閉じるまで 1 つの接続を保持します。

`new QueryBuilder(em)` の `em` に開いているトランザクションがあっても、ハンドルはそのトランザクションに参加しません。

<a id="spring-mode"></a>
### Spring モード

lambdaQL の Spring Boot 自動構成の `QueryBuilder` の Bean は `SpringQueryBuilder` です。この Bean の `begin()` は、アプリケーションの `PlatformTransactionManager` で `REQUIRES_NEW` トランザクションを開始します。
`qb` は注入された Bean:

<!-- region: SpringTransactionTest.java#tx-spring -->
```java
try (TxQueryBuilder tx = qb.begin()) {
    tx.update(Member.class).set(m -> m.setGrade(9)).where(m -> m.getName().equals("Kim")).execute();
    // a Spring Data repository joins the transaction of the handle
    members.save(new Member("Yoon", true, 2, null));
    tx.commit();
}
```

- ハンドルの中の lambdaQL のクエリ、Spring Data のリポジトリ、`@Transactional(REQUIRED)` のメソッドは、すべてハンドルのトランザクションに参加します。
- `@Transactional` の中で `qb.begin()` を呼び出すと、Spring が外側のトランザクションを中断し、ハンドルが終わると再開します。外側のトランザクションがロールバックされても、ハンドルでコミットした変更は残ります。
- トランザクションマネージャーは、コンテキストに 1 つだけあるもの、または `@Primary` のものを使います。1 つに決められなければ、`begin()` で `LQL-4062` が発生します。
- トランザクションマネージャーは、ビルダーの永続化ユニットを管理している必要があります。管理していなければ（`DataSourceTransactionManager`、別の永続化ユニットの `JpaTransactionManager`）、`begin()` は開始したトランザクションをロールバックし、`LQL-4064` が発生します。
  永続化ユニットが 2 つ以上あれば、`new SpringQueryBuilder(共有 EntityManager, PlatformTransactionManager)` でそのユニットのトランザクションマネージャーを指定します（[12.8](12-spring-data-jpa.md#128-the-querybuilder-bean)）。
- `transaction(...)` と `runTransaction(...)` も `begin(TxOptions)` を使うので、同じ Spring のトランザクションで実行されます。
- ハンドルに参加したコードがトランザクションをロールバック専用（rollback-only）としてマークすると、コミットするときに Spring がロールバックし、`UnexpectedRollbackException` を投げます（実測）。`TransactionTemplate` と同じです。

**自分で定義した `QueryBuilder` の Bean。** `QueryBuilder` の Bean を自分で定義すると、自動構成の Bean は作られません。その Bean が `new QueryBuilder(共有 EntityManager)` なら、クエリは現在のトランザクションに参加しますが、`begin()` はローカルモードです。
自分で定義した Bean で Spring モードを使うには、`SpringQueryBuilder` を作ります。

<!-- region: ManualJavaSpringTest.java#spring-query-builder -->
```java
@Configuration
static class QueryBuilderConfig {

    @Bean
    public QueryBuilder queryBuilder(EntityManagerFactory entityManagerFactory,
                                     ObjectProvider<PlatformTransactionManager> transactionManagers) {
        // the same as the auto-configuration: queries join the current transaction, begin() opens Spring transactions
        return new SpringQueryBuilder(SharedEntityManagerCreator.createSharedEntityManager(entityManagerFactory),
                transactionManagers);
    }
}
```

**open-in-view。** open-in-view のリクエストで、実際のトランザクションなしに `qb.begin()` を呼び出すと、Spring はリクエストの `EntityManager` でハンドルのトランザクションを実行します（実測）。
ハンドルはリクエストの永続コンテキストを共有し、ハンドルをコミットするときに、リクエストで先に変更したエンティティも flush されます。Spring の `@Transactional(REQUIRES_NEW)` と同じ動作です。

<a id="spring-mode-rules"></a>
### Spring モードのルール

Spring のトランザクションはスレッドに結び付くので、Spring モードのハンドルには次のルールがあります。ローカルモードのハンドルには当てはまりません。

| ルール | 違反した場合 |
|---|---|
| ハンドルを開いたスレッドだけで使います。クエリのメソッド、`entityManager()`、`commit()`、`rollback()`、`close()` と、ハンドルで作ったクエリオブジェクトの実行をすべて検査します | `LQL-4060`。別のスレッドの `close()` は、開いたスレッドに結び付いた Spring のリソースを解放できないので、エラーが発生するだけで、リソースは残ることがあります |
| ハンドルのトランザクションがスレッドの現在のトランザクションであるときだけ使います。ハンドルの中で開始した別のトランザクション（後で開いたハンドル、`@Transactional(REQUIRES_NEW)`、`TransactionTemplate`）や `NOT_SUPPORTED` の範囲が進行中なら、それを先に終わらせる必要があります | `LQL-4063`。クエリのメソッド、クエリオブジェクトの実行、`entityManager()`、`commit()`、`rollback()` が、何も変更せずに失敗します。ハンドルのトランザクションに参加するコード（`REQUIRED`）では使えます |
| 1 つのスレッドのハンドルは、開いた順序の逆順で閉じます（try-with-resources） | 後で開いたハンドルが開いたまま `close()` を呼び出すと、後で開いたハンドルからロールバックし、このハンドルもロールバックした後で `LQL-4061` が発生します。スレッドに Spring のトランザクションのリソースは残りません |

`close()` によるリソースの解放は、`LQL-4063` の検査では止めません。ハンドルの中で Spring の API により開始したトランザクション（`PlatformTransactionManager.getTransaction(...)` の `REQUIRES_NEW` など）は、ハンドルを閉じる前に終わらせる必要があります。
内側のトランザクションが進行中のときに外側のハンドルを閉じると、`close()` はエラーなしで終わりますが、内側のトランザクションのリソースもスレッドから解放されます。その後、内側のトランザクションのコミットは `IllegalStateException` で失敗し、1 つの接続がプールに戻りません（実測）。
lambdaQL はこの場合を検査しません。どちらのトランザクションを片付けても、もう一方のトランザクションのリソースが残るからです。

コード例: [`SpringTransactionTest.java`](https://github.com/lambdaql/lambdaql/blob/main/spring-data-jpa/src/test/java/org/lambdaql/spring/SpringTransactionTest.java)（`tx-spring`）、[`ManualJavaSpringTest.java`](https://github.com/lambdaql/lambdaql/blob/main/spring-data-jpa/src/test/java/org/lambdaql/spring/ManualJavaSpringTest.java)（`spring-query-builder`）。

<a id="145-independent-transactions"></a>
## 14.5 独立したトランザクションの注意点

ハンドルは、呼び出し側のトランザクションとは別の新しいトランザクションです。外側のトランザクションの中でハンドルを開くときは、次の点を確認する必要があります。

- **自己デッドロック。** 外側のトランザクションがロックした行をハンドルで更新すると、ハンドルは外側のトランザクションが終わるのを待ち、外側のトランザクションはハンドルが終わるのを待ちます。ロック待ちのタイムアウトまで止まります。タイムアウトはデータベースのデフォルト値に従い、MySQL は 50 秒、PostgreSQL と Oracle は制限がありません（データベースのドキュメントに基づく。未測定）。
- **インデックスのない条件。** MySQL と MariaDB のデフォルトの分離レベル（REPEATABLE READ）では、インデックスのないカラムを条件にした `UPDATE` は、読んだ行とその間のギャップをすべてロックします。外側のトランザクションがこのような更新をすると、ハンドルは、別の行を更新するときや新しい行を挿入するときも待ちます（実測: MariaDB 10.11、MySQL 8.4）。2 つのトランザクションの更新の条件をどちらも主キーにすれば、互いに異なる行の更新と新しい行の挿入は待ちません（実測）。
- **分離。** ローカルモードのハンドルは、外側のトランザクションがコミットしていない変更を読みません（実測）。ハンドルでコミットした変更は、外側のトランザクションがロールバックされても残ります。
- **接続数。** `@Transactional` の中でハンドルを開くと、1 つのスレッドが 2 つの接続を使います（[14.7](#147-virtual-threads-and-connections)）。
- **open-in-view。** Spring モードで、実際のトランザクションがないリクエストなら、ハンドルはリクエストの永続コンテキストを共有します（[14.4](#spring-mode)）。

<a id="146-jta"></a>
## 14.6 JTA

Spring モードのハンドルは `JtaTransactionManager` でも動作します。外側のトランザクションは `REQUIRES_NEW` によって中断され、ハンドルが終わると再開されます（Spring Boot 4.1.2、Atomikos 6.0.1、MariaDB 10.11 XA で実測）。
読み取り専用のハンドルの DML の検査（`LQL-4058`）も同じです。

ローカルモードは、JTA の永続化ユニットでは使えません。`begin()` が `LQL-4059` で失敗します。Spring のアプリケーションでは、自動構成の Bean か `@Transactional` を使います。

**分離レベル。** JTA では、lambdaQL は接続に分離レベルを設定せず、トランザクションの定義に渡すだけです（実測）。

| `JtaTransactionManager` の設定 | 分離レベルを指定した `begin(TxOptions)` |
|---|---|
| デフォルト | `InvalidIsolationLevelException` をそのまま渡す |
| `setAllowCustomIsolationLevels(true)` だけを設定 | 例外なしで無視される |

分離レベルを適用するには、次の 3 つがすべて必要です（Spring Boot 4、Atomikos 6.0.1、MariaDB XA で実測）。この結果はリポジトリの外の構成で実測したもので、リポジトリのテストでは再現しません。

1. `JtaTransactionManager.setAllowCustomIsolationLevels(true)`。
2. DataSource の層で、接続を受け取るときに `TransactionSynchronizationManager.getCurrentTransactionIsolationLevel()` の値を接続に設定し、接続を閉じるときに元の値に戻す処理。
3. Hibernate の接続処理モード `DELAYED_ACQUISITION_AND_RELEASE_BEFORE_TRANSACTION_COMPLETION`（`hibernate.connection.handling_mode`）。

3 つの条件をそろえた構成では、指定した分離レベルは `REQUIRES_NEW` の内側のトランザクションにだけ適用され、次のトランザクションでは元のレベルに戻りました（実測）。

**接続処理モード。** MariaDB XA では、ハンドルとは関係なく、3 番の接続処理モードが必要でした。この設定がないと、JTA のトランザクションの 2 番目の文が `XAER_INVAL` で失敗し、lambdaQL を使わない JPA のコードでも同じでした（実測）。

<a id="147-virtual-threads-and-connections"></a>
## 14.7 仮想スレッドと接続数

ローカルモードのハンドルは仮想スレッドで動作します（実測）。
Spring のトランザクションは仮想スレッドごとに別々に結び付くので、仮想スレッドでも動作します（`@Transactional` と `PlatformTransactionManager` で実測）。Spring モードのハンドルを仮想スレッドで開いた場合は測定していません。

<!-- region: VirtualThreadTransactionTest.java#tx-virtual-threads -->
```java
// one handle per virtual thread: every handle holds one connection, so threads beyond the pool size wait
List<Callable<Void>> work = new ArrayList<>();
for (int i = 1; i <= THREADS; i++) {
    short number = (short) i;
    work.add(() -> {
        try (TxQueryBuilder tx = qb.begin()) {
            tx.update(Order.class).set(o -> o.setPrice(o.getPrice() + number))
                    .where(o -> o.getStatus() == number).execute();
            tx.commit();
        }
        return null;
    });
}
List<Future<Void>> done;
try (ExecutorService virtual = Executors.newVirtualThreadPerTaskExecutor()) {
    done = virtual.invokeAll(work);     // waits for every task
}
```

- ハンドルは、閉じるまで 1 つの接続を使います。仮想スレッドは同時に行う処理の数を大きく増やすので、接続プールのサイズを超えるスレッドは接続を待ちます。
- `@Transactional` の中でハンドルを開くと、1 つのスレッドが 2 つの接続を使います。すべてのスレッドが外側の接続を持ったままハンドルの接続を待つとプールが枯渇するので、プールのサイズと同時に行う処理の数を一緒に決める必要があります。
- JDK 21.0.7 で JFR（`jdk.VirtualThreadPinned`）により確認した範囲では、lambdaQL、JDBC ドライバー、HikariCP で発生した pinning はありませんでした（H2、MariaDB、PostgreSQL で実測。Oracle、MySQL は未測定）。

コード例: [`VirtualThreadTransactionTest.java`](https://github.com/lambdaql/lambdaql/blob/main/query/src/test/java/org/lambdaql/query/VirtualThreadTransactionTest.java)（`tx-virtual-threads`）。

<a id="148-webflux"></a>
## 14.8 WebFlux

リアクティブストリームは要求ごとに異なるスレッドで実行されることがあるので、ローカルモードのハンドルを使います。購読するときにハンドルを開き、ストリームが完了するか、キャンセルされるか、失敗すると閉じます。

<!-- region: ReactiveStreamTest.java#tx-flux -->
```java
// the handle is opened per subscriber and closed when the flux completes, is cancelled or fails
Flux<Double> prices = Flux.using(() -> qb.begin(TxOptions.of().readOnly()),
                tx -> Flux.fromStream(tx.from(Order.class).orderBy(o -> asc(o.getPrice()))
                        .select(o -> o.getPrice()).fetchSize(500).toStream()),
                TxQueryBuilder::close)
        .subscribeOn(Schedulers.boundedElastic());      // the handle may move between threads (local mode)
```

- 上の例の `qb` は `new QueryBuilder(emf)` です。Spring モードのハンドルは開いたスレッドで閉じる必要があるので、この形には合いません。
- `Flux` を返す `@Transactional` のメソッドでは、メソッドが戻るときにトランザクションが終わります。その後で `Flux` を消費すると、カーソルはすでに閉じています（Spring の動作に基づく。未測定）。

コード例: [`ReactiveStreamTest.java`](https://github.com/lambdaql/lambdaql/blob/main/query/src/test/java/org/lambdaql/query/ReactiveStreamTest.java)（`tx-flux`）。

<a id="149-errors"></a>
## 14.9 エラー

すべて `IllegalStateException` です。メッセージは [11. エラーと言語](../11-errors-and-languages.md#error-codes) にあります。

| コード | 場合 |
|---|---|
| `LQL-4057` | 終了したハンドルまたは閉じたハンドルの使用、ハンドルが終わった後のクエリオブジェクトの実行 |
| `LQL-4058` | 読み取り専用のトランザクションでの `update`、`delete`、`insert`、`upsert`（SQL を送る前） |
| `LQL-4059` | JTA の永続化ユニットでのローカルモードの `begin()` |
| `LQL-4060` | Spring モードのハンドルを別のスレッドで使用 |
| `LQL-4061` | Spring モードのハンドルを逆順ではない順序で閉じた（後で開いたハンドルとこのハンドルをロールバックした後） |
| `LQL-4062` | Spring のトランザクションマネージャーを 1 つに決められない |
| `LQL-4063` | Spring モードのハンドルのトランザクションが、スレッドの現在のトランザクションではない |
| `LQL-4064` | Spring モードのトランザクションマネージャーが、ビルダーの永続化ユニットを管理していない（開始したトランザクションをロールバックした後） |

データベースやトランザクションマネージャーが拒否した分離レベルは、その例外をそのまま渡します。

---

[Java トラック](README.md) | 前: [13. Spring Boot 3 と 4](../13-spring-boot-versions.md) | [このページの Kotlin 版](../kotlin/14-transactions.md)
