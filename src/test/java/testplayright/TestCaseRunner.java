package testplayright;

import org.testng.Assert;
import org.testng.annotations.*;
import testplayright.excel.ExcelReader;
import testplayright.excel.ExcelWriter;
import testplayright.executor.PlaywrightExecutor;
import testplayright.model.TestCaseRow;

import java.io.File;
import java.util.ArrayList;
import java.util.List;

/**
 * TestNG runner that reads test cases from Excel as DataProvider.
 * Each row in Excel = 1 TestNG test.
 * Run: gradlew test
 * HTML Report: test-output/index.html
 */
public class TestCaseRunner {

    private static final String EXCEL_PATH = "TestCase.xlsx";
    private static List<TestCaseRow> allTestCases;
    private static PlaywrightExecutor executor;

    @BeforeSuite
    public void setup() {
        System.out.println("[TestNG] Setting up test suite...");

        // Create screenshot directory
        String screenshotDir = System.getProperty("user.dir") + File.separator + "screenshots";
        new File(screenshotDir).mkdirs();

        // Headless by default, override with -Dheaded=true
        boolean headless = !"true".equals(System.getProperty("headed"));
        executor = new PlaywrightExecutor(headless, screenshotDir);

        System.out.println("[TestNG] Headless: " + headless);
    }

    @DataProvider(name = "excelTestCases")
    public Object[][] loadTestCases() throws Exception {
        String path = System.getProperty("user.dir") + File.separator + EXCEL_PATH;

        File file = new File(path);
        if (!file.exists()) {
            throw new RuntimeException("Excel file not found: " + path);
        }

        allTestCases = ExcelReader.read(path);
        Object[][] data = new Object[allTestCases.size()][1];

        for (int i = 0; i < allTestCases.size(); i++) {
            data[i][0] = allTestCases.get(i);
        }

        System.out.println("[TestNG] Loaded " + allTestCases.size() + " test cases");
        return data;
    }

    @Test(dataProvider = "excelTestCases",
          description = "Excel-driven Playwright test")
    public void runTestCase(TestCaseRow testCase) {
        System.out.println("\n[TestNG] Running: " + testCase);

        // Execute the test case
        executor.execute(testCase);

        // Tool computed result: PASS if actualValue matched expectValue, FAIL otherwise
        String computedResult = testCase.getResult();

        String message = String.format(
                "Row %d | ExpectKey=%s | ExpectValue=%s | ActualValue=%s",
                testCase.getRowIndex() + 1,
                testCase.getExpectKey(), testCase.getExpectValue(),
                testCase.getActualValue()
        );

        // TestNG test reflects the computed result directly.
        Assert.assertEquals(computedResult, "PASS", message);
    }

    @AfterSuite
    public void teardown() {
        System.out.println("[TestNG] Writing results to Excel...");

        if (allTestCases != null && !allTestCases.isEmpty()) {
            try {
                String path = System.getProperty("user.dir") + File.separator + EXCEL_PATH;
                String outputPath = ExcelWriter.writeResults(path, allTestCases);
                System.out.println("[TestNG] Results saved: " + outputPath);
            } catch (Exception e) {
                System.err.println("[TestNG] Failed to write results: " + e.getMessage());
            }
        }

        System.out.println("[TestNG] Test suite completed");
    }
}
