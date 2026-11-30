# Repositories

A repository loads and stores one entity type. You write one per entity by extending
`de.disk0.dbutil.impl.AbstractGuidRepositoryV2`:

```java
@Repository
public class BookRepository extends AbstractGuidRepositoryV2<Book> {
    // your finder methods go here
}
```

The base class works out from the type argument (`Book`) which table and columns it deals with, and
builds the `SELECT`/`INSERT`/`UPDATE`/`DELETE` statements for single rows once, on first use.
Wiring (how it gets its database connection) is described in
[Getting started](getting-started.md#wiring).

## The class hierarchy

You only ever extend the last class, but the methods come from all three:

| Class | Adds |
|---|---|
| `AbstractMappingRepository<T>` | Row mapping (`mapRow`), `find`, `findOne`, `update` and `delete` with your own SQL, `setDataSource`, `setObservationRegistry` |
| `AbstractRepository<T, S>` | `get(id)`, `delete(entity)`, the lifecycle hooks, the generated single-row statements, `findAll()` |
| `AbstractGuidRepositoryV2<T extends BaseGuidEntityV2>` | `save`, `delete(String id)`, id generation |

## Method reference

All methods throw the checked `de.disk0.dbutil.api.exceptions.SqlException` unless noted.

| Method | Does |
|---|---|
| `T get(String id)` | Loads one row by id; `null` if there is none. |
| `T save(T entity)` | Inserts or updates (see below) and returns the row **as loaded again** from the database. |
| `T save(T entity, String id)` | Like `save`, but uses `id` instead of a generated one *if the entity is new*. |
| `int delete(String id)` | Loads the row, then deletes it through `delete(T)`. Returns `0` if it didn't exist. |
| `int delete(T entity)` | Runs the delete hooks and deletes by id. Returns `0` for `null` or an entity without id, otherwise `1`. |
| `List<T> find(String sql, Map<String,Object> params)` | Runs your SQL, maps every row to `T`. |
| `List<T> find(SimpleQuery q)` / `find(Select s)` | Same, with SQL and parameters taken from a `SimpleQuery` or a [query builder](query-builder.md) `Select`. |
| `T findOne(SimpleQuery q)` / `findOne(Select s)` | `null` for no row, the row for exactly one, and throws `jakarta.persistence.NonUniqueResultException` (unchecked) for more. |
| `int update(String sql, Map<String,Object> params)` / `update(SimpleQuery q)` | Runs an `UPDATE` (or any other statement), returns the affected row count. |
| `int delete(String sql, Map<String,Object> params)` / `delete(SimpleQuery q)` | Same, meant for bulk `DELETE`s. Hooks are **not** called. |
| `protected List<T> findAll()` | `SELECT * FROM <table>`. Protected, so you decide whether to expose it. |
| `String generateId()` | Produces the next id with the configured [generator](#id-generation). |
| `void setIdGenerator(IdGenerator g)` | Replaces the id generator. |
| `void setDataSource(DataSource ds)` | Uses this data source (wraps it in a `NamedParameterJdbcTemplate`). |
| `void setObservationRegistry(ObservationRegistry r)` | Enables [metrics](logging-and-metrics.md#metrics) when not injected by Spring. |
| `NamedParameterJdbcTemplate getTemplate()` | The template, for anything dbutils doesn't cover (e.g. `queryForObject` for a count). |

## How `save` decides between INSERT and UPDATE

`save` looks at the entity's id:

- **id is `null` or `""`** -> the entity is new. The id is set (generated, or the one passed to
  `save(entity, id)`), and an `INSERT` with all `insertable` columns is run.
- **id is set** -> an `UPDATE ... WHERE id = :id` with all `updatable` columns is run. It must change
  exactly one row; zero rows (no row with that id) or more than one fail with a `SqlException`
  whose cause says `expecting row update, but nothing happened` (or `... more than one row ...`).

A worked example of the consequences:

```java
Book b = new Book();
b.setTitle("Fixed");
books.save(b, "book-0001");          // new -> INSERT with id 'book-0001'

Book c = new Book();
c.setId("book-0002");
c.setTitle("Fixed2");
books.save(c);                       // id set -> UPDATE ... WHERE id='book-0002'
                                     // no such row -> SqlException (SQL.REPO.SAVE_FAILED)
```

So to insert a row with an id you chose, use `save(entity, id)` on an entity whose id is still
empty; setting the id yourself and calling `save(entity)` means "update".

After the write, `save` runs `afterSave` and then loads the row again with `get(id)`. The returned
object is a **new instance** that reflects what the database actually stored (defaults, triggers,
`updatable = false` columns, rounding of `DECIMAL`s). The object you passed in has had its id set
but is otherwise untouched; keep working with the returned one.

## Lifecycle hooks

Override any of these to run code around writes. They are `protected`, may throw any exception
(which is wrapped into the `SqlException` thrown to the caller, so it aborts the operation), and do
nothing by default:

```java
protected void beforeSave(T entity) throws Exception
protected void afterSave(T entity) throws Exception
protected void beforeDelete(T entity) throws Exception
protected void afterDelete(T entity) throws Exception
```

`beforeSave` runs **before** the id is assigned, so `entity.getId() == null` tells you it is an
insert. A typical use is maintaining timestamps:

```java
@Repository
public class BookRepository extends AbstractGuidRepositoryV2<Book> {

    @Override
    protected void beforeSave(Book b) {
        Date now = new Date();
        if (b.getId() == null) {
            b.setCreated(now);      // created is @Column(updatable = false): only the INSERT writes it
        }
        b.setUpdated(now);
    }
}
```

The delete hooks run for `delete(String id)` and `delete(T entity)` only, not for
`delete(String sql, Map params)` / `delete(SimpleQuery)`.

## Finding rows with your own SQL

Every `find` takes SQL with *named parameters* - placeholders written as `:name` - and a map that
supplies their values. Spring's `NamedParameterJdbcTemplate` turns the placeholders into JDBC `?`
and binds the values separately, so a value never becomes part of the SQL text (and can't inject
SQL).

```java
public List<Book> findCheaperThan(BigDecimal max) throws SqlException {
    return find("SELECT * FROM book WHERE price < :max ORDER BY price", Map.of("max", max));
}
```

Never build the SQL by concatenating values (`"... WHERE title = '" + title + "'"`). Besides being an
injection hole, the value then ends up in every log line that contains the SQL
([logging](logging-and-metrics.md)).

### `SimpleQuery`

`SimpleQuery` bundles the SQL and its parameter map, which saves creating a `Map` yourself:

```java
import de.disk0.dbutil.impl.SimpleQuery;

SimpleQuery q = new SimpleQuery("SELECT * FROM book WHERE genre = :genre");
q.put("genre", Book.Genre.POETRY.name());

List<Book> poetry = books.find(q);
Book single = books.findOne(q);       // null, one book, or NonUniqueResultException
```

Its methods: `put(key, value)`, `putAll(map)`, `remove(key)`, `clear()`, `getQuery()`,
`setQuery(sql)`, `getParams()`.

The same object works for writes:

```java
SimpleQuery uq = new SimpleQuery("UPDATE book SET price = :p WHERE genre = :g");
uq.put("p", new BigDecimal("8.00"));
uq.put("g", "POETRY");
int changed = books.update(uq);
```

### Parameter values

| You want to bind | Pass |
|---|---|
| a string, number, `BigDecimal`, `Date`, `byte[]` | the value |
| an enum | `value.name()` - hand-written SQL does no enum conversion (the [query builder](query-builder.md#how-values-are-converted) does) |
| a list for `IN` | a `Collection`: `find("SELECT * FROM book WHERE genre IN (:g)", Map.of("g", List.of("POETRY", "REFERENCE")))`. Spring expands it to `IN (?, ?)`. |
| an empty list for `IN` | don't: `IN ()` is an SQL syntax error. Decide in code what an empty set means and skip the query. |

### Mapping results

`find` maps each row to your entity as described in [Entities](entities.md): only columns that are
present are set, extra columns are ignored, and column *labels* are used, so aliases can feed
computed values into fields. To get results that are not entities (counts, sums, a list of ids), use
the template directly:

```java
Integer count = getTemplate().queryForObject(
        "SELECT COUNT(*) FROM book WHERE author_id = :a", Map.of("a", authorId), Integer.class);
```

## Customising the mapping

Repositories expose their building blocks as overridable methods.

**Post-process every loaded object** by overriding `mapRow` - for example to load a related object
or decrypt a field:

```java
@Override
public Book mapRow(ResultSet rs, int rowNum) throws SQLException {
    Book b = super.mapRow(rs, rowNum);
    if (b.getTitle() != null) {
        b.setTitle(b.getTitle().strip());
    }
    return b;
}
```

**Change what gets written** by overriding `unmapInsert(T)` / `unmapUpdate(T)`. They return the
`MapSqlParameterSource` (column name -> value) bound to the generated `INSERT`/`UPDATE`:

```java
@Override
protected MapSqlParameterSource unmapInsert(Book b) throws IllegalArgumentException, IllegalAccessException {
    MapSqlParameterSource p = super.unmapInsert(b);
    p.addValue("title", b.getTitle().toUpperCase());
    return p;
}
```

**Change the generated statements** by overriding `getFindOneStatement()`, `getFindAllStatement()`,
`getInsertOneStatement()`, `getUpdateOneStatement()` or `getDeleteOneStatement()` (all `protected
String`). Each must keep using the same parameter names (`:id`, and `:<column>` for insert/update).
A soft delete, for instance:

```java
@Override
protected String getDeleteOneStatement() {
    return "UPDATE `book` SET `deleted` = 1 WHERE `id` = :id";
}
```

## ID generation

When `save` inserts a new entity it asks an `IdGenerator` (from `de.disk0.dbutil.api`) for the id.
The default is `IdGeneratorGuid`. To use another, annotate the **repository** class with
`@IdGeneratorClass`, or call `setIdGenerator` (which wins over the annotation):

```java
import de.disk0.dbutil.api.IdGeneratorClass;
import de.disk0.dbutil.api.utils.IdGeneratorFastBase32;

@Repository
@IdGeneratorClass(IdGeneratorFastBase32.class)
public class AuthorRepository extends AbstractGuidRepositoryV2<Author> { }
```

```java
authors.setIdGenerator(new IdGeneratorFastBase64());
```

Available generators, all in `de.disk0.dbutil.api.utils`:

| Generator | Example | Length | Randomness |
|---|---|---|---|
| `IdGeneratorGuid` (default) | `d45f2964-f601-41ba-8204-ffaa1833e5da` | 36 | `UUID.randomUUID()`, a version-4 UUID from `SecureRandom` |
| `IdGeneratorFastGuid` | UUID-shaped hex | 36 | `SplittableRandom`; looks like a UUID but has no version bits |
| `IdGeneratorFastBase32` | `43KSE69WJMRZABEVHE3Q` | 20 | `SplittableRandom`, 100 bits; alphabet without `0`, `1`, `I`, `O` |
| `IdGeneratorFastBase64` | `dfH9p_OlXo5jfAIT` | 16 | `SplittableRandom`, 96 bits; URL-safe alphabet with `_` and `-`, case-sensitive |

The "Fast" generators use `java.util.SplittableRandom`, which is not a cryptographic random source.
Their ids are unique enough, but should not be treated as unguessable. If an id doubles as a
secret (for example in a link that grants access), keep the default.

Your own generator implements `IdGenerator` (one method, `String generateId()`). For use with
`@IdGeneratorClass` it needs a public no-argument constructor; it is instantiated once per repository
on first save. Make sure the generated ids fit your `id` column.

## Errors

Failures surface as `SqlException` with a short code as message and the original exception as
cause:

| Message | Thrown by |
|---|---|
| `SQL.REPO.LIST_FAILED` | `get`, `find`, `findOne` |
| `SQL.REPO.SAVE_FAILED` | `save` (including exceptions from `beforeSave`/`afterSave`) |
| `unable to instantiate id generator` | `save(entity)`, when the `@IdGeneratorClass` generator cannot be created or throws |
| `SQL.REPO.DELETE_FAILED` | `delete(...)` and also `update(...)` |

The cause is usually a Spring `DataAccessException` carrying the driver's message. Note that some
drivers put values into that message (MariaDB: `Duplicate entry 'jane@example.org' for key
'email'`), so logging the cause can log data - see [Logging](logging-and-metrics.md).

## Transactions

dbutils does not manage transactions. Because every statement runs through Spring's
`NamedParameterJdbcTemplate`, repository calls take part in Spring-managed transactions as any
`JdbcTemplate` code does: inside a `@Transactional` method (with a `DataSourceTransactionManager`,
which Spring Boot configures), they share one connection and are committed or rolled back together.
Outside of a transaction each statement auto-commits.
