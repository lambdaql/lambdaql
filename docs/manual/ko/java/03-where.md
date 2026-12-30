<a id="3-conditions-where-java"></a>
# 3. 조건(`where`) (Java)

[Java 트랙](README.md) | [매뉴얼 홈](../README.md) | 이전: [2. 시작하기](02-getting-started.md) | 다음: [4. 정렬과 페이징](04-order-paging.md) | [이 페이지의 Kotlin 버전](../kotlin/03-where.md)

공통 페이지: [1. 개요](../01-overview.md) · [11. 오류와 언어](../11-errors-and-languages.md)

---

<a id="31-the-idea-in-one-sentence"></a>
## 3.1 개요

**lambdaQL 람다 표현식은 코드가 아니라 쿼리 표현식입니다.** lambdaQL은 조건 람다 표현식을 호출하지 않고 람다 표현식의 바이트 opcode를 분석합니다.
캡처 값만으로 된 식만 Java에서 먼저 계산합니다([3.4.2](#342-captured-values) 참고).
그래서 엔티티를 다루는 부분에는 Java의 실행 규칙(객체 동일성, 박싱 캐시)이 적용되지 않습니다.
lambdaQL은 자체 규칙을 사용합니다. 이 장에서 그 규칙을 설명합니다.

lambdaQL은 람다 표현식을 쿼리로 분석하지 못하면 코드가 붙은 예외를 던집니다([3.15](#315-what-is-rejected) 참고).

<a id="32-example-entities"></a>
## 3.2 예제 엔티티

예제는 예제 엔티티 `Order`, `Customer`, `Item`을 사용합니다. 속성 목록은 [2. 시작하기의 예제 엔티티](02-getting-started.md#example-entities)에 있습니다.

이 장에서 자주 쓰는 속성은 다음과 같습니다.

- `Order.price`(`double`)와 `Order.status`(`short`)는 기본형이므로 NULL이 될 수 없습니다.
- `Order.cnt`(`Integer`), `Order.total`(`Double`), `Order.description`(`String`)은 NULL이 될 수 있습니다.
- `Order.customer`는 `Customer`로 가는 `@ManyToOne` 연관이고, `Order.kind`는 enum `Order.Kind`(`NORMAL`, `RUSH`)입니다.

<a id="33-basic-form"></a>
## 3.3 기본 형태

<!-- region: SelectQueryTest.java#to-list -->
```java
QueryBuilder qb = new QueryBuilder(emf);
List<Order> orders = qb.from(Order.class)
        .where(o -> o.getStatus() == 1 && o.getPrice() > 100)
        .toList();
```

**데이터베이스별 SQL**

<!-- sql: to-hql -->
```sql
-- H2, MariaDB, MySQL, PostgreSQL, Oracle (same)
select …
from orders o1_0
where o1_0.status=1 and o1_0.price>100.0
```

이 장의 예제는 H2, MariaDB, MySQL, PostgreSQL, Oracle에서 Java로 같은 필터를 적용한 결과와 같은 행을 반환합니다.

`toHql()`은 쿼리를 실행하지 않고 HQL과 파라미터를 돌려줍니다. `assertEquals`의 문자열이 lambdaQL이 만드는 HQL입니다.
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

**데이터베이스별 SQL**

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

`where()`는 여러 번 호출할 수 있습니다. 조건들은 `AND`로 결합됩니다.
<!-- region: SelectQueryTest.java#where-many -->
```java
RenderedQuery q = qb.from(Order.class)
        .where(o -> o.getStatus() == 1 || o.getStatus() == 3)
        .where(o -> o.isActive())
        .toHql();
assertEquals("select e0 from Order e0 where (e0.status = 1 or e0.status = 3) and e0.active = true", q.hql());
```

**데이터베이스별 SQL**

<!-- sql: where-many -->
```sql
-- H2, MariaDB, MySQL, PostgreSQL, Oracle (same)
select …
from orders o1_0
where (o1_0.status=1 or o1_0.status=3) and o1_0.active=true
```

`where`에는 메서드 참조를 쓸 수 없습니다. `where(Order::isActive)`는 `LQL-1009`로 거부되므로 `where(o -> o.isActive())`로 쓰십시오([9.9](09-java-notes.md#99-method-references) 참고).

예제 코드: [`SelectQueryTest.java`](https://github.com/lambdaql/lambdaql/blob/main/query/src/test/java/org/lambdaql/query/SelectQueryTest.java)(`to-list`, `to-hql`, `where-many`).

<a id="34-literals-and-captured-values"></a>
## 3.4 리터럴과 캡처 값

람다 표현식 안의 값은 어디에서 왔는지에 따라 HQL에 다르게 들어갑니다.
람다 표현식에 직접 쓴 상수는 **리터럴**이 되고, 람다 표현식 밖의 값과 엔티티 값 없이 계산한 값은 **바인드 파라미터**가 됩니다.

| 값 | HQL에서 | 예 |
|---|---|---|
| 람다 표현식에 직접 쓴 상수: 숫자(소수 포함), 문자열, `true`/`false`, `null`, enum 상수, 컴파일 시점 `static final` 상수 | **리터럴** | `o.getPrice() > 100` → `e0.price > 100.0` |
| 캡처 값: 지역 변수, 필드, 메서드 파라미터 | **바인드 파라미터** | `o.getPrice() > minPrice` → `e0.price > :p1` |
| 계산한 값(엔티티 값을 쓰지 않는 식): `new BigDecimal("1.5")`, `form.text().trim()`, `LocalDateTime.of(...)` | **바인드 파라미터** | `:p1` |

<a id="341-literals"></a>
### 3.4.1 리터럴

<!-- region: ManualJavaWhereTest.java#literal -->
```java
// constants written in the lambda: literals in the HQL, no parameter
SelectQuery<Order> q = qb.from(Order.class).where(o -> o.getStatus() == 1 && o.getDescription().equals("O'Brien"));
assertEquals("select e0 from Order e0 where e0.status = 1 and e0.description = 'O''Brien'", q.toHql().hql());
assertEquals(Map.of(), q.toHql().parameters());
```

- 상수는 호출할 때마다 같습니다. 그래서 SQL 문장이 바뀌지 않고, 데이터베이스는 쿼리 계획을 세울 때 값을 볼 수 있습니다.
- 문자열 안의 작은따옴표는 이스케이프됩니다(`'O''Brien'`). 사용자 입력이 아니라 클래스에 컴파일된 상수이므로 SQL 주입 위험이 없습니다.
- 컴파일 시점 상수(`static final int MAX = 5;`)도 리터럴입니다. javac가 람다 표현식 안에 값을 복사하기 때문입니다.
- enum 상수는 전체 클래스 이름으로 씁니다(`e0.kind = org.lambdaql.query.Order$Kind.RUSH`). SQL에는 매핑에 맞는 저장 값이 들어갑니다(`@Enumerated(STRING)`이면 `'RUSH'`).

예제 코드: [`ManualJavaWhereTest.java`](https://github.com/lambdaql/lambdaql/blob/main/query/src/test/java/org/lambdaql/query/ManualJavaWhereTest.java)(`literal`).

<a id="342-captured-values"></a>
### 3.4.2 캡처 값

<!-- region: ManualJavaWhereTest.java#captured -->
```java
// values from outside the lambda: bind parameters, read again on every run
short status = 1;
String name = "O'Brien";
SelectQuery<Order> q = qb.from(Order.class).where(o -> o.getStatus() == status && o.getDescription().equals(name));
assertEquals("select e0 from Order e0 where e0.status = :p1 and e0.description = :p2", q.toHql().hql());
assertEquals(Map.of("p1", (short) 1, "p2", "O'Brien"), q.toHql().parameters());
```

- 람다 표현식 밖의 값은 사용자에게서 올 수 있으므로 SQL에 직접 쓰지 않고 바인드 파라미터로 보냅니다. 호출마다 값만 바뀌고 SQL 문장은 같습니다.
- 람다 표현식은 한 번 분석되고 결과는 캐시됩니다. 캡처 값은 쿼리가 실행될 때마다 새로 읽습니다.
- 정수 컬럼과 비교하는 소수 캡처 값은 결과가 바뀌지 않는 쪽으로 정수로 올리거나 내려 바인딩합니다([3.6](#36-numbers)의 "정수 컬럼과 소수 값").

지역 변수 말고도 필드, 캡처한 객체의 메서드, 캡처 값으로 계산한 식을 쓸 수 있습니다.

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

- 엔티티를 사용하지 않는 부분은 쿼리가 실행될 때마다 Java에서 계산하고, 그 결과를 바인딩합니다.
- 엔티티 부분만 SQL이 됩니다. `form.text().trim()`은 Java에서 계산하고, 엔티티 값에 대한 `o.getDescription().trim()`은 SQL `trim(e0.description)`이 됩니다([3.7.1](#371-string-functions)).
- Java에서 캡처한 지역 변수는 사실상 final이어야 합니다. 값이 바뀐다면 람다 표현식 전에 새 변수에 계산해 두십시오.
- 필드를 사용하는 람다 표현식은 `this`를 캡처합니다. [9.8](09-java-notes.md#98-lambdas-in-instance-methods-capture-this)을 참고하십시오.
- 캡처 값이 `null`일 때의 동작은 [3.12.4](#3124-captured-null-values)에 있습니다.

예제 코드: [`ManualJavaWhereTest.java`](https://github.com/lambdaql/lambdaql/blob/main/query/src/test/java/org/lambdaql/query/ManualJavaWhereTest.java)(`captured`, `captured-forms`).

<a id="35-comparisons"></a>
## 3.5 비교

| Java | HQL | 참고 |
|---|---|---|
| `o.getStatus() == 1` | `e0.status = 1` | |
| `o.getStatus() != 1` | `e0.status <> 1` | |
| `o.getPrice() > p` | `e0.price > :p1` | `<`, `<=`, `>=`도 마찬가지 |
| `o.getUpdateAt().compareTo(since) > 0` | `e0.updateAt > :p1` | 날짜와 시간도 `compareTo`로 비교 |
| `o.getUpdateAt().isAfter(since)` | `e0.updateAt > :p1` | `isBefore`는 `<`, `isEqual`은 `=` |
| `between(o.getUpdateAt(), from, to)` | `:p1 <= e0.updateAt and e0.updateAt <= :p2` | `org.lambdaql.Cond.between`. 양 끝 포함(SQL `between`과 같음) |
| `o.getDescription().compareTo("m") < 0` | `e0.description < 'm'` | `compareTo(..) op 0`은 `op`가 됨 |

<!-- region: TimeCompareTest.java#is-after -->
```java
SelectQuery<Order> after = qb.from(Order.class).where(o -> o.getUpdateAt().isAfter(since));
assertEquals("select e0 from Order e0 where e0.updateAt > :p1", after.toHql().hql());

SelectQuery<Order> before = qb.from(Order.class).where(o -> o.getUpdateAt().isBefore(since));
assertEquals("select e0 from Order e0 where e0.updateAt < :p1", before.toHql().hql());

SelectQuery<Order> same = qb.from(Order.class).where(o -> o.getUpdateAt().isEqual(since));
assertEquals("select e0 from Order e0 where e0.updateAt = :p1", same.toHql().hql());
```

`isAfter`, `isBefore`, `isEqual`은 `java.time`의 날짜와 시간 타입(`LocalDate`, `LocalDateTime`, `OffsetDateTime`, `Instant` 등)에서 비교가 됩니다.

**범위.** `Cond.between(x, from, to)`는 양 끝을 포함하는 범위입니다. 날짜와 시간 말고도 숫자, 문자열 같은 `Comparable` 값에 쓸 수 있습니다.

<!-- region: TimeCompareTest.java#between -->
```java
// Cond.between(x, from, to): both ends included, like SQL between
SelectQuery<Order> q = qb.from(Order.class).where(o -> between(o.getUpdateAt(), from, to));
assertEquals("select e0 from Order e0 where :p1 <= e0.updateAt and e0.updateAt <= :p2", q.toHql().hql());
```

시간 범위는 끝을 빼는 형태(`!o.getUpdateAt().isBefore(from) && o.getUpdateAt().isBefore(to)`)를 권합니다. `between`으로 하루나 한 달을 고르면 끝 시각의 소수 초가 빠질 수 있습니다.

숫자와의 비교(`== 1`이나 `> 100.0`처럼 한쪽이 기본형)는 **SQL 의미**를 따릅니다.

참고) 예시에서 `updateAt`, `description` 컬럼 값이 NULL인 행은 반환되지 않습니다.

예제 코드: [`TimeCompareTest.java`](https://github.com/lambdaql/lambdaql/blob/main/query/src/test/java/org/lambdaql/query/TimeCompareTest.java)(`is-after`, `between`).

<a id="351-date-functions"></a>
### 3.5.1 날짜와 시간 함수

엔티티의 `LocalDate`, `LocalDateTime` 값에 대한 메서드는 HQL 표준 함수가 됩니다.
`where`, `select`, `groupBy`, `orderBy`, `set`에서 사용할 수 있습니다.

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

`plus`와 `minus`는 `Weeks`, `Days`, `Hours`, `Minutes`, `Seconds`를 지원합니다.
`Months`와 `Years`는 `LocalDate`에서만 지원합니다. `LocalDateTime`은 `toLocalDate().plusMonths(n)`으로 적습니다.

월별 집계는 같은 값을 `groupBy` 키와 `select`에 적습니다.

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

- `x`가 NULL이면 Java에서는 `NullPointerException`이 발생하지만, SQL 함수의 결과는 NULL입니다. 그 행은 조건에 맞지 않습니다.
- `OffsetDateTime`, `ZonedDateTime`, `Instant`는 시간대에 따라 결과가 달라지므로 지원하지 않습니다(`LQL-3008`).
- `LocalDateTime`의 `plusMonths`와 `plusYears`(`minus` 포함)는 지원하지 않습니다(`LQL-3008`). Oracle용 Hibernate SQL이 시각을 `00:00`으로 바꾸기 때문입니다(실측). 비교에서는 값 쪽에서 월을 계산합니다.
- `toLocalTime()`, `getDayOfWeek()`, `getDayOfYear()`, `getNano()`는 지원하지 않습니다(`LQL-3008`).

**인덱스.** `where`에서 컬럼에 날짜 함수를 적용하면 그 컬럼의 일반 인덱스를 사용할 수 없습니다.
lambdaQL은 `LQL-5001`을 `WARN` 수준으로 기록하고, `SargableMode.STRICT`에서는 분석이 실패합니다(`LQL-3066`).
연도나 월로 행을 고를 때는 범위 조건(`!o.getUpdateAt().isBefore(from) && o.getUpdateAt().isBefore(to)`)을, 날짜를 더할 때는 값 쪽의 계산(`o.getUpdateAt().isBefore(now.minusDays(30))`)을 권합니다.

예제 코드: [`DateFunctionTest.java`](https://github.com/lambdaql/lambdaql/blob/main/query/src/test/java/org/lambdaql/query/DateFunctionTest.java)(`date-where`, `date-group`, `to-local-date`, `plus-days`).

<a id="36-numbers"></a>
## 3.6 숫자

`+`, `-`, `*`, `/`를 사용한 단순 산술을 쓸 수 있습니다.
컬럼이 들어간 정수 `/`는 피하십시오. SQL에서 계산하므로 데이터베이스마다 결과가 다릅니다(MariaDB는 `5/2 = 2.5`).
캡처 값끼리의 계산(아래의 `n / 2.0`)은 쿼리 전에 Java에서 하므로 이 차이가 없습니다.

아래 예의 `cnt`는 `Order`의 정수 컬럼(`Integer cnt`)입니다.

**컬럼에 대한 산술과 인덱스**. `o.getCnt() * 2 > n`처럼 컬럼에 산술을 걸면 인덱스를 쓸 수 없습니다. lambdaQL은 `LQL-5012`를 `WARN` 수준으로 기록하고, `SargableMode.STRICT`에서는 분석이 실패합니다(`LQL-3066`).
값 쪽으로 옮길 때는 `o.getCnt() > n / 2.0`처럼 소수로 나누십시오. 정수 나눗셈 `n / 2`는 소수 부분을 버리므로 `>=`, `=`, `<`와 음수 `n`에서 다른 행을 냅니다. 음수를 곱했다면 비교 방향을 바꾸십시오. 자세한 내용은 [10.2](10-rules-and-limits.md#db-functions-on-a-column)를 참고하십시오.

**정수 컬럼과 소수 값**. 정수 컬럼을 소수 값과 비교하면 lambdaQL은 값을 적은 그대로 비교합니다. 반올림이나 값 제외는 하지 않습니다.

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

- 람다 표현식에 적은 상수는 리터럴로 남습니다(`e0.cnt >= 2.5`).
- 캡처 값은 바인드 파라미터로 보내되, 결과가 바뀌지 않는 쪽으로 정수로 올리거나 내립니다. `>=`와 `<`는 올림, `>`와 `<=`는 내림입니다. `cnt >= 2.5`는 `cnt >= :p1`(값 3)이 됩니다.
- 정수 계산식과 집계(`o.getCnt() * 2`, `Agg.count()`)를 소수 캡처 값과 비교하면 계산식을 `Double`로 변환합니다(`cast((e0.cnt * 2) as Double) > :p1`). 값이 바뀌어도 HQL은 같습니다.
- `=`는 맞는 행이 없고(`1=0`), `<>`는 값이 있는 모든 행입니다(`cnt is not null`). 컬럼 타입의 범위를 벗어난 값(`1e20`)도 결과가 정해진 조건이 됩니다.
- IN 목록에서 정수가 아닌 요소는 맞을 수 없으므로 뺍니다.
- 결과 행은 데이터베이스가 그 값과 직접 비교한 결과와 같습니다. 값이 바뀌어도 SQL 문장은 같으므로 쿼리 계획 캐시를 그대로 씁니다.

**부동소수점:** `float`/`double` 컬럼에 대해 lambdaQL은 Java와 비트 단위까지 같은 결과를 약속하지 않습니다.
캡처한 `NaN`이나 `Infinity` 값은 쿼리가 실행될 때 거부됩니다.

예제 코드: [`SqlMeaningTest.java`](https://github.com/lambdaql/lambdaql/blob/main/query/src/test/java/org/lambdaql/query/SqlMeaningTest.java)(`whole-number`).

<a id="361-bigdecimal"></a>
### 3.6.1 `BigDecimal` 계산

`BigDecimal`의 계산 메서드는 SQL 연산자가 됩니다.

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
| `BigDecimal.valueOf(n)`(`int`, `long`) | `cast(n as BigDecimal)`. 다른 쪽이 소수이면 `n` |
| `a.doubleValue()` | `cast(a as Double)` |

금액과 수량의 곱은 `select`, `orderBy`, 집계, `set`에 사용할 수 있습니다.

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

- 계산에 사용하는 캡처 값은 `cast(:p1 as BigDecimal(38,10))`으로 씁니다. 타입을 적지 않으면 데이터베이스가 값을 옆 컬럼의 자릿수로 줄일 수 있습니다. `numeric(12,2)` 컬럼 옆의 `1.001`이 `1.00`이 되는 경우입니다.
- 소수 자릿수가 10을 넘거나 정수 자릿수가 28을 넘는 캡처 값은 값 그대로 리터럴로 씁니다. 이 경우 값마다 SQL 문장이 달라집니다.
- 결과의 소수 자릿수(scale)는 데이터베이스가 정합니다. 결과를 비교할 때는 `compareTo`를 사용합니다.
- `divide`, `setScale`, `intValue()`, `BigDecimal.valueOf(double)`은 지원하지 않습니다(`LQL-3008`). `divide`의 결과는 자릿수와 반올림 규칙이 데이터베이스마다 다릅니다.

예제 코드: [`BigDecimalTest.java`](https://github.com/lambdaql/lambdaql/blob/main/query/src/test/java/org/lambdaql/query/BigDecimalTest.java)(`decimal-where`, `decimal-select`, `decimal-sum`, `decimal-update`).

<a id="37-strings"></a>
## 3.7 문자열

- 문자열에 대한 `equals`, `Objects.equals`, `==`는 **데이터베이스 콜레이션**을 사용합니다.
  - MariaDB의 `_ci` 콜레이션은 대소문자와 끝의 공백을 무시합니다.
  - Oracle은 `''`(빈 문자열)을 NULL로 저장합니다. 그래서 Oracle에서 `"".equals(o.getDescription())`는 Java와 다르게 동작합니다.
- 두 문자열에 대한 `==`는 동일성 비교가 아니라 값 비교입니다. [9.4](09-java-notes.md#94-strings)를 참고하십시오.
- 람다 표현식 안의 문자열 상수는 리터럴로 씁니다. 작은따옴표는 이스케이프됩니다(`''`).

<!-- region: SelectQueryTest.java#string-literal -->
```java
RenderedQuery q = qb.from(Order.class).where(o -> o.getDescription().equals("O'Brien")).toHql();
assertEquals("select e0 from Order e0 where e0.description = 'O''Brien'", q.hql());
```

**데이터베이스별 SQL**

<!-- sql: string-literal -->
```sql
-- H2, MariaDB, MySQL, PostgreSQL, Oracle (same)
select …
from orders o1_0
where o1_0.description='O''Brien'
```

**`startsWith`, `endsWith`, `contains`**는 `like`가 됩니다. 검색어 안의 `%`와 `_`는 와일드카드가 아니라 글자 그대로 찾습니다.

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

- 상수는 HQL에 그대로 쓰고, 캡처 값은 바인드 파라미터가 됩니다.
- `endsWith`와 `contains`는 패턴 앞이 `%`이므로 컬럼의 일반 인덱스를 쓰지 못합니다.
- MariaDB와 MySQL은 기본 콜레이션에서 `like`가 대소문자를 구분하지 않습니다. 그래서 Java의 `startsWith`와 결과가 다를 수 있습니다.
- 검색어로 쓴 캡처 값이 `null`이면 오류입니다(`LQL-4047`).
- `trim()`, `toLowerCase()`, 문자열 `+` 같은 메서드는 SQL 함수가 됩니다([3.7.1](#371-string-functions)).
- 같은 의미의 SQL 함수가 없는 메서드(`strip()` 등)는 거부됩니다(`LQL-3008`).

<!-- region: ManualJavaWhereTest.java#rejected-forms -->
```java
// a String method that has no SQL function of the same meaning
assertEquals("LQL-3008", assertThrows(LambdaQLException.class,
        () -> qb.from(Order.class).where(o -> o.getDescription().strip().equals("a"))).code());
// operators without short-circuit
assertEquals("LQL-2013", assertThrows(LambdaQLException.class,
        () -> qb.from(Order.class).where(o -> o.isActive() & o.getStatus() == 1)).code());
```

예제 코드: [`SelectQueryTest.java`](https://github.com/lambdaql/lambdaql/blob/main/query/src/test/java/org/lambdaql/query/SelectQueryTest.java)(`string-literal`), [`ManualJavaWhereTest.java`](https://github.com/lambdaql/lambdaql/blob/main/query/src/test/java/org/lambdaql/query/ManualJavaWhereTest.java)(`rejected-forms`), [`LikeTest.java`](https://github.com/lambdaql/lambdaql/blob/main/query/src/test/java/org/lambdaql/query/LikeTest.java)(`like`).

<a id="371-string-functions"></a>
### 3.7.1 문자열 함수

엔티티 값에 대한 문자열 메서드는 HQL 표준 함수가 됩니다.

<!-- region: StringFunctionTest.java#lower -->
```java
SelectQuery<Order> q = qb.from(Order.class).where(o -> o.getDescription().toLowerCase().equals("park"));
assertEquals("select e0 from Order e0 where lower(e0.description) = 'park'", q.toHql().hql());
```

| Java | HQL |
|---|---|
| `toLowerCase()`, `toUpperCase()` | `lower(x)`, `upper(x)` |
| `trim()` | `trim(x)` |
| `length()` | `length(x)` |
| `isEmpty()` | `length(x) = 0` |
| `isBlank()` | `length(trim(x)) = 0` |
| `equalsIgnoreCase(s)` | `lower(x) = lower(s)` |
| `substring(a)`, `substring(a, b)` | `substring(x, a + 1)`, `substring(x, a + 1, b - a)` |
| `indexOf(s)` | `locate(s, x) - 1` |
| `replace(a, b)` | `replace(x, a, b)` |
| `+`, `concat(s)` | `concat(...)` |

<!-- region: StringFunctionTest.java#trim-length -->
```java
SelectQuery<Order> trimmed = qb.from(Order.class).where(o -> o.getDescription().trim().equals("Kim"));
assertEquals("select e0 from Order e0 where trim(e0.description) = 'Kim'", trimmed.toHql().hql());

SelectQuery<Order> longer = qb.from(Order.class).where(o -> o.getDescription().length() > 3);
assertEquals("select e0 from Order e0 where length(e0.description) > 3", longer.toHql().hql());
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

<!-- region: StringFunctionTest.java#empty-blank -->
```java
SelectQuery<Order> empty = qb.from(Order.class).where(o -> o.getDescription().isEmpty());
assertEquals("select e0 from Order e0 where length(e0.description) = 0", empty.toHql().hql());

SelectQuery<Order> blank = qb.from(Order.class).where(o -> o.getDescription().isBlank());
assertEquals("select e0 from Order e0 where length(trim(e0.description)) = 0", blank.toHql().hql());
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

<!-- region: StringFunctionTest.java#ignore-case -->
```java
String name = "Park";
SelectQuery<Order> q = qb.from(Order.class).where(o -> o.getDescription().equalsIgnoreCase(name));
assertEquals("select e0 from Order e0 where lower(e0.description) = lower(:p1)", q.toHql().hql());
```

Java는 위치를 0부터, SQL은 1부터 셉니다. lambdaQL이 위치를 1씩 옮깁니다.

<!-- region: StringFunctionTest.java#substring -->
```java
// Java counts from 0, SQL from 1: substring(0, 3) is the first three characters
SelectQuery<Order> q = qb.from(Order.class).where(o -> o.getDescription().substring(0, 3).equals("lee"));
assertEquals("select e0 from Order e0 where substring(e0.description, 1, 3) = 'lee'", q.toHql().hql());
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

<!-- region: StringFunctionTest.java#index-of -->
```java
// Java gives -1 when not found and SQL locate gives 0, so 1 is taken away
SelectQuery<Order> q = qb.from(Order.class).where(o -> o.getDescription().indexOf("-") == 3);
assertEquals("select e0 from Order e0 where (locate('-', e0.description) - 1) = 3", q.toHql().hql());
```

**데이터베이스별 SQL**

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

문자열 `+`는 `concat(...)`이 됩니다. 문자열이 아닌 값은 `str(x)`로 바꿉니다.

<!-- region: StringFunctionTest.java#concat -->
```java
String prefix = "A-";
SelectQuery<Order> q = qb.from(Order.class).where(o -> (prefix + o.getDescription() + "!").equals("A-PARK!"));
assertEquals("select e0 from Order e0 where concat(:p1, e0.description, '!') = 'A-PARK!'", q.toHql().hql());

// a number is converted with str()
ValueQuery<String> labels = qb.from(Order.class).where(o -> o.getStatus() == 2).select(o -> o.getDescription() + "#" + o.getStatus());
assertEquals("select concat(e0.description, '#', str(e0.status)) from Order e0 where e0.status = 2", labels.toHql().hql());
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

캡처 값만 이어 붙이면 Java에서 문자열을 만들어 바인딩합니다.

<!-- region: StringFunctionTest.java#concat-captured -->
```java
// only captured values: the text is made in Java and bound
String code = "01";
SelectQuery<Order> q = qb.from(Order.class).where(o -> o.getDescription().equals("lee-" + code));
assertEquals("select e0 from Order e0 where e0.description = :p1", q.toHql().hql());
```

문자열 함수는 `select`, 정렬 키, `set` 값에도 쓸 수 있습니다.

<!-- region: StringFunctionTest.java#select-sort-set -->
```java
ValueQuery<String> upper = qb.from(Order.class).where(o -> o.getStatus() == 2).select(o -> o.getDescription().toUpperCase());
assertEquals("select upper(e0.description) from Order e0 where e0.status = 2", upper.toHql().hql());

OrderedSelectQuery<Order> sorted = qb.from(Order.class).orderBy(o -> asc(o.getDescription().length()).asc(o.getId()));
assertEquals("select e0 from Order e0 order by length(e0.description) asc nulls first, e0.id asc", sorted.toHql().hql());

ExecutableUpdate<Order> trim = qb.update(Order.class).set(o -> o.setDescription(o.getDescription().trim())).all();
assertEquals("update Order e0 set e0.description = trim(e0.description)", trim.toHql().hql());
```

Java와 결과가 다른 경우:

- 텍스트가 NULL이면 Java는 `NullPointerException`을 던지지만, SQL 함수는 NULL을 냅니다. 그 행은 조건에 맞지 않습니다.
- `+`로 NULL을 이어 붙이면 Java는 `"null"`을, SQL은 NULL을 냅니다. Oracle은 NULL을 빈 문자열처럼 이어 붙입니다.
- `substring`의 범위가 텍스트 길이를 넘으면 Java는 예외를 던지지만, SQL은 있는 만큼만 돌려줍니다.
- Java의 `trim()`은 코드 32 이하의 모든 문자를 지우지만, SQL `trim`은 공백만 지웁니다.
- 길이는 Java에서 UTF-16 단위이고, DB에서는 문자 수입니다(MySQL, MariaDB, PostgreSQL은 `character_length`, Oracle은 `length`로 실행됨). 이모지 같은 보충 문자에서 값이 다를 수 있습니다.
- `toLowerCase(Locale)`의 `Locale`은 쓰이지 않습니다. 대소문자 변환과 비교는 DB 규칙과 콜레이션을 따릅니다.
- Oracle은 `''`를 NULL로 저장하므로 Oracle에서 `isEmpty()`와 `isBlank()`에 맞는 행이 없습니다.

`where`에서 컬럼을 함수로 감싸면 그 컬럼의 일반 인덱스를 쓸 수 없습니다.
lambdaQL은 이 경우 `LQL-5001`을 `WARN` 수준으로 기록하고, `SargableMode.STRICT`에서는 분석을 실패시킵니다.
Oracle과 PostgreSQL에 같은 식의 함수 기반 인덱스(`lower(description)`)가 있으면 기록하지 않습니다.

예제 코드: [`StringFunctionTest.java`](https://github.com/lambdaql/lambdaql/blob/main/query/src/test/java/org/lambdaql/query/StringFunctionTest.java)(`lower`, `trim-length`, `empty-blank`, `ignore-case`, `substring`, `index-of`, `replace`, `concat`, `concat-captured`, `select-sort-set`).

<a id="38-boolean-columns"></a>
## 3.8 boolean 컬럼

예제 엔티티에서 `active`는 기본형 `boolean`입니다(getter `isActive()`).
`getActive()`가 나오는 행은 nullable `Boolean` 컬럼의 경우입니다.

| Java | HQL | NULL 행 |
|---|---|---|
| `o.isActive()` | `e0.active = true` | –(기본형 `boolean`은 NULL이 될 수 없음) |
| `!o.isActive()` | `e0.active = false` | –(기본형 `boolean`은 NULL이 될 수 없음) |
| `Boolean.TRUE.equals(o.getActive())`(nullable `Boolean`) | `e0.active = :p1`(`:p1`은 `true`) | 반환 안 됨 |
| `!Boolean.TRUE.equals(o.getActive())` | `e0.active <> :p1` | **반환 안 됨**(SQL 의미. Java라면 반환) |
| `!o.getActive()`(nullable `Boolean`) | `e0.active = false` | **반환 안 됨**(SQL 의미: NULL은 false가 아님) |

<!-- region: SelectQueryTest.java#boolean -->
```java
assertEquals("select e0 from Order e0 where e0.active = true",
        qb.from(Order.class).where(o -> o.isActive()).toHql().hql());
assertEquals("select e0 from Order e0 where e0.active = false",       // primitive boolean: never NULL
        qb.from(Order.class).where(o -> !o.isActive()).toHql().hql());
```

**데이터베이스별 SQL**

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

Hibernate 7.4는 세 DB 모두 SQL에 `true` / `false`를 씁니다. Hibernate 6.6은 MariaDB와 Oracle에서 `1` / `0`을 썼습니다.

참고:

- nullable `Boolean` 컬럼에 대한 `!o.getActive()`는 Java에서 언박싱 호출입니다(NULL이면 NullPointerException). lambdaQL은 SQL 의미를 사용합니다.
- lambdaQL은 `is not true`나 `coalesce(active, false)`를 사용하지 않습니다. Oracle에서 실패합니다(ORA-00932).
- 더 큰 조건의 부정은 항상 `not (...)`로 씁니다. lambdaQL은 조건을 `(...) = false`나 `(...) is null`로 감싸지 않습니다. Oracle 23이 `WHERE`에서 이를 잘못 평가하기 때문입니다.

참고) 예시에서 `active` 컬럼 값이 NULL인 행은 반환되지 않습니다.

**boolean 컬럼과 조건의 비교**(`o.isActive() == (o.getStatus() > s)`)에서 조건 쪽은 `case when … then true else false end`가 됩니다.
이 `case`는 행마다 계산되므로 데이터베이스가 `status` 인덱스를 쓰지 못합니다(`WARN` 수준 `LQL-5013`).
인덱스가 필요하면 두 경우를 `&&`와 `||`로 나누어 쓰십시오. 이 형태는 `AND`/`OR`로 쓰입니다.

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

예제 코드: [`SelectQueryTest.java`](https://github.com/lambdaql/lambdaql/blob/main/query/src/test/java/org/lambdaql/query/SelectQueryTest.java)(`boolean`), [`ManualJavaWhereTest.java`](https://github.com/lambdaql/lambdaql/blob/main/query/src/test/java/org/lambdaql/query/ManualJavaWhereTest.java)(`boolean-compare`).

<a id="39-collections-in"></a>
## 3.9 컬렉션(`IN`)

컬렉션을 람다 표현식 **밖에서** 만들고 그 컬렉션의 `contains`를 호출하십시오. 컬렉션은 바인드 파라미터 하나가 됩니다.
예제 엔티티의 status는 `short`:

<!-- region: SelectQueryTest.java#in -->
```java
List<Short> statuses = List.of((short) 2, (short) 3);
RenderedQuery q = qb.from(Order.class).where(o -> statuses.contains(o.getStatus())).toHql();
assertEquals("select e0 from Order e0 where e0.status in (:p1)", q.hql());
```

**데이터베이스별 SQL**

<!-- sql: in -->
```sql
-- H2, MariaDB, MySQL, PostgreSQL, Oracle (same)
select …
from orders o1_0
where o1_0.status in (?,?)
```

`!contains`는 `not in`이 됩니다. NULL이 될 수 있는 컬럼도 단순한 `not in`입니다(SQL 의미).
값이 NULL인 행은 `not in`에 일치하지 않으며, lambdaQL은 `LQL-5009`를 `DEBUG` 수준으로 기록합니다. Java의 `!contains`는 NULL 값에 대해 true이므로, 이런 행을 유지하려면 `o.getDescription() == null || !descs.contains(o.getDescription())`처럼 null 검사를 작성하십시오.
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

**데이터베이스별 SQL**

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

| 경우 | 결과 |
|---|---|
| 수신 객체가 캡처한 `Collection`, `List`, `Set` | 지원 |
| 컬렉션에 `null` 요소가 있음 | 쿼리가 실행될 때 예외 |
| 빈 컬렉션 | `contains`는 FALSE, `!contains`는 TRUE(Hibernate는 `1=0` / `1=1`을 씀). 연관을 거치는 경로의 `!contains`는 연관이 있는 행만 남김(`e0.customer is not null`) |
| 요소 1,500개 | H2, MariaDB, Oracle 23ai에서 문장 하나로 동작함(이전 Oracle 버전에는 1,000개 제한이 있음. 이전 버전에서는 미확인) |
| 수신 객체가 엔티티 컬렉션: `c.getOrders().contains(order)` | **거부됨**. `exists` 서브쿼리를 사용하십시오([5. 서브쿼리](05-subquery.md)) |
| 람다 표현식 안에서 만든 컬렉션: `List.of(1, 2).contains(o.getCnt())`, `Arrays.asList(...)` | 지원. 캡처한 컬렉션처럼 쿼리가 실행될 때 Java에서 만들어 바인딩 |

람다 표현식 안에서 만든 컬렉션도 캡처한 컬렉션과 같은 SQL이 됩니다.

<!-- region: InListTest.java#in-made-in-lambda -->
```java
// a collection made in the lambda is computed in Java and bound like a captured collection
SelectQuery<Order> listOf = qb.from(Order.class).where(o -> List.of(1, 2).contains(o.getCnt()));
assertEquals("select e0 from Order e0 where e0.cnt in (:p1)", listOf.toHql().hql());

SelectQuery<Order> asList = qb.from(Order.class).where(o -> Arrays.asList("a", "b").contains(o.getDescription()));
assertEquals("select e0 from Order e0 where e0.description in (:p1)", asList.toHql().hql());
```

원소는 컬럼 타입으로 바꿔 값으로 비교합니다. 예를 들어 `short` 컬럼에 대한 `List.of(1, 2).contains(o.getStatus())`는 `status in (1, 2)`가 됩니다. Java에서는 `Short`와 `Integer`가 `equals`로 같지 않아 항상 false입니다.

예제 코드: [`SelectQueryTest.java`](https://github.com/lambdaql/lambdaql/blob/main/query/src/test/java/org/lambdaql/query/SelectQueryTest.java)(`in`, `not-in`), [`InListTest.java`](https://github.com/lambdaql/lambdaql/blob/main/query/src/test/java/org/lambdaql/query/InListTest.java)(`in-made-in-lambda`).

<a id="310-and-or-not"></a>
## 3.10 AND, OR, NOT

| Java | HQL |
|---|---|
| `a && b` | `a and b` |
| `a \|\| b` | `a or b` |
| `!a` | `not (a)` |
| 괄호 | 필요한 만큼 유지 |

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

규칙:

- 결과는 **SQL 3값 논리**(TRUE / FALSE / UNKNOWN)를 따릅니다. lambdaQL은 이 방식이 H2, MariaDB, Oracle에서 같은 행을 반환하는지 확인했습니다.
- javac와 lambdaQL은 `!`의 위치를 옮길 수 있습니다(드 모르간, `!(x > y)`를 `x <= y`로). 위 예제의 `!(... && ...)`는 `e0.status <> 1 or e0.price <= :p1`이 됩니다. 두 컬럼은 NULL이 될 수 없으므로 결과는 `not (...)`과 같습니다.
- lambdaQL은 **조건을 단순화하지 않습니다**. `o.getPrice() > p || o.getPrice() <= p`라고 쓰면 쓴 그대로 보냅니다.
- `&&`와 `||`를 사용하십시오. 단락 평가를 하지 않는 연산자 `&`, `|`, `^`는 거부됩니다.

참고) 예시에서 `price` 컬럼 값이 NULL인 행은 반환되지 않습니다.

**boolean 삼항 연산자.** 짧은 형태 세 가지만 허용합니다. 각각 `AND`, `OR`, `NOT`과 같습니다.

| Java | 같은 의미 |
|---|---|
| `c ? x : false` | `c && x` |
| `c ? true : x` | `c \|\| x` |
| `c ? false : true` | `!c` |

캡처 값과 상수만으로 값을 고르는 삼항 연산자(`o.getStatus() == (flag ? 1 : 2)`)는 쿼리를 실행할 때 Java에서 계산해 바인드 파라미터로 넘깁니다.
엔티티 값으로 값을 고르는 삼항 연산자(`o.getStatus() == (o.isActive() ? 1 : 2)`)는 SQL `case when … end`가 됩니다([3.11](#311-values-chosen-by-a-condition) 참고).
그 밖의 boolean 삼항 연산자(`c ? x : y`)는 거부됩니다(`LQL-2021`).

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

예제 코드: [`ManualJavaWhereTest.java`](https://github.com/lambdaql/lambdaql/blob/main/query/src/test/java/org/lambdaql/query/ManualJavaWhereTest.java)(`and-or-not`, `ternary-outside`).

<a id="311-values-chosen-by-a-condition"></a>
## 3.11 조건으로 고르는 값(`case when`)

엔티티 값으로 값을 고르는 삼항 연산자는 SQL `case when … end` 식 하나가 됩니다.
조건에는 `&&`, `||`, `!`를 섞어 쓸 수 있습니다. 삼항 연산자를 이어 쓰면(`a ? x : b ? y : z`) 분기가 여러 개인 `case` 하나가 됩니다.

`select`의 조회 값([6.2](06-select-group.md#values-chosen-by-a-condition)), `groupBy` 키([6.5](06-select-group.md#keys-chosen-by-a-condition)), 정렬 키([4.6](04-order-paging.md#46-rules-for-the-lambda-body)), `update`의 대입 값([7.7](07-dml.md#77-java-notes-for-dml))에도 같은 형태를 쓸 수 있습니다.

<!-- region: CaseWhenTest.java#case-where -->
```java
SelectQuery<Order> q = qb.from(Order.class).where(o -> o.getStatus() == (o.isActive() ? 1 : 2));
assertEquals("select e0 from Order e0 where e0.status = case when e0.active = true then 1 else 2 end", q.toHql().hql());
```

규칙:

- `case`는 분기를 위에서부터 차례로 검사합니다. 그래서 두 번째 이후 분기의 조건은 람다 표현식에 쓴 조건 그대로입니다.
- `where`에서 비교하는 `case`는 행마다 계산되므로, 데이터베이스는 그 안의 컬럼 인덱스를 쓰지 못합니다. lambdaQL은 이때 `WARN` 수준으로 `LQL-5013`을 기록합니다.

예제 코드: [`CaseWhenTest.java`](https://github.com/lambdaql/lambdaql/blob/main/query/src/test/java/org/lambdaql/query/CaseWhenTest.java)(`case-where`).

<a id="312-null-rules"></a>
## 3.12 NULL 규칙

가장 중요한 부분입니다. 단순한 원칙 두 가지가 있습니다.

1. **엔티티 값은 SQL 의미로 비교합니다**. 객체 사이의 `==`, `equals`, `Objects.equals`, `!=`는 `=`와 `<>`가 됩니다.
   값이 NULL인 행은 어느 쪽에도 일치하지 않습니다.
   결과가 Java와 다를 수 있으면 lambdaQL은 `LQL-5009`를 `DEBUG` 수준으로 기록합니다.
2. **캡처 값은 Java에서 먼저 계산하고, 비교는 역시 SQL 의미를 따릅니다.** 캡처 값 `null`은 NULL로 바인딩되므로 `= :p1`과 `<> :p1`은 어떤 행에도 일치하지 않습니다.
   이 경우 lambdaQL은 실행 시점에 `LQL-4045`를 `WARN` 수준으로 기록합니다. NULL을 찾으려면 `x == null`이라고 쓰십시오(`is null`이 됨).
   캡처 값만으로 된 식(`p.trim()`, 다른 기본형으로 바꾸는 `min.intValue()` 등)은 Java에서 계산한 값이므로, 수신 객체가 `null`이면 Java처럼 예외(`LQL-4012`)를 던집니다.
   자기 기본형으로의 언박싱(`min.doubleValue()`)은 javac의 자동 언박싱과 같은 바이트 opcode이므로 실행하지 않고 박싱 값을 그대로 바인딩합니다([3.12.4](#3124-captured-null-values) 참고).

lambdaQL은 **직접 작성한 경우에만 null을 처리합니다**(`== null`, `!= null`).
숨겨진 null 검사를 대신 추가하지 않습니다.

<a id="3121-rule-table"></a>
### 3.12.1 규칙 표

| # | Java 형태 | HQL | NULL 동작 |
|---|---|---|---|
| R1 | 한쪽이 기본형: `o.getStatus() == 1`, `o.getPrice() > p` | `e0.status = 1`, `e0.price > :p1` | SQL 의미. 컬럼이 NULL이면 행이 반환되지 않음 |
| R2 | 양쪽이 객체: `o.getCnt() == wanted`(`Integer == Integer`), `String == String`, enum | `e0.cnt = :p1` | **값 비교.** 컬럼이 NULL이면 행이 반환되지 않음. 캡처 값 `null`: 일치하는 행 없음(`LQL-4045`) |
| R2 | `o.getCnt() != wanted`(객체) | `e0.cnt <> :p1` | SQL 의미. 컬럼이 NULL이면 행이 반환**되지 않음**(Java라면 반환). 캡처 값 `null`: 일치하는 행 없음(`LQL-4045`) |
| R2 | 엔티티 값 두 개: `o.getDescription() == o.getCustName()` | `e0.description = e0.custName` | SQL 의미. 어느 한쪽이 NULL이면 행이 반환되지 않음(NULL과 NULL도 마찬가지) |
| R3 | `x == null`, `x != null` | `x is null`, `x is not null` | |
| R4 | `o.getDescription().equals(p)` | `e0.description = :p1` | SQL 의미. 컬럼이 NULL이면 행이 반환되지 않음. `p == null`이면 일치하는 행 없음(`LQL-4045`) |
| R5 | `Objects.equals(a, b)`, `"x".equals(a)`, `Boolean.TRUE.equals(a)` | R2와 같음: `a = b`, `a = :p1` | R2와 같음 |
| R9 | 캡처 값 | 바인드 파라미터 | [3.12.4](#3124-captured-null-values) 참고 |

어떤 Java 타입이 R1이 되고 어떤 타입이 R2가 되는지는 [9. Java 노트](09-java-notes.md#93-equality-of-boxed-values)에서 설명합니다.

<a id="3122--on-objects-compares-values"></a>
### 3.12.2 객체에 대한 `==`는 값을 비교

Java에서 두 `Integer`, `Long`, `String` 객체에 대한 `==`는 **객체 동일성**을 검사합니다.
lambdaQL에서는 **값 비교**입니다. 127보다 큰 `Long` 값이나 `new String(...)`도 상관없습니다.
람다 표현식은 쿼리이므로 Java의 메모리 규칙은 적용되지 않습니다.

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

cnt가 NULL인 행을 찾으려면 위 예제의 마지막 쿼리처럼 null 검사를 작성하십시오.

컬럼을 함수로 감싸지 않으므로 데이터베이스는 인덱스를 사용할 수 있습니다.

lambdaQL은 쿼리가 실행될 때 캡처 값을 바인딩합니다. `null`은 NULL로 바인딩되고, 일치할 수 있는 행이 없으므로 lambdaQL은 `LQL-4045`를 `WARN` 수준으로 기록합니다.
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

**데이터베이스별 SQL**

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
> **IDE 경고.** IntelliJ는 이 형태에 "Number objects compared using `==`"를 표시합니다.
> lambdaQL 람다 표현식 안에서는 의도한 동작입니다. 메서드에 `@SuppressWarnings("NumberEquality")`를 선언하여 경고를 없앨 수 있습니다.

**NULL이 될 수 없는 컬럼.** id, 기본형 컬럼, `nullable = false` 컬럼은 NULL이 될 수 없습니다.
이런 컬럼의 `is null`은 항상 거짓이므로 lambdaQL은 이 검사를 상수로 접어 제거합니다.

- `o.getId() == null`은 `1=0`(행 없음)이 됩니다.
- `o.getId() != null && o.getId() == id`는 `e0.id = :p1`이 됩니다. null 검사가 사라지므로 데이터베이스가 인덱스를 사용할 수 있습니다.

`Long?` id에 대한 Kotlin `it.id == id`도 같은 바이트 opcode로 컴파일되므로, Kotlin 형태도 단순한 `e0.id = :p1`이 됩니다.

이 규칙은 경로에 **연관 단계가 없을 때만** 적용합니다. `leftJoin`으로 조인한 엔티티에도 적용하지 않습니다(짝이 없으면 id도 NULL이므로 `c.getId() == null`은 `e1.id is null`입니다). 고객이 없는 주문이 있으므로 `o.getCustomer().getId()`는 NULL이 될 수 있고, 이 경로의 null 검사는 유지합니다.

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
### 3.12.3 null 검사는 직접 작성

<!-- region: ManualJavaWhereTest.java#null-check -->
```java
// only rows where cnt is not NULL and not 1
SelectQuery<Order> notOne = qb.from(Order.class).where(o -> o.getCnt() != 1);
assertEquals("select e0 from Order e0 where e0.cnt <> 1", notOne.toHql().hql());
// rows where cnt is NULL too
SelectQuery<Order> notOneOrNull = qb.from(Order.class).where(o -> o.getCnt() == null || o.getCnt() != 1);
assertEquals("select e0 from Order e0 where e0.cnt is null or e0.cnt <> 1", notOneOrNull.toHql().hql());
```

`equals()`와 `Objects.equals()`는 같은 비교(`=`)가 됩니다. 부정한 `!Objects.equals(...)`는 `<>`가 되고, 값이 NULL인 행은 반환되지 않습니다.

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

**엔티티 값에 대한 SQL 의미**. 엔티티 값 두 개의 비교와, 엔티티 값을 값과 `!=`로 비교하는 경우는 SQL을 따릅니다. 값이 NULL인 행은 `=`에도 `<>`에도 일치하지 않습니다.

Java에서는 `!text.equals(null)`이 true이고 `Objects.equals(null, null)`도 true이므로 Java라면 이런 행을 반환합니다.
이런 차이가 생길 수 있으면 lambdaQL은 `LQL-5009`를 `DEBUG` 수준으로 조건마다 한 번 기록합니다. NULL 행을 유지하려면 람다 표현식에 null 검사를 직접 작성하십시오.

H2, MariaDB, Oracle. 행은 description/custName 쌍 `a/a`, `a/b`, `null/a`, `null/null`, `b/null`이고 `text`는 `"a"`:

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
### 3.12.4 null 캡처 값

| 형태 | 캡처 값이 `null`일 때 |
|---|---|
| 캡처 값과의 `==`, `!=`, `Objects.equals(...)`, `o.getDescription().equals(p)` | 실행됨: NULL을 바인딩한 `= :p1` / `<> :p1`이므로 일치하는 행이 **없음**. `WARN` 수준 `LQL-4045` |
| `p.equals(o.getDescription())`(`p`가 수신 객체) | 위와 같음: `e0.description = :p1`(NULL), 일치하는 행 **없음**. `WARN` 수준 `LQL-4045`. 예외는 없음 |
| Java가 값을 언박싱하는 비교: `o.getPrice() > p`(`Double p`), `i.getQty() == q`(`int qty`, `Integer q`) | 실행됨: `e0.price > :p1`에 NULL 바인딩, 일치하는 행 **없음**. `DEBUG` 수준 `LQL-4045`. 자기 기본형으로의 언박싱(`p.doubleValue()`)은 실행하지 않음 |
| 다른 기본형으로 바꾸는 언박싱(`p.intValue()`, `Double p`)과 메서드 호출(`p.trim()`) | 쿼리가 실행될 때 **예외**(`LQL-4012`). Java에서 값을 계산하기 때문 |

**`p.equals(o.getDescription())` 형태는 권장하지 않습니다.** SQL로는 `o.getDescription().equals(p)`와 같은 비교(`e0.description = :p1`)이므로 `p`가 `null`이어도 예외가 나지 않습니다.
Java 코드로 읽으면 `null.equals(...)`가 NullPointerException처럼 보이므로, 엔티티 값을 앞에 두는 `o.getDescription().equals(p)`로 쓰십시오.

이유: 람다 표현식 안의 비교는 SQL 의미를 따릅니다. SQL에서 NULL과의 `=`, `<>`는 참이 되지 않습니다.
캡처 값이 null인지는 쿼리가 실행될 때만 알 수 있으므로, lambdaQL은 실행할 때 경고를 기록합니다.

캡처 값만으로 된 식은 쿼리 전에 Java에서 계산하는 값입니다. `p.trim()` 같은 메서드 호출과 다른 기본형으로 바꾸는 언박싱(`p.intValue()`, `Double p`)이 이에 해당하며, `null`이면 Java처럼 예외(`LQL-4012`)를 던집니다.
다만 자기 기본형으로의 언박싱(`Double.doubleValue()`, `Integer.intValue()`, `Long.longValue()` 등, 뒤의 확대 변환 포함)은 계산하지 않습니다.
javac의 자동 언박싱과 손으로 쓴 호출은 같은 바이트 opcode이므로, lambdaQL은 이를 자동 언박싱으로 보고 박싱 값을 바인딩합니다. `null`이면 일치하는 행이 없고 `LQL-4045`를 `DEBUG` 수준으로 기록합니다.
NULL 행을 찾으려면 `x == null`이라고 쓰십시오.

**null 가드로 필터 생략.** 같은 캡처 값을 null 검사하면, 값이 null일 때 그 조건이 필터 없이 사라집니다.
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

- 캡처 값과 상수만 사용하는 부분은 쿼리가 실행될 때 Java에서 결정합니다. Java처럼 왼쪽에서 오른쪽으로, 단락 평가(short-circuit)로 처리합니다.
- `min == null`이면 가드가 참이므로 조건 전체가 참입니다. 필터가 없습니다. 비교 `o.getPrice() > min`은 HQL에 쓰지 않습니다(Java도 이 비교를 실행하지 않습니다).
- `min = 100.0`이면 가드가 거짓이므로 `e0.price > :p1`만 남습니다.
- 람다 표현식은 여전히 한 번만 분석합니다. 값에 따라 달라지는 것은 HQL 텍스트뿐입니다.
- 이 경우 가드의 위치는 결과에 영향을 주지 않습니다. `min == null`일 때 `o.getPrice() > min || min == null`도 필터가 없습니다. 비교 부분의 언박싱을 Java에서 실행하지 않기 때문입니다(Java라면 NullPointerException).
- 캡처 값에 메서드를 호출하는 비교(`o.getDescription().equals(p.trim())`)는 다릅니다. 가드가 뒤에 있으면 `p.trim()`을 먼저 계산하므로 `p == null`일 때 예외(`LQL-4012`)를 던집니다.
- `&&`에서는 가드가 반대로 동작합니다. `min == null`일 때 `min != null && o.getPrice() > min`은 행을 반환하지 않습니다(`where 1=0`).

<a id="3125-converted-attributes-convert"></a>
### 3.12.5 변환 속성(`@Convert`)

JPA `AttributeConverter`가 붙은 속성은 Java 값으로 비교합니다. Hibernate(7.4, 이전 6.6도)는 이런 속성과 비교하는 리터럴을 변환하고, 바인드 파라미터도 변환합니다.

따라서 조건을 Java 값으로 작성해도 저장된 행을 찾습니다(H2, MariaDB, Oracle에서 확인함).

<!-- region: ConvertTest.java#convert -->
```java
// code is stored reversed ("abc" as "cba"); vip is stored as 'Y'/'N' (YesNoConverter)
SelectQuery<Coded> literal = qb.from(Coded.class).where(c -> c.getCode().equals("abc"));
assertEquals("select e0 from Coded e0 where e0.code = 'abc'", literal.toHql().hql());
assertEquals(List.of("abc"), codes(literal.toList()));       // Hibernate converts the literal
```

예제 코드: [`ManualJavaWhereTest.java`](https://github.com/lambdaql/lambdaql/blob/main/query/src/test/java/org/lambdaql/query/ManualJavaWhereTest.java)(`boxed-equals`, `null-check`, `equals-forms`), [`SelectQueryTest.java`](https://github.com/lambdaql/lambdaql/blob/main/query/src/test/java/org/lambdaql/query/SelectQueryTest.java)(`null-safe`, `never-null`, `captured-null-guard`), [`SqlMeaningTest.java`](https://github.com/lambdaql/lambdaql/blob/main/query/src/test/java/org/lambdaql/query/SqlMeaningTest.java)(`sql-meaning`), [`ConvertTest.java`](https://github.com/lambdaql/lambdaql/blob/main/query/src/test/java/org/lambdaql/query/ConvertTest.java)(`convert`).

<a id="313-association-paths"></a>
## 3.13 연관 경로

lambdaQL은 `o.getCustomer().getName()`을 **호출하지 않습니다**. 이 식은 "조인한 고객의 `name` 컬럼"을 가리킵니다.
lambdaQL은 JPA Metamodel로 각 단계를 확인합니다.

| 경로 단계 | HQL | 예 |
|---|---|---|
| to-one 연관(`@ManyToOne`, `@OneToOne`) | 별칭이 붙은 `join` 또는 `left join`(아래 참고) | `o.getCustomer().getName()` -> `join e0.customer j1` ... `j1.name` |
| 임베디드(`@Embedded`) | 같은 테이블, 조인 없음. 값 객체 전체의 같음 비교는 컬럼마다 펼침(아래 참고) | `o.getAddress().getCity()` -> `e0.address.city` |
| 대상의 `@Id`로 끝나는 경로 | 외래 키 컬럼, 조인 없음 | `o.getCustomer().getId()` -> `e0.customer.id` |
| 연관 자체를 `null`과 비교 | 외래 키 컬럼, 조인 없음 | `o.getCustomer() == null` -> `e0.customer is null` |
| 연관을 엔티티와 비교 | 외래 키와 id 비교, 조인 없음(아래 참고) | `o.getCustomer() == c` -> `e0.customer = :p1` |
| 컬렉션(`@OneToMany`, `@ManyToMany`) | **거부됨** | `c.getOrders()...` -> `exists` 서브쿼리 사용 |

**엔티티의 비교.** 엔티티끼리의 비교는 id 비교입니다.
`==`, `equals`, `Objects.equals`가 모두 같은 쿼리가 됩니다. 엔티티 클래스가 `equals`를 재정의해도 SQL에서는 id를 비교합니다.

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

**데이터베이스별 SQL**

<!-- sql: entity-captured -->
```sql
-- H2, MariaDB, MySQL, PostgreSQL, Oracle (same)
select …
from orders o1_0
where o1_0.customer_id=?
```

`!=`는 SQL 의미를 따릅니다.

<!-- region: EntityCompareTest.java#entity-not-equal -->
```java
// != follows the SQL meaning: an order without a customer is not returned
SelectQuery<Order> q = qb.from(Order.class).where(o -> o.getCustomer() != c);
assertEquals("select e0 from Order e0 where e0.customer <> :p1", q.toHql().hql());
```

**데이터베이스별 SQL**

<!-- sql: entity-not-equal -->
```sql
-- H2, MariaDB, MySQL, PostgreSQL, Oracle (same)
select …
from orders o1_0
where o1_0.customer_id<>?
```

참고) 예시에서 `customer` 컬럼 값이 NULL인 행은 반환되지 않습니다.

조인한 엔티티, 다른 연관, 쿼리의 엔티티 자체도 같은 방식으로 비교합니다.

<!-- region: EntityCompareTest.java#entity-join -->
```java
// the entity of a join compared with an association
SelectJoinQuery<Order, Customer> q = qb.from(Order.class)
        .join(Customer.class, (o, c) -> o.getCustomer() == c)
        .where((o, c) -> c.getName().equals("Kim"));
assertEquals("select e0 from Order e0 join Customer e1 on e0.customer = e1 where e1.name = 'Kim'",
        q.toHql().hql());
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

<!-- region: EntityCompareTest.java#entity-paths -->
```java
// two associations compared with each other, and the entity of the query itself
SelectQuery<Item> q = qb.from(Item.class).where(i -> i.getOrder().getCustomer() == c);
assertEquals("select e0 from Item e0 join e0.order j1 where j1.customer = :p1", q.toHql().hql());

SelectQuery<Customer> self = qb.from(Customer.class).where(x -> x == c);
assertEquals("select e0 from Customer e0 where e0 = :p1", self.toHql().hql());
```

- 캡처한 엔티티가 `null`이면 NULL을 바인딩하므로 일치하는 행이 없습니다([3.12.4](#3124-captured-null-values)). 고객이 없는 주문은 `o.getCustomer() == null`로 찾습니다.
- 저장하지 않아 id가 없는 엔티티와 비교하면 쿼리를 실행할 때 오류입니다(`LQL-4048`).

예제 코드: [`EntityCompareTest.java`](https://github.com/lambdaql/lambdaql/blob/main/query/src/test/java/org/lambdaql/query/EntityCompareTest.java)(`entity-captured`, `entity-not-equal`, `entity-join`, `entity-paths`).

**값 객체 전체의 비교.** 임베디드 값 객체(`@Embedded`) 전체를 같음으로 비교하면 lambdaQL은 컬럼마다 비교 하나로 펼칩니다.
`o.getAddress().equals(addr)`, `Objects.equals(o.getAddress(), addr)`, `addr.equals(o.getAddress())`는 모두 `e0.address.city = :p1 and e0.address.zip = :p2`가 됩니다.

- 부정(`!o.getAddress().equals(addr)`)은 `e0.address.city <> :p1 or e0.address.zip <> :p2`입니다.
- `o.getAddress() == null`은 `e0.address.city is null and e0.address.zip is null`이고, `!= null`은 `e0.address.city is not null or e0.address.zip is not null`입니다.
- 각 컬럼은 SQL 의미를 따릅니다. NULL 컬럼은 `=`에도 `<>`에도 일치하지 않습니다. 예를 들어 (Seoul, NULL) 행은 같음 비교에도 부정에도 일치하지 않습니다(세 DB에서 실측).
- 캡처한 값 객체의 각 속성은 쿼리가 실행될 때 읽어 바인딩합니다. 캡처한 객체가 `null`이면 모든 컬럼에 NULL을 바인딩하므로 일치하는 행이 없고, 컬럼마다 `LQL-4045`를 `WARN` 수준으로 기록합니다.
- 중첩된 값 객체도 펼칩니다.
- 크기 비교(`<` 등)와 다른 타입과의 비교는 여전히 `LQL-3012` 오류입니다. 필드를 비교하십시오.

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

`where`에서 연관 경로의 조인 종류는 조건 전체로 정합니다.
고객이 없는 주문이 조건에 맞을 수 있으면 `left join`, 맞을 수 없으면 **inner join**입니다.
결과는 같은 람다 표현식을 주문 리스트에 실행한 결과와 같습니다.
`o.getCustomer().getName()`을 거친 비교는 고객이 있는 주문에서만 참입니다. 아래 조건은 그 비교 하나뿐이므로 inner join입니다.
<!-- region: SelectQueryTest.java#inner-join -->
```java
String name = "Kim";
RenderedQuery q = qb.from(Order.class).where(o -> o.getCustomer().getName().equals(name)).toHql();
assertEquals("select e0 from Order e0 join e0.customer j1 where j1.name = :p1", q.hql());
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

- **고객이 없는 주문**은 결과에 없습니다. 조건에 맞을 수 없기 때문입니다.
- lambdaQL은 null 검사를 대신 추가하지 않습니다. 경로 앞에 `o.getCustomer() != null &&`를 쓸 필요가 없습니다.

**null 가드는 고객이 없는 주문을 남깁니다.** `o.getCustomer() == null || ...`은 고객이 없는 주문도 조건에 맞으므로 `left join`이 됩니다.
`o.getCustomer() != null && ...`은 고객이 없는 주문이 맞을 수 없으므로 inner join입니다.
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

Hibernate는 `e0.customer is null`을 `c1_0.id is null`로 씁니다.

- `||`의 다른 부분도 마찬가지입니다. `o.getStatus() == 1 || o.getCustomer().getName().equals(name)`은 status가 1이면 고객이 없어도 맞으므로 `left join`이고, 그런 주문도 반환됩니다.
- NULL 컬럼에서 참이 될 수 있는 비교(`is null`, `coalesce`)가 경로를 거치면, lambdaQL은 그 비교에만 `e0.customer is not null`을 더합니다. 그래서 이 비교도 고객이 있는 주문에서만 참입니다.
  `o.getCustomer() == null || o.getCustomer().getName() == null`은 `left join ... where e0.customer is null or (e0.customer is not null and j1.name is null)`이 됩니다.
- 값과의 비교는 SQL 의미를 따릅니다. `!o.getCustomer().getName().equals(name)`은 고객이 없는 주문을 반환하지 않습니다.
- `optional = false`로 매핑한 필수 연관은 inner join입니다. 앞 단계가 `left join`이면 필수 연관도 `left join`입니다.

고객이 **없는** 주문을 찾으려면 연관 자체를 비교하십시오. 조인 없이 외래 키 컬럼을 검사합니다.
<!-- region: SelectQueryTest.java#no-association -->
```java
RenderedQuery q = qb.from(Order.class).where(o -> o.getCustomer() == null).toHql();
assertEquals("select e0 from Order e0 where e0.customer is null", q.hql());
```

**데이터베이스별 SQL**

<!-- sql: no-association -->
```sql
-- H2, MariaDB, MySQL, PostgreSQL, Oracle (same)
select …
from orders o1_0
where o1_0.customer_id is null
```

연관 엔티티의 `@Id`로 끝나는 경로는 외래 키 컬럼입니다. 조인이 필요 없습니다.
<!-- region: SelectQueryTest.java#fk-path -->
```java
RenderedQuery q = qb.from(Order.class).where(o -> o.getCustomer().getId() == 1).toHql();
assertEquals("select e0 from Order e0 where e0.customer.id = 1", q.hql());
```

**데이터베이스별 SQL**

<!-- sql: fk-path -->
```sql
-- H2, MariaDB, MySQL, PostgreSQL, Oracle (same)
select …
from orders o1_0
where o1_0.customer_id=1
```

추가 사항:

- 같은 경로는 별칭 하나를 받습니다. 이 별칭은 `where`, `orderBy`, `select`가 함께 사용합니다.
- `orderBy`나 `select`에**만** 쓰인 경로는 `left join`이므로 그곳에서는 행을 잃지 않습니다. 같은 경로를 `where`에서도 쓰면 `orderBy`와 `select`는 `where`의 조인을 사용합니다.

예제 코드: [`MappingRulesTest.java`](https://github.com/lambdaql/lambdaql/blob/main/query/src/test/java/org/lambdaql/query/MappingRulesTest.java)(`embedded-compare`), [`SelectQueryTest.java`](https://github.com/lambdaql/lambdaql/blob/main/query/src/test/java/org/lambdaql/query/SelectQueryTest.java)(`inner-join`, `null-guard`, `no-association`, `fk-path`).

<a id="314-errors-that-depend-on-order-of-evaluation"></a>
## 3.14 평가 순서에 따라 달라지는 오류

SQL은 `AND`/`OR`를 왼쪽에서 오른쪽으로 평가한다고 약속하지 않습니다. 그래서 다음과 같은 "가드"는 SQL에서 안전하지 않습니다.
lambdaQL은 가드를 쓴 그대로 HQL에 옮깁니다. 데이터베이스가 나눗셈을 먼저 계산하면 `qty`가 0인 행에서 0으로 나누기 오류가 날 수 있습니다.

<!-- region: ManualJavaWhereTest.java#guard -->
```java
// the guard is written as it is; SQL does not promise to check "qty <> 0" before the division
assertEquals("select e0 from Item e0 where e0.qty <> 0 and (e0.price / e0.qty) > 2.0",
        qb.from(Item.class).where(i -> i.getQty() != 0 && i.getPrice() / i.getQty() > 2).toHql().hql());
// compare without the division
SelectQuery<Item> query = qb.from(Item.class).where(i -> i.getQty() > 0 && i.getPrice() > 2 * i.getQty());
assertEquals("select e0 from Item e0 where e0.qty > 0 and e0.price > (2 * e0.qty)", query.toHql().hql());
```

가드에 기대지 말고 나눗셈 없이 비교하십시오: `i.getQty() > 0 && i.getPrice() > 2 * i.getQty()`.

예제 코드: [`ManualJavaWhereTest.java`](https://github.com/lambdaql/lambdaql/blob/main/query/src/test/java/org/lambdaql/query/ManualJavaWhereTest.java)(`guard`).

<a id="315-what-is-rejected"></a>
## 3.15 거부되는 것

lambdaQL은 분석에 실패하면 코드 `[LQL-xxxx]`와 소스 줄 번호가 담긴 예외를 던집니다.
대부분의 모양은 람다 표현식을 분석할 때(처음 사용할 때) 발견됩니다. 잘못된 캡처 값(메서드를 호출한 `null`, NaN, `null` 요소가 있는 컬렉션)은 쿼리가 실행될 때 발견됩니다.
[11. 오류와 언어](../11-errors-and-languages.md)를 참고하십시오.

| 형태 | 예 | 해결 방법 |
|---|---|---|
| 블록 람다 표현식 안의 반복문, `switch`, 지역 변수 | `o -> { int x = 1; return ...; }` | 식 하나로 작성 |
| 일반 boolean 삼항 연산자 | `c ? x : y` | [3.10](#310-and-or-not)의 허용된 형태 사용 |
| 단락 평가를 하지 않는 연산자(`LQL-2013`) | `a & b`, `a \| b`, `a ^ b` | `&&`, `\|\|` 사용 |
| 람다 표현식 안의 람다 표현식이나 스트림 | `o -> list.stream().anyMatch(...)` | `contains`([3.9](#39-collections-in))나 서브쿼리 사용 |
| 같은 의미의 SQL 함수가 없는 문자열 메서드(`LQL-3008`) | `o.getDescription().strip()` (지원하는 메서드는 [3.7.1](#371-string-functions)) | 지원하지 않음 |
| 엔티티의 다른 메서드 | `o.calcSomething()` | getter만 사용 |
| 엔티티 컬렉션 경로 | `c.getOrders().size() > 0`(`Customer.orders`) | `exists` 서브쿼리 |
| 값 객체의 크기 비교, 다른 타입과의 비교(`LQL-3012`) | `o.getAddress().compareTo(a) > 0`(`Address`가 `Comparable`일 때) | 필드를 비교. 같음 비교는 지원 |
| 메서드를 호출하는 null 캡처 값 | `p == null`일 때 `o.getDescription().equals(p.trim())`, `o.getStatus() > p.intValue()`(`Double p`) | 앞에 null 가드(`p == null \|\| ...`)를 쓰거나 쿼리 전에 `p`를 확인 |
| `NaN` / `Infinity` 캡처 값 | `o.getPrice() > Double.NaN` | NaN을 보내지 않음 |
| 익명 클래스, `Serializable`이 아닌 람다 표현식 | `new Where<Order>() { ... }`, `java.util.function.Predicate` | 람다 표현식 사용 |

예외 타입(모두 `LambdaQLException`을 상속):

| 예외 | 발생 시점 |
|---|---|
| `LambdaAnalysisException` | 람다 표현식을 읽을 수 없을 때(직렬화 가능한 람다 표현식이 아닌 경우 등) |
| `UnsupportedLambdaShapeException` | 지원하지 않는 모양일 때(반복문, `switch`, ...) |
| `TranslationException` | 의미를 번역할 수 없을 때(알 수 없는 메서드, 컬렉션 경로, ...) |

Java 전용 세부 사항은 [9. Java 노트](09-java-notes.md)에 있습니다. 모든 규칙을 한곳에서 보려면: [10. 규칙과 제한](10-rules-and-limits.md).

---

[Java 트랙](README.md) | 이전: [2. 시작하기](02-getting-started.md) | 다음: [4. 정렬과 페이징](04-order-paging.md) | [이 페이지의 Kotlin 버전](../kotlin/03-where.md)
