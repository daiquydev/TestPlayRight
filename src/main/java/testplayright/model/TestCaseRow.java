package testplayright.model;

import java.util.ArrayList;
import java.util.List;

/**
 * Represents one row in TestCase.xlsx
 */
public class TestCaseRow {

    // --- Core UI Test Fields ---
    private int rowIndex;
    private String website;
    private List<String> steps;
    private String expectKey;
    private String expectValue;
    private String actualKey;
    private String actualValue;
    private String result;           // Computed UI result: PASS | FAIL
    private String expectedResult;   // Original Excel 'Result' column value

    // --- Database Validation Fields ---
    private DBConfig dbConfig;       // DB connection info (nullable — skip if null)
    private DBCheck  dbCheck;        // WHERE + ASSERT column definitions
    private String   dbResult;       // DB validation result: PASS | FAIL | SKIP | ERROR
    private boolean  dbPreClean;     // If true: DELETE matching WHERE rows before UI test (INSERT idempotency)
    private long     snapshotId;     // MAX(id) captured before UI submit (for INSERT action)

    public TestCaseRow() {
        this.steps = new ArrayList<>();
        this.snapshotId = -1L;
    }

    public TestCaseRow(int rowIndex, String website, List<String> steps,
                       String expectKey, String expectValue) {
        this.rowIndex = rowIndex;
        this.website = website;
        this.steps = steps != null ? steps : new ArrayList<>();
        this.expectKey = expectKey;
        this.expectValue = expectValue;
        this.snapshotId = -1L;
    }

    // --- Getters & Setters: UI ---

    public int getRowIndex() { return rowIndex; }
    public void setRowIndex(int rowIndex) { this.rowIndex = rowIndex; }

    public String getWebsite() { return website; }
    public void setWebsite(String website) { this.website = website; }

    public List<String> getSteps() { return steps; }
    public void setSteps(List<String> steps) { this.steps = steps; }

    public String getExpectKey() { return expectKey; }
    public void setExpectKey(String expectKey) { this.expectKey = expectKey; }

    public String getExpectValue() { return expectValue; }
    public void setExpectValue(String expectValue) { this.expectValue = expectValue; }

    public String getActualKey() { return actualKey; }
    public void setActualKey(String actualKey) { this.actualKey = actualKey; }

    public String getActualValue() { return actualValue; }
    public void setActualValue(String actualValue) { this.actualValue = actualValue; }

    public String getResult() { return result; }
    public void setResult(String result) { this.result = result; }

    public String getExpectedResult() { return expectedResult; }
    public void setExpectedResult(String expectedResult) { this.expectedResult = expectedResult; }

    // --- Getters & Setters: Database ---

    public DBConfig getDbConfig() { return dbConfig; }
    public void setDbConfig(DBConfig dbConfig) { this.dbConfig = dbConfig; }

    public DBCheck getDbCheck() { return dbCheck; }
    public void setDbCheck(DBCheck dbCheck) { this.dbCheck = dbCheck; }

    public String getDbResult() { return dbResult; }
    public void setDbResult(String dbResult) { this.dbResult = dbResult; }

    public boolean isDbPreClean() { return dbPreClean; }
    public void setDbPreClean(boolean dbPreClean) { this.dbPreClean = dbPreClean; }

    public long getSnapshotId() { return snapshotId; }
    public void setSnapshotId(long snapshotId) { this.snapshotId = snapshotId; }

    @Override
    public String toString() {
        return String.format("TestCase[row=%d, url=%s, steps=%d, expect=%s=%s, result=%s, dbResult=%s]",
                rowIndex, website, steps.size(), expectKey, expectValue, result, dbResult);
    }
}
