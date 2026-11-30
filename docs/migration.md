# Migration and building from source

## Upgrading from 0.4.0 to 0.4.1

- The query builder rejects table names, column names and aliases that are not plain identifiers
  (`[A-Za-z_][A-Za-z0-9_]*`) with an `IllegalArgumentException`. Code that only uses ordinary names
  is unaffected. If a test or a request starts failing with `not a plain SQL identifier (...)`, look
  for a value passed to `field(...)` instead of `value(...)`, or a schema- or table-qualified name
  (`"shop.book"`, `"book.title"`). Details: [SQL identifiers](identifiers.md).

## Upgrading from 0.3.x to 0.4.x

- `dbutil-schema-check` uses Jackson 3 (`tools.jackson.core:jackson-databind`) instead of Jackson 2.
  It no longer brings `com.fasterxml.jackson.core:jackson-databind`; if your application used
  Jackson 2 only through dbutils, declare it yourself.
- The JSON the schema hash is computed from is unchanged, so the logged `DB state` hash stays the
  same.
- `dbutil-api` and `dbutil-impl` never used Jackson; nothing changes there.

## Upgrading from 0.2.x to 0.3.x

- Java 25 or later is required.
- `BaseEntityV1`, `BaseGuidEntityV1` and `AbstractGuidRepository` (the `javax.persistence` ones) are
  removed. Use `BaseGuidEntityV2` and `AbstractGuidRepositoryV2`.
- `javax.persistence` is no longer supported, only `jakarta.persistence`. `jakarta.persistence-api`
  now comes with dbutils as a regular dependency.
- The `dbutil.micrometer.enabled` property is gone; metrics go through the Micrometer Observation API
  and are on whenever an `ObservationRegistry` bean exists (see
  [metrics](logging-and-metrics.md#metrics)). If you had the property unset and don't want metrics,
  add the `ObservationPredicate` shown there.
- `ReaderConfig` is removed.
- The log format changed: the old two-line `VERY SLOW` output is now one line with timing, rows,
  entity and parameter names, and parameter values are no longer logged unless you enable the
  `de.disk0.dbutil.sql.params` logger. Check alerts or log searches that match the old text.
- Repositories may now sit deeper in a class hierarchy
  (`BookRepository extends AuditedRepository<Book>`), and Spring proxies of repositories work.
- `byte[]` fields mapped to BLOB columns no longer depend on MariaDB driver classes.

If you are on Java 8 - 17, Spring Boot 2.x or `javax.persistence`, stay on 0.2.x.

## Building from source

Requirements: JDK 25 and Maven.

```sh
mvn verify                                  # build and test against Spring Boot 3.5 (the default)
mvn -Dspringboot.version=<4.0.x> verify     # the same against Spring Boot 4
mvn install                                 # put 0.4.2-SNAPSHOT into ~/.m2 for use in other projects
```

The root POM imports the Spring Boot BOM (`spring-boot-dependencies`) through the property
`springboot.version`, so one property switches every Spring, Micrometer and test-library version.

Most tests use an in-memory H2 database. One test, `MariaDbBlobTest`, needs a real MariaDB because
H2 does not return `java.sql.Blob` the way MariaDB does. It is skipped unless you pass a JDBC URL in
the system property `dbutil.it.mariadb.url`:

```sh
docker run -d --rm --name dbutil-mariadb -p 33306:3306 \
  -e MARIADB_ROOT_PASSWORD=test -e MARIADB_DATABASE=dbutil mariadb:11
mvn -pl dbutil-impl -am test -Dtest=MariaDbBlobTest -Dsurefire.failIfNoSpecifiedTests=false \
  -Ddbutil.it.mariadb.url='jdbc:mariadb://localhost:33306/dbutil?user=root&password=test'
```

To run it with another driver version (say the old 2.6.2), add `-Dmariadb.test.version=2.6.2`.

### Module layout

```
dbutil-api/            entity base classes, query-builder interfaces, id generators, exceptions
dbutil-impl/           repositories, MySQL query builder, mapping, logging, metrics (+ most tests)
dbutil-schema-check/   SchemaCheckService (Jackson 3)
dbutils-examples/      ExampleEntity and ExampleRepository
openspec/              design notes and specs for changes (e.g. the JDK 25 / Boot 4 move)
```

### Releases

Releases are made with `release.sh`, which sets the release version, deploys the artifacts into a
clone of the `rmalchow/maven` repository, tags the commit and moves `master` to the next
`-SNAPSHOT` version.
