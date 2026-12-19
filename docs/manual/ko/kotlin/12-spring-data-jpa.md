<a id="12-spring-data-jpa-kotlin"></a>
# 12. Spring Data JPA (Kotlin)

[Kotlin 트랙](README.md) | [매뉴얼 홈](../README.md) | 이전: [11. 오류와 언어](../11-errors-and-languages.md) | 다음: [13. Spring Boot 3과 4](../13-spring-boot-versions.md) | [이 페이지의 Java 버전](../java/12-spring-data-jpa.md)

---

<a id="121-what-you-get"></a>
## 12.1 제공 기능

Spring Data JPA에서는 리포지토리 인터페이스를 작성합니다. lambdaQL은 여기에 인터페이스 `LambdaQlExecutor<T>` 하나를 더합니다.

리포지토리가 이 인터페이스를 상속하고, 직접 만드는 쿼리 메서드는 lambdaQL을 사용하는 **본문이 있는 인터페이스 메서드**로 작성합니다.
이 메서드들을 위한 `...RepositoryImpl` 클래스는 작성하지 않습니다.

| 구성 요소 | 기능 | 절 |
|---|---|---|
| `LambdaQlExecutor<T>` | 모든 리포지토리에서 람다 표현식 조건으로 `findAll`, `findSet`, `findFirst`, `findOne`, `count`, `exists`, `query()` 실행 | [12.3](#123-repository-setup), [12.4](#124-executor-methods) |
| Spring `Sort`와 `Pageable` | `findAll(where, sort)`, `findSet(where, sort)`, Spring `Page`를 반환하는 `findAll(where, pageable)`, `Slice`를 반환하는 `findSlice(where, pageable)`, `Window`를 반환하는 `findScroll(where, sort, limit, position)`, `Stream`을 반환하는 `findStream`, Spring `FluentQuery` 형태의 `findBy(where, q -> ...)` | [12.5](#125-spring-sort-and-pageable) |
| 수정, 삭제, 삽입, 업서트 | `deleteAll { ... }`, `updateOne({ ... }) { ... }` 같은 단축 메서드가 호출 한 번으로 문장을 실행. `updateQuery()`, `deleteQuery()`, `insertQuery()`, `upsertQuery()`가 리포지토리 엔티티에 대해 [7. 수정, 삽입, 삭제](07-dml.md)의 문장을 시작. 모두 호출자의 트랜잭션 필요 | [12.4](#124-executor-methods), [12.6](#126-transactions-and-exceptions) |
| `QueryBuilder` 빈 | 서비스에서 사용할 `QueryBuilder` 빈을 Spring Boot가 생성. `begin()`은 Spring 트랜잭션 핸들을 엶([14. 트랜잭션 핸들](14-transactions.md)) | [12.8](#128-the-querybuilder-bean) |

<a id="122-modules"></a>
## 12.2 모듈

코어는 Spring에 의존하지 않으므로 일반 JPA에서도 사용할 수 있습니다. `lambdaql`과 `lambdaql-spring-data-jpa`는 Spring Boot 3·4 공통이고, 스타터만 Spring Boot 버전마다 따로 있습니다(이름 끝 `-boot3`, `-boot4`, [13. Spring Boot 3과 4](../13-spring-boot-versions.md)).

| 아티팩트 | 포함 내용 | 필요한 경우 |
|---|---|---|
| `lambdaql` | 엔진과 `QueryBuilder`. Spring 의존성 없음. Spring Boot 3·4 공통 | 항상. 아래 아티팩트가 함께 가져옴 |
| `lambdaql-spring-data-jpa` | `LambdaQlExecutor<T>`, Spring Data 등록, Spring Boot 자동 구성(`QueryBuilder` 빈). Spring Data JPA 3.5·4.1 공통. Spring Data JPA는 프로젝트의 것을 씀 | Spring Boot 없이 Spring Data JPA를 사용할 때 |
| `lambdaql-spring-boot-starter-boot4`, `lambdaql-spring-boot-starter-boot3` | 코드 없음. `lambdaql-spring-data-jpa`와 그 Boot 버전의 `spring-boot-starter-data-jpa`를 가져옴 | Spring Boot를 사용할 때(프로젝트의 Boot 버전에 맞춤) |

아티팩트는 Maven Central에 있습니다(groupId `io.github.lambdaql`, 버전 `1.1.0`).

Spring Boot 4에서 사용할 때의 Gradle(Kotlin DSL). Spring Boot 3이면 이름 끝을 `-boot3`으로 바꾸십시오:

```gradle-kts
repositories {
    mavenCentral()
}

dependencies {
    implementation("io.github.lambdaql:lambdaql-spring-boot-starter-boot4:1.1.0")
    implementation("org.jetbrains.kotlin:kotlin-reflect")           // Spring Data needs it for Kotlin
}
```

Maven:

```xml
<dependency>
  <groupId>io.github.lambdaql</groupId>
  <artifactId>lambdaql-spring-boot-starter-boot4</artifactId>
  <version>1.1.0</version>
</dependency>
```

Maven에서도 `kotlin-reflect`를 추가하십시오([12.9](#129-kotlin-compile-settings) 참고).

Spring Boot 없이 사용할 때는 기존 Spring Data JPA 구성(Spring Data JPA, Hibernate, JDBC 드라이버)에 `lambdaql-spring-data-jpa`를 추가하십시오. 이 아티팩트는 `lambdaql`을 함께 가져오고, Spring Data JPA는 프로젝트에 있는 것(3.5 또는 4.1)을 씁니다.

```gradle-kts
dependencies {
    implementation("io.github.lambdaql:lambdaql-spring-data-jpa:1.1.0")
    implementation("org.jetbrains.kotlin:kotlin-reflect")
}
```

```xml
<dependency>
  <groupId>io.github.lambdaql</groupId>
  <artifactId>lambdaql-spring-data-jpa</artifactId>
  <version>1.1.0</version>
</dependency>
```

요구 사항:

| 항목 | 버전 |
|---|---|
| Java(JVM) | 21 이상 |
| Spring Boot | 3.5 또는 4.1 |
| Spring Data JPA | 3.5 또는 4.1 |
| Hibernate | 6.6 또는 7.4(Spring Boot에 포함) |
| Kotlin | 2.2 이상. 이전 버전은 [12.9](#129-kotlin-compile-settings) 참고 |
| `kotlin-reflect` | Spring Data의 Kotlin 지원에 필요 |

Spring Data JPA 3.3 이하는 **지원하지 않습니다**. lambdaQL은 실행기를 `META-INF/spring.factories`에 등록하며, Spring Data는 3.4부터 이 파일에서 리포지토리 프래그먼트를 읽습니다.

<a id="123-repository-setup"></a>
## 12.3 리포지토리 설정

리포지토리의 상위 타입 목록에 `LambdaQlExecutor<T>`를 추가합니다. `T`는 리포지토리의 엔티티입니다.
별도 구성과 `Impl` 클래스는 작성하지 않습니다.

이 장의 예제는 Java로 작성한 예제 엔티티 `Member`(`id`, `name`, `active`, `grade`, `team`)와 `Team`(`id`, `name`)을 Kotlin 리포지토리에서 사용합니다. Kotlin에서 `grade`는 `Int?`이므로 NULL일 수 있고, `active`는 `isActive` 속성입니다.

예제 리포지토리 이름의 `Kt`는 Java 트랙 예제의 리포지토리와 구분하기 위한 접두사입니다.

<!-- region: ManualKotlinRepositories.kt#repository -->
```kotlin
/** No Impl class: Spring Data finds the LambdaQlExecutor implementation by itself. */
interface KtMemberRepository : JpaRepository<Member, Long>, LambdaQlExecutor<Member> {

    fun activeMembers(): List<Member> =
        findAll { it.isActive }

    fun byName(name: String): Optional<Member> =
        findOne { it.name == name }

    fun topGraded(n: Int): List<Member> =
        query()
            .where { it.isActive }
            .orderBy { m -> desc(m.grade).asc(m.id) }
            .limit(n)
            .toList()

    // update, delete, insert: call inside a transaction
    fun gradeInactive(grade: Int): Int =
        updateQuery().set { it.grade = grade }.where { !it.isActive }.execute()

    fun deleteWithoutTeam(): Int =
        deleteQuery().where { it.team == null }.execute()

    fun addGuest(name: String): Int =
        insertQuery().values { it.name = name; it.isActive = false }.execute()
}
```

마지막 세 메서드는 수정, 삭제, 삽입 문장을 실행합니다. 이 메서드에는 트랜잭션이 필요합니다([12.6](#126-transactions-and-exceptions) 참고).

동작 방식:

- **본문이 있는 인터페이스 메서드는 Spring Data가 직접 실행합니다.** Spring Data는 이 메서드에서 쿼리를 만들지 않고 본문을 호출합니다. lambdaQL은 이 동작을 변경하지 않습니다. Kotlin 2.2 미만은 [12.9](#129-kotlin-compile-settings)을 참고하십시오.
- **`LambdaQlExecutor<T>`는 Spring Data 리포지토리 프래그먼트입니다.** 구현 클래스는 `lambdaql-spring-data-jpa`의 `META-INF/spring.factories`에 등록되어 있습니다. Spring Data는 이 파일을 읽고, `LambdaQlExecutor<T>`를 상속하는 모든 리포지토리에 구현을 추가합니다.
- **실행기 객체 하나를 모든 리포지토리가 공유합니다.** 호출마다 해당 리포지토리의 엔티티를 사용합니다. 예를 들어 `TeamRepository`에서 `teams.count { ... }`는 `Team` 행의 수를 반환합니다.

규칙:

| # | 규칙 |
|---|---|
| 1 | 리포지토리는 `LambdaQlExecutor<T>`를 **직접**(자신의 상위 타입 목록에서) 상속해야 합니다. |
| 2 | 이 목적으로 `LambdaQlExecutor<T>`를 상속하는 인터페이스에 `@NoRepositoryBean`을 붙이지 마십시오. 붙이면 Spring Data가 lambdaQL 구현을 추가하지 않습니다. |
| 3 | lambdaQL 쿼리는 **본문이 있는 인터페이스 메서드**나 서비스에 작성하십시오. 본문이 없는 메서드는 계속 Spring Data 쿼리 메서드(`findByName` 등)로 동작합니다. |
| 4 | Spring Boot 없이도 리포지토리 부분은 일반 Spring Data이므로 동작합니다. `QueryBuilder` 빈만 자동으로 생성되지 않습니다([12.8](#128-the-querybuilder-bean) 참고). |

예제 코드: [`ManualKotlinRepositories.kt`](https://github.com/lambdaql/lambdaql/blob/main/spring-data-jpa/src/test/kotlin/org/lambdaql/spring/ManualKotlinRepositories.kt)(`repository`).

<a id="124-executor-methods"></a>
## 12.4 실행기 메서드

`Where<T>`는 `where { ... }`와 같은 조건 람다 표현식입니다([3. 조건](03-where.md) 참고). `SortSpec<T>`는 lambdaQL 정렬입니다([4.10](04-order-paging.md#410-reusable-and-external-sorts) 참고).
`Sort`, `Pageable`, `Page`는 Spring Data 타입입니다.

| 메서드 | 반환 | 설명 |
|---|---|---|
| `query()` | `SelectQuery<T>` | 리포지토리 엔티티에 대한 쿼리 시작. 짧은 메서드로 표현할 수 없는 쿼리(`where` 여러 번, `limit`, `offset`, 실행 시점의 `Direction`)에 사용 |
| `from(Class<E>)` | `SelectQuery<E>` | 같은 영속성 유닛의 다른 엔티티에 대한 쿼리 시작 |
| `findAll(Where<T>)` | `List<T>` | 조건에 맞는 모든 행. 순서는 정해지지 않음 |
| `findAll(Where<T>, SortSpec<T>)` | `List<T>` | 조건에 맞는 모든 행을 정렬하여 반환 |
| `findAll(Where<T>, Sort)` | `List<T>` | Spring `Sort`로 정렬([12.5](#125-spring-sort-and-pageable) 참고). `Sort.unsorted()`는 정렬 없음 |
| `findAll(Where<T>, Pageable)` | `Page<T>` | 한 페이지. count 쿼리는 필요할 때만 실행. `Pageable.unpaged()`는 모든 행 |
| `findSlice(Where<T>, Pageable)` | `Slice<T>` | 전체 개수 없는 한 페이지. count 쿼리 없음 |
| `findScroll(Where<T>, Sort, int, ScrollPosition)` | `Window<T>` | offset 또는 keyset 스크롤. `Sort`와 `int`(창 크기)를 뺀 오버로드도 있음([12.5](#slice-and-scroll) 참고) |
| `findStream(Where<T>)`, `findStream(Where<T>, Sort)` | `Stream<T>` | 사용하는 동안 행을 읽는 스트림. 트랜잭션 안에서 사용하고 사용한 뒤 닫음([아래](#stream-and-findby) 참고) |
| `findBy(Where<T>, Function)` | 함수의 결과 | Spring `FetchableFluentQuery`로 실행(`JpaSpecificationExecutor.findBy`와 같은 형태, [아래](#stream-and-findby) 참고) |
| `findSet(Where<T>)` | `SequencedSet<T>` | 조건에 맞는 모든 행을 Set으로 반환. 순서는 정해지지 않음(`findAll(Where<T>)`과 같음). `distinct` 없음. Set의 크기가 행 수보다 작으면 `IllegalStateException`([`toSet()`](02-getting-started.md#toset) 참고) |
| `findSet(Where<T>, SortSpec<T>)` | `SequencedSet<T>` | 조건에 맞는 모든 행을 정렬 순서대로 Set으로 반환 |
| `findSet(Where<T>, Sort)` | `SequencedSet<T>` | 위와 같음. Spring `Sort`로 정렬([12.5](#125-spring-sort-and-pageable) 참고) |
| `findFirst(Where<T>)` | `Optional<T>` | 조건에 맞는 행 중 하나. 정렬하지 않음 |
| `findFirst(Where<T>, SortSpec<T>)` | `Optional<T>` | 지정한 순서의 첫 행. 한 행만 읽음 |
| `findFirst(Where<T>, Sort)` | `Optional<T>` | Spring `Sort` 순서의 첫 행 |
| `findOne(Where<T>)` | `Optional<T>` | 조건에 맞는 유일한 행. 2행 이상이면 `IncorrectResultSizeDataAccessException` |
| `count(Where<T>)` | `Long` | 조건에 맞는 행의 수 |
| `exists(Where<T>)` | `Boolean` | 조건에 맞는 행이 있으면 `true`. 최대 한 행만 읽고 엔티티는 로드하지 않음 |
| `deleteAll(Where<T>)` | `Int` | 조건에 맞는 모든 행을 SQL 문장 하나로 삭제(벌크). Spring Data의 `deleteAll()`과 다름([아래](#deleteallwhere-is-not-spring-datas-deleteall) 참고). 트랜잭션 필요 |
| `deleteOne(Where<T>)` | `Int` | 조건에 맞는 유일한 행을 [1행 보호](#one-row-protection-deleteone-and-updateone)를 적용해 삭제. 0 또는 1 반환. 트랜잭션 필요 |
| `updateAll(Where<T>, Assign<T>)` | `Int` | 조건에 맞는 모든 행을 수정. 조건이 먼저 오고 대입은 후행 람다 표현식. 트랜잭션 필요 |
| `updateOne(Where<T>, Assign<T>)` | `Int` | 조건에 맞는 유일한 행을 1행 보호를 적용해 수정. 0 또는 1 반환. 트랜잭션 필요 |
| `insertOne(Assign<T>)` | `Int` | 한 행 삽입. 1 반환. 트랜잭션 필요 |
| `insertAll(Collection<L>, AssignEach<T, L>)` | `Int` | 요소마다 한 행 삽입(문장당 값 500개 이하). 트랜잭션 필요 |
| `upsertOne(Assign<T>)` | `Int` | 한 행 삽입. 같은 `@Id`의 행이 있으면 그 행을 수정. 데이터베이스가 보고한 행 수 반환. 트랜잭션 필요 |
| `upsertAll(Collection<L>, AssignEach<T, L>)` | `Int` | 요소마다 한 행 업서트(행마다 문장 하나). 트랜잭션 필요 |
| `updateQuery()` | `UpdateQuery<T>` | 수정 시작: `updateQuery().set { ... }.where { ... }.execute()`([7.2](07-2-update.md) 참고). 트랜잭션 필요 |
| `deleteQuery()` | `DeleteQuery<T>` | 삭제 시작: `deleteQuery().where { ... }.execute()`([7.4](07-4-delete.md) 참고). 트랜잭션 필요 |
| `insertQuery()` | `InsertQuery<T>` | 삽입 시작: `insertQuery().values { ... }.execute()`([7.5](07-5-insert.md) 참고). 트랜잭션 필요 |
| `upsertQuery()` | `UpsertQuery<T>` | `@Id`를 키로 하는 업서트 시작([7.6](07-6-upsert.md) 참고). 트랜잭션 필요 |

짧은 메서드는 `query()`에 결과 함수를 붙인 형태와 같습니다. `findAll(w)`는 `query().where(w).toList()`, `findSet(w)`는 `query().where(w).toSet()`, `findFirst(w)`는 `query().where(w).first()`, `findOne(w)`는 `query().where(w).one()`에 해당합니다. 결과 함수는 [결과 가져오기](02-getting-started.md#getting-the-result)에서 설명합니다.
`findAll { ... }`와 `count { ... }`는 인자 타입이 다르므로 `JpaRepository`의 `findAll(Sort)`, `findAll(Example)`, `count()`와 충돌하지 않습니다.
메서드는 Java `Optional`을 반환합니다.

**`query()`: 전체 쿼리.** 12.3의 `topGraded`가 이 메서드를 사용합니다.

다음 예제에서 `repository`는 12.3의 `KtMemberRepository`입니다. 예제 데이터는 회원 6명(활성 4명, 등급이 NULL인 회원 포함)입니다.

<!-- region: ManualKotlinRepositoryTest.kt#executor -->
```kotlin
val byGrade = SortSpec.of(Member::class.java) { m -> desc(m.grade).asc(m.id) }
val active: List<Member> = repository.findAll({ it.isActive }, byGrade)

// the active member with the highest grade
val best: Optional<Member> = repository.findFirst({ it.isActive },
    SortSpec.of(Member::class.java) { m -> desc(m.grade) })

val kim: Optional<Member> = repository.findOne { it.name == "Kim" }
// two or more rows: Spring's IncorrectResultSizeDataAccessException
assertThrows<IncorrectResultSizeDataAccessException> { repository.findOne { it.isActive } }

val activeCount: Long = repository.count { it.isActive }
val anyInTeamB: Boolean = repository.exists { it.team?.name == "B" }

val byName: SequencedSet<Member> = repository.findSet({ it.isActive }, Sort.by("name"))
val anyOrder: SequencedSet<Member> = repository.findSet { it.isActive }   // no fixed order, like findAll { }
```

<a id="dml-shortcuts"></a>
### DML 단축 메서드

다음 8개 메서드는 수정, 삭제, 삽입, 업서트를 호출 한 번으로 실행합니다.

| 단축 메서드 | 같은 문장 |
|---|---|
| `deleteAll { where }` | `deleteQuery().where { where }.execute()` |
| `deleteOne { where }` | `deleteQuery().where { where }.executeOne()` |
| `updateAll({ where }) { set }` | `updateQuery().set { set }.where { where }.execute()` |
| `updateOne({ where }) { set }` | `updateQuery().set { set }.where { where }.executeOne()` |
| `insertOne { values }` | `insertQuery().values { values }.execute()` |
| `insertAll(rows) { m, r -> values }` | `insertQuery().values(rows) { m, r -> values }.execute()` |
| `upsertOne { values }` | `upsertQuery().values { values }.execute()` |
| `upsertAll(rows) { m, r -> values }` | `upsertQuery().values(rows) { m, r -> values }.execute()` |

- **조건이 먼저** 옵니다. 대입은 후행 람다 표현식으로 씁니다: `updateAll({ !it.active }) { it.grade = 7 }`.
- **`All`** 은 조건에 맞는 모든 행(삭제, 수정) 또는 목록의 모든 요소(삽입, 업서트)를 뜻합니다.
- **`One`** 은 삭제와 수정에서 1행 보호(다음 절 참고), 삽입과 업서트에서 한 행을 뜻합니다.
- 호출자의 트랜잭션이 필요합니다([12.6](#126-transactions-and-exceptions) 참고).

12.3과 같은 본문이 있는 인터페이스 메서드입니다. 여기의 `gradeInactive`와 `addGuest`는 12.3 메서드의 단축 형태입니다.

<!-- region: ManualKotlinRepositories.kt#shortcuts -->
```kotlin
/** A list element for insertAll. */
data class NewMember(val name: String, val grade: Int)

/** The DML shortcuts: one call runs the statement (inside the caller's transaction). */
interface KtMemberShortcutRepository : JpaRepository<Member, Long>, LambdaQlExecutor<Member> {

    fun purgeWithoutTeam(): Int = deleteAll { it.team == null }

    fun deleteByName(name: String): Int = deleteOne { it.name == name }

    fun gradeInactive(grade: Int): Int = updateAll({ !it.isActive }) { it.grade = grade }

    fun rename(id: Long, name: String): Int = updateOne({ it.id == id }) { it.name = name }

    fun addGuest(name: String): Int = insertOne { it.name = name; it.isActive = false }

    fun addMembers(rows: List<NewMember>): Int =
        insertAll(rows) { m, r -> m.name = r.name; m.grade = r.grade; m.isActive = true }
}
```

이 메서드들은 트랜잭션 안에서 호출하십시오(`@Transactional` 또는 `TransactionTemplate`). 트랜잭션 없이 호출하면 `InvalidDataAccessApiUsageException`이 발생합니다.

<a id="one-row-protection-deleteone-and-updateone"></a>
### 1행 보호: `deleteOne`과 `updateOne`

`deleteOne { ... }`과 `updateOne({ ... }) { ... }`은 2행 이상을 변경하지 않습니다.

1. lambdaQL이 조건에 맞는 행의 id를 최대 2개 읽습니다.
2. id가 없으면 아무것도 변경하지 않고 0을 반환합니다.
3. id가 2개이면 아무것도 변경하지 않고 `IncorrectResultSizeDataAccessException`을 던집니다.
4. id가 1개이면 `id = :p and (조건)`으로 그 행만 변경하고 1을 반환합니다. 그사이 그 행이 조건에서 벗어났으면 0을 반환합니다.

문장 자체에 id 하나를 지정하므로, 그사이 다른 트랜잭션이 조건에 맞는 행을 추가해도 두 번째 행은 변경하지 않습니다. 이 보호는 롤백에 의존하지 않습니다.

코어 API에도 같은 보호가 있습니다: `executeOne()`([7.4](07-4-delete.md#delete-exactly-one-row-executeone) 참고).

`TransactionTemplate` 안:

<!-- region: ManualKotlinRepositoryTest.kt#dml-one -->
```kotlin
val renamed = repository.updateOne({ it.id == kimId }) { it.name = "Kim2" }   // exactly one row
// two or more rows match: nothing changes
assertThrows<IncorrectResultSizeDataAccessException> { repository.deleteOne { it.isActive } }
```

<a id="deleteallwhere-is-not-spring-datas-deleteall"></a>
### `deleteAll(where)`와 Spring Data `deleteAll()`의 차이

| 메서드 | 소속 | 삭제 방식 | cascade, `@PreRemove` |
|---|---|---|---|
| `deleteAll()` | `CrudRepository` | 모든 엔티티를 로드한 뒤 하나씩 삭제 | 실행 |
| `deleteAll(Iterable)` | `CrudRepository` | 전달한 엔티티를 하나씩 삭제 | 실행 |
| `deleteAll { ... }`(`Where<T>`) | `LambdaQlExecutor<T>` | SQL `delete` 문장 하나(벌크) | **실행하지 않음** |

`deleteAll { ... }`은 엔티티를 로드하지 않습니다. 다른 벌크 문장과 마찬가지로 이미 로드된 엔티티에는 반영되지 않습니다.

많은 행을 빠르게 삭제할 때 사용하십시오. cascade나 `@PreRemove`가 필요하면 Spring Data의 메서드를 사용하십시오.

컴파일러는 인자(인자 없음, `Iterable`, 람다 표현식)에 따라 메서드를 선택합니다. `deleteAll()`과 `deleteAll { ... }`(단축 메서드)는 한 리포지토리에서 함께 쓸 수 있습니다.

<a id="builders-for-complex-statements"></a>
### 복잡한 문장을 위한 빌더

`updateQuery()`, `deleteQuery()`, `insertQuery()`, `upsertQuery()`는 완전한 문장을 시작합니다. 단축 메서드로 표현할 수 없는 경우에 사용하십시오: `set` 여러 번, `all()`, `orderBy { ... }.limit(n)`([7.4](07-4-delete.md#delete-the-first-rows-limit) 참고), `toHql()`, `onConflict { ... }`.

메서드 이름이 `Query`로 끝나므로 `delete(...)` 같은 `JpaRepository` 메서드와 충돌하지 않습니다. 문장은 `QueryBuilder`로 만드는 문장과 같습니다([7. 수정, 삽입, 삭제](07-dml.md) 참고). 대상 행은 같은 `where` 람다 표현식으로 조회한 행과 같습니다.

단축 메서드와 마찬가지로 호출자의 트랜잭션이 필요합니다. 모든 JPA 벌크 문장과 마찬가지로, 트랜잭션 안에 이미 로드된 엔티티에는 반영되지 않습니다.

12.3의 `gradeInactive`, `deleteWithoutTeam`, `addGuest` 메서드가 이 메서드들을 사용합니다. 업서트는 `@Id`를 대입할 수 있는 `Team`으로 보여 줍니다(`KtTeamRepository : JpaRepository<Team, Long>, LambdaQlExecutor<Team>`).

<!-- region: ManualKotlinRepositoryTest.kt#upsert -->
```kotlin
// teams is a KtTeamRepository, tx a Spring TransactionTemplate
val changed = tx.execute { teams.upsertQuery().values { it.id = teamId; it.name = "A2" }.execute() }
```

업서트는 데이터베이스가 보고한 행 수를 반환합니다. 삽입이면 1이고, 수정이면 H2와 Oracle은 1, MariaDB는 2입니다([7.6](07-6-upsert.md#the-row-count) 참고).

예제 코드: [`ManualKotlinRepositoryTest.kt`](https://github.com/lambdaql/lambdaql/blob/main/spring-data-jpa/src/test/kotlin/org/lambdaql/spring/ManualKotlinRepositoryTest.kt)(`executor`, `dml-one`, `upsert`), [`ManualKotlinRepositories.kt`](https://github.com/lambdaql/lambdaql/blob/main/spring-data-jpa/src/test/kotlin/org/lambdaql/spring/ManualKotlinRepositories.kt)(`shortcuts`).

<a id="125-spring-sort-and-pageable"></a>
## 12.5 Spring `Sort`와 `Pageable`

`findAll(where, sort)`, `findSet(where, sort)`, `findFirst(where, sort)`, `findAll(where, pageable)`은 Spring Data 타입을 받습니다.
lambdaQL은 각 `Sort.Order`를 `SortSpec.ofPath`로 정렬 키 하나로 변환합니다([4.10](04-order-paging.md#410-reusable-and-external-sorts) 참고).

| Spring | lambdaQL의 처리 |
|---|---|
| 속성 이름(`"grade"`, `"team.name"`) | Spring Data 리포지토리와 같이 Spring Data `PropertyPath`로 검증. 없는 이름이면 `PropertyReferenceException`(패키지: Spring Data 3은 `org.springframework.data.mapping`, 4는 `org.springframework.data.core`). 경로의 끝은 엔티티가 아닌 기본 값이어야 함. `team.name` 같은 to-one 경로는 `left join`을 사용하므로 팀이 없는 행도 결과에 포함됨. 이어서 정렬 정책이 이름을 검사함([아래](#sort-policy-with-spring) 참고) |
| 정렬 정책의 별칭(`"level"`) | `PropertyPath` 검사 없이 그대로 전달. 정렬 정책이 경로로 바꿈 |
| `NullHandling.NATIVE`(기본값)의 `ASC` / `DESC` | lambdaQL NULL 규칙 적용. 오름차순은 NULL 먼저, 내림차순은 NULL 나중. 모든 데이터베이스에서 같은 순서([4.4](04-order-paging.md#44-null-ordering-is-the-same-on-every-database) 참고) |
| `NullHandling.NULLS_FIRST` / `NULLS_LAST` | 지정한 그대로 사용(`ASC_NULLS_FIRST`, `DESC_NULLS_LAST` 등) |
| `ignoreCase()` | 아직 지원하지 않음. `UnsupportedOperationException` 발생 |
| `Sort.unsorted()` | `order by` 없음 |

Spring Data JPA 자체 리포지토리는 `NATIVE`의 NULL 위치를 데이터베이스에 맡기므로 데이터베이스마다 순서가 다를 수 있습니다. lambdaQL은 자체 규칙을 적용합니다.

`findAll(where, pageable)`의 페이징:

- 페이지 번호는 Spring Data와 같이 0부터 시작합니다. lambdaQL은 `limit`과 `offset`으로 페이지를 읽습니다.
- 전체 개수는 `count` 쿼리로 구합니다. 페이지만으로 전체 개수가 확정되면(예: 첫 페이지의 행 수가 페이지 크기보다 적은 경우) Spring은 count 쿼리를 생략합니다.
- 정렬 키에 id가 없으면 lambdaQL이 id를 마지막 키로 추가하므로, 행이 페이지 사이에서 이동하지 않습니다([동순위 처리](04-order-paging.md#tie-breaker-automatic-id) 참고). 정렬이 없는 페이지에는 `order by`가 붙지 않으므로, 페이지를 안정적으로 나누려면 `Sort`를 지정하십시오.
- `Pageable.unpaged()`는 모든 행을 한 페이지로 반환합니다.

<!-- region: ManualKotlinRepositoryTest.kt#spring-sort -->
```kotlin
val rows: List<Member> = repository.findAll({ it.isActive },
    Sort.by(Sort.Order.desc("grade"), Sort.Order.asc("team.name"), Sort.Order.asc("id")))
// a property that does not exist: the same error as Spring Data's own repositories
val unknown = assertThrows<RuntimeException> { repository.findAll({ it.isActive }, Sort.by("nickname")) }
assertEquals("PropertyReferenceException", unknown.javaClass.simpleName)

// page 1 (the second page) of the active members by name; the total comes from a count query
val page: Page<Member> = repository.findAll({ it.isActive }, PageRequest.of(1, 2, Sort.by("name")))
```

<a id="slice-and-scroll"></a>
### `Slice`와 스크롤(`Window`)

<!-- region: ManualKotlinRepositoryTest.kt#slice-scroll -->
```kotlin
// a page without the total: no count query, hasNext() tells if more rows follow
val slice: Slice<Member> = repository.findSlice({ it.isActive }, PageRequest.of(0, 2, byName))

// keyset scrolling: each window continues after the last row of the window before
val first: Window<Member> = repository.findScroll({ it.isActive }, byName, 2, ScrollPosition.keyset())
val next: Window<Member> = repository.findScroll({ it.isActive }, byName, 2, first.positionAt(first.size() - 1))
```

`findSlice(where, pageable)`는 전체 개수 없는 페이지(`Slice`)를 반환합니다.

- 페이지 크기보다 한 행 더 읽어 다음 페이지가 있는지(`hasNext()`) 확인하므로 count 쿼리를 실행하지 않습니다.
- 정렬과 동순위 id는 `findAll(where, pageable)`과 같습니다.

`findScroll(where, sort, limit, position)`은 Spring의 `Window`를 반환합니다.

- `ScrollPosition.keyset()`으로 시작하면 keyset 페이징([4.8](04-order-paging.md#keyset-paging))입니다. `window.positionAt(i)`의 키는 정렬 속성과 id의 값이고, 다음 호출은 그 행 다음부터 읽습니다.
- `ScrollPosition.backward(keys)`는 그 행 앞의 행을 읽습니다. 창의 행은 정렬 순서를 유지합니다.
- `ScrollPosition.offset()`으로 시작하면 offset으로 읽습니다.
- `limit`보다 한 행 더 읽어 그 방향에 행이 더 있는지(`window.hasNext()`) 확인합니다.
- 정렬이 없으면 keyset 스크롤은 id로 정렬합니다.
- 위치의 키에 정렬 속성 값이 없으면 `IllegalArgumentException`입니다(`LQL-4053`). 리포지토리를 거치면 Spring이 `InvalidDataAccessApiUsageException`으로 바꿉니다.

`Sort`와 창 크기는 뺄 수 있습니다(`findScroll(where, position)`, `findScroll(where, limit, position)`, `findScroll(where, sort, position)`). 정렬이 없으면 keyset 스크롤은 id 순서이고, 창 크기가 없으면 위치부터 모든 행을 한 창에 담습니다.

예제 코드: [`ManualKotlinRepositoryTest.kt`](https://github.com/lambdaql/lambdaql/blob/main/spring-data-jpa/src/test/kotlin/org/lambdaql/spring/ManualKotlinRepositoryTest.kt)(`slice-scroll`).

<a id="stream-and-findby"></a>
### 스트림과 `findBy`

<!-- region: ManualKotlinRepositoryTest.kt#find-stream -->
```kotlin
// inside a transaction; use closes the stream
repository.findStream({ it.isActive }, byName).use { rows -> rows.forEach { names += it.name } }
```

<!-- region: ManualKotlinRepositoryTest.kt#find-by -->
```kotlin
// the same form as JpaSpecificationExecutor.findBy
val top2: List<Member> = repository.findBy({ it.isActive }) { q -> q.sortBy(byName).limit(2).all() }
val count: Long = repository.findBy({ it.isActive }) { q -> q.count() }
// every row: the methods without the condition
val firstOfAll: Optional<Member> = repository.findBy { q -> q.sortBy(byName).first() }
```

`findStream`은 행을 모두 메모리에 올리지 않고, 사용하는 동안 데이터베이스 커서에서 읽습니다([`toStream()`](02-getting-started.md#tostream) 참고). Spring Data JPA의 `Stream` 메서드와 같이 트랜잭션 안에서 사용하고, 사용한 뒤 닫습니다.

트랜잭션 밖에서 호출하면 커서를 열기 전에 `jakarta.persistence.TransactionRequiredException`(`LQL-4056`)이 나고, 리포지토리를 거치면 Spring이 `InvalidDataAccessApiUsageException`으로 바꿉니다. 원인 예외가 `TransactionRequiredException`입니다.
`@Transactional` 안, Spring 모드 트랜잭션 핸들([14.4](14-transactions.md#spring-mode)) 안, open-in-view에서는 동작합니다. 대량 내보내기 예시와 나눠 읽는 조건은 [`toStream()`](02-getting-started.md#tostream)에 있습니다.

`findBy(where, q -> ...)`는 `JpaSpecificationExecutor.findBy`와 같은 형태입니다. `q`는 Spring의 `FluentQuery.FetchableFluentQuery<T>`입니다.

- `sortBy(Sort)`와 `limit(int)`를 지정한 뒤 `all()`, `first()`, `firstValue()`, `one()`, `oneValue()`, `page(Pageable)`, `slice(Pageable)`, `scroll(ScrollPosition)`, `stream()`, `count()`, `exists()` 중 하나로 실행합니다.
- `sortBy`는 Spring Data와 같이 정렬을 뒤에 덧붙입니다. `page`와 `slice`는 이 정렬 다음에 `Pageable`의 정렬을 적용합니다.
- `one()`과 `oneValue()`는 2행 이상이면 `IncorrectResultSizeDataAccessException`입니다.
- `as(Class)`와 `project(...)`는 지원하지 않습니다(`UnsupportedOperationException`, `LQL-4054`). 값 선택은 `query().where(...).select(...)`를 씁니다.

**조건 없는 형태.** `findSlice(Pageable)`, `findScroll(...)` 4종, `findStream()`, `findStream(Sort)`, `findBy(q -> ...)`는 조건 없이 모든 행에 실행합니다.
목록, 페이지, 개수는 Spring Data의 `findAll()`, `findAll(Pageable)`, `count()`를 그대로 씁니다. 조건 없는 존재 확인, 첫 행, Set은 `query().exists()`, `query().orderBy(...).first()`, `query().toSet()`으로 씁니다.

예제 코드: [`ManualKotlinRepositoryTest.kt`](https://github.com/lambdaql/lambdaql/blob/main/spring-data-jpa/src/test/kotlin/org/lambdaql/spring/ManualKotlinRepositoryTest.kt)(`find-stream`, `find-by`).

**요청 파라미터로 받는 정렬.** Spring MVC는 `?page=1&size=20&sort=name,desc` 같은 요청 파라미터로 `Pageable`을 만들 수 있습니다.
정렬 정책도 `@Sortable` 필드도 없으면 영속 속성은 모두 받으므로 사용자가 어느 컬럼으로든 정렬할 수 있습니다. 이때 lambdaQL은 엔티티와 이름마다 한 번 `LQL-5003`을 `INFO` 레벨로 기록합니다.
일부 이름만 허용하려면 아래의 정렬 정책을 사용하십시오.

<a id="sort-policy-with-spring"></a>
### Spring에서의 정렬 정책

정렬 정책은 허용하는 외부 정렬 이름을 정합니다. `SortRules`, `SortMode`와 규칙은 [4.10](04-order-paging.md#sort-policy)에서 설명합니다.
Spring `Sort`나 `Pageable`은 항상 외부 정렬이므로 정책이 그 안의 이름을 모두 검사합니다. 정렬 람다 표현식은 검사하지 않습니다.

**규칙의 출처.** Spring Boot에서는 자동 구성이 `EntityManagerFactory`의 정책을 만들고, 모든 싱글턴 빈을 만든 뒤 등록합니다.
자동 구성이 읽는 곳은 세 가지입니다.

| 출처 | 제공 내용 |
|---|---|
| `SortPolicy` 빈 | 모드와 람다 표현식으로 작성한 `SortRules` |
| 프로퍼티 `lambdaql.sort.*` | 모드와 문자열로 작성한 규칙 |
| `@Sortable` 필드([4.10](04-order-paging.md#rules-from-sortable)) | 빈이나 프로퍼티에 규칙이 없는 엔티티의 규칙 |

- 엔티티 하나의 규칙은 표의 순서에 따라 한 곳에서만 가져옵니다. 두 곳의 규칙을 합치지 않습니다.
- `lambdaql.sort.mode`는 빈의 모드보다 우선합니다. 둘 다 없으면 모드는 `INFO`입니다.
- 등록 조건은 `EntityManagerFactory`가 정확히 하나일 때이며, `QueryBuilder` 빈과 같습니다([12.8](#128-the-querybuilder-bean) 참고). 그 밖의 경우에는 `SortPolicy.register(emf, policy)`를 직접 호출하십시오.
- 빈도 프로퍼티도 없으면 아무것도 등록하지 않으므로 기본값을 사용합니다: `INFO`, 규칙은 `@Sortable`에서만 가져옴.

**프로퍼티.**

| 프로퍼티 | 의미 |
|---|---|
| `lambdaql.sort.mode` | `OFF`, `INFO`(기본값), `WARN`, `STRICT` |
| `lambdaql.sort.allow.<Entity>` | 허용 경로를 쉼표로 구분. 예: `name,team.name` |
| `lambdaql.sort.alias.<Entity>.<외부 이름>` | 별칭의 경로. 예: `lambdaql.sort.alias.Member.level=grade` |

**SARGable 모드 프로퍼티.** `lambdaql.sargable.mode`는 `OFF`, `WARN`(기본값), `STRICT` 중 하나입니다. 자동 구성이 `lambdaql.sort.mode`와 같은 방식으로 등록합니다. `STRICT`이면 인덱스를 쓸 수 없는 조건의 분석이 `NonSargableException`(`LQL-3066`)으로 실패합니다([8.9](08-procedures-functions.md#89-warning-functions-on-columns-and-indexes-sargable) 참고).

`<Entity>`에는 JPA 엔티티 이름을 씁니다. 기본값은 단순 클래스 이름이고, `@Entity(name = ...)`로 바꿀 수 있습니다.

엔티티 이름은 persistence unit 안에서 유일합니다(같은 이름이 둘이면 Hibernate가 시작 단계에서 중단). 그래서 패키지가 다른 같은 이름의 클래스도 섞이지 않습니다. 없는 이름이면 애플리케이션 시작이 `IllegalStateException`(LQL-4042)으로 중단됩니다.
경로는 규칙을 처음 사용할 때 엔티티와 대조합니다(4.10의 [문자열 규칙](04-order-paging.md#rules-as-strings) 참고).

프로퍼티는 Java와 Kotlin에서 같습니다([이 페이지의 Java 버전](../java/12-spring-data-jpa.md#sort-policy-with-spring) 참고). 자동 구성이 프로퍼티로 만든 정책을 등록합니다.
`application.properties` 예:

```properties
lambdaql.sort.mode=STRICT
lambdaql.sort.allow.Member=name,team.name
lambdaql.sort.alias.Member.level=grade
```

**`SortPolicy` 빈.** 컴파일러가 검사하는 규칙을 쓰려면 `SortPolicy` 빈을 정의하십시오. 같은 자동 구성 단계가 이 빈을 등록합니다.
아래 구성 클래스는 [12.8](#128-the-querybuilder-bean)의 `QueryBuilder` 빈도 함께 정의합니다.

<!-- region: ManualKotlinBeansTest.kt#beans -->
```kotlin
/** Beans of your own: a sort policy, and a QueryBuilder (for example with two EntityManagerFactory beans). */
@Configuration
open class KtLambdaQlConfig {

    @Bean
    open fun sortPolicy(): SortPolicy = SortPolicy.of(SortMode.STRICT,
        SortRules.of(Member::class.java)
            .allow { it.name }
            .alias("level") { it.grade })

    @Bean
    open fun queryBuilder(
        entityManagerFactory: EntityManagerFactory,
        transactionManagers: ObjectProvider<PlatformTransactionManager>,
    ): QueryBuilder =
        // the same as the auto-configuration: a shared, transaction-bound EntityManager, and begin() opens
        // Spring transactions (a plain QueryBuilder here would open local transactions in begin())
        SpringQueryBuilder(SharedEntityManagerCreator.createSharedEntityManager(entityManagerFactory), transactionManagers)
}
```

kotlin-spring(all-open) 컴파일러 플러그인을 쓰지 않으면 위처럼 `@Configuration` 클래스와 `@Bean` 함수를 `open`으로 선언하십시오.

이 빈이 있는 애플리케이션에서 Spring `Sort`를 사용합니다.

<!-- region: ManualKotlinBeansTest.kt#sort-policy -->
```kotlin
// the client sends "level"; lambdaQL sorts by grade
val rows: List<Member> = repository.findAll({ it.isActive }, Sort.by(Sort.Order.desc("level"), Sort.Order.asc("name")))
// a property that is not in the rules
assertThrows<SortNotAllowedException> { repository.findAll({ it.isActive }, Sort.by("grade")) }
```

- `level` 같은 별칭은 `Member`의 속성이 아닙니다. lambdaQL은 Spring `PropertyPath` 검사 없이 그대로 전달하고, 정책이 `grade`로 바꿉니다.
- 별칭도 속성도 아닌 이름이면 정책 검사 전에 `PropertyReferenceException`이 발생합니다.
- `STRICT` 모드에서 규칙에 없는 속성을 지정하면 `SortNotAllowedException`(`LQL-4040`)이 발생합니다. Spring은 이 예외를 변환하지 않습니다([12.6](#126-transactions-and-exceptions) 참고).

**HTTP 400 응답.** lambdaQL은 웹 의존성이 없으므로 HTTP 상태를 정하지 않습니다. 웹 애플리케이션은 보통 `@RestControllerAdvice`의 `@ExceptionHandler(SortNotAllowedException::class)`에서 400 Bad Request로 응답합니다.
예외의 메시지에는 엔티티 클래스와 정렬 이름이 들어 있습니다. 클라이언트에 엔티티 이름을 노출하지 않으려면 `e.code()`(`"LQL-4040"`)만 보내십시오.

예제 코드: [`ManualKotlinRepositoryTest.kt`](https://github.com/lambdaql/lambdaql/blob/main/spring-data-jpa/src/test/kotlin/org/lambdaql/spring/ManualKotlinRepositoryTest.kt)(`spring-sort`), [`ManualKotlinBeansTest.kt`](https://github.com/lambdaql/lambdaql/blob/main/spring-data-jpa/src/test/kotlin/org/lambdaql/spring/ManualKotlinBeansTest.kt)(`beans`, `sort-policy`).

<a id="126-transactions-and-exceptions"></a>
## 12.6 트랜잭션과 예외

실행기는 현재 트랜잭션에 연결되는 Spring의 공유 `EntityManager`를 사용합니다.

**lambdaQL은 메서드에 `@Transactional`을 붙이지 않습니다.** 의도한 설계입니다.
수정, 삭제, 삽입, 업서트에는 호출자의 트랜잭션이 필요합니다. 단축 메서드(`deleteAll`, `updateOne` 등), 빌더(`updateQuery()` 등), `QueryBuilder` 빈 모두 같습니다.

서비스 메서드에 `@Transactional`을 붙이거나 `TransactionTemplate`을 사용하십시오. 트랜잭션이 없으면 SQL을 보내기 전에 호출이 실패합니다.
`QueryBuilder` 빈의 트랜잭션 핸들(`qb.begin()`, `qb.transaction(...)`)도 Spring 트랜잭션을 엽니다([14. 트랜잭션 핸들](14-transactions.md)).

| 경우 | 동작 |
|---|---|
| `@Transactional` 안의 조회 | lambdaQL은 같은 트랜잭션에서 실행되며, 아직 flush되지 않은 변경 사항도 조회합니다. 롤백 후에는 lambdaQL에서도 그 변경 사항이 조회되지 않습니다 |
| `@Transactional` 또는 `TransactionTemplate` 안의 수정, 삭제, 삽입, 업서트 | 그 트랜잭션에서 실행되고, 트랜잭션과 함께 롤백됩니다 |
| 트랜잭션 밖의 수정, 삭제, 삽입, 업서트 | SQL을 보내기 전에 실패합니다. 아무것도 변경하지 않습니다(다음 표 참고) |
| 트랜잭션 핸들(`qb.begin()`) 안의 조회, 수정, 삭제, 삽입, 업서트 | 핸들이 시작한 `REQUIRES_NEW` 트랜잭션에서 실행됩니다. 리포지토리 호출도 같은 트랜잭션에 참여합니다([14.4](14-transactions.md#spring-mode)) |

DML을 자체 트랜잭션에서 실행하는 빌더는 `QueryBuilder(entityManagerFactory)` 하나뿐입니다([7.8](07-dml.md#transactions) 참고). Spring 애플리케이션에서는 이 빌더를 사용하지 마십시오([12.8](#128-the-querybuilder-bean) 참고).

오류는 다른 리포지토리 메서드와 마찬가지로 Spring의 예외 변환을 거칩니다.

| 경우 | 예외 |
|---|---|
| `findOne`의 조건에 맞는 행이 2개 이상 | JPA `NonUniqueResultException` 대신 Spring `IncorrectResultSizeDataAccessException` |
| `deleteOne` 또는 `updateOne`의 조건에 맞는 행이 2개 이상 | `IncorrectResultSizeDataAccessException`. 아무것도 변경하지 않음 |
| Spring `Sort`에 없는 속성 | `PropertyReferenceException` |
| Spring `Sort`의 `ignoreCase()` | `UnsupportedOperationException` |
| `STRICT` 모드에서 정렬 정책이 허용하지 않는 정렬 이름([12.5](#sort-policy-with-spring)) | `SortNotAllowedException`(`LQL-4040`), 변환하지 않음 |
| 리포지토리 호출(단축 메서드, 또는 본문이 있는 메서드 안의 `execute()`)에서 트랜잭션 없이 수정, 삭제, 삽입, 업서트 실행 | `InvalidDataAccessApiUsageException`. Spring이 JPA `TransactionRequiredException`을 변환한 예외입니다. 리포지토리 메서드 밖(`QueryBuilder` 빈)에서는 JPA `TransactionRequiredException` |
| 규칙을 어긴 대입 람다 표현식 | `LambdaQLException`(예: `TranslationException`, `LQL-3042`). 변환하지 않음([7.8](07-dml.md#rules-checked-at-analysis-time) 참고) |

`QueryBuilder` 빈(12.8)은 리포지토리가 아니므로 Spring의 예외 변환을 거치지 않습니다. 이 빈에서 `one()`과 `executeOne()`의 조건에 맞는 행이 2개 이상이면 `NonUniqueResultException`이 발생합니다.

<a id="127-other-fragments-and-jpaspecificationexecutor"></a>
## 12.7 다른 프래그먼트와 `JpaSpecificationExecutor`

`LambdaQlExecutor<T>`는 여러 프래그먼트 중 하나입니다. 다음 Kotlin 리포지토리는 이 구성을 모두 함께 사용합니다.

| 함께 사용하는 대상 | 동작 여부 | 설명 |
|---|---|---|
| 직접 작성한 프래그먼트(`MemberRepositoryCustom`과 `MemberRepositoryImpl`) | 동작 | Spring Data가 기존 방식대로 `Impl` 클래스를 찾음 |
| `JpaSpecificationExecutor<T>` | 동작 | lambdaQL 람다 표현식은 인자가 하나, `Specification` 람다 표현식은 인자가 셋이므로 Kotlin도 `findAll { it.isActive }`에 lambdaQL의 `findAll`을 선택. `Specification`은 `Specification<Member> { root, _, cb -> ... }`로 씀 |
| `JpaRepository` 메서드(`findAll()`, `count()`, `save(...)`) | 동작 | 인자 타입이 다름 |

<!-- region: ManualKotlinRepositories.kt#fragments -->
```kotlin
/** LambdaQlExecutor together with JpaSpecificationExecutor and a hand-written fragment. */
interface KtMemberSpecRepository : JpaRepository<Member, Long>, LambdaQlExecutor<Member>,
    JpaSpecificationExecutor<Member>, KtMemberRepositoryCustom

/** A hand-written fragment. */
interface KtMemberRepositoryCustom {
    fun countByHand(): Long
}

/** Its implementation: Spring Data still finds it by the name (fragment interface name + Impl). */
class KtMemberRepositoryCustomImpl(private val em: EntityManager) : KtMemberRepositoryCustom {
    override fun countByHand(): Long =
        em.createQuery("select count(m) from Member m", java.lang.Long::class.java).singleResult.toLong()
}
```

`findAll { it.isActive }`, `Specification`을 받는 `findAll`, `countByHand()`, `count()`를 같은 리포지토리에서 함께 호출할 수 있습니다.

예제 코드: [`ManualKotlinRepositories.kt`](https://github.com/lambdaql/lambdaql/blob/main/spring-data-jpa/src/test/kotlin/org/lambdaql/spring/ManualKotlinRepositories.kt)(`fragments`).

<a id="128-the-querybuilder-bean"></a>
## 12.8 `QueryBuilder` 빈

Spring Boot에서는 자동 구성 `org.lambdaql.spring.boot.LambdaQlAutoConfiguration`이 `QueryBuilder` 빈을 만듭니다. 리포지토리 하나에 속하지 않는 쿼리는 이 빈을 서비스에 주입하여 작성합니다.

- 빈은 트랜잭션에 연결되는 Spring의 공유 `EntityManager`를 사용합니다. 따라서 리포지토리 메서드와 마찬가지로 쿼리가 현재 트랜잭션에 참여합니다.
- 빈의 클래스는 `QueryBuilder`를 상속한 `org.lambdaql.spring.SpringQueryBuilder`입니다. `begin()`이 Spring `REQUIRES_NEW` 트랜잭션을 여는 점만 다릅니다([14.4](14-transactions.md#spring-mode)). 주입은 `QueryBuilder` 타입으로 받습니다.
- 빈은 `EntityManagerFactory`가 정확히 하나이고, 사용자가 `QueryBuilder` 빈을 따로 정의하지 않은 경우에만 생성됩니다.
- 리포지토리 메서드(`LambdaQlExecutor<T>`)에는 이 빈이 필요하지 않습니다.
- 이 빈으로 만든 수정, 삭제, 삽입, 업서트 문장에도 리포지토리 메서드와 마찬가지로 호출자의 트랜잭션이 필요합니다. 트랜잭션이 없으면 SQL을 보내기 전에 `TransactionRequiredException`이 발생합니다.

<!-- region: ManualKotlinRepositories.kt#service -->
```kotlin
/** open: without the kotlin-spring compiler plugin, Spring needs an open class for the @Transactional proxy. */
@Service
open class KtMemberService(private val qb: QueryBuilder) {

    @Transactional(readOnly = true)
    open fun countByName(name: String): Long =
        qb.from(Member::class.java).where { it.name == name }.count()
}
```

`TransactionTemplate` 안에서 회원을 저장한 직후 `countByName`을 호출하면, 아직 flush되지 않은 회원도 개수에 포함됩니다. 서비스의 쿼리가 호출자의 트랜잭션에 참여하기 때문입니다.

Spring Boot 없이 사용하거나 `EntityManagerFactory` 빈이 둘 이상이면 빈을 직접 만드십시오. 자동 구성과 마찬가지로 공유 `EntityManager`를 사용합니다.
[12.5](#sort-policy-with-spring)의 `KtLambdaQlConfig`에 있는 `queryBuilder` 빈이 그 예입니다. 이 빈은 자동 구성의 빈을 대신하고(`QueryBuilder` 빈은 `queryBuilder` 하나), 호출자의 트랜잭션에 참여합니다.
이 빈은 `SpringQueryBuilder`이므로 `begin()`이 Spring 트랜잭션을 엽니다. `QueryBuilder(공유 EntityManager)`로 만든 빈도 쿼리는 현재 트랜잭션에 참여하지만, `begin()`은 로컬 트랜잭션을 엽니다([14.4](14-transactions.md#144-local-mode-and-spring-mode)).
`begin()`은 트랜잭션 매니저가 하나이거나 `@Primary`인 것을 사용하며, 그 트랜잭션 매니저가 이 빈의 영속성 단위를 관리해야 합니다.

**영속성 단위가 둘 이상인 경우.** `EntityManagerFactory` 빈이 둘 이상이면 영속성 단위마다 빌더를 만들고, 각 빌더에 그 단위의 트랜잭션 매니저를 전달합니다.
`ObjectProvider`를 받는 생성자는 `@Primary` 트랜잭션 매니저를 사용합니다. 그 트랜잭션 매니저가 관리하지 않는 영속성 단위의 빌더에서는 `begin()`이 시작한 트랜잭션을 롤백하고 `LQL-4064`로 실패합니다([14.4](14-transactions.md#spring-mode)).
아래의 빈 이름(`secondEntityManagerFactory`, `secondTransactionManager`)은 예시입니다.

<!-- region: ManualKotlinBeansTest.kt#second-unit-query-builder -->
```kotlin
/** A QueryBuilder for a second persistence unit, with that unit's own transaction manager. */
@Configuration
open class KtSecondUnitConfig {

    @Bean
    open fun secondQueryBuilder(
        @Qualifier("secondEntityManagerFactory") second: EntityManagerFactory,
        @Qualifier("secondTransactionManager") secondTransactionManager: PlatformTransactionManager,
    ): QueryBuilder =
        // begin() uses the transaction manager of this persistence unit, not the @Primary one
        SpringQueryBuilder(SharedEntityManagerCreator.createSharedEntityManager(second), secondTransactionManager)
}
```

**서비스의 트랜잭션 지정.** 두 번째 단위의 빌더로 수정, 삭제, 삽입, 업서트를 실행하는 서비스 메서드는 그 단위의 트랜잭션 매니저가 연 트랜잭션 안에서 실행해야 합니다.
이름 없는 `@Transactional`은 `@Primary` 트랜잭션 매니저를 사용하고, 그 트랜잭션에는 두 번째 단위의 공유 `EntityManager`가 참여하지 않습니다.
`@Transactional(transactionManager = "secondTransactionManager")`를 메서드마다 반복하는 대신, 이 설정을 담은 합성 애너테이션을 한 번 정의해 사용합니다.
합성 애너테이션은 Spring의 일반 기능입니다. lambdaQL은 트랜잭션 매니저를 따로 등록하지 않으므로 lambdaQL 전용 애너테이션은 없습니다.

<!-- region: ManualKotlinBeansTest.kt#composed-transactional -->
```kotlin
/** `@Transactional` with the transaction manager of the second unit, written once. */
@Target(AnnotationTarget.CLASS, AnnotationTarget.FUNCTION)
@Retention(AnnotationRetention.RUNTIME)
@Transactional(transactionManager = "secondTransactionManager")
annotation class SecondTx

@Service
open class KtSecondUnitService(@Qualifier("secondQueryBuilder") private val qb: QueryBuilder) {

    @SecondTx
    open fun gradeInactive(grade: Int): Int =
        // runs in a transaction of secondTransactionManager, like @Transactional(transactionManager = "...")
        qb.update(Member::class.java).set { it.grade = grade }.where { !it.isActive }.execute()
}
```

- `@SecondTx`를 붙인 함수는 `secondTransactionManager`가 시작한 트랜잭션에서 실행됩니다.
- 같은 수정을 트랜잭션 없이 호출하면 SQL을 보내기 전에 `TransactionRequiredException`이 발생합니다([12.6](#126-transactions-and-exceptions) 참고).
- 클래스와 함수의 `open`은 Spring이 트랜잭션 프록시를 만들 때 필요합니다. Kotlin Spring 컴파일러 플러그인(`kotlin("plugin.spring")`)을 쓰면 생략할 수 있습니다.
- 테스트는 영속성 단위 하나에 트랜잭션 매니저 두 개를 두고, 두 번째 트랜잭션 매니저만 트랜잭션을 시작했는지 확인합니다.

`SharedEntityManagerCreator`는 Spring 클래스(`org.springframework.orm.jpa`)입니다.
Spring 애플리케이션에서는 `QueryBuilder(entityManagerFactory)`를 사용하지 마십시오. 이 빌더는 쿼리마다 자체 `EntityManager`를 열며, 이 `EntityManager`는 Spring 트랜잭션에 참여하지 않습니다.

**`@DataJpaTest` 테스트.** `@DataJpaTest` 슬라이스 테스트는 일부 자동 구성만 로드합니다. 리포지토리 메서드는 동작하지만 `QueryBuilder` 빈은 생성되지 않습니다.

**시작할 때 예열.** lambdaQL 자동 설정은 모든 싱글턴 빈을 만든 뒤, 웹 서버가 요청을 받기 전에 HQL 파서와 람다 분석기를 예열합니다([결과 가져오기의 예열](02-getting-started.md#read-only-and-hints) 참고).
첫 요청에서 약 110ms와 26ms(실측, 새 JVM 기준)가 빠지는 대신 앱 시작이 그만큼 늘어납니다. 데이터베이스에는 아무것도 보내지 않고, 실패해도 경고 로그만 남기고 시작을 계속합니다.
끄려면 `lambdaql.warm-up.enabled=false`를 설정합니다. 다른 설정은 [12.11](#1211-settings)에 모아 두었습니다.

예제 코드: [`ManualKotlinRepositories.kt`](https://github.com/lambdaql/lambdaql/blob/main/spring-data-jpa/src/test/kotlin/org/lambdaql/spring/ManualKotlinRepositories.kt)(`service`), [`ManualKotlinBeansTest.kt`](https://github.com/lambdaql/lambdaql/blob/main/spring-data-jpa/src/test/kotlin/org/lambdaql/spring/ManualKotlinBeansTest.kt)(`beans`, `second-unit-query-builder`, `composed-transactional`).

<a id="129-kotlin-compile-settings"></a>
## 12.9 Kotlin 컴파일 설정

Spring Data는 본문이 있는 리포지토리 메서드가 인터페이스의 JVM default 메서드일 때만 그 본문을 실행합니다.

| Kotlin | 설정 |
|---|---|
| 2.2 이상 | 설정 불필요. 본문이 있는 메서드는 기본값으로 JVM default 메서드로 컴파일됩니다. |
| 2.2 미만 | 컴파일러 옵션 `-Xjvm-default=all`을 추가합니다. 이 옵션이 없으면 인터페이스에 메서드 본문이 없으므로 Spring Data가 메서드 이름에서 쿼리를 만들려고 하고, 애플리케이션이 시작되지 않습니다(`No property ... found for type ...`). |
| 모든 버전 | `kotlin-reflect`를 추가합니다. 없으면 Spring Data가 `ClassNotFoundException: kotlin.reflect.jvm.ReflectJvmMapping`으로 실패합니다. |

```gradle-kts
// build.gradle.kts, only for Kotlin older than 2.2
kotlin {
    compilerOptions {
        freeCompilerArgs.add("-Xjvm-default=all")
    }
}
```

Kotlin 2.2 미만의 동작은 `-jvm-default=disable`로 재현한 결과입니다(실측).

<a id="1210-not-implemented-yet"></a>
## 12.10 미구현 기능

- **Spring Boot 버전.** Spring Boot 3.5와 4.1 이외의 버전은 확인하지 않았습니다([13. Spring Boot 3과 4](../13-spring-boot-versions.md) 참고).
- Spring `Sort`의 **`ignoreCase()`**.

<a id="1211-settings"></a>
## 12.11 설정 목록

lambdaQL의 설정 이름은 모두 `lambdaql.`로 시작합니다. 설정마다 읽는 곳이 다르므로 "설정하는 곳" 열을 확인하십시오.

| 설정 | 값(기본값) | 설정하는 곳 | 설명 |
|---|---|---|---|
| `lambdaql.sort.mode` | `OFF`, `INFO`(기본값), `WARN`, `STRICT` | Spring 프로퍼티 | 외부 정렬 정책의 모드([12.5](#sort-policy-with-spring)) |
| `lambdaql.sort.allow.<Entity>` | 허용 경로를 쉼표로 구분(기본값 없음) | Spring 프로퍼티 | 엔티티별 허용 정렬 경로([12.5](#sort-policy-with-spring)) |
| `lambdaql.sort.alias.<Entity>.<외부 이름>` | 경로(기본값 없음) | Spring 프로퍼티 | 외부 정렬 이름의 별칭([12.5](#sort-policy-with-spring)) |
| `lambdaql.sargable.mode` | `OFF`, `WARN`(기본값), `STRICT` | Spring 프로퍼티 | 인덱스를 쓸 수 없는 조건의 처리([12.5](#sort-policy-with-spring), [8.9](08-procedures-functions.md#89-warning-functions-on-columns-and-indexes-sargable)) |
| `lambdaql.warm-up.enabled` | `true`(기본값), `false` | Spring 프로퍼티 | 시작할 때 예열([12.8](#128-the-querybuilder-bean)) |
| `lambdaql.functions.classes` | DB 함수 인터페이스의 바이너리 이름을 쉼표로 구분(기본값 없음) | Hibernate 프로퍼티. Spring Boot에서는 `spring.jpa.properties.lambdaql.functions.classes` | 시작할 때 등록할 DB 함수([8.7](08-procedures-functions.md#registration-optional)) |
| `lambdaql.locale` | 언어 태그. 예: `en`, `ja`, `ko`, `zh`(기본값: JVM 기본 로캘) | JVM 시스템 속성. 예: `-Dlambdaql.locale=ja` | 메시지 언어([11. 오류와 언어](../11-errors-and-languages.md#how-lambdaql-chooses-the-language)) |

- Spring 프로퍼티는 자동 구성이 읽습니다. 자동 구성은 `EntityManagerFactory`가 정확히 하나일 때만 동작합니다([12.8](#128-the-querybuilder-bean)). 그 밖의 경우에는 `SortPolicy.register(emf, policy)`와 `SargablePolicy.register(emf, mode)`를 직접 호출합니다.
- `lambdaql.functions.classes`는 Hibernate가 읽습니다. Spring Boot의 `application.properties`에는 `spring.jpa.properties.` 접두어를 붙여야 Hibernate에 전달됩니다.
- `lambdaql.locale`은 JVM 시스템 속성으로만 읽습니다. `application.properties`에 적으면 적용되지 않습니다. 코드에서는 `LqlMessages.setLocale(...)`을 호출합니다.

---

[Kotlin 트랙](README.md) | 이전: [11. 오류와 언어](../11-errors-and-languages.md) | 다음: [13. Spring Boot 3과 4](../13-spring-boot-versions.md) | [이 페이지의 Java 버전](../java/12-spring-data-jpa.md)
