# Query builder

The query builder assembles a `SELECT` statement from Java calls, so that optional filters, joins
and sort orders can be added with plain `if`s instead of string concatenation. It produces two
things: the SQL text and a map of parameter values. Every value goes into the map; the SQL only
contains identifiers (table, column and alias names) and placeholders.

The builder emits MySQL/MariaDB syntax (backtick-quoted names, `LIMIT offset,max`, `RAND()`). Every
SQL snippet on this page is the literal output of the code above it.

## The pieces

```java
import de.disk0.dbutil.api.Comparator;
import de.disk0.dbutil.api.Operator;
import de.disk0.dbutil.api.Select;
import de.disk0.dbutil.api.TableReference;
import de.disk0.dbutil.impl.mysql.MysqlStatementBuilder;

Select s = new MysqlStatementBuilder().createSelect();
TableReference book = s.fromTable(Book.class);
s.getSql();      // SELECT * FROM `book` `book_1`
s.getParams();   // {}
```

| Type (package `de.disk0.dbutil.api`) | What it represents | Created by |
|---|---|---|
| `Select` | the whole statement | `new MysqlStatementBuilder().createSelect()` |
| `TableReference` | a table in the `FROM` clause, with a generated alias | `s.fromTable(Book.class)` or `s.fromTable("book")` |
| `JoinTable` | a joined table (a `TableReference` with an `ON` clause) | `book.join(...)`, `leftJoin(...)`, `leftOuterJoin(...)` |
| `Field` | anything that renders to an SQL expression: a column, a parameter, a function call | `book.field("title")`, `book.value(x)`, `book.field(Aggregate.MAX, "price")` |
| `Condition` | one comparison, or a parenthesised group of them | `s.condition(...)` |
| `SubSelect` | a `SELECT` used as a table in `FROM` | `s.from()` |

**Table aliases.** Each table gets an alias made from its name and a counter: `book_1`, and
`book_2` if the same table appears again in the statement. Columns are always written qualified
with that alias (`` `book_1`.`title` ``), which is what makes self-joins and unions unambiguous. You
never type an alias; you call `field(...)` on the `TableReference` it belongs to.

**Columns vs. values.** This distinction is the one thing to get right:

- `book.field("title")` is a **column** - its name goes into the SQL text: `` `book_1`.`title` ``.
- `book.value("Wild Angels")` is a **value** - it becomes a placeholder `:value_1` and the string
  goes into `getParams()`.

Passing user input to `field(...)` by mistake used to be an SQL injection hole; since 0.4.1 names
that are not plain identifiers are rejected (see [SQL identifiers](identifiers.md)). It is still a
bug - always use `value(...)` for data.

`value(x, "name")` chooses the placeholder prefix: `book.value(authorId, "author")` renders as
`:author_1`. That only makes the parameter map easier to read.

## Running the statement

A repository accepts a `Select` directly:

```java
List<Book> result = books.find(s);
Book one = books.findOne(s);
```

or, equivalently, `find(s.getSql(), s.getParams())`.

## WHERE

`s.condition(operator, left, comparator, right)` adds a comparison. The operator (`Operator.AND` or
`Operator.OR`) says how it is joined to the conditions **before** it; on the first condition it is
ignored.

```java
Select s = new MysqlStatementBuilder().createSelect();
TableReference book = s.fromTable(Book.class);
s.condition(Operator.AND, book.field("genre"), Comparator.EQ, book.value(Book.Genre.FICTION));
s.condition(Operator.AND, book.field("price"), Comparator.LT, book.value(new BigDecimal("10")));
```

```sql
SELECT * FROM `book` `book_1` WHERE (`book_1`.`genre` = :value_1 AND `book_1`.`price` < :value_2)
-- params: {value_1=FICTION, value_2=10}
```

Both sides are `Field`s, so you can compare two columns (`book.field("updated")`, `Comparator.GT`,
`book.field("created")`) or apply functions to either side.

### Comparators

| `Comparator` | SQL | Right-hand side |
|---|---|---|
| `EQ`, `NE` | `=`, `<>` | a field or value |
| `LT`, `LTE`, `GT`, `GTE` | `<`, `<=`, `>`, `>=` | a field or value |
| `LIKE` | `LIKE` | a value with `%`/`_` wildcards, e.g. `book.value("Wild%")` |
| `IN`, `NOT_IN` | `IN (...)`, `NOT IN (...)` | a value holding a `Collection` or array, e.g. `book.value(List.of(...))` |
| `NULL`, `NOT_NULL` | `IS NULL`, `IS NOT NULL` | none - use `s.isNull(op, field)` / `s.isNotNull(op, field)` |

```java
s.condition(Operator.AND, book.field("genre"), Comparator.IN,
        book.value(List.of(Book.Genre.POETRY, Book.Genre.REFERENCE)));
s.isNotNull(Operator.AND, book.field("price"));
s.isNull(Operator.AND, book.field("published"));
```

```sql
SELECT * FROM `book` `book_1` WHERE (`book_1`.`genre` IN (:value_1) AND `book_1`.`price` IS NOT NULL AND `book_1`.`published` IS NULL)
-- params: {value_1=[POETRY, REFERENCE]}
```

The list is bound as one parameter and expanded by Spring at execution time. An **empty** list
renders `IN ()`, which the database rejects (`SqlException`). That is deliberate: decide in your
code what an empty filter means ("no rows"? "no filter"?) before building the query.

### Grouping with AND / OR

`s.condition(operator)` with only an operator creates an empty **group** - a parenthesised list of
conditions - and returns it. Add conditions to the group; the group itself is joined to its
neighbours with the operator you gave it:

```java
Select s = new MysqlStatementBuilder().createSelect();
TableReference book = s.fromTable(Book.class);

Condition titles = s.condition(Operator.AND);
titles.condition(Operator.OR, book.field("title"), Comparator.LIKE, book.value("Wild%"));
titles.condition(Operator.OR, book.field("title"), Comparator.LIKE, book.value("Always%"));

s.condition(Operator.AND, book.field("author_id"), Comparator.EQ, book.value(authorId, "author"));
```

```sql
SELECT * FROM `book` `book_1`
 WHERE ((`book_1`.`title` LIKE :value_1 OR `book_1`.`title` LIKE :value_2) AND `book_1`.`author_id` = :author_1)
```

(line break added for readability). Rules worth knowing:

- **Groups nest** to any depth: a group's `condition(op)` creates a sub-group.
- **Empty groups vanish.** A group that never receives a condition renders as nothing, and a `Select`
  whose conditions are all empty has no `WHERE` at all. This is what makes optional filters easy:
  create the group, then add to it only `if` there is something to filter on.
- **Every `condition(...)` call returns the condition it created**, and you can add to a single
  comparison too - it then turns into a group containing itself plus the new condition:

  ```java
  s.condition(Operator.AND, book.field("genre"), Comparator.EQ, book.value("FICTION"));
  Condition c = s.condition(Operator.AND, book.field("price"), Comparator.LT, book.value(10));
  c.condition(Operator.OR, book.field("price"), Comparator.GT, book.value(100));
  ```

  ```sql
  SELECT * FROM `book` `book_1` WHERE (`book_1`.`genre` = :value_1 AND (`book_1`.`price` < :value_2 OR `book_1`.`price` > :value_3))
  ```

- **Mixed operators at one level follow SQL precedence**, where `AND` binds tighter than `OR`.
  Adding `a` (AND), `b` (AND), `c` (OR) to the same level renders `(a AND b OR c)`, which SQL reads as
  `(a AND b) OR c`. When in doubt, use explicit groups.

## Joins

`join`, `leftJoin` and `leftOuterJoin` on a `TableReference` add a joined table and return a
`JoinTable`; its `addOn(...)` calls build the `ON` clause exactly like `condition(...)` builds the
`WHERE` clause (`addOn(op)` creates a group).

```java
Select s = new MysqlStatementBuilder().createSelect();
TableReference book = s.fromTable(Book.class);
JoinTable author = book.join(Author.class);
author.addOn(Operator.AND, book.field("author_id"), Comparator.EQ, author.field("id"));

s.addSelect(book.field("id"), "id");
s.addSelect(book.field("title"), "title");
s.condition(Operator.AND, author.field("name"), Comparator.LIKE, author.value("Ursula%"));
s.order(book.field("title"), false);
s.limit(0, 2);

List<Book> result = books.find(s);
```

```sql
SELECT `book_1`.`id` AS `id`, `book_1`.`title` AS `title`
  FROM `book` `book_1` JOIN `author` `author_1` ON `book_1`.`author_id` = `author_1`.`id`
 WHERE `author_1`.`name` LIKE :value_1 ORDER BY `book_1`.`title` DESC LIMIT 0,2
```

With several `ON` conditions they are combined like `WHERE` conditions:

```java
Select s = new MysqlStatementBuilder().createSelect();
TableReference author = s.fromTable(Author.class);
JoinTable book = author.leftJoin(Book.class);
book.addOn(Operator.AND, author.field("id"), Comparator.EQ, book.field("author_id"));
book.addOn(Operator.AND, book.field("genre"), Comparator.EQ, book.value(Book.Genre.POETRY));
```

```sql
SELECT * FROM `author` `author_1` LEFT JOIN `book` `book_1` ON (`author_1`.`id` = `book_1`.`author_id` AND `book_1`.`genre` = :value_1)
```

`leftOuterJoin` renders `LEFT OUTER JOIN`. All three accept an entity class or a table name. You
can join from a joined table again (`author.join(...)`), building chains.

**Select explicit columns when joining into an entity.** With `SELECT *` over a join, both tables
have an `id` column (and maybe others with equal names). The row mapper takes the first column with
a matching label, which is not necessarily the one you meant. Add the columns of the entity you
want with `addSelect`, as in the first example.

## The select list

By default the statement selects `*`. As soon as you call `addSelect` once, only what you add is
selected.

| Call | Renders |
|---|---|
| `s.addSelect(book.field("title"), "title")` | `` `book_1`.`title` AS `title` `` |
| `s.addSelect(book.field("title"), null)` | `` `book_1`.`title` `` (no alias) |
| `s.addSelect(Aggregate.AVG, "avg_price", book.field("price"))` | `` avg(`book_1`.`price`) AS `avg_price` `` |
| `s.addSelect("constant", "kind")` | `` :value_1 AS `kind` `` (the value is bound) |

The alias must be a plain identifier ([rules](identifiers.md)). When results are mapped into an
entity, the alias is what is matched against the entity's column names.

## Functions and aggregates

`Aggregate` (in `de.disk0.dbutil.api`) lists the SQL functions the builder can render. Use them with
`table.field(aggregate, "column")`, with `table.field(aggregate, field, field, ...)` for several
arguments or nested expressions, or with `s.addSelect(aggregate, alias, fields...)`.

| `Aggregate` | Renders | Example |
|---|---|---|
| `COUNT`, `SUM`, `AVG`, `MIN`, `MAX` | `count(...)`, `sum(...)`, ... | `` count(`book_1`.`id`) `` |
| `UPPER`, `LOWER` | `upper(...)`, `lower(...)` | `` upper(`book_1`.`title`) `` |
| `CONCAT` | `concat(a, b, ...)` | `` concat(`book_1`.`title`, :value_2, `book_1`.`genre`) `` |
| `GROUP_CONCAT` | `group_concat(...)` | |
| `DISTINCT` | `DISTINCT ...` (prefix, no parentheses) | `` DISTINCT `book_1`.`genre` `` |
| `RANDOM` | `RAND()` - use `table.random()` | `ORDER BY RAND() ASC` |
| `STRAIGHT` | the argument unchanged | |

A grouped report:

```java
Select s = new MysqlStatementBuilder().createSelect();
TableReference book = s.fromTable(Book.class);
s.addSelect(book.field("genre"), "genre");
s.addSelect(book.field(Aggregate.COUNT, "id"), "books");
s.addSelect(Aggregate.AVG, "avg_price", book.field("price"));
s.addSelect(book.field(Aggregate.MAX, "price"), "max_price");
s.group(book.field("genre"));
s.order(book.field("genre"), true);
```

```sql
SELECT `book_1`.`genre` AS `genre`, count(`book_1`.`id`) AS `books`, avg(`book_1`.`price`) AS `avg_price`,
       max(`book_1`.`price`) AS `max_price`
  FROM `book` `book_1` GROUP BY `book_1`.`genre` ORDER BY `book_1`.`genre` ASC
```

The result rows are not `Book`s, so run this through the template rather than `find`:
`getTemplate().queryForList(s.getSql(), s.getParams())` inside the repository.

Functions work in conditions too - a case-insensitive comparison and a concatenation:

```java
s.condition(Operator.AND, book.field(Aggregate.UPPER, "title"), Comparator.EQ, book.value("WILD ANGELS"));
s.condition(Operator.AND, book.field("title"), Comparator.LIKE,
        book.field(Aggregate.CONCAT, book.value(prefix), book.value("%")));
```

```sql
... WHERE (upper(`book_1`.`title`) = :value_1 AND `book_1`.`title` LIKE concat(:value_2, :value_3))
```

## Ordering and paging

```java
s.order(book.field("title"), true);     // ORDER BY `book_1`.`title` ASC   (false = DESC)
s.group(book.field("genre"));           // GROUP BY `book_1`.`genre`
s.limit(20, 10);                        // LIMIT 20,10  -> skip 20 rows, return 10
s.limit(-1, 1);                         // LIMIT 1      -> a negative offset means "no offset"
s.order(book.random(), true);           // ORDER BY RAND() ASC
```

`order` and `group` can be called repeatedly; the fields are added in call order. The two `limit`
numbers are written into the SQL text as integers (they are `int`s, so there is nothing to inject).

If the sort column comes from a request parameter, check it against a list of allowed columns
first. The identifier check rejects anything that isn't a plain name, but it would still let a
caller sort by any existing column.

## UNION

`s.union()` returns a new `Select` whose result is appended with `UNION`. Parameters of all parts
end up in the parent's `getParams()`.

```java
Select s = new MysqlStatementBuilder().createSelect();
TableReference book = s.fromTable(Book.class);
s.condition(Operator.AND, book.field("genre"), Comparator.EQ, book.value(Book.Genre.POETRY));

Select s2 = s.union();
TableReference book2 = s2.fromTable(Book.class);
s2.condition(Operator.AND, book2.field("price"), Comparator.GT, book2.value(10));
```

```sql
(SELECT * FROM `book` `book_1` WHERE `book_1`.`genre` = :value_1) UNION (SELECT * FROM `book` `book_2` WHERE `book_2`.`price` > :value_2)
```

## Sub-selects

`s.from()` adds a `SubSelect` - a statement used as a table, often called a *derived table*. It is a
`Select` (build it the same way) and a `TableReference` (refer to its columns from the outer query)
at once. Its alias is `subselect_1`.

```java
Select s = new MysqlStatementBuilder().createSelect();
SubSelect cheap = s.from();
TableReference book = cheap.fromTable(Book.class);
cheap.addSelect(book.field("id"), "id");
cheap.addSelect(book.field("title"), "title");
cheap.condition(Operator.AND, book.field("price"), Comparator.LT, book.value(10));

s.condition(Operator.AND, cheap.field("title"), Comparator.LIKE, cheap.value("W%"));
```

```sql
SELECT * FROM (SELECT `book_1`.`id` AS `id`, `book_1`.`title` AS `title` FROM `book` `book_1` WHERE `book_1`.`price` < :value_1) `subselect_1`
 WHERE `subselect_1`.`title` LIKE :value_2
```

Note: a sub-select must name its columns with `addSelect`; the outer query refers to them by those
aliases.

## How values are converted

`value(...)` converts some Java types before binding them:

| Java value | Bound as |
|---|---|
| an enum constant | its `name()`: `Genre.FICTION` -> `"FICTION"` |
| a `Collection` or array of enum constants | a list of names |
| `Boolean` | `1` or `0` |
| `java.util.Date`, `Calendar` | a **string** `yyyy-MM-dd HH:mm:ss.SSS` in the JVM's default time zone, e.g. `1970-01-01 01:00:00.000` for `new Date(0)` on a CET machine |
| anything else | unchanged |

The date conversion means the database compares against local wall-clock time. Run the JVM in the
same time zone the timestamps were stored in (commonly UTC), or bind dates through hand-written SQL,
where they are passed to the driver as `Date` objects.

## A pattern: optional filters, testable without a database

Keep building the `Select` separate from running it. The building part is pure Java and can be
unit-tested by comparing `getSql()` and `getParams()`, without any database:

```java
@Repository
public class BookRepository extends AbstractGuidRepositoryV2<Book> {

    private static final Set<String> SORTABLE = Set.of("title", "price", "published");

    Select createSelect(String authorId, Date after, Date before, String order, boolean asc, int offset, int max) {
        Select s = new MysqlStatementBuilder().createSelect();
        TableReference book = s.fromTable(Book.class);

        if (authorId != null) {
            s.condition(Operator.AND, book.field("author_id"), Comparator.EQ, book.value(authorId));
        }
        if (after != null) {
            s.condition(Operator.AND, book.field("published"), Comparator.GTE, book.value(after));
        }
        if (before != null) {
            s.condition(Operator.AND, book.field("published"), Comparator.LTE, book.value(before));
        }
        s.order(book.field(SORTABLE.contains(order) ? order : "title"), asc);
        s.limit(offset, max);
        return s;
    }

    public List<Book> list(String authorId, Date after, Date before, String order, boolean asc, int offset, int max)
            throws SqlException {
        return find(createSelect(authorId, after, before, order, asc, offset, max));
    }
}
```

```java
@Test
void filtersByAuthor() {
    Select s = new BookRepository().createSelect("a1", null, null, "title", true, 0, 25);
    assertEquals("SELECT * FROM `book` `book_1` WHERE `book_1`.`author_id` = :value_1 "
            + "ORDER BY `book_1`.`title` ASC LIMIT 0,25", s.getSql());
    assertEquals("a1", s.getParams().get("value_1"));
}
```

## Older overloads

`Select`, `Condition` and `JoinTable` also have overloads that take a `TableReference` and a column
name as two arguments, for example
`s.condition(Operator.AND, book, "title", Comparator.EQ, "Wild Angels")`. They predate `Field` and
are kept for compatibility. Prefer the `Field` versions shown on this page. In particular,
`Condition.condition(op, table1, field1, comparator, table2, field2)` called **on a group** binds
`field2` as a *value* instead of a column (see [Limitations](limitations.md#known-issues)).

## INSERT

`MysqlStatementBuilder` also has `createInsert()`, but the resulting `Insert` does not bind its
values (its `getParams()` is empty) and qualifies column names with an alias that isn't declared.
It is not usable in 0.4.x; use a repository's `save` or `update(sql, params)` instead.
