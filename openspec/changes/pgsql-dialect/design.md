# Design: one query builder, two dialects

## Context: how a query becomes SQL today

Take a typical query:

```java
Select s = new MysqlStatementBuilder().createSelect();
TableReference t = s.fromTable("hund");
s.condition(Operator.AND, t.field("active"), Comparator.EQ, t.value(true));
s.order(t.field("name"), true);
s.limit(20, 10);
String sql = s.getSql();
Map<String, Object> params = s.getParams();
```

Today this produces:

```
SELECT * FROM `hund` `hund_1` WHERE `hund_1`.`active` = :value_1 ORDER BY `hund_1`.`name` ASC LIMIT 20,10
params = {value_1=1}
```

Each object involved knows how to write its own piece:

- `MysqlSelect` writes `SELECT … FROM … WHERE … ORDER BY … LIMIT …`.
- `MysqlTableReferenceSimple` writes `` `hund` `hund_1` ``: the table name followed by an *alias*, a
  short name for this use of the table. Aliases come from `AliasGenerator`, which hands out `hund_1`,
  `hund_2` and so on, one counter per prefix. A statement and all of its pieces share one
  `AliasGenerator`, so a table that appears twice gets two different aliases.
- `MysqlField` writes a column (`` `hund_1`.`active` ``), a parameter placeholder (`:value_1`), a
  function call (`avg(…)`) or an alias (`` AS `x` ``).
  - When it is given a *value*, it runs the value through `EnumUtil.resolveEnums` (enum → `name()`)
    and `FormatUtil.resolve`. `FormatUtil` turns `Boolean` into `1`/`0` and `Date`/`Calendar` into a
    `"yyyy-MM-dd HH:mm:ss.SSS"` string in the JVM's time zone.
  - It stores the value in its params map under a generated name (`value_1`).
- `MysqlCondition` writes `(a AND (b OR c))` trees.
- `MysqlTableReferenceJoinTable` writes the `[LEFT] [OUTER] JOIN … ON …` part, and
  `MysqlTableReferenceSubSelect` writes `(SELECT …) alias`.

The same query on PostgreSQL has to be:

```
SELECT * FROM "hund" "hund_1" WHERE "hund_1"."active" = :value_1 ORDER BY "hund_1"."name" ASC LIMIT 10 OFFSET 20
params = {value_1=true}
```

Three things differ: the quote character, the order of the two `LIMIT` numbers, and the value of the
parameter. Everything else is the same text.

Since commit d9be42b, every table, column and alias name is checked against `[A-Za-z_][A-Za-z0-9_]*`
by `Identifiers.require` before it enters SQL. That check does not depend on the database and stays
as it is. It is what makes quoting safe for both dialects, because a name that passes cannot contain
either quote character.

## Decisions

### D1. A `Dialect` object, not a copied package

**Rejected: a sibling package `impl.pgsql` with `PgsqlSelect`, `PgsqlField`, and so on.** It would
mean copying about 1,200 lines to change about ten. Every later fix would have to be made twice. The
identifier check from d9be42b, for example, touches four of the nine classes. The copies would also
drift apart in ways no test notices.

**Rejected: subclassing (`PgsqlField extends MysqlField`, overriding `getSql()`).** The
MySQL-specific parts sit in the middle of long `getSql()` methods. Overriding them means copying those
methods, which is the same problem as above. It would also keep "Mysql" in the name of the base class
that PostgreSQL uses.

**Chosen:** an interface with one method per point of difference:

```java
package de.disk0.dbutil.impl.dialect;

public interface Dialect {
    /** "mysql", "postgresql": for logs and for the dbutil.dialect property */
    String name();
    /** quote a name that has already passed Identifiers.require: hund -> `hund` or "hund" */
    String quote(String identifier);
    /** the paging clause, without a leading space; "" when max < 0. offset < 0 means "no offset" */
    String limit(int offset, int max);
    /** a function call such as avg(...); args is the already-rendered argument list */
    String function(Aggregate aggregate, String args);
    /** convert a value (enums already resolved) before it goes into the params map */
    Object bind(Object value);
}
```

There are two implementations, `MysqlDialect` and `PostgresDialect`, each about 30 lines. They are
stateless, and each has a single shared instance, `Dialects.MYSQL` and `Dialects.POSTGRESQL`.

The dialect travels together with the `AliasGenerator`. Both are needed by every builder object, and
both are shared by a whole statement. So they are bundled into one small record:

```java
record StatementContext(AliasGenerator aliases, Dialect dialect) { }
```

The builder classes get it in their constructors where they get the `AliasGenerator` today.

**Rejected: a `ThreadLocal` or static "current dialect".** It would save passing an argument, but
two repositories in the same thread talking to different databases is a real case. That happens
during a migration, which is exactly when PostgreSQL support matters. A statement whose output
depends on which thread built it is also hard to test.

### D2. What each dialect produces

| Point | `MysqlDialect` (= today, byte for byte) | `PostgresDialect` |
|---|---|---|
| `quote("hund")` | `` `hund` `` | `"hund"` |
| `limit(20, 10)` | `LIMIT 20,10` | `LIMIT 10 OFFSET 20` |
| `limit(-1, 10)` | `LIMIT 10` | `LIMIT 10` |
| `limit(20, -1)` | *(nothing)* | *(nothing)* |
| `RANDOM` | `RAND()` | `random()` |
| `GROUP_CONCAT` of one field | `group_concat(x)` | `string_agg(CAST(x AS text), ',')` |
| `AVG MIN MAX SUM CONCAT UPPER LOWER COUNT` | `avg(x)` and so on, lower-case name | same |
| `DISTINCT` | `DISTINCT x` | same |
| `STRAIGHT` | `x` (today it is ignored) | same |
| `bind(Boolean.TRUE)` | `1` | `Boolean.TRUE` |
| `bind(java.util.Date / Calendar)` | `"2026-11-30 14:05:00.000"` (JVM time zone) | unchanged object |
| `bind` of anything else | unchanged | unchanged |

Notes on the PostgreSQL column:

- **`limit(20, -1)` writes nothing in either dialect.** An offset without a maximum is silently
  ignored today. Changing that for MySQL would change MySQL output, and doing it only for PostgreSQL
  would make the two behave differently. It stays as it is and is documented.
- **`GROUP_CONCAT`.** MySQL's `group_concat` takes any number of expressions and joins rows with `,`.
  PostgreSQL's `string_agg(expr, delimiter)` takes exactly one *text* expression, hence the `CAST`.
  `group_concat` with several arguments, or wrapped around `DISTINCT`, has no direct translation.
  `PostgresDialect` throws `UnsupportedOperationException` for it with a clear message, rather than
  producing SQL that fails later on the server.
- **Dates are passed through unchanged.** Spring's `NamedParameterJdbcTemplate` (in
  `StatementCreatorUtils.setValue`) already binds a `java.util.Date` or `Calendar` whose SQL type is
  unknown as a JDBC `Timestamp`. That is what a PostgreSQL `timestamp` column expects. Converting
  ourselves would only duplicate Spring.
- **Booleans are passed through unchanged.** pgjdbc binds `Boolean` as `boolean`.
- **`CONCAT` is spelled the same but treats `NULL` differently.** `concat('a', NULL)` is `NULL` on
  MySQL and `'a'` on PostgreSQL. This is documented, not hidden.

**Why `MysqlDialect` keeps `1`/`0` and date strings**, even though passing the objects through would
also work on MySQL: the requirement is that existing output does not change, and
`ValuesAreBoundTest` pins it. A MySQL `TINYINT(1)` column compared with a bound `Boolean` behaves the
same today, but a `VARCHAR` column holding `'1'` would not. dbutils cannot know every schema it is
used with, so it keeps exactly what is sent today.

### D3. Name quoting on PostgreSQL, and upper and lower case

PostgreSQL turns unquoted names into lower case (`SELECT * FROM Hund` reads table `hund`). Quoted
names are taken exactly as written (`"Hund"` is a different table from `"hund"`).

**Chosen: always quote, as MySQL does.** Lower-case `snake_case` names, the usual convention for
dbutils entities, work identically quoted and unquoted. Quoting also lets reserved words such as
`user`, `order` or `group` be used as column names. MySQL code commonly uses those, because backticks
already allow it there.

**Rejected: never quote on PostgreSQL**, relying on `Identifiers` to keep names safe. Mixed-case names
would then work by accident, but every reserved word would become a syntax error, for example
`SELECT "user_1".user`. That is a worse failure, because it shows up on a random query rather than
on every query against one table.

**Rejected: lower-casing names in `PostgresDialect.quote`.** It would silently change which table an
entity maps to, and two entities named `Hund` and `hund` would collide. If someone has a mixed-case
schema on PostgreSQL, they need to see the mismatch, not have it guessed away.

### D4. Classes and packages

```
de.disk0.dbutil.impl.dialect   Dialect, MysqlDialect, PostgresDialect, Dialects, StatementContext
de.disk0.dbutil.impl.sql       SqlStatementBuilder, SqlSelect, SqlInsert, SqlCondition, SqlField,
                               SqlTableReferenceSimple, SqlTableReferenceJoinTable, SqlTableReferenceSubSelect
de.disk0.dbutil.impl           StatementBuilders (factory), repositories (as today)
de.disk0.dbutil.impl.mysql     MysqlStatementBuilder (@Deprecated), nothing else
```

- `SqlStatementBuilder(Dialect)` implements `StatementBuilder`. It is public. Code that knows its
  dialect, such as tests, may create it directly.
- `MysqlStatementBuilder` becomes:

  ```java
  /** @deprecated use {@code createSelect()} in a repository, or {@link StatementBuilders} */
  @Deprecated(since = "0.5.0")
  public class MysqlStatementBuilder extends SqlStatementBuilder {
      public MysqlStatementBuilder() { super(Dialects.MYSQL); }
  }
  ```

  It is still a `StatementBuilder`, so code that stores it in a variable of that type keeps working.
- The other seven `Mysql*` builder classes are moved and renamed. They are only ever handed out as
  `api` interfaces (`Select`, `Condition`, `Field` and so on), so code written against the API does not
  see the rename. `MysqlFieldValuePair` is unused even inside the library and is deleted.

**Rejected: a `PgsqlStatementBuilder` class next to the deprecated MySQL one.** It is the obvious
"sibling", but it would repeat exactly what is being deprecated: a backend chosen by a class name
written into every query. A test or a tool that wants PostgreSQL explicitly writes
`StatementBuilders.forDialect("postgresql")` or `new SqlStatementBuilder(Dialects.POSTGRESQL)`.

### D5. The factory and how a repository picks its dialect

```java
public final class StatementBuilders {
    public static StatementBuilder forDialect(Dialect d);
    /** "mysql", "mariadb" -> MySQL; "postgresql", "postgres", "pgsql" -> PostgreSQL; any case.
        Anything else -> IllegalArgumentException naming the accepted values. */
    public static StatementBuilder forDialect(String name);
    public static StatementBuilder forDataSource(DataSource ds);  // = forDialect(Dialects.detect(ds))
}
```

**Detection.** `Dialects.detect(DataSource)` opens one connection and reads
`DatabaseMetaData.getDatabaseProductName()`. With the drivers in use, the answers are:

| Driver | Product name | Dialect |
|---|---|---|
| MariaDB Connector/J 3 | `MariaDB` | MySQL |
| MySQL Connector/J, or MariaDB in compatibility mode | `MySQL` | MySQL |
| pgjdbc | `PostgreSQL` | PostgreSQL |
| H2 (the library's own tests) | `H2` | MySQL, logged once at INFO |
| anything else | … | MySQL, logged once at INFO |

If the connection fails, the result is MySQL and is *not* remembered, so the next call tries again.
A database that is down will fail the query itself anyway.

**Rejected: reading the JDBC URL** (`jdbc:postgresql:` …). A `DataSource` does not have to expose its
URL. Connection pools wrap it, and a proxy or a mock has none. The metadata call always works on a
real connection.

**Order in a repository.** `AbstractMappingRepository.getDialect()` is resolved on first use and then
kept:

1. `setDialect(Dialect)` or `setDialect(String)`, if called;
2. the property `dbutil.dialect` from Spring's `Environment`, if present and not blank;
3. `Dialects.detect(…)` on the `DataSource` behind the repository's `NamedParameterJdbcTemplate`;
4. MySQL, if there is no `DataSource`, for example when a test mocks the template.

The property is read through an `@Autowired(required = false) setEnvironment(Environment)`.

- **Rejected: `@Value("${dbutil.dialect:}")`.** In a plain Spring context without a
  placeholder configurer, it injects the literal text `${dbutil.dialect:}`.
- **Rejected: a Spring Boot `@ConfigurationProperties` class.** The library must not depend on Spring
  Boot (see the `platform-compatibility` requirement from 0.3.0).

**Why the property wins over detection.** Detection can be wrong for a database that speaks one
dialect but reports another name, such as a proxy, CockroachDB (`PostgreSQL`-compatible) or a
MySQL-compatible cloud service. The property is the way to overrule it without touching code.

**Why the default stays MySQL.** Every existing repository produces MySQL SQL today. A repository
whose `DataSource` reports something unknown must keep doing that.

New on `AbstractMappingRepository`:

```java
public Dialect getDialect();
public void setDialect(Dialect d);
public void setDialect(String name);
public StatementBuilder getStatementBuilder();      // new SqlStatementBuilder(getDialect())
protected Select createSelect();                     // getStatementBuilder().createSelect()
```

An application repository then changes

```java
Select s = new MysqlStatementBuilder().createSelect();
```

to

```java
Select s = createSelect();
```

and does not care which database it runs on.

### D6. The repository's own CRUD SQL

`AbstractRepository` builds five statements as strings:

```java
"SELECT * FROM `" + table + "` WHERE `" + id + "` = :id"
```

These become `"SELECT * FROM " + q(table) + " WHERE " + q(id) + " = :id"` with `q = getDialect()::quote`.
The spacing stays exactly as it is now, including the asymmetry between `` `id` = :id `` (find) and
`` `id`=:id `` (update, delete). MySQL output is byte-identical, and a test pins all five strings.

The statements are cached in fields on first use, as today. Because the dialect is also fixed on
first use, the cache cannot hold SQL for the wrong dialect. `setDialect` clears the five cached
statements, so a test that switches dialects on one repository gets fresh SQL.

### D7. Bug fixes in the builder

Each of these produces a wrong query or crashes today, so fixing them changes no query that works.

1. **`Condition.condition(op, t1, "a", cmp, t2, "b")`** (`MysqlCondition`, line ~106). It calls
   `table2.value(field2)`, which binds the *string* `"b"`:

   ```
   now:   `hund_1`.`owner_id` = :value_3         params {value_3="id"}
   fixed: `hund_1`.`owner_id` = `person_1`.`id`
   ```

   The method of the same shape on `Select` (`MysqlSelect.condition`) already does the right thing.
   The fix makes the two agree.
2. **`Insert.addField(t1, "a", t2, "b")`** (`MysqlInsert`). Same mistake, `tr2.value(field2)`. Fixed
   in the same way.
3. **`Insert` cannot run**, for two reasons:
   - `getParams()` returns only the condition's parameters, never the inserted values.
   - The column list is written with `tr.field(field)`, which renders `` `hund_1`.`name` ``. An
     `INSERT INTO t (…)` column list takes plain column names, and `hund_1` is never declared.

   ```
   now:   INSERT INTO `hund` (`hund_1`.`name`) VALUES (:value_1)        params {}
   fixed: INSERT INTO `hund` (`name`) VALUES (:value_1)                 params {value_1="Rex"}
   ```

   Separately, `Insert` accepts `condition(…)` and appends the condition's SQL after `VALUES (…)`
   with no keyword. That is not valid SQL in either dialect. It is left as it is, because removing
   API methods is out of scope here, and the method is documented as unsupported.
4. **`SubSelect.addSelect(Object value, String alias)`** (`MysqlTableReferenceSubSelect`) calls itself
   until `StackOverflowError`. It should forward to the inner `select.addSelect(value, alias)`, like
   its neighbours do.
5. **`FormatUtil` shares one `SimpleDateFormat` between all threads.** `SimpleDateFormat` keeps
   intermediate state in the instance, so two threads formatting at the same moment can produce a mix
   of both dates. It becomes a `ThreadLocal<SimpleDateFormat>` with the same pattern.
   - **Rejected: `DateTimeFormatter`.** It is thread-safe, but it differs from `SimpleDateFormat` for
     dates before the Gregorian calendar switch in 1582. It would also need care with
     `java.sql.Date.toInstant()`, which throws. A `ThreadLocal` gives the identical output by
     construction.

Found while writing the docs, but **not** fixed here, because they are not about dialects and fixing
them changes working behaviour:

- Enums are written with `name()` but read back by comparing with `toString()`.
- A failed `update` reports the error code `SQL.REPO.DELETE_FAILED`.
- `findOne` throws `jakarta.persistence.NonUniqueResultException`.

### D8. Removals

- **`dbutil-schema-check`.** The module is removed from the root `pom.xml` `<modules>` and its
  directory is deleted.
  - `SchemaCheckService` runs every ten minutes, but it can never produce a real result. Its
    `show columns from :tableName` passes a table name as a bound parameter, which no database
    accepts. The exception is caught and printed, so the logged hash is always the MD5 of an empty
    list (`FA9497F5…`, confirmed by running it against MariaDB 11 while writing the docs). Both row
    mappers return `null` anyway. It is also MySQL-only (`SELECT DATABASE()`, `SHOW COLUMNS`).
  - **Rejected: fixing it with a PostgreSQL variant.** There would be two queries to maintain for a
    feature nobody uses, whose output (one hash in a log line) nobody reads.
- **`DbTemplateHolder` and `DbTemplate`.** These are a per-thread `NamedParameterJdbcTemplate` cache.
  - `AbstractMappingRepository.getTemplate()` used to read them, but that code is inside a `/** … **/`
    comment. Nothing else in the library reads them, so `init()` and `clear()` have no effect.
  - Both classes and the commented-out block are deleted.
  - **Rejected: keeping them as deprecated no-ops.** That would keep an API that suggests per-thread
    template handling which does not exist. A caller gets a compile error pointing at a call that can
    simply be deleted.

### D9. Testing

- **SQL-string tests** (`AndOrTest`, `UnionTest`, `AggregateTest`, `AggregateFieldTest`,
  `SelectValueTest`, `TableFromObjectTest`, `IdentifierTest`, `ValuesAreBoundTest`, `InTest`).
  - The existing assertions stay unchanged, as the MySQL case. They keep using
    `new MysqlStatementBuilder()`, which also proves the deprecated class still works.
  - Each test gets a PostgreSQL twin with its own expected strings. The twins are written as separate
    test methods, not by rewriting the MySQL strings, so a MySQL expectation can never be edited "to
    make PostgreSQL pass".
- **A golden test for MySQL** builds one statement that uses every feature (joins, subselect, union,
  every aggregate, `IN`, `NULL`, order, group, limit) and compares it with the current output. The
  expected output is recorded **before** the refactoring, from the 0.4.x code. The same approach was
  used for the schema-check JSON in 0.4.0.
- **Repository CRUD strings.** A test pins all five statements per dialect.
- **Dialect resolution.** Tests for each step of D5:
  - an explicit setting beats the property, and the property beats detection;
  - detection works with a mocked `DatabaseMetaData` for each product name in the table;
  - a failed connection falls back to MySQL and is not cached;
  - an unknown name in `forDialect` throws.
- **Against a real PostgreSQL.** `FieldTypeRoundTripTest`, `LifecycleTest`, `InTest` and a new boolean
  and date condition test run against PostgreSQL when the system property `dbutil.it.postgres.url` is
  set. Otherwise they are skipped with JUnit `Assumptions`. This is the same convention as the
  existing `MariaDbBlobTest` (`dbutil.it.mariadb.url`).
  - **Rejected: Testcontainers.** It would add a dependency and require Docker in every build. It
    would also bring a second way of reaching a test database into a project that already has one.
    The tasks give a one-line `docker run` for local use.
  - The round-trip tests create their tables with `CREATE TABLE` statements written for H2. They get a
    small per-database DDL switch for column types that differ (`BLOB` → `BYTEA`, `DATETIME` →
    `TIMESTAMP`, `BIT`/`TINYINT` → `BOOLEAN`).

## Risks

- **A MySQL output change slips through the refactoring.** This is the main risk, because application
  tests may assert on exact SQL text, for example `` sql.contains("`hund_1`.`owner_id` IN (") ``. The
  golden test and the unchanged existing assertions catch it before release. The golden output is
  recorded first.
- **Detection opens a connection on a repository's first query.** It happens once per repository, so an
  application with many repositories makes that many metadata calls, spread over its first requests.
  If that ever matters, setting `dbutil.dialect` skips detection entirely.
- **Upper-case names on PostgreSQL** (D3) fail with "relation does not exist", which is clear but late.
  This is documented. No check at startup, because dbutils does not know the schema.
