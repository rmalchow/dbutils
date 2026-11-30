# Getting started

This page takes you from an empty project to saving and loading a first entity. The examples use a
small bookshop schema (`author`, `book`) that the other pages reuse.

## 1. Add the dependency

dbutils releases are published to a Maven repository that lives in a GitHub repository
(`rmalchow/maven`), not to Maven Central. You need to tell your build about it.

### Maven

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
</dependencies>
```

### Gradle (Kotlin DSL)

```kotlin
repositories {
    mavenCentral()
    maven("https://raw.githubusercontent.com/rmalchow/maven/master/")
}

dependencies {
    implementation("de.disk0.dbutil:dbutil-impl:0.4.1")
}
```

### Which artifact?

| You want to... | Depend on |
|---|---|
| declare entity classes only (for example in a shared "model" module) | `de.disk0.dbutil:dbutil-api` |
| write repositories and queries | `de.disk0.dbutil:dbutil-impl` (pulls in `dbutil-api`) |
| log a schema fingerprint | `de.disk0.dbutil:dbutil-schema-check` - read [its page](schema-check.md) first |

`dbutil-impl` brings `jakarta.persistence-api` (for the annotations), `spring-jdbc` and
`micrometer-observation`. It does **not** bring a JDBC driver or a connection pool; add those
yourself, for example `org.mariadb.jdbc:mariadb-java-client` and, in a Spring Boot application,
`org.springframework.boot:spring-boot-starter-jdbc` (which also brings the HikariCP pool).

### Snapshot versions

The `master` branch is at `0.4.2-SNAPSHOT`. Snapshots are not published; to use one, build and
install it into your local Maven repository:

```sh
git clone https://github.com/rmalchow/dbutils.git
cd dbutils
mvn install            # needs JDK 25
```

and then depend on version `0.4.2-SNAPSHOT`.

## 2. Create the tables

dbutils does not create or migrate tables. Use whatever you already use (Flyway, Liquibase, plain
SQL scripts). For the examples:

```sql
CREATE TABLE author (
    id   VARCHAR(36) PRIMARY KEY,
    name VARCHAR(100)
);

CREATE TABLE book (
    id        VARCHAR(36) PRIMARY KEY,
    title     VARCHAR(200),
    author_id VARCHAR(36),
    price     DECIMAL(10,2),
    genre     VARCHAR(20),
    published TIMESTAMP,
    created   TIMESTAMP,
    updated   TIMESTAMP
);
```

The primary key column must be called `id` and hold a string; see [Entities](entities.md#the-id-column).

## 3. Declare entities

An *entity* is a plain Java class that represents one row of a table. You tell dbutils which table
with `@Table` and which fields are columns with `@Column`; both come from `jakarta.persistence`.

```java
package com.example.shop;

import de.disk0.dbutil.api.entities.BaseGuidEntityV2;
import jakarta.persistence.Column;
import jakarta.persistence.Table;

@Table(name = "author")
public class Author extends BaseGuidEntityV2 {

    @Column
    private String name;

    public String getName() { return name; }
    public void setName(String name) { this.name = name; }
}
```

```java
package com.example.shop;

import java.math.BigDecimal;
import java.util.Date;

import de.disk0.dbutil.api.entities.BaseGuidEntityV2;
import jakarta.persistence.Column;
import jakarta.persistence.Table;

@Table(name = "book")
public class Book extends BaseGuidEntityV2 {

    public enum Genre { FICTION, POETRY, REFERENCE }

    @Column private String title;
    @Column(name = "author_id") private String authorId;
    @Column private BigDecimal price;
    @Column private Genre genre;          // stored as the enum's name: 'FICTION'
    @Column private Date published;
    @Column(updatable = false) private Date created;   // written on INSERT only
    @Column private Date updated;

    private String notMapped;             // no @Column: ignored by dbutils

    // getters and setters omitted
}
```

`BaseGuidEntityV2` contributes the `id` field (a `String`, column `id`) with `getId()`/`setId()`.
Everything about mapping is on the [Entities](entities.md) page.

## 4. Declare repositories

A *repository* is the class that loads and stores one entity type. Extend
`AbstractGuidRepositoryV2` with your entity as the type argument; the entity type is read from that
type argument, so there is nothing else to configure.

```java
package com.example.shop;

import org.springframework.stereotype.Repository;

import de.disk0.dbutil.impl.AbstractGuidRepositoryV2;

@Repository
public class AuthorRepository extends AbstractGuidRepositoryV2<Author> {
}
```

The class must bind the type argument to a concrete class. A raw `extends AbstractGuidRepositoryV2`
fails with `IllegalStateException: cannot resolve entity type of ...` on first use. Intermediate
generic base classes are fine (`class AuthorRepository extends AuditedRepository<Author>` where
`AuditedRepository<T extends BaseGuidEntityV2> extends AbstractGuidRepositoryV2<T>`).

## Wiring

A repository needs a Spring `NamedParameterJdbcTemplate` - Spring's JDBC helper that understands
`:name` placeholders. The repository receives it through an `@Autowired` field, or you hand it a
`DataSource` with `setDataSource(...)`, which builds the template for you.

### With Spring Boot

Add `spring-boot-starter-jdbc` and a driver, configure `spring.datasource.*` as usual, and annotate
your repositories with `@Repository` (or `@Component`). Spring Boot auto-configures a
`NamedParameterJdbcTemplate` bean and injects it. If an `ObservationRegistry` bean exists (it does
with Actuator), it is injected as well and queries are recorded as metrics
([details](logging-and-metrics.md#metrics)).

```properties
spring.datasource.url=jdbc:mariadb://localhost:3306/shop
spring.datasource.username=shop
spring.datasource.password=secret
```

### With plain Spring (no Boot)

Declare the template yourself:

```java
import javax.sql.DataSource;

import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.jdbc.datasource.SimpleDriverDataSource;

@Configuration
public class DbConfig {

    @Bean
    DataSource dataSource() {
        // fine for a demo; use a connection pool such as HikariCP in production
        return new SimpleDriverDataSource(new org.mariadb.jdbc.Driver(),
                "jdbc:mariadb://localhost:3306/shop", "shop", "secret");
    }

    @Bean
    NamedParameterJdbcTemplate namedParameterJdbcTemplate(DataSource dataSource) {
        return new NamedParameterJdbcTemplate(dataSource);
    }

    @Bean
    AuthorRepository authorRepository() {
        return new AuthorRepository();   // template is @Autowired into it
    }
}
```

### Without Spring at all

Create the repository with `new` and give it a `DataSource`. This is also how the library's own
tests work, against an in-memory H2 database:

```java
import javax.sql.DataSource;

import org.springframework.jdbc.datasource.SimpleDriverDataSource;

DataSource ds = new SimpleDriverDataSource(new org.h2.Driver(), "jdbc:h2:mem:shop;MODE=MySQL;DB_CLOSE_DELAY=-1");

AuthorRepository authors = new AuthorRepository();
authors.setDataSource(ds);
// optional, for metrics:
// authors.setObservationRegistry(observationRegistry);
```

`SimpleDriverDataSource` opens a new connection per statement; use a real pool in production.

## 5. A first round trip

```java
Author a = new Author();
a.setName("Ursula K. Le Guin");
a = authors.save(a);                  // INSERT; a.getId() is now a random UUID

Book b = new Book();
b.setTitle("The Dispossessed");
b.setAuthorId(a.getId());
b.setPrice(new BigDecimal("12.50"));
b.setGenre(Book.Genre.FICTION);
Book saved = books.save(b);           // returns a freshly loaded copy, not b itself

saved.setTitle("The Dispossessed (2nd ed.)");
books.save(saved);                    // id is set -> UPDATE

Book loaded = books.get(saved.getId());
int deleted = books.delete(saved.getId());   // 1, or 0 if there was no such row
```

All repository methods throw the checked `de.disk0.dbutil.api.exceptions.SqlException` when the
database call fails.

## Where next

- Writing queries by hand: [Repositories](repositories.md#finding-rows-with-your-own-sql)
- Building them in code: [Query builder](query-builder.md)
- Field types and mapping rules: [Entities](entities.md)
