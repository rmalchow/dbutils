# Logging and metrics

## Logging

dbutils logs through `commons-logging`, the facade Spring itself uses (`spring-jcl`), so its output
ends up wherever the rest of your Spring logs go (Logback in a default Spring Boot application,
`java.util.logging` otherwise).

### The rule: names yes, values no

On the normal loggers (`de.disk0.dbutil.impl.*`) dbutils logs the SQL, the duration, the row count,
the entity class and the **names** of the parameters. It never logs parameter **values** or values
read from the database there. Parameter values are personal data more often than not (emails,
names, ids), and log files tend to travel further than the database.

### What is logged when

| Situation | Level | Example |
|---|---|---|
| a `find` takes more than 1000 ms | WARN | `VERY SLOW: 1834ms, 12 rows, Book: SELECT ... params=[author, value_1]` |
| a `find` takes more than 500 ms | INFO | `SLOW: 712ms, 12 rows, Book: SELECT ... params=[author, value_1]` |
| a statement fails (`find`, `findOne`, `get`, `save`, `update`, `delete`) | WARN | `query failed: SELECT nope FROM book WHERE title = :t params=[t]`, `saving failed: INSERT INTO ...`, with the exception where available |
| a mapped column is missing from the result set ([projection](entities.md#partial-selects-projections)) | WARN | `column: price in object (Book), but not in result set`, followed by one line per column that *is* in the result set |
| the id generator is created (first `save` of a repository) | INFO | `instantiating GUID generator ... result: ...IdGeneratorGuid@...` |
| every `find`, `update`, `delete`, `save`, column mapping | DEBUG | SQL and parameter / column names only |

Parameter names are printed sorted: `params=[email, unitId]`. The slow-query thresholds are fixed.

The missing-column warning is written for every row mapped. If you deliberately select a subset of
columns often, either select all mapped columns or turn the repository's logger
(`de.disk0.dbutil.impl.AbstractMappingRepository`) down to ERROR.

### Seeing the values when you need them

To reproduce a slow or failing query you may need the actual values. They are logged on one
dedicated logger, `de.disk0.dbutil.sql.params`, at TRACE - one extra line per statement:

```
params Book: {author=0f3c..., value_1=FICTION}
```

In Spring Boot:

```properties
logging.level.de.disk0.dbutil.sql.params=TRACE
```

**This writes personal data to your logs.** Switch it on for a diagnosis, not permanently, and don't
ship those logs anywhere you wouldn't ship the data itself.

### Two gaps to be aware of

- **Driver messages.** When a statement fails, the driver's exception is the cause of the
  `SqlException` and is logged along with the WARN line. Some drivers put values in their messages
  (MariaDB: `Duplicate entry 'jane@example.org' for key 'email'`). dbutils passes the exception on
  unchanged; if you log it again, you log the value.
- **Hand-written SQL.** The [query builder](query-builder.md) binds every value as a parameter, so
  values never appear in its SQL text. `SimpleQuery` and `find(sql, params)` take SQL that you
  write. Use `:named` parameters for every value; a value concatenated into the SQL text appears in
  every log line that shows the SQL (and is an injection hole).

## Metrics

Every `find` - and with it `findOne`, `find(SimpleQuery)` and `find(Select)` - is wrapped in a
*Micrometer observation*. An observation is Micrometer's way of instrumenting a piece of code once
and letting the application decide what to derive from it: a timer, a trace span, both or nothing.

| Property | Value |
|---|---|
| name | `dbutil.sql.find` |
| low-cardinality key | `object` = the entity's simple class name, e.g. `object=Book` |

What you get depends on your setup:

- **Spring Boot with Actuator**: a timer `dbutil.sql.find` tagged `object` (plus the standard
  `error` tag), and a long-task timer `dbutil.sql.find.active`. With Prometheus that is, for
  instance, `dbutil_sql_find_seconds_count{object="Book",error="none"}`.
- **Tracing configured** (Micrometer Tracing): a span per query.
- **No `ObservationRegistry`**: nothing is recorded, and `find` behaves exactly the same.

`get`, `save`, `update` and `delete` are not observed.

There is no property to switch this on. The repository picks up an `ObservationRegistry` bean if
one exists (optional `@Autowired` setter). For repositories created with `new`, pass it yourself:

```java
BookRepository books = new BookRepository();
books.setDataSource(dataSource);
books.setObservationRegistry(observationRegistry);
```

To switch the observations off while keeping a registry, register an `ObservationPredicate` that
rejects the name:

```java
import io.micrometer.observation.ObservationPredicate;

@Bean
ObservationPredicate noDbutilObservations() {
    return (name, context) -> !name.startsWith("dbutil.");
}
```

A failing query still throws the same `SqlException` it would without observation; the observation
only records the error.
