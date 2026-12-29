# 번역 대기 목록

## 원본 언어

매뉴얼의 원본은 한국어(`docs/manual/ko`)입니다.
영어(`en`), 일본어(`ja`), 중국어(`zh`)는 한국어 원본을 옮긴 번역본입니다.

규칙이 바뀌면 한국어 페이지를 먼저 고칩니다.
번역본에 아직 옮기지 못한 내용은 이 문서에 페이지와 절 단위로 적습니다.

이 문서에 적힌 번역본 페이지에는 맨 위에 안내를 둡니다.
안내는 그 페이지가 한국어 원본보다 오래되었다는 사실과 같은 한국어 페이지의 링크를 담습니다.
번역을 마치면 해당 페이지의 안내와 이 문서의 항목을 함께 지웁니다.

## 진행 현황

| 언어 | 상태 |
|---|---|
| 영어(`en`) | 2026-12-29 반영 완료(D82~D90, 합성 `@Transactional`, 설정 목록 포함). 대기 없음 |
| 일본어(`ja`) | 2026-11-30 반영 완료(D74~D77 포함). D82 이후 대기 |
| 중국어(`zh`) | 2026-11-30 반영 완료(D74~D77 포함). D82 이후 대기 |

영어는 36쪽 전체가 한국어 원본과 맞습니다(2026-12-29). 일본어와 중국어는 아래 대기 항목이 남아 있습니다. 검사는 `python3 .claude/tools/docs/check_translation.py <언어>`입니다.
이전 대기 항목(D48~D51 등)은 모두 반영되어 지웠습니다. 내용은 git 기록에 있습니다.
앞으로 한국어 원본이 바뀌면 이 문서에 다시 항목을 적습니다.

## 합성 `@Transactional`과 설정 목록(2026-12-19, 일본어와 중국어 대기)

1. Java·Kotlin 12장 12.8: 새 문단 "서비스의 트랜잭션 지정"(예제 `composed-transactional`과 글머리 목록, Kotlin은 `open` 항목 포함), "시작할 때 예열" 문단 끝의 12.11 링크 문장, 예제 코드 출처 줄의 `composed-transactional`
2. Java·Kotlin 12장: 새 절 "12.11 설정 목록"(앵커 `1211-settings`, 설정 표와 글머리 목록 세 개)

## D83 keyset 페이징, D84 Spring `Slice`와 `Window`, D85 스트림과 `findBy`, D86 읽기 전용·힌트·예열(2026-12-03, 일본어와 중국어 대기)

1. Java·Kotlin 04장 4.8: 새 절 "keyset 페이징(`after`, `before`)"(예제 `keyset-after`, `keyset-before`, `keyset-keys`, `keyset-values`, `keyset-nulls`와 SQL 블록, 오류 목록). Kotlin은 예제 `keyset-after`, `keyset-keys`
2. 11장: `LQL-4xxx` 범위(`LQL-4053`까지), `LQL-4049`~`LQL-4053` 행, 예외 표의 `IllegalArgumentException`·`IllegalStateException` 행
3. D84: Java·Kotlin 12장 12.1 표의 Spring `Sort`와 `Pageable` 행, 12.4 메서드 표의 `findSlice`·`scroll` 행(Kotlin은 표, Java도 표), 12.5의 새 절 "`Slice`와 스크롤(`Window`)"(예제 `slice`, `scroll`, Kotlin은 `slice-scroll`)
4. 04장 keyset 절의 값 순서 문장: "정렬 키에 id가 없으면 id를 마지막에, 조인 쿼리는 그 뒤에 조인한 엔티티의 id"
5. D85: Java·Kotlin 02장 결과 함수 표의 `toStream()` 행과 "일곱 개", 새 절 "`toStream()`"(예제 `to-stream`). 12장 12.1 표, 12.4 메서드 표의 `findScroll`·`findStream`·`findBy` 행, 12.5 Slice 절의 오버로드 문단(Java 예제 `scroll-overloads`), 새 절 "스트림과 `findBy`"(예제 `find-stream`, `find-by`, Java는 `no-condition`)
6. 11장: `LQL-4054` 행과 범위, 예외 표의 `UnsupportedOperationException` 행, `TranslationException` 예에서 엔티티 비교 삭제
7. D86: Java·Kotlin 02장 새 절 "읽기 전용과 쿼리 힌트"(예제 `read-only`, `hints`, Java는 `warm-up`, 예열 문단), 12장 12.8의 "시작할 때 예열" 문단, 11장 `LQL-4055` 행과 범위, 예외 표의 `IllegalArgumentException` 행

## D88 `toStream()`의 트랜잭션 규칙(2026-12-08, 일본어와 중국어 대기)

1. Java·Kotlin 02장 결과 함수 표의 `toStream()` 행(마지막 문장: Spring 공유 `EntityManager`는 트랜잭션 안에서만 씀, `LQL-4056`)
2. Java·Kotlin 02장 "`toStream()`" 절: 글머리 목록 정리(트랜잭션 문장 삭제, `limit(0)`과 `before`는 커서를 열지 않음), 새 문단 "트랜잭션 규칙"(표, 예제 `stream-needs-transaction`), "대량 내보내기"(예제 `stream-export`), "엔티티 스트림의 메모리", "나눠 읽는 조건과 비용", "MySQL 스트리밍 모드". 예제 코드 출처 줄에 `StreamTransactionTest`(Kotlin은 `KotlinStreamTransactionTest`) 추가
3. Java·Kotlin 12장 "스트림과 `findBy`" 절: `findStream`의 트랜잭션 밖 호출(`LQL-4056`, `InvalidDataAccessApiUsageException`) 문단 추가
4. 11장: `LQL-4xxx` 범위(`LQL-4056`까지), `LQL-4056` 행, 예외 표의 `TransactionRequiredException` 행

## D88 트랜잭션 핸들 오류 코드(2026-12-09, 일본어와 중국어 대기)

1. 11장: `LQL-4xxx` 범위(`LQL-4064`까지), `LQL-4057`~`LQL-4064` 행, 예외 표의 `IllegalStateException` 행(트랜잭션 핸들 사례와 코드). `LQL-4061` 문구는 2026-12-09에 "나중에 연 핸들과 이 핸들을 모두 롤백"으로 바뀜. `LQL-4064` 행과 예외 표의 "빌더의 영속성 단위를 관리하지 않는 트랜잭션 매니저"는 2026-12-10 추가

## D88 트랜잭션 핸들(2026-12-09, 일본어와 중국어 대기)

1. Java·Kotlin 새 장 "14. 트랜잭션 핸들"(`java/14-transactions.md`, `kotlin/14-transactions.md`): 14.1 핸들 열기와 닫기(하위 절 "핸들의 상태", "공통 인터페이스 `Queries`"), 14.2 콜백, 14.3 옵션(하위 절 "격리 수준", "읽기 전용"), 14.4 로컬 모드와 Spring 모드(하위 절 "로컬 모드", "Spring 모드", "Spring 모드의 규칙"), 14.5 독립 트랜잭션의 주의점, 14.6 JTA, 14.7 가상 스레드와 연결 수, 14.8(Java WebFlux, Kotlin 코루틴), 14.9 오류. Java 예제 `tx-begin`, `tx-rollback`, `helper`, `tx-callback`, `tx-run`, `tx-rollback-inside`, `tx-checked`, `tx-options`, `tx-isolation`, `tx-read-only`, `tx-spring`, `spring-query-builder`, `tx-virtual-threads`, `tx-flux`. Kotlin 예제 `tx-use-basic`, `tx-use-close`, `tx-queries`, `tx-typed`, `tx-read-only`, `tx-spring`, `tx-use`, `tx-spring-service`, `tx-spring-blocking`, `tx-spring-pattern2`. 영어판은 새 파일로 만들고 일본어·중국어판도 같은 이름으로 추가
2. 매뉴얼 홈, Java·Kotlin 트랙 목차: 14장 행. 13장 위아래 이동 줄에 "다음: 14. 트랜잭션 핸들"
3. Java·Kotlin 02장 "`toStream()`" 절: 트랜잭션 규칙 표의 "트랜잭션 핸들" 행, 표 아래 문단에 핸들 안내 문장. Java "Spring Boot에서" 절 글머리, Kotlin "Spring Boot에서" 절 문단: 직접 선언한 빈의 `begin()`은 로컬 모드이고 Spring 모드는 `SpringQueryBuilder`
4. Java·Kotlin 07장 "트랜잭션" 절: 첫 문장(lambdaQL이 트랜잭션을 여는 경우에 트랜잭션 핸들 추가), 표의 "트랜잭션 핸들" 행
5. Java·Kotlin 12장: 12.1 표의 `QueryBuilder` 빈 행, "스트림과 `findBy`" 절의 동작 조건 문장(Spring 모드 핸들 안), 12.6 핸들 안내 문장과 표의 "트랜잭션 핸들" 행, 12.8 글머리(빈의 클래스 `SpringQueryBuilder`). Java 12.8의 직접 만드는 빈 예제를 `config`에서 `spring-query-builder`로 바꾸고 아래 두 문장(로컬 모드, 트랜잭션 매니저) 추가, 출처 줄 변경. Kotlin 12.5 예제 `beans`의 `queryBuilder` 빈(`SpringQueryBuilder`), 12.8 문단 두 문장 추가와 출처 줄에 `ManualKotlinBeansTest.kt`(`beans`)
6. 최종 검토 반영(2026-12-10). Java·Kotlin 12.8: 새 문단 "영속성 단위가 둘 이상인 경우"(세 문장과 예제 `second-unit-query-builder`), 출처 줄에 `second-unit-query-builder`. Java·Kotlin 14장: 14.3 "읽기 전용"의 `LQL-4058` 문장("로컬 모드와 Spring 모드(JTA 포함)"), 14.4 모드 표의 "가상 스레드" 행 Spring 모드 칸, "Spring 모드" 글머리(트랜잭션 매니저 지정 불가 문장을 지우고 `LQL-4064`와 생성자 안내 글머리 추가), "Spring 모드의 규칙" 표 1행(`entityManager()`)과 2행(`NOT_SUPPORTED` 범위), 표 아래 `close()` 문단(미측정을 실측 결과 세 문장으로 교체), 14.6 세 조건 문장 뒤의 "저장소 밖의 구성" 문장, 14.9 표의 `LQL-4064` 행
7. DB 실측 반영(2026-12-10). Java·Kotlin 14.5: "자기 교착" 다음의 새 글머리 "인덱스 없는 조건"(MySQL·MariaDB REPEATABLE READ에서 인덱스 없는 조건의 `UPDATE`가 읽은 행과 간격을 모두 잠가 핸들의 다른 행 수정과 삽입도 기다림, 기본 키 조건이면 기다리지 않음. 실측: MariaDB 10.11, MySQL 8.4)

## D87 연관 함께 읽기(`fetch`)(2026-12-08, 일본어와 중국어 대기)

1. Java·Kotlin 04장: 새 절 "4.13 연관 함께 읽기(`fetch`)"와 하위 절 "실행 방식과 SQL 수", "페이징과 결과 함수", "`select`와 함께 쓰기", "명시적 조인 쿼리", "영속성 컨텍스트와 트랜잭션", "`toStream()`과 함께 쓰기", "오류". Java 예제 `fetch-to-one`, `fetch-where-join`, `fetch-collection`, `fetch-projection`, `fetch-projection-to-one`, `fetch-join`, Kotlin 예제 `fetch-to-one`, `fetch-where-join`, `fetch-collection`, `fetch-projection`, `fetch-pair`, `fetch-join`. SQL 블록 `fetch-to-one`, `fetch-where-join`(select 목록 전체)
2. Java·Kotlin 02장 "`toStream()`" 절: 커서를 열지 않는 경우에 컬렉션 `fetch` 추가("이 세 경우"), 새 문단 "스트림과 연관"(to-one `fetch` 안내, 4.13 링크). Kotlin 02장 "MySQL 스트리밍 모드"의 `Integer.MIN_VALUE`를 `Int.MIN_VALUE`로
3. 11장: `LQL-3xxx` 범위(`LQL-3076`까지), `LQL-3072`~`LQL-3076` 행
4. Java·Kotlin 10장 "정렬과 페이징" 제한 표: "`limit` / `offset`과 함께 쓴 컬렉션 fetch join" 행을 "컬렉션을 본 쿼리의 `join fetch` 하나로 읽기" 행으로 바꿈(대신 작성할 것: 컬렉션 `fetch`, 4.13 링크)

5. 최종 리뷰 반영(2026-12-09): Java·Kotlin 02장 결과 함수 표 `toStream()` 행의 트랜잭션 문장(묶인 범위, 커서를 열지 않는 경로는 예외), Java·Kotlin 04장 4.13 경로 규칙의 새 글머리("`fetch`는 호출한 쿼리 객체를 바꿈, 힌트처럼 앞 단계와 공유"), 같은 절 `EntityManager` 표의 "묶인 `EntityManager` 없음" 행(반환한 엔티티는 detached, 컬렉션은 채워짐)

## 01장 개요의 사용 예시(2026-12-03, 일본어와 중국어 대기)

01장의 "설계 원칙" 절을 "사용 예시" 절로 바꿨습니다. 조회는 Java와 Kotlin, 조인/수정/삭제/삽입, 서브쿼리, 그룹화와 CTE, 업서트, keyset 페이징, 프로시저와 DB 함수, Spring Data JPA 연동은 Kotlin으로만 보입니다(예제 `usage-select`, `usage`, `usage-subquery`, `usage-cte`, `usage-upsert`, `usage-keyset`, `usage-procedure`, `usage-function`, `usage-spring`). "왜 lambdaQL인가?" 표의 "분석 실패는 오류" 행도 지웠습니다(네 언어 반영).

영어는 같은 날 반영했습니다(루트 README가 영어 01장에서 생성되기 때문). 일본어와 중국어 01장은 맨 위에 안내를 두었습니다.

## D82 엔티티끼리의 비교(2026-12-03, 일본어와 중국어 대기)

엔티티끼리의 `==`, `equals`, `Objects.equals`를 id 비교로 번역하면서 바뀐 한국어 원본입니다. 아래 페이지의 번역본 맨 위에 안내를 두었습니다.

1. Java 03장 3.13: 경로 표의 "연관을 엔티티와 비교" 행, 새 문단 "엔티티의 비교"(예제 `entity-captured`, `entity-not-equal`, `entity-join`, `entity-paths`와 SQL 블록, 참고 줄, 목록), 추가 사항의 `LQL-3011` 줄 삭제. 3.7의 `rejected-forms` 예제에서 엔티티 비교 줄 삭제. 3.15 거부 표의 엔티티 비교 행 삭제
2. Kotlin 03장 3.13: 경로 표의 행, 새 문단 "엔티티의 비교"(예제 `entity-captured`, `entity-join`과 SQL 블록, 참고 줄, 목록), 추가 사항의 id 비교 줄 삭제. 3.15 거부 표의 엔티티 비교 행 삭제
3. Java·Kotlin 10장: R8 행, 지원하지 않는 표의 엔티티 비교 행 삭제
4. Kotlin 09장: 연산자 표의 엔티티 `==` 행, KC13 삭제 표기
5. 11장: `LQL-4xxx` 범위(`LQL-4048`까지), `LQL-4048` 행

## D74 문자열 함수, D75 날짜 비교 메서드, D76 람다 안 컬렉션의 IN, D77 범위(2026-11-30 세 번역본에 반영 완료)

엔티티 값에 대한 문자열 함수와 문자열 결합을 지원하면서 바뀐 한국어 원본입니다. 아래 항목은 2026-11-30 영어, 일본어, 중국어에 반영했고, 번역 검사(`check_translation.py`)는 세 언어 모두 문제 0건입니다. 반영 중 원본도 고쳤습니다: Kotlin 3.14 문장의 확장 함수 이름(`isBetween`), Kotlin 10장 R21의 `isNullOrBlank`, `template-captured` 예제의 캡처 값 선언.

1. Java·Kotlin 03장: 3.8의 문자열 함수 안내 문장 교체, 새 절 3.8.1 "문자열 함수"(예제, 대응 표, Java·Kotlin과 다른 점, 인덱스 경고), 3.11 캡처 값 규칙의 `trim` 문장(Java), 3.13 거부 표의 문자열 행
2. Java 07장: 7.7의 문자열 연결 행, 7.10의 문자열 연결 행 삭제. Kotlin 07장: 지원하지 않는 표의 문자열 템플릿 행 삭제
3. Java 09장: 9.4의 문자열 메서드·`+` 문장, `lower(...)`·`upper(...)` 행. Kotlin 09장: 9.7 문단과 표, 연산자 표의 문자열 `+` 행, KC17과 KC20
4. Java·Kotlin 10장: 그 밖의 규칙(Java), R21(Kotlin), Java·SQL 차이 표의 문자열 연결 행과 새 "문자열 위치" 행, 지원하지 않는 표의 문자열 행
5. 01장 "Java와 Kotlin"의 문자열 함수 예, 11장 `LQL-5001` 설명

D75(`isAfter`·`isBefore`·`isEqual`)로 바뀐 곳: Java 03장 3.4 표와 새 예제, Kotlin 03장 3.4 표와 새 예제, Java 09장 연산자 표의 `compareTo` 행, Java·Kotlin 10장 그 밖의 규칙.

D76(람다 안에서 만든 컬렉션의 IN)으로 바뀐 곳: Java·Kotlin 03장 3.9 표와 새 예제(Kotlin은 배열 행과 예제 추가), Kotlin 03장 3.13 거부 표의 컬렉션 행 삭제, Kotlin 3.8.1 표의 `isNullOrBlank()` 행, Java 06장 `groupBy` 키 목록 아래 문장 삭제, Java 09장 연산자 표의 `List.of(...)` 행, Kotlin 09장 KC8·KC9 삭제 표기, Java·Kotlin 10장 지원하지 않는 표의 컬렉션 행 삭제.

D77(범위)과 토글 문서 수정으로 바뀐 곳: Java 03장 3.4 표의 `between` 행과 "범위" 문단·예제, 3.5.1의 토글 예제, Java 07장 7.7 토글 행과 7.10 조건부 값 행 삭제, Java 10장 DML 미지원 표의 조건부 값 행 삭제, Kotlin 03장 3.14 범위 표·문장과 "날짜와 시간의 범위" 문단·예제 두 개, 3.13 거부 표의 범위 행, Kotlin 10장 R18.

코드 블록은 새 테스트 구간(`StringFunctionTest`, `KotlinStringFunctionTest`, `TimeCompareTest`, `KotlinTimeCompareTest`, `InListTest`, `KotlinInListTest`, `CaseWhenTest#case-toggle`, `TimeCompareTest#between`, `KotlinTimeCompareTest#range`·`#own-extension`)과 바뀐 구간(`ManualJavaWhereTest#rejected-forms`, `ManualKotlinWhereTest#string-rejected`)입니다.

## D56 이후 한국어 원본 변경 반영(2026-11-25 네 언어에 반영 완료)

D56(예제를 테스트 사본으로 교체)부터 2026-11-25까지의 한국어 원본 변경을 영어, 일본어, 중국어에 반영했습니다. 남은 대기 항목은 없습니다.
쪽마다 현재 한국어판과 절 단위로 비교해 다시 옮겼고, 번역 검사 도구(`check_translation.py`)는 세 언어 모두 문제 0건입니다.

반영한 변경의 범위는 다음과 같습니다.

- D56 예제 교체와 출처 링크, 한국어 문구 정리, D54 조인 판정, 정렬 API(D59), LIKE(D60), 값 삼항·CASE WHEN(D61·D62)
- `count(컬럼)`·`count(o -> o)`·엔티티 쿼리의 `distinct()`(D67·D69), 조인 결과와 `toSet()`(D68), 엔티티 `select`(D70), 조인 10개(D71), `orderBy` 없을 때 정렬 없음(D73)
- Maven 좌표 `io.github.lambdaql`과 버전 0.0.2, 저장소 주소 `github.com/lambdaql/lambdaql`
- 컴파일러가 검사하는 내용의 설명 삭제, 본문의 규칙 번호 삭제(규칙 정리 표와 목차는 유지), 예제 맨 위의 import 줄
- Kotlin `it.cnt != 1` 설명 수정(9.15, 10장 G1)

번역본의 용어: 절 끝 출처 줄은 영어 "Example code:", 일본어 "コード例:", 중국어 "示例代码："를 씁니다. 11장의 메시지 표는 각 언어의 메시지 파일(`LqlMessages_*.properties`) 문구를 씁니다.

## D54·D55 반영(2026-11-23, `feature/unified-boot`)

다음 변경을 한국어 원본과 영어, 일본어, 중국어에 함께 반영했습니다. 남은 대기 항목은 없습니다.

1. D54: Kotlin `?.`·`!!`에 따른 where 조인 구분(개요, Kotlin 02·03·04·07·09·10·README, 11장 `LQL-5014`)
2. PostgreSQL·MySQL 반영으로 바뀐 `LQL-5001`·`LQL-5007` 메시지와 설명, upsert 주석
3. D55: Spring Boot 3·4 동시 지원(새 공통 페이지 13장, 02·10·11·12장과 README의 버전·아티팩트·데이터베이스 표기)

코드 블록은 `.claude/tools/docs/sync_code_blocks.py <기준 커밋> <언어>`로 먼저 맞췄습니다. 한글이 없는 블록은 그대로 복사하고, 한글 주석이 있는 블록은 바뀐 줄만 옮깁니다.
Kotlin 09장의 "네 가지 결정"은 표에 D54가 더해져 네 언어 모두 "다섯 가지"로 고쳤습니다.

## Boot 4 브랜치 반영(2026-11-19, `feature/boot4`)

다음 변경을 한국어 원본과 영어, 일본어, 중국어에 함께 반영했습니다. 남은 대기 항목은 없습니다.

1. U9 연관 경로 서브쿼리의 FK 표기 `fk(e0.customer)`
2. Oracle 함수 기반 인덱스의 숫자 변환(`FN(TO_NUMBER(COLUMN))`)
3. 클래스 파일 읽기: Java 24 이상은 `java.lang.classfile`(D52)
4. B8: 정수 컬럼과 소수 캡처 값은 소수 리터럴(`2.5BD`)
5. 매뉴얼을 Boot 4판 기준으로(D53): DB별 SQL 블록, 버전 표기, 빌드 안내, 미측정 표기, boolean과 파생 테이블 별칭 설명

코드 블록 안의 주석은 언어마다 번역되어 있습니다. 한국어 블록을 그대로 복사하면 번역한 주석이 지워지므로, 한글 주석이 있는 블록은 바뀐 줄만 옮깁니다.

## 한국어 원본 다듬기(2026-11-19 네 언어에 반영 완료)

번역 중 발견한 문구 문제 9건을 한국어 원본과 영어, 일본어, 중국어에 함께 고쳤습니다. 남은 대기 항목은 없습니다.

고치지 않은 것과 이유는 다음과 같습니다.

- 08장 `pass_procedure_paramater_names`: Hibernate 6.6.5의 설정 이름(`hibernate.query.pass_procedure_paramater_names`, `QuerySettings`)이 이 철자여서 문서를 그대로 둠
- README 첫 앵커 `lambdaql-user-manual-english`: 링크가 쓸 수 있어 이름을 바꾸지 않음
- 영어 번역본: 영어 제목은 `Insert ... select`, `Group by`, `Having`처럼 문장형 대문자이고 Java와 Kotlin이 이미 같아 제목을 바꾸지 않음
- 3.5, 6.6, `BigDecimal` 제목의 앵커: 번역본은 제목 자체가 같은 id를 만들어 명시 앵커를 넣지 않음(한국어 원본에만 명시 앵커 추가). 일본어와 중국어 Kotlin 06의 6.5는 제목을 Java에 맞추면서 id가 달라져 명시 앵커를 추가함

## D87 보완: fetch graph와 컬렉션 쿼리(2026-12-10, 일본어와 중국어 대기)

1. Java·Kotlin 04장 4.13 컬렉션 쿼리 힌트 목록: 새 글머리 "본 쿼리에 `jakarta.persistence.fetchgraph`가 있으면 컬렉션 쿼리에는 부모 엔티티의 빈 fetch graph를 줌"과 실측 문장

## D89 `lazyOthers()`(2026-12-10, 일본어와 중국어 대기)

1. Java·Kotlin 04장 새 절 4.14 "나머지 EAGER 지연(`lazyOthers()`)"(예제 `lazy-others`, `lazy-others-fetch`, 표, 역방향 일대일, 주의 사항, 오류)
2. 11장: `LQL-4xxx` 범위(`LQL-4065`까지), `LQL-4065` 행, 예외 표의 `IllegalStateException` 행

## D90 연관 엔티티 선택의 left join과 `first()`/`one()`의 NULL(2026-12-29, 일본어와 중국어 대기)

1. Java·Kotlin 06장 6.7 결과 메서드 표: `first()`, `one()` 행에 "값이 `null`이면 `Optional.empty()`"와 표 아래 문단(행 없음과 NULL 값의 구분은 `toList()`)
2. Java·Kotlin 06장 6.5 새 절 "연관 엔티티 키"(`association-key`, 예제 `group-by-association`)
3. Java·Kotlin 06장 6.8 "엔티티 선택"의 새 하위 절 "연관 경로의 엔티티"(`select-association`, 예제 `select-association`, Java는 `select-association-record`도), 예제 코드 줄의 구간 이름
4. Java·Kotlin 06장 6.11 J1 행: 연관 엔티티 경로와 엔티티 키 `groupBy`의 `select` 문장
5. Java 04장 4.13 `fetch-projection-to-one` 아래 HQL(`left join e0.order j1`)과 6.8 링크 문장

## D91 1.1.1 결함 수정(2026-12-29, 일본어와 중국어 대기)

영어는 같은 날 반영했습니다. 일본어와 중국어에는 예외 패키지 이름(`org.lambdaql.exception`)과 `03-where.md`의 HQL 한 줄만 반영했습니다.

1. Java 03장 3.12.2: `leftJoin`으로 조인한 엔티티의 id에는 "NULL이 될 수 없는 컬럼" 규칙을 적용하지 않음
2. Java/Kotlin 03장 빈 컬렉션 행: 연관을 거치는 경로의 `!contains`, `!in`
3. Java/Kotlin 03장 조인 규칙과 04장 4.5: 앞 단계가 `left join`이면 필수 연관도 `left join`
4. Java/Kotlin 06장 6.8 left join 절: `on`에서 조인하는 엔티티의 연관 경로 거부(`LQL-4066`)
5. Java/Kotlin 06장 6.9 규칙: 기본 생성자(`LQL-3078`)
6. Java/Kotlin 07-6장 규칙: 업서트의 `@Version` 증가
7. Java 09장 박싱 절과 Java/Kotlin 10장 10.3 표: 숫자 캐스트 두 행(`LQL-3077`)
8. 11장: `LQL-3077`, `LQL-3078`, `LQL-4066` 행과 코드 범위
9. Java/Kotlin 10장 비교 표: 문자열과 숫자를 이은 값의 비교(MariaDB collation) 행
