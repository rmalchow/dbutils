# Tasks: PostgreSQL dialect (release 0.5.0)

> **For the implementing agents.** Read `proposal.md` and `design.md` first. Decision numbers (D1…D9)
> refer to `design.md`.
>
> - **Do not commit**, unless a task says so. Leave changes in the working tree and report the files
>   you touched.
> - Do not run `release.sh` and do not push.
> - `openspec/` is not yours to edit, apart from ticking boxes in this file.
> - JDK 25, Maven 3.9. Each group ends with `mvn verify` green from the repo root.
> - **MySQL output must not change.** Never edit an existing MySQL SQL expectation in a test. If one
>   fails, the code is wrong, not the test.
> - PostgreSQL for the integration tests:
>   `docker run --rm -d --name dbutil-pg -e POSTGRES_PASSWORD=pg -p 55432:5432 postgres:17`, then run
>   Maven with
>   `-Ddbutil.it.postgres.url='jdbc:postgresql://localhost:55432/postgres?user=postgres&password=pg'`.
>   Stop the container when done.

## 1. Pin the current MySQL output (before any refactoring)

- [ ] 1.1 Add `GoldenMysqlSqlTest`. Build one statement with `new MysqlStatementBuilder()` that uses
      every feature: `fromTable` (twice), `join`, `leftJoin`, `leftOuterJoin` with `addOn`, `from()`
      sub-select, `union()`, every `Aggregate`, `field(Aggregate, …)`, `random()`, `IN` and `NOT_IN`
      with a list, `isNull`/`isNotNull`, nested AND/OR, `group`, `order` both ways, and `limit` in all
      three forms (D2). Use values of type `String`, `Integer`, `Boolean`, `java.util.Date` (fixed
      epoch) and an enum. Record `getSql()` and `getParams()` **from the current code** as the
      expected values. Leave out the call shapes fixed in group 5.
- [ ] 1.2 Add `CrudStatementsTest`. For a test entity, assert all five strings from
      `AbstractRepository` (`getFindOneStatement` … `getDeleteOneStatement`) exactly as produced now.
- [ ] 1.3 `mvn verify` green. These tests are the contract for groups 2–4.

## 2. Dialect and shared builder (D1, D2, D4)

- [ ] 2.1 Create `impl.dialect`: `Dialect`, `MysqlDialect`, `PostgresDialect`, `Dialects`
      (`MYSQL`, `POSTGRESQL`, `byName(String)`) and the `StatementContext` record.
      - `MysqlDialect.bind` = `FormatUtil.resolve`.
      - `PostgresDialect.bind` = identity.
- [ ] 2.2 Move `impl.mysql.Mysql{Select,Insert,Condition,Field,TableReferenceSimple,TableReferenceJoinTable,TableReferenceSubSelect}`
      to `impl.sql.Sql*` (use `git mv` so history follows). Replace the `AliasGenerator` constructor
      parameters with `StatementContext`.
      - Replace every backtick with `dialect.quote`.
      - Replace the `LIMIT` block with `dialect.limit`.
      - Replace the aggregate switch with `dialect.function`.
      - Replace the `FormatUtil.resolve` call with `dialect.bind`.
      - Keep `EnumUtil.resolveEnums` where it is.
- [ ] 2.3 Add `SqlStatementBuilder(Dialect)`. Turn `MysqlStatementBuilder` into the deprecated
      subclass (D4), with Javadoc pointing to `createSelect()` and `StatementBuilders`.
- [ ] 2.4 Delete `impl/mysql/MysqlFieldValuePair.java` (unused).
- [ ] 2.5 `GoldenMysqlSqlTest`, `CrudStatementsTest` and all existing SQL-string tests pass
      **unchanged**.

## 3. PostgreSQL rendering tests (D2, D3)

- [ ] 3.1 For each of `AndOrTest`, `UnionTest`, `AggregateTest`, `AggregateFieldTest`,
      `SelectValueTest`, `TableFromObjectTest`, `IdentifierTest`, `InTest` (string part) and
      `ValuesAreBoundTest`, add PostgreSQL test methods with their own expected strings. Use
      `new SqlStatementBuilder(Dialects.POSTGRESQL)`.
- [ ] 3.2 Add a `PostgresDialectTest`:
      - the `limit` forms;
      - `random()`;
      - `string_agg` with one argument;
      - `UnsupportedOperationException` for two arguments and for a `DISTINCT` argument;
      - `Boolean`, `Date` and `Calendar` passed through unchanged;
      - `"Hund"` kept in mixed case.
- [ ] 3.3 Add a test that `IdentifierTest`'s injection names are rejected under the PostgreSQL dialect
      too, including a name containing `"`.

## 4. Factory and repository dialect (D5, D6)

- [ ] 4.1 Add `StatementBuilders` and `Dialects.detect(DataSource)` as in D5, including the
      not-cached fallback on connection failure and one INFO log per unknown product name.
- [ ] 4.2 `AbstractMappingRepository`: add `getDialect`, `setDialect(Dialect)`, `setDialect(String)`,
      `getStatementBuilder`, protected `createSelect`, and an
      `@Autowired(required = false) setEnvironment(Environment)`. Delete the commented-out
      `DbTemplateHolder` block in `getTemplate()`.
- [ ] 4.3 `AbstractRepository`: build the five statements with `getDialect().quote(…)`. Keep the exact
      spacing (D6). `setDialect` clears the cached statements.
- [ ] 4.4 Add `DialectResolutionTest`:
      - setting beats property beats detection;
      - a mocked `DatabaseMetaData` for `MySQL`, `MariaDB`, `PostgreSQL`, `H2` and an unknown name;
      - a connection failure falls back to MySQL and is retried on the next call;
      - no `DataSource` gives MySQL;
      - a plain `AnnotationConfigApplicationContext` without a placeholder configurer works.
- [ ] 4.5 Extend `CrudStatementsTest` with the PostgreSQL strings.
- [ ] 4.6 `dbutils-examples/ExampleRepository`: use `createSelect()` instead of
      `new MysqlStatementBuilder()`.

## 5. Builder bug fixes (D7)

Write each test first and see it fail, then fix.

- [ ] 5.1 `SqlCondition.condition(op, t1, f1, c, t2, f2)` uses `t2.field(f2)`.
- [ ] 5.2 `SqlInsert`:
      - `addField(tr, f, tr2, f2)` uses `tr2.field(f2)`;
      - the column list renders `dialect.quote(field)` without an alias;
      - `getParams()` includes the values' parameters.

      Add a test that runs a built insert against H2 and, when configured, PostgreSQL.
- [ ] 5.3 `SqlTableReferenceSubSelect.addSelect(Object, String)` forwards to `select.addSelect`.
- [ ] 5.4 `FormatUtil`: `ThreadLocal<SimpleDateFormat>`. Add a concurrency test: 16 threads × 10,000
      distinct dates, each compared with the single-threaded result.
- [ ] 5.5 `GoldenMysqlSqlTest` and all MySQL expectations are still unchanged.

## 6. PostgreSQL integration (D9)

- [ ] 6.1 Add `org.postgresql:postgresql` (test scope, version from the BOM) to `dbutil-impl/pom.xml`.
- [ ] 6.2 Give `TestBase` a way to run against PostgreSQL when `dbutil.it.postgres.url` is set, and skip
      otherwise via `Assumptions`. Each test uses its own schema (`CREATE SCHEMA t_<random>`, set as
      `currentSchema`), dropped afterwards.
- [ ] 6.3 Add the per-database DDL switch for differing column types. Run `FieldTypeRoundTripTest`,
      `LifecycleTest`, `BlobRoundTripTest` and `InTest` against PostgreSQL.
- [ ] 6.4 Add `PostgresConditionTypesTest`: conditions on a `boolean`, a `timestamp` (given as
      `java.util.Date` and as `Calendar`) and an enum column return the right rows.
- [ ] 6.5 Run the full build once with the container from the header and once without, and report both
      results.

## 7. Removals (D8)

- [ ] 7.1 Delete the `dbutil-schema-check` module directory and its `<module>` entry in the root
      `pom.xml`. Check `release.sh` and `dbutils-examples` for references.
- [ ] 7.2 Delete `impl/util/DbTemplateHolder.java` and `impl/util/DbTemplate.java`.
- [ ] 7.3 Bump the version line to `0.5.0-SNAPSHOT` in all poms.

## 8. Documentation

- [ ] 8.1 Add `docs/dialects.md`, covering:
      - how the dialect is chosen (the D5 order, `dbutil.dialect`);
      - the D2 table;
      - migrating `new MysqlStatementBuilder().createSelect()` to `createSelect()`;
      - the documented differences (quoted names are case-sensitive; `LIKE` is case-sensitive;
        `concat` with `NULL`; `group_concat` limits; an offset without a maximum is ignored);
      - that hand-written SQL in `SimpleQuery` and `find(sql, …)` is not translated.
- [ ] 8.2 Delete `docs/schema-check.md`. Remove the schema-check module from the README and the docs
      index.
- [ ] 8.3 Update `docs/limitations.md` and `docs/query-builder.md`:
      - remove "MySQL/MariaDB only";
      - remove the fixed builder bugs;
      - switch examples to `createSelect()`;
      - mention the deprecation.
- [ ] 8.4 Add a 0.5.0 section to `docs/migration.md`:
      - the deprecation;
      - the removed module and classes, including "delete `DbTemplateHolder` calls";
      - the bug fixes with before/after SQL (from D7).
