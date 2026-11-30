# Schema check (`dbutil-schema-check`)

`dbutil-schema-check` contains one Spring bean, `de.disk0.dbutil.schemacheck.SchemaCheckService`.
Its idea: every ten minutes, read the structure of the current MySQL/MariaDB database (tables, their
columns and keys), serialise it to JSON and log an MD5 hash of that JSON:

```
INFO de.disk0.dbutil.schemacheck.SchemaCheckService :  ---> DB state: FA9497F5ACCCAFCC3E6019657BDC5EB1
```

A *schema fingerprint* like this lets you compare environments at a glance: if staging and
production log different hashes, their schemas differ. **Read [Current limitations](#current-limitations)
before relying on it - in its current form the hash does not reflect the schema.**

## Adding it

```xml
<dependency>
    <groupId>de.disk0.dbutil</groupId>
    <artifactId>dbutil-schema-check</artifactId>
    <version>0.4.1</version>
</dependency>
```

The module depends on `spring-context`, `spring-jdbc` and Jackson 3
(`tools.jackson.core:jackson-databind`). It does not depend on `dbutil-api` or `dbutil-impl`; you
can use it on its own.

## Enabling it

`SchemaCheckService` is annotated `@Service` and its `checkSchema()` method
`@Scheduled(fixedDelay = 600000)` (every 10 minutes, measured from the end of the previous run). It
needs a `DataSource` bean, which it gets through `@Autowired`. Two things must be true for it to run:

1. the bean is registered - either component-scan its package or import it;
2. scheduling is enabled with `@EnableScheduling`.

```java
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Import;
import org.springframework.scheduling.annotation.EnableScheduling;

import de.disk0.dbutil.schemacheck.SchemaCheckService;

@Configuration
@EnableScheduling
@Import(SchemaCheckService.class)
public class SchemaCheckConfig {
}
```

You can also call it on demand, e.g. at startup:

```java
@Bean
ApplicationRunner logSchemaHash(SchemaCheckService schemaCheck) {
    return args -> schemaCheck.checkSchema();
}
```

It only works against MySQL or MariaDB: it uses `SELECT DATABASE()`, `information_schema.TABLES` and
`SHOW COLUMNS`.

## Jackson 3

Since 0.4.0 the module serialises with Jackson 3 (`tools.jackson.databind.json.JsonMapper`) instead
of Jackson 2 (`com.fasterxml.jackson.databind.ObjectMapper`). What this means for you:

- **Dependencies.** The module no longer brings `com.fasterxml.jackson.core:jackson-databind`. If
  your application used Jackson 2 only because dbutils pulled it in, declare it yourself. Jackson 2
  and 3 live in different packages and can be on the classpath together.
- **Versions.** Spring Boot 4 manages Jackson 3 itself. Spring Boot 3.5 does not, which is why the
  dbutils build imports `tools.jackson:jackson-bom` (3.1.7) next to the Boot BOM. On Boot 3.5,
  Maven takes the Jackson 3 version from dbutils' POM unless you import a Jackson 3 BOM yourself.
- **The hash is unchanged.** Jackson 3 sorts properties alphabetically by default, Jackson 2 kept
  declaration order. The service turns sorting off, and a test (`SchemaCheckServiceTest`) compares
  the output byte for byte with a JSON file recorded under Jackson 2, so 0.3.x and 0.4.x log the same
  hash for the same input.

For reference, this is the JSON shape the hash is computed from (pretty-printed, as hashed):

```json
[ {
  "name" : "account",
  "columns" : [ {
    "field" : "id",
    "type" : "varchar(64)",
    "nullable" : "NO",
    "key" : "PRI",
    "defaultValue" : null
  } ],
  "keys" : [ {
    "unique" : true,
    "seqInIndex" : 1,
    "table" : "account",
    "keyname" : "PRIMARY",
    "column" : "id"
  } ]
} ]
```

## Current limitations

Verified against MariaDB 11 with MariaDB Connector/J 3.5 while writing this page:

1. **The column query fails.** For each table the service runs `show columns from :tableName` with
   the table name as a bind parameter. Identifiers can't be bound (see
   [SQL identifiers](identifiers.md)); the driver sends `show columns from 'account'`, and the server
   rejects it with a syntax error. The exception is caught and printed to standard error
   (`BadSqlGrammarException ... bad SQL grammar [show columns from ?]`), and the hash is computed
   over the tables collected so far - which is none.
2. **So the logged hash is constant.** It is the MD5 of the empty list `[ ]`,
   `FA9497F5ACCCAFCC3E6019657BDC5EB1`, whatever the schema. Adding a table did not change it.
3. **Even if the query worked, the details would be missing.** The row mappers for columns and keys
   return `null`, so the JSON would contain each table's name and the *number* of its columns, but no
   column names or types. Keys are read with the same `SHOW COLUMNS` query as columns, not from the
   index list.

Until this is fixed, treat the module as a placeholder: the logged value tells you that the check
ran, not what your schema looks like. If you need a schema fingerprint today, compute it from
`information_schema.COLUMNS` yourself, or rely on your migration tool's history table
(`flyway_schema_history`, `DATABASECHANGELOG`).
