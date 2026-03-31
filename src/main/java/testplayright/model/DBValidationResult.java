package testplayright.model;

import java.util.LinkedHashMap;
import java.util.Map;

/**
 * Result of a database validation check.
 */
public class DBValidationResult {

    private final String dbResult;                        // PASS | FAIL | SKIP | ERROR
    private final Map<String, String[]> assertDetails;    // col → [expected, actual]
    private final String errorMessage;

    public DBValidationResult(String dbResult,
                              Map<String, String[]> assertDetails,
                              String errorMessage) {
        this.dbResult = dbResult;
        this.assertDetails = assertDetails != null ? assertDetails : new LinkedHashMap<>();
        this.errorMessage = errorMessage;
    }

    public static DBValidationResult skip() {
        return new DBValidationResult("SKIP", null, null);
    }

    public static DBValidationResult error(String message) {
        return new DBValidationResult("ERROR", null, message);
    }

    public String getDbResult() { return dbResult; }
    public Map<String, String[]> getAssertDetails() { return assertDetails; }
    public String getErrorMessage() { return errorMessage; }

    public void printSummary() {
        System.out.println("[DB] === Database Validation Result: " + dbResult + " ===");
        for (Map.Entry<String, String[]> e : assertDetails.entrySet()) {
            String col = e.getKey();
            String expected = e.getValue()[0];
            String actual   = e.getValue()[1];
            String match    = expected.equals(actual) ? "✓ PASS" : "✗ FAIL";
            System.out.printf("[DB] Assert %-20s | expected=%-30s | actual=%-30s | %s%n",
                    col, expected, actual, match);
        }
        if (errorMessage != null) {
            System.out.println("[DB] Error: " + errorMessage);
        }
    }
}
