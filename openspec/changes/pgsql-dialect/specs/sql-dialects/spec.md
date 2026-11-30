## ADDED Requirements

### Requirement: Statement builders render through a dialect
Every SQL text produced by a statement builder SHALL take identifier quoting, the paging clause, function spelling and value conversion from the builder's dialect. The library SHALL provide a MySQL dialect and a PostgreSQL dialect.

#### Scenario: PostgreSQL select
- **WHEN** a PostgreSQL builder renders a select from table `hund` with condition `active = true`, ascending order on `name` and `limit(20, 10)`
- **THEN** the SQL is `SELECT * FROM "hund" "hund_1" WHERE "hund_1"."active" = :value_1 ORDER BY "hund_1"."name" ASC LIMIT 10 OFFSET 20`
- **AND** the parameter `value_1` is `Boolean.TRUE`

#### Scenario: MySQL select
- **WHEN** a MySQL builder renders the same select
- **THEN** the SQL is ``SELECT * FROM `hund` `hund_1` WHERE `hund_1`.`active` = :value_1 ORDER BY `hund_1`.`name` ASC LIMIT 20,10``
- **AND** the parameter `value_1` is the integer `1`

### Requirement: MySQL output is unchanged
For every builder call sequence, the MySQL dialect SHALL produce the same SQL text and the same parameter map as release 0.4.1, except for the call sequences named in the `statement-builder` capability.

#### Scenario: Golden statement
- **WHEN** the golden statement recorded from 0.4.1 is rebuilt with `new MysqlStatementBuilder()`
- **THEN** SQL text and parameters equal the recorded ones

#### Scenario: Date value on MySQL
- **WHEN** a `java.util.Date` or `Calendar` is given as a value to a MySQL builder
- **THEN** it is bound as a string `yyyy-MM-dd HH:mm:ss.SSS` in the JVM default time zone

### Requirement: PostgreSQL value conversion
The PostgreSQL dialect SHALL bind `Boolean`, `java.util.Date` and `Calendar` values unchanged. Enum values SHALL be bound as their `name()` in both dialects.

#### Scenario: Boolean condition on PostgreSQL
- **WHEN** a PostgreSQL builder compares a `boolean` column with `true` and the query runs against PostgreSQL
- **THEN** the query succeeds and returns the matching rows

### Requirement: PostgreSQL function spelling
The PostgreSQL dialect SHALL render `RANDOM` as `random()` and `GROUP_CONCAT` of a single non-distinct argument as `string_agg(CAST(<arg> AS text), ',')`. It SHALL reject `GROUP_CONCAT` with more than one argument or a `DISTINCT` argument with an `UnsupportedOperationException` when the SQL is rendered. All other aggregates SHALL render as in the MySQL dialect.

#### Scenario: Unsupported group_concat
- **WHEN** a PostgreSQL builder renders `GROUP_CONCAT` over two fields
- **THEN** `getSql()` throws `UnsupportedOperationException`

### Requirement: Paging without a maximum
In both dialects, `limit(offset, max)` with `max < 0` SHALL produce no paging clause, and `offset < 0` SHALL produce a clause without an offset.

#### Scenario: Maximum only
- **WHEN** `limit(-1, 10)` is rendered
- **THEN** the clause is `LIMIT 10` in both dialects

### Requirement: Identifiers are quoted, never altered
Both dialects SHALL quote every table, column and alias name exactly as given, after it passes the plain-identifier check. The PostgreSQL dialect SHALL NOT change the case of a name.

#### Scenario: Mixed-case name on PostgreSQL
- **WHEN** a PostgreSQL builder selects from table `Hund`
- **THEN** the SQL contains `"Hund"`

### Requirement: Builder factory
`StatementBuilders.forDialect(String)` SHALL accept `mysql` and `mariadb` for MySQL and `postgresql`, `postgres` and `pgsql` for PostgreSQL, regardless of case, and SHALL throw `IllegalArgumentException` for any other name. `StatementBuilders.forDataSource(DataSource)` SHALL return a builder for the dialect detected from the data source.

#### Scenario: Unknown dialect name
- **WHEN** `forDialect("oracle")` is called
- **THEN** an `IllegalArgumentException` lists the accepted names

### Requirement: Dialect detection
Detection SHALL use `DatabaseMetaData.getDatabaseProductName()` and map `MySQL` and `MariaDB` to MySQL and `PostgreSQL` to PostgreSQL. Any other product name, or a failure to connect, SHALL result in MySQL. A result caused by a connection failure SHALL NOT be cached.

#### Scenario: PostgreSQL data source
- **WHEN** the data source's product name is `PostgreSQL`
- **THEN** the detected dialect is PostgreSQL

#### Scenario: H2
- **WHEN** the product name is `H2`
- **THEN** the detected dialect is MySQL

### Requirement: Deprecated MySQL builder
`de.disk0.dbutil.impl.mysql.MysqlStatementBuilder` SHALL remain available with a public no-argument constructor, SHALL implement `StatementBuilder`, SHALL use the MySQL dialect and SHALL be marked `@Deprecated`.

#### Scenario: Existing call site
- **WHEN** existing code calls `new MysqlStatementBuilder().createSelect()`
- **THEN** it compiles (with a deprecation warning) and renders MySQL SQL as in 0.4.1
