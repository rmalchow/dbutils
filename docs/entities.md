# Entities

An *entity* is a class whose instances correspond to rows of one table. dbutils learns the mapping
from two `jakarta.persistence` annotations and nothing else:

- `@Table(name = "...")` on the class names the table;
- `@Column` on a field marks it as a column.

Mapping is done on **fields**, through reflection. Getters and setters are never called, so they can
look however you like (or not exist).

## A complete example

```java
import java.math.BigDecimal;
import java.util.Date;

import de.disk0.dbutil.api.entities.BaseGuidEntityV2;
import jakarta.persistence.Column;
import jakarta.persistence.Table;

@Table(name = "book")
public class Book extends BaseGuidEntityV2 {

    public enum Genre { FICTION, POETRY, REFERENCE }

    @Column                               // column "title" (the field name)
    private String title;

    @Column(name = "author_id")           // column "author_id"
    private String authorId;

    @Column private BigDecimal price;
    @Column private Genre genre;
    @Column private Date published;

    @Column(updatable = false)            // part of INSERT, never of UPDATE
    private Date created;

    @Column private Date updated;

    private transient String cachedLabel; // no @Column: not mapped

    public Book() { }                     // a public no-argument constructor is required
}
```

What dbutils derives from this class, using the statements the repository generates as a worked
example:

| Generated statement | SQL |
|---|---|
| load by id | ``SELECT * FROM `book` WHERE `id` = :id`` |
| insert | ``INSERT INTO `book` (`title`, `author_id`, `price`, `genre`, `published`, `created`, `updated`, `id`) VALUES (:title, :author_id, :price, :genre, :published, :created, :updated, :id)`` |
| update | ``UPDATE `book` SET `title`=:title, `author_id`=:author_id, `price`=:price, `genre`=:genre, `published`=:published, `updated`=:updated, `id`=:id WHERE `id`=:id`` (no `created`) |
| delete | ``DELETE FROM `book` WHERE `id`=:id`` |

Column order follows the field declaration order, the entity's own fields first and inherited ones
(here `id` from `BaseGuidEntityV2`) after them. Note that the parameter names are the *column* names
(`:author_id`), not the field names.

## The annotations in detail

### `@Table`

Only `name` is read. `schema` and `catalog` are ignored; the table is resolved in the connection's
default schema. An entity without `@Table` fails on first use with
`InvalidParameterException: entity ... has no table`.

### `@Column`

| Attribute | Effect |
|---|---|
| `name` | Column name. If empty (the default), the field name is used verbatim: field `authorId` maps to column `authorId`, not `author_id`. |
| `insertable = false` | Field is left out of the generated `INSERT`. Use it for columns the database fills (defaults, triggers). |
| `updatable = false` | Field is left out of the generated `UPDATE`. Typical for `created` timestamps. |
| everything else (`nullable`, `length`, `unique`, `columnDefinition`, ...) | Ignored. dbutils never generates DDL. |

Other JPA annotations - `@Entity`, `@Id`, `@Transient`, `@Enumerated`, `@OneToMany`, ... - have no
effect. In particular there are **no relationships**: a foreign key is just a `String` field such as
`authorId`, and loading the related object is your code (for example in an overridden `mapRow`,
see [Repositories](repositories.md#customising-the-mapping)).

`javax.persistence` annotations are not recognised (since 0.3.0).

### Inheritance

Fields of superclasses are included, which is how `BaseGuidEntityV2` contributes `id`. You can
build your own base classes the same way:

```java
public abstract class AuditedEntity extends BaseGuidEntityV2 {
    @Column(updatable = false) private Date created;
    @Column private Date updated;
}

@Table(name = "author")
public class Author extends AuditedEntity {
    @Column private String name;
}
```

If a subclass declares a field with the same *Java name* as a superclass field, the subclass field
wins and the superclass one is skipped.

## The id column

Every entity used with a repository needs a primary key column named exactly **`id`**; the name is
fixed in the generated statements and `@Column(name=...)` on the id field does not change it.

Extend one of the base classes in `de.disk0.dbutil.api.entities`:

| Class | What it is |
|---|---|
| `BaseGuidEntityV2` | The one to use. A `String id` field mapped to column `id`. Works with `AbstractGuidRepositoryV2`, which generates ids. |
| `BaseEntityV2<T>` | Same with a generic id type. There is no ready-made repository for non-string ids (see [Limitations](limitations.md#non-string-ids)). |
| `BaseEntity<T>`, `BaseGuidEntity` | Interfaces behind the above. The query builder's `fromTable(Class)` and `join(Class)` accept any class implementing `BaseEntity`. |

How ids are generated, and how to choose another format, is on the
[Repositories](repositories.md#id-generation) page.

## Supported field types

The *read* column is what happens when a row is turned into an object; the *write* column is what is
bound as a parameter on `INSERT`/`UPDATE`.

| Field type | Read from the row with | Written as | Notes |
|---|---|---|---|
| `String` | `getString` | as is | |
| `Integer`, `int` | `getInt` | as is | SQL `NULL` into an `int` fails: `Cannot set NULL value to field with type int` (buried in the cause chain of the `SqlException`). Use `Integer` for nullable columns. |
| `Long`, `long` | `getLong` | as is | same rule for `long` |
| `Boolean`, `boolean` | `getBoolean` | as is | same rule for `boolean` |
| `BigDecimal` | `getString`, then `new BigDecimal(...)` | as is | scale is kept: `DECIMAL(10,2)` reads `12.50` |
| `BigInteger` | `getString`, then `new BigInteger(...)` | as is | |
| any `enum` | `getString`, matched against the constants | `name()` | see [Enums](#enums) |
| `byte[]` | `getObject`; a `java.sql.Blob` is copied into a `byte[]` | as is | works for `BLOB` and `VARBINARY`; `NULL` -> `null`, empty -> `byte[0]` |
| `java.util.Date` | `getObject` | as is | drivers return `java.sql.Timestamp`, a subclass of `Date`; compare with `getTime()`, not `equals` |
| `Double`, `double` | `getObject` | as is | `NULL` into `double` fails |
| anything else | `getObject` | as is | works only if the driver's Java type is assignable to the field. `java.time` types depend on the driver and are not covered by the library's tests. |

All rows of this table except "anything else" are covered by round-trip tests
(`FieldTypeRoundTripTest`, `BlobRoundTripTest`, `MariaDbBlobTest`).

### Enums

An enum field is stored as the constant's `name()`, in a character column:

```java
book.setGenre(Book.Genre.POETRY);   // stored as 'POETRY'
```

Reading compares the column value against each constant's **`toString()`**. As long as you don't
override `toString()` that is the same as `name()`. Two consequences:

- If an enum overrides `toString()`, values written by dbutils will not be read back. Don't override
  `toString()` on mapped enums.
- A column value that matches no constant (say `'POEM'` after a rename) leaves the field `null`
  without an error.

## Partial selects ("projections")

You don't have to select every column. When a mapped column is missing from the result set, the
field is left at its default (`null`, `0`, `false`) and a WARN line names the entity and the column:

```java
Book b = books.find("SELECT id, title FROM book WHERE title = :t", Map.of("t", "Wild Angels")).get(0);
b.getTitle();   // "Wild Angels"
b.getPrice();   // null - not selected
```

Columns in the result set that the entity doesn't map are ignored. Column names are matched
case-insensitively against the result set's column *labels*, so `SELECT price AS title ...` would put
the price into `title` - aliases are how you map computed values into fields.

Be careful with saving such a partially loaded object: `save` would write the missing fields as
`NULL`.
