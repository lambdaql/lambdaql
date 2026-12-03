<a id="74-delete"></a>
# 7.4 삭제(delete) (Java)

[7. 수정, 삽입, 삭제 (Java)](07-dml.md) | [7.2 수정(update)](07-2-update.md) | **7.4 삭제(delete)** | [7.5 삽입(insert)](07-5-insert.md) | [7.6 업서트(upsert)](07-6-upsert.md) | [Kotlin](../kotlin/07-4-delete.md)

---

<!-- region: DmlQueryTest.java#delete -->
```java
ExecutableDelete<Order> d = qb.delete(Order.class).where(o -> o.getStatus() == 3);
assertEquals("delete from Order e0 where e0.status = 3", d.toHql().hql());
int deleted = d.execute();
// a path: the same rows as qb.from(Order.class).where(same lambda) - orders without a customer stay
ExecutableDelete<Order> byName = qb.delete(Order.class).where(o -> o.getCustomer().getName() == null);
assertEquals("delete from Order e0 where (select s1.name from Customer s1 where s1.id = fk(e0.customer)) is null"
        + " and e0.customer.id is not null", byName.toHql().hql());
```

**데이터베이스별 SQL**

<!-- sql: delete -->
```sql
-- H2, PostgreSQL, Oracle
delete from orders o1_0
where o1_0.status=3

-- MariaDB, MySQL
delete o1_0 from orders o1_0
where o1_0.status=3
```

<!-- sql: delete#2 -->
```sql
-- H2, PostgreSQL, Oracle
delete from orders o1_0
where (select c1_0.name from customers c1_0 where c1_0.id=o1_0.customer_id) is null and o1_0.customer_id is not null

-- MariaDB
delete from orders
where (select c1_0.name from customers c1_0 where c1_0.id=orders.customer_id) is null and customer_id is not null

-- MySQL
delete o1_0 from orders o1_0
where (select * from (select c1_0.name from customers c1_0 where c1_0.id=o1_0.customer_id) _sub_) is null and o1_0.customer_id is not null
```

MariaDB는 `delete o1_0 from orders o1_0`로 씁니다. H2와 Oracle은 `delete from orders o1_0`로 씁니다.

두 번째 문장은 `qb.from(Order.class).where(o -> o.getCustomer().getName() == null)`이 반환하는 것과 **같은 행**, 즉 고객의 이름이 없는 주문을 삭제합니다.
고객이 **없는** 주문은 이 조건에 맞지 않으므로 삭제되지 않습니다. 조회에서도 이 경로는 inner join입니다.
고객이 없는 주문도 삭제하려면 null 가드(`o.getCustomer() == null || ...`)를 함께 쓰십시오. 조회와 마찬가지로 고객이 없는 주문도 대상이 됩니다.

모든 행을 삭제할 때는 `all()`이 필요합니다.

<!-- region: ManualJavaDmlTest.java#delete-all -->
```java
ExecutableDelete<Order> d = qb.delete(Order.class).all();
assertEquals("delete from Order e0", d.toHql().hql());
int deleted = d.execute();
```

id 목록으로 삭제(캡처한 컬렉션):

<!-- region: ManualJavaDmlTest.java#delete-in -->
```java
List<Long> ids = all;                               // ids read before, for example from a request
ExecutableDelete<Item> d = qb.delete(Item.class).where(i -> ids.contains(i.getId()));
assertEquals("delete from Item e0 where e0.id in (:p1)", d.toHql().hql());
int deleted = d.execute();
```

`where` 안의 서브쿼리는 [5. 서브쿼리](05-subquery.md)처럼 두 번째 람다 표현식 인자 `sub`를 사용합니다.
품목이 없는 주문을 삭제하는 예:

<!-- region: SubqueryTest.java#dml-subquery -->
```java
ExecutableDelete<Order> d = qb.delete(Order.class)
        .where((o, sub) -> !sub.from(Item.class).where(i -> i.getOrder().getId() == o.getId()).exists());
assertEquals("delete from Order e0 where not exists (select 1 from Item s1 where s1.order.id = e0.id)", d.toHql().hql());
```

**데이터베이스별 SQL**

<!-- sql: dml-subquery -->
```sql
-- H2, PostgreSQL, Oracle
delete from orders o1_0
where not exists(select 1 from items i1_0 where i1_0.order_id=o1_0.id)

-- MariaDB
delete from orders
where not exists(select 1 from items i1_0 where i1_0.order_id=orders.id)

-- MySQL
delete o1_0 from orders o1_0
where not exists(select * from (select 1 from items i1_0 where i1_0.order_id=o1_0.id) _sub_)
```

모든 JPA 벌크 문장과 마찬가지로, delete는 JPA `cascade`나 `orphanRemoval`을 실행하지 않고 이미 로드된 엔티티에도 반영되지 않습니다.
delete에는 트랜잭션이 필요합니다([7.8](07-dml.md#transactions) 참고).

예제 코드: [`DmlQueryTest.java`](https://github.com/lambdaql/lambdaql/blob/main/query/src/test/java/org/lambdaql/query/DmlQueryTest.java)(`delete`), [`ManualJavaDmlTest.java`](https://github.com/lambdaql/lambdaql/blob/main/query/src/test/java/org/lambdaql/query/ManualJavaDmlTest.java)(`delete-all`, `delete-in`), [`SubqueryTest.java`](https://github.com/lambdaql/lambdaql/blob/main/query/src/test/java/org/lambdaql/query/SubqueryTest.java)(`dml-subquery`).

<a id="delete-with-a-subquery-on-the-same-table"></a>
## 같은 테이블을 읽는 서브쿼리

`where`의 서브쿼리가 삭제 대상 엔티티(또는 같은 상속 계층의 엔티티)를 읽을 수 있습니다. 서브쿼리 자신의 `from`, 서브쿼리 안의 조인, U9의 상관 스칼라 서브쿼리가 이에 해당합니다.
이때 lambdaQL은 먼저 대상 id를 파생 테이블로 읽고 그 id로 삭제합니다.

```
delete from Order d0 where d0.id in (select t.id from (select e0.id as id from Order e0 where <condition>) t)
```

- 이유: 서브쿼리가 대상 테이블을 읽으면 MariaDB는 Hibernate의 `delete t from …`을 거부합니다(오류 1093, "specified twice").
- 상관 서브쿼리에도 같은 형태가 동작합니다. 서브쿼리만 감싸는 방식은 상관 서브쿼리에 쓸 수 없습니다.
- H2, MariaDB 10.11, Oracle 23.26에서 실측했습니다(비상관 `avg`, 상관 `exists`, `max`, 서브쿼리 안의 조인). 세 DB에서 삭제한 행 수가 같고, MariaDB도 실패하지 않습니다.
- 다른 테이블을 읽는 서브쿼리는 기존 형태를 유지합니다(위의 `not exists` 예).
- `update`는 감싸지 않습니다. 자기 테이블을 읽는 서브쿼리가 있는 `update`는 세 DB 모두에서 동작합니다(MariaDB 10.11에서 실측).
- 복합 id 엔티티는 감싸지 않습니다. `limit`이 있는 delete는 원래 아래의 감싼 형태(별칭 `x0`)를 사용합니다.

<!-- region: DmlQueryTest.java#delete-self-subquery -->
```java
// the subquery reads the target table: lambdaQL reads the matching ids through a derived table first,
// because MariaDB cannot delete from a table that a subquery reads (error 1093)
ExecutableDelete<Order> d = qb.delete(Order.class)
        .where((o, sub) -> o.getPrice() < sub.from(Order.class).avg(x -> x.getPrice()));
assertEquals("delete from Order d0 where d0.id in (select t.id from (select e0.id as id from Order e0"
        + " where e0.price < (select avg(s1.price) from Order s1)) t)", d.toHql().hql());
// a subquery on another table keeps the plain form
ExecutableDelete<Order> unused = qb.delete(Order.class)
        .where((o, sub) -> !sub.from(Item.class).where(i -> i.getOrder().getId() == o.getId()).exists());
assertEquals("delete from Order e0 where not exists (select 1 from Item s1 where s1.order.id = e0.id)",
        unused.toHql().hql());
```

예제 코드: [`DmlQueryTest.java`](https://github.com/lambdaql/lambdaql/blob/main/query/src/test/java/org/lambdaql/query/DmlQueryTest.java)(`delete-self-subquery`).

<a id="delete-the-first-rows-limit"></a>
## 앞쪽 행 삭제: `limit`

`where(...)` 또는 `all()` 뒤에 `orderBy(...)`와 `limit(n)`을 붙이면 최대 `n`개 행을 삭제합니다. 대상은 `qb.from(X.class).where(same).orderBy(same)`의 앞쪽 `n`개 행입니다.
많은 행을 작은 단위로 나누어 처리할 때 사용합니다.

- `orderBy`가 없으면 id 순서입니다.
- lambdaQL은 id를 마지막 정렬 키로 추가하므로 순서가 항상 같습니다([동순위 처리](04-order-paging.md#tie-breaker-automatic-id) 참고).
- `orderBy`에는 조회와 마찬가지로 정렬 람다 표현식이나 `SortSpec`을 지정합니다([4. 정렬과 페이징](04-order-paging.md) 참고).
- `limit` 없는 `orderBy`는 오류(`IllegalStateException`)입니다. 이 경우 순서가 아무 역할을 하지 않기 때문입니다.

<!-- region: DmlQueryTest.java#delete-limit -->
```java
// the first rows of qb.from(Order.class).where(same).orderBy(same); the id is the last sort key
ExecutableDelete<Order> d = qb.delete(Order.class)
        .where(o -> o.getStatus() == 1)
        .orderBy(o -> asc(o.getPrice()))
        .limit(1);
assertEquals("delete from Order e0 where e0.id in (select t.id from (select x0.id as id from Order x0"
        + " where x0.status = 1 order by x0.price asc, x0.id asc limit 1) t)", d.toHql().hql());
int deleted = d.execute();
```

**데이터베이스별 SQL**

<!-- sql: delete-limit -->
```sql
-- H2, PostgreSQL
delete from orders o1_0
where o1_0.id in (select t1_0.c0 from (select o2_0.id from orders o2_0 where o2_0.status=1 order by o2_0.price,o2_0.id fetch first 1 rows only) t1_0(c0))

-- MariaDB
delete o1_0 from orders o1_0
where o1_0.id in (select * from (select t1_0.c0 from (select * from (select o2_0.id c0 from orders o2_0 where o2_0.status=1 order by o2_0.price,o2_0.id limit 1) _sub_) t1_0) _sub_)

-- MySQL
delete o1_0 from orders o1_0
where o1_0.id in (select * from (select t1_0.c0 from (select * from (select o2_0.id from orders o2_0 where o2_0.status=1 order by o2_0.price,o2_0.id limit 1) _sub_) t1_0(c0)) _sub_)

-- Oracle
delete from orders o1_0
where o1_0.id in (select t1_0.c0 from (select o2_0.id c0 from orders o2_0 where o2_0.status=1 order by o2_0.price,o2_0.id fetch first 1 rows only) t1_0)
```

lambdaQL은 limit을 `e0.id in (select t.id from (select x0.id as id from X x0 ... order by ... limit n) t)`로 렌더링합니다.

- 안쪽 select는 조인을 포함해 조회 규칙을 따릅니다. 따라서 이 문장은 조회가 반환하는 행과 정확히 같은 행을 삭제합니다.
- 파생 테이블 `t`는 MariaDB를 위한 것입니다. 파생 테이블이 없으면 MariaDB는 `in` 서브쿼리의 `limit`(오류 1235)과 대상 테이블을 읽는 서브쿼리(오류 1093)를 거부합니다.
- H2와 Oracle은 `fetch first 1 rows only`, MariaDB는 `limit 1`로 씁니다.

예제 코드: [`DmlQueryTest.java`](https://github.com/lambdaql/lambdaql/blob/main/query/src/test/java/org/lambdaql/query/DmlQueryTest.java)(`delete-limit`).

<a id="delete-exactly-one-row-executeone"></a>
## 정확히 한 행 삭제: `executeOne()`

`executeOne()`은 **1행 보호**를 적용해 delete를 실행합니다. 조건이 한 행에 맞아야 하는 경우(예: 유일 키)에 `execute()` 대신 사용하십시오.

1. lambdaQL이 조건에 맞는 행의 id를 최대 2개 읽습니다.
2. id가 없으면 아무것도 변경하지 않고 0을 반환합니다.
3. id가 2개이면 아무것도 변경하지 않고 JPA `NonUniqueResultException`을 던집니다.
4. id가 1개이면 `id = :p and (조건)`으로 그 행을 삭제하고 1을 반환합니다. 그사이 그 행이 조건에서 벗어났으면 0을 반환합니다.

문장에 id 하나를 지정하므로 2행 이상을 변경하지 않습니다. 이 보호는 롤백에 의존하지 않습니다.

<!-- region: DmlQueryTest.java#execute-one -->
```java
// one row matches: it is deleted
int one = qb.delete(Order.class).where(o -> o.getId() == id).executeOne();
// two or more rows match: nothing is deleted
assertThrows(jakarta.persistence.NonUniqueResultException.class,
        () -> qb.delete(Order.class).where(o -> o.getPrice() > 100).executeOne());
```

- `executeOne()`을 `orderBy`나 `limit`과 함께 쓰면 오류(`IllegalStateException`)입니다.
- `limit`과 `executeOne()`은 복합 키 엔티티를 지원하지 않습니다.
- Spring 리포지토리에서는 `deleteOne(where)`가 같은 동작을 하며, `IncorrectResultSizeDataAccessException`을 던집니다([12.4](12-spring-data-jpa.md#one-row-protection-deleteone-and-updateone) 참고).

---

[7. 수정, 삽입, 삭제 (Java)](07-dml.md) | [7.2 수정(update)](07-2-update.md) | **7.4 삭제(delete)** | [7.5 삽입(insert)](07-5-insert.md) | [7.6 업서트(upsert)](07-6-upsert.md) | [Kotlin](../kotlin/07-4-delete.md)

예제 코드: [`DmlQueryTest.java`](https://github.com/lambdaql/lambdaql/blob/main/query/src/test/java/org/lambdaql/query/DmlQueryTest.java)(`execute-one`).

