/**
 * TestPlayRight Demo Web App
 * Provides CREATE, UPDATE, and SELECT pages for DB validation testing.
 */
const express = require('express');
const mysql = require('mysql2/promise');

const app  = express();
const PORT = 3000;

const DB_CONFIG = {
  host    : 'sql12.freesqldatabase.com',
  port    : 3306,
  user    : 'sql12821853',
  password: '6jnaZr3usu',
  database: 'sql12821853',
  charset : 'utf8mb4',
  connectTimeout: 15000
};

app.use(express.urlencoded({ extended: true }));
app.use(express.json());

// ─────────────────────────────────────────────
// HTML Layout
// ─────────────────────────────────────────────
const CSS = `
  @import url('https://fonts.googleapis.com/css2?family=Inter:wght@400;500;600;700&display=swap');
  *, *::before, *::after { box-sizing: border-box; margin: 0; padding: 0; }
  body { font-family: 'Inter', sans-serif; background: #0f172a; color: #e2e8f0; min-height: 100vh; }

  /* Navbar */
  .navbar {
    background: rgba(30,41,59,0.95); border-bottom: 1px solid #334155;
    padding: 0 2rem; height: 60px; display: flex; align-items: center; gap: 2rem;
    position: sticky; top: 0; backdrop-filter: blur(10px); z-index: 100;
  }
  .brand { font-weight: 700; font-size: 1.1rem; color: #a5b4fc; margin-right: auto; }
  .navbar a {
    color: #94a3b8; text-decoration: none; font-size: 0.9rem; font-weight: 500;
    padding: 0.4rem 0.8rem; border-radius: 6px; transition: all 0.2s;
  }
  .navbar a:hover { background: #334155; color: #e2e8f0; }

  /* Container */
  .container { max-width: 960px; margin: 2rem auto; padding: 0 1.5rem; }
  h1 { font-size: 1.6rem; font-weight: 700; margin-bottom: 1.5rem; color: #f1f5f9; }

  /* Alert */
  .alert {
    padding: 0.85rem 1.2rem; border-radius: 8px; margin-bottom: 1.2rem;
    font-weight: 500; display: flex; align-items: center; gap: 0.6rem;
  }
  .alert.success { background: #052e16; border: 1px solid #16a34a; color: #4ade80; }
  .alert.error   { background: #450a0a; border: 1px solid #dc2626; color: #f87171; }

  /* Form card */
  .form-card {
    background: #1e293b; border: 1px solid #334155; border-radius: 12px;
    padding: 2rem; max-width: 520px;
  }
  .form-group { margin-bottom: 1.2rem; }
  .form-group label { display: block; font-size: 0.85rem; font-weight: 600; color: #94a3b8; margin-bottom: 0.4rem; }
  .form-group input,
  .form-group select {
    width: 100%; padding: 0.65rem 0.9rem;
    background: #0f172a; border: 1px solid #475569; border-radius: 8px;
    color: #f1f5f9; font-size: 0.95rem; font-family: inherit; outline: none;
    transition: border-color 0.2s;
  }
  .form-group input:focus,
  .form-group select:focus { border-color: #6366f1; box-shadow: 0 0 0 3px rgba(99,102,241,0.2); }
  .form-group select option { background: #1e293b; }

  /* Buttons */
  button, .btn {
    padding: 0.7rem 1.5rem; border: none; border-radius: 8px; cursor: pointer;
    font-size: 0.95rem; font-weight: 600; font-family: inherit; transition: all 0.2s;
  }
  button[type=submit], button[id^="btn"] {
    background: linear-gradient(135deg, #6366f1, #8b5cf6); color: white;
    width: 100%; margin-top: 0.5rem;
  }
  button[type=submit]:hover, button[id^="btn"]:hover { filter: brightness(1.15); transform: translateY(-1px); }
  .btn-edit {
    display: inline-block; padding: 0.3rem 0.75rem; background: #334155;
    color: #a5b4fc; border-radius: 6px; text-decoration: none; font-size: 0.85rem; transition: all 0.2s;
  }
  .btn-edit:hover { background: #6366f1; color: white; }
  .back-link { display: inline-block; margin-top: 1.2rem; color: #6366f1; text-decoration: none; font-size: 0.9rem; }
  .back-link:hover { text-decoration: underline; }

  /* Table */
  .table-wrap { background: #1e293b; border: 1px solid #334155; border-radius: 12px; overflow: hidden; }
  table { width: 100%; border-collapse: collapse; }
  thead { background: #0f172a; }
  th { padding: 0.85rem 1rem; text-align: left; font-size: 0.8rem; font-weight: 600;
       color: #64748b; text-transform: uppercase; letter-spacing: 0.05em; }
  td { padding: 0.85rem 1rem; border-top: 1px solid #334155; font-size: 0.9rem; color: #cbd5e1; }
  tr:hover td { background: rgba(99,102,241,0.05); }
  .user-name { color: #f1f5f9; font-weight: 500; }
  .empty-state { text-align: center; padding: 3rem; color: #475569; font-size: 0.95rem; }

  /* Badges */
  .badge {
    display: inline-block; padding: 0.2rem 0.6rem; border-radius: 99px;
    font-size: 0.78rem; font-weight: 600;
  }
  .badge-admin      { background: #312e81; color: #a5b4fc; }
  .badge-moderator  { background: #1e3a5f; color: #7dd3fc; }
  .badge-user       { background: #1e293b; color: #94a3b8; }
  .badge-active     { background: #052e16; color: #4ade80; }
  .badge-inactive   { background: #450a0a; color: #f87171; }

  /* User info */
  .user-info { background: #0f172a; border: 1px solid #334155; border-radius: 8px;
               padding: 0.65rem 1rem; margin-bottom: 1.2rem; font-size: 0.88rem; color: #94a3b8; }
  .user-info strong { color: #a5b4fc; }

  /* Stats bar */
  .stats { display: flex; gap: 1rem; margin-bottom: 1.5rem; }
  .stat-card {
    flex: 1; background: #1e293b; border: 1px solid #334155; border-radius: 10px;
    padding: 1rem 1.2rem;
  }
  .stat-card .num { font-size: 1.6rem; font-weight: 700; color: #a5b4fc; }
  .stat-card .lbl { font-size: 0.78rem; color: #64748b; margin-top: 0.2rem; }
`;

function page(title, content) {
  return `<!DOCTYPE html>
<html lang="vi">
<head>
  <meta charset="UTF-8">
  <meta name="viewport" content="width=device-width, initial-scale=1.0">
  <title>${title} | TestPlayRight DB Demo</title>
  <style>${CSS}</style>
</head>
<body>
  <nav class="navbar">
    <span class="brand">🧪 TestPlayRight DB Demo</span>
    <a href="/">📋 Danh sách Users</a>
    <a href="/create">➕ Tạo User Mới</a>
  </nav>
  <div class="container">
    ${content}
  </div>
</body>
</html>`;
}

async function getDB() {
  return mysql.createConnection(DB_CONFIG);
}

// ─────────────────────────────────────────────
// GET / — List all users
// ─────────────────────────────────────────────
app.get('/', async (req, res) => {
  try {
    const conn = await getDB();
    const [rows] = await conn.execute('SELECT * FROM test_users ORDER BY id DESC');
    await conn.end();

    const success = req.query.success;
    const total   = rows.length;
    const admins  = rows.filter(r => r.role === 'admin').length;
    const active  = rows.filter(r => r.status === 'active').length;

    const tableRows = rows.length === 0
      ? `<tr><td colspan="7" class="empty-state">Chưa có user nào</td></tr>`
      : rows.map(r => `
        <tr>
          <td>${r.id}</td>
          <td class="user-name">${escHtml(r.name)}</td>
          <td>${escHtml(r.email)}</td>
          <td><span class="badge badge-${r.role}">${r.role}</span></td>
          <td><span class="badge badge-${r.status}">${r.status}</span></td>
          <td style="font-size:0.8rem">${new Date(r.created_at).toLocaleString('vi-VN')}</td>
          <td><a href="/edit?email=${encodeURIComponent(r.email)}" class="btn-edit">✏️ Sửa</a></td>
        </tr>`).join('');

    res.send(page('Danh sách Users', `
      ${success ? `<div class="alert success" id="success-msg">✅ Tạo user thành công!</div>` : ''}
      <h1>Danh sách Users</h1>
      <div class="stats">
        <div class="stat-card"><div class="num">${total}</div><div class="lbl">Tổng users</div></div>
        <div class="stat-card"><div class="num">${admins}</div><div class="lbl">Admin</div></div>
        <div class="stat-card"><div class="num">${active}</div><div class="lbl">Active</div></div>
      </div>
      <div class="table-wrap">
        <table>
          <thead>
            <tr>
              <th>ID</th><th>Tên</th><th>Email</th>
              <th>Role</th><th>Status</th><th>Ngày tạo</th><th></th>
            </tr>
          </thead>
          <tbody>${tableRows}</tbody>
        </table>
      </div>
    `));
  } catch (e) {
    res.send(page('Lỗi', `<div class="alert error">❌ Lỗi DB: ${escHtml(e.message)}</div>`));
  }
});

// ─────────────────────────────────────────────
// GET /create — Show create form
// ─────────────────────────────────────────────
app.get('/create', (req, res) => {
  res.send(page('Tạo User Mới', `
    <h1>Tạo User Mới</h1>
    <form method="POST" action="/create" class="form-card">
      <div class="form-group">
        <label for="name">Tên người dùng *</label>
        <input type="text" id="name" name="name" required placeholder="Nhập họ tên...">
      </div>
      <div class="form-group">
        <label for="email">Email *</label>
        <input type="email" id="email" name="email" required placeholder="email@example.com">
      </div>
      <div class="form-group">
        <label for="role">Role</label>
        <select id="role" name="role">
          <option value="user">User</option>
          <option value="admin">Admin</option>
          <option value="moderator">Moderator</option>
        </select>
      </div>
      <div class="form-group">
        <label for="status">Status</label>
        <select id="status" name="status">
          <option value="active">Active</option>
          <option value="inactive">Inactive</option>
        </select>
      </div>
      <button type="submit" id="btn-create">➕ Tạo User</button>
    </form>
  `));
});

// ─────────────────────────────────────────────
// POST /create — Insert user
// ─────────────────────────────────────────────
app.post('/create', async (req, res) => {
  const { name, email, role, status } = req.body;
  try {
    const conn = await getDB();
    await conn.execute(
      'INSERT INTO test_users (name, email, role, status) VALUES (?, ?, ?, ?)',
      [name, email, role || 'user', status || 'active']
    );
    await conn.end();
    res.redirect('/?success=1');
  } catch (e) {
    res.send(page('Lỗi', `<div class="alert error">❌ Lỗi khi tạo: ${escHtml(e.message)}</div><a href="/create" class="back-link">← Thử lại</a>`));
  }
});

// ─────────────────────────────────────────────
// GET /edit?email=... — Show edit form
// ─────────────────────────────────────────────
app.get('/edit', async (req, res) => {
  const email = req.query.email;
  if (!email) return res.redirect('/');

  try {
    const conn = await getDB();
    const [rows] = await conn.execute('SELECT * FROM test_users WHERE email = ?', [email]);
    await conn.end();

    if (!rows.length) {
      return res.send(page('Không tìm thấy', `
        <div class="alert error">❌ Không tìm thấy user với email: <strong>${escHtml(email)}</strong></div>
        <a href="/" class="back-link">← Về danh sách</a>
      `));
    }

    const u = rows[0];
    res.send(page('Sửa User', `
      <h1>Sửa Thông Tin User</h1>
      <div class="user-info">📧 Email: <strong>${escHtml(u.email)}</strong> &nbsp;|&nbsp; ID: <strong>${u.id}</strong></div>
      <form method="POST" action="/edit?email=${encodeURIComponent(email)}" class="form-card">
        <div class="form-group">
          <label for="name">Tên người dùng</label>
          <input type="text" id="name" name="name" value="${escHtml(u.name)}" required>
        </div>
        <div class="form-group">
          <label for="role">Role</label>
          <select id="role" name="role">
            <option value="user"      ${u.role==='user'      ?'selected':''}>User</option>
            <option value="admin"     ${u.role==='admin'     ?'selected':''}>Admin</option>
            <option value="moderator" ${u.role==='moderator' ?'selected':''}>Moderator</option>
          </select>
        </div>
        <div class="form-group">
          <label for="status">Status</label>
          <select id="status" name="status">
            <option value="active"   ${u.status==='active'  ?'selected':''}>Active</option>
            <option value="inactive" ${u.status==='inactive'?'selected':''}>Inactive</option>
          </select>
        </div>
        <button type="submit" id="btn-save">💾 Lưu thay đổi</button>
      </form>
      <a href="/" class="back-link">← Về danh sách</a>
    `));
  } catch (e) {
    res.send(page('Lỗi', `<div class="alert error">❌ ${escHtml(e.message)}</div>`));
  }
});

// ─────────────────────────────────────────────
// POST /edit?email=... — Update user
// ─────────────────────────────────────────────
app.post('/edit', async (req, res) => {
  const email  = req.query.email;
  const { name, role, status } = req.body;

  try {
    const conn = await getDB();
    await conn.execute(
      'UPDATE test_users SET name=?, role=?, status=?, updated_at=NOW() WHERE email=?',
      [name, role, status, email]
    );
    await conn.end();

    // Render edit page with success message (for UI validation)
    res.send(page('Đã cập nhật', `
      <div class="alert success" id="success-msg">✅ Cập nhật thành công</div>
      <h1>Sửa Thông Tin User</h1>
      <div class="user-info">📧 Email: <strong>${escHtml(email)}</strong></div>
      <form method="POST" action="/edit?email=${encodeURIComponent(email)}" class="form-card">
        <div class="form-group">
          <label for="name">Tên người dùng</label>
          <input type="text" id="name" name="name" value="${escHtml(name)}" required>
        </div>
        <div class="form-group">
          <label for="role">Role</label>
          <select id="role" name="role">
            <option value="user"      ${role==='user'      ?'selected':''}>User</option>
            <option value="admin"     ${role==='admin'     ?'selected':''}>Admin</option>
            <option value="moderator" ${role==='moderator' ?'selected':''}>Moderator</option>
          </select>
        </div>
        <div class="form-group">
          <label for="status">Status</label>
          <select id="status" name="status">
            <option value="active"   ${status==='active'  ?'selected':''}>Active</option>
            <option value="inactive" ${status==='inactive'?'selected':''}>Inactive</option>
          </select>
        </div>
        <button type="submit" id="btn-save">💾 Lưu thay đổi</button>
      </form>
      <a href="/" class="back-link">← Về danh sách</a>
    `));
  } catch (e) {
    res.send(page('Lỗi', `<div class="alert error">❌ ${escHtml(e.message)}</div>`));
  }
});

// ─────────────────────────────────────────────
// Utility
// ─────────────────────────────────────────────
function escHtml(s) {
  if (s == null) return '';
  return String(s)
    .replace(/&/g, '&amp;').replace(/</g, '&lt;')
    .replace(/>/g, '&gt;').replace(/"/g, '&quot;');
}

app.listen(PORT, () => {
  console.log(`\n🚀 TestPlayRight Demo App running at http://localhost:${PORT}`);
  console.log('   Pages: / (list)  /create  /edit?email=...\n');
});
