package testplayright;

import testplayright.excel.ExcelReader;
import testplayright.excel.ExcelWriter;
import testplayright.executor.PlaywrightExecutor;
import testplayright.model.TestCaseRow;

import java.io.File;
import java.util.List;

/**
 * TestNG-independent entry point.
 * Run: gradlew run
 * Or:  gradlew run --args="TestCase.xlsx"
 * Or:  gradlew run --args="TestCase.xlsx --headed"
 */
public class Main {

    public static void main(String[] args) {
        System.out.println("╔══════════════════════════════════════════════╗");
        System.out.println("║     TestPlayRight - Playwright Test Tool     ║");
        System.out.println("║          Excel-Driven Test Automation         ║");
        System.out.println("╚══════════════════════════════════════════════╝");
        System.out.println();

        // Parse arguments
        String excelPath = "TestCase.xlsx";
        boolean headless = true;

        for (String arg : args) {
            if (arg.endsWith(".xlsx")) {
                excelPath = arg;
            } else if (arg.equals("--headed") || arg.equals("-h")) {
                headless = false;
            }
        }

        // Resolve absolute path
        File excelFile = new File(excelPath);
        if (!excelFile.isAbsolute()) {
            excelFile = new File(System.getProperty("user.dir"), excelPath);
        }

        if (!excelFile.exists()) {
            System.err.println("ERROR: File not found: " + excelFile.getAbsolutePath());
            System.exit(1);
        }

        System.out.println("[Main] Excel file: " + excelFile.getAbsolutePath());
        System.out.println("[Main] Headless: " + headless);
        System.out.println();

        try {
            // 1. Read test cases
            List<TestCaseRow> testCases = ExcelReader.read(excelFile.getAbsolutePath());

            if (testCases.isEmpty()) {
                System.out.println("[Main] No test cases found!");
                return;
            }

            // 2. Create screenshot directory
            String screenshotDir = excelFile.getParent() + File.separator + "screenshots";
            new File(screenshotDir).mkdirs();

            // 3. Execute each test case
            PlaywrightExecutor executor = new PlaywrightExecutor(headless, screenshotDir);

            int passed = 0;
            int failed = 0;

            for (int i = 0; i < testCases.size(); i++) {
                TestCaseRow tc = testCases.get(i);
                System.out.println("\n--- Running Test " + (i + 1) + "/" + testCases.size() + " ---");

                executor.execute(tc);

                if ("PASS".equals(tc.getResult())) {
                    passed++;
                } else {
                    failed++;
                }
            }

            // 4. Write results to Excel
            String outputPath = ExcelWriter.writeResults(excelFile.getAbsolutePath(), testCases);

            // 5. Print summary
            System.out.println("\n╔══════════════════════════════════════════════╗");
            System.out.println("║                 TEST SUMMARY                 ║");
            System.out.println("╠══════════════════════════════════════════════╣");
            System.out.printf("║  Total:  %-36d ║%n", testCases.size());
            System.out.printf("║  Passed: %-36d ║%n", passed);
            System.out.printf("║  Failed: %-36d ║%n", failed);
            System.out.println("╠══════════════════════════════════════════════╣");
            System.out.println("║  Results: " + padRight(new File(outputPath).getName(), 35) + "║");
            System.out.println("╚══════════════════════════════════════════════╝");

            // Exit with error code if any test failed
            if (failed > 0) {
                System.exit(1);
            }

        } catch (Exception e) {
            System.err.println("[Main] FATAL ERROR: " + e.getMessage());
            e.printStackTrace();
            System.exit(2);
        }
    }

    private static String padRight(String s, int n) {
        return String.format("%-" + n + "s", s);
    }
}
