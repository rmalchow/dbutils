## ADDED Requirements

### Requirement: Repository dialect resolution
A repository SHALL resolve its dialect on first use, in this order: a dialect set with `setDialect`; the Spring `Environment` property `dbutil.dialect` when present and not blank; detection on the `DataSource` of its `NamedParameterJdbcTemplate`; MySQL when no `DataSource` is available. The resolved dialect SHALL be kept for the repository's lifetime unless `setDialect` is called again.

#### Scenario: Property overrides detection
- **WHEN** `dbutil.dialect=postgresql` is set and the data source reports `MySQL`
- **THEN** the repository's dialect is PostgreSQL

#### Scenario: Explicit setting overrides property
- **WHEN** `setDialect("mysql")` is called and `dbutil.dialect=postgresql` is set
- **THEN** the repository's dialect is MySQL

#### Scenario: No configuration
- **WHEN** neither a setting nor the property is present and the data source reports `PostgreSQL`
- **THEN** the repository's dialect is PostgreSQL

#### Scenario: Plain Spring context
- **WHEN** the repository runs in a Spring context without Spring Boot and without a property placeholder configurer
- **THEN** resolution succeeds without error

### Requirement: Repository builders
A repository SHALL expose `getStatementBuilder()` and a protected `createSelect()` that use the repository's dialect.

#### Scenario: Portable query
- **WHEN** a repository method builds its query with `createSelect()`
- **THEN** the SQL uses the repository's dialect

### Requirement: Generated CRUD statements follow the dialect
The find-one, find-all, insert, update and delete statements a repository generates SHALL quote table and column names with the repository's dialect. With the MySQL dialect they SHALL be identical to release 0.4.1. Changing the dialect with `setDialect` SHALL discard previously generated statements.

#### Scenario: Find one on PostgreSQL
- **WHEN** a PostgreSQL repository for table `reg_thing` with id column `id` generates its find-one statement
- **THEN** the statement is `SELECT * FROM "reg_thing" WHERE "id" = :id`

#### Scenario: Save and reload on PostgreSQL
- **WHEN** an entity is saved, reloaded, updated and deleted through a repository against PostgreSQL
- **THEN** every step succeeds and the reloaded values equal the saved ones
