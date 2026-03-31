package testplayright.excel;

import org.apache.poi.ss.usermodel.*;
import org.apache.poi.xssf.usermodel.XSSFWorkbook;
import testplayright.model.TestCaseRow;

import java.io.*;
import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.List;

/**
 * Writes test results (ActualKey, ActualValue, Result) back to a new Excel file.
 * Creates: TestCase_Result_<timestamp>.xlsx
 */
public class ExcelWriter {

    /**
     * Copy the original Excel, update result columns, save as new file.
     * Returns the output file path.
     */
    public static String writeResults(String originalPath, List<TestCaseRow> testCases) throws IOException {
        String timestamp = new SimpleDateFormat("yyyyMMdd_HHmmss").format(new Date());
        String dir = new File(originalPath).getParent();
        String outputPath = dir + File.separator + "TestCase_Result_" + timestamp + ".xlsx";

        try (FileInputStream fis = new FileInputStream(originalPath);
             Workbook workbook = new XSSFWorkbook(fis)) {

            Sheet sheet = workbook.getSheetAt(0);

            // Find column indices from header
            Row headerRow = findHeaderRow(sheet);
            if (headerRow == null) {
                throw new IOException("Cannot find header row");
            }

            int actualKeyCol = -1;
            int actualValueCol = -1;
            int resultCol = -1;
            int dbResultCol  = -1;

            for (int c = headerRow.getFirstCellNum(); c < headerRow.getLastCellNum(); c++) {
                String header = getCellString(headerRow.getCell(c)).trim().toLowerCase();
                if (header.equals("actualkey")) actualKeyCol = c;
                else if (header.equals("actualvalue")) actualValueCol = c;
                else if (header.equals("result")) resultCol = c;
                else if (header.equals("dbresult")) dbResultCol = c;
            }

            // Create styles for PASS / FAIL
            CellStyle passStyle = workbook.createCellStyle();
            Font passFont = workbook.createFont();
            passFont.setColor(IndexedColors.GREEN.getIndex());
            passFont.setBold(true);
            passStyle.setFont(passFont);

            CellStyle failStyle = workbook.createCellStyle();
            Font failFont = workbook.createFont();
            failFont.setColor(IndexedColors.RED.getIndex());
            failFont.setBold(true);
            failStyle.setFont(failFont);

            CellStyle skipStyle = workbook.createCellStyle();
            Font skipFont = workbook.createFont();
            skipFont.setColor(IndexedColors.GREY_50_PERCENT.getIndex());
            skipStyle.setFont(skipFont);

            // Write results for each test case
            for (TestCaseRow tc : testCases) {
                Row row = sheet.getRow(tc.getRowIndex());
                if (row == null) continue;

                if (actualKeyCol >= 0) {
                    Cell cell = row.createCell(actualKeyCol);
                    cell.setCellValue(tc.getActualKey() != null ? tc.getActualKey() : "");
                }

                if (actualValueCol >= 0) {
                    Cell cell = row.createCell(actualValueCol);
                    cell.setCellValue(tc.getActualValue() != null ? tc.getActualValue() : "");
                }

                if (resultCol >= 0) {
                    Cell cell = row.createCell(resultCol);
                    String result = tc.getResult() != null ? tc.getResult() : "FAIL";
                    cell.setCellValue(result);
                    cell.setCellStyle("PASS".equals(result) ? passStyle : failStyle);
                }

                // Write DBResult
                if (dbResultCol >= 0) {
                    Cell cell = row.createCell(dbResultCol);
                    String dbr = tc.getDbResult() != null ? tc.getDbResult() : "SKIP";
                    cell.setCellValue(dbr);
                    CellStyle style = "PASS".equals(dbr) ? passStyle
                            : "SKIP".equals(dbr) ? skipStyle
                            : failStyle;
                    cell.setCellStyle(style);
                }
            }

            // Auto-size columns
            for (int c = headerRow.getFirstCellNum(); c < headerRow.getLastCellNum(); c++) {
                sheet.autoSizeColumn(c);
            }

            // Write to new file
            try (FileOutputStream fos = new FileOutputStream(outputPath)) {
                workbook.write(fos);
            }
        }

        System.out.println("[ExcelWriter] Results saved to: " + outputPath);
        return outputPath;
    }

    private static Row findHeaderRow(Sheet sheet) {
        for (int r = 0; r <= Math.min(sheet.getLastRowNum(), 10); r++) {
            Row row = sheet.getRow(r);
            if (row == null) continue;
            for (int c = row.getFirstCellNum(); c < row.getLastCellNum(); c++) {
                if (getCellString(row.getCell(c)).trim().equalsIgnoreCase("Website")) {
                    return row;
                }
            }
        }
        return null;
    }

    private static String getCellString(Cell cell) {
        if (cell == null) return "";
        switch (cell.getCellType()) {
            case STRING:  return cell.getStringCellValue();
            case NUMERIC: return String.valueOf((long) cell.getNumericCellValue());
            default:      return "";
        }
    }
}
