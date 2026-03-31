# 🧠 Luồng Tư Duy & Code: Database Validation trong TestPlayRight

> Tài liệu này ghi lại **toàn bộ quá trình suy nghĩ và phát triển** tính năng Database Validation —
> từ bài toán gốc, thiết kế kiến trúc, đến từng dòng code được viết ra.

---

## PHẦN 1: BÀI TOÁN GỐC

### Trạng thái ban đầu

TestPlayRight đã có khả năng:
- Đọc test case từ Excel
- Dùng Playwright điều khiển browser (click, fill, navigate)
- Kiểm tra URL hoặc text sau khi thao tác
- Ghi kết quả PASS/FAIL vào Excel

**Vấn đề**: Playwright chỉ kiểm tra được UI. Nhưng hệ thống cần test thêm:
> *"Sau khi QC click Submit trên web → data có được lưu đúng xuống database không?"*

### Thách thức phải giải quyết

**Câu hỏi 1 — Tìm dòng nào trong DB?**

Sau khi form submit, DB có thể có hàng nghìn row. Làm sao biết dòng nào vừa được INSERT/UPDATE?

| Thao tác | Vấn đề đặc thù | Giải pháp được chọn |
|----------|----------------|---------------------|
| INSERT | Không biết `id` mới là bao nhiêu | **Snapshot MAX(id) trước click** → query `WHERE id > snapshot` |
| UPDATE | Biết đang sửa record nào | **WHERE bằng PK/unique key** (QC cung cấp) |
| SELECT | Chỉ đọc, không cần xác định dòng mới | **WHERE thuần túy** |

**Câu hỏi 2 — Nếu có người khác cùng thao tác lúc test?**

Nếu nhiều QC cùng chạy test hoặc user thật đang submit form → có thể INSERT sai record.

Giải pháp: Kết hợp **2 lớp lọc**:
1. `id > snapshotId` → loại tất cả record cũ hơn trước lúc click
2. `WHERE conditions` → lọc thêm bằng field không đang test (role, email...)
3. `Time Window` → `created_at >= NOW() - INTERVAL 30 SECOND` → chỉ lấy record trong 30s gần nhất

**Câu hỏi 3 — INSERT test chạy lại bị lỗi UNIQUE constraint?**

Email thường là UNIQUE. Chạy lần 2 → INSERT email cũ → lỗi.

Giải pháp: Thêm **`DBPreClean=YES`** → tool tự `DELETE WHERE email='...'` trước khi chạy UI → test idempotent.

---

## PHẦN 2: KIẾN TRÚC ĐƯỢC THIẾT KẾ

```
Excel (TestCase.xlsx)
  │
  ├─ UI columns:  Website, Step1-10, ExpectKey, ExpectValue
  └─ DB columns:  DBType, DBURL, DBUser, DBPass, DBName, DBTable,
                  DBAction, TimeWindow, TimeCol, DBPreClean,
                  WhereCol1-3, WhereVal1-3,
                  AssertCol1-3, AssertVal1-3,
                  DBResult
          │
          ▼
    ExcelReader.java
          │  Parse → TestCaseRow (UI fields + DB fields)
          ▼
    PlaywrightExecutor.java
          │
          ├─ Bước 0: DBPreClean? → DatabaseConnector.preClean()
          ├─ Bước 1: page.navigate(website)
          ├─ Bước 2: Duyệt steps (LOCATOR → INPUT → ACTION)
          │              └─ Trước click (INSERT): snapshotMaxId()
          ├─ Bước 3: waitForNetworkIdle
          ├─ Bước 4: validateExpectation (UI check)
          ├─ Bước 5: browser.close()
          └─ Bước 6: DatabaseConnector.validate() → DBValidationResult
                          │
                          ├─ connect() → JDBC theo DBType
                          ├─ buildQuery() → SQL theo DBAction
                          ├─ Execute PreparedStatement
                          └─ So sánh AssertCol vs AssertVal
          │
          ▼
    ExcelWriter.java
          │  Ghi Result (UI) + DBResult (DB) → cột màu PASS/FAIL
          ▼
    TestCase.xlsx (đã được cập nhật kết quả)
```

---

## PHẦN 3: MODEL CLASSES — DỮ LIỆU ĐI THEO TỪNG TEST CASE

### 3.1. DBConfig.java — Cấu hình kết nối

**Tư duy**: Mỗi test case có thể kết nối DB khác nhau (MySQL, Postgres...).
Cần một object chứa đủ thông tin để build JDBC URL và quyết định chiến lược query.

```java
public class DBConfig {

    // Enum 4 loại DB được hỗ trợ
    public enum DBType   { MYSQL, POSTGRESQL, SQLSERVER, ORACLE }

    // Enum 3 loại hành động → quyết định chiến lược tìm row
    public enum DBAction { INSERT, UPDATE, SELECT }

    private DBType   dbType;
    private String   dbUrl;    // "host:port" — ví dụ: localhost:3306
    private String   dbUser;
    private String   dbPass;
    private String   dbName;   // tên database/schema
    private String   dbTable;  // tên bảng cần validate
    private DBAction dbAction;
    private int      timeWindowSeconds = 30;  // mặc định 30s
    private String   timeCol;  // null = tự chọn theo dbAction

    // Logic tự động chọn time column:
    // INSERT → "created_at"  (bản ghi vừa tạo)
    // UPDATE → "updated_at"  (bản ghi vừa sửa)
    // Nếu QC set TimeCol → dùng tên đó thay thế
    public String resolveTimeCol() {
        if (timeCol != null && !timeCol.isEmpty()) return timeCol;
        if (dbAction == DBAction.UPDATE) return "updated_at";
        return "created_at";
    }

    // Validate trước khi connect — tránh NullPointerException
    public boolean isValid() {
        return dbType != null
            && dbUrl != null && !dbUrl.isEmpty()
            && dbUser != null
            && dbTable != null && !dbTable.isEmpty()
            && dbAction != null;
    }
}
```

---

### 3.2. DBCheck.java — Điều kiện WHERE và ASSERT

**Tư duy**: Tách riêng 2 nhóm để rõ ràng về mục đích:
- **WHERE**: *"Tìm đúng dòng"* — dùng field KHÔNG đang test
- **ASSERT**: *"Kiểm tra giá trị"* — dùng field đang test

```java
public class DBCheck {

    // WHERE: [["role","admin"], ["email","a@test.com"]]
    // → SQL: WHERE role = ? AND email = ?
    private final List<String[]> whereClauses = new ArrayList<>();

    // ASSERT: [["name","Nguyễn Văn A"], ["role","admin"]]
    // → sau query: compare rs.getString("name") với "Nguyễn Văn A"
    private final List<String[]> assertClauses = new ArrayList<>();

    public void addWhere(String column, String value) {
        if (column != null && !column.isEmpty())
            whereClauses.add(new String[]{column, value});
    }

    public void addAssert(String column, String expectedValue) {
        if (column != null && !column.isEmpty())
            assertClauses.add(new String[]{column, expectedValue});
    }

    public boolean hasAsserts() { return !assertClauses.isEmpty(); }
}
```

---

### 3.3. DBValidationResult.java — Kết quả validation

**Tư duy**: Cần lưu không chỉ PASS/FAIL mà còn chi tiết từng column để QC debug.

```java
public class DBValidationResult {

    private final String dbResult;                     // "PASS" | "FAIL" | "SKIP" | "ERROR"
    private final Map<String, String[]> assertDetails; // col → [expected, actual]
    private final String errorMessage;

    // Factory methods cho các trường hợp đặc biệt
    public static DBValidationResult skip()  {
        return new DBValidationResult("SKIP", null, null);
    }
    public static DBValidationResult error(String msg) {
        return new DBValidationResult("ERROR", null, msg);
    }

    // In chi tiết ra console để QC debug
    public void printSummary() {
        System.out.println("[DB] === Database Validation Result: " + dbResult + " ===");
        for (Map.Entry<String, String[]> e : assertDetails.entrySet()) {
            String col      = e.getKey();
            String expected = e.getValue()[0];
            String actual   = e.getValue()[1];
            String match    = expected.equals(actual) ? "✓ PASS" : "✗ FAIL";
            System.out.printf("[DB] Assert %-20s | expected=%-30s | actual=%-30s | %s%n",
                    col, expected, actual, match);
        }
    }
}
```

---

### 3.4. TestCaseRow.java — Object chứa toàn bộ 1 test case

**Tư duy**: Mở rộng TestCaseRow hiện có, **không phá vỡ** code cũ.
Thêm DB fields phía dưới như một "extension".

```java
public class TestCaseRow {

    // ── Nhóm UI (có sẵn) ──────────────────────────────────
    private int          rowIndex;
    private String       website;
    private List<String> steps;
    private String       expectKey;
    private String       expectValue;
    private String       actualKey;
    private String       actualValue;
    private String       result;          // UI result: PASS | FAIL
    private String       expectedResult;  // từ Excel (kỳ vọng QC nhập)

    // ── Nhóm DB (mới thêm) ────────────────────────────────
    private DBConfig dbConfig;    // nullable — nếu null thì bỏ qua DB check
    private DBCheck  dbCheck;     // WHERE + ASSERT definitions
    private String   dbResult;    // DB result: PASS | FAIL | SKIP | ERROR
    private boolean  dbPreClean;  // true → DELETE trước khi chạy UI
    private long     snapshotId;  // MAX(id) chụp trước lúc click (cho INSERT)

    public TestCaseRow() {
        this.steps = new ArrayList<>();
        this.snapshotId = -1L;  // -1 = chưa snapshot
    }
}
```

---

## PHẦN 4: EXCEL READER — PARSE CỘT DB TỪ EXCEL

### Tư duy thiết kế ExcelReader

**Vấn đề**: Header columns không có thứ tự cố định — QC có thể đặt cột ở bất kỳ vị trí nào.

**Giải pháp**: Dùng `Map<String, Integer> colMap` (lowercase header → column index) thay vì hardcode index.

```java
// Bước 1: Scan toàn bộ header row → build colMap
Map<String, Integer> colMap = new LinkedHashMap<>();
for (int c = headerRow.getFirstCellNum(); c < headerRow.getLastCellNum(); c++) {
    String header = getCellString(headerRow.getCell(c)).trim().toLowerCase();
    if (!header.isEmpty()) colMap.put(header, c);
    // Ví dụ: colMap["dbtype"] = 16, colMap["wherecol1"] = 25, ...
}

// Bước 2: Helper đọc cell theo header name
private static String getCell(Row row, Map<String, Integer> colMap, String headerKey) {
    Integer idx = colMap.get(headerKey);
    if (idx == null) return "";  // cột không tồn tại → trả về ""
    return getCellString(row.getCell(idx)).trim();
}
```

### Parse DB Config từ row

```java
// Trigger: nếu cột DBType không rỗng → có DB config
String dbTypeStr = getCell(row, colMap, "dbtype");
if (!dbTypeStr.isEmpty()) {

    // ── Parse connection info ──────────────────────────────
    DBConfig dbConfig = new DBConfig();
    dbConfig.setDbType(parseDBType(dbTypeStr));  // "MySQL" → DBType.MYSQL
    dbConfig.setDbUrl(getCell(row, colMap, "dburl"));
    dbConfig.setDbUser(getCell(row, colMap, "dbuser"));
    dbConfig.setDbPass(getCell(row, colMap, "dbpass"));
    dbConfig.setDbName(getCell(row, colMap, "dbname"));
    dbConfig.setDbTable(getCell(row, colMap, "dbtable"));
    dbConfig.setDbAction(parseDBAction(getCell(row, colMap, "dbaction")));

    // TimeWindow: nếu rỗng → giữ default 30s
    String tw = getCell(row, colMap, "timewindow");
    if (!tw.isEmpty()) dbConfig.setTimeWindowSeconds(Integer.parseInt(tw));

    // TimeCol: nếu rỗng → resolveTimeCol() tự chọn theo DBAction
    String timeCol = getCell(row, colMap, "timecol");
    if (!timeCol.isEmpty()) dbConfig.setTimeCol(timeCol);

    // ── Parse WHERE conditions (WhereCol1/WhereVal1 ... WhereCol3/WhereVal3) ──
    DBCheck dbCheck = new DBCheck();
    for (int i = 1; i <= 10; i++) {
        String wCol = getCell(row, colMap, "wherecol" + i);
        String wVal = getCell(row, colMap, "whereval" + i);
        if (!wCol.isEmpty()) dbCheck.addWhere(wCol, wVal);
        // addWhere() bỏ qua nếu col rỗng → không cần if thêm
    }

    // ── Parse ASSERT columns ────────────────────────────────
    for (int i = 1; i <= 10; i++) {
        String aCol = getCell(row, colMap, "assertcol" + i);
        String aVal = getCell(row, colMap, "assertval" + i);
        if (!aCol.isEmpty()) dbCheck.addAssert(aCol, aVal);
    }

    // ── Parse DBPreClean ────────────────────────────────────
    if (dbConfig.isValid()) {
        tc.setDbConfig(dbConfig);
        tc.setDbCheck(dbCheck);
        String preClean = getCell(row, colMap, "dbpreclean");
        // Chấp nhận: YES, TRUE, 1
        tc.setDbPreClean(
            "YES".equalsIgnoreCase(preClean)  ||
            "TRUE".equalsIgnoreCase(preClean) ||
            "1".equals(preClean)
        );
    }
}
```

**Helper parseDBType** — chấp nhận nhiều cách viết khác nhau:

```java
private static DBType parseDBType(String s) {
    switch (s.trim().toUpperCase()) {
        case "MYSQL":                  return DBType.MYSQL;
        case "POSTGRESQL":
        case "POSTGRES":               return DBType.POSTGRESQL;
        case "SQLSERVER":
        case "SQL SERVER":
        case "MSSQL":                  return DBType.SQLSERVER;
        case "ORACLE":                 return DBType.ORACLE;
        default:
            System.err.println("[ExcelReader] Unknown DBType: " + s);
            return DBType.MYSQL;       // fallback
    }
}
```

---

## PHẦN 5: DATABASE CONNECTOR — CORE LOGIC

### 5.1. preClean() — Xóa trước khi INSERT test

**Tư duy**: INSERT test có email UNIQUE. Chạy lần 2 → UNIQUE constraint error.
Giải pháp: Trước khi chạy UI steps, DELETE WHERE email=... → sạch slate.

```java
public static void preClean(DBConfig config, DBCheck check) {
    if (config == null || !config.isValid()) return;
    if (check == null || check.getWhereClauses().isEmpty()) return;

    // Build DELETE SQL từ WHERE conditions
    StringBuilder sql = new StringBuilder("DELETE FROM ")
            .append(config.getDbTable()).append(" WHERE 1=1");
    for (String[] w : check.getWhereClauses()) {
        sql.append(" AND ").append(w[0]).append(" = ?");
    }
    // Ví dụ: DELETE FROM test_users WHERE 1=1 AND email = ?

    System.out.println("[DB] PreClean: " + sql);
    try (Connection conn = connect(config);
         PreparedStatement ps = conn.prepareStatement(sql.toString())) {
        int idx = 1;
        for (String[] w : check.getWhereClauses())
            ps.setString(idx++, w[1]);
        int deleted = ps.executeUpdate();
        System.out.println("[DB] PreClean: deleted " + deleted + " row(s)");
        // deleted=0 → không có row cũ → OK, vẫn tiếp tục
        // deleted=1 → xóa được row cũ → clean slate
    } catch (Exception e) {
        // PreClean fail không dừng test — ghi log và tiếp tục
        System.err.println("[DB] PreClean failed (non-fatal): " + e.getMessage());
    }
}
```

---

### 5.2. snapshotMaxId() — Chụp MAX(id) trước khi INSERT

**Tư duy**: Sau INSERT, DB tạo record với `id = MAX(id) + 1`.
Nếu ta biết MAX(id) TRƯỚC khi click Submit → sau khi click ta query `WHERE id > snapshot`.

```java
public static long snapshotMaxId(DBConfig config) {
    // COALESCE trả về 0 nếu bảng trống (tránh NULL null pointer)
    String sql = "SELECT COALESCE(MAX(id), 0) FROM " + config.getDbTable();
    try (Connection conn = connect(config);
         PreparedStatement ps = conn.prepareStatement(sql);
         ResultSet rs = ps.executeQuery()) {
        if (rs.next()) {
            long maxId = rs.getLong(1);
            System.out.println("[DB] Snapshot MAX(id) = " + maxId);
            return maxId;  // ví dụ: 1050
        }
    } catch (Exception e) {
        // Table không có cột id → return -1 → id filter bị bỏ qua
        System.err.println("[DB] Snapshot failed: " + e.getMessage());
    }
    return -1L;
}
```

---

### 5.3. buildQuery() — Xây SQL theo DBAction

**Đây là hàm phức tạp nhất — cần xử lý 3 chiến lược khác nhau:**

```java
private static String buildQuery(DBConfig config, DBCheck check, long snapshotId) {

    // ── Bước 1: BUILD SELECT columns ──────────────────────────
    // Chỉ SELECT những cột cần ASSERT — tối ưu bandwidth
    StringBuilder cols = new StringBuilder();
    for (String[] a : check.getAssertClauses()) {
        if (cols.length() > 0) cols.append(", ");
        cols.append(a[0]);
    }
    // Ví dụ: "name, role" hoặc "name, email, status"

    // ── Bước 2: BASE SQL ──────────────────────────────────────
    StringBuilder sql = new StringBuilder();
    sql.append("SELECT ").append(cols)
       .append(" FROM ").append(config.getDbTable())
       .append(" WHERE 1=1");
    // WHERE 1=1 là pattern cho phép append AND dễ dàng

    // ── Bước 3: QC's WHERE conditions ─────────────────────────
    // Dùng PreparedStatement (?) tránh SQL injection
    for (String[] w : check.getWhereClauses()) {
        sql.append(" AND ").append(w[0]).append(" = ?");
    }
    // Ví dụ: "... AND email = ?" — value sẽ được bind ở buildPreparedStatement

    // ── Bước 4: DBAction-specific conditions ──────────────────
    DBType   type   = config.getDbType();
    DBAction action = config.getDbAction();

    switch (action) {

        case INSERT:
            // id > snapshot → loại bỏ mọi record cũ trước khi click
            if (snapshotId >= 0) {
                sql.append(" AND id > ").append(snapshotId);
                // Ví dụ: AND id > 1050
            }
            // Time window trên created_at
            sql.append(" AND ").append(config.resolveTimeCol())  // "created_at"
               .append(" >= ").append(nowMinusSeconds(type, config.getTimeWindowSeconds()));
            // MySQL:    AND created_at >= NOW() - INTERVAL 120 SECOND
            // Postgres: AND created_at >= NOW() - INTERVAL '120 seconds'
            sql.append(" ORDER BY ").append(config.resolveTimeCol()).append(" DESC");
            break;

        case UPDATE:
            // Không cần id filter — QC đã WHERE bằng PK/email
            // Chỉ cần time window trên updated_at để confirm record đã được UPDATE
            sql.append(" AND ").append(config.resolveTimeCol())  // "updated_at"
               .append(" >= ").append(nowMinusSeconds(type, config.getTimeWindowSeconds()));
            sql.append(" ORDER BY ").append(config.resolveTimeCol()).append(" DESC");
            break;

        case SELECT:
            // Không time window — WHERE của QC đủ xác định
            // Không ORDER BY — lấy tất cả matching rows
            break;
    }

    // ── Bước 5: LIMIT 1 cho INSERT/UPDATE ─────────────────────
    // Chỉ cần 1 row (row mới nhất)
    if (action != DBAction.SELECT) {
        sql.append(limitOne(type));
        // MySQL/Postgres: " LIMIT 1"
    }

    return sql.toString();
}
```

**SQL examples được build cho từng loại:**

```sql
-- INSERT (MySQL, snapshot=1050, TimeWindow=120, WHERE email, ASSERT name+role):
SELECT name, role
FROM test_users
WHERE 1=1
  AND email = ?                              ← Bind: 'insert.test@testplayright.com'
  AND id > 1050                              ← snapshotId
  AND created_at >= NOW() - INTERVAL 120 SECOND
ORDER BY created_at DESC
LIMIT 1

-- UPDATE (MySQL, WHERE email, ASSERT name):
SELECT name
FROM test_users
WHERE 1=1
  AND email = ?                              ← Bind: 'update.name@testplayright.com'
  AND updated_at >= NOW() - INTERVAL 120 SECOND
ORDER BY updated_at DESC
LIMIT 1

-- SELECT (MySQL, WHERE email, ASSERT name+status):
SELECT name, status
FROM test_users
WHERE 1=1
  AND email = ?                              ← Bind: 'select.basic@testplayright.com'
```

---

### 5.4. nowMinusSeconds() — Multi-DB Time Syntax

**Tư duy**: Mỗi DB có cú pháp khác nhau cho "trừ N giây từ hiện tại".

```java
private static String nowMinusSeconds(DBType type, int seconds) {
    switch (type) {
        case MYSQL:
            return "NOW() - INTERVAL " + seconds + " SECOND";
        case POSTGRESQL:
            return "NOW() - INTERVAL '" + seconds + " seconds'";
        case SQLSERVER:
            return "DATEADD(SECOND, -" + seconds + ", GETDATE())";
        case ORACLE:
            return "SYSDATE - " + seconds + "/86400";
            // Oracle dùng đơn vị ngày: 30 giây = 30/86400 ngày
        default:
            return "NOW() - INTERVAL " + seconds + " SECOND";
    }
}
```

---

### 5.5. buildJdbcUrl() — Build JDBC Connection String

```java
private static String buildJdbcUrl(DBConfig config) {
    String host = config.getDbUrl();   // "localhost:3306"
    String name = config.getDbName();  // "mydb"

    switch (config.getDbType()) {
        case MYSQL:
            // Thêm charset UTF-8 để hỗ trợ tiếng Việt
            return "jdbc:mysql://" + host + "/" + name
                    + "?useUnicode=true&characterEncoding=UTF-8"
                    + "&allowPublicKeyRetrieval=true&useSSL=false"
                    + "&serverTimezone=Asia/Ho_Chi_Minh";

        case POSTGRESQL:
            return "jdbc:postgresql://" + host + "/" + name;

        case SQLSERVER:
            // host format: server:1433
            return "jdbc:sqlserver://" + host
                    + ";databaseName=" + name
                    + ";encrypt=true;trustServerCertificate=true";

        case ORACLE:
            // host format: server:1521/serviceName
            return "jdbc:oracle:thin:@//" + host + "/" + name;
    }
}
```

---

### 5.6. validate() — Chạy query và so sánh kết quả

```java
public static DBValidationResult validate(DBConfig config, DBCheck check, long snapshotId) {

    // Guard: return SKIP nếu không có config hoặc không có assertion
    if (config == null || !config.isValid()) return DBValidationResult.skip();
    if (check == null || !check.hasAsserts()) return DBValidationResult.skip();

    System.out.println("\n[DB] ─────────────────────────────────────");
    System.out.println("[DB] Connecting: " + config);

    try (Connection conn = connect(config)) {
        System.out.println("[DB] Connection OK");

        String query = buildQuery(config, check, snapshotId);
        System.out.println("[DB] Query: " + query);

        try (PreparedStatement ps = buildPreparedStatement(conn, query, config, check, snapshotId);
             ResultSet rs = ps.executeQuery()) {

            // Không tìm thấy dòng nào → rõ ràng là lỗi
            if (!rs.next()) {
                System.out.println("[DB] No rows found matching WHERE conditions");
                return DBValidationResult.error("No rows found matching WHERE conditions");
            }

            // So sánh từng AssertCol
            Map<String, String[]> details = new LinkedHashMap<>();
            boolean allPassed = true;

            for (String[] assertPair : check.getAssertClauses()) {
                String col      = assertPair[0];   // "name"
                String expected = assertPair[1];   // "Nguyễn Văn A"
                String actual;

                try {
                    actual = rs.getString(col);
                    if (actual == null) actual = "";
                } catch (SQLException e) {
                    actual = "COLUMN_NOT_FOUND";  // tên cột sai
                }

                // Trim để tránh lỗi do whitespace
                actual   = actual.trim();
                expected = expected.trim();

                details.put(col, new String[]{expected, actual});

                if (!expected.equals(actual)) {
                    allPassed = false;
                    // Không break → tiếp tục check hết để in ra tất cả diff
                }
            }

            // Tạo result và in chi tiết
            String dbResult = allPassed ? "PASS" : "FAIL";
            DBValidationResult result = new DBValidationResult(dbResult, details, null);
            result.printSummary();
            return result;
        }

    } catch (Exception e) {
        System.err.println("[DB] ERROR: " + e.getMessage());
        return DBValidationResult.error(e.getMessage());
    }
}
```

---

## PHẦN 6: PLAYWRIGHT EXECUTOR — TÍCH HỢP DB VÀO LUỒNG CHẠY

### Luồng đầy đủ của execute()

```java
public void execute(TestCaseRow testCase) {
    try (Playwright playwright = Playwright.create()) {
        Browser browser = playwright.chromium().launch(
                new BrowserType.LaunchOptions().setHeadless(headless));
        Page page = browser.newContext().newPage();

        // ══ BƯỚC 0: PRE-CLEAN ════════════════════════════════════
        // Chỉ chạy nếu DBPreClean=YES trong Excel
        // Mục đích: xóa row cũ trước khi INSERT test → chạy lại được nhiều lần
        if (testCase.isDbPreClean()
                && testCase.getDbConfig() != null
                && testCase.getDbCheck() != null) {
            DatabaseConnector.preClean(testCase.getDbConfig(), testCase.getDbCheck());
            // → DELETE FROM test_users WHERE email = 'insert.test@testplayright.com'
            // → deleted 1 row(s)
        }

        // ══ BƯỚC 1: NAVIGATE ════════════════════════════════════
        page.navigate(testCase.getWebsite());
        page.waitForLoadState();

        // ══ BƯỚC 2: EXECUTE STEPS ═══════════════════════════════
        Locator currentLocator = null;
        for (int i = 0; i < testCase.getSteps().size(); i++) {
            String rawStep = testCase.getSteps().get(i);
            if (rawStep == null || rawStep.trim().isEmpty()) continue;

            ParsedStep parsed = StepParser.parse(rawStep);

            switch (parsed.getType()) {
                case LOCATOR:
                    // "id='name'" → page.locator("#name")
                    currentLocator = resolveLocator(page,
                            parsed.getLocatorStrategy(),
                            parsed.getLocatorValue());
                    // Đợi element visible trước khi thao tác
                    currentLocator.waitFor(new Locator.WaitForOptions()
                            .setState(WaitForSelectorState.VISIBLE)
                            .setTimeout(10000));
                    break;

                case INPUT:
                    // "Nguyễn Văn A" → currentLocator.fill("Nguyễn Văn A")
                    currentLocator.fill(parsed.getInputText());
                    break;

                case ACTION:
                    // ⚡ ĐIỂM QUAN TRỌNG: snapshot TRƯỚC lúc click
                    if (isSubmitAction(parsed)                          // là click/submit
                            && testCase.getDbConfig() != null
                            && testCase.getDbConfig().getDbAction() == DBAction.INSERT
                            && testCase.getSnapshotId() < 0) {         // chưa snapshot
                        long snap = DatabaseConnector.snapshotMaxId(testCase.getDbConfig());
                        testCase.setSnapshotId(snap);
                        // snapshotId = 1050
                        // → DB sẽ INSERT id=1051 khi click xảy ra
                    }
                    executeAction(page, currentLocator, parsed, i + 1);
                    // → currentLocator.click() → form submitted → DB INSERT id=1051
                    break;
            }
        }

        // ══ BƯỚC 3: WAIT FOR NETWORK IDLE ═══════════════════════
        page.waitForLoadState(LoadState.NETWORKIDLE,
                new Page.WaitForLoadStateOptions().setTimeout(10000));

        // ══ BƯỚC 4: VALIDATE UI ══════════════════════════════════
        validateExpectation(page, testCase);
        // ExpectKey=url: page.url().equals(expectValue) → PASS/FAIL
        // ExpectKey=message: page.waitForText(expectValue, timeout=10s) → PASS/FAIL

        // ══ BƯỚC 5: SCREENSHOT ON FAIL ══════════════════════════
        if ("FAIL".equals(testCase.getResult())) {
            takeScreenshot(page, testCase.getRowIndex());
        }

        browser.close();
        // ← Đóng browser TRƯỚC khi validate DB
        // Lý do: giải phóng resource, DB query không cần browser

        // ══ BƯỚC 6: DB VALIDATION ════════════════════════════════
        if (testCase.getDbConfig() != null && testCase.getDbCheck() != null) {
            DBValidationResult dbResult = DatabaseConnector.validate(
                    testCase.getDbConfig(),
                    testCase.getDbCheck(),
                    testCase.getSnapshotId());
            // snapshotId = 1050 (cho INSERT)
            // → Query: SELECT name, role FROM test_users
            //          WHERE email=? AND id > 1050
            //          AND created_at >= NOW() - INTERVAL 120 SECOND
            //          ORDER BY created_at DESC LIMIT 1
            // → Compare: name="Nguyễn Văn A"? role="admin"?
            testCase.setDbResult(dbResult.getDbResult()); // "PASS"
        } else {
            testCase.setDbResult("SKIP"); // không có DB config
        }

    } catch (Exception e) {
        testCase.setActualValue("ERROR: " + e.getMessage());
        testCase.setResult("FAIL");
    }
}
```

**Helper isSubmitAction** — xác định bước nào trigger form submit:

```java
private boolean isSubmitAction(ParsedStep step) {
    if (step.getType() != ParsedStep.StepType.ACTION) return false;
    String a = step.getAction().toLowerCase();
    // click, submit, pressenter, press — các action thường trigger POST request
    return a.equals("click") || a.equals("submit")
            || a.equals("pressenter") || a.equals("press");
}
```

---

## PHẦN 7: EXCEL WRITER — GHI KẾT QUẢ

**Thêm**: Phát hiện và ghi cột `DBResult` với màu riêng.

```java
// Tạo style màu xám cho SKIP (bổ sung vào PASS=xanh, FAIL=đỏ)
CellStyle skipStyle = workbook.createCellStyle();
Font skipFont = workbook.createFont();
skipFont.setColor(IndexedColors.GREY_50_PERCENT.getIndex());
skipStyle.setFont(skipFont);

// Tìm cột DBResult trong header row
int dbResultCol = -1;
for (int c = ...) {
    if (header.equals("dbresult")) dbResultCol = c;
}

// Ghi DBResult cho mỗi test case
if (dbResultCol >= 0) {
    Cell cell = row.createCell(dbResultCol);
    String dbr = tc.getDbResult() != null ? tc.getDbResult() : "SKIP";
    cell.setCellValue(dbr);
    CellStyle style = "PASS".equals(dbr) ? passStyle
            : "SKIP".equals(dbr)         ? skipStyle
            : failStyle;
    cell.setCellStyle(style);
}
```

---

## PHẦN 8: WEB APP DEMO (Node.js/Express)

### Tư duy: Cần trang web thực để test, không mock

**Webapp** là một Express app thật kết nối database thật để:
- Test INSERT: Form tạo user → POST /create → MySQL INSERT
- Test UPDATE: Form sửa user → POST /edit?email=... → MySQL UPDATE
- Test SELECT: Trang list → GET / → hiển thị tất cả users từ DB

### setup.js — Tạo bảng và fixture data

**Tư duy**: Test case UPDATE/SELECT cần dữ liệu sẵn có trong DB.
Tuy nhiên, INSERT test case tự tạo data → không cần fixture cho INSERT.

```javascript
// Tạo bảng với charset utf8mb4 (hỗ trợ tiếng Việt)
await conn.execute(`
    CREATE TABLE IF NOT EXISTS test_users (
      id         INT AUTO_INCREMENT PRIMARY KEY,
      name       VARCHAR(150) NOT NULL,
      email      VARCHAR(150) NOT NULL UNIQUE,
      role       VARCHAR(50)  DEFAULT 'user',
      status     VARCHAR(20)  DEFAULT 'active',
      created_at TIMESTAMP    DEFAULT CURRENT_TIMESTAMP,
      updated_at DATETIME     DEFAULT NULL
      -- KHÔNG dùng ON UPDATE CURRENT_TIMESTAMP
      -- (free MySQL host 5.x không hỗ trợ 2 timestamp columns)
    ) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci
`);

// Xóa sạch data cũ (cả fixture lẫn INSERT test residuals)
await conn.execute("DELETE FROM test_users WHERE email LIKE '%@testplayright.com'");

// Insert 6 fixture rows cho UPDATE và SELECT tests
await conn.execute(`
    INSERT INTO test_users (name, email, role, status) VALUES
      ('Fixture Update Name',   'update.name@testplayright.com',    'user',      'active'),
      ('Fixture Status User',   'update.status@testplayright.com',  'user',      'active'),
      ('Fixture Role User',     'update.role@testplayright.com',    'user',      'active'),
      ('Select Fixture User',   'select.basic@testplayright.com',   'moderator', 'active'),
      ('Select Admin User',     'select.admin@testplayright.com',   'admin',     'active'),
      ('Select Inactive User',  'select.inactive@testplayright.com','user',      'inactive')
`);
```

### server.js — Route quan trọng cho UPDATE

**Vấn đề bộc lộ trong quá trình dev**: Free MySQL host không hỗ trợ
`DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP` → `updated_at` không tự cập nhật.

**Giải pháp**: Server手动 set `updated_at = NOW()` khi UPDATE:

```javascript
// POST /edit?email=... — Update user
app.post('/edit', async (req, res) => {
    const email  = req.query.email;
    const { name, role, status } = req.body;
    const conn = await getDB();

    // Tự đặt updated_at = NOW() (vì DB không auto-update)
    await conn.execute(
        'UPDATE test_users SET name=?, role=?, status=?, updated_at=NOW() WHERE email=?',
        [name, role, status, email]
    );

    // Render page với message "Cập nhật thành công" → UI test check message này
    res.send(page('Đã cập nhật', `
        <div class="alert success" id="success-msg">✅ Cập nhật thành công</div>
        ...
    `));
});
```

---

## PHẦN 9: TOÀN BỘ LUỒNG END-TO-END VỚI DỮ LIỆU THỰC

Ví dụ chạy TC2 (INSERT tiếng Việt, moderator):

```
1. ExcelReader.read("TestCase.xlsx")
   → Row 3: website="http://localhost:3000/create"
            steps=["id='name'", "Nguyễn Văn Test", "id='email'",
                   "viet.name@testplayright.com", "id='role'", "select=moderator",
                   "id='btn-create'", "click"]
            dbConfig=DBConfig[MYSQL @ sql12....:3306/sql12821853 table=test_users action=INSERT]
            dbCheck=DBCheck[where=[email=viet.name@testplayright.com], assert=[name=Nguyễn Văn Test, role=moderator]]
            dbPreClean=true
            snapshotId=-1 (chưa snapshot)

2. PlaywrightExecutor.execute(tc):

   [BƯỚC 0 - PRE-CLEAN]
   → DatabaseConnector.preClean()
   → "DELETE FROM test_users WHERE 1=1 AND email = ?"
   → bind: "viet.name@testplayright.com"
   → deleted 1 row(s)  ← xóa kết quả từ lần chạy trước nếu có

   [BƯỚC 1 - NAVIGATE]
   → page.navigate("http://localhost:3000/create")
   → Page loaded: "Tạo User Mới | TestPlayRight DB Demo"

   [BƯỚC 2 - STEPS]
   Step 1: LOCATOR[id="name"]    → currentLocator = page.locator("#name")
   Step 2: INPUT["Nguyễn Văn Test"] → currentLocator.fill("Nguyễn Văn Test")
   Step 3: LOCATOR[id="email"]   → currentLocator = page.locator("#email")
   Step 4: INPUT["viet.name@testplayright.com"] → fill(...)
   Step 5: LOCATOR[id="role"]    → currentLocator = page.locator("#role")
   Step 6: ACTION[select=moderator] → currentLocator.selectOption("moderator")
   Step 7: LOCATOR[id="btn-create"] → currentLocator = page.locator("#btn-create")
   Step 8: ACTION[click]
     → isSubmitAction=true + INSERT + snapshotId<0
     → DatabaseConnector.snapshotMaxId()
     → "SELECT COALESCE(MAX(id), 0) FROM test_users"
     → MAX(id) = 5   ← lưu vào tc.snapshotId = 5
     → currentLocator.click()
     → Browser POSTs to /create → MySQL: INSERT id=6 name="Nguyễn Văn Test" ...

   [BƯỚC 3 - WAIT NETWORK IDLE]
   → page redirected to "http://localhost:3000/?success=1"

   [BƯỚC 4 - VALIDATE UI]
   → ExpectKey=url, ExpectValue="http://localhost:3000/?success=1"
   → page.url() = "http://localhost:3000/?success=1" → MATCH
   → tc.result = "PASS"

   [BƯỚC 5 - NO SCREENSHOT] (result = PASS → bỏ qua)

   [BƯỚC 6 - DB VALIDATION]
   → DatabaseConnector.validate(config, check, snapshotId=5)
   → buildQuery():
       SELECT name, role
       FROM test_users
       WHERE 1=1
         AND email = ?           ← "viet.name@testplayright.com"
         AND id > 5              ← snapshotId
         AND created_at >= NOW() - INTERVAL 120 SECOND
       ORDER BY created_at DESC
       LIMIT 1
   → Execute: rs.next() = true (row id=6 found)
   → Assert name:
       expected = "Nguyễn Văn Test"
       actual   = "Nguyễn Văn Test"   ← utf8mb4 OK
       → ✓ PASS
   → Assert role:
       expected = "moderator"
       actual   = "moderator"
       → ✓ PASS
   → allPassed=true → dbResult="PASS"
   → tc.dbResult = "PASS"

3. ExcelWriter.writeResults()
   → Row 3: Result="PASS" (xanh), DBResult="PASS" (xanh)
```

---

## PHẦN 10: TIMELINE PHÁT TRIỂN — CÁC QUYẾT ĐỊNH KỸ THUẬT

| Giai đoạn | Quyết định | Lý do |
|-----------|-----------|-------|
| **1. Model** | Tạo `DBConfig`, `DBCheck`, `DBValidationResult` riêng | Separation of concerns — mỗi class 1 trách nhiệm |
| **2. ExcelReader** | Dùng `colMap` thay vì hardcode index | QC có thể đặt cột bất kỳ vị trí |
| **3. Concurrent** | Kết hợp `id > snapshot` + WHERE conditions + Time Window | 3 lớp lọc → gần như không thể nhầm record |
| **4. Multi-DB** | Tách `nowMinusSeconds()` và `limitOne()` theo DBType | Mỗi DB có cú pháp khác nhau |
| **5. Timing** | `snapshotMaxId()` chạy ngay trước click, `validate()` chạy sau khi đóng browser | Minimize khoảng cách giữa snapshot và INSERT; không block browser |
| **6. DBPreClean** | `DELETE WHERE` trước UI test nếu `DBPreClean=YES` | INSERT test idempotent — chạy lại nhiều lần không lỗi |
| **7. MySQL compat** | `DATETIME DEFAULT NULL` thay vì `TIMESTAMP ON UPDATE` | Free MySQL 5.x không hỗ trợ 2 timestamp auto-columns |
| **8. Server update** | `SET updated_at=NOW()` trong UPDATE route | Phải cập nhật thủ công vì DB không auto-update |

---

## PHẦN 11: BẢN ĐỒ FILE → DÒNG CODE (File Reference Map)

> Dùng để truy cập nhanh từng phương thức trong source.

### `DatabaseConnector.java` — [`src/main/java/testplayright/db/DatabaseConnector.java`](file:///c:/TestPlayRight/src/main/java/testplayright/db/DatabaseConnector.java)

| Phương thức | Dòng | Mô tả |
|-------------|------|-------|
| `preClean()` | [L30–L50](file:///c:/TestPlayRight/src/main/java/testplayright/db/DatabaseConnector.java#L30-L50) | DELETE rows trước INSERT test |
| `snapshotMaxId()` | [L56–L72](file:///c:/TestPlayRight/src/main/java/testplayright/db/DatabaseConnector.java#L56-L72) | Lấy MAX(id) trước khi click |
| `validate()` | [L81–L143](file:///c:/TestPlayRight/src/main/java/testplayright/db/DatabaseConnector.java#L81-L143) | Chạy query + so sánh ASSERT |
| `buildQuery()` | [L149–L203](file:///c:/TestPlayRight/src/main/java/testplayright/db/DatabaseConnector.java#L149-L203) | Build SQL theo DBAction |
| `buildPreparedStatement()` | [L205–L216](file:///c:/TestPlayRight/src/main/java/testplayright/db/DatabaseConnector.java#L205-L216) | Bind WHERE params vào PS |
| `nowMinusSeconds()` | [L225–L238](file:///c:/TestPlayRight/src/main/java/testplayright/db/DatabaseConnector.java#L225-L238) | Cú pháp time theo DBType |
| `limitOne()` | [L243–L249](file:///c:/TestPlayRight/src/main/java/testplayright/db/DatabaseConnector.java#L243-L249) | LIMIT 1 / TOP(1) / ROWNUM |
| `connect()` | [L255–L259](file:///c:/TestPlayRight/src/main/java/testplayright/db/DatabaseConnector.java#L255-L259) | Tạo JDBC Connection |
| `buildJdbcUrl()` | [L261–L283](file:///c:/TestPlayRight/src/main/java/testplayright/db/DatabaseConnector.java#L261-L283) | Build JDBC URL theo DBType |

### `ExcelReader.java` — [`src/main/java/testplayright/excel/ExcelReader.java`](file:///c:/TestPlayRight/src/main/java/testplayright/excel/ExcelReader.java)

| Phương thức | Dòng | Mô tả |
|-------------|------|-------|
| `read()` → build colMap | [L37–L48](file:///c:/TestPlayRight/src/main/java/testplayright/excel/ExcelReader.java#L37-L48) | Scan header → Map name→index |
| `read()` → parse steps | [L63–L65](file:///c:/TestPlayRight/src/main/java/testplayright/excel/ExcelReader.java#L63-L65) | Đọc Step columns |
| `read()` → parse DBConfig | [L77–L95](file:///c:/TestPlayRight/src/main/java/testplayright/excel/ExcelReader.java#L77-L95) | Parse DBType, URL, user, pass... |
| `read()` → parse WHERE | [L97–L103](file:///c:/TestPlayRight/src/main/java/testplayright/excel/ExcelReader.java#L97-L103) | Parse WhereCol1-10 |
| `read()` → parse ASSERT | [L105–L110](file:///c:/TestPlayRight/src/main/java/testplayright/excel/ExcelReader.java#L105-L110) | Parse AssertCol1-10 |
| `read()` → parse PreClean | [L112–L118](file:///c:/TestPlayRight/src/main/java/testplayright/excel/ExcelReader.java#L112-L118) | Parse DBPreClean YES/TRUE/1 |
| `getCell()` | [L133–L137](file:///c:/TestPlayRight/src/main/java/testplayright/excel/ExcelReader.java#L133-L137) | Helper đọc cell by header name |
| `parseDBType()` | [L139–L152](file:///c:/TestPlayRight/src/main/java/testplayright/excel/ExcelReader.java#L139-L152) | "MySQL"→enum, "Postgres"→enum |
| `parseDBAction()` | [L154–L160](file:///c:/TestPlayRight/src/main/java/testplayright/excel/ExcelReader.java#L154-L160) | "INSERT"/"UPDATE"/"SELECT"→enum |
| `findHeaderRow()` | [L162–L171](file:///c:/TestPlayRight/src/main/java/testplayright/excel/ExcelReader.java#L162-L171) | Scan tối đa 10 rows tìm "Website" |
| `getCellString()` | [L173–L184](file:///c:/TestPlayRight/src/main/java/testplayright/excel/ExcelReader.java#L173-L184) | Đọc cell bất kể kiểu dữ liệu |

### `ExcelWriter.java` — [`src/main/java/testplayright/excel/ExcelWriter.java`](file:///c:/TestPlayRight/src/main/java/testplayright/excel/ExcelWriter.java)

| Phương thức | Dòng | Mô tả |
|-------------|------|-------|
| `writeResults()` → scan header | [L43–L49](file:///c:/TestPlayRight/src/main/java/testplayright/excel/ExcelWriter.java#L43-L49) | Tìm cột actualKey/Value/Result/DBResult |
| `writeResults()` → styles | [L52–L68](file:///c:/TestPlayRight/src/main/java/testplayright/excel/ExcelWriter.java#L52-L68) | PASS=green, FAIL=red, SKIP=grey |
| `writeResults()` → UI result | [L84–L89](file:///c:/TestPlayRight/src/main/java/testplayright/excel/ExcelWriter.java#L84-L89) | Ghi Result + color |
| `writeResults()` → DBResult | [L92–L100](file:///c:/TestPlayRight/src/main/java/testplayright/excel/ExcelWriter.java#L92-L100) | Ghi DBResult + color |

### `PlaywrightExecutor.java` — [`src/main/java/testplayright/executor/PlaywrightExecutor.java`](file:///c:/TestPlayRight/src/main/java/testplayright/executor/PlaywrightExecutor.java)

| Phương thức | Dòng | Mô tả |
|-------------|------|-------|
| `execute()` → preClean | [L52–L56](file:///c:/TestPlayRight/src/main/java/testplayright/executor/PlaywrightExecutor.java#L52-L56) | Bước 0: DELETE trước INSERT |
| `execute()` → navigate | [L58–L61](file:///c:/TestPlayRight/src/main/java/testplayright/executor/PlaywrightExecutor.java#L58-L61) | Bước 1: mở URL |
| `execute()` → steps loop | [L63–L108](file:///c:/TestPlayRight/src/main/java/testplayright/executor/PlaywrightExecutor.java#L63-L108) | Bước 2: duyệt steps |
| `execute()` → snapshot in ACTION | [L98–L104](file:///c:/TestPlayRight/src/main/java/testplayright/executor/PlaywrightExecutor.java#L98-L104) | Snapshot MAX(id) trước click |
| `execute()` → UI validate | [L116–L127](file:///c:/TestPlayRight/src/main/java/testplayright/executor/PlaywrightExecutor.java#L116-L127) | Bước 4: check URL/message |
| `execute()` → DB validate | [L131–L140](file:///c:/TestPlayRight/src/main/java/testplayright/executor/PlaywrightExecutor.java#L131-L140) | Bước 6: DB validation |
| `resolveLocator()` | [L152–L164](file:///c:/TestPlayRight/src/main/java/testplayright/executor/PlaywrightExecutor.java#L152-L164) | id/name/xpath/css → Locator |
| `isSubmitAction()` | [L170–L174](file:///c:/TestPlayRight/src/main/java/testplayright/executor/PlaywrightExecutor.java#L170-L174) | Detect click/submit/press |
| `executeAction()` | [L179–L238](file:///c:/TestPlayRight/src/main/java/testplayright/executor/PlaywrightExecutor.java#L179-L238) | click/dblclick/clear/hover/wait/select |
| `validateExpectation()` | [L243–L312](file:///c:/TestPlayRight/src/main/java/testplayright/executor/PlaywrightExecutor.java#L243-L312) | url/message/title/locator compare |
| `waitForUrl()` | [L318–L327](file:///c:/TestPlayRight/src/main/java/testplayright/executor/PlaywrightExecutor.java#L318-L327) | Chờ URL match (handle redirect) |
| `waitForText()` | [L333–L355](file:///c:/TestPlayRight/src/main/java/testplayright/executor/PlaywrightExecutor.java#L333-L355) | Tìm text trên trang, fallback body |
| `takeScreenshot()` | [L360–L371](file:///c:/TestPlayRight/src/main/java/testplayright/executor/PlaywrightExecutor.java#L360-L371) | Chụp ảnh khi FAIL |

### `TestCaseRunner.java` — [`src/test/java/testplayright/TestCaseRunner.java`](file:///c:/TestPlayRight/src/test/java/testplayright/TestCaseRunner.java)

| Phương thức | Dòng | Mô tả |
|-------------|------|-------|
| `setup()` `@BeforeSuite` | [L26–L39](file:///c:/TestPlayRight/src/test/java/testplayright/TestCaseRunner.java#L26-L39) | Tạo executor, đọc `-Dheaded` |
| `loadTestCases()` `@DataProvider` | [L41–L59](file:///c:/TestPlayRight/src/test/java/testplayright/TestCaseRunner.java#L41-L59) | ExcelReader.read() → Object\[\]\[\] |
| `runTestCase()` `@Test` | [L61–L81](file:///c:/TestPlayRight/src/test/java/testplayright/TestCaseRunner.java#L61-L81) | executor.execute() → Assert.assertEquals |
| `teardown()` `@AfterSuite` | [L83–L98](file:///c:/TestPlayRight/src/test/java/testplayright/TestCaseRunner.java#L83-L98) | ExcelWriter.writeResults() |

---

## PHẦN 12: CÁC PHẦN CODE CÒN THIẾU (BỔSUNG TỪ WALKTHROUGH)

### 12.1. TestCaseRunner.java — Toàn bộ code

**Tư duy**: TestNG là test framework. `@DataProvider` biến mỗi Excel row thành 1 test case độc lập. `@BeforeSuite` / `@AfterSuite` quản lý lifecycle setup và ghi kết quả.

> 📄 File: [`src/test/java/testplayright/TestCaseRunner.java`](file:///c:/TestPlayRight/src/test/java/testplayright/TestCaseRunner.java) — L1–L100

```java
public class TestCaseRunner {

    private static final String EXCEL_PATH = "TestCase.xlsx";
    private static List<TestCaseRow> allTestCases;
    private static PlaywrightExecutor executor;

    // ── @BeforeSuite: chạy 1 lần trước tất cả test ──────────────────
    // L26–L39
    @BeforeSuite
    public void setup() {
        String screenshotDir = System.getProperty("user.dir") + File.separator + "screenshots";
        new File(screenshotDir).mkdirs();

        // -Dheaded=true → show browser; mặc định headless
        boolean headless = !"true".equals(System.getProperty("headed"));
        executor = new PlaywrightExecutor(headless, screenshotDir);
        System.out.println("[TestNG] Headless: " + headless);
    }

    // ── @DataProvider: đọc Excel → cấp data cho @Test ───────────────
    // L41–L59
    @DataProvider(name = "excelTestCases")
    public Object[][] loadTestCases() throws Exception {
        String path = System.getProperty("user.dir") + File.separator + EXCEL_PATH;
        allTestCases = ExcelReader.read(path);  // parse toàn bộ Excel
        Object[][] data = new Object[allTestCases.size()][1];
        for (int i = 0; i < allTestCases.size(); i++) {
            data[i][0] = allTestCases.get(i);  // mỗi row = 1 TestNG test
        }
        return data;
    }

    // ── @Test: chạy 1 test case ──────────────────────────────────────
    // L61–L81
    @Test(dataProvider = "excelTestCases")
    public void runTestCase(TestCaseRow testCase) {
        executor.execute(testCase);  // Playwright + DB validation

        // testCase.getResult() = "PASS" hoặc "FAIL" (do Executor tính)
        // Assert → nếu FAIL thì TestNG mark test này là FAILED
        Assert.assertEquals(
            testCase.getResult(), "PASS",
            String.format("Row %d | ExpectKey=%s | ExpectValue=%s | ActualValue=%s",
                testCase.getRowIndex() + 1,
                testCase.getExpectKey(), testCase.getExpectValue(),
                testCase.getActualValue())
        );
        // ⚠️ Lưu ý: chỉ UI result quyết định TestNG PASS/FAIL
        // DBResult được ghi vào Excel nhưng không throw AssertionError
    }

    // ── @AfterSuite: ghi kết quả vào Excel ──────────────────────────
    // L83–L98
    @AfterSuite
    public void teardown() {
        if (allTestCases != null && !allTestCases.isEmpty()) {
            String path = System.getProperty("user.dir") + File.separator + EXCEL_PATH;
            String outputPath = ExcelWriter.writeResults(path, allTestCases);
            // Tạo file mới: TestCase_Result_20260401_001234.xlsx
            System.out.println("[TestNG] Results saved: " + outputPath);
        }
    }
}
```

---

### 12.2. ExcelReader — Các helper quan trọng

> 📄 File: [`src/main/java/testplayright/excel/ExcelReader.java`](file:///c:/TestPlayRight/src/main/java/testplayright/excel/ExcelReader.java)

**`findHeaderRow()`** — L162–L171: Scan tìm row có cell "Website" (không hardcode row 0):
```java
private static Row findHeaderRow(Sheet sheet) {
    // Scan tối đa 10 rows đầu (cho phép có title row phía trên)
    for (int r = 0; r <= Math.min(sheet.getLastRowNum(), 10); r++) {
        Row row = sheet.getRow(r);
        if (row == null) continue;
        for (int c = row.getFirstCellNum(); c < row.getLastCellNum(); c++) {
            if (getCellString(row.getCell(c)).trim().equalsIgnoreCase("Website"))
                return row;  // found!
        }
    }
    return null;  // không tìm thấy → IOException được throw ở caller
}
```

**`getCellString()`** — L173–L184: Đọc cell bất kể kiểu dữ liệu POI:
```java
private static String getCellString(Cell cell) {
    if (cell == null) return "";
    switch (cell.getCellType()) {
        case STRING:  return cell.getStringCellValue();
        case NUMERIC:
            // Numeric có thể là số nguyên (id) hoặc số thực
            return String.valueOf((long) cell.getNumericCellValue());
        case BOOLEAN: return String.valueOf(cell.getBooleanCellValue());
        case FORMULA:
            try { return cell.getStringCellValue(); }
            catch (Exception e) { return String.valueOf(cell.getNumericCellValue()); }
        default: return "";
    }
}
```

**`parseDBAction()`** — L154–L160: Default là INSERT:
```java
private static DBAction parseDBAction(String s) {
    switch (s.trim().toUpperCase()) {
        case "UPDATE": return DBAction.UPDATE;
        case "SELECT": return DBAction.SELECT;
        default:       return DBAction.INSERT;  // INSERT là default
        // (cả khi ô rỗng hoặc nhập sai)
    }
}
```

---

### 12.3. DatabaseConnector — Các helper còn thiếu

> 📄 File: [`src/main/java/testplayright/db/DatabaseConnector.java`](file:///c:/TestPlayRight/src/main/java/testplayright/db/DatabaseConnector.java)

**`buildPreparedStatement()`** — L205–L216: Bind WHERE values vào PreparedStatement:
```java
// L205–L216
private static PreparedStatement buildPreparedStatement(Connection conn,
                                                        String sql,
                                                        DBConfig config,
                                                        DBCheck check,
                                                        long snapshotId) throws SQLException {
    PreparedStatement ps = conn.prepareStatement(sql);
    int idx = 1;
    // Bind WHERE params theo đúng thứ tự xuất hiện trong SQL
    for (String[] w : check.getWhereClauses()) {
        ps.setString(idx++, w[1]);
        // Ví dụ: w = ["email", "insert.test@testplayright.com"]
        // → ps.setString(1, "insert.test@testplayright.com")
    }
    // snapshotId đã được embed trực tiếp vào SQL string (không dùng ?)
    return ps;
}
```

**`limitOne()`** — L243–L249: Xử lý LIMIT theo cú pháp từng DB:
```java
// L243–L249
private static String limitOne(DBType type) {
    switch (type) {
        case SQLSERVER:
            return "";  // SQL Server: dùng TOP(1) trong SELECT — xử lý riêng nếu cần
        case ORACLE:
            return "";  // Oracle: dùng ROWNUM <= 1 trong WHERE — xử lý riêng nếu cần
        default:
            return " LIMIT 1";  // MySQL / PostgreSQL
    }
}
```

**`connect()`** — L255–L259: Tạo JDBC Connection từ DBConfig:
```java
// L255–L259
private static Connection connect(DBConfig config) throws SQLException {
    String url = buildJdbcUrl(config);
    System.out.println("[DB] JDBC URL: " + url);
    // DriverManager tự tìm driver phù hợp dựa trên prefix "jdbc:mysql://", "jdbc:postgresql://", v.v.
    return DriverManager.getConnection(url, config.getDbUser(), config.getDbPass());
}
```

---

### 12.4. PlaywrightExecutor — Chi tiết các helper

> 📄 File: [`src/main/java/testplayright/executor/PlaywrightExecutor.java`](file:///c:/TestPlayRight/src/main/java/testplayright/executor/PlaywrightExecutor.java)

**`resolveLocator()`** — L152–L164: Chuyển strategy+value → Playwright Locator:
```java
// L152–L164
private Locator resolveLocator(Page page, String strategy, String value) {
    switch (strategy.toLowerCase()) {
        case "id":    return page.locator("#" + value);          // id="name"  →  #name
        case "name":  return page.locator("[name=\"" + value + "\"]");
        case "type":  return page.locator("[type=\"" + value + "\"]");
        case "class": return page.locator("." + value);
        case "xpath": return page.locator("xpath=" + value);
        case "css":   return page.locator(value);
        default:
            System.out.println("[Executor] Unknown strategy: " + strategy + ", using CSS");
            return page.locator(value);
    }
}
```

**`executeAction()`** — L179–L238: Thực thi action step (click / select / wait / clear...):
```java
// L179–L238
private void executeAction(Page page, Locator locator, ParsedStep step, int stepNum) {
    switch (step.getAction()) {
        case "click":
            locator.click();
            break;
        case "doubleclick":
            locator.dblclick();
            break;
        case "submit":
            locator.click();          // Playwright không có submit() riêng
            break;
        case "clear":
            locator.clear();
            break;
        case "hover":
            locator.hover();
            break;
        case "wait":
            long ms = Long.parseLong(step.getActionParam());
            Thread.sleep(ms);         // step: wait=2000
            break;
        case "select":
            locator.selectOption(step.getActionParam());
            // step: select=admin → selectOption("admin")
            break;
        default:
            System.out.println("[Step " + stepNum + "] Unknown action: " + step.getAction());
    }
}
```

**`validateExpectation()`** — L243–L312: So sánh URL, message, title hoặc element value:
```java
// L243–L312
private void validateExpectation(Page page, TestCaseRow tc) {
    String expectKey   = tc.getExpectKey();
    String expectValue = stripQuotes(tc.getExpectValue());
    tc.setActualKey(expectKey);

    String actualValue = "";
    switch (expectKey.toLowerCase()) {
        case "url":
            // Chờ URL khớp (handle redirect, ví dụ login → home)
            actualValue = waitForUrl(page, expectValue);
            // L318–L327
            break;

        case "message":
            // Chờ text xuất hiện trên trang (toast, alert, paragraph...)
            actualValue = waitForText(page, expectValue, 10000);
            // L333–L355: exact match trước, fallback body.contains()
            break;

        case "title":
            actualValue = page.title();
            break;

        default:
            // Thử parse locator strategy (id="x", name="x"...)
            // Nếu không phải locator → tìm text
            break;
    }

    tc.setActualValue(actualValue.trim());
    tc.setResult(expectValue.equals(actualValue.trim()) ? "PASS" : "FAIL");
}
```

**`waitForText()`** — L333–L355: Tìm text với 2 strategy:
```java
// L333–L355
private String waitForText(Page page, String expectedText, int timeoutMs) {
    try {
        // Strategy 1: exact text element (chính xác hơn, ưu tiên)
        Locator textLocator = page.getByText(expectedText,
            new Page.GetByTextOptions().setExact(true));
        textLocator.waitFor(new Locator.WaitForOptions()
                .setState(WaitForSelectorState.VISIBLE)
                .setTimeout(timeoutMs));
        String found = textLocator.first().textContent();
        if (found != null) return found.trim();
    } catch (Exception e) {
        System.out.println("[Executor] waitForText timeout for: " + expectedText);
    }
    try {
        // Strategy 2: fallback — kiểm tra body.textContent().contains()
        String body = page.locator("body").textContent();
        if (body != null && body.contains(expectedText)) return expectedText;
    } catch (Exception ignored) {}
    return "";  // không tìm thấy
}
```

---

## PHẦN 13: VÍ DỤ TEST CASE CHO TỪNG DB TYPE

### 13.1. INSERT — MySQL (có unicode tiếng Việt)

**Kịch bản**: Form `/create` điền name + email + role → POST to MySQL.

| Cột | Giá trị | Ghi chú |
|-----|---------|---------|
| Website | `http://localhost:3000/create` | |
| Step1 | `id="name"` | Locator |
| Step2 | `Nguyễn Văn Test` | Input — field đang test |
| Step3 | `id="email"` | |
| Step4 | `viet.name@testplayright.com` | Dùng làm WHERE |
| Step5 | `id="role"` | |
| Step6 | `select=moderator` | |
| Step7 | `id="btn-create"` | |
| Step8 | `click` | Tool snapshot MAX(id) tại đây |
| ExpectKey | `url` | |
| ExpectValue | `http://localhost:3000/?success=1` | |
| DBType | `MySQL` | |
| DBURL | `sql12.freesqldatabase.com:3306` | |
| DBUser | `sql12821853` | |
| DBPass | `6jnaZr3usu` | |
| DBName | `sql12821853` | |
| DBTable | `test_users` | |
| DBAction | `INSERT` | |
| TimeWindow | `120` | |
| **DBPreClean** | **YES** | Xóa email cũ → chạy lại được |
| WhereCol1 | `email` | |
| WhereVal1 | `viet.name@testplayright.com` | |
| AssertCol1 | `name` | Field đang test |
| AssertVal1 | `Nguyễn Văn Test` | |
| AssertCol2 | `role` | |
| AssertVal2 | `moderator` | |

**SQL được build:**
```sql
SELECT name, role
FROM test_users
WHERE 1=1
  AND email = ?                                    -- bind: 'viet.name@testplayright.com'
  AND id > 5                                       -- snapshotId
  AND created_at >= NOW() - INTERVAL 120 SECOND
ORDER BY created_at DESC
LIMIT 1
```

---

### 13.2. UPDATE — PostgreSQL

**Kịch bản**: Edit user có `id=5` trên app PostgreSQL, đổi name.

| Cột | Giá trị |
|-----|---------|
| Website | `https://app.company.com/users/5/edit` |
| Step1 | `id="name"` |
| Step2 | `Tên Mới Đã Sửa` |
| Step3 | `id="btn-save"` |
| Step4 | `click` |
| ExpectKey | `message` |
| ExpectValue | `Cập nhật thành công` |
| DBType | `PostgreSQL` |
| DBURL | `db.company.com:5432` |
| DBUser | `appuser` |
| DBPass | `StrongPass123` |
| DBName | `appdb` |
| DBTable | `users` |
| DBAction | `UPDATE` |
| TimeWindow | `60` |
| WhereCol1 | `id` |
| WhereVal1 | `5` |
| AssertCol1 | `name` |
| AssertVal1 | `Tên Mới Đã Sửa` |

**SQL được build (PostgreSQL):**
```sql
SELECT name
FROM users
WHERE 1=1
  AND id = ?                                      -- bind: '5'
  AND updated_at >= NOW() - INTERVAL '60 seconds'
ORDER BY updated_at DESC
LIMIT 1
```

---

### 13.3. SELECT — SQL Server (kiểm tra session sau login)

**Kịch bản**: Sau khi login, kiểm tra DB có tạo session record không.

| Cột | Giá trị |
|-----|---------|
| DBType | `SQLServer` |
| DBURL | `192.168.1.100:1433` |
| DBUser | `sa` |
| DBPass | `SqlPass@123` |
| DBName | `AppDB` |
| DBTable | `user_sessions` |
| DBAction | `SELECT` |
| WhereCol1 | `username` |
| WhereVal1 | `admin123` |
| AssertCol1 | `is_active` |
| AssertVal1 | `1` |
| AssertCol2 | `session_type` |
| AssertVal2 | `WEB` |

**SQL được build (SQL Server):**
```sql
SELECT is_active, session_type
FROM user_sessions
WHERE 1=1
  AND username = ?                               -- bind: 'admin123'
-- Không LIMIT (SELECT action), không time window
```

---

## PHẦN 14: TROUBLESHOOTING

> Từ kinh nghiệm thực tế khi build và test tính năng này.

| Triệu chứng | Nguyên nhân | Cách fix |
|-------------|-------------|---------|
| `ERROR: No rows found` (INSERT) | TimeWindow quá nhỏ / DB host chậm | Tăng `TimeWindow` lên `120` |
| `ERROR: No rows found` (INSERT) | Email đã tồn tại → INSERT bị UNIQUE error | Đặt `DBPreClean=YES` |
| `ERROR: No rows found` (INSERT) | WHERE quá chặt → lọc sai record | Bỏ bớt WhereCol hoặc dùng email làm WHERE |
| `ERROR: No rows found` (UPDATE) | Bảng không có `updated_at` | Set `TimeCol=modified_at` hoặc dùng `DBAction=SELECT` |
| `ERROR: No rows found` (UPDATE) | WhereCol1 sai (id, email sai chính tả) | Verify data trong DB bằng DBeaver |
| `COLUMN_NOT_FOUND` cho AssertCol | Tên cột sai (case-sensitive trên Postgres/Oracle) | Kiểm tra tên cột đúng chữ hoa/thường |
| `DBResult=SKIP` | Cột `DBType` rỗng trong Excel | Điền `MySQL` (hoặc loại DB tương ứng) |
| DB kết nối timeout | DBURL sai hoặc firewall block | Test kết nối bằng DBeaver/MySQL Workbench trước |
| Tiếng Việt bị `???` trong DB | JDBC thiếu `useUnicode=true&characterEncoding=UTF-8` | Đã fix trong `buildJdbcUrl()` cho MySQL |
| `Specified key was too long` khi tạo bảng | `VARCHAR(200) UNIQUE` với utf8mb4 = 800 bytes > 767 giới hạn | Dùng `VARCHAR(150)` (150×4=600 bytes) |
| `ON UPDATE CURRENT_TIMESTAMP` lỗi | Free MySQL 5.x chỉ cho phép 1 TIMESTAMP auto-column | Dùng `DATETIME DEFAULT NULL`, server tự `SET updated_at=NOW()` |
| `Snapshot = -1` | Bảng không có cột `id` | Dùng `DBAction=SELECT` hoặc thêm cột id vào bảng |

---

## PHẦN 15: TÓM TẮT LUỒNG CHẠY ĐẦY ĐỦ (UPDATED)

```
┌─────────────────────────────────────────────────────────────────────┐
│  gradlew test -Dheaded=true                                         │
└──────────────────────────┬──────────────────────────────────────────┘
                           │
                    @BeforeSuite                     TestCaseRunner.java L26
                    setup() → new PlaywrightExecutor(headless, screenshotDir)
                           │
                    @DataProvider                    TestCaseRunner.java L41
                    ExcelReader.read("TestCase.xlsx")
                    → build colMap từ header row      ExcelReader.java L37
                    → parse mỗi row → TestCaseRow
                      ├─ website, steps, expectKey/Value
                      ├─ DBConfig (nếu DBType không rỗng)
                      ├─ DBCheck (WHERE + ASSERT)
                      └─ dbPreClean, snapshotId=-1
                           │
              ┌────────────┴──────────────────┐
              │  @Test(dataProvider)          │   ← Mỗi row = 1 TestNG test
              │  runTestCase(TestCaseRow tc)  │   TestCaseRunner.java L61
              └────────────┬──────────────────┘
                           │
                    executor.execute(tc)             PlaywrightExecutor.java L39
                           │
              ╔════════════╧═══════════════════╗
              ║  BƯỚC 0: DBPreClean?           ║   L52–L56
              ║  → DELETE FROM table WHERE ... ║   DatabaseConnector.java L30
              ╠════════════╤═══════════════════╣
              ║  BƯỚC 1: navigate(website)     ║   L58–L61
              ╠════════════╪═══════════════════╣
              ║  BƯỚC 2: for each step:        ║   L63–L108
              ║  ├─ LOCATOR → resolveLocator() ║   L152
              ║  ├─ INPUT  → locator.fill()    ║
              ║  └─ ACTION → executeAction()   ║   L179
              ║      (INSERT only):            ║
              ║      snapshotMaxId() trước     ║   L98–L104
              ║      click()                   ║   DatabaseConnector.java L56
              ╠════════════╪═══════════════════╣
              ║  BƯỚC 3: waitNetworkIdle       ║   L110–L114
              ╠════════════╪═══════════════════╣
              ║  BƯỚC 4: validateExpectation() ║   L116–L127
              ║  ├─ url   → waitForUrl()       ║   L318
              ║  └─ message → waitForText()    ║   L333
              ║  → tc.result = PASS / FAIL     ║
              ╠════════════╪═══════════════════╣
              ║  BƯỚC 5: FAIL? takeScreenshot  ║   L119–L122
              ╠════════════╪═══════════════════╣
              ║  BƯỚC 6: browser.close()       ║   L128
              ╠════════════╪═══════════════════╣
              ║  BƯỚC 7: DB validate()         ║   L131–L140
              ║  → connect() → JDBC            ║   DatabaseConnector.java L255
              ║  → buildQuery() → SQL          ║   L149
              ║  → buildPreparedStatement()    ║   L205
              ║  → rs.next() → compare ASSERT  ║   L113–L131
              ║  → tc.dbResult = PASS/FAIL     ║
              ╚════════════╧═══════════════════╝
                           │
              Assert.assertEquals(result, "PASS") TestCaseRunner.java L80
                           │ (FAIL → TestNG marks test FAILED)
                    @AfterSuite                      TestCaseRunner.java L83
                    ExcelWriter.writeResults()
                    → Ghi Result (màu) + DBResult   ExcelWriter.java L84, L92
                    → Tạo TestCase_Result_*.xlsx
```

