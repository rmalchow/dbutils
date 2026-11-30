# Limitations and FAQ

dbutils is deliberately small. This page collects what it does not do, the rough edges found while
writing this documentation (all reproduced against 0.4.2-SNAPSHOT), and questions that come up.

## Scope

- **One SQL dialect.** The query builder emits MySQL/MariaDB syntax: backtick quoting,
  `LIMIT offset,max`, `RAND()`, `group_concat`. The repositories' generated statements also use
  backticks. The library's tests run on H2 (which accepts this syntax) and MariaDB; MySQL uses the
  same syntax. Other databases (PostgreSQL, Oracle, SQL Server, ...) are not supported.
- **No schema management.** No DDL is generated, no tables are created or migrated.
- **No relationships.** `@OneToMany`, `@ManyToOne` and friends are ignored. Foreign keys are plain
  fields; load related objects yourself (for example in an overridden `mapRow`).
- **No caching, no dirty checking, no lazy loading.** Every call is one SQL statement (two for
  `save` and `delete(id)`, which load the row).
- **No transaction management of its own.** Spring's transactions apply, see
  [Repositories](repositories.md#transactions).

## Known issues

| Issue | Effect | Workaround |
|---|---|---|
| `Insert` from `MysqlStatementBuilder.createInsert()` | `getParams()` is always empty and columns are rendered as `` `author_1`.`name` `` without that alias being declared: `` INSERT INTO `author` (`author_1`.`id`, `author_1`.`name`) VALUES (:value_1, :value_2) ``. Not executable. | Use `save`, or `update("INSERT ...", params)`. |
| `Condition.condition(op, table1, field1, comparator, table2, field2)` on a **group** (a `Condition` returned by `condition(op)`) | `field2` is bound as a string value, not used as a column: `` `book_1`.`price` = :value_1 `` with `value_1=author_id`. The same overload on `Select` works correctly. | Use the `Field` overload: `group.condition(op, t1.field("a"), comparator, t2.field("b"))`. |
| `SubSelect.addSelect(Object value, String alias)` | Calls itself until `StackOverflowError`. | Add constant values with `sub.addSelect(table.value(x), alias)`. |
| `Comparator.IN` / `NOT_IN` with an empty collection | Renders `IN ()`, which the database rejects with a syntax error (`SqlException`). Intentional: what an empty filter means is the caller's decision. | Check for an empty collection before building the query. |
| Dates in the query builder | `value(date)` is bound as a string formatted in the JVM's default time zone. | Run the JVM in the time zone of your data, or use hand-written SQL for date comparisons. See [Query builder](query-builder.md#how-values-are-converted). |
| Enums that override `toString()` | Written with `name()`, read by comparing with `toString()`: values don't round-trip. Unknown values read as `null` silently. | Don't override `toString()` on mapped enums. |
| `update(sql, params)` failure message | Is `SQL.REPO.DELETE_FAILED`, not an "update" code. | Look at the cause. |
| `dbutil-schema-check` | Logs a constant hash; see [Schema check](schema-check.md#current-limitations). | |

## Non-string ids

Repositories with generated ids exist only for `String` ids (`AbstractGuidRepositoryV2` with
`BaseGuidEntityV2`). `BaseEntityV2<T>` and `AbstractRepository<T, S>` are generic, but
`AbstractRepository.save` is abstract: for, say, an auto-increment `Long` id you would implement
`save` yourself, using `getInsertOneStatement()`, `unmapInsert(...)` and `getTemplate()` with a
`KeyHolder`. That path is not covered by tests. In every case the primary key column must be named
`id`.

## FAQ

**Every call fails with `SQL.REPO.LIST_FAILED` / `SAVE_FAILED`, caused by a `NullPointerException`.**
The repository is not a Spring bean (created with `new`) or there is no `NamedParameterJdbcTemplate`
bean. Spring Boot creates one when `spring-boot-starter-jdbc` is on the classpath; in plain Spring,
declare it; without Spring, call `setDataSource(...)`. See
[Getting started](getting-started.md#wiring).

**`IllegalStateException: cannot resolve entity type of ...`**
The repository class doesn't bind the entity type: `extends AbstractGuidRepositoryV2` instead of
`extends AbstractGuidRepositoryV2<Book>`.

**`IllegalArgumentException: not a plain SQL identifier (column)`**
A name passed to `field(...)`, `fromTable(...)`, `join(...)` or as an alias contains something other
than letters, digits and underscores - often a value passed to `field(...)` instead of `value(...)`.
See [SQL identifiers](identifiers.md).

**`reference to Comparator is ambiguous` when compiling.**
`de.disk0.dbutil.api.Comparator` clashes with `java.util.Comparator` if you import both packages
with wildcards (`import java.util.*; import de.disk0.dbutil.api.*;`). Import
`de.disk0.dbutil.api.Comparator` explicitly.

**`save` throws `expecting row update, but nothing happened`.**
The entity already had an id, so `save` ran an `UPDATE`, and no row has that id. To insert with an
id of your choice, leave the entity's id empty and call `save(entity, id)`. See
[Repositories](repositories.md#how-save-decides-between-insert-and-update).

**`findOne` throws `jakarta.persistence.NonUniqueResultException`, not an `SqlException`.**
Yes - more than one row matched. It is unchecked. (`de.disk0.dbutil.api.exceptions.NonUniqueResultException`
exists but is not what `findOne` throws.)

**`Cannot set NULL value to field with type int` deep in a stack trace.**
A column is `NULL` in the database but the field is a primitive (`int`, `long`, `boolean`,
`double`). Use the wrapper type (`Integer`, ...).

**Lots of `column: ... in object (...), but not in result set` warnings.**
Your query selects fewer columns than the entity maps. That's allowed, the fields stay empty; see
[Logging](logging-and-metrics.md#what-is-logged-when) for how to quiet it.

**Can I map a query result to a class that isn't an entity (a DTO)?**
Not through a repository. Use `getTemplate()` with a Spring `RowMapper`, or
`getTemplate().queryForList(sql, params)` for maps. There is also
`de.disk0.dbutil.impl.SimpleRowMapper.get(SomeClass.class)`, a stand-alone `RowMapper` that applies
the `@Column` mapping to any class with a no-argument constructor - but unlike repositories it
requires *every* mapped column to be present in the result set.

**Can I use `dbutil-api` without `dbutil-impl`?**
Yes, for declaring entities and passing around the builder interfaces. Anything that talks to a
database needs `dbutil-impl`.

**Do I need Spring Boot?**
No. `dbutil-api` and `dbutil-impl` don't depend on Spring Boot; they need `spring-jdbc` (and
`spring-beans`/`spring-core`, which it brings). The `@Autowired` annotations are only honoured if the
repository is a Spring bean.
