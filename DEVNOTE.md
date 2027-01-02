# DEVNOTE — lambdaQL 개발 인계 노트

> 최종 갱신: 2026-12-29(1.1.2 회귀 수정, push마다 실행하는 CI) · 기본 브랜치 `main`
>
> 이 문서는 작업을 이어받는 개발자와 에이전트를 위한 요약이다. 근거와 상세는 다음 문서에 있다.
>
> - [`docs/design/ROADMAP.md`](docs/design/ROADMAP.md): 결정 사항(D1~D57), 마일스톤, 규칙 표(U, J, S, Q, PR, FN 등), 세 DB 실측 기록
> - [`docs/design/KOTLIN.md`](docs/design/KOTLIN.md): Kotlin 지원 설계(바이트코드 패턴, 제약 KC1~KC21)
> - [`docs/design/BENCHMARK.md`](docs/design/BENCHMARK.md): JDBC·JPQL·Criteria·Spring Data JPA·lambdaQL 비교 벤치마크(실측)
> - [`docs/manual/ko`](docs/manual/ko): 사용자 매뉴얼. 한국어가 원본이고 `en`·`ja`·`zh`는 번역이다.
> - [`docs/manual/PENDING-TRANSLATION.md`](docs/manual/PENDING-TRANSLATION.md): 번역본에 아직 옮기지 않은 변경 목록
>
> 문서와 코드가 다르면 ROADMAP의 결정 사항이 우선이다.

---

## 1. 이 프로젝트가 하는 일

Java·Kotlin의 Serializable 람다를 **실행하지 않고 바이트코드(ASM)로 분석**해 Hibernate 6 HQL로 옮기는 쿼리 라이브러리다.

```java
double minPrice = 100;
qb.from(Order.class)
  .where(o -> o.getStatus() == 1 && o.getPrice() > minPrice)
  .toList();
// → select e0 from Order e0 where e0.status = 1 and e0.price > :p1   (SelectQueryTest)
```

람다에 적은 상수는 리터럴, 캡처 값은 바인드 파라미터가 된다(D37). 별칭은 루트 `e0`, `e1`…, 경로 조인 `j1`…, 서브쿼리 `s1`…, 파생 테이블 안쪽 `d0`이다.

처리 순서: `SerializedLambda` → `Decoder`(ASM) → `ConditionReducer` → `Normalizer`(열·캡처 값·행 모델) → `NegationMinimizer` → `HqlRenderer` → Hibernate.

---

## 2. 현재 상태 (2026-11-19)

| 모듈 | 아티팩트 | 내용 |
|---|---|---|
| `query` | `lambdaql` | 분석 엔진과 `QueryBuilder`. Spring 의존 없음. Spring Boot 3·4 공통 jar 하나 |
| `spring-data-jpa` | `lambdaql-spring-data-jpa` | 리포지토리 실행기 `LambdaQlExecutor<T>`, Spring Boot 자동 구성. Spring Boot 3·4 공통 jar 하나(Spring Data JPA는 `compileOnly`) |
| `spring-boot-starter-boot3`·`-boot4` | `lambdaql-spring-boot-starter-boot3`·`-boot4` | 의존성 묶음. Boot 버전에 따라 다른 유일한 모듈 |
| `benchmark` | (배포 안 함) | JDBC·JPQL·Criteria API·Spring Data JPA·lambdaQL 비교(JMH, 결과 `docs/design/BENCHMARK.md`) |

두 공통 모듈은 Boot 4로 컴파일하고, 테스트는 세 가지로 돈다: `test`(Boot 4, JDK 21, ASM), `testBoot3`(같은 컴파일 결과를 Boot 3.5.16 런타임으로, JDK 21), `testClassFile`(Boot 4, JDK 25, `java.lang.classfile`). Hibernate 6용 SQL 정답은 `query/src/test/resources/expected-sql/hibernate6/`.
Boot BOM은 모듈의 `gradle.properties`의 `lql.springBoot`로 고른다(루트 기본 4.1.2, `spring-boot-starter-boot3`는 3.5.16). `testBoot3`의 BOM 버전은 `lql.springBoot3`(기본 3.5.16, 결정 D55).

구현된 범위(세부는 9절):

- 조회: `where`와 결과 함수(`toList`, `toSet`, `first`, `one`, `count`, `exists`), 정렬·페이징과 외부 정렬 정책(D43)
- 서브쿼리(`sub`, 서브쿼리 안 조인 포함), `select`·`groupBy`·`having`·`Agg`, 명시적 조인(D44, D45, D51), 파생 테이블·CTE(M8-2, CTE 재사용)
- DML: update·insert·delete·upsert, `limit`·`executeOne()`(D41), 대입 표기 setter와 `Dml.value`(D49), 값 안의 서브쿼리
- 저장 프로시저와 DB 함수(M11), SARGable 경고와 모드(PR8, D50)
- 메시지: `[LQL-xxxx]` 코드, 영어·일본어·중국어·한국어(D33)
- 분석 캐시: EntityManagerFactory별 공유(D47)
- Spring Data JPA 모듈(M12): `main`은 Spring Boot 3.4.2, `feature/boot4`는 Spring Boot 4.1.2로 테스트
- 클래스 파일 읽기(`feature/boot4`, D52): Java 21~23은 ASM, Java 24 이상은 `java.lang.classfile`(Multi-Release JAR)

테스트: 세 DB(H2 2.3.230, MariaDB 10.11.18, Oracle Free 23.26.3)에서 모듈 전체 통과(2026-11-19 실측). `main` 241개. `feature/unified-boot`는 다섯 DB(H2·MariaDB·Oracle·PostgreSQL·MySQL)에서 Boot 라인마다 250개, `test`(Boot 4, JDK 21) 250개, `testBoot3`(Boot 3, JDK 21) 250개, `testClassFile`(Boot 4, JDK 25) 250개(2026-11-23). 2026-11-26 다시 실측: 다섯 DB 모두 `test`·`testBoot3`·`testClassFile` 각 580개 통과(D74~D77 포함). 2026-12-01: D80 반영 후 다섯 DB × 세 태스크 각 584개 통과, 남은 `SQ_` 객체 0(`.claude/tools/test/all.sh`). 2026-12-29(1.1.1): 다섯 DB × 세 태스크 각 886개. 첫 실행의 실패는 수정하거나 재실행해 통과(Oracle은 접속 끊김과 접속 시간 초과). 예외는 MariaDB `testBoot3`의 간헐 실패 `derivedInnerLimit` 하나(동순위 정렬 문제, `4fe761d`에서 수정). `testJta` 12개 통과. 건너뜀은 DB별 H2 16·MariaDB 10·Oracle 9(2026-11-23 기준). Kotlin 람다 테스트는 `query/src/test/kotlin`에 별도 소스 세트로 있다.

Maven Central 배포: 0.0.1(2026-11-24), 0.0.2(2026-11-25, D67~D71, 커밋 `319bb9f`, 배포 `da3fd53b-95f7-447f-988a-81a80f21d546`), 0.0.4와 1.0.0(2026-12-03), 1.1.0(2026-12-19, D87, D88, 분석 캐시 키 수정, GitHub Actions 배포), 1.1.1(2026-12-29, D89~D91, GitHub Actions 배포), 1.1.2(2026-12-29, D92, 1.1.1 회귀 수정). 상세는 6.4. 매뉴얼의 의존성 예제는 배포된 최신 버전을 쓰고, 버전을 올리면 배포한 뒤에 바꾼다.

---

## 3. 빌드·개발 환경

| 항목 | 값 / 주의 |
|---|---|
| JDK | **21**(`jvm.version=21`, Java toolchain) + **24 이상 하나**(D52). 21은 컴파일(Java·Kotlin)과 `test`, 24 이상은 `src/main/java24` 컴파일(`--release 24`)과 `testClassFile`. 버전은 `-Plql.classfile.jdk`(기본 25). 없는 JDK는 foojay toolchain resolver(`settings.gradle`, 2026-11-24)가 내려받음. 설치된 JDK를 못 찾으면 `~/.gradle/gradle.properties`의 `org.gradle.java.installations.paths`에 등록(이 PC: Homebrew `openjdk@25`) |
| Gradle | wrapper **9.9.1**(`main`은 8.10). 데몬 JVM은 `gradle/gradle-daemon-jvm.properties`(`toolchainVersion=25`, 2026-11-24 21에서 변경)로 고정. 컴파일과 기본 테스트는 toolchain 21이라 데몬 JDK와 무관 |
| IntelliJ | Gradle JVM을 25로 지정(데몬 JVM과 같게) |
| 의존성 | `feature/boot4`: Spring Boot BOM 4.1.2(Hibernate ORM 7.4.13), Kotlin 2.3.21(테스트만), ASM 9.11.1(`implementation`: 사용자에게는 런타임 전용, 2026-11-19) |
| ASM | 새 JDK 릴리스마다 최신 ASM으로 갱신한다. 구버전은 새 클래스 파일 버전을 읽지 못한다(D9). `feature/boot4`에서는 Java 21~23 실행에서만 쓰고, 24 이상은 `java.lang.classfile`(D52) |
| 테스트 DB | `application-test.yaml`(H2, `ddl-auto: create-drop`). `-Dlql.db=mariadb|oracle`이면 `lql-db-<이름>.yaml`을 `spring.config.import`로 읽는다. 테이블은 `SqPrefixNamingStrategy`로 `SQ_` 접두가 붙는다 |

자주 쓰는 명령:

```bash
./gradlew -q test -Dlql.db=h2                      # 전체(모든 모듈), DB: h2 | mariadb | oracle
                                                   # feature/boot4: test(JDK 21, ASM) 뒤에 testClassFile(JDK 25 + jar)이 이어서 돎
./gradlew -q :query:test --tests '*JoinQueryTest*' -Dlql.db=oracle
./gradlew -q :query:test --tests '*SqlByDatabaseTest*' -Dlql.db=mariadb -Dlql.sql.update=true   # SQL 정답 파일 갱신
```

결과는 `*/build/test-results/test/*.xml`과 `*/build/test-results/testClassFile/*.xml`에서 읽는다. `--tests` 필터는 `testClassFile`에도 넘어간다. SQL 정답 파일은 `query/src/test/resources/expected-sql/{h2,mariadb,oracle}.sql`이고, 매뉴얼의 DB별 SQL은 여기서 옮긴다. SQL이 바뀌면 테스트가 실패하므로 확인한 뒤 DB마다 `-Dlql.sql.update=true`로 다시 쓴다.

Javadoc 빌드는 `--snippet-path src/test/java`를 쓴다. Javadoc의 `{@snippet ... region="이름"}`이 가리키는 테스트 구간이 없으면 빌드가 실패한다.

---

## 4. 핵심 설계 원칙 (상세: ROADMAP 결정 표)

- 람다는 **실행하지 않는다**. 바이트코드만 읽는다. 캡처 값만으로 된 식(`p.trim()`, `min.intValue()`)은 Java에서 계산해 바인딩한다.
- **람다 안의 메서드와 비교는 모두 SQL 의미를 따른다(D48).** 결과가 Java와 다를 수 있으면 DEBUG `LQL-5009`. null 캡처 값과의 비교는 NULL을 바인딩하고 실행 시 WARN `LQL-4045`(일치형 자동 언박싱은 DEBUG).
- where의 연관 경로는 inner join, 정렬·select 전용 경로는 left join(필수 연관은 inner, A4). DML의 비FK 연관 경로는 상관 스칼라 서브쿼리(U9).
- DELETE의 서브쿼리가 대상 테이블을 읽으면 대상 id를 파생 테이블로 먼저 읽는다(U17, MariaDB 1093).
- 정수 열과 정수 형태가 없는 값(2.5)의 비교는 적은 값 그대로(상수는 리터럴, 캡처 값은 `main`에서 BigDecimal 바인딩, `feature/boot4`에서 소수 리터럴 `2.5BD`, D48 B8).
- 대입은 setter 또는 `Dml.value(열, 값)`. 대입 람다의 두 번째 인자(insert … select는 세 번째)는 서브쿼리 `sub`(D49).
- 외부 정렬은 `SortPolicy`(OFF·INFO·WARN·STRICT, 기본 INFO, D43), SARGable은 `SargablePolicy`(OFF·WARN·STRICT, 기본 WARN, D50). 둘 다 EntityManagerFactory별 등록과 Spring 프로퍼티(`lambdaql.sort.*`, `lambdaql.sargable.mode`).
- 분석 결과는 EntityManagerFactory별로 공유하는 캐시에 둔다(D47). 정책 검사(SARGable 등)는 캐시에 넣을 때 한 번 한다.

---

## 5. 다음 작업

1. **번역**: `PENDING-TRANSLATION.md`의 항목을 en → ja → zh 순서로 반영한다(작성자 결정, 언어마다 순서대로). 31쪽이 한국어와 달라져 있어 바뀐 페이지를 통째로 다시 옮기는 방식이 정확하다. 2026-11-19에 en 작업을 시작했다가 작성자 요청으로 중지했다(변경 없음).
2. **Spring Boot 4 지원**: `feature/boot4` 브랜치에서 진행 중(10절). 세 DB 테스트 통과, 남은 일은 jar 하나(D52) 구현과 매뉴얼 갱신.
3. **남은 미구현·v0.2 후보**(9절과 ROADMAP 기준): MariaDB `lateral` 재작성(Q4), `SortSpec`의 조인 형태, 집계 기준 정렬, Oracle 오버로드 선택, CASE WHEN 2단계 이후, insert의 조인, 엔티티 11개 이상 조인, 복합 키 엔티티의 `limit`·`executeOne()`, U11·U12·U15 검사.

---

## 6. 검증 환경과 재현 방법

### 6.1 DB(로컬 docker)

| DB | 접속 | 사용 범위 |
|---|---|---|
| MariaDB 10.11.18 | 컨테이너 `mariadb`, `127.0.0.1:3306`, user `root` | **스키마 `lql_verify`만**. 다른 스키마, 전역 변수, `sql_mode`는 건드리지 않는다. 테스트 커넥션 풀은 2(최대 연결 수 초과 방지) |
| Oracle Free 23.26.3 | 컨테이너 `oracle`, `jdbc:oracle:thin:@127.0.0.1:1521/FREEPDB1`, user `lql` | **스키마 `LQL`만**. 끝나면 `purge recyclebin` |
| H2 2.3.230 | 인메모리 | – |

**비밀번호 취급**: 컨테이너 환경 변수에서 실행할 때만 읽어 `LQL_DB_PASSWORD`에 넣고, 출력·로그·파일에 남기지 않으며 끝나면 `unset`한다.

```bash
export LQL_DB_PASSWORD="$(docker inspect mariadb --format '{{range .Config.Env}}{{println .}}{{end}}' | sed -n 's/^MARIADB_ROOT_PASSWORD=//p')"
export LQL_DB_PASSWORD="$(docker inspect oracle --format '{{range .Config.Env}}{{println .}}{{end}}' | sed -n 's/^APP_USER_PASSWORD=//p')"
```

실측용으로 만드는 객체는 `SQ_` 접두를 붙이고 끝나면 지운다. 정리 확인: MariaDB `information_schema`의 `SQ\_%` 테이블·루틴 수, Oracle `user_objects`의 `SQ_%` 수가 0.

**한 번에 한 세션만 테스트한다.** 빌드 폴더(`query/build`)와 두 DB 스키마를 공유하므로 두 세션이 동시에 돌리면 결과 파일이 지워지고 서로의 테이블을 지운다(2026-11-19 발생). 다른 세션이 작업 트리의 미커밋 파일을 함께 커밋한 일도 있었다.

**테스트 컨텍스트 캐시**: 테스트 클래스마다 Spring 컨텍스트가 하나씩(약 64개) 생기고 모두 같은 `SQ_` 테이블을 `create-drop`으로 쓴다. Spring 기본 캐시(32개)를 넘으면 오래된 컨텍스트가 닫히면서 테이블을 지워, 다른 테스트의 `seed`가 실패하고 연결 풀(2개)이 바닥나 실행이 멈춘다(2026-11-26 Boot 3 + MariaDB). `query/src/test/resources/spring.properties`의 `spring.test.context.cache.maxSize=128`과 `lql-db-*.yaml`의 `idle-timeout: 10000`으로 막았다. 테스트 클래스가 128개 가까이 늘면 한도를 올리거나 컨텍스트를 합친다.
중첩 테스트 클래스의 `@SpringBootTest`(다른 설정의 컨텍스트)도 컨텍스트마다 연결 풀을 따로 가진다(MariaDB는 컨텍스트마다 풀 크기 2). DB 실행이 연결 대기로 멈추면 풀 설정을 바꾸기 전에 컨텍스트 수부터 확인한다. 매뉴얼 예제처럼 빈 메서드만 확인하면 되는 경우는 새 컨텍스트 대신 빈 메서드를 직접 호출한다(`ManualJavaSpringTest.ownSpringQueryBuilderBean`).

**잠금 대기 제한**: 두 모듈의 `lql-db-mariadb.yaml`, `lql-db-mysql.yaml`은 Hikari `connection-init-sql`로 연결마다 `innodb_lock_wait_timeout=20`, `lock_wait_timeout=60`을 건다(확인: `DatabaseSelectionTest.lockWaitsAreLimited`). 원인: REPEATABLE READ에서 인덱스 없는 조건의 `UPDATE`는 읽은 행과 간격을 모두 잠가, 동시에 열린 두 트랜잭션의 테스트(`SpringTransactionTest`)가 서로 기다렸고 남은 잠금 때문에 다음 컨텍스트의 스키마 삭제가 메타데이터 잠금을 기다려 2시간 멈췄다(2026-12-10 MariaDB). 동시에 열린 트랜잭션의 DML은 기본 키 조건으로 쓴다.

**전체 재실행**: Gradle은 환경 변수(`LQL_DB_PASSWORD` 등)를 작업 입력으로 보지 않으므로, DB만 바꿔 다시 돌리면 테스트 작업이 최신으로 판정되어 건너뛸 수 있다. `--rerun`은 바로 앞의 작업 하나에만 적용되므로 `test`, `testBoot3`, `testClassFile`을 모두 다시 실행하려면 `--rerun-tasks`를 쓴다(작업 하나만 돌리는 `testJta`는 `--rerun`으로 충분).

**JTA(Atomikos) 검증 환경(D87, D88)**: JTA는 `spring-data-jpa` 모듈의 소스 세트 `jtaTest`(`src/jtaTest`)와 작업 `testJta`가 맡는다. 구성은 Boot 4, Atomikos 6.0.1 스타터 자동 설정, XA 대상 DataSource를 `LazyConnectionDataSourceProxy`로 감싼 형태이다. DB는 MariaDB XA(`AtomikosDataSourceBean` + `org.mariadb.jdbc.MariaDbDataSource`)이다.

```bash
export LQL_DB_PASSWORD="$(docker inspect mariadb --format '{{range .Config.Env}}{{println .}}{{end}}' | sed -n 's/^MARIADB_ROOT_PASSWORD=//p')"
./gradlew :spring-data-jpa:testJta -Dlql.db=mariadb --rerun
unset LQL_DB_PASSWORD
```

- 실행 조건: `-Dlql.db=mariadb`일 때만 실행하고 그 밖에는 건너뛴다(`SKIPPED`). `test`, `testBoot3`, `check`에 연결하지 않았다. 접속 값은 `LQL_MARIADB_URL`, `LQL_MARIADB_USER`, `LQL_DB_PASSWORD`이고 기본값은 `lql-db-mariadb.yaml`과 같다.
- 클래스패스 분리: `jtaTest`는 `test`의 클래스패스와 섞이지 않는다. Atomikos 스타터가 `test`나 `testBoot3`에 들어가면 자동 설정이 기존 모든 테스트 컨텍스트를 JTA로 바꾼다. Boot 3 + Atomikos는 범위 밖이다(Boot 4 기준).
- Atomikos 트랜잭션 로그: `testJta`는 `com.atomikos.icatch.log_base_dir`을 `spring-data-jpa/build/jta-tmlog`로 지정한다. 기본값은 작업 디렉터리라 모듈 폴더에 `tmlog*.log`가 생기고, 남은 로그는 다음 실행의 복구에 쓰일 수 있다.
- 테이블: `SQ_JTA_BOX`, `SQ_JTA_PART`(`create-drop`). 정리 확인은 위 `SQ_` 개수와 같은 방식(`bash .claude/tools/test/leftovers.sh`)에 `xa recover`(`docker exec mariadb sh -c 'mariadb -uroot -p"$MARIADB_ROOT_PASSWORD" -N -e "xa recover"'`)를 더한다. 둘 다 비어 있거나 0이어야 한다.
- 필수 설정 `spring.jpa.properties.hibernate.connection.handling_mode=DELAYED_ACQUISITION_AND_RELEASE_BEFORE_TRANSACTION_COMPLETION`(`application-jta.properties`): 이 설정이 없으면 JTA 트랜잭션의 두 번째 문장에서 `XAER_INVAL`로 실패하고, lambdaQL 없는 일반 JPA 코드도 같다(임시 프로젝트 실측). 이 설정을 빼면 `jtaTest`의 6개 테스트가 모두 실패한다(2026-12-09 실측, 원인 메시지는 다시 확인하지 않음). 원인은 다음으로 추정한다(기전 미측정). JTA에서 Hibernate의 기본값은 문장마다 연결을 돌려주는 `DELAYED_ACQUISITION_AND_RELEASE_AFTER_STATEMENT`이므로, Atomikos가 문장마다 XA 브랜치를 중단하고 재개하고 MariaDB가 재개를 거부하는 것으로 보인다.
- 확인 범위(실측, 2026-12-09, Boot 4.1.2, Hibernate 7, Atomikos 6.0.1, MariaDB 10.11): `JtaTransactionManager` 등록, JTA 트랜잭션 안의 컬렉션 `fetch`(엔티티가 영속성 컨텍스트에 속하고 컬렉션이 초기화됨), 트랜잭션 밖의 `fetch`(준영속, 초기화됨), JTA 트랜잭션 안의 `toStream()`(LAZY 접근과 스트림 도중의 다른 쿼리 포함 전체 행), 트랜잭션 밖의 `toStream()`(`LQL-4056`)과 DML(`LQL-4024`)의 실패. 테스트는 `JtaFetchStreamTest`이다.
- 트랜잭션 핸들(D88, 실측 2026-12-09): `JtaTransactionHandleTest`. 자동 설정의 빌더가 `SpringQueryBuilder`이고 핸들이 `JtaTransactionManager`의 `REQUIRES_NEW`로 동작(바깥 트랜잭션 중단과 재개), 격리 수준 지정은 기본 설정에서 `InvalidIsolationLevelException`, `allowCustomIsolationLevels`만 켜면 무시(lambdaQL은 연결에 설정하지 않음), 읽기 전용 DML `LQL-4058`, 로컬 모드 `LQL-4059`. 격리 수준을 실제로 적용하는 DataSource 계층(설계 D88의 세 조건)은 설계 단계에 저장소 밖 구성(Spring Boot 4, Atomikos 6.0.1, MariaDB 10.11 XA)에서 실측했고, 이 구성에는 재현하지 않았다.

**가상 스레드 pinning 확인(D88, 실측 2026-12-09, JDK 21.0.7)**: 트랜잭션 핸들을 코루틴, Reactor, 가상 스레드 100개에서 쓰는 테스트를 JFR 이벤트 `jdk.VirtualThreadPinned`(임계값 0ms)를 켜고 실행했다.

- 실행한 테스트: 세 DB 모두 `KotlinTransactionTest` 11개, `ReactiveStreamTest` 5개, `VirtualThreadTransactionTest` 2개(합계 18개)를 `test` 작업에서 실행했다. DB는 H2, MariaDB(Connector/J 3.5.6, 풀 크기 2), PostgreSQL(pgjdbc)이다. Oracle과 MySQL은 실행하지 않았다.
- SQL 로그를 켠 기본 설정(`spring.jpa.show-sql: true`, `org.hibernate.SQL: trace`)의 결과(실측): H2 1건, MariaDB 18건, PostgreSQL 7건. 모든 이벤트의 스택에 Gradle 테스트 작업자의 출력 캡처(`TestOutputRedirector`) 프레임이 있었고, lambdaQL, JDBC 드라이버(H2, MariaDB, pgjdbc), HikariCP의 프레임에서 난 이벤트는 없었다. 이전 실행은 범위가 달라 직접 비교하지 않는다. MariaDB 15건은 `VirtualThreadTransactionTest`만 실행했을 때이고, PostgreSQL 13건은 세 클래스를 실행했을 때이다(당시 테스트 구성이 지금과 조금 달랐다). 같은 범위로 반복한 실행의 건수 차이는 확인하지 않았다.
- 기전(추정, 기전 미측정): Hibernate의 SQL 로그가 `System.out`에 쓰고, 가상 스레드가 Gradle의 출력 캡처 잠금을 기다리는 동안 pinning이 일어나는 것으로 보인다.
- 원인 확인 실험(실측): 같은 JFR 설정으로 SQL 로그를 끄고(`SPRING_JPA_SHOW_SQL=false`와 `org.hibernate.SQL`, `orm.jdbc.bind`, `type.descriptor.sql` 로그 수준 `OFF`, SQL 출력이 테스트 결과에 없음을 확인) 세 DB에서 같은 18개 테스트를 다시 실행하니 세 DB 모두 0건이었다. 풀 크기를 넘는 스레드의 연결 대기(MariaDB 풀 크기 2)도 pinning 없이 끝났다.
- 방법: 저장소 밖의 init script로 테스트 JVM에 `-XX:StartFlightRecording:...jdk.VirtualThreadPinned#threshold=0ms`를 준다. `-Djdk.tracePinnedThreads=full`도 함께 주었으나 Gradle 작업자 안에서는 아무것도 출력되지 않았다(같은 코드를 단독 `java`로 실행하면 출력됨). 그래서 보고는 JFR(`jfr print --stack-depth 80 --events jdk.VirtualThreadPinned`)로 읽는다.
- 범위: 핸들의 begin, update, commit, close(`VirtualThreadTransactionTest`), 코루틴 재개 중의 핸들 사용, 취소와 시간 초과의 롤백, Spring 패턴 1, 2(`KotlinTransactionTest`), `Flux.using`(`ReactiveStreamTest`)이다. `ReactiveStreamTest`의 `toStream()`은 `boundedElastic` 스레드에서 실행하므로 가상 스레드에서의 `toStream()`이 아니다.
- 미측정: 가상 스레드에서의 `toStream()`과 `fetch`, Oracle, MySQL.

### 6.2 실측 근거의 위치(⚠️ `/tmp`, 재부팅하면 사라질 수 있음)

| 주제 | 경로 |
|---|---|
| 초기 조사(ExTree·FluentJPA·Jinq 소스, **이 안에서 빌드 실행 금지**) | `/tmp/lql-research/` |
| NOT·3값 논리, 정렬 문법, Kotlin 패턴, D20 실측 | `/tmp/lql-notlogic/`, `/tmp/lql-sort/`, `/tmp/lql-kt/`, `/tmp/lql-d20/` |
| DML 의미 실측 | `/tmp/lql-dml/` |

장기 보존이 필요하면 소스(`*.java`, `*.kt`, `*.py`)와 요약(`*.md`)만 저장소로 옮긴다.

### 6.3 개발 도구(`.claude/tools/`, 로컬 전용)

| 도구 | 용도 |
|---|---|
| `i18n/catalog.py`, `i18n/gen.py` | 메시지 카탈로그 생성기(7절) |
| `docs/check_ko.py` | 한국어 매뉴얼 검사(링크, 앵커, 일부 테스트 구간) |
| `docs/check_translation.py <lang>` | 번역 검사(낡음 안내, 앵커, 코드 블록, 남은 한글, 링크) |
| `docs/sync_sql.py check\|diff\|write [rev]` | 한국어 매뉴얼의 DB별 SQL 블록을 `expected-sql`에서 다시 만듦 |
| `docs/check_regions.py` | 한국어 매뉴얼의 테스트 구간 사본 전체를 테스트 소스와 대조 |

`.claude/`는 전역 gitignore(`~/.gitignore_global`)로 git에서 제외하므로 이 도구들은 저장소에 없고 작업 PC에만 있다. 실행 방법은 `.claude/tools/README.md`에 있다. 다른 PC에서 작업하려면 이 폴더를 따로 복사한다.

---

### 6.4 Maven Central 배포(D64, D65)

배포는 `main`에서만 합니다. `main`에 `gradle.properties`의 버전 변경이 푸시되면 GitHub Actions의 "Publish to Maven Central" 작업이 그 버전을 자동으로 배포합니다. 이미 Maven Central에 있는 버전이면 건너뜁니다(D72). 손으로 실행할 수도 있습니다(`.github/workflows/publish.yml`).

| 단계 | 내용 | 상태 |
|---|---|---|
| 네임스페이스 | Central Portal의 `io.github.lambdaql`. GitHub 조직 인증은 포털이 준 키 이름으로 `github.com/lambdaql`에 공개 저장소를 만들어 확인 | 인증 완료(2026-11-24, 작성자) |
| 사용자 토큰 | central.sonatype.com > Account > Generate User Token. 저장소 Secrets `CENTRAL_USERNAME`, `CENTRAL_PASSWORD`. 이 PC는 `~/.gradle/gradle.properties`의 `centralUsername`, `centralPassword` | 이 PC 등록, 인증 확인(읽기 API 200). Secrets는 `bash .claude/tools/release/set-secrets.sh`로 등록(작성자 실행 대기) |
| GPG 키 | ed25519 `F48A35D85635ED69`(작성자 생성, 2026-11-24), keyserver.ubuntu.com과 keys.openpgp.org(이메일 인증)에 공개 키 등록. `gpg --send-keys`는 실패를 알리지 않으므로 Ubuntu는 `/pks/add`로 올리고 조회 결과의 본문까지 확인할 것(상태 200에 "Not Found" 본문이 옴). 이 PC는 `signing.gnupg.keyName`으로 로컬 gpg가 서명. Secrets `SIGNING_KEY`(`gpg --armor --export-secret-keys F48A35D85635ED69`), `SIGNING_PASSWORD` | 공개 키 등록 완료. 이 PC는 pinentry-mac. 이 키의 암호는 Secrets에 등록하지 못했고(작성자가 암호를 모름), 0.0.3·0.0.4·1.0.0의 Actions 배포가 서명 단계(`PGPException: checksum mismatch`)에서 실패한 원인이다. 0.0.1~1.0.0은 이 키로 서명 |
| CI 서명 키(2026-12-19 교체) | RSA 4096 `45C97110C1E5D20A`(지문 `4F731A1D522E3D76F311A4EB45C97110C1E5D20A`), UID `lambdaQL release signing (CI)`(이메일 없음), 만료 2029-12-18. Windows PC에서 생성(Git의 gpg는 `--homedir`에 `/c/...` 형식 경로가 필요). 비밀 키와 암호는 에이전트 키링 `LAMBDAQL_SIGNING_KEY`(armored의 base64), `LAMBDAQL_SIGNING`에 보관 | Secrets `SIGNING_KEY`, `SIGNING_PASSWORD` 등록, 공개 키를 keyserver.ubuntu.com과 keys.openpgp.org에 등록(조회 확인). 1.1.0부터 이 키로 서명. 만료 전에 기간을 늘리고 공개 키를 다시 올릴 것 |
| 실행 | Actions > Publish to Maven Central > Run workflow(branch: `main`), 또는 이 PC에서 `main` 커밋으로 `./gradlew centralUpload`. 기본 `USER_MANAGED`는 검증 뒤 포털의 Publish 버튼을 기다림 | 0.0.1을 이 PC에서 업로드(커밋 `e369749`), 배포 `2741a474-e91e-42a2-9000-e430f364303e` 검증 통과(VALIDATED, 2026-11-24). 앞선 두 번은 공개 키를 찾지 못해 실패 후 삭제. Publish 후 2026-11-24 19:34 PUBLISHED, repo1.maven.org에서 네 모듈 확인. 0.0.4(커밋 `26b07dc`)를 2026-12-03 이 PC에서 업로드, 배포 `680d566c-44dd-4ec9-b797-720eeaf86464` 검증 통과 후 API로 Publish. 0.0.3은 GitHub Actions 업로드가 실패(Secrets 미등록)해 Central에 없음. 1.0.0을 같은 날 이 PC에서 업로드(작성자 지시 "버전 1.0.0 으로 central 까지 배포", 커밋 `5f63666`, 배포 `37a62aa7-33ce-461c-b6b2-6e4a9c178701`). 0.0.4와 1.0.0 모두 PUBLISHED, repo1.maven.org에서 네 모듈 확인(2026-12-03). 1.1.0(커밋 `df8f991`)은 `main` 푸시의 자동 실행이 서명에서 실패(run 50478225994)해, CI 서명 키 교체 뒤 수동 실행(AUTOMATIC, 테스트 생략: 같은 커밋의 앞선 실행에서 통과)으로 업로드(run 50479106146, 배포 `00ad33d0-3721-43f0-bfa3-9f941ae6b46a`). 2026-12-19 20:09 repo1.maven.org에서 네 모듈 확인, `.pom.asc`를 새 공개 키로 검증(Good signature). 1.1.1(커밋 `ab6e728`)은 `main` 푸시의 자동 실행으로 배포(run 52473063506, 배포 `d680ffda-848c-4ace-b84f-cf80bcc67b08`), 2026-12-29 16:44 PUBLISHED, repo1.maven.org에서 네 모듈 확인. 버전을 올리기 전에 `./gradlew centralBundle`로 javadoc 오류를 확인할 것(테스트는 javadoc을 실행하지 않음). 1.1.2(커밋 `08be58c`)도 자동 실행으로 배포(run 52495184396, 배포 `fc7612a0-22ef-47ef-a442-85d4093557b3`), 2026-12-29 19:08 repo1.maven.org에서 네 모듈 확인 |

빌드 작업:

- `./gradlew centralBundle`: 모든 모듈을 `build/staging-deploy`에 쓰고 `build/central-bundle.zip`으로 묶습니다. 모듈마다 jar, sources jar, javadoc jar, POM, Gradle 모듈 메타데이터와 체크섬이 들어갑니다. 서명 키가 있으면 `.asc`도 들어갑니다.
- `./gradlew centralUpload`: 번들을 Central Portal API(`/api/v1/publisher/upload`)로 올립니다. 토큰이나 서명 키가 없으면 업로드 전에 실패합니다.
- 서명 키가 없으면 서명하지 않으므로 `publishToMavenLocal`은 개발 PC에서 그대로 동작합니다.

한 번 올린 버전은 Maven Central에서 지우거나 덮어쓸 수 없습니다. 첫 배포는 `USER_MANAGED`로 올려 포털에서 파일을 확인한 뒤 Publish를 누릅니다.

## 7. 메시지 카탈로그 생성기

`LqlMessage.java`와 `LqlMessages{,_ja,_ko,_zh}.properties`는 생성 결과다. 원본은 로컬 전용 `.claude/tools/i18n/catalog.py`(항목: 키, 코드, 인자 수, en, ko, ja, zh)이고 `python3 .claude/tools/i18n/gen.py`로 다시 쓴다. 생성 결과를 직접 고치지 않는다.

- 코드를 추가할 때 3xxx는 `# ---- 4xxx rendering and running` 앞, 4xxx는 `("INTERNAL_ERROR"` 앞, 5xxx는 목록 끝에 넣는다.
- 쓰지 않게 된 코드는 지운다(예: LQL-3040). 같은 번호를 다른 뜻으로 다시 쓰지 않는다.

---

## 8. 작업 규칙과 함정

- **커밋과 푸시는 작성자 요청이 있을 때만.** 결정이 필요한 사항은 작성자에게 확인한 뒤 ROADMAP 결정 표에 "작성자 결정(날짜)"로 기록한다. 작성자에게 묻는 질문은 한국어로 쓴다.
- **매뉴얼은 한국어가 원본**이다. 기능이 바뀌면 한국어 페이지만 고치고, 번역본에 옮길 내용은 `PENDING-TRANSLATION.md`에 적는다. 구현·테스트 현황은 매뉴얼이 아니라 이 문서 9절에 둔다.
- **예제는 테스트 코드에서 가져온다.** 테스트에 `// @start region="이름"` … `// @end`로 구간을 표시하고, Javadoc은 `{@snippet class="…Test" region="이름"}`, 매뉴얼은 같은 구간을 바이트 단위로 옮기고 테스트 파일 링크를 붙인다. Java와 Kotlin 예제는 트랙별로 나눈다(`docs/manual/<언어>/java/`, `.../kotlin/`).
- 문서와 대화는 한국어, **코드 주석과 Javadoc은 쉬운 영어**(모든 공개 요소에 설명, `@param`, `@return`, `@throws`, 예제). 한국어 문서는 korean-docs 문체 규칙을 따른다(명사구 제목, 짧은 문단, 실측·미측정 표기).
- **라이선스**: ExTree(LGPL)·FluentJPA(AGPL/LGPL) 코드는 복사하지 않는다(개념만 참고). ROADMAP에 특허 조사 흔적을 남기지 않는다.
- **바이트코드 함정**
  - float·double 비교의 `cmpl`·`cmpg` bias로 소스 연산자를 복원한다. bias를 버리지 않는다.
  - 상수 접기로 퇴화 jump, 원자 소멸, 단독 goto가 생긴다.
  - Kotlin은 조건 jump 시점에 값 스택이 비어 있지 않은 패턴(`?.`, `?:`, 자동 null 확인)이 흔하다.
  - 자기 기본형으로 꺼내는 언박싱(`Double.doubleValue()`)은 javac의 자동 언박싱과 구분할 수 없어 자동 언박싱으로 본다(D48).
- **Hibernate 함정(6.6.5 실측)**
  - 정수 열의 파라미터에 소수를 바인딩하면 `CoercionException`, IN 목록은 조용히 자른다. BigDecimal 타입을 명시해 바인딩한다(B8). Hibernate 7.4는 그 바인딩도 `QueryArgumentException`으로 거부해 `feature/boot4`는 소수 리터럴(`2.5BD`)을 쓴다.
  - UPDATE·DELETE HQL에 조인 문법이 없다. 엔티티 `select distinct`, 파생 테이블·CTE 조인, 서브쿼리 안 엔티티 조인은 받는다(D51).
- **DB 함정**
  - MariaDB: `NULLS FIRST/LAST` 없음(Hibernate가 CASE로 흉내), DELETE가 자기 테이블을 읽으면 1093(UPDATE는 10.11에서 동작), 기본 collation `_ci`, NaN 저장 불가.
  - Oracle: `''`를 NULL로 저장, `NLS_SORT`가 JVM locale을 따름, `@Lob` 열은 정렬·distinct·group by 불가(ORA-22848/22849).
  - H2만으로는 NULL 정렬 위치, `''`=NULL, 평가 순서 같은 차이를 확인할 수 없다. 완료 기준은 세 DB다.

---

## 10. Spring Boot 4 브랜치(`feature/boot4`, 2026-11-19 진행 중)

`feature/engine-core`(커밋 `3e671bc`)에서 갈라졌다. 작성자 지시: Boot 4를 지원한 뒤 JDK를 올리고, ASM 대신 JVM 기본 기능(Class-File API, `java.lang.classfile`)으로 구현해 **Boot 4판은 ASM판과 JVM판 두 가지**를 둔다.

### 10.1 Boot 4.1.2로 올린 내용(실측)

- BOM `spring-boot-dependencies:4.1.2`: Hibernate 7.4.13, Spring Framework 7.0.10, Spring Data 2026.0, Jakarta Persistence 3.2, JUnit 6.0.3. 코어 메인 코드는 수정 없이 컴파일됨.
- Spring Data 4: `PropertyPath`, `PropertyReferenceException`이 `org.springframework.data.core`로 이동.
- Boot 4: `@EntityScan`이 `org.springframework.boot.persistence.autoconfigure`로 이동(테스트 25개 파일).
- JUnit 6: `testRuntimeOnly 'org.junit.platform:junit-platform-launcher'`를 명시해야 함(Gradle 내장 런처는 버전이 맞지 않아 테스트 발견 실패).
- Hibernate 7 SQL 차이: 파생 테이블 열 별칭 `t1_0(id)` → `t1_0(c0)`. SQL 정답 파일 6개를 다시 만듦.
- B8(정수 열과 2.5): Hibernate 7은 BigDecimal 타입을 지정한 바인딩도 거부(`QueryArgumentException`). 숫자 리터럴(`e0.cnt >= 2.5BD`, IN은 `(2.5BD, 3.0BD)`)로 바꿈. Hibernate 6.6에서도 동작하는 형태. D37(캡처 값은 바인딩)의 예외다. 매뉴얼(한국어)의 B8 설명은 2026-11-19에 고침. 숫자 리터럴의 실행 계획(실측): 세 DB 모두 SQL은 `cnt>=2.5`처럼 열을 그대로 두고, MariaDB `type=range`, Oracle은 힌트로 `INDEX RANGE SCAN`(힌트 없이 3000행에서는 정수 리터럴 `>= 99`와 같게 전체 스캔).
- `HibernateFunctions.tableAndColumn`: Hibernate 7에 없는 `getPropertyColumnNames` 대신 `findAttributeMapping` + `SelectableMapping`(6·7 공통)으로 바꿈.

테스트 결과(2026-11-19, 10.2 수정 뒤): 세 DB 모두 241개 통과(건너뜀 H2 16·MariaDB 10·Oracle 9). D52 구현 뒤의 결과는 10.3.

### 10.2 Boot 4에서 고친 실패(2026-11-19 해결)

1. **MariaDB UPDATE·DELETE의 연관 경로(U9)**: 서브쿼리 안의 바깥 FK를 `e0.customer.id`로 쓰면 Hibernate 7.4가 MariaDB에서 `from SQ_customers c1_0, SQ_customers c2_0`처럼 쓰지 않는 조인을 붙여 "Subquery returns more than 1 row"가 났다. `s1.id = fk(e0.customer)`로 바꿈. 세 DB에서 실측: MariaDB는 `c2_0`가 사라지고, H2·Oracle은 이전과 같은 SQL. 조건의 `e0.customer.id is not null`은 세 DB 모두 조인 없이 렌더링되어 그대로 둠.
2. **Oracle `FunctionTest.sargableWarnings`**: Hibernate 7.4는 `Double`을 `BINARY_DOUBLE`로 매핑한다(6.6은 `float(53)`). 함수 인자가 `NUMBER`라 Oracle이 인덱스 식을 `"LQL"."SQ_FN_DISCOUNT"(TO_NUMBER("PRICE"))`로 저장해 문자열 비교가 어긋났다. 쿼리 `SQ_FN_DISCOUNT(price) > 100`은 힌트 없이 `INDEX RANGE SCAN SQ_IX_DISCOUNT`(EXPLAIN PLAN 실측)라 인덱스가 쓰인다. `SargableCheck`가 열을 감싼 `TO_NUMBER`·`TO_BINARY_DOUBLE`·`TO_BINARY_FLOAT`도 같은 식으로 보도록 바꿈. `tableAndColumn`과 `fn.sql()`은 Hibernate 7에서도 기대값(`SQ_orders`, `price`, `SQ_FN_DISCOUNT`)을 돌려줌(실측).

### 10.3 ASM판·JVM판: jar 하나(Multi-Release JAR) 결정(D52)

- **결정**: jar 하나. 기본 클래스는 Java 21 + ASM, `META-INF/versions/24/`에 `java.lang.classfile` 리더. JDK 24 이상에서 실행하면 ClassFile 리더를 쓴다.
- **근거**: 성능 차이는 µs 단위라 선택 요인이 아니고(ROADMAP 2.6.1), 실제 문제는 ASM의 버전 추적(2.6.2)이다. ClassFile API는 실행 중인 JDK의 클래스 파일을 항상 읽는다.
- **구현(2026-11-19, 실측)**:
  - Decoder 입력은 그대로 ASM 트리 `MethodNode`다. 버전 검사는 ASM `ClassReader`에만 있고 트리 클래스는 자료 구조라 버전 제한이 없다. 그래서 읽기만 나눴다.
  - `org.lambdaql.engine.load.MethodReader`(패키지 전용) 두 벌: `src/main/java`는 ASM `ClassReader`, `src/main/java24`는 `java.lang.classfile`로 읽어 같은 `MethodNode`를 만든다(짧은·넓은 형태는 ASM과 같은 정규 opcode로, 프레임·지역 변수 표·try-catch는 복사하지 않음). `BytecodeLoader`가 이것을 부르고, `BytecodeLoader.readerName()`이 `asm`/`classfile`을 돌려준다.
  - `query/build.gradle`: `java24` 소스 세트(JDK 25 툴체인, `--release 24`), jar의 `META-INF/versions/24`와 `Multi-Release: true`, 소스 jar도 같은 배치. jar 안 클래스 버전: 기본 major 65, versions/24 major 68(실측).
  - 테스트 태스크 `testClassFile`(`gradle/classfile-test.gradle`, `query`와 `spring-data-jpa`가 적용): JDK 25에서 lambdaql jar를 클래스패스에 둬 MR 선택을 그대로 쓴다. `test`가 끝나면 이어서 돌고(`finalizedBy`), `--tests` 필터를 넘겨받는다. `check`도 의존한다. `spring-data-jpa`의 `ReaderSelectionTest`, `query`의 `LoadExamplesTest.readerName`이 기대 리더(`lql.reader.expected`)를 확인한다.
  - `ReaderEquivalenceTest`: main·Java 테스트·Kotlin 테스트 클래스의 모든 메서드(1000개 이상)를 활성 리더와 ASM `ClassReader`로 각각 읽어 명령어(opcode, 피연산자, 점프 대상, 줄 번호)를 비교한다. 줄 번호를 1 바꾼 변조로 실패하는 것을 확인함.
  - 함정: 리더 이름을 `static final String` 상수로 두면 javac가 호출하는 쪽에 값을 복사해 MR 교체가 보이지 않는다. 메서드로 둔다.
  - 결과(2026-11-19): 세 DB 모두 `test` 244개, `testClassFile` 244개 통과. JDK 24 실행은 이 PC에 JDK 24가 없어 미측정(JDK 25.0.5.1로 확인).
- **최소 JDK**: ClassFile API는 JDK 24에서 정식(JEP 484). 24부터 지원하되 실행 확인은 25만(24는 미측정).
- **ASM 의존 범위**: `api` → `implementation`(작성자 지시, 2026-11-19). 배포 POM에서 `runtime` 범위라 사용자의 컴파일 클래스패스에는 없다. 새 ASM이 필요하면 사용자가 자기 의존성으로 올릴 수 있다.
- **Gradle**: 9.9.1로 올렸다(2026-11-19). Gradle 9에서 프로젝트 수준 `sourceCompatibility`가 없어져 `java { }` 안으로 옮겼다.

### 10.4 매뉴얼 기준(D53, 2026-11-19)

- 이 브랜치의 매뉴얼은 Boot 4판(Hibernate 7.4) 기준이다. 요구 사항, 빌드 안내, DB별 SQL 블록(155개)을 Boot 4 정답 파일에 맞췄다.
- DB별 SQL 블록은 로컬 도구로 정답 파일에서 다시 만든다(`.claude/tools/docs/sync_sql.py check|diff|write`. 분기 전 커밋 `3e671bc`의 정답 파일로 만든 결과가 당시 매뉴얼과 155개 모두 일치해 형식 규칙을 확인함). 테스트 구간 사본 대조는 `.claude/tools/docs/check_regions.py`.
- 7.4에서 실측하지 않은 Hibernate 동작 설명(프로시저 이름 바인딩, JOINED 하위 클래스 insert)은 "6.6.5 실측, 7.4 미측정"으로 둔다.

### 10.5 Spring Boot 3·4 단일 브랜치(D55, 2026-11-23)

- 근거: `feature/boot4` 코드를 Boot 3.4.2(Hibernate 6.6.5)로 돌리자 import 두 종류만 바꿔 244개 통과, Hibernate 6.6의 SQL은 분기 전 정답과 같음(HQL 주석의 `fk()` 표기 3곳만 다름).
- 처음 구성(`query-test-boot3`, `spring-data-jpa-boot3`·`-boot4`)은 작성자 질문 뒤 실측으로 단순화했다. Boot 4로 한 번 컴파일한 테스트·모듈이 Boot 3 런타임에서 그대로 통과하므로, 각 모듈의 `testBoot3` 태스크(`gradle/boot3-test.gradle`)로 충분하다. Spring Data의 `PropertyPath` 패키지 차이는 `SpringDataPaths`(리플렉션) 한 곳에서 흡수한다.
- 공유 테스트를 버전 중립으로: `@EntityScan` → `@AutoConfigurationPackage(basePackages = …)`, `PropertyReferenceException`은 단순 이름으로 확인.
- Boot 3 + MySQL에서만 나던 실패(UPDATE SET의 자기 테이블 서브쿼리, MySQL 1093)를 U22로 해결: UPDATE에서 대상 테이블을 읽는 비상관 서브쿼리는 HQL에서 파생 테이블로 감쌈. Hibernate 7은 MySQL에서 스스로 감싸지만 6.6은 그러지 않음(실측). 상관 서브쿼리는 미해결.
- 매뉴얼: 본문은 공통, DB별 SQL은 Hibernate 7.4 기준. Boot 버전 내용은 새 공통 페이지 13장(`13-spring-boot-versions.md`): 버전 표, 아티팩트, Hibernate 6.6과 7.4의 SQL 차이(예제 129개 중 H2 3·PostgreSQL 3·Oracle 16·MariaDB 28·MySQL 28개), 검증 범위.
- 명령: `./gradlew -q test -Dlql.db=…`가 `test`, `testBoot3`, `testClassFile`을 차례로 돈다. Hibernate 6용 정답 갱신도 `-Dlql.sql.update=true`(같은 명령).

---

### 10.7 벤치마크 중에 바꾼 코드(2026-11-23)

- 집계 쿼리에서 JPQL과의 차이를 찾으려고 JMH 스택 프로파일러로 살폈다(결과는 `docs/design/BENCHMARK.md`).
- 바꾼 것(커밋 `bc7e73e`):
  - 쿼리마다 `Class.forName`으로 찾던 결과 생성자를 영속성 단위별로 캐시한다(`QueryContext.Shared.projectors`).
  - 람다마다 새로 만들던 `ObjectOutputStream`을 스레드별로 재사용한다(`SerializedLambdaExtractor`).
- 두 변경의 효과는 측정 오차 안이었다(실측).
- 렌더링 결과(HQL)는 캐시하지 않는다. 같은 람다라도 캡처 값에 따라 HQL이 달라질 수 있기 때문이다(값이 `null`이면 `is null`, 정수 열과 소수 값, IN 목록 펼치기). 2027-01-01에 값에 따른 판정을 기록하는 방식으로 캐시를 추가했다(11절, D98).

### 10.6 매뉴얼 예제의 테스트화(D56, 2026-11-23)

- 매뉴얼의 (테스트됨) 표시를 4개 언어에서 지웠다. 모든 lambdaQL 코드 예제는 테스트 구간의 사본이다.
- 새 테스트: `ManualJava*Test`(9개), `ManualKotlin*Test`(query 12개, spring-data-jpa 3개), `ManualSharedTest`, `ManualKotlinSharedTest` 등 27개 파일, 구간 255개.
- `spring-data-jpa`에 Kotlin 테스트 소스 세트를 더했다. 테스트 런타임에만 `kotlin-reflect`가 있다(Spring Data가 Kotlin 리포지토리를 읽을 때 필요). 배포 런타임 클래스패스에는 Kotlin이 없다(`spring-data-jpa/gradle.properties`의 `kotlin.stdlib.default.dependency=false`).
- 검사 도구(로컬): `.claude/tools/docs/check_regions.py`(FREE·DIFF·NOREGION), `fix_region_copies.py`(DIFF를 구간으로 교체), `check_links.py`(링크·앵커). 중첩 구간(구간 안의 구간)은 검사 도구가 읽지 못하므로 쓰지 않는다.
- 이 작업에서 찾아 고친 버그(2026-11-23): Kotlin 언박싱 null 검사(D22 회귀), 기본형 기본값 엘비스(`set` 값에서 사라짐), `downTo`·`step`의 `ClassCastException`, 기본 인자 스텁의 오류 코드(`LQL-3062`), U15 미검사.
- 판단이 남은 동작: Kotlin select의 `?.` 뒤 `?:`(`LQL-2022`)와 정렬 키 엘비스의 차이, `@SqlFunction` 확장 함수 허용 여부, `?.` 상관 조건의 `is not null`(행은 같음). ROADMAP 4장에 있다.

## 9. 기능별 구현·테스트 현황 (2026-11-19)

매뉴얼에 있던 상태 노트와 README의 상태 표를 옮겨 현재 기준으로 합쳤다. 매뉴얼은 사용 방법만 다루고, 현황은 이 표에서 관리한다. 옮기기 전 원문은 커밋 `15f691e`, `ad202ed`에 있다.

"세 DB"는 H2 2.3.230, MariaDB 10.11.18, Oracle Free 23.26.3이다. 테스트는 Java 람다가 기본이고, Kotlin 열은 Kotlin 람다로 테스트한 범위다(`KotlinSelectTest.kt`, `KotlinQueryTest.kt`).

| 기능 | 상태 | Kotlin 람다 테스트 | 근거(결정·규칙) |
|---|---|---|---|
| `where`, 열 매핑, HQL 렌더링과 실행 | 구현됨, 세 DB 테스트 | `?.` 경로, 캡처 값, `in`, `!!`, 값 객체 `==` | D36, D37, D48 |
| 결과 함수(`toList`, `toSet`, `first`, `one`, `count`, `exists`) | 구현됨, 세 DB 테스트. 값 쿼리 `first()`의 id 보조 정렬 포함 | 일부 | D38, S9 |
| 정렬과 페이징(`orderBy`, `limit`, `offset`, `SortSpec`, 조인 정렬) | 구현됨, 세 DB 테스트 | 정렬 하나 | D15, D35, S1~S10, A4, A5 |
| 외부 정렬 정책(`SortRules`, `SortPolicy`, `@Sortable`, `lambdaql.sort.*`) | 구현됨, 세 DB 테스트 | 아니오 | D43 |
| 서브쿼리(`exists`, `contains`, 스칼라, 상관, 서브쿼리 안 조인) | 구현됨, 세 DB 테스트 | `exists`, `in`, 스칼라, 서브쿼리 안 조인 | M8, Q1~Q5, D51 |
| `select`, `groupBy`, `having`, `Agg`, `distinct()` | 구현됨, 세 DB 테스트 | data class, `Pair`, `groupBy` | M9, J1~J7 |
| 명시적 조인(`join`, `leftJoin`, `crossJoin`, 엔티티 10개까지, D71), 조인 결과 `distinct()` | 구현됨, 세 DB 테스트 | 조인 `distinct()` | D44, D45, D51 |
| 파생 테이블·CTE(`qb.from(valueQuery)`, `qb.with`), 엔티티 쿼리에 조인, CTE 재사용 | 구현됨, 세 DB 테스트 | CTE 조인 | M8-2, J5, J6, D51 |
| update·insert·delete, `limit`, `executeOne()` | 구현됨, 세 DB 테스트 | 속성 대입, `Dml.value`, `set` 서브쿼리, insert values 서브쿼리, 자기 테이블 서브쿼리 delete | M10, U1~U21, D41 |
| 대입 표기 `Dml.value`, 대입 람다의 `sub`(set 값, insert values·목록·select, upsert) | 구현됨, 세 DB 테스트. 값 타입 대조(LQL-3065) 포함 | 일부 | D49, U20 |
| upsert(`onConflict(...).update/ignore`) | 구현됨, 세 DB 테스트 | 아니오 | D40 |
| DELETE의 자기 테이블 서브쿼리(MariaDB 1093 회피) | 구현됨, 세 DB 테스트 | 예 | U17 |
| 저장 프로시저(`call`, `exec`, OUT, INOUT, 결과 집합), 인자 이름·타입 종류 대조, Oracle 패키지 오버로드 검출 | 구현됨, MariaDB·Oracle 테스트(H2에는 OUT 파라미터 없음) | 아니오 | M11, D30, PR1~PR8 |
| DB 함수(`@SqlFunction`, 쿼리 안 함수, 단독 호출) | 구현됨, 세 DB 테스트 | 아니오 | D31, FN1~FN11 |
| SARGable 경고와 모드(`SargableMode`, `lambdaql.sargable.mode`), 열 산술 검출 | 구현됨, 세 DB 테스트 | 아니오 | PR8, D50 |
| SQL 의미 원칙(엔티티 값 비교, null 캡처 값, 정수 열과 소수 값) | 구현됨, 세 DB 테스트 | 일부 | D48(B1~B8) |
| where 연관 경로의 조인 판정(연관 행이 없어도 전체 조건이 참이 될 수 있을 때만 `left join`, `LQL-5014` 폐지) | 2026-11-24 재개정 구현, H2 테스트. 다섯 DB 미실행 | 예(`safe-call-*`, `not-null-assert`, `safe-and-assert`, `update-safe-call`) | D54 |
| 메시지와 오류 코드(`[LQL-xxxx]`, 4개 언어, `lambdaql.locale`) | 구현됨, 단위 테스트 | – | D33 |
| Kotlin 엘비스(`?:`, 문자열·숫자·`set` 값은 `coalesce`), 범위(`in a..b`는 비교 두 개, `downTo`·`step`은 `in` 목록), 조건 형태의 `when`(상수 1개, String 2개, 범위 분기, 대상 없는 `when {}`) | 구현됨, H2 테스트(2026-11-23). 다섯 DB 실행은 전체 테스트로 | 예(`ManualKotlin*Test`, `KotlinRegressionTest`) | D21, D22, R13~R23 |
| 정렬 API(`By.asc/desc/sort`, `Nulls`, `SortKeys`) | 2026-11-24 구현, H2 테스트 | 예 | D59 |
| 텍스트 일치(`startsWith`, `endsWith`, `contains`를 `like ... escape '!'`로, Kotlin `ignoreCase`) | 2026-11-24 구현, H2 테스트 | 예(`KotlinLikeTest`) | D60 |
| 값을 고르는 조건: 캡처 값만이면 바인드 파라미터, 엔티티 값이면 `case when`(where 비교, select, groupBy, 정렬 키, set 값) | 2026-11-24 구현(CASE WHEN 1단계), H2 테스트. 다른 DB SQL 답안 미검증 | 예(`KotlinCaseWhenTest`, `KotlinRegressionTest`) | D61, D62 |
| 결과 함수 `count(컬럼)`, 엔티티 쿼리의 `distinct()`(`distinct().count(컬럼)`은 `count(distinct x)`), `count(o -> o)`는 `count(*)`(D69) | 2026-11-25 구현, H2 테스트 | 예(`KotlinCountColumnTest`) | D67 |
| `toSet()` 크기 검사를 서로 다른 객체 수 기준으로(조인 반복은 하나로, `equals` 충돌만 예외). 조인 쿼리의 `count()`·`limit`은 SQL 행 기준 | 2026-11-25 구현, H2 테스트 | 예(`KotlinQueryTest`) | D68 |
| `select`의 엔티티 값(`select(o -> o)`, `select((o, c) -> c)`, 엔티티를 담은 record·data class·`Pair`) | 2026-11-25 구현, H2 테스트 | 예(`KotlinSelectEntityTest`) | D70 |
| 문자열 함수(`lower`, `upper`, `trim`, `length`, `substring`, `locate`, `replace`, `concat`)와 문자열 조건(`isEmpty`, `isBlank`, `equalsIgnoreCase`), 람다 안 문자열 `+`·템플릿 | 2026-11-26 구현, 다섯 DB 테스트 | 예(`StringFunctionTest`, `KotlinStringFunctionTest`) | D74 |
| `java.time`의 `isAfter`·`isBefore`·`isEqual`을 `>`·`<`·`=`로 | 2026-11-26 구현, 다섯 DB 테스트 | 예(`TimeCompareTest`, `KotlinTimeCompareTest`) | D75 |
| 람다 안에서 만든 컬렉션(`List.of`, `Arrays.asList`, Kotlin `listOf`·`setOf`·`arrayOf`)과 Kotlin 배열의 `in` | 2026-11-26 구현, 다섯 DB 테스트 | 예(`InListTest`, `KotlinInListTest`) | D76 |
| 범위: Java `Cond.between(x, from, to)`, Kotlin 날짜·`Comparable` 범위 `in from..to`·`from..<to`(캡처한 범위 포함) | 2026-11-26 구현, 다섯 DB 테스트 | 예(`TimeCompareTest`, `KotlinTimeCompareTest`) | D77 |
| 정수 컬럼과 비교하는 소수 캡처 값: 연산자에 맞춰 올림·내림한 정수를 바인딩(`=`는 `1=0`, `<>`는 `is not null`, IN은 소수 요소 제외). 값이 바뀌어도 SQL 문장은 같음 | 2026-12-01 구현, 다섯 DB 테스트 | 예(`SqlMeaningTest`) | D80 |
| Kotlin nullable 대상의 범위(`it.customer?.grade in 1..5`, Kotlin의 null 검사 포함), 람다 안의 기본형 배열(`intArrayOf` 등) | 2026-12-03 구현 | 예(`ManualKotlinWhereTest`, `KotlinInListTest`) | D81 |
| 엔티티끼리의 비교(`o.getCustomer() == c`, `equals`, Kotlin `==`)를 식별자 동등으로 번역(조인 없음), 미저장 엔티티는 `LQL-4048` | 2026-12-03 구현 | 예(`EntityCompareTest`, `KotlinEntityCompareTest`) | D82 |
| keyset 페이징(`after`, `before`, `afterKeys`, `beforeKeys`): 정렬 키와 동순위 id로 `or` 사슬 조건 생성, 첫 키 범위 최적화, NULL 자리 반영 | 2026-12-03 구현 | 예(`KeysetPagingTest`, `KotlinKeysetPagingTest`) | D83 |
| Spring `findSlice`(count 없는 `Slice`), `findScroll`(offset·keyset `Window`) | 2026-12-03 구현 | 예(`ExecutorTest`, `ManualKotlinRepositoryTest`) | D84 |
| 코어 `toStream()`, Spring `findStream`, `findBy`(`FetchableFluentQuery`), `findScroll` 오버로드와 조건 없는 형태 | 2026-12-03 구현 | 예(`StreamQueryTest`, `ExecutorTest`, `ManualKotlinRepositoryTest`) | D85 |
| `readOnly()`, `fetchSize(n)`, `hint(name, value)`, `QueryBuilder.warmUp()`, Spring Boot 시작 예열(`lambdaql.warm-up.enabled`) | 2026-12-03 구현 | 예(`QueryHintsTest`, `KotlinQueryHintsTest`, `WarmUpDisabledTest`) | D86 |
| 연관 함께 읽기 `fetch(path)`: to-one은 본 쿼리 `join fetch`, 컬렉션(`@ElementCollection`, `Map` 포함)은 주인 기준 별도 쿼리(500개 단위), 엔티티를 담은 projection, 명시적 조인 쿼리, `LQL-3072`~`LQL-3076` | 2026-12-08 구현, 다섯 DB 테스트(Hibernate 6/7, 2026-12-09) | 예(`KotlinFetchQueryTest`: `?.` 경로, data class와 `Pair` projection) | D87 |
| 트랜잭션 핸들 `qb.begin()`, `transaction`, `runTransaction`, `TxOptions`(격리 수준, 읽기 전용), 공통 인터페이스 `Queries`, 로컬 모드(새 세션, 격리 수준 원복)와 Spring 모드(`SpringQueryBuilder`, `REQUIRES_NEW`, 스레드/현재 트랜잭션/닫는 순서 검사, 영속성 단위를 관리하지 않는 트랜잭션 매니저 검사, 영속성 단위별 트랜잭션 매니저 생성자), JTA, `LQL-4057`~`LQL-4064` | 2026-12-09 구현, H2 세 태스크 테스트(2026-12-09, 792개 실패 0). 최종 검토 반영 뒤 H2 세 태스크 각 800개 실패 0(2026-12-10, query 724개, spring-data-jpa 76개). 실측: 핸들 안에서 Spring API로 시작한 트랜잭션이 진행 중일 때 바깥 핸들을 닫으면 `close()`는 성공하지만 안쪽 커밋이 `IllegalStateException`으로 실패하고 연결 하나가 남는다(H2, `SpringTransactionTest.closeWithOpenInnerSpringTransaction`). 다섯 DB 실측(2026-12-10): H2, MariaDB, PostgreSQL, MySQL, Oracle x 세 태스크 각 802개 실패 0(Oracle은 Oracle Free의 백그라운드 부하로 컨텍스트 연결 시간 초과가 난 `ProjectionTest` 한 클래스를 단독 재실행해 통과), `testJta` 12개 실패 0, `xa recover` 비어 있음 | 예(`KotlinTransactionTest`: `use`, 코루틴 스레드 전환, 취소와 시간 초과, 타입 인자 콜백, Spring 방법 1, 2. `ManualKotlinBeansTest`: Spring 모드 핸들) | D88 |
| `select`에 쓴 연관 엔티티 경로(`o.getCustomer()`)를 `left join` 별칭으로(J1, 엔티티 키 `groupBy` 포함, 서브쿼리와 insert-select는 FK 유지), `ValueQuery.first()`/`one()`의 NULL 값은 `Optional.empty()` | 2026-12-29 구현, H2 세 태스크 각 745개와 spring-data-jpa 79개 실패 0 | 예(`KotlinSelectEntityTest`) | D90 |
| 1.1.1 결함 수정(행의 의미, DML 괄호, `BigDecimal` 바인딩, 캐스트, 캐시 잠금, 커넥션 누수)과 패키지 이전(`org.lambdaql.exception`, `org.lambdaql.query.RenderedQuery`), `LQL-3077`, `LQL-3078`, `LQL-4066` | 2026-12-29 구현, 다섯 DB 테스트(2장 기록) | 예(`KotlinRowMeaningTest`) | D91 |
| 정수 계산식과 소수 캡처 값의 비교(`cast(... as Double)`), 무작위 조건 360개의 Java 비교(`GeneratedConditionsTest`, 생성기는 로컬 `.claude/tools/codegen/gen_conditions.py`, 문자열 조건은 H2만) | 2026-12-29 구현, 다섯 DB × 세 태스크 각 889개 통과, `testJta` 12개 통과(Oracle은 접속 시간 초과로 실패한 클래스 4개를 재실행해 통과) | 예(`KotlinRowMeaningTest`) | D92 |
| `lazy(path)`: 지정한 연관만 지연, 나머지 EAGER는 매핑대로(to-one은 하위 그래프 재귀, EAGER 컬렉션은 컬렉션 쿼리, 순환 지점부터 지연), `lazyOthers()`의 역방향 일대일을 매핑 모델로 판별(`orm.xml` 포함), `LQL-3083`~`LQL-3085`, `LQL-4067`, `LQL-4068` | 2026-12-30 구현, H2 query 세 태스크 각 827개와 spring-data-jpa 79개 x3 실패 0 | 예(`KotlinLazyPathTest`) | D89 |
| `lazyOthers()`: `fetch`로 지정한 연관만 적재, 나머지 EAGER는 지연(빈 fetchgraph, 역방향 일대일은 조인), 컬렉션 쿼리의 부모 fetchgraph, `LQL-4065` | 2026-12-10 구현, H2 세 태스크 각 813개 실패 0 | 예(`KotlinLazyOthersTest`) | D89 |
| 분석 캐시(EntityManagerFactory별 공유) | 구현됨 | – | D47 |
| Spring Data JPA 모듈(`LambdaQlExecutor<T>`, `Sort`, `Pageable`, DML 단축 메서드, 자동 구성) | 구현됨, 다섯 DB·Spring Boot 3.5.16·4.1.2 테스트. DML에는 호출자 트랜잭션 필요 | 예(`spring-data-jpa/src/test/kotlin`, 2026-11-23) | D34, D39, M12 |

### 미구현과 후보

| 항목 | 상태 |
|---|---|
| 모든 경고를 오류로 바꾸는 일반 엄격 모드 | 미구현(정렬 정책과 SARGable에는 STRICT가 있음) |
| MariaDB `lateral` 쿼리의 `row_number()` 재작성 | 미구현(Q4). 오답 재현 테스트부터 필요 |
| 집계 기준 정렬, Oracle 오버로드 선택, CASE WHEN 2단계 이후(boolean `c ? x : y`, 대상이 있는 `when`) | v0.2 후보 |
| insert의 조인, 엔티티 11개 이상 조인, 서브쿼리 안 엔티티 3개 이상 | 이후 |
| UPDATE·DELETE의 명시적 조인 | 추가하지 않음(D51, 연관 경로 U9와 `sub` 사용) |
| 복합 키 엔티티의 `limit`·`executeOne()` | 미구현 |
| U11, U12 검사 | 미구현(U15 `@Version` 대입 거부는 2026-11-23 구현, `LQL-3068`) |
| 그 밖의 미구현·미검증 항목 | ROADMAP 4장 "매뉴얼에서 옮긴 미구현·미검증 항목"(D56) |
| MariaDB에서 문자열과 숫자를 이은 값의 비교 | 컬럼과 접속의 collation이 다르면 `Illegal mix of collations`(2026-12-29 실측). JDBC URL의 `connectionCollation`을 컬럼 collation에 맞추면 통과(실측). 매뉴얼 10장에 기재, 렌더러는 처리하지 않음 |
| Maven Central 배포 | 0.0.1, 0.0.2, 0.0.4, 1.0.0, 1.1.0, 1.1.1, 1.1.2 배포. `main`의 버전 변경 시 자동 배포(D72). 1.1.0부터 GitHub Actions로 배포(6.4) |

---

## 11. 호출당 비용 최적화 (2027-01-01)

H2에서 lambdaQL이 JPQL보다 더 쓰는 호출당 비용을 줄였다(커밋 `b1f7fc8`, `2f9331e`와 11.5절의 후속 변경).

### 11.1 리뷰 항목 1~8 (`opt`)

항목과 근거는 `.claude/work/review/summary.md`의 우선순위 표에 있다.

- `count(컬럼 람다)`가 호출마다 바이트 opcode를 다시 읽던 부분, 정렬+페이징의 `uniqueKey` 리플렉션
- 람다 읽기의 예외 중단, `eval` 메모, `ValueQuery` 생성 때의 반복 검사
- `Projector.build`의 행 단위 할당, `JoinPlanner.plan`과 렌더러 생성자의 불필요한 컬렉션

### 11.2 `idName`, 람다 읽기, 렌더러 경량화 (`opt2`)

- `JpaEntityModel.idName`: 엔티티 클래스별 결과를 `ConcurrentHashMap`에 보관한다.
- `SerializedLambdaExtractor`: `MethodHandles.privateLookupIn`으로 얻은 `writeReplace` 핸들을 `ClassValue`에 보관해 호출한다. 조회가 허용되지 않으면(패키지를 열지 않은 이름 있는 모듈) 기존 직렬화 경로를 쓴다.
- `HqlRenderer`: 파라미터 맵 복사를 없애고 불변 뷰를 넘긴다. 따라서 `toHql().parameters()`의 맵은 수정할 수 없다.
- 렌더러 하나는 문장 하나만 만든다. 같은 렌더러의 두 번째 문장은 `IllegalStateException`이다.
- 그 밖에 지연 생성 컬렉션, `fromClause`의 직접 기록, `String.join`과 stream 제거, 별칭 문자열 재사용.

### 11.3 형태별 HQL 캐시 (`opt3`, D98)

- 첫 렌더링에서 값 읽기, 판정(`decide`), 바인딩, 로그를 `RenderTemplate`에 기록한다. 같은 `ShapeKey`의 다음 호출은 템플릿을 재생한다.
- 값에 따라 HQL이 달라지는 지점은 모두 `decide`, 바인딩, `poison`(캐시하지 않음) 중 하나로 선언해야 한다.
- 검증 모드가 분류 오류를 모두 잡지는 않는다. 기록 직후의 재생은 기록 때와 같은 캡처 값을 쓰므로, 분류가 틀려도 같은 결과가 나온다. 틀린 분류는 테스트가 같은 형태를 판정이 바뀌는 다른 값으로 다시 호출할 때만 드러난다(적중 시 느린 경로와 비교).
- 저장 위치는 영속성 단위별 형태 캐시(`QueryContext.ShapeStore`, 기준 람다 클래스의 `ClassValue`)이다. 처음에는 분석 캐시(`Shared.analyses`)에 두었고 11.5절에서 분리했다. 형태당 템플릿 최대 4개, 기준 람다 클래스당 형태 최대 64개(한도를 넘은 호출은 기록하지 않고 렌더링), 락 없음, 참여한 람다의 로더가 모두 같을 때만 저장한다.
- 끄기: `-Dlambdaql.hqlCache=false`. 검증 모드: `-Dlambdaql.hqlCache.verify=true`(`test`, `testBoot3`, `testClassFile`, `testJta`에 설정). `testJta`는 MariaDB XA가 필요해 이번 변경 뒤 실행하지 않았다.
- 제외 범위: keyset 페이징, DML, 파생 테이블/CTE/`union`, 외부 정렬(경로 문자열 `SortSpec`, Spring `Sort`), `orderBy(key, Direction)`. 설계는 `.claude/superpowers/specs/2027-01-01-hql-shape-cache-design.md`(로컬).
- 검증: H2 세 태스크 각 912개(query), 79개(spring-data-jpa) 실패 0(2027-01-01). 다섯 DB 검증은 아직 실행하지 않았다.

### 11.4 측정값(실측, H2, us/호출)

JPQL 대비 추가 비용이다. 행마다 교대 실행한 A/B의 평균이며, 실행 시점이 달라 행 사이의 값은 조금 다르다.

| 단계 | byId | group | exists | count(컬럼) 전체 | 정렬+페이징 전체 |
|---|---|---|---|---|---|
| `f80269b` -> 1~8번 | 1.5 -> 1.2 | 3.2 -> 1.9 | 2.4 -> 2.2 | 8.17 -> 2.79 | 9.11 -> 8.06 |
| `opt` -> `opt2` | 1.32 -> 0.93 | 1.91 -> 1.64 | 2.17 -> 1.49 | 2.91 -> 2.33 | 8.26 -> 7.42 |
| `opt2` -> `opt3` | 0.78 -> 0.87 | 1.52 -> 1.36 | 1.48 -> 0.66 | 2.39 -> 2.47 | 7.60 -> 7.03 |
| `opt3` -> `opt4` | 0.81 -> 0.73 | 1.30 -> 1.21 | 0.68 -> 0.63 | 2.33 -> 2.36 | 7.02 -> 6.98 |
| `opt4` -> `opt5` | 0.70 -> 0.75 | 1.32 -> 1.15 | 0.57 -> 0.69 | 2.40 -> 2.36 | 7.11 -> 7.00 |

- `opt2` -> `opt3`의 byId, group, count(컬럼) 차이는 실행 간 편차 안이다.
- `opt3` -> `opt4`의 차이는 모두 0.1 us 이하이고 실행 간 편차와 일부 겹친다.
- `opt4` -> `opt5`(11.6절)의 차이는 실행 간 편차(0.1~0.2 us) 안이다. 11.6절의 변경은 이 다섯 경로가 아닌 경로를 대상으로 한다.
- 첫 호출 시간과 측정 조건은 `docs/design/BENCHMARK.md` 8절에 있다.
- 원자료(로컬): `.claude/work/review/`의 `round3-after-opt.md`, `micro/ab.txt`, `micro/first.txt`, `micro/prof2/`.

### 11.5 전역 락 제거와 적중 경로 경량화 (`opt4`, E12)

- `SortPolicy`, `SargablePolicy`의 등록 맵과 `QueryContext`의 영속성 단위 맵을 `synchronized` `WeakHashMap`에서 `FactoryMap`으로 대체했다.
- `FactoryMap`은 약한 키 배열을 compare-and-set으로 교체한다. 읽기는 락 없이 배열만 읽는다. JDK 21에서 정렬 호출마다 전역 모니터를 잡아 가상 스레드가 캐리어에 고정되던 문제(E12)가 해소된다.
- 닫힌 영속성 단위의 항목은 새 영속성 단위를 추가할 때 제거한다. 이전에는 `QueryBuilder`를 만들 때마다 전역 락 안에서 모든 항목의 `isOpen()`을 확인했다. 한계: 영속성 단위를 닫은 뒤 새 영속성 단위를 추가하지 않으면 닫힌 단위의 분석 상태(`Shared`)가 남는다. `Shared`가 팩토리를 참조하므로 GC로도 지워지지 않는다.
- GC된 팩토리의 항목은 쓰기와, 그 항목을 지나친 읽기에서 제거한다. 키 비교는 `WeakHashMap`과 같이 `==` 또는 같은 `hashCode`의 `equals`다. null 팩토리는 값이 없고(`get`은 null) 등록은 NPE다.
- 형태 캐시를 분석 캐시에서 분리했다. 형태 키를 `AnalysisKey`로 감싸지 않고 전용 맵에서 바로 조회한다. 적중 카운터는 `LongAdder`로 바꿨다.
- 재생 단계: 입력 값만 보는 판정(`RenderStep.PureDecision`: `IS_NULL`, `FITS_DECIMAL`)이 같은 값에 반복되면(사이에 값 계산 없음) 템플릿에서 한 번만 실행한다. 사용자 코드를 부를 수 있는 판정(id getter, `equals`)은 그대로 둔다. 입력이 하나인 단계는 입력 배열 하나를 재사용한다. 정수 타입 바인딩의 D82 검사는 판정 단계에서 한 번만 실행한다.
- `testNoVerify`: 검증 모드를 끈 같은 테스트다. `test`에 연결하지 않고 CI에서 `./gradlew test :query:testNoVerify`로 실행한다. 2027-01-01 H2 915개 실패 0(실측).

### 11.6 검증 모드 보강과 경로별 리플렉션 캐시 (`opt5`, 2027-01-02)

검증 모드와 테스트(후속 검토 C):

- 적중 재생이 예외를 던지면 검증 모드는 같은 호출을 캐시 없이 렌더링한다. 렌더링도 같은 클래스, 같은 메시지의 예외를 던져야 하며, 그 뒤 재생의 예외를 그대로 던진다(`ShapeVerify.verifyError`). 실패한 값은 메모에 남지 않으므로 그 값만 두 번 계산한다.
- `RenderTraceTest`(슬롯, 단계 순서, 오염), `ShapeSourceTest`의 분석 객체 동일성(`assertSame`), `HqlShapeCacheTest.joinGroupHaving`(조인 뒤 `groupBy`의 적중)을 추가했다.
- 렌더러의 값 읽기를 `readAll`(추적하는 읽기)과 `readPoisoned`(텍스트에 값이 들어가는 읽기, 추적 오염)로 정리했다.

경로별 리플렉션과 할당(후속 검토 D, 이전 리뷰의 E5, E7, E8, N3~N7):

| ID | 변경 | 대상 경로 |
|---|---|---|
| E5 | Spring 공유 프록시에 바인딩과 동기화가 모두 없으면 프록시를 호출하지 않고 "바인딩 없음"으로 판정(예외 생성 없음) | 트랜잭션 밖 컬렉션 fetch, `toStream()` |
| E7, N6 | 파생 테이블/CTE 행 타입의 생성자, 열 이름, 전체 열 select를 클래스별 `ClassValue`에 보관. `ValueQuery.rowClass()`는 `Projector`가 찾은 클래스를 사용 | 파생 테이블, CTE |
| E8 | `FetchPlan`의 경로 집합과 `QueryHints`의 힌트 맵을 처음 추가할 때 생성(객체 공유 방식은 유지) | 모든 쿼리 |
| N3 | 값 객체 속성(`EmbeddedValues`)과 행 속성(`readProperty`)의 읽기 방법(getter, 필드)을 클래스와 이름별로 한 번만 탐색 | 값 객체 비교, keyset `after(row)`, 컬렉션 fetch의 소유자 |
| N4 | `hasNoId`의 id 필드/getter를 엔티티 클래스별로 보관 | 엔티티 값 바인딩(D82) |
| N5 | 프로시저의 `kotlin.Metadata` 조회를 1회로, 행 타입 생성자와 열 이름을 `ClassValue`에 보관 | 저장 프로시저, 함수 호출 |
| N7 | INSERT ... SELECT의 루트 이동 결과를 분석 캐시에 보관 | INSERT ... SELECT |

함께 고친 부수 발견:

- `SqlFunctions` 캐시: 키가 `identityHashCode(loader)` 문자열이라 로더가 달라도 해시가 같으면 다른 로더의 결과를 썼다. 소유 클래스의 `ClassValue`로 바꿔 로더별로 구분하고, 재배포된 로더를 붙잡지 않는다.
- `SortPolicy`: 애노테이션 규칙 맵을 `ClassValue`로 바꿨다. 경고를 기록한 이름 집합은 정책마다 최대 1,000개로 제한한다(`SortSpec.ofPath`에 외부 입력을 넘기면 제한 없이 커질 수 있었다). 매뉴얼 04장의 `INFO` 행과 `SortMode` Javadoc에 반영했다.
- 남은 부수 발견: `JpaEntityModel.entities`는 영속성 단위 수명 동안 바인딩 값의 클래스를 참조한다. 영향이 작아 유지했다.

측정(실측, H2, 3회 교대 평균, us/호출, `.claude/work/review/micro/dab.txt`):

| 경로 | `opt4` | `opt5` |
|---|---|---|
| 파생 테이블(record 행) 조회 | 11.01 | 6.99 |
| 엔티티 값 바인딩(`o.getCustomer() == c`) | 5.35 | 5.13 |
| keyset `after(row)` | 6.00 | 5.99 |

- 엔티티 값 바인딩과 keyset의 차이는 편차 안이다. 측정 엔티티는 getter를 첫 이름(`getX`)에서 찾으므로 N3의 예외 절감이 나타나지 않는다. record 키, `isX` 속성, 필드만 있는 클래스에서만 효과가 생긴다(미측정).
- E5, N5, N7은 측정 경로가 없어 미측정이다.
- 검증: H2 `test`, `testBoot3`, `testClassFile` 각 1,015개, `testNoVerify` 936개 실패 0(2027-01-02, 리뷰 반영 전).

리뷰 반영(독립 리뷰, Critical 0, Important 2, Minor 1):

- 검증 모드에서 적중 재생의 캡처 값 계산이 실패하면, 다시 렌더링할 때 그 값이 메모에 없어 원래 예외 대신 `AssertionError`가 났다. 실패한 재생을 대조하는 렌더링은 메모에 없는 값을 한 번 계산하도록 했다(`readFailed`). 회귀 테스트 `HqlShapeCacheTest.capturedValueFailsOnHit`.
- 생성자 인자보다 저장 필드가 많은 Kotlin 클래스를 파생 테이블 행으로 쓰면, 행 정보를 미리 만들다가 `ArrayIndexOutOfBoundsException`이 났다(이전에는 열 하나를 읽는 쿼리가 동작). 전체 열 select는 필드 수와 인자 수가 같을 때만 미리 만든다. 회귀 테스트 `ManualKotlinSelectTest.derivedRowWithExtraField`.
- `ClassValue`에 lambdaQL 객체를 두는 캐시(`SortPolicy`, `DerivedSource`, `SqlFunctions`)는 클래스의 로더가 lambdaQL 로더와 같거나 그 아래일 때만 사용한다(`ClassCaches.mayKeep`). 공유 라이브러리의 엔티티와 웹 애플리케이션 안의 lambdaQL 구성에서 재배포된 로더가 남지 않는다.
- 리뷰 반영 후 검증(2027-01-02): 다섯 DB(H2, MariaDB, Oracle, PostgreSQL, MySQL) x (`test`, `testBoot3`, `testClassFile`) 각 1,021개 실패 0, `SQ_` 잔여 테이블 0. MariaDB `testJta` 12개 실패 0, `XA RECOVER` 0건. H2 `testNoVerify` 942개 실패 0. `javadoc` 통과(경고는 이번 변경과 무관한 기존 코드).

### 11.7 형태 캐시 2단계: 외부 정렬과 `orderBy(key, Direction)` (2027-01-02)

1단계는 호출마다 새 정렬 노드를 만드는 두 경로를 캐시하지 않았다. Spring `Pageable`의 정렬이 외부 정렬이므로 Spring 페이지 조회는 매번 일반 렌더링을 했다.

- 외부 정렬(`SortSpec.ofPath`, Spring `Sort`): 정렬 정책 검사는 호출마다 그대로 수행한다. 검사를 통과한 (엔티티, 경로, 방향)의 정렬 키를 `QueryContext.Shared.pathSorts`에 보관하고 같은 객체를 다시 사용한다(`HqlRenderer.SortBound.kept`).
- 보관 수는 영속성 단위마다 최대 1,000개다. 정렬 이름은 요청 파라미터에서 올 수 있고, to-one 연관이 순환하면 경로 수에 상한이 없다. 상한을 넘은 정렬은 호출마다 키를 만들고 캐시하지 않는다.
- 보관한 키에는 람다가 없으므로 형태의 기준 클래스가 되지 않는다. 빈 캡처 배열은 재생 입력(source)으로만 넣는다. 방향 상수를 판정 단계에서 읽으려면 입력이 있어야 하며, 처음 구현은 이 입력이 없어 기록이 매번 오염(poison)되어 적중하지 않았다(탐침 테스트로 확인).
- `orderBy(key, Direction)`: 정렬 키를 분석 캐시에 (람다, 엔티티, 방향) 단위로 보관하고 람다 클래스를 표시한다. 같은 람다와 방향은 같은 키 객체를 받는다.
- 테스트: `HqlShapeCacheTest.outsideSortHits`, `keyWithDirectionHits`, `ShapeSourceTest.outsideSortIsKept`, `keyWithDirectionIsKeptPerDirection`(1단계의 "표시하지 않음" 테스트 2개를 대체). 상한 초과 경로는 테스트하지 않았다(유효한 경로 1,000개를 만들 엔티티가 없음).
- 한계(리뷰 Minor): 상한 1,000개는 먼저 들어온 조합 순서로 채우고 비우지 않는다. 정책 모드가 `STRICT`가 아니면 순환 연관 경로 같은 임의 경로도 자리를 차지한다. 또 요청마다 다른 정렬은 where 람다를 기준으로 형태를 늘리므로, 기준 람다당 형태 64개(`ShapeCache.MAX_SHAPES`)를 넘으면 그 뒤 형태는 캐시 없이 렌더링한다. 둘 다 성능에만 영향을 준다.
- 람다가 하나도 없는 쿼리(외부 정렬만 있는 쿼리)는 1단계와 같이 캐시하지 않는다.
- 측정: 2027-01-03 새벽 A/B(`Dpath`의 `outsideSort`, `keyDirection`, `lambdaSort`)로 확인 예정(미측정).
