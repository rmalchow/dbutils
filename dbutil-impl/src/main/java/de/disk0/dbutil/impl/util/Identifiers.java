package de.disk0.dbutil.impl.util;

import java.util.regex.Pattern;

/**
 * Guards names that are written into SQL as identifiers (tables, columns, aliases).
 *
 * Values travel as named parameters and are never part of the SQL text. Identifiers cannot be bound,
 * so they are quoted with backticks instead. A backtick inside the name would close that quote, and
 * everything after it would become SQL. Only plain identifiers are accepted, so such a name is
 * rejected before any SQL is built.
 */
public final class Identifiers {

	private static final Pattern PLAIN = Pattern.compile("[A-Za-z_][A-Za-z0-9_]*");

	private Identifiers() {
	}

	/**
	 * @return the name, unchanged
	 * @throws IllegalArgumentException when the name is null or not a plain identifier
	 *         ({@code [A-Za-z_][A-Za-z0-9_]*}); the name is not echoed, it may be attacker input
	 */
	public static String require(String name, String kind) {
		if (name == null || !PLAIN.matcher(name).matches()) {
			throw new IllegalArgumentException("not a plain SQL identifier (" + kind + ")");
		}
		return name;
	}

}
