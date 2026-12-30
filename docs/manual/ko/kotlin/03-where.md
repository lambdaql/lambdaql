<a id="3-conditions-where-kotlin"></a>
# 3. 조건(`where`) (Kotlin)

[Kotlin 트랙](README.md) | [매뉴얼 홈](../README.md) | 이전: [2. 시작하기](02-getting-started.md) | 다음: [4. 정렬과 페이징](04-order-paging.md) | [이 페이지의 Java 버전](../java/03-where.md)

공통 페이지: [1. 개요](../01-overview.md) · [11. 오류와 언어](../11-errors-and-languages.md)

---

<a id="31-the-idea-in-one-sentence"></a>
## 3.1 개요

**lambdaQL 람다 표현식은 코드가 아니라 쿼리 표현식입니다.** lambdaQL은 람다 표현식을 호출하지 않고 바이트 opcode를 분석합니다.
그래서 엔티티를 다루는 부분에는 Kotlin의 실행 규칙(`===`의 객체 동일성, 컴파일러가 추가하는 null 검사)이 적용되지 않습니다.
캡처 값만으로 된 식은 Kotlin에서 먼저 계산합니다([3.4.2](#342-captured-values) 참고).
lambdaQL은 자체 규칙을 사용합니다. 이 장에서 그 규칙을 설명합니다.

lambdaQL은 람다 표현식을 쿼리로 분석하지 못하면 코드가 붙은 예외를 던집니다([3.15](#315-what-is-rejected) 참고).

<a id="32-example-entities"></a>
## 3.2 예제 엔티티

모든 예제는 예제 엔티티(Java 클래스)를 사용합니다. 자세한 내용은 [2. 시작하기](02-getting-started.md#example-entities)에 있습니다.

| 엔티티 | 이 장에서 쓰는 속성(Java 타입) |
|---|---|
| `Order` | `Long id`, `double price`, `short status`, `boolean active`(Kotlin에서 `isActive`), `String description`, `Integer cnt`, `String custName`, `LocalDateTime updateAt`, `Kind kind`, `Customer customer`, `Address address` |
| `Customer` | `int id`, `String name`, `Integer grade` |
| `Item` | `Long id`, `Order order`, `Double price`, `int qty` |
| `Coded` | `Long id`, `String code`(`@Convert`로 뒤집어 저장), `Boolean vip`(NULL 가능, `YesNoConverter`) |

`price`, `status`, `active`, `qty`는 기본형이라 NULL이 될 수 없습니다. 참조 타입 속성은 NULL일 수 있고, Kotlin에서는 플랫폼 타입입니다.
`status`는 `Short`이므로 예제는 `it.status.toInt() == 1`로 씁니다. lambdaQL은 이 변환을 무시합니다.

<a id="33-basic-form"></a>
## 3.3 기본 형태

<!-- region: ManualKotlinStartTest.kt#first-query -->
```kotlin
val q = qb.from(Order::class.java).where { it.status.toInt() == 1 && it.price > 100.0 }
assertEquals("select e0 from Order e0 where e0.status = 1 and e0.price > 100.0", q.toHql().hql())
val orders: List<Order> = q.toList()
```

`qb`는 `QueryBuilder`입니다([2. 시작하기](02-getting-started.md#create-a-querybuilder) 참고).

**데이터베이스별 SQL**

<!-- sql: to-hql -->
```sql
-- H2, MariaDB, MySQL, PostgreSQL, Oracle (same)
select …
from orders o1_0
where o1_0.status=1 and o1_0.price>100.0
```

같은 쿼리를 Java로 쓴 예제는 [이 페이지의 Java 버전](../java/03-where.md)에 있습니다.

`where()`는 여러 번 호출할 수 있습니다. 조건들은 `AND`로 결합됩니다.

<!-- region: ManualKotlinWhereTest.kt#many-where -->
```kotlin
val q = qb.from(Order::class.java)
    .where { it.status.toInt() == 1 }
    .where { it.isActive }
assertEquals("select e0 from Order e0 where e0.status = 1 and e0.active = true", q.toHql().hql())
```

**데이터베이스별 SQL**

<!-- sql: many-where -->
```sql
-- H2, MariaDB, MySQL, PostgreSQL, Oracle (same)
select …
from orders o1_0
where o1_0.status=1 and o1_0.active=true
```

**`!!`는 컴파일러를 위한 것입니다.** Kotlin 엔티티의 속성이 `Double?`처럼 nullable이면 Kotlin은 `it.price > 100.0`을 컴파일하지 않으므로 `it.price!! > 100.0`이라고 씁니다. lambdaQL은 `!!`를 무시합니다.

<!-- region: ManualKotlinWhereTest.kt#bang -->
```kotlin
// !! is only for the compiler: lambdaQL ignores it, and rows with a NULL cnt are not returned
val q = qb.from(Order::class.java).where { it.cnt!! > 1 }
assertEquals("select e0 from Order e0 where e0.cnt > 1", q.toHql().hql())
```

참고) 예시에서 `cnt` 컬럼 값이 NULL인 행은 반환되지 않습니다.

예제 코드: [`ManualKotlinStartTest.kt`](https://github.com/lambdaql/lambdaql/blob/main/query/src/test/kotlin/org/lambdaql/query/ManualKotlinStartTest.kt)(`first-query`), [`ManualKotlinWhereTest.kt`](https://github.com/lambdaql/lambdaql/blob/main/query/src/test/kotlin/org/lambdaql/query/ManualKotlinWhereTest.kt)(`many-where`, `bang`).

<a id="34-literals-and-captured-values"></a>
## 3.4 리터럴과 캡처 값

람다 표현식 안의 값은 어디에서 왔는지에 따라 HQL에 다르게 들어갑니다.
람다 표현식에 직접 쓴 상수는 **리터럴**이 되고, 람다 표현식 밖의 값과 엔티티 값 없이 계산한 값은 **바인드 파라미터**가 됩니다.

| 값 | HQL에서 | 예 |
|---|---|---|
| 람다 표현식에 직접 쓴 상수: 숫자(소수 포함), 문자열, `true`/`false`, `null`, enum 상수, `const val` | **리터럴** | `it.price > 100.0` → `e0.price > 100.0` |
| 캡처 값: 지역 `val`이나 `var`, 속성, 함수 파라미터 | **바인드 파라미터** | `it.price > minPrice` → `e0.price > :p1` |
| 계산한 값(엔티티 값을 쓰지 않는 식): `BigDecimal("1.5")`, `form.text.trim()`, `LocalDateTime.of(...)` | **바인드 파라미터** | `:p1` |

<a id="341-literals"></a>
### 3.4.1 리터럴

<!-- region: ManualKotlinWhereTest.kt#literal -->
```kotlin
// constants written in the lambda: literals in the HQL, no parameter
val q = qb.from(Order::class.java).where { it.status.toInt() == 1 && it.description == "O'Brien" }
assertEquals("select e0 from Order e0 where e0.status = 1 and e0.description = 'O''Brien'", q.toHql().hql())
assertEquals(emptyMap<String, Any>(), q.toHql().parameters())
```

- 상수는 호출할 때마다 같습니다. 그래서 SQL 문장이 바뀌지 않고, 데이터베이스는 쿼리 계획을 세울 때 값을 볼 수 있습니다.
- 문자열 안의 작은따옴표는 이스케이프됩니다(`'O''Brien'`). 사용자 입력이 아니라 클래스에 컴파일된 상수이므로 SQL 주입 위험이 없습니다.
- `const val`도 리터럴입니다. 컴파일러가 람다 표현식 안에 값을 복사하기 때문입니다.
- enum 상수는 전체 클래스 이름으로 씁니다(`e0.kind = org.lambdaql.query.Order$Kind.RUSH`). SQL에는 매핑에 맞는 저장 값이 들어갑니다(`@Enumerated(STRING)`이면 `'RUSH'`).

예제 코드: [`ManualKotlinWhereTest.kt`](https://github.com/lambdaql/lambdaql/blob/main/query/src/test/kotlin/org/lambdaql/query/ManualKotlinWhereTest.kt)(`literal`).

<a id="342-captured-values"></a>
### 3.4.2 캡처 값

<!-- region: KotlinSelectTest.kt#captured -->
```kotlin
val min = 100.0
val q = qb.from(Order::class.java).where { it.price > min && it.status.toInt() == 1 }
assertEquals("select e0 from Order e0 where e0.price > :p1 and e0.status = 1", q.toHql().hql())
```

- 람다 표현식 밖의 값은 사용자에게서 올 수 있으므로 SQL에 직접 쓰지 않고 바인드 파라미터로 보냅니다. 호출마다 값만 바뀌고 SQL 문장은 같습니다.
- 람다 표현식은 한 번 분석되고 결과는 캐시됩니다. 캡처 값은 쿼리가 실행될 때마다 새로 읽습니다.
- 정수 컬럼과 비교하는 소수 캡처 값은 결과가 바뀌지 않는 쪽으로 정수로 올리거나 내려 바인딩합니다([3.6](#36-numbers)의 "정수 컬럼과 소수 값").

지역 값 말고도 클래스의 속성, 캡처한 객체의 속성, 엔티티를 쓰지 않는 함수 호출을 쓸 수 있습니다.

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

`defaultStatus`는 쿼리를 만드는 클래스의 속성(`Short`)이고, `filter`는 캡처한 `PriceFilter` 객체입니다.

| 캡처한 것 | lambdaQL의 사용 방법 |
|---|---|
| `val`(`Long?`, `String`, ...도 마찬가지) | 바인드 파라미터 |
| `var` | 바인드 파라미터. 값은 **쿼리가 실행될 때마다** 읽음 |
| 바깥 클래스의 속성(`private`도 마찬가지) | 쿼리가 실행될 때마다 읽음 |
| `companion object`의 `val`, 최상위 `val`, `object`의 `val` | 바인드 파라미터 |
| `const val` | HQL에 리터럴로 씀 |
| 람다 표현식 안에서 캡처 변수에 쓰기(`n++`) | **거부됨** |

- 엔티티를 사용하지 않는 부분은 쿼리가 실행될 때마다 애플리케이션에서 계산하고, 그 결과를 바인딩합니다. 엔티티 부분만 SQL이 됩니다.
- 캡처 값이 `null`일 때의 동작은 [3.12.4](#3124-captured-null-values)에 있습니다.

예제 코드: [`KotlinSelectTest.kt`](https://github.com/lambdaql/lambdaql/blob/main/query/src/test/kotlin/org/lambdaql/query/KotlinSelectTest.kt)(`captured`), [`ManualKotlinWhereTest.kt`](https://github.com/lambdaql/lambdaql/blob/main/query/src/test/kotlin/org/lambdaql/query/ManualKotlinWhereTest.kt)(`captured-kinds`).

<a id="35-comparisons"></a>
## 3.5 비교

| Kotlin | HQL | 참고 |
|---|---|---|
| `it.status == 1` | `e0.status = 1` | |
| `it.status != 1` | `e0.status <> 1` | NULL 행은 반환되지 않음([3.12](#312-null-rules) 참고) |
| `it.price!! > p` | `e0.price > :p1` | `<`, `<=`, `>=`도 마찬가지 |
| `it.updateAt!! > since` | `e0.updateAt > :p1` | Kotlin에서 날짜는 `<`, `>`로 비교 |
| `it.updateAt!!.isAfter(since)` | `e0.updateAt > :p1` | `isBefore`는 `<`, `isEqual`은 `=` |
| `it.description!! < "m"` | `e0.description < 'm'` | `BigDecimal`, `LocalDate`, `BigInteger`도 마찬가지 |
| `it.status!!.compareTo(3) > 0` | `e0.status > 3` | `compareTo(..) op 0`은 `op`가 됨 |

<!-- region: KotlinTimeCompareTest.kt#is-after -->
```kotlin
val after = qb.from(Order::class.java).where { it.updateAt!!.isAfter(since) }
assertEquals("select e0 from Order e0 where e0.updateAt > :p1", after.toHql().hql())

val before = qb.from(Order::class.java).where { it.updateAt!!.isBefore(since) }
assertEquals("select e0 from Order e0 where e0.updateAt < :p1", before.toHql().hql())

val same = qb.from(Order::class.java).where { it.updateAt!!.isEqual(since) }
assertEquals("select e0 from Order e0 where e0.updateAt = :p1", same.toHql().hql())
```

nullable 컬럼과의 비교는 **SQL 의미**를 따릅니다.  
예시에서 `price`, `updateAt`, `description` 컬럼 값이 NULL인 행은 반환되지 않습니다.

예제 코드: [`KotlinTimeCompareTest.kt`](https://github.com/lambdaql/lambdaql/blob/main/query/src/test/kotlin/org/lambdaql/query/KotlinTimeCompareTest.kt)(`is-after`).

<a id="351-date-functions"></a>
### 3.5.1 날짜와 시간 함수

엔티티의 `LocalDate`, `LocalDateTime` 값에 대한 메서드는 HQL 표준 함수가 됩니다.
`where`, `select`, `groupBy`, `orderBy`, `set`에서 사용할 수 있습니다.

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

`plus`와 `minus`는 `Weeks`, `Days`, `Hours`, `Minutes`, `Seconds`를 지원합니다.
`Months`와 `Years`는 `LocalDate`에서만 지원합니다. `LocalDateTime`은 `toLocalDate().plusMonths(n)`으로 적습니다.

- `x`가 NULL이면 Kotlin에서는 `NullPointerException`이 발생하지만, SQL 함수의 결과는 NULL입니다. 그 행은 조건에 맞지 않습니다.
- `OffsetDateTime`, `ZonedDateTime`, `Instant`는 시간대에 따라 결과가 달라지므로 지원하지 않습니다(`LQL-3008`).
- `LocalDateTime`의 `plusMonths`와 `plusYears`(`minus` 포함)는 지원하지 않습니다(`LQL-3008`). Oracle용 Hibernate SQL이 시각을 `00:00`으로 바꾸기 때문입니다(실측). 비교에서는 값 쪽에서 월을 계산합니다.
- `toLocalTime()`, `dayOfWeek`, `dayOfYear`, `nano`는 지원하지 않습니다(`LQL-3008`).

**인덱스.** `where`에서 컬럼에 날짜 함수를 적용하면 그 컬럼의 일반 인덱스를 사용할 수 없습니다.
lambdaQL은 `LQL-5001`을 `WARN` 수준으로 기록하고, `SargableMode.STRICT`에서는 분석이 실패합니다(`LQL-3066`).
연도나 월로 행을 고를 때는 범위 조건(`it.updateAt!! >= from && it.updateAt!! < to`)을, 날짜를 더할 때는 값 쪽의 계산(`it.updateAt!! < now.minusDays(30)`)을 권합니다.

예제 코드: [`KotlinCalculationTest.kt`](https://github.com/lambdaql/lambdaql/blob/main/query/src/test/kotlin/org/lambdaql/query/KotlinCalculationTest.kt)(`date`).

<a id="36-numbers"></a>
## 3.6 숫자

**산술.** `+`, `-`, `*`, `/`, 단항 `-`를 지원합니다. `%`는 `mod`로 씁니다.
`/`도 쓸 수 있지만, 컬럼이 들어간 정수 `/`는 피하십시오.   
SQL에서 계산하므로 컬럼 쪽 `/`의 결과는 데이터베이스를 따릅니다(MariaDB는 `5/2 = 2.5`, Kotlin은 `2`). lambdaQL은 결과를 맞추지 않고 `/`를 그대로 씁니다.
캡처 값끼리의 계산(아래의 `n / 2.0`)은 쿼리 전에 Kotlin 코드에서 하므로 결과 차이가 없습니다.

아래 예의 `cnt`는 `Order`의 정수 컬럼(`Integer cnt`)입니다.

**컬럼에 대한 산술과 인덱스**. `it.cnt * 2 > n`처럼 컬럼에 산술을 걸면 인덱스를 쓸 수 없습니다. lambdaQL은 `LQL-5012`를 `WARN` 수준으로 기록하고, `SargableMode.STRICT`에서는 분석이 실패합니다(`LQL-3066`).
값 쪽으로 옮길 때는 `it.cnt > n / 2.0`처럼 소수로 나누십시오.   
정수 나눗셈 `n / 2`는 소수 부분을 버리므로 `>=`, `=`, `<`와 음수 `n`에서 다른 행을 냅니다. 자세한 내용은 [10.2](10-rules-and-limits.md#db-functions-on-a-column)를 참고하십시오.

**정수 컬럼과 소수 값**. 정수 컬럼을 소수 값과 비교하면 lambdaQL은 값을 적은 그대로 비교합니다. 반올림이나 값 제외는 하지 않습니다.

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

- 람다 표현식에 적은 상수는 리터럴로 남습니다(`e0.cnt >= 2.5`).
- 캡처 값은 바인드 파라미터로 보내되, 결과가 바뀌지 않는 쪽으로 정수로 올리거나 내립니다. `>=`와 `<`는 올림, `>`와 `<=`는 내림입니다. `cnt >= 2.5`는 `cnt >= :p1`(값 3)이 됩니다.
- 정수 계산식과 집계(`it.cnt * 2`, `Agg.count()`)를 소수 캡처 값과 비교하면 계산식을 `Double`로 변환합니다(`cast((e0.cnt * 2) as Double) > :p1`). 값이 바뀌어도 HQL은 같습니다.
- `=`는 맞는 행이 없고(`1=0`), `<>`는 값이 있는 모든 행입니다(`cnt is not null`). 컬럼 타입의 범위를 벗어난 값(`1e20`)도 결과가 정해진 조건이 됩니다.
- IN 목록에서 정수가 아닌 요소는 맞을 수 없으므로 뺍니다.
- 결과 행은 데이터베이스가 그 값과 직접 비교한 결과와 같습니다. 값이 바뀌어도 SQL 문장은 같으므로 쿼리 계획 캐시를 그대로 씁니다.

**부동소수점:** `Float`/`Double` 컬럼에 대해 lambdaQL은 Kotlin과 비트 단위까지 같은 결과를 약속하지 않습니다.
캡처한 `NaN`이나 `Infinity` 값은 쿼리가 실행될 때 거부됩니다.

예제 코드: [`ManualKotlinWhereTest.kt`](https://github.com/lambdaql/lambdaql/blob/main/query/src/test/kotlin/org/lambdaql/query/ManualKotlinWhereTest.kt)(`whole-number`).

<a id="361-bigdecimal"></a>
### 3.6.1 `BigDecimal` 계산

`BigDecimal`의 연산자는 SQL 연산자가 됩니다.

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
| `n.toBigDecimal()`(`Int`, `Long`) | `cast(n as BigDecimal)`. 다른 쪽이 소수이면 `n` |
| `a.toDouble()` | `cast(a as Double)` |

- 계산에 사용하는 캡처 값은 `cast(:p1 as BigDecimal(38,10))`으로 씁니다. 타입을 적지 않으면 데이터베이스가 값을 옆 컬럼의 자릿수로 줄일 수 있습니다. `numeric(12,2)` 컬럼 옆의 `1.001`이 `1.00`이 되는 경우입니다.
- 소수 자릿수가 10을 넘거나 정수 자릿수가 28을 넘는 캡처 값은 값 그대로 리터럴로 씁니다. 이 경우 값마다 SQL 문장이 달라집니다.
- 결과의 소수 자릿수(scale)는 데이터베이스가 정합니다. 결과를 비교할 때는 `compareTo`를 사용합니다.
- `/`, `%`, `setScale`, `toInt()`, `Double.toBigDecimal()`은 지원하지 않습니다(`LQL-3008`).

예제 코드: [`KotlinCalculationTest.kt`](https://github.com/lambdaql/lambdaql/blob/main/query/src/test/kotlin/org/lambdaql/query/KotlinCalculationTest.kt)(`decimal`).

<a id="37-strings"></a>
## 3.7 문자열

- 문자열에 대한 `==`와 `equals`는 **데이터베이스 콜레이션**을 사용합니다.
  - MariaDB의 `_ci` 콜레이션은 대소문자와 끝의 공백을 무시합니다.
  - Oracle은 `''`(빈 문자열)을 NULL로 저장합니다. 그래서 Oracle에서 `it.description == ""`는 Kotlin과 다르게 동작합니다.
**`startsWith`, `endsWith`, `contains`**는 `like`가 됩니다. 검색어 안의 `%`와 `_`는 와일드카드가 아니라 글자 그대로 찾습니다.

<!-- region: KotlinLikeTest.kt#like -->
```kotlin
// % and _ in the text are not wildcards: only "50%_off sale" matches, not "50x off"
val starts = qb.from(Order::class.java).where { it.description.startsWith(p) }
assertEquals("select e0 from Order e0 where e0.description like :p1 escape '!'", starts.toHql().hql())
// ignoreCase = true: both sides in lower case
val any = qb.from(Order::class.java).where { it.description.contains("all", ignoreCase = true) }
assertEquals("select e0 from Order e0 where lower(e0.description) like '%all%' escape '!'", any.toHql().hql())
```

- 상수는 HQL에 그대로 쓰고, 캡처 값은 바인드 파라미터가 됩니다.
- `ignoreCase = true`는 양쪽을 `lower(...)`로 바꿉니다. 컬럼의 일반 인덱스를 쓰지 못하므로 `WARN` 수준 `LQL-5013`을 기록합니다.
- `endsWith`와 `contains`는 패턴 앞이 `%`이므로 컬럼의 일반 인덱스를 쓰지 못합니다.
- MariaDB와 MySQL은 기본 콜레이션에서 `like`가 대소문자를 구분하지 않습니다. 그래서 Kotlin의 `startsWith`와 결과가 다를 수 있습니다.
- 검색어로 쓴 캡처 값이 `null`이면 오류입니다(`LQL-4047`).
- `lowercase()`, `trim()`, 문자열 템플릿 같은 함수는 SQL 함수가 됩니다([3.7.1](#371-string-functions)).
- 같은 의미의 SQL 함수가 없는 함수(`padStart()` 등)는 거부됩니다(`LQL-3008`).

<!-- region: ManualKotlinWhereTest.kt#string-rejected -->
```kotlin
// a string function that has no SQL function of the same meaning is not translated
val f = assertThrows<LambdaQLException> {
    qb.from(Order::class.java).where { it.description!!.padStart(5) == "a" }.toHql()
}
assertTrue(f.message!!.startsWith("[LQL-3008]"))
```

예제 코드: [`ManualKotlinWhereTest.kt`](https://github.com/lambdaql/lambdaql/blob/main/query/src/test/kotlin/org/lambdaql/query/ManualKotlinWhereTest.kt)(`string-rejected`), [`KotlinLikeTest.kt`](https://github.com/lambdaql/lambdaql/blob/main/query/src/test/kotlin/org/lambdaql/query/KotlinLikeTest.kt)(`like`).

<a id="371-string-functions"></a>
### 3.7.1 문자열 함수

엔티티 값에 대한 문자열 함수는 HQL 표준 함수가 됩니다.

<!-- region: KotlinStringFunctionTest.kt#lowercase -->
```kotlin
val q = qb.from(Order::class.java).where { it.description?.lowercase() == "park" }
assertEquals("select e0 from Order e0 where lower(e0.description) = 'park'", q.toHql().hql())
```

| Kotlin | HQL |
|---|---|
| `lowercase()`, `uppercase()` | `lower(x)`, `upper(x)` |
| `trim()` | `trim(x)` |
| `length` | `length(x)` |
| `isEmpty()` | `length(x) = 0` |
| `isNullOrEmpty()` | `x is null or length(x) = 0` |
| `isBlank()` | `length(trim(x)) = 0` |
| `isNullOrBlank()` | `x is null or length(trim(x)) = 0` |
| `equals(s, ignoreCase = true)` | `lower(x) = lower(s)` |
| `substring(a)`, `substring(a, b)` | `substring(x, a + 1)`, `substring(x, a + 1, b - a)` |
| `indexOf(s)` | `locate(s, x) - 1` |
| `replace(a, b)` | `replace(x, a, b)` |
| `+`, 문자열 템플릿 | `concat(...)` |

<!-- region: KotlinStringFunctionTest.kt#trim-length -->
```kotlin
val trimmed = qb.from(Order::class.java).where { it.description?.trim() == "Kim" }
assertEquals("select e0 from Order e0 where trim(e0.description) = 'Kim'", trimmed.toHql().hql())

val longer = qb.from(Order::class.java).where { it.description!!.length > 3 }
assertEquals("select e0 from Order e0 where length(e0.description) > 3", longer.toHql().hql())
```

**데이터베이스별 SQL**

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

**데이터베이스별 SQL**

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

Kotlin은 위치를 0부터, SQL은 1부터 셉니다. lambdaQL이 위치를 1씩 옮깁니다.

<!-- region: KotlinStringFunctionTest.kt#substring-index-replace -->
```kotlin
val head = qb.from(Order::class.java).where { it.description!!.substring(0, 3) == "lee" }
assertEquals("select e0 from Order e0 where substring(e0.description, 1, 3) = 'lee'", head.toHql().hql())

val dash = qb.from(Order::class.java).where { it.description!!.indexOf("-") == 3 }
assertEquals("select e0 from Order e0 where (locate('-', e0.description) - 1) = 3", dash.toHql().hql())

val replaced = qb.from(Order::class.java).where { it.description!!.replace("-", "_") == "lee_01" }
assertEquals("select e0 from Order e0 where replace(e0.description, '-', '_') = 'lee_01'", replaced.toHql().hql())
```

**데이터베이스별 SQL**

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

문자열 템플릿과 `+`는 `concat(...)`이 됩니다. 문자열이 아닌 값은 `str(x)`로 바꿉니다.

<!-- region: KotlinStringFunctionTest.kt#template -->
```kotlin
val prefix = "A-"
val q = qb.from(Order::class.java).where { "$prefix${it.description}!" == "A-PARK!" }
assertEquals("select e0 from Order e0 where concat(:p1, e0.description, '!') = 'A-PARK!'", q.toHql().hql())

val labels = qb.from(Order::class.java).where { it.status.toInt() == 2 }.select { it.description + "#" + it.status }
assertEquals("select concat(e0.description, '#', str(e0.status)) from Order e0 where e0.status = 2", labels.toHql().hql())
```

**데이터베이스별 SQL**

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

캡처 값만 쓰는 템플릿은 Kotlin에서 문자열을 만들어 바인딩합니다.

<!-- region: KotlinStringFunctionTest.kt#template-captured -->
```kotlin
// only captured values: the text is made in Kotlin and bound
val a = "lee"
val b = "01"
val q = qb.from(Order::class.java).where { "$a-$b" == it.description }
assertEquals("select e0 from Order e0 where e0.description = :p1", q.toHql().hql())
```

문자열 함수는 `select`, 정렬 키, `set` 값에도 쓸 수 있습니다.

<!-- region: KotlinStringFunctionTest.kt#select-sort-set -->
```kotlin
val upper = qb.from(Order::class.java).where { it.status.toInt() == 2 }.select { it.description?.uppercase() }
assertEquals("select upper(e0.description) from Order e0 where e0.status = 2", upper.toHql().hql())

val sorted = qb.from(Order::class.java).orderBy { asc(it.description?.length).asc(it.id) }
assertEquals("select e0 from Order e0 order by length(e0.description) asc nulls first, e0.id asc", sorted.toHql().hql())

val trim = qb.update(Order::class.java).set { it.description = it.description?.trim() }.all()
assertEquals("update Order e0 set e0.description = trim(e0.description)", trim.toHql().hql())
```

Kotlin과 결과가 다른 경우:

- 텍스트가 NULL이면 SQL 함수는 NULL을 냅니다. 그 행은 조건에 맞지 않습니다.
- 템플릿이나 `+`에 NULL이 들어가면 Kotlin은 `"null"`을, SQL은 NULL을 냅니다. Oracle은 NULL을 빈 문자열처럼 이어 붙입니다.
- `equals(s, ignoreCase = true)`에서 양쪽이 모두 `null`이면 Kotlin은 `true`이지만, SQL에서는 맞는 행이 없습니다.
- `substring`의 범위가 텍스트 길이를 넘으면 Kotlin은 예외를 던지지만, SQL은 있는 만큼만 돌려줍니다.
- Kotlin의 `trim()`과 `isBlank()`는 유니코드 공백 문자를 모두 지우지만, SQL `trim`은 공백만 지웁니다.
- 길이는 Kotlin에서 UTF-16 단위이고, DB에서는 문자 수입니다(MySQL, MariaDB, PostgreSQL은 `character_length`, Oracle은 `length`로 실행됨). 이모지 같은 보충 문자에서 값이 다를 수 있습니다.
- 대소문자 변환과 비교는 DB 규칙과 콜레이션을 따릅니다.
- Oracle은 `''`를 NULL로 저장하므로 Oracle에서 `isEmpty()`와 `isBlank()`에 맞는 행이 없습니다.

`where`에서 컬럼을 함수로 감싸면 그 컬럼의 일반 인덱스를 쓸 수 없습니다.
lambdaQL은 이 경우 `LQL-5001`을 `WARN` 수준으로 기록하고, `SargableMode.STRICT`에서는 분석을 실패시킵니다.
Oracle과 PostgreSQL에 같은 식의 함수 기반 인덱스(`lower(description)`)가 있으면 기록하지 않습니다.

예제 코드: [`KotlinStringFunctionTest.kt`](https://github.com/lambdaql/lambdaql/blob/main/query/src/test/kotlin/org/lambdaql/query/KotlinStringFunctionTest.kt)(`lowercase`, `trim-length`, `empty-blank`, `ignore-case`, `substring-index-replace`, `template`, `template-captured`, `select-sort-set`).

<a id="38-boolean-columns"></a>
## 3.8 boolean 컬럼

`Order`의 `active`는 기본형 `boolean`입니다(NULL이 아님, Kotlin 속성 이름 `isActive`).
`vip`이 나오는 행은 `Coded`의 NULL이 될 수 있는 `Boolean vip` 컬럼입니다.

| Kotlin | HQL | NULL 행 |
|---|---|---|
| `it.isActive` | `e0.active = true` | –(NULL이 아님) |
| `it.vip == true` | `e0.vip = true` | 반환 안 됨 |
| `it.vip != true` | `e0.vip <> true` | **반환 안 됨**(SQL 의미. Kotlin이라면 반환) |
| `it.vip == false` | `e0.vip = false` | 반환 안 됨(NULL은 false가 아님) |
| `it.vip ?: false` | `e0.vip is not null and e0.vip = true` | 반환 안 됨 |
| `!(it.vip ?: false)` | `e0.vip is null or e0.vip = false` | **반환됨** |

참고:

- lambdaQL은 `is not true`나 `coalesce(flag, false)`를 사용하지 않습니다. Oracle에서 실패합니다(ORA-00932).
- 더 큰 조건의 부정은 항상 `not (...)`로 씁니다. lambdaQL은 조건을 `(...) = false`나 `(...) is null`로 감싸지 않습니다. Oracle 23이 `WHERE`에서 이를 잘못 평가하기 때문입니다.
- `it.vip ?: false`는 **조건 안에서는** 괜찮습니다. 값이나 정렬 키로 쓰면 거부됩니다.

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

예제 코드: [`ManualKotlinWhereTest.kt`](https://github.com/lambdaql/lambdaql/blob/main/query/src/test/kotlin/org/lambdaql/query/ManualKotlinWhereTest.kt)(`nullable-boolean`).

<a id="39-collections-in"></a>
## 3.9 컬렉션(`IN`)

컬렉션을 람다 표현식 **밖에서** 만들고 `in`을 사용하십시오.

<!-- region: ManualKotlinWhereTest.kt#in-ids -->
```kotlin
val ids = seeded.toList()        // two order ids, built outside the lambda

val inList = qb.from(Order::class.java).where { it.id in ids }
assertEquals("select e0 from Order e0 where e0.id in (:p1)", inList.toHql().hql())

val notInList = qb.from(Order::class.java).where { it.id !in ids }
assertEquals("select e0 from Order e0 where e0.id not in (:p1)", notInList.toHql().hql())
```

`seeded`는 미리 저장한 주문의 id 두 개입니다.

**데이터베이스별 SQL**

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

`statuses`는 캡처한 `listOf<Short>(1, 3)`입니다.

`!in`은 `not in`이 됩니다.  
값이 NULL인 행은 `not in`에 일치하지 않으며, lambdaQL은 `LQL-5009`를 `DEBUG` 수준으로 기록합니다. Kotlin의 `!in`은 NULL 값에 대해 true이므로, 이런 행을 유지하려면 `it.description == null || it.description !in descs`처럼 null 검사를 작성하십시오.

| 경우 | 결과 |
|---|---|
| 컬렉션이 캡처한 `List`, `Set` 또는 다른 `Collection` | 지원 |
| 캡처한 배열(`Array<Short>`, `IntArray` 등) | 지원 |
| 컬렉션에 `null` 요소가 있음 | 쿼리가 실행될 때 예외 |
| 빈 컬렉션 | `in`은 FALSE, `!in`은 TRUE(Hibernate는 `1=0` / `1=1`을 씀). `!!`나 표시 없이 연관을 거치는 경로의 `!in`은 연관이 있는 행만 남김(`e0.customer is not null`) |
| 요소 1,500개 | H2, MariaDB, Oracle 23ai에서 문장 하나로 동작함(이전 Oracle 버전은 1,000개 제한이 있음. 미검증) |
| 컬렉션이 엔티티 컬렉션: `item in it.items` | **거부됨**. `exists()` 서브쿼리를 사용하십시오([5. 서브쿼리](05-subquery.md)) |
| 람다 표현식 안에서 만든 컬렉션과 배열: `it.cnt in listOf(1, 2)`, `setOf(...)`, `arrayOf(...)`, `intArrayOf(...)` | 지원. 캡처한 컬렉션처럼 쿼리가 실행될 때 Kotlin에서 만들어 바인딩 |

람다 표현식 안에서 만든 컬렉션도 캡처한 컬렉션과 같은 SQL이 됩니다.

<!-- region: KotlinInListTest.kt#in-made-in-lambda -->
```kotlin
// a collection made in the lambda is computed in Kotlin and bound like a captured collection
val list = qb.from(Order::class.java).where { it.cnt in listOf(1, 2) }
assertEquals("select e0 from Order e0 where e0.cnt in (:p1)", list.toHql().hql())

val notIn = qb.from(Order::class.java).where { it.description !in setOf("a", "b") }
assertEquals("select e0 from Order e0 where e0.description not in (:p1)", notIn.toHql().hql())
```

배열도 컬렉션처럼 씁니다.

<!-- region: KotlinInListTest.kt#in-array -->
```kotlin
// an array works like a collection: captured, or made in the lambda
val captured = qb.from(Order::class.java).where { it.status in codes }
assertEquals("select e0 from Order e0 where e0.status in (:p1)", captured.toHql().hql())

val made = qb.from(Order::class.java).where { it.description in arrayOf("a", "c") }
assertEquals("select e0 from Order e0 where e0.description in (:p1)", made.toHql().hql())
```

Kotlin에는 범위(`it.status in 1..5`)와 상수를 사용한 `when`도 있습니다. [3.9.1](#391-ranges)와 [3.11.1](#3111-when)를 참고하십시오.

예제 코드: [`ManualKotlinWhereTest.kt`](https://github.com/lambdaql/lambdaql/blob/main/query/src/test/kotlin/org/lambdaql/query/ManualKotlinWhereTest.kt)(`in-ids`), [`KotlinSelectTest.kt`](https://github.com/lambdaql/lambdaql/blob/main/query/src/test/kotlin/org/lambdaql/query/KotlinSelectTest.kt)(`in`), [`KotlinInListTest.kt`](https://github.com/lambdaql/lambdaql/blob/main/query/src/test/kotlin/org/lambdaql/query/KotlinInListTest.kt)(`in-made-in-lambda`, `in-array`).

<a id="391-ranges"></a>
### 3.9.1 범위(`in a..b`)

Kotlin 컴파일러는 NULL이 될 수 없는 숫자와 문자열 대상의 범위를 비교 두 개로 컴파일합니다. lambdaQL은 그 비교를 그대로 씁니다(`between`이 아님).
상한이 상수인 `a..b`는 컴파일러가 `< b+1`로 바꿉니다. 예를 들어 `in 1..2`는 `e0.status < 3`이 됩니다.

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

| 범위 형태 | 지원 |
|---|---|
| `a..b`, `a until b`, `a..<b`(`Int`, `Double`, `String` 대상) | 예. 비교 두 개 |
| `!in` | 예. 비교를 뒤집어 `or`로 이음 |
| 캡처 값 경계(`lo..hi`) | 예. 바인드 파라미터 |
| 날짜·시간과 그 밖의 `Comparable` 범위(`LocalDate`, `LocalDateTime`, `BigDecimal`), 캡처한 범위(`val period = from..to`) | 예. 비교 두 개 |
| nullable 대상(`Int?`, `?.`로 얻은 값) | 예. Kotlin이 쓴 null 검사를 포함(`x is not null and …`) |
| `downTo`, `step` | 예. 값을 펼쳐 `in (:p1)`로 바인딩 |

**NULL일 수 있는 대상.** Java 엔티티의 `Integer` 속성(`cnt`)은 플랫폼 타입이라 컴파일러가 비교 두 개로 컴파일합니다. lambdaQL은 null 가드를 추가하지 **않습니다**.
`?.`로 얻은 `Int?` 대상에는 Kotlin이 null 검사를 써 넣으므로, `in`과 `!in` 모두 Kotlin과 같은 결과가 나옵니다. `null !in 1..5`는 참이므로 `!in`에서는 고객이 없거나 등급이 NULL인 주문도 결과에 나옵니다.

참고) 예시에서 `cnt` 컬럼 값이 NULL인 행은 반환되지 않습니다.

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

**날짜와 시간의 범위.** `LocalDate`, `LocalDateTime` 같은 범위도 비교 두 개가 됩니다. `..<`는 끝을 뺍니다.
캡처한 범위는 쿼리가 실행될 때 양 끝을 읽어 바인딩합니다.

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

시간 범위는 끝을 빼는 `from..<to`를 권합니다. `from..to`로 하루나 한 달을 고르면 끝 시각의 소수 초가 빠질 수 있습니다.

`it.updateAt.isBetween(from, to)` 같은 확장 함수가 필요하면 `inline`으로 직접 만드십시오. `inline` 함수의 본문은 람다 표현식의 일부로 읽힙니다.

<!-- region: KotlinTimeCompareTest.kt#own-extension -->
```kotlin
// your own inline extension: its body is read as part of the lambda (the compiler writes two compareTo calls)
val own = qb.from(Order::class.java).where { it.updateAt.isBetween(from, to) }
assertEquals("select e0 from Order e0 where e0.updateAt >= :p1 and e0.updateAt <= :p2", own.toHql().hql())
```

예제 코드: [`ManualKotlinWhereTest.kt`](https://github.com/lambdaql/lambdaql/blob/main/query/src/test/kotlin/org/lambdaql/query/ManualKotlinWhereTest.kt)(`ranges`, `range-nullable`), [`KotlinTimeCompareTest.kt`](https://github.com/lambdaql/lambdaql/blob/main/query/src/test/kotlin/org/lambdaql/query/KotlinTimeCompareTest.kt)(`range`, `own-extension`).

<a id="310-and-or-not"></a>
## 3.10 AND, OR, NOT

| Kotlin | HQL |
|---|---|
| `a && b` | `a and b` |
| `a \|\| b` | `a or b` |
| `!a` | `not (a)` |
| 괄호 | 필요한 만큼 유지 |

<!-- region: ManualKotlinWhereTest.kt#and-or-not -->
```kotlin
val both = qb.from(Order::class.java).where { (it.status.toInt() == 1 || it.isActive) && it.price > minPrice }
assertEquals("select e0 from Order e0 where (e0.status = 1 or e0.active = true) and e0.price > :p1", both.toHql().hql())

// the compiler moves the ! inside (De Morgan): the rows are the same
val not = qb.from(Order::class.java).where { !(it.status.toInt() == 1 && it.price > minPrice) }
assertEquals("select e0 from Order e0 where e0.status <> 1 or e0.price <= :p1", not.toHql().hql())
```

규칙:

- 결과는 **SQL 3값 논리**(TRUE / FALSE / UNKNOWN)를 따릅니다. lambdaQL은 이 방식이 H2, MariaDB, Oracle에서 같은 행을 반환하는지 확인했습니다.
- 컴파일러는 가끔 `!`의 위치를 옮깁니다(드 모르간, `!(x > y)`를 `x <= y`로). 그래도 결과는 바뀌지 않습니다.
- lambdaQL은 **조건을 단순화하지 않습니다**. `it.price!! > p || it.price!! <= p`라고 쓰면 쓴 그대로 보냅니다.
- `&&`와 `||`를 사용하십시오. 중위 함수 `and`, `or`, `xor`는 거부됩니다(단락 평가를 하지 않음).

참고) 예시에서 `price` 컬럼 값이 NULL인 행은 반환되지 않습니다.

**`true`/`false`를 내는 `if`와 `when`.** 다음의 짧은 형태만 허용합니다. 각각 `AND`, `OR`와 같습니다.

| Kotlin | 같은 의미 |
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

캡처 값과 상수만으로 값을 고르는 `if`(`it.status.toInt() == (if (flag) 1 else 2)`)는 쿼리를 실행할 때 Kotlin에서 계산해 바인드 파라미터로 넘깁니다.
엔티티 값으로 값을 고르는 `if`와 `when`은 SQL `case when … end`가 됩니다([3.11](#311-values-chosen-by-a-condition) 참고).
그 밖의 boolean `if (c) x else y`는 거부됩니다.

<!-- region: ManualKotlinWhereTest.kt#value-before -->
```kotlin
// an if of captured values and constants: computed in Kotlin, bound as :p1
val q = qb.from(Order::class.java).where { it.status.toInt() == (if (flag) 1 else 2) }
assertEquals("select e0 from Order e0 where e0.status = :p1", q.toHql().hql())

// an if that reads the entity becomes case when
val c = qb.from(Order::class.java).where { it.status.toInt() == (if (it.isActive) 1 else 2) }
assertEquals("select e0 from Order e0 where e0.status = case when e0.active = true then 1 else 2 end", c.toHql().hql())
```

예제 코드: [`ManualKotlinWhereTest.kt`](https://github.com/lambdaql/lambdaql/blob/main/query/src/test/kotlin/org/lambdaql/query/ManualKotlinWhereTest.kt)(`and-or-not`, `if-when`, `value-before`).

<a id="311-values-chosen-by-a-condition"></a>
## 3.11 조건으로 고르는 값(`case when`)

엔티티 값으로 값을 고르는 `if (c) x else y`, `if … else if … else`, 대상이 없는 `when { }`은 SQL `case when … end` 식 하나가 됩니다.
조건에는 `&&`, `||`, `!`를 섞어 쓸 수 있습니다.

`select`의 조회 값([6.2](06-select-group.md#values-chosen-by-a-condition)), `groupBy` 키([6.5](06-select-group.md#keys-chosen-by-a-condition)), 정렬 키([4.5](04-order-paging.md#45-what-a-sort-key-can-be)), `update`의 대입 값([7.7](07-dml.md#77-kotlin-notes-for-dml))에도 같은 형태를 쓸 수 있습니다.

<!-- region: KotlinCaseWhenTest.kt#case-where -->
```kotlin
val q = qb.from(Order::class.java).where { it.status.toInt() == if (it.isActive) 1 else 2 }
assertEquals("select e0 from Order e0 where e0.status = case when e0.active = true then 1 else 2 end", q.toHql().hql())
```

규칙:

- `case`는 분기를 위에서부터 차례로 검사합니다. 그래서 두 번째 이후 분기의 조건은 람다 표현식에 쓴 조건 그대로입니다.
- `where`에서 비교하는 `case`는 행마다 계산되므로, 데이터베이스는 그 안의 컬럼 인덱스를 쓰지 못합니다. lambdaQL은 이때 `WARN` 수준으로 `LQL-5013`을 기록합니다.
- 대상이 있는 `when (x)`는 [3.11.1](#3111-when)의 규칙을 따릅니다. `takeIf`는 지원하지 않습니다.

예제 코드: [`KotlinCaseWhenTest.kt`](https://github.com/lambdaql/lambdaql/blob/main/query/src/test/kotlin/org/lambdaql/query/KotlinCaseWhenTest.kt)(`case-where`).

<a id="3111-when"></a>
### 3.11.1 `when`

`when`은 **조건으로서** 지원합니다. 모든 분기는 `true`나 `false`(또는 조건)로 끝나야 합니다.
lambdaQL은 이를 비교, `OR`, `AND`로 바꿉니다.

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

참고) 예시에서 `description`, `status` 컬럼 값이 NULL인 행은 반환되지 않습니다. Kotlin 코드를 실행하면 `else`로 갑니다.

컴파일러가 `when`을 `switch`로 컴파일하면 아직 지원하지 않습니다(`LQL-2010`). 상수가 두 개 이상인 `Int` 대상, 상수가 세 개 이상인 `String` 대상이 이에 해당합니다. enum 대상도 지원하지 않습니다.
이런 조건은 `||`로 이은 비교나 캡처한 컬렉션의 `in`([3.9](#39-collections-in))으로 쓰십시오.
엔티티 값으로 값을 고르는 대상 없는 `when { }`은 `case when`이 됩니다([3.11](#311-values-chosen-by-a-condition) 참고).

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

대신 `&&`와 `||`로 조건을 작성하십시오.

예제 코드: [`ManualKotlinWhereTest.kt`](https://github.com/lambdaql/lambdaql/blob/main/query/src/test/kotlin/org/lambdaql/query/ManualKotlinWhereTest.kt)(`when`, `when-rejected`).

<a id="312-null-rules"></a>
## 3.12 NULL 규칙

가장 중요한 부분입니다. 단순한 원칙 세 가지가 있습니다.

1. **null 검사를 직접 작성한 곳에서는 lambdaQL이 그 검사를 사용합니다.** (`== null`, `!= null`, `?.`, `?:`)
2. **작성하지 않은 곳에서는 lambdaQL이 SQL 의미를 사용합니다.** 컬럼이 NULL이면 비교는 UNKNOWN이 되고 행은 반환되지 않습니다.
   엔티티 값 사이의 `==`, `!=`에도 같은 규칙을 적용합니다.
   결과가 Kotlin과 다를 수 있으면 lambdaQL은 `LQL-5009`를 `DEBUG` 수준으로 기록합니다.
3. **캡처 값은 먼저 계산하고, 비교는 역시 SQL 의미를 따릅니다.** 캡처 값 `null`은 NULL로 바인딩되므로 `= :p1`과 `<> :p1`은 어떤 행에도 일치하지 않습니다.
   이 경우 lambdaQL은 실행 시점에 `LQL-4045`를 `WARN` 수준으로 기록합니다. NULL을 찾으려면 `x == null`이라고 쓰십시오(`is null`이 됨).
   캡처 값에 메서드를 호출하는 식(`text.trim()`, 다른 기본형으로 바꾸는 `min.toInt()` 등)은 먼저 계산하므로 `null`이면 Kotlin처럼 예외(`LQL-4012`)를 던집니다.
   캡처 값의 `!!`와 자기 기본형으로의 언박싱(`min!!`)은 실행하지 않습니다. `null`이면 NULL을 바인딩하고 `LQL-4045`를 `DEBUG` 수준으로 기록합니다.

Kotlin 컴파일러는 바이트 opcode에 **숨겨진** null 검사를 추가합니다(예: 캡처한 `id: Long`과 비교하는 `it.id == id`). 소스 코드에 있는 null 검사만 의미가 있습니다. [3.12.2](#3122--compares-values)를 참고하십시오.

<a id="3121-rule-table"></a>
### 3.12.1 규칙 표

| # | Kotlin 형태 | HQL | NULL 동작 |
|---|---|---|---|
| R12 | NULL이 될 수 없는 컬럼과 non-null 값: `it.id == id`(`id: Long`) | `e0.id = :p1` | 컴파일러가 추가한 null 검사를 지움 |
| R1 | 크기 비교: `it.price > p`, `it.cnt!! > 1` | `e0.price > :p1`, `e0.cnt > 1` | SQL 의미 |
| R11 | nullable 컬럼과 nullable 캡처 값: `it.cnt == n`(`n: Int?`), `it.description == text`(`String?`), enum `==` | `e0.cnt = :p1` | 값 비교. 컬럼이 NULL이면 행이 반환되지 않음. 캡처 값 `null`: 일치하는 행 없음(`LQL-4045`) |
| R11 | `it.cnt != c` | `e0.cnt <> :p1` | SQL 의미. 컬럼이 NULL이면 행이 반환되지 **않음**(Kotlin이라면 반환). 캡처 값 `null`: 일치하는 행 없음(`LQL-4045`) |
| R11 | 엔티티 값 두 개: `it.description == it.custName` | `e0.description = e0.custName` | SQL 의미. 어느 한쪽이 NULL이면 행이 반환되지 않음(NULL과 NULL도 마찬가지) |
| R3 | `x == null`, `x != null` | `x is null`, `x is not null` | |
| R17 | `===`, `!==` | `==`, `!=`와 같음 | 객체 동일성이 아니라 값 비교 |
| R9 | 캡처 값 | 바인드 파라미터 | [3.12.4](#3124-captured-null-values) 참고 |

<a id="3122--compares-values"></a>
### 3.12.2 `==`는 값을 비교

Kotlin의 `==`는 원래 값을 비교합니다. lambdaQL에서는 `===`도 **값**을 비교합니다.
쿼리에는 객체 동일성이 없습니다. 값이 같은 서로 다른 두 `Long` 박스는 같습니다.

<!-- region: ManualKotlinWhereTest.kt#captured-eq -->
```kotlin
val n: Int? = 3
val q = qb.from(Order::class.java).where { it.cnt == n }
assertEquals("select e0 from Order e0 where e0.cnt = :p1", q.toHql().hql())

// a captured null matches no row: "= NULL" is never true (WARN LQL-4045)
val none: Int? = null
assertEquals(0, qb.from(Order::class.java).where { it.cnt == none }.toList().size)
```

`cnt`가 NULL인 행을 찾으려면 null 검사를 작성하십시오. `it.cnt == null`은 `e0.cnt is null`이 됩니다.

컬럼을 함수로 감싸지 않으므로 데이터베이스는 인덱스를 사용할 수 있습니다([10.2](10-rules-and-limits.md#102-sargable-rule-index-friendly-sql) 참고).

<!-- region: ManualKotlinWhereTest.kt#string-eq -->
```kotlin
val eq = qb.from(Order::class.java).where { it.description == text }
assertEquals("select e0 from Order e0 where e0.description = :p1", eq.toHql().hql())

// a NULL description matches neither = nor <> (SQL meaning)
val ne = qb.from(Order::class.java).where { it.description != text }
assertEquals("select e0 from Order e0 where e0.description <> :p1", ne.toHql().hql())
```

**NULL이 될 수 없는 컬럼: `it.id == id`.** 예제 엔티티의 `id`는 `Long`이고 Kotlin에서는 플랫폼 타입입니다. Kotlin은 `it.id == id`(캡처한 `id: Long`)를 null 검사와 비교로 컴파일합니다.

이 바이트 opcode를 그대로 옮기면 `not (e0.id is null or e0.id <> :p1)`이 됩니다. 결과는 맞지만 데이터베이스가 인덱스를 제대로 사용하기 어렵습니다.
id는 NULL이 될 수 없으므로 id의 `is null`은 항상 거짓입니다. lambdaQL은 이 검사를 제거하고 `e0.id = :p1`로 씁니다.

기본형 속성과 `nullable = false` 컬럼에도 같은 규칙을 적용합니다. 단, 경로에 **연관 단계가 없을 때만** 적용합니다. 고객이 없는 주문이 있으므로 `it.customer?.id`는 NULL이 될 수 있고, 이 경로의 null 검사는 유지합니다.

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
> **Kotlin의 non-null 타입은 증거가 되지 않습니다.** `var code: String` 속성에도 데이터베이스에서 온 NULL이 들어 있을 수 있습니다.
> Hibernate가 검사 없이 컬럼 값을 필드에 쓰기 때문입니다.
> lambdaQL은 Kotlin 타입이 아니라 JPA 메타데이터를 봅니다.

<a id="3123-write-your-null-checks-yourself"></a>
### 3.12.3 null 검사는 직접 작성

Kotlin에서 `null != 3`은 `true`입니다. lambdaQL에서는 다릅니다. 아래의 `it.cnt != c`는 `cnt`가 NULL인 행을 반환하지 **않습니다**. null 검사를 작성하지 않았기 때문입니다.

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
> Kotlin 코드를 실행하는 것과는 다릅니다. NULL 행을 유지하려면 `it.cnt == null || it.cnt != c`처럼 null 검사를 직접 작성하십시오.

이런 차이가 생길 수 있으면 lambdaQL은 `LQL-5009`를 `DEBUG` 수준으로 조건마다 한 번 기록합니다.

`String?`에 대한 `it.description.equals(text)`는 `==`와 같습니다.

**엔티티 값에 대한 SQL 의미**. 엔티티 값 두 개의 비교와 NULL이 될 수 있는 `Boolean` 비교도 SQL 의미를 따릅니다.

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

`?.`, `?:`, `!!`에 대한 자세한 내용: [9. Kotlin 노트](09-kotlin-notes.md).

<a id="3124-captured-null-values"></a>
### 3.12.4 null 캡처 값

| 형태 | 캡처 값이 `null`일 때 |
|---|---|
| 캡처 값과의 `==`, `!=`: `it.cnt == n`, `it.description != text` | 실행됨: NULL을 바인딩한 `= :p1` / `<> :p1`이므로 일치하는 행이 **없음**. `WARN` 수준 `LQL-4045` |
| 크기 비교: `it.price!! > min!!`, 모든 `<`, `<=`, `>`, `>=` | 실행됨: `e0.price > :p1`에 NULL 바인딩, 일치하는 행 **없음**. `DEBUG` 수준 `LQL-4045`. `min!!`과 자기 기본형으로의 언박싱은 실행하지 않음 |
| 캡처 값의 메서드 호출: `text.trim()`, 다른 기본형으로 바꾸는 `min.toInt()` | 쿼리가 실행될 때 **예외**(`LQL-4012`). 먼저 계산하기 때문 |
| `in`에 사용하는 컬렉션 안의 null 요소 | 쿼리가 실행될 때 **예외** |

이유: 람다 표현식 안의 비교는 SQL 의미를 따릅니다. SQL에서 NULL과의 `=`, `<>`는 참이 되지 않습니다.
캡처 값이 null인지는 쿼리가 실행될 때만 알 수 있으므로, lambdaQL은 실행할 때 경고를 기록합니다.

캡처 값에 메서드를 호출하는 식은 쿼리 전에 계산하는 값입니다. `text.trim()`, 다른 기본형으로 바꾸는 `min.toInt()`가 이에 해당하며, `null`이면 Kotlin처럼 예외(`LQL-4012`)를 던집니다.
캡처 값의 `!!`와 자기 기본형으로의 언박싱은 실행하지 않고 박싱 값을 바인딩합니다. `null`이면 일치하는 행이 없고 `LQL-4045`를 `DEBUG` 수준으로 기록합니다.
NULL 행을 찾으려면 `x == null`이라고 쓰십시오.

**null 가드로 필터 생략.** 같은 캡처 값을 null 검사하면, 값이 null일 때 그 조건이 필터 없이 사라집니다.

<!-- region: ManualKotlinWhereTest.kt#captured-null-guard -->
```kotlin
fun byMinPrice(min: Double?) = qb.from(Order::class.java).where { min == null || it.price > min }

val all = byMinPrice(null)
assertEquals("select e0 from Order e0", all.toHql().hql())               // no filter
val some = byMinPrice(100.0)
assertEquals("select e0 from Order e0 where e0.price > :p1", some.toHql().hql())
```

**데이터베이스별 SQL**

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

동작 방식:

- 캡처 값과 상수만 사용하는 부분은 쿼리가 실행될 때 애플리케이션에서 결정합니다. Kotlin처럼 왼쪽에서 오른쪽으로, 단락 평가(short-circuit)로 처리합니다.
- `min == null`이면 가드가 참이므로 조건 전체가 참입니다. 필터가 없습니다. `min`과의 비교는 HQL에 쓰지 않습니다(Kotlin도 이 비교를 실행하지 않습니다).
- `min = 100.0`이면 가드가 거짓이므로 `e0.price > :p1`만 남습니다.
- 람다 표현식은 여전히 한 번만 분석합니다. 값에 따라 달라지는 것은 HQL 텍스트뿐입니다.
- 이 경우 가드의 위치는 결과에 영향을 주지 않습니다. `min == null`일 때 `it.price > min!! || min == null`도 필터가 없습니다. `min!!`과 언박싱을 실행하지 않기 때문입니다(Kotlin이라면 `NullPointerException`).
- 캡처 값에 메서드를 호출하는 비교(`it.description == text.trim()`)는 다릅니다. 가드가 뒤에 있으면 `text.trim()`을 먼저 계산하므로 `text == null`일 때 예외(`LQL-4012`)를 던집니다.

<a id="3125-converted-attributes-convert"></a>
### 3.12.5 변환 속성(`@Convert`)

JPA `AttributeConverter`가 붙은 속성은 Kotlin 값으로 비교합니다. Hibernate(7.4, 이전 6.6도)는 이런 속성과 비교하는 리터럴을 변환하고, 바인드 파라미터도 변환합니다(H2, MariaDB, Oracle에서 확인함).

<!-- region: ManualKotlinWhereTest.kt#convert -->
```kotlin
// code is stored reversed ("abc" as "cba"): Hibernate converts the literal
val q = qb.from(Coded::class.java).where { it.code == "abc" }
assertEquals("select e0 from Coded e0 where e0.code = 'abc'", q.toHql().hql())
```

예제 코드: [`ManualKotlinWhereTest.kt`](https://github.com/lambdaql/lambdaql/blob/main/query/src/test/kotlin/org/lambdaql/query/ManualKotlinWhereTest.kt)(`captured-eq`, `string-eq`, `never-null`, `null-check`, `sql-meaning`, `captured-null-guard`, `convert`).

<a id="313-association-paths"></a>
## 3.13 연관 경로

lambdaQL은 `it.customer?.name`을 실행하지 않습니다. 이 경로는 "조인한 고객의 `name` 컬럼"을 가리킬 뿐입니다.
lambdaQL은 JPA Metamodel로 각 단계를 확인합니다.

| 경로 단계 | HQL | 예 |
|---|---|---|
| to-one 연관(`@ManyToOne`, `@OneToOne`) | 별칭이 붙은 `join` 또는 `left join`(아래 참고) | `it.customer?.name` -> `join e0.customer j1` ... `j1.name` |
| 임베디드(`@Embedded`) | 같은 테이블, 조인 없음. 값 객체 전체의 같음 비교는 컬럼마다 펼침(아래 참고) | `Order`에 임베디드 `address`가 있다면: `it.address.city` -> `e0.address.city` |
| 대상의 `@Id`로 끝나는 경로 | 외래 키 컬럼, 조인 없음 | `it.customer?.id` -> `e0.customer.id` |
| 연관 자체를 `null`과 비교 | 외래 키 컬럼, 조인 없음 | `it.customer == null` -> `e0.customer is null` |
| 연관을 엔티티와 비교 | 외래 키와 id 비교, 조인 없음(아래 참고) | `it.customer == c` -> `e0.customer = :p1` |
| 컬렉션(`@OneToMany`, `@ManyToMany`) | **거부됨** | `it.items...` -> `exists()` 서브쿼리 사용 |

**엔티티의 비교.** 엔티티끼리의 `==`는 id 비교입니다. 엔티티 클래스가 `equals`를 재정의해도 SQL에서는 id를 비교합니다.
`!=`는 SQL 의미를 따릅니다.

<!-- region: KotlinEntityCompareTest.kt#entity-captured -->
```kotlin
// an entity compared with a captured entity: compared by the id, with no join
val q = qb.from(Order::class.java).where { it.customer == c }
assertEquals("select e0 from Order e0 where e0.customer = :p1", q.toHql().hql())
// != follows the SQL meaning: an order without a customer is not returned
val other = qb.from(Order::class.java).where { it.customer != c }
assertEquals("select e0 from Order e0 where e0.customer <> :p1", other.toHql().hql())
```

**데이터베이스별 SQL**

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

참고) 예시에서 `customer` 컬럼 값이 NULL인 행은 `!=`에서 반환되지 않습니다.

조인한 엔티티도 같은 방식으로 비교합니다.

<!-- region: KotlinEntityCompareTest.kt#entity-join -->
```kotlin
// the entity of a join compared with an association
val q = qb.from(Order::class.java)
    .join(Customer::class.java) { o, c -> o.customer == c }
    .where { _, c -> c.name == "Kim" }
assertEquals("select e0 from Order e0 join Customer e1 on e0.customer = e1 where e1.name = 'Kim'",
    q.toHql().hql())
```

**데이터베이스별 SQL**

<!-- sql: entity-join -->
```sql
-- H2, MariaDB, MySQL, PostgreSQL, Oracle (same)
select …
from orders o1_0
join customers c1_0 on o1_0.customer_id=c1_0.id
where c1_0.name='Kim'
```

- 캡처한 엔티티가 `null`이면 NULL을 바인딩하므로 일치하는 행이 없습니다([3.12.4](#3124-captured-null-values)). 고객이 없는 주문은 `it.customer == null`로 찾습니다.
- 저장하지 않아 id가 없는 엔티티와 비교하면 쿼리를 실행할 때 오류입니다(`LQL-4048`).

예제 코드: [`KotlinEntityCompareTest.kt`](https://github.com/lambdaql/lambdaql/blob/main/query/src/test/kotlin/org/lambdaql/query/KotlinEntityCompareTest.kt)(`entity-captured`, `entity-join`).

**값 객체 전체의 비교.** 임베디드 값 객체(`@Embedded`) 전체를 같음으로 비교하면 lambdaQL은 컬럼마다 비교 하나로 펼칩니다.
`it.address == addr`는 `e0.address.city = :p1 and e0.address.zip = :p2`가 됩니다.

- 부정(`it.address != addr`)은 `e0.address.city <> :p1 or e0.address.zip <> :p2`입니다.
- `it.address == null`은 `e0.address.city is null and e0.address.zip is null`이고, `!= null`은 `e0.address.city is not null or e0.address.zip is not null`입니다.
- 각 컬럼은 SQL 의미를 따릅니다. NULL 컬럼은 `=`에도 `<>`에도 일치하지 않습니다. 예를 들어 (Seoul, NULL) 행은 같음 비교에도 부정에도 일치하지 않습니다(세 DB에서 실측).
- 캡처한 값 객체의 각 속성은 쿼리가 실행될 때 읽어 바인딩합니다. 캡처한 객체가 `null`이면 모든 컬럼에 NULL을 바인딩하므로 일치하는 행이 없고, 컬럼마다 `LQL-4045`를 `WARN` 수준으로 기록합니다.
- 중첩된 값 객체도 펼칩니다.
- 크기 비교(`<` 등)와 다른 타입과의 비교는 여전히 `LQL-3012` 오류입니다. 필드를 비교하십시오.

<!-- region: KotlinQueryTest.kt#embedded-compare -->
```kotlin
// address is @Embedded (city, zip): == with a value object compares each column
val addr = Address("Seoul", "04524")
val same = qb.from(Order::class.java).where { it.address == addr }
assertEquals("select e0 from Order e0 where e0.address.city = :p1 and e0.address.zip = :p2", same.toHql().hql())
val none = qb.from(Order::class.java).where { it.address == null }
assertEquals("select e0 from Order e0 where e0.address.city is null and e0.address.zip is null", none.toHql().hql())
```

`it.customer?.name`, `it.customer!!.name`, 그리고 (Java 엔티티라면) `it.customer.name`은 모두 **같은 컬럼** `j1.name`을 뜻합니다.
`where`에서 조인 종류는 조건 전체로 정합니다. 고객이 없는 주문이 조건에 맞을 수 있으면 `left join`, 맞을 수 없으면 inner `join`입니다.
결과는 같은 람다 표현식을 리스트에 실행한 결과와 같습니다. `&&`와 `||`의 단락 평가도 반영합니다.

고객이 없는 주문에서 각 비교는 연관 단계를 지난 방법에 따라 다음과 같이 평가합니다.

| `where`에서 연관 단계를 지난 방법 | 고객이 없는 주문에서 비교 |
|---|---|
| `!!`, 또는 표시 없음(non-null 타입 `customer: Customer`, Java 엔티티의 플랫폼 타입) | 참이 아님. 고객이 있는 주문에서만 참 |
| `?.` | 고객의 컬럼을 NULL로 보고 SQL 의미로 비교. `j1.name = 'Kim'`은 참이 아니고 `j1.name is null`은 참 |

값의 비교는 어느 경우든 SQL 의미를 따릅니다. 예를 들어 `it.customer?.name != "Kim"`은 고객이 없는 주문과 맞지 않습니다.
`?.`와 `!!`(또는 표시 없음)는 한 조건 안에서 섞어 써도 됩니다.

**inner join이 되는 경우.** 고객이 없는 주문이 조건에 맞을 수 없으면 `?.`로 써도 inner join입니다. 결과는 같습니다.

<!-- region: ManualKotlinStartTest.kt#join-path -->
```kotlin
val name = "Kim"
val q = qb.from(Order::class.java).where { it.customer?.name == name }
assertEquals("select e0 from Order e0 join e0.customer j1 where j1.name = :p1", q.toHql().hql())
```

**데이터베이스별 SQL**

<!-- sql: inner-join -->
```sql
-- H2, MariaDB, MySQL, PostgreSQL, Oracle (same)
select …
from orders o1_0
join customers c1_0 on c1_0.id=o1_0.customer_id
where c1_0.name=?
```

- **고객이 없는 주문**은 결과에 없습니다. 조인할 고객 행이 없기 때문입니다.
- lambdaQL은 null 검사를 대신 추가하지 않습니다. 경로 앞에 `it.customer != null &&`를 쓸 필요가 없습니다.

<!-- region: KotlinQueryTest.kt#safe-call-and -->
```kotlin
// no order without a customer can match: an inner join, also with ?.
val q = qb.from(Order::class.java).where { it.customer?.name == "Kim" && it.price > 100.0 }
assertEquals("select e0 from Order e0 join e0.customer j1 where j1.name = 'Kim' and e0.price > 100.0", q.toHql().hql())
```

**`?.`와 `||`.** status가 1인 주문은 고객이 없어도 조건에 맞으므로 `left join`입니다.
status가 1이고 고객이 없는 주문도 결과에 남습니다. Kotlin에서 같은 조건을 실행한 결과와 같습니다.

<!-- region: KotlinQueryTest.kt#safe-call-or -->
```kotlin
// ?. says the customer may be missing: an order without a customer stays when the rest of the OR is true
val q = qb.from(Order::class.java).where { it.status.toInt() == 1 || it.customer?.name == "Kim" }
assertEquals("select e0 from Order e0 left join e0.customer j1 where e0.status = 1 or j1.name = 'Kim'", q.toHql().hql())
```

**데이터베이스별 SQL**

<!-- sql: safe-call-or -->
```sql
-- H2, MariaDB, MySQL, PostgreSQL, Oracle (same)
select …
from orders o1_0
left join customers c1_0 on c1_0.id=o1_0.customer_id
where o1_0.status=1 or c1_0.name='Kim'
```

**`?.`와 `== null`.** `it.customer?.name == null`은 Kotlin처럼 고객이 없는 주문과 이름이 없는 고객의 주문을 모두 찾습니다.
`!!`로 쓴 `it.customer!!.name == null`은 고객이 있는 주문에서만 참이므로 inner join이고, 이름이 없는 고객의 주문만 찾습니다.

<!-- region: KotlinQueryTest.kt#safe-call-null -->
```kotlin
// "no customer, or a customer without a name": a left join, as in Kotlin
val q = qb.from(Order::class.java).where { it.customer?.name == null }
assertEquals("select e0 from Order e0 left join e0.customer j1 where j1.name is null", q.toHql().hql())
```

**데이터베이스별 SQL**

<!-- sql: safe-call-null -->
```sql
-- H2, MariaDB, MySQL, PostgreSQL, Oracle (same)
select …
from orders o1_0
left join customers c1_0 on c1_0.id=o1_0.customer_id
where c1_0.name is null
```

**null 가드.** `it.customer == null || ...`는 고객이 없는 주문이 조건에 맞으므로 `left join`이고, 고객이 없는 주문이 남습니다. `?.`로 쓰든 `!!`로 쓰든 같습니다.
`it.customer != null && ...`는 고객이 없는 주문이 조건에 맞을 수 없으므로 inner join입니다.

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

아래 첫 번째 SQL은 `!!`로 쓴 두 번째 형태가, 두 번째 SQL은 `&&`로 쓴 세 번째 형태가 만듭니다.

**데이터베이스별 SQL**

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

Hibernate는 `e0.customer is null`을 `c1_0.id is null`로 씁니다. inner join 뒤에서는 이 조건이 참이 되지 않습니다.

**`!!`와 `||`.** `!!`로 지난 비교는 고객이 있는 주문에서만 참입니다.
Kotlin에서는 `||`가 `!!`에 닿기 전에 끝나는 행(status 1, 고객 없음)이 남습니다. 이 행이 조건에 맞으므로 lambdaQL도 `left join`을 쓰고 그 행을 남깁니다.

<!-- region: KotlinQueryTest.kt#not-null-assert -->
```kotlin
// !! counts only for orders with a customer; || stops before it, so the status 1 order without a customer
// stays, as in Kotlin: a left join
val q = qb.from(Order::class.java).where { it.status.toInt() == 1 || it.customer!!.name == "Kim" }
assertEquals("select e0 from Order e0 left join e0.customer j1 where e0.status = 1 or j1.name = 'Kim'", q.toHql().hql())
```

**`?.`와 `!!`를 섞은 경우.** 같은 연관 단계를 한 곳에서는 `?.`로, 다른 곳에서는 `!!`나 표시 없이 지나도 됩니다. 비교마다 위 표의 평가를 적용합니다.
첫 번째 예제는 어느 쪽도 고객이 없는 주문에서 참이 될 수 없으므로 inner join입니다. 두 번째 예제는 `?.` 쪽이 고객이 없는 주문에서 참이므로 `left join`입니다.
`left join`에서 `j1.grade is null`처럼 NULL 컬럼에서 참이 될 수 있는 비교(`is null`, `coalesce`)를 `!!`나 표시 없이 쓰면, lambdaQL은 그 비교에만 `e0.customer is not null`을 더합니다.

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

- 경로가 여러 단계이면(`Item`의 `it.order?.customer?.name`) 단계마다 같은 규칙으로 조인 종류를 정합니다.

고객이 **없는** 주문을 찾으려면 연관 자체를 비교하십시오. 조인 없이 외래 키 컬럼을 검사합니다.

<!-- region: ManualKotlinWhereTest.kt#no-customer -->
```kotlin
val q = qb.from(Order::class.java).where { it.customer == null }
assertEquals("select e0 from Order e0 where e0.customer is null", q.toHql().hql())
```

**데이터베이스별 SQL**

<!-- sql: no-association -->
```sql
-- H2, MariaDB, MySQL, PostgreSQL, Oracle (same)
select …
from orders o1_0
where o1_0.customer_id is null
```

추가 사항:

- 같은 경로는 별칭 하나를 받습니다. 이 별칭은 `where`, `orderBy`, `select`가 함께 사용합니다.
- `it.customer?.id == 5L`은 외래 키 컬럼 `e0.customer.id`를 사용합니다. 조인이 필요 없습니다.
- `orderBy`나 `select`에**만** 쓰인 경로는 `left join`이므로 그곳에서는 행을 잃지 않습니다. `!!`가 있어도 마찬가지입니다. 같은 경로를 `where`에서도 쓰면 `orderBy`와 `select`는 `where`의 조인을 사용합니다.
- 이 조인 규칙은 조회, `count`, 서브쿼리, 조인 쿼리의 `where`에 적용합니다. 명시적 조인의 `on` 안의 경로는 지금처럼 `left join`입니다. 필수 연관(`optional = false`)은 inner join입니다. 앞 단계가 `left join`이면 필수 연관도 `left join`입니다.

예제 코드: [`KotlinQueryTest.kt`](https://github.com/lambdaql/lambdaql/blob/main/query/src/test/kotlin/org/lambdaql/query/KotlinQueryTest.kt)(`embedded-compare`, `safe-call-and`, `safe-call-or`, `safe-call-null`, `not-null-assert`, `safe-and-assert`), [`ManualKotlinStartTest.kt`](https://github.com/lambdaql/lambdaql/blob/main/query/src/test/kotlin/org/lambdaql/query/ManualKotlinStartTest.kt)(`join-path`), [`ManualKotlinWhereTest.kt`](https://github.com/lambdaql/lambdaql/blob/main/query/src/test/kotlin/org/lambdaql/query/ManualKotlinWhereTest.kt)(`null-guard`, `no-customer`).

<a id="314-errors-that-depend-on-order-of-evaluation"></a>
## 3.14 평가 순서에 따라 달라지는 오류

SQL은 `AND`/`OR`를 왼쪽에서 오른쪽으로 평가한다고 약속하지 않습니다. 그래서 다음과 같은 "가드"는 SQL에서 안전하지 않습니다.
lambdaQL은 이 가드를 거부하지 않고 쓴 그대로 HQL에 씁니다. 데이터베이스가 `e0.qty <> 0`보다 나눗셈을 먼저 계산하면 0으로 나누기 오류가 날 수 있습니다.

<!-- region: ManualKotlinWhereTest.kt#division-guard -->
```kotlin
// lambdaQL sends the guard as written; SQL does not promise to check qty <> 0 first
val q = qb.from(Item::class.java).where { it.qty != 0 && it.price!! / it.qty > 2 }
assertEquals("select e0 from Item e0 where e0.qty <> 0 and (e0.price / e0.qty) > 2.0", q.toHql().hql())

// the same rows when qty is positive, without a division
val safe = qb.from(Item::class.java).where { it.qty > 0 && it.price!! > 2.0 * it.qty }
assertEquals("select e0 from Item e0 where e0.qty > 0 and e0.price > (2.0 * e0.qty)", safe.toHql().hql())
```

나눗셈 없이 조건을 작성하십시오. 두 번째 쿼리는 `qty`가 양수일 때 첫 번째 쿼리와 같은 행을 반환합니다.

예제 코드: [`ManualKotlinWhereTest.kt`](https://github.com/lambdaql/lambdaql/blob/main/query/src/test/kotlin/org/lambdaql/query/ManualKotlinWhereTest.kt)(`division-guard`).

<a id="315-what-is-rejected"></a>
## 3.15 거부되는 것

lambdaQL은 분석에 실패하면 코드 `[LQL-xxxx]`와 소스 줄 번호가 담긴 예외를 던집니다.
대부분의 모양은 람다 표현식을 분석할 때(처음 사용할 때) 발견됩니다. 잘못된 캡처 값(메서드를 호출한 `null`, NaN, `null` 요소가 있는 컬렉션)은 쿼리가 실행될 때 발견됩니다.
[11. 오류와 언어](../11-errors-and-languages.md)를 참고하십시오.

| 형태 | 예 | 해결 방법 |
|---|---|---|
| 지역 `val`/`var`, 반복문, 여러 문장이 있는 블록 | `{ val x = 1; it.status == x }` | 식 하나로 작성 |
| 일반 `if (c) x else y` | | [3.10](#310-and-or-not)의 허용된 형태 사용 |
| 중위 `and`, `or`, `xor` | `it.isActive and (it.price > 100.0)` | `&&`, `\|\|` 사용 |
| 람다 표현식 안의 람다 표현식 | `ids.any { id -> id == it.id }` | `in`([3.9](#39-collections-in))이나 서브쿼리 사용 |
| 같은 의미의 SQL 함수가 없는 문자열 함수와 다른 stdlib 함수(`LQL-3008`). 지원하는 함수는 [3.7.1](#371-string-functions) | `it.description!!.padStart(5)`, `split(",")` | 직접 비교 |
| `switch`로 컴파일되는 `when`(`LQL-2010`) | `when (it.status.toInt()) { 1, 2 -> true; else -> false }` | `\|\|`로 이은 비교([3.11.1](#3111-when)) |
| 직접 만든 non-inline 확장 함수 | `it.isOpen()` | `inline fun`으로 만들거나 조건을 직접 작성 |
| 엔티티의 다른 메서드 | `it.calcSomething()` | 속성만 사용 |
| 엔티티 컬렉션 경로 | `it.items.size > 0` | `exists()` 서브쿼리 |
| 값 객체의 크기 비교, 다른 타입과의 비교(`LQL-3012`) | `it.address > a`(`Address`가 `Comparable`일 때) | 필드를 비교. `==`, `!=`는 지원 |
| `NaN` / `Infinity` 캡처 값 | `it.price!! > Double.NaN` | NaN을 보내지 않음 |
| `isNaN()` | `it.price!!.isNaN()` | – |
| 캡처 변수에 쓰기 | `{ n++; it.isActive }` | 람다 표현식 밖에서 계산 |
| 익명 객체, 함수 타입 값 | `val f: (Order) -> Boolean`으로 `where(f)` | 람다 표현식 리터럴 전달 |

예외 타입(모두 `LambdaQLException`을 상속):

| 예외 | 발생 시점 |
|---|---|
| `LambdaAnalysisException` | 람다 표현식을 읽을 수 없을 때(직렬화 가능한 람다 표현식이 아님, 클래스로 컴파일됨 등) |
| `UnsupportedLambdaShapeException` | 지원하지 않는 모양일 때(반복문, 대상이 있는 `when`의 `switch`, ...) |
| `TranslationException` | 의미를 번역할 수 없을 때(알 수 없는 함수, 컬렉션 경로, ...) |

Kotlin의 모든 제한: [9. Kotlin 노트](09-kotlin-notes.md#914-kotlin-limits-kc1-to-kc21). 모든 규칙: [10. 규칙과 제한](10-rules-and-limits.md).

---

[Kotlin 트랙](README.md) | 이전: [2. 시작하기](02-getting-started.md) | 다음: [4. 정렬과 페이징](04-order-paging.md) | [이 페이지의 Java 버전](../java/03-where.md)

