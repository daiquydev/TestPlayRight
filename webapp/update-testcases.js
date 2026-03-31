/**
 * Generates full DB test suite in TestCase.xlsx.
 *
 *  TC6  – INSERT basic user (admin role)           → PreClean=YES
 *  TC7  – INSERT Vietnamese name (moderator role)  → PreClean=YES
 *  TC8  – UPDATE name of fixture user
 *  TC9  – UPDATE status active → inactive
 *  TC10 – UPDATE role user → admin
 *  TC11 – SELECT verify basic fixture
 *  TC12 – SELECT verify admin fixture
 *  TC13 – SELECT verify inactive fixture
 *  TC14 – SELECT verify name was updated (chain from TC8)
 *  TC15 – SELECT verify status was updated (chain from TC9)
 *  TC16 – SELECT verify role was updated (chain from TC10)
 *
 * Run: node update-testcases.js   (from webapp/)
 */
const XLSX = require('xlsx');
const path = require('path');

const filePath = path.join(__dirname, '..', 'TestCase.xlsx');

const DB = {
  type : 'MySQL',
  url  : 'sql12.freesqldatabase.com:3306',
  user : 'sql12821853',
  pass : '6jnaZr3usu',
  name : 'sql12821853',
  table: 'test_users'
};

// Full header list (added after existing UI columns)
const DB_HEADERS = [
  'DBType','DBURL','DBUser','DBPass','DBName','DBTable','DBAction',
  'TimeWindow','TimeCol','DBPreClean',
  'WhereCol1','WhereVal1','WhereCol2','WhereVal2','WhereCol3','WhereVal3',
  'AssertCol1','AssertVal1','AssertCol2','AssertVal2','AssertCol3','AssertVal3',
  'DBResult'
];

/**
 * Build a complete Excel row.
 * @param {string}     website
 * @param {string[]}   steps     max 10
 * @param {string}     eKey      ExpectKey
 * @param {string}     eVal      ExpectValue
 * @param {string}     action    INSERT | UPDATE | SELECT
 * @param {string[][]} wheres    [[col,val], ...]  used for WHERE + PreClean DELETE
 * @param {string[][]} asserts   [[col,val], ...]
 * @param {boolean}    preClean  delete before UI test?
 * @param {string}     timeCol   override time column (default: auto)
 */
function row(website, steps, eKey, eVal, action, wheres, asserts, preClean = false, timeCol = '') {
  const s = [...steps];
  while (s.length < 10) s.push('');

  // Base: Website + 10 Steps + ExpectKey + ExpectValue + ActualKey + ActualValue + Result
  const r = [website, ...s, eKey, eVal, '', '', ''];

  // DB connection
  r.push(DB.type, DB.url, DB.user, DB.pass, DB.name, DB.table, action);

  // Time settings: UPDATE→updated_at, INSERT→created_at (auto), SELECT→no time
  const resolvedTimeCol = timeCol || (action === 'UPDATE' ? 'updated_at' : '');
  r.push('120', resolvedTimeCol, preClean ? 'YES' : '');

  // WHERE (up to 3 pairs)
  for (let i = 0; i < 3; i++) {
    r.push(wheres[i] ? wheres[i][0] : '');
    r.push(wheres[i] ? wheres[i][1] : '');
  }

  // ASSERT (up to 3 pairs)
  for (let i = 0; i < 3; i++) {
    r.push(asserts[i] ? asserts[i][0] : '');
    r.push(asserts[i] ? asserts[i][1] : '');
  }

  r.push(''); // DBResult — filled at runtime
  return r;
}

// ─── Read and update Excel ────────────────────────────────────────────
console.log('📖 Reading', filePath);
const wb   = XLSX.readFile(filePath);
const ws   = wb.Sheets[wb.SheetNames[0]];
const data = XLSX.utils.sheet_to_json(ws, { header: 1, defval: '' });

// Add DB column headers (if not present)
if (!data[0].includes('DBType')) {
  data[0] = [...data[0], ...DB_HEADERS];
  console.log('✅ Added DB column headers');
} else {
  // Ensure DBPreClean column exists (may be missing from older header)
  const h = data[0];
  if (!h.includes('DBPreClean')) {
    const twIdx = h.indexOf('TimeCol');
    if (twIdx >= 0) {
      // Insert DBPreClean right after TimeCol
      h.splice(twIdx + 1, 0, 'DBPreClean');
      // Also insert empty cell in every data row at same position
      for (let i = 1; i < data.length; i++) {
        if (data[i].length > twIdx) data[i].splice(twIdx + 1, 0, '');
      }
      console.log('✅ Added missing DBPreClean column');
    }
  }
}

// Remove previous localhost test rows (so we can re-add fresh ones)
const cleaned = data.filter(r => !String(r[0]).includes('localhost:3000'));
if (cleaned.length < data.length) console.log(`🗑️  Removed ${data.length - cleaned.length} old localhost test rows`);
data.splice(0, data.length, ...cleaned);

// ═════════════════════════════════════════════════════════════════
//  NEW TEST CASES
// ═════════════════════════════════════════════════════════════════

// ── TC6: INSERT — ASCII name, admin role ─────────────────────────
// DBPreClean=YES → DELETE email before inserting (idempotent run)
data.push(row(
  'http://localhost:3000/create',
  ['id="name"','TestInsert User','id="email"','insert.test@testplayright.com','id="role"','select=admin','id="btn-create"','click'],
  'url', 'http://localhost:3000/?success=1',
  'INSERT',
  [['email', 'insert.test@testplayright.com']],
  [['name', 'TestInsert User'], ['role', 'admin']],
  true  // ← PreClean
));

// ── TC7: INSERT — Vietnamese name, moderator role ────────────────
data.push(row(
  'http://localhost:3000/create',
  ['id="name"','Nguyễn Văn Test','id="email"','viet.name@testplayright.com','id="role"','select=moderator','id="btn-create"','click'],
  'url', 'http://localhost:3000/?success=1',
  'INSERT',
  [['email', 'viet.name@testplayright.com']],
  [['name', 'Nguyễn Văn Test'], ['role', 'moderator']],
  true  // ← PreClean
));

// ── TC8: UPDATE — Change name of fixture user ────────────────────
data.push(row(
  'http://localhost:3000/edit?email=update.name@testplayright.com',
  ['id="name"','Updated Fixture Name','id="btn-save"','click'],
  'message', 'Cập nhật thành công',
  'UPDATE',
  [['email', 'update.name@testplayright.com']],
  [['name', 'Updated Fixture Name']]
));

// ── TC9: UPDATE — Change status active → inactive ────────────────
data.push(row(
  'http://localhost:3000/edit?email=update.status@testplayright.com',
  ['id="status"','select=inactive','id="btn-save"','click'],
  'message', 'Cập nhật thành công',
  'UPDATE',
  [['email', 'update.status@testplayright.com']],
  [['status', 'inactive']]
));

// ── TC10: UPDATE — Change role user → admin ──────────────────────
data.push(row(
  'http://localhost:3000/edit?email=update.role@testplayright.com',
  ['id="role"','select=admin','id="btn-save"','click'],
  'message', 'Cập nhật thành công',
  'UPDATE',
  [['email', 'update.role@testplayright.com']],
  [['role', 'admin']]
));

// ── TC11: SELECT — Verify basic fixture exists ───────────────────
data.push(row(
  'http://localhost:3000/',
  [],
  'message', 'Select Fixture User',
  'SELECT',
  [['email', 'select.basic@testplayright.com']],
  [['name', 'Select Fixture User'], ['status', 'active']]
));

// ── TC12: SELECT — Verify admin fixture ─────────────────────────
data.push(row(
  'http://localhost:3000/',
  [],
  'message', 'Select Admin User',
  'SELECT',
  [['email', 'select.admin@testplayright.com']],
  [['name', 'Select Admin User'], ['role', 'admin']]
));

// ── TC13: SELECT — Verify inactive fixture ───────────────────────
data.push(row(
  'http://localhost:3000/',
  [],
  'message', 'Select Inactive User',
  'SELECT',
  [['email', 'select.inactive@testplayright.com']],
  [['name', 'Select Inactive User'], ['status', 'inactive']]
));

// ── TC14: SELECT — Chain verify name after TC8 UPDATE ────────────
data.push(row(
  'http://localhost:3000/',
  [],
  'message', 'Updated Fixture Name',
  'SELECT',
  [['email', 'update.name@testplayright.com']],
  [['name', 'Updated Fixture Name']]
));

// ── TC15: SELECT — Chain verify status after TC9 UPDATE ──────────
data.push(row(
  'http://localhost:3000/',
  [],
  'message', 'Select Inactive User',
  'SELECT',
  [['email', 'update.status@testplayright.com']],
  [['status', 'inactive']]
));

// ── TC16: SELECT — Chain verify role after TC10 UPDATE ───────────
data.push(row(
  'http://localhost:3000/',
  [],
  'message', 'Select Admin User',
  'SELECT',
  [['email', 'update.role@testplayright.com']],
  [['role', 'admin']]
));

// ─── Write back ───────────────────────────────────────────────────
const newWs = XLSX.utils.aoa_to_sheet(data);
wb.Sheets[wb.SheetNames[0]] = newWs;
XLSX.writeFile(wb, filePath);

const newCases = data.length - cleaned.length;
console.log(`\n✅ TestCase.xlsx updated — added ${newCases} DB test cases (TC6–TC${5 + newCases})\n`);
console.log('  TC6  INSERT – TestInsert User (admin)          [PreClean=YES]');
console.log('  TC7  INSERT – Nguyễn Văn Test (moderator)      [PreClean=YES]');
console.log('  TC8  UPDATE – name → "Updated Fixture Name"');
console.log('  TC9  UPDATE – status → inactive');
console.log('  TC10 UPDATE – role → admin');
console.log('  TC11 SELECT – verify select.basic fixture');
console.log('  TC12 SELECT – verify select.admin fixture');
console.log('  TC13 SELECT – verify select.inactive fixture');
console.log('  TC14 SELECT – chain: verify name (after TC8)');
console.log('  TC15 SELECT – chain: verify status (after TC9)');
console.log('  TC16 SELECT – chain: verify role (after TC10)\n');
