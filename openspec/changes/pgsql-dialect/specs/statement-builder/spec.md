## ADDED Requirements

### Requirement: Column-to-column conditions
`Condition.condition(op, table1, field1, comparator, table2, field2)` SHALL compare the column `field1` of `table1` with the column `field2` of `table2`, as `Select.condition` with the same arguments does.

#### Scenario: Nested column comparison
- **WHEN** a nested condition is created with `condition(AND, hund, "owner_id", EQ, person, "id")`
- **THEN** the SQL contains `` `hund_1`.`owner_id` = `person_1`.`id` `` (MySQL) and no parameter is added

### Requirement: Executable inserts
An insert built with `createInsert()` SHALL write unqualified column names in its column list and SHALL include every inserted value in `getParams()`. `Insert.addField(table1, field1, table2, field2)` SHALL use the column `field2` of `table2` as the value.

#### Scenario: Insert one value
- **WHEN** an insert into `hund` adds field `name` with value `"Rex"`
- **THEN** the SQL is ``INSERT INTO `hund` (`name`) VALUES (:value_1)`` and the parameters are `{value_1="Rex"}`

#### Scenario: Insert runs
- **WHEN** such an insert is executed against a database with table `hund`
- **THEN** one row with `name = 'Rex'` exists

### Requirement: Value selects in sub-selects
`SubSelect.addSelect(Object value, String alias)` SHALL add the value as a selected expression of the sub-select.

#### Scenario: Constant in a sub-select
- **WHEN** `addSelect(42, "answer")` is called on a sub-select
- **THEN** the sub-select's SQL contains `:value_1 AS` followed by the quoted alias `answer`, and no error occurs

### Requirement: Thread-safe value formatting
Converting `Date` and `Calendar` values for binding SHALL be safe under concurrent use and SHALL produce the same string as release 0.4.1.

#### Scenario: Concurrent formatting
- **WHEN** many threads format distinct dates concurrently
- **THEN** every result equals the single-threaded result for that date
