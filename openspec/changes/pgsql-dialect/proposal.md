# PostgreSQL next to MySQL: one query builder, two dialects (release 0.5.0)

## Why

dbutils produces SQL in two places:

- **The query builder.** Application code calls `new MysqlStatementBuilder().createSelect()` and gets a
  `Select` object. It then adds tables, conditions, ordering and so on through method calls
  (`s.fromTable("hund")`, `s.condition(Operator.AND, t.field("id"), Comparator.EQ, t.value(42))`), and
  finally asks for `s.getSql()` plus `s.getParams()`. The SQL text contains only *named parameters*
  such as `:value_1`, and the actual values travel separately in the params map. Spring's
  `NamedParameterJdbcTemplate` binds them, so a value never becomes part of the SQL text.
- **The repositories.** `AbstractRepository` (the base class behind `AbstractGuidRepositoryV2`, which
  application repositories extend) writes its own `SELECT … WHERE id = :id`, `INSERT`, `UPDATE`
  and `DELETE` statements as plain strings. These are built once per entity from its `@Table` and
  `@Column` annotations.

Both produce **MySQL** SQL, and nothing else is possible. The MySQL-specific parts are few,
roughly ten lines in total:

| What | MySQL (today) | PostgreSQL |
|---|---|---|
| Quoting a table, column or alias name | `` `hund_1`.`id` `` | `"hund_1"."id"` |
| Paging: skip 20 rows, return 10 | `LIMIT 20,10` | `LIMIT 10 OFFSET 20` |
| `Aggregate.RANDOM` | `RAND()` | `random()` |
| `Aggregate.GROUP_CONCAT` | `group_concat(x)` | `string_agg(CAST(x AS text), ',')` |
| A `Boolean` value given to the builder | bound as the integer `1` / `0` | must be bound as `true` / `false` |
| A `java.util.Date` / `Calendar` given to the builder | bound as the *string* `"2026-11-30 14:05:00.000"` | must be bound as a `java.sql.Timestamp` |

The last two rows are the dangerous ones. PostgreSQL refuses to compare a `boolean` column with an
integer, or a `timestamp` column with a string parameter
(`ERROR: operator does not exist: boolean = integer`). MySQL accepts both silently.

We want applications to be able to run on PostgreSQL. We also want an application to pick its
database through configuration, not by changing every query.

While reading the builder for this, four bugs turned up, and the `dbutil-schema-check` module and the
`DbTemplateHolder` class turned out to be dead code. Both are explained below.

## What Changes

- **A `Dialect`.** A dialect is a small object that answers the questions in the table above: how
  to quote a name, how to write a page limit, how to spell a function, and how to convert a value
  before binding it. There are two: `MysqlDialect`, which reproduces today's output byte for byte,
  and `PostgresDialect`.
- **One shared builder.** The nine `de.disk0.dbutil.impl.mysql.Mysql*` classes become one set of
  dialect-neutral classes in `de.disk0.dbutil.impl.sql`. They take a dialect and ask it whenever
  they reach one of the points above. A copied `pgsql` package was considered and rejected (see
  `design.md`, D1).
- **`MysqlStatementBuilder` stays, deprecated.** Its no-argument constructor still exists and
  produces exactly the same SQL and parameters as today. It is marked `@Deprecated` and points to
  the dialect-neutral way of getting a builder.
  - The other `impl.mysql` classes are implementation details that application code has no reason to
    touch. `createSelect()` and `createInsert()` hand them out only as `api` interfaces. They are
    renamed.
- **A factory: `StatementBuilders`.**
  - `StatementBuilders.forDialect("postgresql")` gives a builder for a named dialect.
  - `StatementBuilders.forDataSource(dataSource)` gives a builder for whatever database the data
    source points to.
- **Repositories know their dialect.** `AbstractMappingRepository` gets `getDialect()`,
  `setDialect(…)`, `getStatementBuilder()` and a protected `createSelect()`. It picks the dialect in
  this order:
  1. a dialect set explicitly with `setDialect`;
  2. the Spring property `dbutil.dialect`, for example `dbutil.dialect=postgresql` in
     `application.properties`;
  3. the database's own answer to "what are you?" (`DatabaseMetaData.getDatabaseProductName()`,
     which returns `MySQL`, `MariaDB` or `PostgreSQL`);
  4. MySQL, which is what every repository does today.

  `AbstractRepository`'s generated get/insert/update/delete SQL uses the same dialect's quoting. An
  application repository then changes `new MysqlStatementBuilder().createSelect()` to `createSelect()`,
  and the same code runs on either database.
- **Four builder bugs fixed.** Each currently produces a wrong query or crashes, so fixing them
  changes no query that works today:
  1. `Condition.condition(op, t1, "a", cmp, t2, "b")` on a nested condition compares column `a` with
     the **string** `"b"` instead of with column `b`. `Select.condition` with the same arguments does
     it correctly.
  2. `Insert.addField(t1, "a", t2, "b")` has the same mix-up.
  3. `createInsert()` produces an `INSERT` that cannot run, for two reasons. `Insert.getParams()`
     leaves out the inserted values ("no value supplied for parameter"). The column list also uses the
     table alias, `` INSERT INTO `hund` (`hund_1`.`name`) ``, but an `INSERT` never declares that
     alias.
  4. `SubSelect.addSelect(value, alias)` calls itself forever and throws `StackOverflowError`.

  A fifth, `FormatUtil`'s shared `SimpleDateFormat`, is not thread-safe. Two queries formatting a
  `Date` at the same moment can garble each other's value. It is replaced by an equivalent that is
  thread-safe and produces the identical string.
- **BREAKING: `dbutil-schema-check` is removed.** It cannot work. It passes a table name as a bound parameter (`show columns from :tableName`), which no
  database accepts, and both of its row mappers return `null`.
- **BREAKING: `DbTemplateHolder` and `DbTemplate` are removed.** The only code that read them is
  commented out (`AbstractMappingRepository.getTemplate()`), so calling `DbTemplateHolder.init()` or
  `clear()` has had no effect for several releases. Code that still calls them has to drop those
  calls when it moves to 0.5.0.
- **The release becomes 0.5.0.** Removing public classes and a module breaks anyone still using them,
  and the deprecation is new API.

## Not in this change

- **Hand-written SQL in applications.** SQL strings passed to `SimpleQuery` or `find(sql, params)`,
  for example ``new SimpleQuery("DELETE FROM `hund` WHERE `born` < :d")``, are sent to the database
  as written. dbutils cannot translate arbitrary SQL. An application moving to PostgreSQL has to
  rewrite those strings itself.
- **Schema creation and migration**, such as `CREATE TABLE`. dbutils has never done this.
- **Making MySQL and PostgreSQL behave identically.** Two differences remain and get documented:
  - **Names are case-sensitive on PostgreSQL when quoted.** `"Hund"` and `"hund"` are different
    tables, while MySQL on Linux treats them according to its own settings. Entities should use
    lower-case `@Table`/`@Column` names.
  - **`LIKE` is case-sensitive on PostgreSQL**, while MySQL's usual collations ignore case.

## Capabilities

### New Capabilities

- `sql-dialects`: what a dialect controls, the two dialects and their exact output, the guarantee that
  MySQL output stays unchanged, and the factory.
- `repository-dialect`: how a repository picks its dialect, and that its generated CRUD SQL follows it.
- `statement-builder`: the corrected behaviour of the four builder methods listed above.

### Modified Capabilities

None. There are no published specs yet.

## Impact

- **Code.** `dbutil-impl`: `impl.mysql.*` moves to `impl.sql.*`, `MysqlStatementBuilder` stays as a
  deprecated wrapper, new `impl.dialect` package, `StatementBuilders`, and changes to
  `AbstractMappingRepository`, `AbstractRepository` and `util/FormatUtil`.
  `util/DbTemplateHolder`, `util/DbTemplate` and `mysql/MysqlFieldValuePair` (unused) are deleted.
- **Modules.** `dbutil-schema-check` is deleted and removed from the root `pom.xml`.
- **Dependencies.** Test scope only: `org.postgresql:postgresql`. The version comes from the Spring
  Boot BOM.
- **Tests.** The SQL-string tests run once per dialect, and the MySQL expectations stay exactly as
  they are. The round-trip tests also run against a real PostgreSQL when one is configured.
- **Docs.** The new README and `docs/` (written just before this change) need updating:
  - delete `docs/schema-check.md` and the module's entry in the README;
  - rewrite the "MySQL/MariaDB only" statements in `docs/limitations.md` and `docs/query-builder.md`;
  - add a dialect page;
  - drop the builder bugs from `limitations.md`, since they are fixed.
- **Applications** moving to 0.5.0 must drop any `DbTemplateHolder` calls. Changing
  `new MysqlStatementBuilder().createSelect()` to `createSelect()` is optional, but it is what makes a
  repository portable.
