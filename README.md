# dbutils

dbutils is a small object-relational mapper and SQL query builder for Java. It reads standard
`jakarta.persistence` annotations (`@Table`, `@Column`) from plain classes, maps rows to objects with
reflection, and runs SQL through Spring's `NamedParameterJdbcTemplate`. There is no bytecode
enhancement, no annotation processor and no runtime proxy magic: an entity is a POJO, a repository
is a class you extend, and every query is SQL you can see.

> this is an attempt at an object-relational mapper and query builder that uses JPA annotations
> without the need of any compile time shenanigans and with mostly reasonable defaults.
>
> i started this mostly out of laziness. i didn't want the complexity of full blown JPA criteria,
> and i also wanted less runtime magic than what spring data repositories do. for me, this library
> is a good balance between simplicity and minimizing boilerplate code.

## What you get

- **Entity mapping** - annotate fields with `@Column`, extend `BaseGuidEntityV2`, done. Strings,
  numbers, `BigDecimal`/`BigInteger`, booleans, enums, dates and `byte[]` BLOBs are mapped.
- **Repositories** - extend `AbstractGuidRepositoryV2<YourEntity>` and get `get`, `save`, `delete`,
  `find`, `findOne` and `update`, with `beforeSave`/`afterSave`/`beforeDelete`/`afterDelete` hooks.
- **A query builder** (`MysqlStatementBuilder`) for `SELECT` statements with joins, nested
  `AND`/`OR` groups, aggregates, `GROUP BY`, `ORDER BY`, `LIMIT`, unions and sub-selects. Every value
  is bound as a named parameter; identifiers are validated.
- **Logging without personal data** - SQL, timings and parameter *names* are logged; parameter
  *values* only on an opt-in TRACE logger.
- **Metrics** - each `find` is a Micrometer observation (`dbutil.sql.find`).

## Modules

| Artifact | What it contains | Depends on |
|---|---|---|
| `dbutil-api` | Interfaces and base classes: `BaseGuidEntityV2`, the query-builder interfaces (`Select`, `TableReference`, `Condition`, ...), `IdGenerator` implementations, `SqlException`. Use it in modules that only declare entities. | `jakarta.persistence-api` |
| `dbutil-impl` | Repositories (`AbstractGuidRepositoryV2`, `SimpleQuery`), the MySQL/MariaDB query builder (`MysqlStatementBuilder`), mapping, logging, metrics. | `dbutil-api`, `spring-jdbc`, `micrometer-observation` |
| `dbutil-schema-check` | `SchemaCheckService`, a scheduled bean that logs a hash of the MySQL/MariaDB schema. Uses Jackson 3 (`tools.jackson`). See the [limitations](docs/schema-check.md#current-limitations) before relying on it. | `spring-context`, `spring-jdbc`, `tools.jackson.core:jackson-databind` |
| `dbutils-examples` | An example entity and repository. Not meant as a dependency. | `dbutil-impl` |

All artifacts share the groupId `de.disk0.dbutil`.

## Compatibility

| dbutils | Java | Spring | Persistence API |
|---|---|---|---|
| 0.4.x (latest release **0.4.1**; `master` is `0.4.2-SNAPSHOT`) | 25+ | Spring Boot 3.5 and 4.0 (Spring Framework 6.2 / 7) | `jakarta.persistence` |
| 0.3.x | 25+ | Spring Boot 3.5 and 4.0 | `jakarta.persistence` |
| 0.2.x | 8 - 17 | Spring Boot 2.x | `javax.persistence` |

Spring Boot itself is *not* required; plain Spring (or no container at all) works too.

## Installation

Releases are published to a Maven repository hosted on GitHub, not to Maven Central. Add the
repository and the dependency to your `pom.xml`:

```xml
<repositories>
    <repository>
        <id>rmalchow-releases</id>
        <url>https://raw.githubusercontent.com/rmalchow/maven/master/</url>
    </repository>
</repositories>

<dependencies>
    <dependency>
        <groupId>de.disk0.dbutil</groupId>
        <artifactId>dbutil-impl</artifactId>
        <version>0.4.1</version>
    </dependency>
    <!-- plus a JDBC driver and something that provides a DataSource, e.g. -->
    <dependency>
        <groupId>org.springframework.boot</groupId>
        <artifactId>spring-boot-starter-jdbc</artifactId>
    </dependency>
    <dependency>
        <groupId>org.mariadb.jdbc</groupId>
        <artifactId>mariadb-java-client</artifactId>
    </dependency>
</dependencies>
```

`jakarta.persistence-api` comes with dbutils, so you don't declare it yourself. Modules that only
declare entities can depend on `dbutil-api` instead of `dbutil-impl`. Details, Gradle syntax and
building a snapshot yourself: [docs/getting-started.md](docs/getting-started.md).

## Quick start

A table, an entity, a repository:

```sql
CREATE TABLE book (
    id        VARCHAR(36) PRIMARY KEY,
    title     VARCHAR(200),
    author_id VARCHAR(36),
    price     DECIMAL(10,2)
);
```

```java
import java.math.BigDecimal;

import de.disk0.dbutil.api.entities.BaseGuidEntityV2;
import jakarta.persistence.Column;
import jakarta.persistence.Table;

@Table(name = "book")
public class Book extends BaseGuidEntityV2 {   // brings the "id" column

    @Column                       // column name = field name: "title"
    private String title;

    @Column(name = "author_id")   // column name differs from the field name
    private String authorId;

    @Column
    private BigDecimal price;

    // getters and setters as you like; dbutils reads and writes the fields directly
}
```

```java
import java.util.List;

import org.springframework.stereotype.Repository;

import de.disk0.dbutil.api.Comparator;
import de.disk0.dbutil.api.Operator;
import de.disk0.dbutil.api.Select;
import de.disk0.dbutil.api.TableReference;
import de.disk0.dbutil.api.exceptions.SqlException;
import de.disk0.dbutil.impl.AbstractGuidRepositoryV2;
import de.disk0.dbutil.impl.mysql.MysqlStatementBuilder;

@Repository
public class BookRepository extends AbstractGuidRepositoryV2<Book> {

    public List<Book> findByAuthor(String authorId) throws SqlException {
        Select s = new MysqlStatementBuilder().createSelect();
        TableReference book = s.fromTable(Book.class);
        s.condition(Operator.AND, book.field("author_id"), Comparator.EQ, book.value(authorId));
        s.order(book.field("title"), true);
        // SELECT * FROM `book` `book_1` WHERE `book_1`.`author_id` = :value_1 ORDER BY `book_1`.`title` ASC
        return find(s);
    }
}
```

Using it:

```java
Book b = new Book();
b.setTitle("The Dispossessed");
b.setAuthorId(authorId);
b.setPrice(new BigDecimal("12.50"));

Book saved = bookRepository.save(b);        // INSERT, id generated (a random UUID by default)
saved.setTitle("The Dispossessed (2nd ed.)");
bookRepository.save(saved);                 // id is set -> UPDATE

Book again = bookRepository.get(saved.getId());
List<Book> all = bookRepository.findByAuthor(authorId);
bookRepository.delete(saved.getId());
```

In a Spring Boot application with `spring-boot-starter-jdbc` that is all the wiring needed. Without
Boot, see [getting started](docs/getting-started.md#wiring).

## Documentation

| Page | Contents |
|---|---|
| [Getting started](docs/getting-started.md) | Installation, wiring with Spring Boot / plain Spring / no Spring, a first round trip |
| [Entities](docs/entities.md) | `@Table`, `@Column`, the `id` column, supported field types, enums, dates, BLOBs, projections |
| [Repositories](docs/repositories.md) | `save`/`get`/`delete` semantics, hooks, `find`/`findOne`/`update` with SQL and `SimpleQuery`, ID generators, exceptions |
| [Query builder](docs/query-builder.md) | `Select`, conditions and grouping, joins, aggregates, ordering and paging, unions, sub-selects |
| [SQL identifiers](docs/identifiers.md) | Which table, column and alias names are accepted (and why others are rejected) |
| [Logging and metrics](docs/logging-and-metrics.md) | What is logged at which level, how to see parameter values, Micrometer observations |
| [Schema check](docs/schema-check.md) | The `dbutil-schema-check` module, Jackson 3, and its current limitations |
| [Limitations and FAQ](docs/limitations.md) | Known rough edges and frequently asked questions |
| [Migration and building](docs/migration.md) | Upgrading from 0.2.x / 0.3.x, building and testing from source |

## Thanks

Big thanks to everyone who has contributed to this, especially @mdjimy.
