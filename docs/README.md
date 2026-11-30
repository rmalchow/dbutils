# dbutils documentation

Start with **Getting started**, then read the page for what you're doing. The examples throughout
use the same small bookshop schema: an `author` table and a `book` table with the entities `Author`
and `Book`, defined in [Getting started](getting-started.md#3-declare-entities).

1. [Getting started](getting-started.md) - add the dependency, wire a repository, first round trip
2. [Entities](entities.md) - `@Table`/`@Column`, the `id` column, field types, enums, projections
3. [Repositories](repositories.md) - `save`/`get`/`delete`, hooks, your own SQL, `SimpleQuery`, id generators, errors
4. [Query builder](query-builder.md) - `Select`, conditions, joins, aggregates, paging, unions, sub-selects
5. [SQL identifiers](identifiers.md) - which names the query builder accepts, and why
6. [Logging and metrics](logging-and-metrics.md) - log levels, seeing parameter values, Micrometer
7. [Schema check](schema-check.md) - `dbutil-schema-check`, Jackson 3, current limitations
8. [Limitations and FAQ](limitations.md) - known issues and common errors
9. [Migration and building](migration.md) - upgrading between versions, building from source

Back to the [project README](../README.md).
