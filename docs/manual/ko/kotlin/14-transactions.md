<a id="14-transactions-kotlin"></a>
# 14. 트랜잭션 핸들 (Kotlin)

[Kotlin 트랙](README.md) | [매뉴얼 홈](../README.md) | 이전: [13. Spring Boot 3과 4](../13-spring-boot-versions.md) | [이 페이지의 Java 버전](../java/14-transactions.md)

---

트랜잭션 핸들은 lambdaQL이 열고 닫는 트랜잭션입니다. `qb.begin()`이 핸들(`TxQueryBuilder`)을 반환하고, 핸들의 쿼리는 모두 그 트랜잭션에서 실행됩니다.
Spring 없이도 여러 문장을 한 트랜잭션으로 묶을 수 있고, 로컬 모드 핸들은 코루틴이 다른 스레드에서 재개되어도 유지됩니다.

Kotlin에서는 `qb.begin().use { tx -> ... }`가 기본 형태입니다. `use`는 inline 함수이므로 블록 안에서 suspend 함수를 호출할 수 있습니다.

| 수단 | 용도 | 절 |
|---|---|---|
| `qb.begin().use { tx -> ... }` | 핸들을 열고, 블록이 끝나면 닫음 | [14.1](#141-opening-and-closing-a-handle) |
| `qb.transaction<R, E> { ... }`, `qb.runTransaction<E> { ... }` | 작업을 람다로 넘기면 커밋, 롤백, 닫기를 lambdaQL이 처리. 타입 인자 필요 | [14.2](#142-callbacks) |
| `TxOptions` | 격리 수준과 읽기 전용 | [14.3](#143-options) |

핸들이 여는 트랜잭션은 빌더에 따라 로컬 모드 또는 Spring 모드로 동작합니다([14.4](#144-local-mode-and-spring-mode)).

<a id="141-opening-and-closing-a-handle"></a>
## 14.1 핸들 열기와 닫기(`begin().use`)

<!-- region: KotlinTransactionTest.kt#tx-use-basic -->
```kotlin
qb.begin().use { tx ->
    tx.update(Order::class.java).set { it.price = 99.0 }.where { it.price == 10.0 }.execute()
    // JPA calls in the same transaction
    tx.entityManager().persist(Customer(7, "c7", null))
    tx.commit()
}
```

- 핸들은 `QueryBuilder`와 같은 쿼리 메서드(`from`, `update`, `delete`, `insert`, `upsert`, `call`, `exec`, `with`)를 가집니다. 공통 인터페이스는 `Queries`입니다.
- `entityManager()`는 핸들 트랜잭션의 `EntityManager`를 반환합니다. lambdaQL에 없는 JPA 호출(`persist` 등)에 사용합니다.
- `use`는 블록이 끝나면 핸들을 닫습니다. `commit()`을 호출하지 않고 닫으면 롤백합니다. 예외나 코루틴 취소로 블록을 벗어나도 같습니다.

<!-- region: KotlinTransactionTest.kt#tx-use-close -->
```kotlin
qb.begin().use { tx ->
    tx.delete(Order::class.java).where { it.price > 30.0 }.execute()
}   // closed without commit(): rolled back, nothing is deleted
```

`entityManager()`가 반환한 `EntityManager`는 핸들이 진행 중일 때만 유효합니다. 이 `EntityManager`를 직접 닫지 않고 핸들을 닫습니다.
직접 닫으면 lambdaQL이 격리 수준을 되돌리기 전에 연결이 풀로 돌아갑니다. 이 경우의 원복은 연결 풀의 동작에 따릅니다.

<a id="handle-states"></a>
### 핸들의 상태

| 상태 | 쿼리 메서드 | `commit()` | `rollback()` | `close()` |
|---|---|---|---|---|
| 진행 중 | 실행 | 커밋 -> 종료됨 | 롤백 -> 종료됨 | 롤백 후 자원 정리 -> 닫힘 |
| 종료됨(커밋 또는 롤백) | `LQL-4057` | `LQL-4057` | `LQL-4057` | 자원 정리 -> 닫힘 |
| 닫힘 | `LQL-4057` | `LQL-4057` | `LQL-4057` | 아무것도 하지 않음 |

- 커밋이 실패하면 예외가 발생하고 핸들은 종료됨 상태가 됩니다. 이후의 `close()`는 자원만 정리합니다.
- 종료된 핸들에서는 `entityManager()`도 `LQL-4057`입니다.
- 핸들이 진행 중일 때 만든 쿼리 객체도 핸들이 끝난 뒤에 실행하면 SQL을 보내기 전에 `LQL-4057`이 발생합니다. 로컬 모드와 Spring 모드가 같습니다.
- 핸들이 진행 중일 때 연 `toStream()` 스트림은 열 때만 검사합니다. 트랜잭션이 끝난 뒤에 스트림을 읽는 사용은 지원하지 않습니다. 스트림은 핸들 안에서 읽고 닫아야 합니다.

핸들에는 `begin()`이 없습니다. 같은 세션에서 트랜잭션을 다시 시작하는 코드는 컴파일되지 않습니다.
별도의 트랜잭션이 더 필요하면 `qb.begin()`으로 핸들을 하나 더 엽니다([14.5](#145-independent-transactions)).

한 핸들은 한 번에 한 스레드 또는 한 코루틴에서만 사용합니다. 차례로 사용하는 것은 로컬 모드에서 가능하고, 동시에 사용하는 것은 지원하지 않습니다(검사하지 않음).

<a id="queries-interface"></a>
### 공통 인터페이스 `Queries`

`QueryBuilder`와 핸들은 모두 `Queries`를 구현합니다. 매개변수를 `Queries`로 받는 함수에는 빌더와 핸들을 모두 넘길 수 있습니다.

<!-- region: KotlinTransactionTest.kt#tx-queries -->
```kotlin
/** A helper written against Queries: it takes the builder and a handle. */
private fun activeCount(q: Queries): Long = q.from(Order::class.java).where { it.isActive }.count()
```

예제 코드: [`KotlinTransactionTest.kt`](https://github.com/lambdaql/lambdaql/blob/main/query/src/test/kotlin/org/lambdaql/query/KotlinTransactionTest.kt)(`tx-use-basic`, `tx-use-close`, `tx-queries`).

<a id="142-callbacks"></a>
## 14.2 콜백(`transaction`, `runTransaction`)

`transaction`과 `runTransaction`은 작업이 던지는 예외 타입 `E`를 타입 인자로 받는 Java 메서드입니다. Kotlin은 `E`를 추론하지 못하므로 타입 인자를 직접 적어야 합니다.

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

두 메서드의 규칙은 같습니다.

- 작업이 정상으로 끝나고 핸들이 진행 중이면 커밋합니다.
- 작업 안에서 `tx.commit()` 또는 `tx.rollback()`을 호출했으면 다시 커밋하지 않습니다. 작업 안의 롤백은 오류가 아닙니다.
- 작업이 예외를 던지면 롤백하고 같은 예외를 다시 던집니다. 롤백 중의 예외는 원래 예외의 suppressed로 붙습니다.
- 핸들은 항상 닫습니다.

작업은 Java 함수형 인터페이스이므로 inline되지 않고, 작업 안에서 suspend 함수를 호출할 수 없습니다. 코루틴에서는 `begin().use { }`를 사용합니다.

예제 코드: [`KotlinTransactionTest.kt`](https://github.com/lambdaql/lambdaql/blob/main/query/src/test/kotlin/org/lambdaql/query/KotlinTransactionTest.kt)(`tx-typed`).

<a id="143-options"></a>
## 14.3 옵션(`TxOptions`)

`TxOptions`는 격리 수준과 읽기 전용을 지정합니다. 변경할 수 없는 객체이므로 각 메서드는 새 객체를 반환하고, 상수에 두고 공유할 수 있습니다.
옵션이 없는 형태는 `TxOptions.of()`(데이터베이스의 기본 격리 수준, 읽기 전용 아님)와 같습니다.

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
### 격리 수준

`Isolation`의 값은 `READ_UNCOMMITTED`, `READ_COMMITTED`, `REPEATABLE_READ`, `SERIALIZABLE`입니다.

- 데이터베이스나 트랜잭션 매니저가 지원하지 않는 수준이면 그 오류를 그대로 전달합니다. 예를 들어 Oracle은 `READ_COMMITTED`와 `SERIALIZABLE`만 지원합니다(Oracle 문서 기준).
- 로컬 모드는 핸들의 연결에 격리 수준을 설정하고, 핸들을 닫을 때 같은 연결에 이전 수준을 되돌린 뒤 연결을 반환합니다. 연결 풀이 원복하지 않아도 이전 수준으로 돌아옵니다(다섯 DB 실측).
- Spring 모드는 격리 수준을 트랜잭션 정의에 전달합니다. 적용과 원복은 트랜잭션 매니저가 처리합니다. `JpaTransactionManager`는 연결에 설정하고 트랜잭션이 끝나면 되돌립니다(물리 연결 하나로 실측).
- JTA에서는 트랜잭션 매니저와 DataSource 설정에 따라 결과가 다릅니다([14.6](#146-jta)).

<a id="read-only"></a>
### 읽기 전용

- 읽기 전용 트랜잭션에서 `update`, `delete`, `insert`, `upsert`를 실행하면 SQL을 보내기 전에 `LQL-4058`이 발생합니다. 로컬 모드와 Spring 모드(JTA 포함)에서 같습니다.
- 프로시저와 DB 함수 호출(`call`, `exec`)은 검사하지 않습니다. 호출이 무엇을 바꾸는지 lambdaQL이 알 수 없기 때문입니다.
- 로컬 모드에서 읽은 엔티티는 읽기 전용이고, flush하지 않으므로 엔티티를 바꿔도 저장되지 않습니다.

예제 코드: [`KotlinTransactionTest.kt`](https://github.com/lambdaql/lambdaql/blob/main/query/src/test/kotlin/org/lambdaql/query/KotlinTransactionTest.kt)(`tx-read-only`).

<a id="144-local-mode-and-spring-mode"></a>
## 14.4 로컬 모드와 Spring 모드

| | 로컬 모드 | Spring 모드 |
|---|---|---|
| 대상 빌더 | `QueryBuilder(emf)`, `QueryBuilder(em)`, `SpringQueryBuilder`가 아닌 직접 정의한 `QueryBuilder` 빈 | lambdaQL Spring Boot 자동 설정의 `QueryBuilder` 빈과 직접 만든 `SpringQueryBuilder` |
| 트랜잭션 | 새 세션의 로컬 트랜잭션 | Spring `REQUIRES_NEW` 트랜잭션(JPA, JTA). open-in-view에서는 요청의 영속성 컨텍스트를 공유 |
| Spring 리포지토리, `@Transactional(REQUIRED)` 함수의 참여 | 참여하지 않음 | 참여 |
| 코루틴의 스레드 전환 | 유지됨 | 지원하지 않음(다른 스레드의 사용은 `LQL-4060`). [14.8](#148-coroutines)의 레시피 사용 |
| 가상 스레드 | 동작 | 미측정(Spring 트랜잭션 자체는 가상 스레드에서 동작, 실측) |
| JTA 영속성 단위 | `LQL-4059` | 동작 |
| 격리 수준 | 데이터베이스를 따름 | 트랜잭션 매니저와 DataSource 설정을 따름 |

<a id="local-mode"></a>
### 로컬 모드

`begin()`은 빌더의 `EntityManagerFactory`(`QueryBuilder(em)`이면 `em`의 팩토리)에서 항상 새 세션을 열고 로컬 트랜잭션을 시작합니다.
핸들은 세션을 참조로 들고 있으므로 스레드에 묶이지 않습니다. 세션은 닫을 때까지 연결 하나를 유지합니다.

`QueryBuilder(em)`의 `em`에 열린 트랜잭션이 있어도 핸들은 그 트랜잭션에 참여하지 않습니다.

<a id="spring-mode"></a>
### Spring 모드

lambdaQL Spring Boot 자동 설정의 `QueryBuilder` 빈은 `SpringQueryBuilder`입니다. 이 빈의 `begin()`은 애플리케이션의 `PlatformTransactionManager`로 `REQUIRES_NEW` 트랜잭션을 시작합니다.

<!-- region: ManualKotlinBeansTest.kt#tx-spring -->
```kotlin
qb.begin().use { tx ->
    tx.update(Member::class.java).set { it.grade = 9 }.where { it.name == "Kim" }.execute()
    // a Spring Data repository joins the transaction of the handle
    repository.save(Member("Yoon", true, 2, null))
    tx.commit()
}
```

- 핸들 안의 lambdaQL 쿼리, Spring Data 리포지토리, `@Transactional(REQUIRED)` 함수는 모두 핸들의 트랜잭션에 참여합니다.
- `@Transactional` 안에서 `qb.begin()`을 호출하면 Spring이 바깥 트랜잭션을 중단하고, 핸들이 끝나면 재개합니다. 바깥 트랜잭션이 롤백되어도 핸들에서 커밋한 변경은 남습니다.
- 트랜잭션 매니저는 컨텍스트에 하나만 있거나 `@Primary`인 것을 사용합니다. 하나로 정할 수 없으면 `begin()`에서 `LQL-4062`가 발생합니다.
- 트랜잭션 매니저는 빌더의 영속성 단위를 관리해야 합니다. 관리하지 않으면(`DataSourceTransactionManager`, 다른 영속성 단위의 `JpaTransactionManager`) `begin()`이 시작한 트랜잭션을 롤백하고 `LQL-4064`가 발생합니다.
  영속성 단위가 둘 이상이면 `SpringQueryBuilder(공유 EntityManager, PlatformTransactionManager)`로 그 단위의 트랜잭션 매니저를 지정합니다([12.8](12-spring-data-jpa.md#128-the-querybuilder-bean)).
- `transaction(...)`과 `runTransaction(...)`도 같은 Spring 트랜잭션으로 실행됩니다.
- 핸들에 참여한 코드가 트랜잭션을 롤백 전용(rollback-only)으로 표시하면, 커밋할 때 Spring이 롤백하고 `UnexpectedRollbackException`을 던집니다(실측). `TransactionTemplate`과 같습니다.

**직접 정의한 `QueryBuilder` 빈.** `QueryBuilder` 빈을 직접 정의하면 자동 설정의 빈은 만들어지지 않습니다. 그 빈이 `QueryBuilder(공유 EntityManager)`이면 쿼리는 현재 트랜잭션에 참여하지만, `begin()`은 로컬 모드입니다.
직접 정의한 빈에서 Spring 모드를 사용하려면 `SpringQueryBuilder`를 만듭니다. 위 예제의 `qb`는 [12.5](12-spring-data-jpa.md#sort-policy-with-spring)의 `KtLambdaQlConfig`에 있는 `queryBuilder` 빈(`SpringQueryBuilder`)입니다.

**open-in-view.** open-in-view 요청에서 실제 트랜잭션 없이 `qb.begin()`을 호출하면, Spring은 요청의 `EntityManager`로 핸들의 트랜잭션을 실행합니다(실측).
핸들은 요청의 영속성 컨텍스트를 공유하고, 핸들을 커밋할 때 요청에서 앞서 변경한 엔티티도 flush됩니다. Spring의 `@Transactional(REQUIRES_NEW)`와 같은 동작입니다.

<a id="spring-mode-rules"></a>
### Spring 모드의 규칙

Spring 트랜잭션은 스레드에 묶이므로 Spring 모드 핸들에는 다음 규칙이 있습니다. 로컬 모드 핸들에는 해당하지 않습니다.

| 규칙 | 어긴 경우 |
|---|---|
| 핸들을 연 스레드에서만 사용합니다. 쿼리 메서드, `entityManager()`, `commit()`, `rollback()`, `close()`와 핸들로 만든 쿼리 객체의 실행을 모두 검사합니다 | `LQL-4060`. 다른 스레드의 `close()`는 연 스레드에 묶인 Spring 자원을 정리할 수 없으므로 오류만 발생하고, 자원은 남을 수 있습니다 |
| 핸들의 트랜잭션이 스레드의 현재 트랜잭션일 때만 사용합니다. 핸들 안에서 시작한 다른 트랜잭션(나중에 연 핸들, `@Transactional(REQUIRES_NEW)`, `TransactionTemplate`)이나 `NOT_SUPPORTED` 범위가 진행 중이면 그것을 먼저 끝내야 합니다 | `LQL-4063`. 쿼리 메서드, 쿼리 객체의 실행, `entityManager()`, `commit()`, `rollback()`이 아무것도 바꾸지 않고 실패합니다. 핸들의 트랜잭션에 참여하는 코드(`REQUIRED`)에서는 사용할 수 있습니다 |
| 한 스레드의 핸들은 연 순서의 역순으로 닫습니다(`use`) | 나중에 연 핸들이 열린 채로 `close()`를 호출하면 나중에 연 핸들부터 롤백하고, 이 핸들도 롤백한 뒤 `LQL-4061`이 발생합니다. 스레드에 Spring 트랜잭션 자원이 남지 않습니다 |

`close()`의 정리는 `LQL-4063` 검사로 막지 않습니다. 핸들 안에서 Spring API로 시작한 트랜잭션(`PlatformTransactionManager.getTransaction(...)`의 `REQUIRES_NEW` 등)은 핸들을 닫기 전에 끝내야 합니다.
안쪽 트랜잭션이 진행 중일 때 바깥 핸들을 닫으면 `close()`는 오류 없이 끝나지만, 안쪽 트랜잭션의 자원도 스레드에서 해제됩니다. 그 뒤 안쪽 트랜잭션의 커밋은 `IllegalStateException`으로 실패하고, 연결 하나가 풀로 돌아가지 않습니다(실측).
lambdaQL은 이 경우를 검사하지 않습니다. 어느 쪽 트랜잭션을 정리하더라도 다른 쪽 트랜잭션의 자원이 남기 때문입니다.

예제 코드: [`ManualKotlinBeansTest.kt`](https://github.com/lambdaql/lambdaql/blob/main/spring-data-jpa/src/test/kotlin/org/lambdaql/spring/ManualKotlinBeansTest.kt)(`tx-spring`, `beans`).

<a id="145-independent-transactions"></a>
## 14.5 독립 트랜잭션의 주의점

핸들은 호출한 쪽의 트랜잭션과 별개인 새 트랜잭션입니다. 바깥 트랜잭션 안에서 핸들을 열 때는 다음을 확인해야 합니다.

- **자기 교착.** 바깥 트랜잭션이 잠근 행을 핸들에서 수정하면, 핸들은 바깥 트랜잭션이 끝나기를 기다리고 바깥 트랜잭션은 핸들이 끝나기를 기다립니다. 잠금 대기 시간 제한까지 멈춥니다. 제한은 데이터베이스 기본값을 따르며 MySQL은 50초, PostgreSQL과 Oracle은 제한이 없습니다(데이터베이스 문서 기준, 미측정).
- **인덱스 없는 조건.** MySQL과 MariaDB의 기본 격리 수준(REPEATABLE READ)에서 인덱스가 없는 컬럼을 조건으로 한 `UPDATE`는 읽은 행과 그 사이 간격을 모두 잠급니다. 바깥 트랜잭션이 이런 수정을 하면 핸들은 다른 행을 수정하거나 새 행을 넣을 때도 기다립니다(실측: MariaDB 10.11, MySQL 8.4). 두 트랜잭션의 수정 조건을 모두 기본 키로 쓰면 서로 다른 행의 수정과 새 행 삽입은 기다리지 않습니다(실측).
- **격리.** 로컬 모드 핸들은 바깥 트랜잭션이 커밋하지 않은 변경을 읽지 않습니다(실측). 핸들에서 커밋한 변경은 바깥 트랜잭션이 롤백되어도 남습니다.
- **연결 수.** `@Transactional` 안에서 핸들을 열면 스레드 하나가 연결 2개를 사용합니다([14.7](#147-virtual-threads-and-connections)).
- **open-in-view.** Spring 모드에서 실제 트랜잭션이 없는 요청이면 핸들이 요청의 영속성 컨텍스트를 공유합니다([14.4](#spring-mode)).

<a id="146-jta"></a>
## 14.6 JTA

Spring 모드 핸들은 `JtaTransactionManager`에서도 동작합니다. 바깥 트랜잭션은 `REQUIRES_NEW`로 중단되었다가 핸들이 끝나면 재개됩니다(Spring Boot 4.1.2, Atomikos 6.0.1, MariaDB 10.11 XA 실측).
읽기 전용 핸들의 DML 검사(`LQL-4058`)도 같습니다.

로컬 모드는 JTA 영속성 단위에서 사용할 수 없습니다. `begin()`이 `LQL-4059`로 실패합니다. Spring 애플리케이션에서는 자동 설정의 빈 또는 `@Transactional`을 사용합니다.

**격리 수준.** JTA에서 lambdaQL은 연결에 격리 수준을 설정하지 않고, 트랜잭션 정의에 전달만 합니다(실측).

| `JtaTransactionManager` 설정 | 격리 수준을 지정한 `begin(TxOptions)` |
|---|---|
| 기본값 | `InvalidIsolationLevelException`을 그대로 전달 |
| `setAllowCustomIsolationLevels(true)`만 설정 | 예외 없이 무시됨 |

격리 수준을 적용하려면 다음 세 가지가 모두 필요합니다(Spring Boot 4, Atomikos 6.0.1, MariaDB XA 실측). 이 결과는 저장소 밖의 구성에서 실측했으며, 저장소의 테스트로는 재현하지 않습니다.

1. `JtaTransactionManager.setAllowCustomIsolationLevels(true)`.
2. DataSource 계층에서 연결을 받을 때 `TransactionSynchronizationManager.getCurrentTransactionIsolationLevel()`의 값을 연결에 설정하고, 연결을 닫을 때 원래 값으로 되돌리는 처리.
3. Hibernate 연결 처리 모드 `DELAYED_ACQUISITION_AND_RELEASE_BEFORE_TRANSACTION_COMPLETION`(`hibernate.connection.handling_mode`).

세 조건을 갖춘 구성에서 지정한 격리 수준은 `REQUIRES_NEW` 안쪽 트랜잭션에만 적용되었고, 다음 트랜잭션에서는 원래 수준으로 돌아왔습니다(실측).

**연결 처리 모드.** MariaDB XA에서는 핸들과 무관하게 3번의 연결 처리 모드가 필요했습니다. 이 설정이 없으면 JTA 트랜잭션의 두 번째 문장에서 `XAER_INVAL`로 실패했고, lambdaQL을 쓰지 않은 JPA 코드도 같았습니다(실측).

<a id="147-virtual-threads-and-connections"></a>
## 14.7 가상 스레드와 연결 수

로컬 모드 핸들은 가상 스레드에서 동작합니다(실측). [14.8](#148-coroutines)의 예제는 코루틴을 가상 스레드 디스패처에서 실행합니다.
Spring 트랜잭션은 가상 스레드마다 따로 묶이므로 가상 스레드에서도 동작합니다(`@Transactional`과 `PlatformTransactionManager` 실측). Spring 모드 핸들을 가상 스레드에서 연 경우는 측정하지 않았습니다.

- 핸들은 닫을 때까지 연결 하나를 사용합니다. 가상 스레드는 동시 작업 수를 크게 늘리므로, 연결 풀 크기를 넘는 스레드는 연결을 기다립니다.
- `@Transactional` 안에서 핸들을 열면 스레드 하나가 연결 2개를 사용합니다. 모든 스레드가 바깥 연결을 잡은 채 핸들 연결을 기다리면 풀이 바닥나므로, 풀 크기와 동시 작업 수를 함께 정해야 합니다.
- JDK 21.0.7에서 JFR(`jdk.VirtualThreadPinned`)로 확인한 범위에서 lambdaQL, JDBC 드라이버, HikariCP에서 발생한 pinning은 없었습니다(H2, MariaDB, PostgreSQL 실측. Oracle, MySQL 미측정).

<a id="148-coroutines"></a>
## 14.8 코루틴

코루틴은 중단점 뒤에 다른 스레드에서 재개될 수 있습니다. Spring 트랜잭션은 스레드에 묶이므로 트랜잭션 수단에 따라 사용 방법이 다릅니다.

| 방법 | 트랜잭션 안의 suspend 호출 | Spring 리포지토리 참여 |
|---|---|---|
| 로컬 모드 핸들(`QueryBuilder(emf).begin().use { }`) | 가능(다른 스레드에서 재개되어도 유지) | 참여하지 않음 |
| Spring 방법 1: `@Transactional` 블로킹 함수(suspend 아님)를 코루틴에서 호출 | 불가 | 참여 |
| Spring 방법 2: 트랜잭션마다 가상 스레드 하나로 고정한 디스패처 | 가능(같은 스레드에서 재개) | 참여 |

<a id="coroutines-local-mode"></a>
### 로컬 모드 핸들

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

- 블록 안에서 `delay` 같은 suspend 함수를 호출할 수 있고, 다른 스레드에서 재개되어도 핸들은 같은 세션을 사용합니다.
- 코루틴이 취소되거나 `withTimeout`이 시간 초과로 끝나면, 예외가 `use`를 지나며 핸들을 닫으므로 롤백합니다(실측).

<a id="coroutines-spring-blocking"></a>
### Spring 방법 1: 블로킹 함수

트랜잭션은 suspend가 아닌 `@Transactional` 함수 안에 둡니다. 코루틴은 그 함수를 호출만 합니다.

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

함수 전체가 한 스레드에서 실행되므로 트랜잭션 안에서는 suspend 함수를 호출할 수 없습니다.
`@Transactional`을 붙인 suspend 함수와 `JpaTransactionManager`의 조합은 확인하지 않았습니다(미측정).

<a id="coroutines-spring-single-thread"></a>
### Spring 방법 2: 트랜잭션마다 스레드 하나

트랜잭션마다 가상 스레드 하나로 된 디스패처를 만들고, 그 디스패처에서 트랜잭션을 시작하고 끝냅니다. 코루틴은 항상 같은 스레드에서 재개되므로 트랜잭션 안에서 suspend 함수를 호출할 수 있습니다.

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

- `springQb`는 Spring 공유 `EntityManager`로 만든 빌더입니다. 같은 스레드의 Spring 트랜잭션에 참여합니다.
- 작업이 예외를 던지거나 코루틴이 취소되면 롤백합니다(실측). 취소된 코루틴에서도 롤백이 실행되도록 `NonCancellable`을 사용합니다.
- 같은 디스패처 안에서 Spring 모드 핸들(`qb.begin().use { }`)을 여는 형태는 측정하지 않았습니다(미측정).

예제 코드: [`KotlinTransactionTest.kt`](https://github.com/lambdaql/lambdaql/blob/main/query/src/test/kotlin/org/lambdaql/query/KotlinTransactionTest.kt)(`tx-use`, `tx-spring-service`, `tx-spring-blocking`, `tx-spring-pattern2`).

<a id="149-errors"></a>
## 14.9 오류

모두 `IllegalStateException`입니다. 메시지는 [11. 오류와 언어](../11-errors-and-languages.md#error-codes)에 있습니다.

| 코드 | 경우 |
|---|---|
| `LQL-4057` | 종료되거나 닫힌 핸들의 사용, 핸들이 끝난 뒤 쿼리 객체의 실행 |
| `LQL-4058` | 읽기 전용 트랜잭션의 `update`, `delete`, `insert`, `upsert`(SQL을 보내기 전) |
| `LQL-4059` | JTA 영속성 단위에서 로컬 모드 `begin()` |
| `LQL-4060` | Spring 모드 핸들을 다른 스레드에서 사용 |
| `LQL-4061` | Spring 모드 핸들을 역순이 아닌 순서로 닫음(나중에 연 핸들과 이 핸들을 롤백한 뒤) |
| `LQL-4062` | Spring 트랜잭션 매니저를 하나로 정할 수 없음 |
| `LQL-4063` | Spring 모드 핸들의 트랜잭션이 스레드의 현재 트랜잭션이 아님 |
| `LQL-4064` | Spring 모드의 트랜잭션 매니저가 빌더의 영속성 단위를 관리하지 않음(시작한 트랜잭션을 롤백한 뒤) |

데이터베이스나 트랜잭션 매니저가 거부한 격리 수준은 그 예외를 그대로 전달합니다.

---

[Kotlin 트랙](README.md) | 이전: [13. Spring Boot 3과 4](../13-spring-boot-versions.md) | [이 페이지의 Java 버전](../java/14-transactions.md)
