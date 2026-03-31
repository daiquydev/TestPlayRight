package testplayright.model;

import java.util.ArrayList;
import java.util.List;

/**
 * Holds WHERE conditions and ASSERT columns for a DB validation check.
 *
 * WHERE clauses: additional filter conditions (non-tested fields like role, status).
 * For INSERT: combined with id > snapshot_id.
 * For UPDATE/SELECT: used as-is.
 *
 * Assert clauses: columns whose values we verify against expected values.
 */
public class DBCheck {

    /** [col, expectedValue] pairs for WHERE clause */
    private final List<String[]> whereClauses = new ArrayList<>();

    /** [col, expectedValue] pairs to ASSERT after query */
    private final List<String[]> assertClauses = new ArrayList<>();

    public void addWhere(String column, String value) {
        if (column != null && !column.isEmpty()) {
            whereClauses.add(new String[]{column, value});
        }
    }

    public void addAssert(String column, String expectedValue) {
        if (column != null && !column.isEmpty()) {
            assertClauses.add(new String[]{column, expectedValue});
        }
    }

    public List<String[]> getWhereClauses() { return whereClauses; }
    public List<String[]> getAssertClauses() { return assertClauses; }

    public boolean hasAsserts() { return !assertClauses.isEmpty(); }

    @Override
    public String toString() {
        return String.format("DBCheck[where=%d conditions, assert=%d columns]",
                whereClauses.size(), assertClauses.size());
    }
}
