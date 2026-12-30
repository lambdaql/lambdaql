<a id="10-rules-and-limits-kotlin"></a>
# 10. 규칙과 제한 (Kotlin)

[Kotlin 트랙](README.md) | [매뉴얼 홈](../README.md) | 이전: [9. Kotlin 노트](09-kotlin-notes.md) | 다음: [11. 오류와 언어](../11-errors-and-languages.md) | [이 페이지의 Java 버전](../java/10-rules-and-limits.md)

공통 페이지: [1. 개요](../01-overview.md) · [11. 오류와 언어](../11-errors-and-languages.md)

<a id="contents"></a>
## 목차

- [10.1 기본 규칙: 람다 표현식은 쿼리다](#101-the-base-rule-a-lambda-is-a-query)
- [10.2 SARGable 규칙(인덱스 친화적 SQL)](#102-sargable-rule-index-friendly-sql)
- [10.3 NULL 규칙](#103-null-rules)
- [10.4 연산자 규칙(R1 ~ R24)](#104-operator-rules-r1-to-r24)
- [10.5 Kotlin과 SQL의 차이](#105-kotlin-and-sql-differences)
- [10.6 데이터베이스별 차이](#106-database-differences)
- [10.7 지원하지 않는 것과 대신 작성할 것](#107-not-supported-and-what-to-write-instead)
- [10.8 캐시: 람다 표현식은 한 번만 분석됨](#108-caching-a-lambda-is-analyzed-once)
- [10.9 지원 환경](#109-tested-environment)

예제 읽는 법:

- 예제의 `assertEquals` 문자열이 lambdaQL이 만드는 HQL입니다.
- 람다 표현식에 직접 쓴 상수(숫자, 문자열, boolean, `null`, enum 상수)는 HQL에 리터럴로 씁니다.
  캡처 값과 계산한 값은 항상 바인드 파라미터(`:p1`, `:p2`, ...)입니다.
- 엔티티: `Order`(`id`, `price`, `status`, `active`, `description`, `customer`, `updateAt`, `items`),
  `Customer`(`id`, `name`, `grade`), `Item`(`order`, `price`, `qty`). [2. 시작하기](02-getting-started.md#example-entities)를 참고하십시오.
  10.3의 행은 `Order`의 속성 `cnt`(`Integer`), `custName`(`String`), `address`(`@Embedded`, `city`와 `zip`)도 사용합니다.
  NULL이 될 수 있는 Boolean의 예는 예제 엔티티 `Coded`의 `vip`를 사용합니다. 예제 엔티티는 Java 클래스이므로 boolean `active`는 Kotlin에서 `it.isActive`로 읽습니다.

---

<a id="101-the-base-rule-a-lambda-is-a-query"></a>
## 10.1 기본 규칙: 람다 표현식은 쿼리다

lambdaQL은 람다 표현식을 호출하지 않고 바이트 opcode를 분석해 HQL을 만듭니다.
람다 표현식은 Kotlin 문법으로 작성한 쿼리입니다. 따라서 다음과 같습니다.

1. `it.customer?.name` 같은 경로는 **컬럼을 가리킵니다**. 호출의 연쇄가 아닙니다.
   lambdaQL은 고객이 null인지 검사하지 않습니다. `where`에서 고객이 없는 주문이 조건에 맞을 수 있으면 `left join`, 맞을 수 없으면 inner join입니다.
   그래서 `it.status == 1 || it.customer?.name == "Kim"`, `it.customer?.name == null`, null 가드는 Kotlin처럼 고객이 없는 주문을 남깁니다.
   `!!`나 표시 없이 지난 비교는 고객이 있는 주문에서만 참입니다. `?.`와 `!!`는 섞어 써도 됩니다.
   고객이 없는 주문만 찾으려면 연관 자체를 비교하십시오: `it.customer == null`.
2. NULL은 **직접 작성한 곳에서만** 처리됩니다(`== null`, `!= null`, `?.`, `?:`).
   Kotlin 컴파일러가 추가하는 null 검사는 무시됩니다. 그 밖의 NULL은 SQL 규칙을 따릅니다. 비교하는 값이 NULL인 행은 반환되지 않습니다.
3. `!!`는 예외를 던지지 않습니다(연관 단계의 `!!`는 1번 참고). Kotlin의 메모리 규칙(객체 동일성, 박싱)은 적용되지 않습니다. `==`와 `===`는 **값 동등성**을 뜻합니다.
4. **분석할 수 없는 람다 표현식은 오류입니다.** lambdaQL은 쿼리로 분석하지 못하면 코드 `[LQL-xxxx]`와 소스 줄 번호가 담긴 예외를 던집니다.

<a id="102-sargable-rule-index-friendly-sql"></a>
## 10.2 SARGable 규칙(인덱스 친화적 SQL)

"SARGable"은 데이터베이스가 조건에 인덱스를 사용할 수 있다는 뜻입니다.
이는 lambdaQL의 기본 규칙입니다(설계 3.9절).

| # | 규칙 |
|---|---|
| 1 | **컬럼 쪽에 함수, 연산자, `CASE`를 두지 않습니다.** 값을 바꿔야 한다면 바인딩 전에 애플리케이션에서 파라미터를 바꿉니다(예: `Locale.ROOT`로 소문자 변환) |
| 2 | 의미가 같은 형태가 두 가지라면 단순한 비교와 `AND` / `OR` / `NOT`만 쓰는 형태를 고릅니다. 올바른 3값 논리가 먼저이고, 그 안에서 SARGable 형태를 고릅니다 |
| 3 | 각 렌더링 규칙은 H2, MariaDB, Oracle에서 `EXPLAIN`으로 확인합니다 |

<a id="examples"></a>
### 예제

**단순한 `=`와 `<>`를 쓰는 동등 비교**

같은 예제가 [9.4](09-kotlin-notes.md#plain--and-)에 있습니다.

<!-- region: ManualKotlinNotesTest.kt#equality -->
```kotlin
// plain = and <>: a row whose description is NULL matches neither
val same = qb.from(Order::class.java).where { it.description == text }
assertEquals("select e0 from Order e0 where e0.description = :p1", same.toHql().hql())
val other = qb.from(Order::class.java).where { it.description != "x" }
assertEquals("select e0 from Order e0 where e0.description <> 'x'", other.toHql().hql())
// NULL rows too: write the null check yourself
val orNull = qb.from(Order::class.java).where { it.description == null || it.description != "x" }
assertEquals("select e0 from Order e0 where e0.description is null or e0.description <> 'x'", orNull.toHql().hql())
```

lambdaQL은 `is [not] distinct from`을 쓰지 않습니다. 이 형태는 Oracle에서 `decode(...)`가 되어 인덱스를 사용할 수 없습니다.
엔티티 값은 SQL 의미를 따르므로 단순한 `=`나 `<>`가 항상 올바릅니다. 캡처 값 `null`은 NULL로 바인딩되어 어떤 행에도 일치하지 않습니다(`WARN` 수준 `LQL-4045`).

**엘비스**

<!-- region: ManualKotlinNotesTest.kt#elvis-value -->
```kotlin
// ?: in a select value: coalesce
val text = qb.from(Order::class.java).select { it.description ?: "" }
assertEquals("select coalesce(e0.description, '') from Order e0", text.toHql().hql())
// ?: after ?. in a select value is rejected
val error = assertThrows(LambdaQLException::class.java) {
    qb.from(Order::class.java).select { it.customer?.name ?: "none" }
}
assertEquals("LQL-2022", error.code())
// ?: with a number: coalesce too
val number = qb.from(Order::class.java).where { (it.total ?: 0.0) > 3.0 }
assertEquals("select e0 from Order e0 where coalesce(e0.total, 0.0) > 3.0", number.toHql().hql())
// in a string condition, ?: is coalesce too
val x = qb.from(Order::class.java).where { (it.description ?: "") == "x" }
assertEquals("select e0 from Order e0 where coalesce(e0.description, '') = 'x'", x.toHql().hql())
```

문자열 조건의 `?:`는 `coalesce(e0.description, '') = 'x'`가 됩니다. 컬럼에 함수가 씌워지므로 `description`의 일반 인덱스는 사용되지 않습니다.
인덱스가 필요하면 `it.description == "x"`처럼 직접 비교하십시오. `"x"`와 같은 행은 NULL이 아니므로 결과가 같습니다.

**서브쿼리를 사용한 NOT IN**은 `NOT IN`으로 씁니다(SQL 의미). 서브쿼리에 NULL이 있으면 행이 반환되지 않습니다. NULL을 건너뛰려면 서브쿼리에 null 검사를 추가하십시오([10.3](#103-null-rules) 참고).

<a id="what-the-measurements-showed"></a>
### 측정 결과

MariaDB 10.11과 Oracle 23ai, 20,000 ~ 50,000행:

| 형태 | MariaDB | Oracle | 괜찮은가? |
|---|---|---|---|
| `_ci` 컬럼에 대한 `name = 'abc'` | 인덱스 조회 | – | 예 |
| `LOWER(name) = LOWER('abc')` | 전체 인덱스 스캔(19,791행) | 전체 테이블 스캔(함수 인덱스 없음) | **아니요** |
| `lower(name) = :p_lowered` + 함수 인덱스 | – | 인덱스 범위 스캔(`LIKE 'ab%'`도 마찬가지) | 예 |
| `name COLLATE BINARY_CI = :p` + 언어별 인덱스 | – | 인덱스 범위 스캔 | 예 |
| `AND`/`OR`로 쓴 boolean `==` | 범위(350행) | 인덱스 범위 스캔 2번 + 비트맵 OR | 예 |
| `CASE`로 쓴 boolean `==` | 전체 인덱스 스캔(49,648행) | 전체 테이블 스캔 | **아니요** |

<a id="db-functions-on-a-column"></a>
### 컬럼에 대한 DB 함수

컬럼 쪽의 DB 함수(`OrderFns.discount(it.price)!! > 10`)는 일반 인덱스를 사용할 수 없습니다.
lambdaQL은 **WARN**(`LQL-5001`)을 기록합니다. 예외: Oracle에서 같은 식의 함수 기반 인덱스가 있으면 기록하지 않습니다.
MariaDB에서 `NOT DETERMINISTIC`(기본값) 함수는 인자가 파라미터뿐이어도 전체 스캔이 되므로(`it.price!! > OrderFns.discount(rate)!!`) 이 경우에도 경고합니다(`LQL-5007`).
`SargableMode.STRICT`에서는 경고 대신 분석이 실패합니다(`LQL-3066`).

**SARGable 모드**. `SargableMode`에는 세 값이 있습니다.

- `OFF`: 검사하지 않고 메타데이터도 조회하지 않습니다.
- `WARN`(기본값): 경고를 기록합니다.
- `STRICT`: `WARN`이라면 경고를 기록할 경우(`LQL-5001`, `LQL-5007`, `LQL-5012`)에 분석이 `org.lambdaql.exception.NonSargableException`(`LQL-3066`)으로 실패합니다.

persistence unit마다 `SargablePolicy.register(emf, SargableMode.STRICT)`로 지정하고 `SargablePolicy.unregister(emf)`로 해제합니다. Spring에서는 `lambdaql.sargable.mode=STRICT`를 씁니다([12](12-spring-data-jpa.md) 참고).
검사는 람다 표현식마다 한 번, 분석 결과를 공유 캐시에 넣을 때 실행됩니다. 그래서 첫 쿼리 전에 모드를 등록하십시오.

**컬럼에 대한 산술**.

- 컬럼 하나와 값만으로 된 `+ - * /`(`it.cnt * 2 > n`)는 값 쪽으로 옮길 수 있습니다. lambdaQL은 `LQL-5012`를 `WARN` 수준으로 기록하고, `STRICT`에서는 오류입니다.
- 컬럼끼리의 산술(`it.price!! * it.cnt > n`)과 `%`는 옮길 수 없으므로 `LQL-5013`을 `DEBUG` 수준으로만 기록합니다. `STRICT`에서도 허용합니다.
- 옮긴 형태는 의미가 같아야 합니다. `it.cnt > n / 2.0`처럼 소수로 나누십시오. 정수 나눗셈 `n / 2`는 `>=`, `=`, `<`와 음수 `n`에서 다른 행을 냅니다. 음수를 곱했다면 비교 방향을 바꾸십시오. `LQL-5012` 메시지가 이를 안내합니다.
- 인덱스가 있는지 조회해 경고를 줄이는 방식은 채택하지 않았습니다. 권한과 시노님 때문에 "인덱스 없음"과 "알 수 없음"이 섞이고, 컬럼 산술은 드문 형태이기 때문입니다.
[8. 프로시저와 DB 함수](08-procedures-functions.md)를 참고하십시오.

예제 코드: [`ManualKotlinNotesTest.kt`](https://github.com/lambdaql/lambdaql/blob/main/query/src/test/kotlin/org/lambdaql/query/ManualKotlinNotesTest.kt)(`equality`, `elvis-value`).

<a id="103-null-rules"></a>
## 10.3 NULL 규칙

| 람다 표현식 | SQL | NULL 동작 |
|---|---|---|
| `it.cnt == 1`(`Integer`와 상수) | `e0.cnt = 1` | NULL: 행이 반환되지 않음. 컴파일러가 넣은 null 검사는 읽지 않음 |
| `it.cnt != 1` | `e0.cnt <> 1` | NULL: 행이 반환되지 않음(SQL 의미). 필요하면 `it.cnt == null \|\|`를 직접 씀 |
| `it.price!! > p` | `e0.price > :p1` | NULL: 행이 반환되지 않음. `!!`는 무시됨 |
| `it.status == q`(둘 다 nullable: `q: Int?`, `String?`, enum) | `e0.status = :p1` | 컬럼이 NULL: 반환되지 않음. 캡처 값 `null`: 일치하는 행 없음(`= NULL`, `WARN` 수준 `LQL-4045`) |
| `it.status != q`(둘 다 nullable) | `e0.status <> :p1` | 컬럼이 NULL: 반환되지 **않음**(SQL 의미. Kotlin이라면 반환). 캡처 값 `null`: 일치하는 행 없음 |
| `it.description == it.custName`(엔티티 값 두 개) | `e0.description = e0.custName` | 어느 한쪽이 NULL: 반환되지 않음. NULL과 NULL도 마찬가지(SQL 의미) |
| `it.description.equals(text)`(`String?`) | `==`와 같음 | `==`와 같음 |
| `x == null`, `x != null` | `is null`, `is not null` | 2값 |
| `it.cnt >= 2.5`(정수 컬럼, 소수 값) | 상수는 리터럴(`e0.cnt >= 2.5`). 캡처 값은 결과가 바뀌지 않는 쪽으로 올리거나 내린 정수를 바인딩(`e0.cnt >= :p1`, 값 3). `=`는 `1=0`, `<>`는 `is not null`, IN 목록의 소수 요소는 뺌 | 데이터베이스가 그 값과 비교한 결과와 같은 행. 값이 바뀌어도 SQL 문장은 같음 |
| 값 객체(`@Embedded`) 전체: `it.address == addr`, `it.address != addr` | 컬럼마다 펼침: `e0.address.city = :p1 and e0.address.zip = :p2`, 부정은 `<> ... or ...`. `== null`은 모든 컬럼 `is null`(and), `!= null`은 `is not null`(or) | 컬럼마다 SQL 의미: NULL 컬럼은 `=`에도 `<>`에도 불일치. 캡처한 객체가 `null`이면 일치하는 행 없음(`WARN` 수준 `LQL-4045`) |
| `it.id == id`(`it.id`는 `Long?`, `id`는 캡처한 `Long`), `it.id == null`: NULL이 될 수 없는 컬럼(id, 기본형, `nullable = false`, 경로에 연관 단계 없음) | `not (e0.id is null or e0.id <> :p1)` 대신 `e0.id = :p1`. `it.id == null`은 `1=0` | 컬럼에 NULL이 없음. 연관을 거치는 경로(`it.customer?.id`)는 검사 유지 |
| `!`, `&&`, `\|\|` | `NOT`, `AND`, `OR` | SQL 3값 논리 |
| `it.vip ?: false`(조건) | `e0.vip is not null and e0.vip = true` | NULL은 false로 취급 |
| `where` 안의 `it.customer!!.name`(또는 표시 없는 경로) | `j1.name`. `it.customer!!.name == "Kim"`, `it.customer!!.name == null`은 `join e0.customer j1` | 고객 없음: 비교가 참이 아님. `it.status == 1 \|\| it.customer!!.name == "Kim"`은 `left join`이고 status 1 주문은 반환됨 |
| `where` 안의 `it.customer?.name` | `j1.name`. `it.customer?.name == "Kim"`은 `join`, `it.customer?.name == null`은 `left join e0.customer j1` | `it.customer?.name == "Kim"`: 반환되지 않음(`j1.name`이 NULL). `it.status == 1 \|\| it.customer?.name == "Kim"`, `it.customer?.name == null`: 반환됨 |
| `it.customer == null \|\| it.customer?.name == p` | `e0.customer is null or j1.name = :p1` + `left join e0.customer j1` | 고객 없음: 반환됨. `!!`로 써도 같음 |
| `?.`와 `!!`를 섞어 씀: `it.customer?.name == null \|\| it.customer!!.grade == null` | `j1.name is null or (e0.customer is not null and j1.grade is null)` + `left join e0.customer j1` | 고객 없음: `?.` 쪽 비교로 반환됨. 경고 없음 |
| 같은 경로를 `orderBy`나 `select`에만 씀 | `j1.name` + `left join e0.customer j1`. 필수 연관(`optional = false`)은 `join` | 고객 없음: 컬럼이 NULL |
| `it.price.toInt()`(소수를 정수로 바꾸는 변환) | 오류(`LQL-3077`). 정수끼리의 변환과 넓히는 변환은 HQL에 쓰지 않음 | Kotlin은 소수부를 버리고 DB는 저마다 다르게 반올림. 범위 조건이나 `@SqlFunction`을 사용 |
| `it.cnt.toDouble() / it.status` | `(cast(e0.cnt as Double) / e0.status)` | Kotlin처럼 소수로 나눔 |
| `it.customer == null`, `it.customer != null` | `e0.customer is null`, `e0.customer is not null`(외래 키 컬럼, 조인 없음) | 고객이 없는 주문 / 고객이 있는 주문 |
| `it.customer?.id` | `e0.customer.id`(외래 키 컬럼, 조인 없음) | 고객 없음: NULL |
| `a ?: b` | select 값, 조건, `set` 값에서 `coalesce(a, b)`. Boolean 조건의 `?: false`는 null 검사로 읽음 | [9.5](09-kotlin-notes.md#95-null-operators---and-) 참고 |
| `it.id in ids` | `e0.id in (:p1)` | NULL id: 반환 안 됨 |
| `it.id !in ids` | `e0.id not in (:p1)`. NULL이 될 수 있는 컬럼도 같음 | NULL 값: 반환되지 **않음**(SQL 의미. `DEBUG` 수준 `LQL-5009`. Kotlin이라면 반환) |
| `it.cnt in 1..5`, `it.cnt !in 1..5` | `1 <= e0.cnt and e0.cnt < 6`, `1 > e0.cnt or e0.cnt >= 6` | 대상이 NULL: 반환 안 됨. `!in`에서도 마찬가지(가드 없음) |
| `x !in sub...` 형태의 서브쿼리 | `x not in (select ...)` | 서브쿼리에 NULL이 있으면 어떤 행도 반환되지 않음(SQL 의미) |
| `Agg.sum`, `avg`, `min`, `max` | `sum(...)` ... | 행이 없거나 모든 값이 NULL이면 NULL |
| `Agg.count()` | `count(*)` | 행이 없으면 0 |

<a id="captured-null-values"></a>
### null 캡처 값

| 캡처 값이 있는 위치 | `null` 허용? |
|---|---|
| 두 nullable 값 사이의 `==` / `!=` | 예. 단, 일치하는 행이 없음(`= NULL`). 쿼리가 실행될 때 `LQL-4045`를 `WARN` 수준으로 기록 |
| 같은 값에 대한 null 가드 아래: `p == null \|\| it.status!! > p` | 예. 가드는 쿼리가 실행될 때 애플리케이션에서 결정합니다. `p == null`이면 필터 없음, 다른 값이면 `e0.status > :p1`. `!!`와 자기 기본형 언박싱만 있는 비교는 가드 위치와 상관없음 |
| `!!`와 함께 쓰거나 크기 비교(`<` `<=` `>` `>=`)에 사용: `it.price!! > p!!` | 예. 단, 일치하는 행이 없음(`> NULL`). `!!`와 자기 기본형 언박싱은 실행하지 않음. 쿼리가 실행될 때 `LQL-4045`를 `DEBUG` 수준으로 기록 |
| 캡처 값에 대한 메서드 호출(`p!!.trim()`) | **아니요.** 값을 계산할 때 오류(`LQL-3027`). [9.8](09-kotlin-notes.md#98-captured-values) 참고 |
| `in`에 사용하는 컬렉션 안의 `null` 요소 | **아니요.** 바인딩할 때 오류(`LQL-4008`) |

<a id="104-operator-rules-r1-to-r24"></a>
## 10.4 연산자 규칙(R1 ~ R24)

설계(3.6절과 KOTLIN.md 5절)에 있는 규칙 표를 Kotlin 형태로 짧게 정리한 것입니다.

| # | 람다 표현식 형태 | 의미 |
|---|---|---|
| R1 | non-null 기본형의 비교, 또는 `!!` 뒤의 비교(`it.qty > 5`, `it.price!! > p`) | `=`, `<>`, `<`, ... SQL NULL 규칙 |
| R2 | 참조 비교로 컴파일되는 `==` / `!=`(enum `==`; `===`는 R17 참고) | 객체 동일성이 아니라 값 동등성. SQL 의미의 `=` / `<>` |
| R3 | `x == null`, `x != null` | `IS NULL`, `IS NOT NULL` |
| R6 | `!`, `&&`, `\|\|` | `NOT`, `AND`, `OR`. SQL 3값 논리 |
| R7 | 문자열 값 비교 | **DB 콜레이션**을 따름(대소문자, 끝의 공백). Oracle은 `''`을 NULL로 취급 |
| R8 | 엔티티 `==` 엔티티 | id 비교(`it.customer == c` -> `e0.customer = :p1`), 조인 없음. SQL 의미 |
| R9 | 캡처 값 | 실행 시점의 값을 가진 바인드 파라미터 |
| R10 | 속성 접근(`it.price`) | getter 호출. JPA 속성에 매핑됨 |
| R11 | `Intrinsics.areEqual`로 컴파일되는 Kotlin `==`, `!=`(참조, 또는 양쪽 모두 nullable) | 값 동등성: SQL 의미의 `=` / `<>`. 캡처 값 `null`은 어떤 행에도 일치하지 않음 |
| R12 | nullable 기본형과 기본형(`it.cnt == 1`, `cnt: Integer`) | 컴파일러가 넣은 null 검사는 읽지 않음: `e0.cnt = 1`, `e0.cnt <> 1` |
| R13 | `!!` | 무시됨 |
| R14 | `?.` | NULL이 전파되는 경로 또는 값. `?.`가 없을 때와 같은 컬럼 |
| R15 | `?:` | 값에서는 `coalesce(a, b)`. 조건 안의 boolean 엘비스는 `(x is not null and x = true)`가 됨. 값으로 쓰는 boolean 엘비스는 거부됨(KC21) |
| R16 | 연관 조인 | R24로 대체됨 |
| R17 | `===`, `!==` | `==`처럼 값 동등성 |
| R18 | 범위 `in a..b`, `until`, `..<`, `!in` | `a <= x and x < b + 1`(상수), `:p1 <= x and x <= :p2`(캡처 값, 날짜·시간 범위, 캡처한 범위), `a > x or x >= b + 1`(`!in`). 플랫폼 타입 대상에는 자동 null 가드 없음. `Int?` 대상은 Kotlin이 쓴 null 검사를 포함(`x is not null and …`) |
| R19 | 컬렉션 `x in c`, `x !in c`(캡처한 `c`) | `x in (:p)`, `x not in (:p)`(SQL 의미). null 요소: 오류. 빈 컬렉션: FALSE / TRUE |
| R20 | `true`/`false`로 끝나는 분기를 가진 대상 없는 `when { }` | 조건의 `OR`. 대상이 있는 `when (subject)`는 거부(`LQL-2010`) |
| R21 | Kotlin 문자열 함수 | `startsWith`, `endsWith`, `contains`(`ignoreCase` 포함)는 `like`. `lowercase`, `trim`, `length`, `substring`, `indexOf`, `replace`, 템플릿은 HQL 표준 함수(위치는 1씩 옮김). `isEmpty`, `isNullOrEmpty`, `isBlank`, `isNullOrBlank`, `equals(ignoreCase = true)`는 조건. `equals(text)`는 `==`와 같음 |
| R22 | Kotlin 호스트 값(캡처한 `var`, private 속성, `companion` 값) | 실행할 때마다 읽음. 쓰기는 거부됨 |
| R23 | 속성 참조 `Order::price` | 조건에서는 거부(`LQL-1009`). 람다 표현식 `{ it.price }`를 사용하십시오 |
| R24 | 연관 경로(`it.customer?.name`, `it.customer!!.name`, Java 엔티티의 `it.customer.name`) | 컬럼. to-one 연관: where, order by, select가 함께 사용하는 별칭. `where`에서는 연관이 없는 행이 조건에 맞을 수 있으면 `left join`, 맞을 수 없으면 inner join(`!!`나 표시 없이 지난 비교는 연관이 있는 행에서만 참, `?.`와 `!!`를 섞어 써도 됨), order by나 select에만 쓰면 `left join`(필수 연관 `optional = false`는 inner join, A4). 임베디드: 같은 테이블. 대상의 `@Id`로 끝나거나 연관을 `null`과 비교: 외래 키 컬럼, 조인 없음. 컬렉션: 오류 |

Java 전용 규칙 R4(엔티티 값에 대한 `equals`)와 R5(Java null-safe 헬퍼)는 [Java 트랙](../java/10-rules-and-limits.md)에 있습니다. Kotlin에서는 `==`가 R5와 같은 의미를 갖습니다.

그 밖의 규칙:

- `x.compareTo(y) > 0`은 `x > y`가 됩니다. `isBefore`, `isAfter`, `isEqual`도 `<`, `>`, `=`가 됩니다.
- 람다 표현식에 직접 쓴 상수(`const val` 포함)는 리터럴입니다: `it.price > 100.0`은 `e0.price > 100.0`, `"O'Brien"`은 `'O''Brien'`. 캡처 값과 계산한 값(`BigDecimal("1.5")`)은 바인드 파라미터입니다. 정수 컬럼과 비교하는 소수 캡처 값은 결과가 바뀌지 않는 쪽으로 올리거나 내린 정수로 바인딩합니다.
- 컴파일러는 가끔 `!`의 위치를 옮깁니다(드 모르간, 이중 부정). 그래도 결과는 바뀌지 않습니다.
  lambdaQL은 각 조건을 정확히 한 번씩 유지하며, 작성한 논리를 "단순화"하지 않습니다.
- Kotlin에서 항상 참인 조건(`x > 5 || !(x > 5)`)을 작성해도 단순화하지 않습니다.
  SQL에서는 `x`가 NULL인 행이 빠집니다. 이것이 SQL 규칙입니다.

<a id="105-kotlin-and-sql-differences"></a>
## 10.5 Kotlin과 SQL의 차이

이 차이는 SQL 자체에서 옵니다. 컴파일러 문제가 아닙니다.
"G" 번호는 설계(2.7절)의 ID입니다.

| # | 차이 | lambdaQL의 처리 |
|---|---|---|
| G1 | Kotlin에서 `null != "x"`는 true이지만, SQL `description <> 'x'`는 description이 NULL인 행을 반환하지 않음 | `Intrinsics.areEqual`로 컴파일되는 `!=`는 `<>`로 렌더링: SQL 의미. NULL 행은 제외되고 `LQL-5009`를 `DEBUG` 수준으로 기록. 이런 행을 유지하려면 `it.description == null \|\| ...`이라고 쓰십시오. nullable 숫자와 상수의 `!=`(`it.cnt != 1`)도 `e0.cnt <> 1`이 되므로 NULL 행은 제외됨 |
| G3 | NULL 파라미터로 `name = ?`를 실행하면 0행 반환 | 그대로 유지(SQL 의미). 실행할 때 `LQL-4045`를 `WARN` 수준으로 기록. NULL을 찾으려면 `x == null`이라고 쓰십시오 |
| G4 | `status NOT IN (1, NULL)`은 항상 0행 반환 | 캡처한 컬렉션 안의 `null`은 오류. 서브쿼리 `!in`은 SQL 의미를 유지: 서브쿼리에 null 검사를 추가하십시오 |
| G5 | 엔티티의 컬럼 값이 NULL인 경우(`!!`, 언박싱 포함) | 문서화함: 그 행은 SQL 규칙에 따라 반환되지 않음 |
| G6 | `NaN`: H2는 NaN을 가장 큰 값으로 정렬하고 `NaN = NaN`이 true, MariaDB는 저장할 수 없음, Oracle은 `BINARY_DOUBLE`에만 저장 가능 | 문서화: NaN이 들어간 비교는 DB를 따름 |
| G7 | `Float` 컬럼과 `Double` 값의 비교: DB마다 결과가 다름 | `Float`/`Double`에 대해 **Kotlin과 비트 단위까지 같은 결과는 약속하지 않음**. lambdaQL은 `CAST`를 추가하지 않음. 컬럼 매핑을 직접 선택(예: Oracle `binary_float` / `binary_double`) |
| G9 | `x > 5 \|\| !(x > 5)`에서 NULL 행이 빠짐 | 단순화하지 않고 작성한 그대로 렌더링 |
| G10 | SQL은 평가 순서를 약속하지 않음: `qty != 0 && total / qty > 2`도 0으로 나눌 수 있음 | 문서화: 가드 아래의 나눗셈도 그대로 씀. 나눗셈 없이 비교하십시오(`it.qty > 0 && it.price > 2.0 * it.qty`) |
| G11 | 문자열: MariaDB `_ci`는 대소문자와 끝의 공백을 무시, Oracle은 `''`을 NULL로 저장, Oracle `NLS_SORT`는 JVM 로캘을 따름 | 문서화: 문자열 비교와 정렬은 DB를 따름. Oracle에서는 `NLS_SORT=BINARY`로 설정(세션 초기화 또는 `-Duser.language=en`). Oracle에서는 `it.description == ""`와 `isEmpty()`가 다르게 동작 |
| G12 | Kotlin의 `===`는 동일성(값이 1000인 두 `Long` 박스는 false) | lambdaQL은 `===`와 `==`를 값 동등성으로 정의 |
| G13 | 0/1 이외의 값을 담은 레거시 boolean 컬럼(MariaDB `TINYINT(1)`, Oracle `NUMBER(1)`)은 다르게 읽힘 | Hibernate 자체 DDL(`bit(1)`, Oracle 23 `boolean`)은 문제없음. 레거시 스키마는 주의 |
| G14 | Oracle 23 버그: 복합 조건에 대한 `WHERE (a AND b) = false` / `IS FALSE` / `IS NULL`에서 행이 누락됨 | lambdaQL은 복합 조건을 boolean 테스트로 감싸지 않음. 부정은 항상 `NOT(...)` |
| G15 | Oracle `CHAR` 컬럼은 `String` 바인드와 일치하지 않음 | 문서화: 엔티티 매핑에 주의 |

그 밖의 차이:

| 차이 | Kotlin | SQL | lambdaQL |
|---|---|---|---|
| `BigDecimal` 동등성 | `==`는 스케일까지 비교(`1.0`과 `1.00`은 false) | `=`는 값을 비교 | 값 동등성 |
| 정수 나눗셈 | `5 / 2`는 `2` | MariaDB는 `2.5` | DB에 따라 다름 |
| `BigDecimal` 계산과 함수 결과 | Kotlin 스케일 규칙 | 스케일은 DB가 결정(예: 함수 결과에 대해 H2는 1, MariaDB와 Oracle은 0) | 문서화 |
| 유니코드 대소문자 무시(`ſ`, `İ`) | Kotlin 규칙 | DB 콜레이션 | DB를 따름 |
| 문자열 길이 | UTF-16 단위 | H2는 UTF-16 단위, MariaDB는 코드 포인트 | 문서화 |
| 문자열과 숫자를 이은 값의 비교(`"${it.description}-${it.cnt}" == "a-5"`) | 그대로 비교 | MariaDB는 컬럼과 접속의 collation이 다르면 `Illegal mix of collations` 오류 | JDBC URL의 `connectionCollation`을 컬럼의 collation에 맞추십시오(예: `connectionCollation=utf8mb4_unicode_ci`) |
| NULL이 들어간 문자열 템플릿 | `"null"` 텍스트 | NULL(Oracle: `NULL \|\| 'x'`는 `'x'`) | DB를 따름. 캡처 값만 쓰는 템플릿은 Kotlin에서 계산 |
| 문자열 위치 | 0부터 셈. `indexOf`는 없으면 -1 | 1부터 셈. `locate`는 없으면 0 | 위치를 1씩 옮김(`substring(x, a + 1)`, `locate(s, x) - 1`) |
| nullable 범위 대상 | false. `!in`은 true | 반환 안 됨. `!in`에서도 마찬가지 | SQL 의미 |
| non-null 타입 `String` | null이 아님 | 컬럼은 NULL일 수 있음 | lambdaQL은 JPA 메타데이터를 사용 |
| 람다 표현식 안의 `LocalDateTime.now()` | 애플리케이션 시간 | – | **애플리케이션 시간**으로 바인딩. DB 시간(`current_timestamp`)은 지원하지 않음 |
| `Set`의 같은 요소 | `equals` / `hashCode`가 결정(`data class`는 주 생성자의 속성) | 기본 키로 행을 구분 | Set의 크기가 행 수보다 작으면 `toSet()`과 `findSet()`이 `IllegalStateException`을 던짐(엔티티의 `equals` / `hashCode`가 서로 다른 행을 같다고 판단하거나 `@Id`가 유일하지 않은 경우, 예: 뷰). `toList()` 사용 |

<a id="106-database-differences"></a>
## 10.6 데이터베이스별 차이

lambdaQL은 많은 차이를 감춥니다. 일부는 알아 두어야 합니다.

<a id="sorting-and-paging"></a>
### 정렬과 페이징

| 항목 | H2 | MariaDB | Oracle | lambdaQL |
|---|---|---|---|---|
| NULL 위치, `ASC` | 처음 | 처음 | **마지막** | 모든 DB에서 `ASC`는 NULLS FIRST |
| NULL 위치, `DESC` | 마지막 | 마지막 | **처음** | 모든 DB에서 `DESC`는 NULLS LAST |
| `NULLS FIRST/LAST` 문법 | 있음 | **없음**(문법 오류) | 있음 | MariaDB에서 Hibernate가 `CASE`로 흉내 냄: 정렬에 **인덱스 사용 불가** |
| 페이징 SQL | `offset ? rows fetch first ? rows only` | `limit ?,?` | `offset ? rows fetch first ? rows only` | Hibernate에 전달(`setFirstResult` / `setMaxResults`) |
| 같은 값을 가진 행의 순서 | – | – | 무작위 | 페이징할 때 키에 id가 없으면 lambdaQL이 루트의 `@Id asc`를 추가. 유일하고 NULL이 될 수 없는 키(`unique = true`이고 `nullable = false`, `@NaturalId`)가 있으면 추가하지 않음 |
| 문자열 순서 | 대소문자 구분 | `_ci` | `NLS_SORT`(JVM 로캘) | DB를 따름 |
| `order by`의 암시적 경로 | inner join(행 누락) | 같음 | 같음 | lambdaQL은 `left join`을 사용(필수 연관은 inner join, 또는 같은 경로의 `where` 조인) |
| `order by`, `distinct`, `group by`의 `@Lob` 컬럼 | 동작 | 동작 | **ORA-22848 / ORA-22849** | 쿼리를 바꾸지 않고 `LQL-5010`을 `DEBUG` 수준으로 기록 |
| `@Enumerated(EnumType.STRING)` enum 컬럼의 정렬 | 이름 순 | 이름 순 | 이름 순 | 쿼리를 바꾸지 않고 `LQL-5011`을 `DEBUG` 수준으로 기록. 선언 순서는 `ORDINAL` 매핑에서만 |

lambdaQL은 NULL이 될 수 있는 모든 키에 대해 HQL에 `nulls first` / `nulls last`를 씁니다. 필수 연관만 거치고 NULL이 될 수 없는 경로에는 쓰지 않습니다. 데이터베이스 기본값과 같으면 Hibernate가 이를 뺍니다.
기본값(`ASC` = NULLS FIRST, `DESC` = NULLS LAST)은 H2, MariaDB와 같으므로 이 DB들에서는 추가 SQL이
필요 없습니다. Oracle에만 `NULLS` 절이 붙습니다. NULL 위치를 바꾸려면
`asc(key, Nulls.LAST)`(NULL이 마지막)나 `desc(key, Nulls.FIRST)`(NULL이 처음)를 사용하십시오. MariaDB에서는 이들이 `CASE` 흉내를 사용합니다.

<a id="conditions-and-values"></a>
### 조건과 값

| 항목 | H2 | MariaDB | Oracle |
|---|---|---|---|
| `is not distinct from` | 기본 지원 | `<=>`(인덱스 사용) | `decode(...)`(인덱스 사용 불가). lambdaQL은 이 형태를 쓰지 않음 |
| `is [not] true`, `coalesce(boolean, false)` | 동작 | 동작 | **ORA-00932**. lambdaQL은 쓰지 않음 |
| 빈 문자열 `''` | 값 | 값 | **NULL** |
| 대소문자와 끝의 공백 | 정확히 비교 | `_ci`: 무시 | 정확히 비교(정렬에는 `NLS_SORT`) |
| `NaN` | 저장됨, 가장 큰 값 | 저장할 수 없음 | `BINARY_DOUBLE`에만 |
| `Float` 컬럼 | REAL 리터럴 규칙 | double로 넓힘 | Hibernate는 `Float`를 `float(24)`(십진수)로 매핑 |
| 정수 `/` | 정수 | **소수**(`5/2 = 2.5`) | – |
| 큰 `in` 목록(값 1,500개) | 동작 | 동작 | 23ai에서 동작(이전 Oracle 버전의 1,000개 제한은 측정하지 않음) |

<a id="subqueries"></a>
### 서브쿼리

| 항목 | 일어나는 일 | lambdaQL |
|---|---|---|
| `limit` 없는 서브쿼리 `order by` | Oracle: 문법 오류(ORA-00907). MariaDB: 무시됨 | WARN과 함께 제거 |
| MariaDB `IN (... limit n)` | 지원하지 않음(오류 1235) | 자동으로 감쌈: `in (select x.id from (... limit n) x)` |

<a id="update-insert-delete"></a>
### 수정, 삽입, 삭제

| 항목 | 일어나는 일 | lambdaQL |
|---|---|---|
| `SET a = ..., b = a + 1`(설정한 뒤에 그 컬럼을 읽음) | MariaDB는 **새** 값을, H2와 Oracle은 이전 값을 읽음 | 분석할 때 오류 |
| DML 안의 연관 경로(`it.customer?.name`) | Hibernate가 DB마다 다른 조인을 만들고 고객이 없는 **행을 놓침** | lambdaQL은 상관 스칼라 서브쿼리를 씀(`where`와 SET). `where`에서 조회라면 inner join할 경로에는 `customer.id is not null`도 더함. 그래서 DML이 쿼리와 같은 행에 적용됨 |
| 같은 테이블에 대한 서브쿼리가 있는 `DELETE` | MariaDB 오류 1093 | 대상 id를 파생 테이블로 먼저 읽음: `d0.id in (select t.id from (select e0.id as id … where <condition>) t)`. 상관 서브쿼리에도 동작하고 세 DB에서 같은 행을 삭제(실측). `update`는 감싸지 않음(MariaDB에서도 동작) |
| 같은 enum 값을 STRING 컬럼과 ORDINAL 컬럼에 한 번만 바인딩 | H2와 MariaDB가 **오류 없이 잘못된 값**을 저장 | 위치마다 파라미터 하나. 공유하지 않음 |
| `values(list) { }`의 많은 행 | Oracle: 바인드 65,535개 상한(ORA-01745), 그 훨씬 전부터 매우 느림 | 문장당 값 500개 이하로 나누고, 모든 문장을 한 트랜잭션에서 실행 |
| `order by ... limit`이 있는 `update` / `delete` | MariaDB는 `in` 서브쿼리의 `limit`(오류 1235)과 대상 테이블을 읽는 서브쿼리(오류 1093)를 거부 | `e0.id in (select t.id from (select x0.id as id ... order by ... limit n) t)`: 파생 테이블 `t`로 세 데이터베이스 모두에서 동작. 안쪽 select가 조회의 조인을 사용하므로 조회와 같은 행을 대상으로 함 |
| `on conflict` / upsert | H2와 Oracle은 `merge`. MariaDB는 `insert ... on duplicate key update`이고, 수정된 행을 2로 셈. Hibernate의 `do nothing`은 H2와 Oracle에서 실패 | `upsert`와 `onConflict(...).update(...)`는 Hibernate의 형태를 사용. `ignore()`는 `insert ... select ... where not exists`로 씀. 행 수는 그대로 반환 |

<a id="procedures-and-functions"></a>
### 프로시저와 함수

| 항목 | H2 | MariaDB | Oracle |
|---|---|---|---|
| OUT / INOUT 파라미터 | **없음** | 있음 | 있음 |
| 여러 결과 집합 | 없음 | 있음 | 있음(REF CURSOR) |
| 프로시저가 영향을 준 행 수 | – | – | 항상 -1이므로 lambdaQL은 제공하지 않음. OUT 파라미터를 사용 |
| boolean 파라미터와 결과 | – | 있음 | 23ai 이상 |
| 가상 컬럼 / 함수 인덱스 안의 저장 함수 | – | 불가능(오류 1901) | 가능(함수 기반 인덱스) |

H2에는 OUT 파라미터가 없으므로 프로시저 기능은 MariaDB와 Oracle에서 확인합니다.

<a id="107-not-supported-and-what-to-write-instead"></a>
## 10.7 지원하지 않는 것과 대신 작성할 것

lambdaQL은 이 목록의 모든 형태에 대해 명확한 오류를 던집니다.

<a id="lambda-form-and-loading"></a>
### 람다 표현식 형태와 로드

| 지원하지 않음 | 대신 작성할 것 |
|---|---|
| 객체 식(`object : ...`), `Serializable`이 아닌 함수형 인터페이스 | 람다 표현식 리터럴 |
| Kotlin 함수 타입으로 저장한 람다 표현식(`val f: (Order) -> Boolean`) | 람다 표현식 리터럴을 전달 |
| `-Xsam-conversions=class`, `inline fun` 본문 안에서 만든 람다 표현식 | [9.14](09-kotlin-notes.md#914-kotlin-limits-kc1-to-kc21) 참고 |
| 직접 만든 Kotlin `fun interface`에 대한 호출 가능 참조 | 람다 표현식 리터럴 |
| 조건, 정렬, select 람다 표현식 안의 지역 `val`/`var`, 반복문, 여러 문장 | 식 하나. 값은 람다 표현식 밖에서 계산 |
| 캡처 변수에 쓰기(`n++`) | 람다 표현식 밖에서 계산 |
| `@JvmField`, `internal`, `value class`, `@get:JvmName` 속성 | public 일반 속성 |
| Java 21~23에서 실행할 때, 번들된 ASM이 모르는 더 새로운 JDK용으로 컴파일된 람다 표현식 | ASM 업데이트(lambdaQL은 ASM을 셰이딩하지 않음). Java 24 이상에서 실행하면 해당 없음(`java.lang.classfile` 사용) |

<a id="conditions"></a>
### 조건

| 지원하지 않음 | 대신 작성할 것 |
|---|---|
| boolean `if (c) x else y`, `takeIf`(`LQL-2021`), 대상이 있는 `when (subject)`(`LQL-2010`) | `&&` / `\|\|`. 값을 고르는 `if`/`when`은 지원: 캡처 값과 상수만 쓰면 바인드 파라미터, 엔티티 값을 쓰면 `case when`([3.11](03-where.md#311-values-chosen-by-a-condition)) |
| (지원됨: `if (c) x else false`, `if (c) true else x`, `when { a -> true; ...; else -> false }`) | 각각 `AND`, `OR`를 뜻함 |
| boolean 중위 함수 `and`, `or`, `xor` | `&&`, `\|\|` |
| 값 객체(`@Embedded`)의 크기 비교, 다른 타입과의 비교(`LQL-3012`) | 필드를 비교. 같은 타입과의 `==`, `!=`, `null` 비교는 지원 |
| 컬렉션 경로(`it.items...`, `@OneToMany`, `@ManyToMany`) | `exists()` 서브쿼리 또는 조인 |
| `item in it.items` | `exists()` 서브쿼리 |
| 범위의 `step` | 비교 두 개 또는 캡처한 컬렉션 |
| 캡처한 컬렉션 안의 `null` 요소 | null을 제거. NULL 행이 필요하면 `\|\| it.x == null`을 추가 |
| 캡처한 `NaN` / `Infinity` | 쿼리 전에 값을 검사 |
| `isNaN()` | – |
| 엔티티 값에 대한 그 밖의 함수 호출(직접 만든 non-inline 함수, `operator` 함수) | 속성으로 조건을 작성하거나 함수를 `inline`으로 만듦 |
| 엔티티 경로에 대한 `it.tags["k"]`, `it.lines[0]` | – |

<a id="functions-and-strings"></a>
### 함수와 문자열

| 지원하지 않음 | 대신 작성할 것 |
|---|---|
| 같은 의미의 SQL 함수가 없는 문자열 함수(`padStart`, `split`, `LQL-3008`). 지원하는 함수는 [3.7.1](03-where.md#371-string-functions) | 직접 비교 |
| 컬럼에 대한 `coerceAtLeast` 및 그 밖의 stdlib 함수 | 직접 비교 또는 DB 함수(`@SqlFunction`) |
| `dayOfWeek`, `dayOfYear`, `nano`, `toLocalTime()`, `LocalDateTime`의 월/연 더하기, 시간대가 있는 타입의 날짜 함수(`LQL-3008`). 지원하는 함수는 [3.5.1](03-where.md#351-date-functions) | DB 함수(`@SqlFunction`) |
| 제네릭 반환 타입(`fun <X> nvl(a: X, b: X): X`), 엔티티, 컬렉션, `Unit`을 반환하는 `@SqlFunction` | 다음 중 하나: `Double`, `Integer`(`Int`), `Long`, `BigDecimal`, `String`, `LocalDate`, `LocalDateTime`, `Boolean` |
| Hibernate 내장 함수와 이름이 같은 `@SqlFunction`(`COALESCE`, `ROUND`, `SYSDATE`, ...) | 접두사나 스키마 이름을 사용(`PUBLIC.SQ_FN`) |
| 기본 인수, `inline`, `vararg`가 있는 `@SqlFunction` | 파라미터가 고정된 일반 함수 |
| DB 함수로서의 확장 함수, 함수형 인터페이스 상수, 함수 타입 속성 | 인터페이스 `companion object` + `@JvmStatic` |
| 사용자 정의 집계 함수 | – |
| 쿼리 람다 표현식 밖이나 `where` 안에서 `Agg.*` 호출 | `select` / `having`에서 사용 |

<a id="sort-and-paging"></a>
### 정렬과 페이징

| 지원하지 않음 | 대신 작성할 것 |
|---|---|
| 정렬 람다 표현식 안의 조건이나 반복문(`if (x) asc(...)`) | 쿼리를 두 개 만들거나 `Direction`을 캡처 값으로 전달: `sort(o.price, dir)` |
| 조인 정렬 람다 표현식 안의 속성 참조 | 람다 표현식 |
| `orderBy`의 속성 참조(`orderBy(Order::price)`) | 람다 표현식: `orderBy { it.price }` |
| 정렬 이름과 방향을 함께 담은 문자열 하나(`"price,desc_nulls_last"`) | 방향은 `Direction.parse(text)`, 이름은 `SortSpec.ofPath`. 이름은 정렬 정책이 검사([4.10](04-order-paging.md#sort-policy)) |
| 조인 결과의 `distinct()`에서 조인한 엔티티의 컬럼이나 연관 경로로 정렬(`LQL-3046`) | 주 엔티티 자신의 컬럼으로 정렬하거나 `exists` 서브쿼리 사용 |
| 컬렉션을 본 쿼리의 `join fetch` 하나로 읽기(컬렉션과 페이지를 한 SQL로) | `fetch { it.orders }`. 컬렉션은 주인 기준 별도 쿼리로 읽으므로 `limit` / `offset`과 함께 동작합니다([4.13](04-order-paging.md#413-fetching-associations)) |
| Spring `Sort`의 `ignoreCase()`([12.5](12-spring-data-jpa.md#125-spring-sort-and-pageable)) | `ignoreCase()` 없는 정렬 |
| 함수 키(`lower(name)`) | – |
| 집계 별칭으로 정렬(`desc(s.total)`) | – |
| 정렬 키로 쓴 boolean 엘비스 | 키 `o.flag`에 NULL 위치를 지정: `asc(o.flag, Nulls.LAST)`(NULL이 마지막) |

<a id="limits-subqueries"></a>
### 서브쿼리

| 지원하지 않음 | 대신 작성할 것 |
|---|---|
| 한 행이 아닌 스칼라 비교에서의 `first()` | 집계(`max`, `min`, `avg`, `sum`, `count`) 또는 `orderBy { }.limit(1)...first()` 사용 |
| `limit` 없는 서브쿼리 안의 `orderBy` | 효과가 없으므로 제거됨(WARN) |

<a id="select-and-group-by"></a>
### 조회와 그룹화

| 지원하지 않음 | 대신 작성할 것 |
|---|---|
| `select` / `having` 안에서 `groupBy` 키가 아닌 비집계 값 | `groupBy`에 추가 |
| 파생 테이블이나 CTE의 행 타입으로 쓴 일반 클래스 | Kotlin data class(또는 Java record) |
| `groupBy` 키로 쓴 `arrayOf(...)` / `setOf(...)` | `listOf(...)`, `Pair`, `Triple` |
| select 값으로 쓴 boolean 엘비스(`LQL-2022`) | `it.vip`를 조회하고 NULL은 Kotlin에서 처리 |

<a id="limits-update-insert-delete"></a>
### 수정, 삽입, 삭제

| 지원하지 않음 | 대신 작성할 것 |
|---|---|
| `where` 없는 `update` / `delete` | `.all()`을 추가 |
| 같은 문장에서 설정한 뒤에 그 컬럼을 읽음 | 의도적으로 이전 값을 사용하거나 update를 두 번 실행 |
| 같은 컬럼을 두 번 설정 | 대입 하나 |
| 설정할 컬럼을 고르기 위한 `set` 람다 표현식 안의 `if` | `set()`을 여러 번 호출 |
| `set` 안의 `++`, `--`, `apply`, `with`, `also` | `it.cnt += 1`, 직접 대입 |
| 대입 람다 표현식 안의 지역 `val` | 각 위치에 식을 작성 |
| 연관의 `@Id`가 아닌 속성을 설정(`it.customer?.name = x`) | `Customer`를 직접 수정 |
| 선택적이지 않은 컬럼(`@Id`, `nullable = false`, 기본형)에 `null` | – |
| `@Version` 속성을 직접 쓰기 | lambdaQL이 대신 `update versioned`를 사용 |
| update나 delete의 명시적 조인 | 추가하지 않음. 연관 경로나 `sub` 사용 |
| 명시적 조인이 있는 `insert ... select` | 다대일 경로를 사용 |
| 동시 삽입에서 원자적인 `onConflict { ... }.ignore()` | 키 중복 오류를 처리(`ignore()`는 `not exists`를 사용. [7.6](07-6-upsert.md) 참고) |
| `insert ... select`로 하는 업서트 | `values(list) { ... }`로 행마다 업서트 |
| `limit(n)` 없이 update나 delete에 `orderBy { ... }` 지정 | `limit(n)`을 추가하거나 `orderBy`를 제거(그 외에는 `IllegalStateException`) |
| 한 행만 변경해야 하는 update나 delete를 `execute() == 1`과 롤백으로 검사 | `executeOne()`: id를 먼저 최대 2개 읽음. 2개이면 아무것도 변경하지 않고 `NonUniqueResultException`. 1개이면 `id = :p and (조건)`으로 그 행을 변경. 2행 이상을 변경하지 않음 |
| `executeOne()`과 `orderBy` 또는 `limit`을 함께 사용 | 둘 중 하나만 사용(그 외에는 `IllegalStateException`) |
| update나 delete의 `offset` | 계획 없음. DML에는 `limit(n)`만 있음. `where { }`, `orderBy { }`, `limit(n)`으로 대상 행을 지정 |
| 복합 키 엔티티의 `limit` 또는 `executeOne()` | 아직 지원하지 않음. 먼저 id를 조회한 뒤 `delete ... where { it.id in ids }` |
| Spring 공유 `EntityManager`로 트랜잭션 없이 DML 실행(lambdaQL에는 `@Transactional`이 없음) | `@Transactional` 또는 `TransactionTemplate` 안에서 호출 |
| 리포지토리 메서드 `deleteAll { ... }`(벌크 삭제)에서 cascade나 `@PreRemove` 기대 | Spring Data의 `deleteAll(Iterable)` 또는 `delete(entity)` 사용([12.4](12-spring-data-jpa.md#deleteallwhere-is-not-spring-datas-deleteall) 참고) |
| `returning` | DML 후에 다시 조회 |
| DB 시간(`current_timestamp`) | 애플리케이션 시간을 전달(`LocalDateTime.now()`는 값으로 바인딩됨) |
| `TABLE` id 생성기를 사용하는 `insert ... select` | `values { }` 또는 IDENTITY / SEQUENCE 사용 |
| JOINED 또는 TABLE_PER_CLASS 하위 클래스에 `insert` | 지원하지 않음(Hibernate 6.6.5가 실패함, 7.4는 미측정) |

DML에 대해 하나 더 알아 둘 점: 벌크 DML은 영속성 컨텍스트를 거치지 않습니다. Hibernate가 먼저 flush하지만,
같은 세션의 관리 엔티티는 그 뒤에도 이전 값을 유지합니다. `clear()`(또는 `refresh`)를 호출하십시오.
JPA cascade와 `orphanRemoval`은 적용되지 않습니다.
DML 문장에는 트랜잭션이 필요합니다. `QueryBuilder(EntityManagerFactory)`는 자체 트랜잭션을 엽니다. `EntityManager`를 쓰는 빌더(Spring의 공유 `EntityManager` 포함)는 호출자의 트랜잭션을 사용하며, 트랜잭션이 없으면 SQL을 보내기 전에 실패합니다.

<a id="procedures"></a>
### 프로시저

| 지원하지 않음 | 대신 작성할 것 |
|---|---|
| 람다 표현식 안에서 스텁 함수 호출 하나 외의 모든 것(로그, 중첩 호출, 분기) | 호출 하나. 인수는 미리 계산 |
| 계산이 들어간 이름 있는 인수(`calc(rate = r * 2, id = id)`) | 위치 인수를 사용하거나 값을 미리 계산 |
| OUT 파라미터가 있는 프로시저에 `exec` | `call` |
| 인수에 대한 DB 기본값 | 모든 인수를 전달 |
| 스텁 함수의 Kotlin 기본 인수 | 모든 인수를 전달하고 기본값을 제거 |
| Oracle 패키지 프로시저의 오버로드 하나를 골라 호출(오버로드가 있는 이름은 검출함: `LQL-4044`), 동적 프로시저 이름 | – |
| Oracle 암시적 결과(`DBMS_SQL.RETURN_RESULT`), MariaDB 패키지, 프로시저 결과의 페이징 | 지원하지 않음 |

<a id="108-caching-a-lambda-is-analyzed-once"></a>
## 10.8 캐시: 람다 표현식은 한 번만 분석됨

바이트 opcode 읽기는 느린 부분이므로 lambdaQL은 이를 **람다 표현식마다 한 번만** 합니다.

| 항목 | 규칙 |
|---|---|
| 캐시하는 것 | 분석 결과: HQL 템플릿과 파라미터 출처 목록. 실패도 캐시함 |
| 캐시 키 | 람다 표현식의 구현 클래스와 메서드(이름, 시그니처, 종류), 람다 표현식의 타입, 엔티티 클래스, **ClassLoader** |
| 크기 | 제한됨(LRU). 그래서 끝없이 커지지 않고 클래스 로더를 누수하지 않음 |
| 캐시하지 않는 것 | 바이트 opcode 자체(다시 읽기는 싸고 보관하기에는 큼) |
| 캡처 값 | **캐시하지 않음.** 쿼리가 실행될 때마다 읽어서 바인딩함 |
| 캡처한 객체에 대한 호출(`filter.minPrice`, `this.minStatus`, `LocalDateTime.of(...)`) | 쿼리가 실행될 **때마다** 애플리케이션에서 실행한 다음 파라미터 하나로 바인딩 |
| 캡처한 `var` | 쿼리가 실행될 때마다 읽음 |
| 캡처 값만 쓰는 null 가드(`lo == null \|\| ...`) | 쿼리를 만들 때 값으로 결정함. 그래서 HQL이 값에 따라 달라짐([9.8](09-kotlin-notes.md#98-captured-values) 참고) |
| 캡처 값으로 쓴 `Direction` | 바인드 값이며 매번 읽음(구조는 캐시된 상태로 유지) |
| DML | 람다 표현식 클래스마다 한 번 분석. `set()` 호출 사이의 검사는 작은 요약을 사용 |

Kotlin 람다 표현식 이름(`...$lambda$0`)은 컴파일러 버전이나 소스를 수정할 때 바뀔 수 있습니다.
문제없습니다. 캐시 키에는 클래스, 시그니처, 클래스 로더도 들어 있고, lambdaQL은 이름 형식에 의존하지 않습니다.

프로토타입으로 측정한 결과(JDK 21): 새 람다 표현식의 첫 분석에는 약 **0.2 ms**가 걸립니다.
그 뒤로 `set()` 호출이 두 개인 update는 캐시 조회, 값 추출, 검사에 약 **0.1 ~ 0.2 µs**가 들며,
200만 번 실행한 뒤에도 같습니다. 목표: 같은 람다 표현식을 1,000번 호출해도 바이트 opcode는 한 번만 읽습니다.
Hibernate도 HQL 문자열을 키로 쿼리 계획을 캐시합니다.

여러분에게 의미하는 것:

<!-- region: ManualKotlinRulesTest.kt#cache-choose -->
```kotlin
// good: one lambda, only the value changes (the lambda is analyzed once)
val byStatus = qb.from(Order::class.java).where { it.status.toInt() == status }
assertEquals("select e0 from Order e0 where e0.status = :p1", byStatus.toHql().hql())

// not possible: the shape of the query changes inside the lambda
val error = assertThrows(LambdaQLException::class.java) {
    qb.from(Order::class.java).where { if (flag) it.status.toInt() == 1 else it.isActive }
}
assertEquals("LQL-2021", error.code())

// instead: choose the lambda outside (two lambdas, each analyzed once)
val list = if (flag) {
    qb.from(Order::class.java).where { it.status.toInt() == 1 }.toList()
} else {
    qb.from(Order::class.java).where { it.isActive }.toList()
}
```

예제 코드: [`ManualKotlinRulesTest.kt`](https://github.com/lambdaql/lambdaql/blob/main/query/src/test/kotlin/org/lambdaql/query/ManualKotlinRulesTest.kt)(`cache-choose`).

<a id="109-tested-environment"></a>
## 10.9 지원 환경

| 항목 | 버전 |
|---|---|
| Kotlin | 2.x (설계는 kotlinc 1.7.22, 2.1.10, 2.2.21, 2.3.0, 2.3.21로 확인) |
| Java (JVM) | 21 이상 |
| Hibernate | 6.6 또는 7.4. HQL 확장(예: `function(...)`, `nulls first`)을 사용하므로 다른 JPA 구현체는 보장하지 않음 |
| 데이터베이스 | H2 2.3, MariaDB 10.11, MySQL 8.4, PostgreSQL 17, Oracle 23.26 (23ai) |
| Spring | Spring Boot 3.5(Spring Data JPA 3.5)와 4.1(Spring Data JPA 4.1)(Spring 모듈, [12](12-spring-data-jpa.md), [13](../13-spring-boot-versions.md)) |
| 미확인 | 2.3보다 새로운 Kotlin, Kotlin Multiplatform, SQL Server, Oracle 19c 이하(예: PL/SQL `BOOLEAN` 파라미터) |

---

[Kotlin 트랙](README.md) | 이전: [9. Kotlin 노트](09-kotlin-notes.md) | 다음: [11. 오류와 언어](../11-errors-and-languages.md) | [이 페이지의 Java 버전](../java/10-rules-and-limits.md)
