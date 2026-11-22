package de.disk0.dbutil.impl.mysql;

import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.Test;

import de.disk0.dbutil.api.Aggregate;
import de.disk0.dbutil.api.Comparator;
import de.disk0.dbutil.api.Operator;
import de.disk0.dbutil.api.Select;
import de.disk0.dbutil.api.TableReference;

/**
 * Identifiers cannot be bound as parameters, so a name that is not a plain identifier must be
 * rejected before it reaches the SQL text (a backtick would close the quoting).
 */
public class IdentifierTest {

	private static final String INJECTION = "id` OR 1=1 OR `hund_1`.`id";

	@Test
	public void plainNamesStillRender() {
		Select s = new MysqlStatementBuilder().createSelect();
		TableReference t = s.fromTable("hund");
		s.addSelect(t, "name", "hund_name");
		s.condition(Operator.AND, t.field("owner_id"), Comparator.EQ, t.value("1"));
		Assertions.assertEquals(
			"SELECT `hund_1`.`name` AS `hund_name` FROM `hund` `hund_1` WHERE `hund_1`.`owner_id` = :value_1",
			s.getSql());
	}

	@Test
	public void columnWithBacktickIsRejected() {
		TableReference t = new MysqlStatementBuilder().createSelect().fromTable("hund");
		Assertions.assertThrows(IllegalArgumentException.class, () -> t.field(INJECTION));
		Assertions.assertThrows(IllegalArgumentException.class, () -> t.field(Aggregate.UPPER, INJECTION));
	}

	@Test
	public void columnThatIsAValueIsRejected() {
		// the mistake behind the aws-core bug: a request value passed as a column name
		TableReference t = new MysqlStatementBuilder().createSelect().fromTable("hund");
		Assertions.assertThrows(IllegalArgumentException.class, () -> t.field("8f0c2a1e-1111-2222-3333-444455556666"));
	}

	@Test
	public void emptyOrNullColumnIsRejected() {
		TableReference t = new MysqlStatementBuilder().createSelect().fromTable("hund");
		Assertions.assertThrows(IllegalArgumentException.class, () -> t.field(""));
		Assertions.assertThrows(IllegalArgumentException.class, () -> t.field((String) null));
	}

	@Test
	public void aliasWithBacktickIsRejected() {
		Select s = new MysqlStatementBuilder().createSelect();
		TableReference t = s.fromTable("hund");
		Assertions.assertThrows(IllegalArgumentException.class, () -> s.addSelect(t, "name", "x` FROM `katze"));
	}

	@Test
	public void tableWithBacktickIsRejected() {
		Select s = new MysqlStatementBuilder().createSelect();
		Assertions.assertThrows(IllegalArgumentException.class, () -> s.fromTable("hund` UNION SELECT 1 FROM `katze"));
	}

	@Test
	public void valuesAreStillParameters() {
		Select s = new MysqlStatementBuilder().createSelect();
		TableReference t = s.fromTable("hund");
		s.condition(Operator.AND, t.field("id"), Comparator.EQ, t.value(INJECTION));
		Assertions.assertEquals("SELECT * FROM `hund` `hund_1` WHERE `hund_1`.`id` = :value_1", s.getSql());
		Assertions.assertEquals(INJECTION, s.getParams().get("value_1"));
	}

}
