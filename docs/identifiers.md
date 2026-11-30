# SQL identifiers: what names are accepted

*Since 0.4.1.*

An *identifier* is a name in SQL that refers to a database object rather than to data: a table
name, a column name, or an alias introduced with `AS`. The query builder treats identifiers and
values very differently, and this page explains why it now refuses some names.

## Why there is a check at all

Values can be sent to the database separately from the SQL text (as *bind parameters*), so they can
never change the meaning of a statement:

```java
s.condition(Operator.AND, book.field("id"), Comparator.EQ, book.value(requestParam));
// SELECT * FROM `book` `book_1` WHERE `book_1`.`id` = :value_1      <- requestParam is in getParams()
```

Identifiers cannot be bound - SQL has no placeholder for "a column name". The builder writes them
into the SQL text, wrapped in backticks. Before 0.4.1 the name was inserted as is, so a name that
itself contained a backtick closed the quoting and everything after it became SQL. The realistic way
this happens is not a malicious developer but a slip: calling `field(...)` where `value(...)` was
meant, with a request parameter as argument:

```java
// BUG: requestParam is used as a column name
s.condition(Operator.AND, book.field("id"), Comparator.EQ, book.field(requestParam));
```

With `requestParam = "id` OR 1=1 OR `book_1`.`id"`, 0.4.0 produced

```sql
SELECT * FROM `book` `book_1` WHERE `book_1`.`id` = `book_1`.`id` OR 1=1 OR `book_1`.`id`
```

which returns every row. Since 0.4.1 the same call throws before any SQL is built.

## The rule

A table name, column name or alias given to the query builder must match

```
[A-Za-z_][A-Za-z0-9_]*
```

that is: ASCII letters, digits and underscores, not starting with a digit, at least one character.
Anything else throws `IllegalArgumentException` with the message `not a plain SQL identifier (table)`,
`(column)` or `(alias)`. The offending name is deliberately **not** included in the message, since
it may be attacker-controlled input that would otherwise land in your logs.

| Name | Accepted? | Why |
|---|---|---|
| `title` | yes | |
| `author_id` | yes | |
| `_tmp` | yes | may start with an underscore |
| `Col2` | yes | upper case and digits are fine |
| `2col` | no | starts with a digit |
| `first-name` | no | `-` |
| `first name` | no | space |
| `book.title` | no | `.` - qualify through the `TableReference` instead: `book.field("title")` |
| `shop.book` (as table) | no | schema-qualified names are not supported |
| ``title` `` | no | backtick |
| `ÄÖ` | no | non-ASCII letters |
| `""` (empty) or `null` | no | |
| `8f0c2a1e-1111-...` | no | looks like a value - the typical `field(value)` mix-up |
| `Book Title` (as alias) | no | space |
| `null` (as alias) | n/a | `addSelect(field, null)` still means "no alias" |

## Where the check applies

| Call | Checked as |
|---|---|
| `select.fromTable("name")`, `fromTable(Entity.class)` (the `@Table` name) | table |
| `table.join(...)`, `leftJoin(...)`, `leftOuterJoin(...)`, `insert.into(...)` | table |
| `table.field("name")`, `table.field(Aggregate.X, "name")` | column |
| the `String` column arguments of the older overloads, e.g. `s.condition(op, table, "name", ...)`, `s.order(table, "name", asc)` | column |
| `select.addSelect(field, "alias")` and the other `addSelect` variants | alias |

Not affected:

- **Values** (`value(...)`) - they are bind parameters and may contain anything.
- **Generated aliases** such as `book_1` or `subselect_1` - they are derived from the table name
  with every other character replaced by `_`.
- **Repositories** (`get`, `save`, `delete`) - their statements are built from the entity's
  `@Table`/`@Column` names, which come from your code, not from requests. They are not checked, so
  an entity *can* map a column such as `first-name`; you just can't reference it through the query
  builder.
- **Hand-written SQL** in `find(sql, params)` and `SimpleQuery` - dbutils cannot inspect it. Use
  `:named` parameters there for every value.

## What if my schema uses such names?

If a table or column name is not a plain identifier (it contains `-`, spaces or non-ASCII letters,
or starts with a digit), the query builder cannot reference it. Options:

- write that query by hand with `find(sql, params)`, quoting the name yourself
  (`` SELECT * FROM `book` WHERE `first-name` = :n ``);
- rename the column, or put a view with plain column names in front of the table.

## Sorting by a column the user picked

The check makes `s.order(book.field(sortParam), asc)` safe from injection, but a caller can still
sort by *any* plain-named column, including ones you'd rather not expose (and unknown names fail at
the database with an `SqlException`). Map the request value to a known column:

```java
private static final Set<String> SORTABLE = Set.of("title", "price", "published");

s.order(book.field(SORTABLE.contains(sortParam) ? sortParam : "title"), asc);
```
