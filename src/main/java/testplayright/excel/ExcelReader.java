package testplayright.excel;

import org.apache.poi.ss.usermodel.*;
import org.apache.poi.xssf.usermodel.XSSFWorkbook;
import testplayright.model.*;
import testplayright.model.DBConfig.DBAction;
import testplayright.model.DBConfig.DBType;

import java.io.FileInputStream;
import java.io.IOException;
import java.util.*;

/**
 * Reads TestCase.xlsx — supports dynamic Step columns and DB validation columns.
 *
 * DB columns (all optional — skip DB check if DBType is empty):
 *   DBType | DBURL | DBUser | DBPass | DBName | DBTable | DBAction | TimeWindow | TimeCol
 *   WhereCol1 | WhereVal1 | WhereCol2 | WhereVal2 | ... (up to 10)
 *   AssertCol1 | AssertVal1 | AssertCol2 | AssertVal2 | ... (up to 10)
 *   DBResult
 */
public class ExcelReader {

    public static List<TestCaseRow> read(String filePath) throws IOException {
        List<TestCaseRow> testCases = new ArrayList<>();

        try (FileInputStream fis = new FileInputStream(filePath);
             Workbook workbook = new XSSFWorkbook(fis)) {

            Sheet sheet = workbook.getSheetAt(0);
            Row headerRow = findHeaderRow(sheet);
            if (headerRow == null) throw new IOException("Cannot find header row with 'Website' column");

            int headerRowIdx = headerRow.getRowNum();

            // Maps: header name (lowercase) → column index
            Map<String, Integer> colMap = new LinkedHashMap<>();
            List<Integer> stepCols = new ArrayList<>();

            for (int c = headerRow.getFirstCellNum(); c < headerRow.getLastCellNum(); c++) {
                String header = getCellString(headerRow.getCell(c)).trim().toLowerCase();
                if (header.isEmpty()) continue;
                if (header.startsWith("step")) {
                    stepCols.add(c);
                } else {
                    colMap.put(header, c);
                }
            }

            if (!colMap.containsKey("website")) throw new IOException("Missing 'Website' column in header");

            System.out.println("[ExcelReader] Found " + stepCols.size() + " Step columns");
            System.out.println("[ExcelReader] Header at row " + (headerRowIdx + 1));

            // Parse data rows
            for (int r = headerRowIdx + 1; r <= sheet.getLastRowNum(); r++) {
                Row row = sheet.getRow(r);
                if (row == null) continue;

                String website = getCell(row, colMap, "website");
                if (website.isEmpty()) continue;

                // Steps
                List<String> steps = new ArrayList<>();
                for (int sc : stepCols) steps.add(getCellString(row.getCell(sc)).trim());

                // UI expectation
                String expectKey   = getCell(row, colMap, "expectkey");
                String expectValue = getCell(row, colMap, "expectvalue");

                TestCaseRow tc = new TestCaseRow(r, website, steps, expectKey, expectValue);
                tc.setActualKey(getCell(row, colMap, "actualkey"));
                tc.setActualValue(getCell(row, colMap, "actualvalue"));
                tc.setExpectedResult(getCell(row, colMap, "result"));

                // DB Config
                String dbTypeStr = getCell(row, colMap, "dbtype");
                if (!dbTypeStr.isEmpty()) {
                    DBConfig dbConfig = new DBConfig();
                    dbConfig.setDbType(parseDBType(dbTypeStr));
                    dbConfig.setDbUrl(getCell(row, colMap, "dburl"));
                    dbConfig.setDbUser(getCell(row, colMap, "dbuser"));
                    dbConfig.setDbPass(getCell(row, colMap, "dbpass"));
                    dbConfig.setDbName(getCell(row, colMap, "dbname"));
                    dbConfig.setDbTable(getCell(row, colMap, "dbtable"));
                    dbConfig.setDbAction(parseDBAction(getCell(row, colMap, "dbaction")));

                    String tw = getCell(row, colMap, "timewindow");
                    if (!tw.isEmpty()) {
                        try { dbConfig.setTimeWindowSeconds(Integer.parseInt(tw)); }
                        catch (NumberFormatException ignored) {}
                    }

                    String timeCol = getCell(row, colMap, "timecol");
                    if (!timeCol.isEmpty()) dbConfig.setTimeCol(timeCol);

                    // WHERE conditions (WhereCol1/WhereVal1 … WhereColN/WhereValN)
                    DBCheck dbCheck = new DBCheck();
                    for (int i = 1; i <= 10; i++) {
                        String wCol = getCell(row, colMap, "wherecol" + i);
                        String wVal = getCell(row, colMap, "whereval" + i);
                        if (!wCol.isEmpty()) dbCheck.addWhere(wCol, wVal);
                    }

                    // ASSERT conditions
                    for (int i = 1; i <= 10; i++) {
                        String aCol = getCell(row, colMap, "assertcol" + i);
                        String aVal = getCell(row, colMap, "assertval" + i);
                        if (!aCol.isEmpty()) dbCheck.addAssert(aCol, aVal);
                    }

                    if (dbConfig.isValid()) {
                        tc.setDbConfig(dbConfig);
                        tc.setDbCheck(dbCheck);
                        String preClean = getCell(row, colMap, "dbpreclean");
                        tc.setDbPreClean("YES".equalsIgnoreCase(preClean) || "TRUE".equalsIgnoreCase(preClean) || "1".equals(preClean));
                        System.out.printf("[ExcelReader] Row %d: %s | %s | PreClean=%b%n", r + 1, dbConfig, dbCheck, tc.isDbPreClean());
                    }
                }

                testCases.add(tc);
            }
        }

        System.out.println("[ExcelReader] Loaded " + testCases.size() + " test cases");
        return testCases;
    }

    // ────────────────────────────────────────────────────────────────
    // Helpers
    // ────────────────────────────────────────────────────────────────

    private static String getCell(Row row, Map<String, Integer> colMap, String headerKey) {
        Integer idx = colMap.get(headerKey);
        if (idx == null) return "";
        return getCellString(row.getCell(idx)).trim();
    }

    private static DBType parseDBType(String s) {
        switch (s.trim().toUpperCase()) {
            case "MYSQL":       return DBType.MYSQL;
            case "POSTGRESQL":
            case "POSTGRES":    return DBType.POSTGRESQL;
            case "SQLSERVER":
            case "SQL SERVER":
            case "MSSQL":       return DBType.SQLSERVER;
            case "ORACLE":      return DBType.ORACLE;
            default:
                System.err.println("[ExcelReader] Unknown DBType: " + s + ", defaulting to MYSQL");
                return DBType.MYSQL;
        }
    }

    private static DBAction parseDBAction(String s) {
        switch (s.trim().toUpperCase()) {
            case "UPDATE": return DBAction.UPDATE;
            case "SELECT": return DBAction.SELECT;
            default:       return DBAction.INSERT; // default
        }
    }

    private static Row findHeaderRow(Sheet sheet) {
        for (int r = 0; r <= Math.min(sheet.getLastRowNum(), 10); r++) {
            Row row = sheet.getRow(r);
            if (row == null) continue;
            for (int c = row.getFirstCellNum(); c < row.getLastCellNum(); c++) {
                if (getCellString(row.getCell(c)).trim().equalsIgnoreCase("Website")) return row;
            }
        }
        return null;
    }

    private static String getCellString(Cell cell) {
        if (cell == null) return "";
        switch (cell.getCellType()) {
            case STRING:  return cell.getStringCellValue();
            case NUMERIC: return String.valueOf((long) cell.getNumericCellValue());
            case BOOLEAN: return String.valueOf(cell.getBooleanCellValue());
            case FORMULA:
                try { return cell.getStringCellValue(); }
                catch (Exception e) { return String.valueOf(cell.getNumericCellValue()); }
            default: return "";
        }
    }
}
