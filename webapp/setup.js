/**
 * Setup script: Creates table and inserts all fixture data.
 * Run before every test run:  node setup.js
 */
const mysql = require('mysql2/promise');

const DB_CONFIG = {
  host    : 'sql12.freesqldatabase.com',
  port    : 3306,
  user    : 'sql12821853',
  password: '6jnaZr3usu',
  database: 'sql12821853',
  charset : 'utf8mb4',
  connectTimeout: 15000
};

async function setup() {
  console.log('Connecting to database...');
  const conn = await mysql.createConnection(DB_CONFIG);
  console.log('✅ Connected!\n');

  // ── 1. Create table ─────────────────────────────────────────────
  await conn.execute(`
    CREATE TABLE IF NOT EXISTS test_users (
      id         INT AUTO_INCREMENT PRIMARY KEY,
      name       VARCHAR(150) NOT NULL,
      email      VARCHAR(150) NOT NULL UNIQUE,
      role       VARCHAR(50)  DEFAULT 'user',
      status     VARCHAR(20)  DEFAULT 'active',
      created_at TIMESTAMP    DEFAULT CURRENT_TIMESTAMP,
      updated_at DATETIME     DEFAULT NULL
    ) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci
  `);
  console.log('✅ Table test_users created/verified');

  // ── 2. Delete all @testplayright.com rows (clean slate) ─────────
  //    Includes fixture rows AND previous INSERT test residuals
  const [del] = await conn.execute(
    "DELETE FROM test_users WHERE email LIKE '%@testplayright.com'"
  );
  console.log(`🗑️  Removed ${del.affectedRows} old test rows`);

  // ── 3. Insert fixture rows ───────────────────────────────────────
  //    INSERT tests create their own rows (with DBPreClean=YES)
  //    UPDATE/SELECT tests use these pre-seeded rows
  await conn.execute(`
    INSERT INTO test_users (name, email, role, status) VALUES
      ('Fixture Update Name',   'update.name@testplayright.com',    'user',      'active'),
      ('Fixture Status User',   'update.status@testplayright.com',  'user',      'active'),
      ('Fixture Role User',     'update.role@testplayright.com',    'user',      'active'),
      ('Select Fixture User',   'select.basic@testplayright.com',   'moderator', 'active'),
      ('Select Admin User',     'select.admin@testplayright.com',   'admin',     'active'),
      ('Select Inactive User',  'select.inactive@testplayright.com','user',      'inactive')
  `);
  console.log('✅ Inserted 6 fixture rows');

  // ── 4. Verify ───────────────────────────────────────────────────
  const [rows] = await conn.execute(
    "SELECT id, name, email, role, status FROM test_users WHERE email LIKE '%@testplayright.com' ORDER BY id"
  );
  console.log('\nFixture data:');
  console.table(rows);

  await conn.end();
  console.log('\n✅ Setup complete! Run: node server.js (if not already running)');
  console.log('   Then:   .\\gradlew.bat test -Dheaded=true\n');
}

setup().catch(err => {
  console.error('❌ Setup failed:', err.message);
  process.exit(1);
});
