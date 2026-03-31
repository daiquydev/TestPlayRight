# 📘 Hướng Dẫn Đầy Đủ: Database Validation trong TestPlayRight

> Tài liệu này giải thích **tư duy thiết kế**, **luồng code chi tiết**, và **cách viết TestCase** cho tính năng kết nối và kiểm tra database.

---

## PHẦN 1: TƯ DUY THIẾT KẾ

### Bài toán gốc
Sau khi UI test click "Submit" form → data được lưu xuống DB. Ta cần tự động kiểm tra:
1. Data có được lưu không?
2. Giá trị có đúng không (có bị encoding sai, bị truncate, bị transform không)?

### Thách thức: Làm thế nào tìm đúng dòng data?

| Thao tác | Vấn đề | Giải pháp |
|----------|--------|-----------|
| **INSERT** | Không biết [id](file:///c:/TestPlayRight/src/main/java/testplayright/model/DBConfig.java#65-70) mới sẽ là bao nhiêu | Snapshot `MAX(id)` TRƯỚC khi click → query `WHERE id > snapshot` |
| **UPDATE** | Phải WHERE đúng record | QC biết đang sửa record nào → WHERE bằng PK (`id=5`) |
| **SELECT** | Không cần dò dòng mới | WHERE thuần túy |

### Nguyên tắc then chốt
> **Không dùng field đang test làm WHERE** — nếu field đó sai thì WHERE sẽ không tìm được dòng.
> **Dùng field KHÔNG đang test (dropdown, PK...) làm WHERE**.

---

## PHẦN 2: KIẾN TRÚC CODE

```
Excel (TestCase.xlsx)
      │
      ▼
ExcelReader.java ──────────────────────► DBConfig (loại DB, URL, user...)
      │                                  DBCheck  (WHERE + ASSERT columns)
      │                                  TestCaseRow (chứa cả UItest + DB info)
      ▼
PlaywrightExecutor.java
      │
      ├─► [Chạy UI steps: navigate, fill, click]
      │         │
      │         └─► Trước step "click" (INSERT only):
      │               DatabaseConnector.snapshotMaxId() → lưu vào TestCaseRow.snapshotId
      │
      ├─► [UI Validation: waitForURL / waitForText]
      │
      └─► [DB Validation]:
            DatabaseConnector.validate(config, check, snapshotId)
                  │
                  ├─► connect() → JDBC URL theo DBType
                  ├─► buildQuery() → SQL theo DBAction
                  ├─► Execute query → lấy 1 dòng
                  └─► So sánh từng AssertCol vs AssertVal
                              │
                              └─► DBValidationResult (PASS/FAIL/SKIP/ERROR)
                                        │
                                        └─► ExcelWriter ghi cột DBResult
```

---

## PHẦN 3: GIẢI THÍCH TỪNG CLASS VÀ CODE

### 3.1. DBConfig.java — Cấu hình kết nối DB

**Tư duy:** Cần biết loại DB để dùng đúng JDBC driver và đúng cú pháp SQL. Cần biết [DBAction](file:///c:/TestPlayRight/src/main/java/testplayright/excel/ExcelReader.java#152-159) để quyết định chiến lược tìm dòng. [resolveTimeCol()](file:///c:/TestPlayRight/src/main/java/testplayright/model/DBConfig.java#55-64) tự động chọn `created_at` hay `updated_at` theo action.

```java
public class DBConfig {

    // Enum hai loại quan trọng nhất
    public enum DBType   { MYSQL, POSTGRESQL, SQLSERVER, ORACLE }
    public enum DBAction { INSERT, UPDATE, SELECT }

    private DBType dbType;
    private String dbUrl;    // host:port (vd: localhost:3306)
    private String dbUser;
    private String dbPass;
    private String dbName;   // tên database/schema
    private String dbTable;  // tên bảng cần check
    private DBAction dbAction;
    private int timeWindowSeconds = 30;  // mặc định 30 giây
    private String timeCol;  // null = tự động chọn theo dbAction

    // Logic thông minh: INSERT → "created_at", UPDATE → "updated_at"
    // Nếu QC set TimeCol thì dùng tên đó thay thế
    public String resolveTimeCol() {
        if (timeCol != null && !timeCol.isEmpty()) return timeCol;
        if (dbAction == DBAction.UPDATE) return "updated_at";
        return "created_at";
    }

    // Validate trước khi connect — tránh NullPointerException
    public boolean isValid() {
        return dbType != null && dbUrl != null && !dbUrl.isEmpty()
                && dbUser != null && dbTable != null && !dbTable.isEmpty()
                && dbAction != null;
    }
}
```

---

### 3.2. DBCheck.java — Điều kiện WHERE và ASSERT

**Tư duy:** Tách riêng 2 nhóm:
- **WHERE**: để tìm đúng dòng (field không đang test)
- **ASSERT**: để kiểm tra giá trị (field đang test)

Lưu dạng `List<String[]>` để dễ iterate và build SQL.

```java
public class DBCheck {

    // WHERE: [[col, val], [col, val], ...]
    // Ví dụ: [["role", "admin"], ["status", "active"]]
    private final List<String[]> whereClauses = new ArrayList<>();

    // ASSERT: [[col, expectedVal], [col, expectedVal], ...]
    // Ví dụ: [["name", "Nguyễn Văn A"], ["email", "a@gmail.com"]]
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
}
```

---

### 3.3. ExcelReader.java — Parse cột DB từ Excel

**Tư duy:** Dùng `Map<String, Integer> colMap` (lowercase header → column index) thay vì hardcode index. Cho phép QC đặt cột theo thứ tự bất kỳ.

Dynamic parse `WhereCol1`...`WhereCol10` và `AssertCol1`...`AssertCol10`.

```java
// Bước 1: Build colMap từ header row
Map<String, Integer> colMap = new LinkedHashMap<>();
for (int c = headerRow.getFirstCellNum(); c < headerRow.getLastCellNum(); c++) {
    String header = getCellString(headerRow.getCell(c)).trim().toLowerCase();
    if (!header.isEmpty()) colMap.put(header, c);
    // header "wherecol1" → colMap["wherecol1"] = 18
}

// Bước 2: Với mỗi data row, check DBType có không
String dbTypeStr = getCell(row, colMap, "dbtype");
if (!dbTypeStr.isEmpty()) {  // có DB config → parse tiếp

    DBConfig dbConfig = new DBConfig();
    dbConfig.setDbType(parseDBType(dbTypeStr));   // "MySQL" → DBType.MYSQL
    dbConfig.setDbUrl(getCell(row, colMap, "dburl"));
    dbConfig.setDbUser(getCell(row, colMap, "dbuser"));
    dbConfig.setDbPass(getCell(row, colMap, "dbpass"));
    dbConfig.setDbName(getCell(row, colMap, "dbname"));
    dbConfig.setDbTable(getCell(row, colMap, "dbtable"));
    dbConfig.setDbAction(parseDBAction(getCell(row, colMap, "dbaction")));

    // Parse TimeWindow (nếu rỗng → giữ default 30)
    String tw = getCell(row, colMap, "timewindow");
    if (!tw.isEmpty()) dbConfig.setTimeWindowSeconds(Integer.parseInt(tw));

    // Parse TimeCol (nếu rỗng → resolveTimeCol() sẽ tự chọn)
    String timeCol = getCell(row, colMap, "timecol");
    if (!timeCol.isEmpty()) dbConfig.setTimeCol(timeCol);

    // Bước 3: Parse WHERE conditions (WhereCol1/WhereVal1 ... WhereCol10/WhereVal10)
    DBCheck dbCheck = new DBCheck();
    for (int i = 1; i <= 10; i++) {
        String wCol = getCell(row, colMap, "wherecol" + i);
        String wVal = getCell(row, colMap, "whereval" + i);
        if (!wCol.isEmpty()) dbCheck.addWhere(wCol, wVal);
        // addWhere tự bỏ qua nếu col rỗng → không cần check thêm
    }

    // Bước 4: Parse ASSERT columns
    for (int i = 1; i <= 10; i++) {
        String aCol = getCell(row, colMap, "assertcol" + i);
        String aVal = getCell(row, colMap, "assertval" + i);
        if (!aCol.isEmpty()) dbCheck.addAssert(aCol, aVal);
    }

    // Bước 5: Gán vào TestCaseRow nếu config hợp lệ
    if (dbConfig.isValid()) {
        tc.setDbConfig(dbConfig);
        tc.setDbCheck(dbCheck);
    }
}
```

**Helper [parseDBType](file:///c:/TestPlayRight/src/main/java/testplayright/excel/ExcelReader.java#137-151)** — chấp nhận nhiều cách viết tên DB:
```java
private static DBType parseDBType(String s) {
    switch (s.trim().toUpperCase()) {
        case "MYSQL":       return DBType.MYSQL;
        case "POSTGRESQL":
        case "POSTGRES":    return DBType.POSTGRESQL;  // QC có thể viết ngắn
        case "SQLSERVER":
        case "SQL SERVER":
        case "MSSQL":       return DBType.SQLSERVER;
        case "ORACLE":      return DBType.ORACLE;
        default:            return DBType.MYSQL;        // fallback
    }
}
```

---

### 3.4. PlaywrightExecutor.java — Tích hợp snapshot + validate

**Tư duy:**
- Snapshot MAX(id) phải chạy **ngay trước** step click (không phải trước toàn bộ steps) vì cần minimize khoảng thời gian giữa snapshot và insert thực tế.
- DB validation chạy **sau khi đóng browser** để không giữ browser resource trong khi đợi DB.

```java
// Trong vòng lặp steps:
case ACTION:
    // Cho INSERT: snapshot ngay trước click đầu tiên
    if (isSubmitAction(parsed)              // là click/submit
            && testCase.getDbConfig() != null
            && testCase.getDbConfig().getDbAction() == DBAction.INSERT
            && testCase.getSnapshotId() < 0) {  // chưa snapshot lần nào
        long snap = DatabaseConnector.snapshotMaxId(testCase.getDbConfig());
        testCase.setSnapshotId(snap);
        // Lúc này: snapshotId = MAX(id) hiện tại, ví dụ 1050
        // Sau khi click → DB sẽ INSERT id=1051
        // Query sau đó: WHERE id > 1050 → chắc chắn lấy đúng dòng 1051
    }
    executeAction(page, currentLocator, parsed, i + 1);
    break;

// ------- Sau khi browser đóng: -------

// DB Validation
if (testCase.getDbConfig() != null && testCase.getDbCheck() != null) {
    DBValidationResult dbResult = DatabaseConnector.validate(
            testCase.getDbConfig(),
            testCase.getDbCheck(),
            testCase.getSnapshotId());    // -1 nếu không phải INSERT
    testCase.setDbResult(dbResult.getDbResult()); // "PASS" / "FAIL" / "ERROR"
} else {
    testCase.setDbResult("SKIP"); // không có DB config → bỏ qua
}
```

**Helper [isSubmitAction](file:///c:/TestPlayRight/src/main/java/testplayright/executor/PlaywrightExecutor.java#160-169)** — xác định bước nào là "click submit":
```java
private boolean isSubmitAction(ParsedStep step) {
    if (step.getType() != ParsedStep.StepType.ACTION) return false;
    String a = step.getAction().toLowerCase();
    // click, submit, pressenter, press — đây là các action thường trigger form submit
    return a.equals("click") || a.equals("submit")
            || a.equals("pressenter") || a.equals("press");
}
```

---

### 3.5. DatabaseConnector.java — JDBC Core

#### Bước A: snapshotMaxId (chỉ cho INSERT)

```java
public static long snapshotMaxId(DBConfig config) {
    // COALESCE trả về 0 nếu bảng trống (tránh NULL)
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
        System.err.println("[DB] Snapshot failed: " + e.getMessage());
    }
    return -1L;  // -1 = báo hiệu không snapshot được → bỏ qua id > filter
}
```

#### Bước B: buildQuery — Xây dựng SQL theo DBAction

```java
private static String buildQuery(DBConfig config, DBCheck check, long snapshotId) {

    // 1. Xây dựng danh sách cột SELECT (chỉ lấy những cột cần ASSERT)
    //    Ví dụ: assertClauses = [["name","X"],["email","Y"]]
    //    → cols = "name, email"
    StringBuilder cols = new StringBuilder();
    for (String[] a : check.getAssertClauses()) {
        if (cols.length() > 0) cols.append(", ");
        cols.append(a[0]);
    }

    // 2. Base query
    StringBuilder sql = new StringBuilder();
    sql.append("SELECT ").append(cols)
       .append(" FROM ").append(config.getDbTable())
       .append(" WHERE 1=1");  // 1=1 để dễ append AND sau này

    // 3. WHERE conditions từ QC (dùng ? để tránh SQL injection)
    for (String[] w : check.getWhereClauses()) {
        sql.append(" AND ").append(w[0]).append(" = ?");
        // Giá trị thực sẽ được set trong buildPreparedStatement
    }

    // 4. Điều kiện riêng theo DBAction
    switch (config.getDbAction()) {
        case INSERT:
            // id > snapshot → loại bỏ record cũ hơn
            if (snapshotId >= 0) {
                sql.append(" AND id > ").append(snapshotId);
            }
            // created_at >= NOW() - INTERVAL 30 SECOND
            sql.append(" AND ").append(config.resolveTimeCol())
               .append(" >= ").append(nowMinusSeconds(type, config.getTimeWindowSeconds()));
            sql.append(" ORDER BY ").append(config.resolveTimeCol()).append(" DESC");
            // Kết quả: lấy dòng mới nhất sau snapshot
            break;

        case UPDATE:
            // updated_at >= NOW() - INTERVAL 30 SECOND
            // QC đã set WHERE id=5 → chỉ cần time window để confirm record đã update
            sql.append(" AND ").append(config.resolveTimeCol())  // → "updated_at"
               .append(" >= ").append(nowMinusSeconds(type, config.getTimeWindowSeconds()));
            sql.append(" ORDER BY ").append(config.resolveTimeCol()).append(" DESC");
            break;

        case SELECT:
            // Không cần time window — WHERE của QC đã đủ xác định
            break;
    }

    // 5. LIMIT 1 (chỉ lấy 1 dòng cho INSERT/UPDATE)
    if (config.getDbAction() != DBAction.SELECT) {
        sql.append(limitOne(type));  // " LIMIT 1" cho MySQL/PostgreSQL
    }

    return sql.toString();
}
```

**Ví dụ SQL được build cho INSERT (MySQL):**
```sql
SELECT name, email
FROM users
WHERE 1=1
  AND role = ?              ← WhereCol1 (? = "admin")
  AND status = ?            ← WhereCol2 (? = "active")
  AND id > 1050             ← snapshot
  AND created_at >= NOW() - INTERVAL 30 SECOND
ORDER BY created_at DESC
LIMIT 1
```

#### Bước C: validate — Chạy query và so sánh

```java
public static DBValidationResult validate(DBConfig config, DBCheck check, long snapshotId) {

    // Guard: bỏ qua nếu không có config hoặc không có assert
    if (config == null || !config.isValid()) return DBValidationResult.skip();
    if (check == null || !check.hasAsserts()) return DBValidationResult.skip();

    try (Connection conn = connect(config)) {

        String query = buildQuery(config, check, snapshotId);
        System.out.println("[DB] Query: " + query);

        try (PreparedStatement ps = buildPreparedStatement(conn, query, config, check, snapshotId);
             ResultSet rs = ps.executeQuery()) {

            // Không tìm thấy dòng nào → fail rõ ràng
            if (!rs.next()) {
                return DBValidationResult.error("No rows found matching WHERE conditions");
            }

            // Duyệt từng AssertCol và so sánh
            Map<String, String[]> details = new LinkedHashMap<>();
            boolean allPassed = true;

            for (String[] assertPair : check.getAssertClauses()) {
                String col      = assertPair[0];  // "name"
                String expected = assertPair[1];  // "Nguyễn Văn A"
                String actual   = rs.getString(col); // lấy từ DB

                if (actual == null) actual = "";
                actual   = actual.trim();
                expected = expected.trim();

                details.put(col, new String[]{expected, actual});

                if (!expected.equals(actual)) allPassed = false;
                // Ví dụ: expected="Nguyễn Văn A", actual="NguyenVanA" → FAIL
            }

            String dbResult = allPassed ? "PASS" : "FAIL";
            return new DBValidationResult(dbResult, details, null);
        }

    } catch (Exception e) {
        return DBValidationResult.error(e.getMessage());
    }
}
```

#### Bước D: buildJdbcUrl — JDBC URL theo từng DB

```java
private static String buildJdbcUrl(DBConfig config) {
    String host = config.getDbUrl();  // "localhost:3306"
    String name = config.getDbName(); // "mydb"
    switch (config.getDbType()) {
        case MYSQL:
            // Thêm encoding UTF-8 cho tiếng Việt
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

## PHẦN 4: CÁCH VIẾT TESTCASE TRONG EXCEL

### Cấu trúc đầy đủ các cột DB (thêm sau cột StepN)

```
| DBType | DBURL | DBUser | DBPass | DBName | DBTable | DBAction | TimeWindow | TimeCol
| WhereCol1 | WhereVal1 | WhereCol2 | WhereVal2 | ... WhereCol10 | WhereVal10
| AssertCol1 | AssertVal1 | AssertCol2 | AssertVal2 | ... AssertCol10 | AssertVal10
| DBResult
```

---

### Ví dụ 1: INSERT — Tạo user mới, kiểm tra name được lưu đúng (MySQL)

**Kịch bản:** Form có `name` (free text) + `role` dropdown (chọn admin). Test xem DB có lưu đúng name không.

| Cột | Giá trị | Giải thích |
|-----|---------|------------|
| Step1 | `id="username"` | Locator cho field username |
| Step2 | `admin_test` | Nhập username |
| Step3 | `id="name"` | Locator cho field name ← **đang test** |
| Step4 | `Nguyễn Văn A` | Nhập name |
| Step5 | `id="role"` | Locator cho dropdown role |
| Step6 | `select=admin` | Chọn admin ← **sẽ dùng làm WHERE** |
| Step7 | `id="btn-submit"` | Locator nút Submit |
| Step8 | `click` | Click → tool snapshot MAX(id) TRƯỚC bước này |
| ExpectKey | `url` | |
| ExpectValue | `https://app.com/users` | |
| **DBType** | **MySQL** | |
| **DBURL** | **localhost:3306** | |
| **DBUser** | **root** | |
| **DBPass** | **password** | |
| **DBName** | **mydb** | |
| **DBTable** | **users** | |
| **DBAction** | **INSERT** | snapshot MAX(id) trước click |
| **TimeWindow** | **30** | Trong 30 giây gần nhất |
| **WhereCol1** | **role** | Dùng role làm WHERE (không test role) |
| **WhereVal1** | **admin** | |
| **AssertCol1** | **name** | Kiểm tra cột name ← field đang test |
| **AssertVal1** | **Nguyễn Văn A** | Giá trị mong đợi |
| **AssertCol2** | **username** | Kiểm tra thêm username |
| **AssertVal2** | **admin_test** | |

**Query tool tự tạo:**
```sql
SELECT name, username
FROM users
WHERE 1=1
  AND role = 'admin'
  AND id > 1050           -- snapshotId
  AND created_at >= NOW() - INTERVAL 30 SECOND
ORDER BY created_at DESC
LIMIT 1
```

**Console log khi chạy:**
```
[DB] Snapshot MAX(id) = 1050 from users
[DB] Query: SELECT name, username FROM users WHERE 1=1 AND role = ? AND id > 1050 AND created_at >= NOW() - INTERVAL 30 SECOND ORDER BY created_at DESC LIMIT 1
[DB] Assert name       | expected="Nguyễn Văn A" actual="Nguyễn Văn A" | ✓ PASS
[DB] Assert username   | expected="admin_test"   actual="admin_test"   | ✓ PASS
[DB] DBResult: PASS
```

---

### Ví dụ 2: UPDATE — Sửa tên user, kiểm tra DB cập nhật đúng (PostgreSQL)

**Kịch bản:** QC mở trang `/users/5/edit`, sửa name. WHERE bằng `id=5` (biết chắc đang sửa record nào).

| Cột | Giá trị |
|-----|---------|
| Website | `https://app.com/users/5/edit` |
| Step1 | `id="name"` |
| Step2 | `Tên Mới Đã Sửa` |
| Step3 | `id="btn-save"` |
| Step4 | `click` |
| ExpectKey | `message` |
| ExpectValue | `Cập nhật thành công` |
| **DBAction** | **UPDATE** |
| **DBType** | **PostgreSQL** |
| **DBURL** | **localhost:5432** |
| **DBUser** | **postgres** |
| **DBPass** | **pass** |
| **DBName** | **appdb** |
| **DBTable** | **users** |
| **WhereCol1** | **id** | PK của record đang sửa |
| **WhereVal1** | **5** | |
| **AssertCol1** | **name** | |
| **AssertVal1** | **Tên Mới Đã Sửa** | |

**Query tool tự tạo:**
```sql
SELECT name
FROM users
WHERE 1=1
  AND id = '5'
  AND updated_at >= NOW() - INTERVAL '30 seconds'
ORDER BY updated_at DESC
LIMIT 1
```

> **Lưu ý:** WHERE `id='5'` đủ xác định chính xác 1 record, không bị ảnh hưởng concurrent users.

---

### Ví dụ 3: SELECT — Kiểm tra trạng thái sau login (SQL Server)

**Kịch bản:** Sau khi login, kiểm tra bảng `user_sessions` có record active không.

| Cột | Giá trị |
|-----|---------|
| DBAction | **SELECT** |
| DBType | **SQLServer** |
| DBURL | **192.168.1.100:1433** |
| DBUser | **sa** |
| DBPass | **SqlPass@123** |
| DBName | **AppDB** |
| DBTable | **user_sessions** |
| WhereCol1 | **username** |
| WhereVal1 | **admin123** |
| AssertCol1 | **is_active** |
| AssertVal1 | **1** |
| AssertCol2 | **session_type** |
| AssertVal2 | **WEB** |

**Query tool tự tạo:**
```sql
SELECT is_active, session_type
FROM user_sessions
WHERE 1=1
  AND username = 'admin123'
-- Không có LIMIT vì SELECT action, lấy tất cả matching rows
```

---

## PHẦN 5: TROUBLESHOOTING

| Triệu chứng | Nguyên nhân | Cách fix |
|-------------|-------------|----------|
| `DBResult = ERROR: No rows found` (INSERT) | Snapshot hoạt động nhưng trong 30s có record khác cùng WHERE | Thêm WhereCol cụ thể hơn hoặc tăng TimeWindow |
| `DBResult = ERROR: No rows found` (UPDATE) | `updated_at` không có trong bảng | Set `TimeCol=modified_date` hoặc bỏ qua time window bằng cách dùng `DBAction=SELECT` |
| `COLUMN_NOT_FOUND` | Tên `AssertCol` hoặc `WhereCol` sai (case-sensitive trên PostgreSQL/Oracle) | Kiểm tra tên cột chính xác trong DB |
| `Connection refused` | Sai `DBURL`, DB chưa chạy, firewall Block | Test kết nối bằng DBeaver/SSMS trước |
| Snapshot = -1 | Bảng không có cột [id](file:///c:/TestPlayRight/src/main/java/testplayright/model/DBConfig.java#65-70) | Dùng `DBAction=SELECT` với WHERE cụ thể, hoặc đặt cột khác làm WHERE |
| `DBResult = SKIP` | Cột [DBType](file:///c:/TestPlayRight/src/main/java/testplayright/excel/ExcelReader.java#137-151) rỗng trong Excel | Điền `DBType=MySQL` (hoặc loại DB của bạn) |

---

## PHẦN 6: TÓM TẮT LUỒNG CHẠY ĐẦY ĐỦ

```
1. ExcelReader.read("TestCase.xlsx")
   └─ Parse mỗi row → TestCaseRow { ..., dbConfig=DBConfig{MySQL, INSERT}, dbCheck=DBCheck{where=[role=admin], assert=[name=X]} }

2. TestCaseRunner (TestNG DataProvider) → inject từng TestCaseRow vào runTestCase()

3. PlaywrightExecutor.execute(testCase):
   ├─ navigate("https://app.com/users/new")
   ├─ step: id="name"  → locator = page.locator("#name")
   ├─ step: "Nguyễn Văn A" → locator.fill("Nguyễn Văn A")
   ├─ step: id="role"  → locator = page.locator("#role")
   ├─ step: select=admin → (select action)
   ├─ step: id="btn-submit" → locator = page.locator("#btn-submit")
   ├─ step: click
   │     → isSubmitAction=true + INSERT + snapshotId<0
   │     → DatabaseConnector.snapshotMaxId() = 1050
   │     → testCase.snapshotId = 1050
   │     → locator.click()        ← INSERT xảy ra (id = 1051)
   │
   ├─ waitForLoadState(NETWORKIDLE)
   ├─ validateExpectation() → check URL/message → result="PASS"
   ├─ browser.close()
   │
   └─ DatabaseConnector.validate(config, check, 1050):
         ├─ connect("jdbc:mysql://localhost:3306/mydb?...")
         ├─ buildQuery() → "SELECT name FROM users WHERE role=? AND id>1050 AND created_at>=..."
         ├─ execute(ps) → rs.next() → row: {name="Nguyễn Văn A"}
         ├─ compare: expected="Nguyễn Văn A" == actual="Nguyễn Văn A" → PASS
         └─ testCase.dbResult = "PASS"

4. ExcelWriter.writeResults():
   └─ Ghi DBResult="PASS" (màu xanh) vào cột DBResult của row tương ứng
```
