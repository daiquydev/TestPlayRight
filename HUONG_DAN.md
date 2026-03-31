# 📘 TestPlayRight — Hướng Dẫn Cài Đặt & Sử Dụng

> Công cụ test tự động: đọc test case từ Excel → chạy Playwright trên trình duyệt → kiểm tra DB → ghi kết quả ngược lại Excel.

---

## MỤC LỤC

1. [Yêu cầu hệ thống](#1-yêu-cầu-hệ-thống)
2. [Cài đặt TestPlayRight](#2-cài-đặt-testplayright)
3. [Cài đặt Web App Demo](#3-cài-đặt-web-app-demo)
4. [Chạy lần đầu (Full Setup)](#4-chạy-lần-đầu-full-setup)
5. [Chạy test thông thường](#5-chạy-test-thông-thường)
6. [Cấu trúc file TestCase.xlsx](#6-cấu-trúc-file-testcasexlsx)
7. [Cách viết test case UI](#7-cách-viết-test-case-ui)
8. [Cách viết test case DB Validation](#8-cách-viết-test-case-db-validation)
9. [Kết quả sau khi chạy](#9-kết-quả-sau-khi-chạy)
10. [Troubleshooting](#10-troubleshooting)

---

## 1. Yêu Cầu Hệ Thống

| Phần mềm | Phiên bản | Mục đích |
|----------|-----------|---------|
| **Java JDK** | 22+ | Chạy TestPlayRight |
| **Node.js** | 18+ | Chạy Web App Demo |
| **Git** | bất kỳ | Clone dự án (nếu cần) |

### Kiểm tra đã cài chưa

```powershell
java -version        # phải thấy: openjdk 22...
node --version       # phải thấy: v18... hoặc cao hơn
```

> **Windows**: Nếu `java` không tìm thấy, cài [JDK 22](https://www.oracle.com/java/technologies/downloads/) rồi đặt biến môi trường `JAVA_HOME`.

---

## 2. Cài Đặt TestPlayRight

### 2.1. Cấu trúc thư mục

```
c:\TestPlayRight\
├── build.gradle              ← Cấu hình Gradle (dependencies)
├── gradlew.bat               ← Gradle wrapper (Windows)
├── TestCase.xlsx             ← File test case (QC sửa ở đây)
├── screenshots\              ← Ảnh chụp khi test FAIL
├── webapp\                   ← Web app demo (optional)
└── src\
    ├── main\java\testplayright\
    │   ├── db\DatabaseConnector.java
    │   ├── excel\ExcelReader.java / ExcelWriter.java
    │   ├── executor\PlaywrightExecutor.java
    │   ├── model\  (TestCaseRow, DBConfig, DBCheck, ...)
    │   └── parser\StepParser.java
    └── test\java\testplayright\
        └── TestCaseRunner.java
```

### 2.2. Lần đầu — tải dependencies

```powershell
cd c:\TestPlayRight
.\gradlew.bat dependencies
```

Gradle sẽ tự tải Playwright, TestNG, Apache POI, JDBC drivers. Chờ ~2 phút.

---

## 3. Cài Đặt Web App Demo

> Web app demo chỉ dùng khi bạn cần test kết nối DB với trang web mẫu.  
> Nếu bạn test website thật của hệ thống, bỏ qua phần này.

### 3.1. Cài Node.js packages

```powershell
cd c:\TestPlayRight\webapp
npm install
```

### 3.2. Tạo bảng và dữ liệu mẫu trong DB

```powershell
node setup.js
```

Lệnh này sẽ:
- Kết nối MySQL remote
- Tạo bảng `test_users` (nếu chưa có)
- Xóa dữ liệu test cũ (`@testplayright.com`)
- Insert 6 fixture rows cho test UPDATE và SELECT

**Output mẫu:**
```
✅ Connected!
✅ Table test_users created/verified
🗑️  Removed 3 old test rows
✅ Inserted 6 fixture rows
```

### 3.3. Cập nhật TestCase.xlsx

```powershell
node update-testcases.js
```

Lệnh này thêm 11 test case DB vào `TestCase.xlsx`.

---

## 4. Chạy Lần Đầu (Full Setup)

Thứ tự thực hiện **đúng** khi lần đầu hoặc muốn reset toàn bộ:

```powershell
# Bước 1: Vào thư mục webapp
cd c:\TestPlayRight\webapp

# Bước 2: Cài Node.js packages (chỉ cần 1 lần)
npm install

# Bước 3: Tạo bảng DB + dữ liệu mẫu
node setup.js

# Bước 4: Cập nhật TestCase.xlsx với test cases DB
node update-testcases.js

# Bước 5: Khởi động web server (để cửa sổ này mở)
node server.js
```

Mở **cửa sổ PowerShell mới**, chạy tests:

```powershell
cd c:\TestPlayRight
.\gradlew.bat test -Dheaded=true
```

> **`-Dheaded=true`** = mở trình duyệt để xem test chạy trực tiếp.  
> Bỏ flag này (`.\gradlew.bat test`) = chạy headless (không hiện browser, nhanh hơn).

---

## 5. Chạy Test Thông Thường

Sau khi đã setup lần đầu, mỗi lần chạy lại:

### Nếu test website thật (không cần webapp):

```powershell
cd c:\TestPlayRight
.\gradlew.bat test -Dheaded=true
```

### Nếu dùng web app demo:

```powershell
# Terminal 1: Giữ server chạy
cd c:\TestPlayRight\webapp
node setup.js          # Reset fixture data
node server.js         # Start server

# Terminal 2: Chạy tests
cd c:\TestPlayRight
.\gradlew.bat test -Dheaded=true
```

> **Lưu ý**: `node setup.js` nên chạy trước mỗi lần test để reset dữ liệu fixture. Các INSERT test case có `DBPreClean=YES` sẽ tự xóa row cũ trước khi chạy.

---

## 6. Cấu Trúc File TestCase.xlsx

File có **1 sheet**, row đầu là header, từ row 2 trở đi là data:

### Nhóm cột UI (bắt buộc)

| Cột | Ví dụ | Mô tả |
|-----|-------|-------|
| `Website` | `https://myapp.com/login` | URL cần điều hướng tới |
| `Step1`…`Step10` | `id="username"` | Các bước thao tác (xem Phần 7) |
| `ExpectKey` | `url` / `message` | Cách kiểm tra UI sau test |
| `ExpectValue` | `https://myapp.com/home` | Giá trị mong đợi |
| `ActualKey` | *(bỏ trống)* | Tool tự điền khi chạy |
| `ActualValue` | *(bỏ trống)* | Tool tự điền khi chạy |
| `Result` | `PASS` / `FAIL` | Tool tự viết sau khi chạy |

### Nhóm cột DB (tùy chọn — bỏ trống nếu không test DB)

| Cột | Ví dụ | Mô tả |
|-----|-------|-------|
| `DBType` | `MySQL` | Loại DB: `MySQL` / `PostgreSQL` / `SQLServer` / `Oracle` |
| `DBURL` | `localhost:3306` | Host:Port |
| `DBUser` | `root` | Username |
| `DBPass` | `password` | Password |
| `DBName` | `mydb` | Tên database/schema |
| `DBTable` | `users` | Tên bảng cần kiểm tra |
| `DBAction` | `INSERT` | `INSERT` / `UPDATE` / `SELECT` |
| `TimeWindow` | `60` | Giây tìm kiếm (default: 30) |
| `TimeCol` | *(trống)* | Tên cột datetime (auto: `created_at`/`updated_at`) |
| `DBPreClean` | `YES` | Xóa dữ liệu cũ trước test INSERT (`YES`/bỏ trống) |
| `WhereCol1` | `email` | Cột điều kiện WHERE |
| `WhereVal1` | `a@gmail.com` | Giá trị WHERE |
| `WhereCol2`…`WhereCol3` | *(tùy chọn)* | Thêm điều kiện AND |
| `WhereVal2`…`WhereVal3` | | |
| `AssertCol1` | `name` | Cột cần kiểm tra giá trị |
| `AssertVal1` | `Nguyễn Văn A` | Giá trị mong đợi trong DB |
| `AssertCol2`…`AssertCol3` | *(tùy chọn)* | Kiểm tra thêm nhiều cột |
| `AssertVal2`…`AssertVal3` | | |
| `DBResult` | *(bỏ trống)* | Tool tự ghi: `PASS`/`FAIL`/`SKIP`/`ERROR` |

---

## 7. Cách Viết Test Case UI

### Định dạng Step

| Dạng Step | Ví dụ | Tác dụng |
|-----------|-------|---------|
| **Locator** | `id="username"` | Tìm element theo ID |
| | `name="password"` | Tìm theo name |
| | `xpath="//button[@type='submit']"` | Tìm theo XPath |
| | `css=".btn-primary"` | Tìm theo CSS selector |
| **Input** | `admin123` | Nhập text vào element hiện tại |
| | `"có dấu cách"` | Dùng ngoặc kép nếu có ký tự đặc biệt |
| **Action** | `click` | Click element hiện tại |
| | `select=admin` | Chọn option trong dropdown |
| | `clear` | Xóa nội dung input |
| | `hover` | Di chuột vào element |
| | `wait=2000` | Chờ 2000ms |

### ExpectKey / ExpectValue

| ExpectKey | Ý nghĩa | Ví dụ ExpectValue |
|-----------|---------|------------------|
| `url` | URL phải khớp chính xác | `https://myapp.com/home` |
| `message` | Tìm text xuất hiện trên trang | `Đăng nhập thành công` |

### Ví dụ: Test đăng nhập thành công

| Cột | Giá trị |
|-----|---------|
| Website | `https://myapp.com/login` |
| Step1 | `id="username"` |
| Step2 | `admin` |
| Step3 | `id="password"` |
| Step4 | `123456` |
| Step5 | `id="btn-login"` |
| Step6 | `click` |
| ExpectKey | `url` |
| ExpectValue | `https://myapp.com/dashboard` |
| Result | *(bỏ trống — tool tự ghi)* |

### Ví dụ: Test đăng nhập sai mật khẩu

| Cột | Giá trị |
|-----|---------|
| Website | `https://myapp.com/login` |
| Step1 | `id="username"` |
| Step2 | `admin` |
| Step3 | `id="password"` |
| Step4 | `sai_mat_khau` |
| Step5 | `id="btn-login"` |
| Step6 | `click` |
| ExpectKey | `message` |
| ExpectValue | `Tài khoản hoặc mật khẩu không đúng` |
| Result | *(bỏ trống)* |

---

## 8. Cách Viết Test Case DB Validation

### Nguyên tắc quan trọng

> ⚠️ **KHÔNG dùng field đang test làm WHERE** — nếu field đó sai, WHERE sẽ không tìm được dòng.
> 
> **Dùng field KHÔNG đang test (PK, email, dropdown...) làm WHERE**.

---

### 8.1. DBAction = INSERT

**Khi nào dùng**: Thao tác UI tạo ra **bản ghi mới** trong DB.

**Cơ chế**: Tool snapshot `MAX(id)` trước khi click → sau khi click query `WHERE id > snapshot AND created_at >= NOW() - INTERVAL N SECOND`.

**Quan trọng**: Đặt `DBPreClean=YES` để test có thể chạy lại nhiều lần (tránh lỗi UNIQUE constraint).

**Template:**

| Cột | Giá trị |
|-----|---------|
| Step1…N | Điền form, click submit |
| ExpectKey | `url` |
| ExpectValue | URL trang sau khi create |
| DBAction | `INSERT` |
| TimeWindow | `60` |
| **DBPreClean** | **YES** |
| WhereCol1 | Cột **không phải** field đang test (vd: `role`, `email`) |
| WhereVal1 | Giá trị tương ứng (vd: `admin`) |
| AssertCol1 | Field đang test (vd: `name`) |
| AssertVal1 | Giá trị mong đợi |

**Ví dụ**: Test tạo user với name = "Nguyễn Văn A", role = admin

| Cột | Giá trị | Lý do |
|-----|---------|-------|
| Step1 | `id="name"` | |
| Step2 | `Nguyễn Văn A` | Field đang test |
| Step3 | `id="role"` | |
| Step4 | `select=admin` | Dùng làm WHERE |
| Step5 | `id="btn-submit"` | |
| Step6 | `click` | Tool snapshot MAX(id) TẠI ĐÂY |
| DBAction | `INSERT` | |
| DBPreClean | `YES` | Chạy được nhiều lần |
| WhereCol1 | `role` | WHERE role='admin' (không test field này) |
| WhereVal1 | `admin` | |
| AssertCol1 | `name` | ASSERT field đang test |
| AssertVal1 | `Nguyễn Văn A` | |

---

### 8.2. DBAction = UPDATE

**Khi nào dùng**: Thao tác UI **sửa bản ghi đã có** trong DB.

**Cơ chế**: WHERE thuần túy (QC biết đang sửa record nào) + time window trên `updated_at`.

**Quan trọng**: WHERE phải dùng **PK hoặc unique key** (`id`, `email`) để xác định chính xác record.

**Template:**

| Cột | Giá trị |
|-----|---------|
| Website | `https://myapp.com/edit/5` hoặc `/edit?email=...` |
| Step1…N | Sửa field, click Save |
| ExpectKey | `message` |
| ExpectValue | `Cập nhật thành công` |
| DBAction | `UPDATE` |
| TimeWindow | `60` |
| WhereCol1 | `id` hoặc `email` (PK/unique key) |
| WhereVal1 | `5` hoặc `a@gmail.com` |
| AssertCol1 | Field vừa sửa |
| AssertVal1 | Giá trị mới |

**Ví dụ**: Test sửa name của user có email = `a@gmail.com`

| Cột | Giá trị |
|-----|---------|
| Website | `https://myapp.com/edit?email=a@gmail.com` |
| Step1 | `id="name"` |
| Step2 | `Tên Mới` |
| Step3 | `id="btn-save"` |
| Step4 | `click` |
| ExpectKey | `message` |
| ExpectValue | `Cập nhật thành công` |
| DBAction | `UPDATE` |
| WhereCol1 | `email` |
| WhereVal1 | `a@gmail.com` |
| AssertCol1 | `name` |
| AssertVal1 | `Tên Mới` |

---

### 8.3. DBAction = SELECT

**Khi nào dùng**: Chỉ cần **đọc và kiểm tra dữ liệu** trong DB (không INSERT/UPDATE).

**Cơ chế**: WHERE thuần túy, không có time window.

**Ví dụ**: Kiểm tra trạng thái account sau khi login

| Cột | Giá trị |
|-----|---------|
| Website | `https://myapp.com/` |
| ExpectKey | `message` |
| ExpectValue | `Nguyễn Văn A` |
| DBAction | `SELECT` |
| WhereCol1 | `email` |
| WhereVal1 | `a@gmail.com` |
| AssertCol1 | `name` |
| AssertVal1 | `Nguyễn Văn A` |
| AssertCol2 | `status` |
| AssertVal2 | `active` |

---

### 8.4. Kết hợp: UPDATE rồi SELECT để verify

| Row | Mục đích | DBAction |
|-----|---------|---------|
| Row 5 | Sửa name → "Tên Mới" | UPDATE |
| Row 6 | Xem trang list, verify "Tên Mới" có trong DB | SELECT |

Row 6 chạy sau Row 5 → SELECT sẽ thấy dữ liệu đã UPDATE ở Row 5.

---

## 9. Kết Quả Sau Khi Chạy

### File Excel

Sau khi test xong, `TestCase.xlsx` được cập nhật:

| Cột | Giá trị |
|-----|---------|
| `Result` | `PASS` (xanh) / `FAIL` (đỏ) — kết quả UI |
| `DBResult` | `PASS` (xanh) / `FAIL` (đỏ) / `SKIP` (xám) / `ERROR` — kết quả DB |

- **PASS**: UI và DB đúng như mong đợi
- **FAIL**: Sai — có thể UI sai hoặc DB sai (xem log)
- **SKIP**: Không có cột DB trong Excel → bỏ qua DB check
- **ERROR**: Kết nối DB thất bại hoặc không tìm thấy row

### Ảnh chụp màn hình

Khi UI test **FAIL**, tool tự chụp ảnh ghi vào:
```
c:\TestPlayRight\screenshots\screenshot_row_X.png
```

### Report TestNG

```
c:\TestPlayRight\build\reports\tests\test\index.html
```
Mở bằng browser để xem report chi tiết.

### Console log DB

```
[DB] PreClean: deleted 1 row(s) from test_users
[DB] Snapshot MAX(id) = 15
[DB] Query: SELECT name, role FROM test_users WHERE email = ? AND id > 15 AND created_at >= ...
[DB] === Database Validation Result: PASS ===
[DB] Assert name   | expected="Nguyễn Văn A" | actual="Nguyễn Văn A" | ✓ PASS
[DB] Assert role   | expected="admin"         | actual="admin"         | ✓ PASS
```

---

## 10. Troubleshooting

### ❌ `JAVA_HOME is not set`

```powershell
# Giải pháp: set JAVA_HOME trước khi chạy
$env:JAVA_HOME = "C:\Program Files\Java\jdk-22"
$env:PATH = "$env:JAVA_HOME\bin;$env:PATH"
.\gradlew.bat test -Dheaded=true
```

Hoặc thêm vào System Environment Variables (Control Panel → System → Advanced → Environment Variables).

---

### ❌ `Connection refused` (DB)

- Kiểm tra `DBURL`, `DBUser`, `DBPass` trong Excel
- Thử kết nối DB bằng DBeaver/MySQL Workbench trước
- Free hosting (sql12.freesqldatabase.com) đôi khi chậm → tăng `TimeWindow` lên `120`

---

### ❌ `No rows found matching WHERE` (INSERT)

Nguyên nhân phổ biến:

| Nguyên nhân | Giải pháp |
|-------------|-----------|
| TimeWindow quá nhỏ (DB chậm) | Tăng `TimeWindow` lên `120` |
| `DBPreClean` không bật → email đã tồn tại | Đặt `DBPreClean=YES` |
| WhereCol sai (dùng field đang test làm WHERE) | Đổi WhereCol sang field khác |
| Bảng không có cột `id` | Dùng `DBAction=SELECT` với WHERE unique hơn |

---

### ❌ `No rows found matching WHERE` (UPDATE)

| Nguyên nhân | Giải pháp |
|-------------|-----------|
| WHERE sai (id hoặc email sai) | Kiểm tra lại dữ liệu trong DB |
| Bảng không có `updated_at` | Đặt `TimeCol` = tên cột datetime khác hoặc dùng `DBAction=SELECT` |
| TimeWindow quá nhỏ | Tăng lên `120` |

---

### ❌ Test UI fail vì timeout dmoqa.com / website chậm

Đây là vấn đề của website bên ngoài, không phải do tool. Bỏ qua hoặc retry.

---

### ❌ Web app không chạy

```powershell
# Kiểm tra port 3000 có bị chiếm không
netstat -ano | findstr :3000

# Kill process cũ nếu cần
Stop-Process -Id <PID> -Force

# Chạy lại
cd c:\TestPlayRight\webapp
node server.js
```

---

## Quick Reference — Chạy Hàng Ngày

```powershell
# ── Terminal 1: Web server (giữ chạy) ──────────────────
cd c:\TestPlayRight\webapp
node setup.js      # Reset fixture data
node server.js     # Khởi động server tại http://localhost:3000

# ── Terminal 2: Chạy tests ─────────────────────────────
cd c:\TestPlayRight
.\gradlew.bat test -Dheaded=true

# Xem kết quả trong Excel:
#   TestCase.xlsx → cột Result và DBResult

# Xem report HTML:
start build\reports\tests\test\index.html
```
