package testplayright.db;

import testplayright.model.DBCheck;
import testplayright.model.DBConfig;
import testplayright.model.DBConfig.DBAction;
import testplayright.model.DBConfig.DBType;
import testplayright.model.DBValidationResult;

import java.sql.*;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Connects to a database and validates test expectations.
 *
 * Strategy by DBAction:
 *   INSERT → snapshot MAX(id) before click is stored externally,
 *            query: WHERE id > snapshot AND other_where AND created_at >= NOW()-window
 *   UPDATE → pure WHERE (QC knows which record), uses updated_at time window
 *   SELECT → pure WHERE, no time window
 */
public class DatabaseConnector {

    /**
     * Pre-clean: DELETE rows matching WHERE conditions BEFORE running UI steps.
     * Used when DBPreClean=YES in Excel — makes INSERT test cases idempotent
     * (can run multiple times without UNIQUE constraint errors).
     */
    public static void preClean(DBConfig config, DBCheck check) {
        if (config == null || !config.isValid()) return;
        if (check == null || check.getWhereClauses().isEmpty()) return;

        StringBuilder sql = new StringBuilder("DELETE FROM ")
                .append(config.getDbTable()).append(" WHERE 1=1");
        for (String[] w : check.getWhereClauses()) {
            sql.append(" AND ").append(w[0]).append(" = ?");
        }

        System.out.println("[DB] PreClean: " + sql);
        try (Connection conn = connect(config);
             PreparedStatement ps = conn.prepareStatement(sql.toString())) {
            int idx = 1;
            for (String[] w : check.getWhereClauses()) ps.setString(idx++, w[1]);
            int deleted = ps.executeUpdate();
            System.out.println("[DB] PreClean: deleted " + deleted + " row(s) from " + config.getDbTable());
        } catch (Exception e) {
            System.err.println("[DB] PreClean failed (non-fatal): " + e.getMessage());
        }
    }

    /**
     * Take a snapshot of MAX(id) from the target table BEFORE clicking submit.
     * Returns -1 if snapshot fails (e.g., table has no id column).
     */
    public static long snapshotMaxId(DBConfig config) {
        String sql = "SELECT COALESCE(MAX(id), 0) FROM " + config.getDbTable();
        try (Connection conn = connect(config);
             PreparedStatement ps = conn.prepareStatement(sql);
             ResultSet rs = ps.executeQuery()) {
            if (rs.next()) {
                long maxId = rs.getLong(1);
                System.out.println("[DB] Snapshot MAX(id) = " + maxId
                        + " from " + config.getDbTable());
                return maxId;
            }
        } catch (Exception e) {
            System.err.println("[DB] Snapshot failed (table may have no 'id' column): "
                    + e.getMessage());
        }
        return -1L;
    }

    /**
     * Validate DB data after UI action.
     *
     * @param config     DB connection config
     * @param check      WHERE + ASSERT column definitions
     * @param snapshotId For INSERT: id > snapshotId. Pass -1 to skip id filter.
     */
    public static DBValidationResult validate(DBConfig config,
                                              DBCheck check,
                                              long snapshotId) {
        if (config == null || !config.isValid()) {
            return DBValidationResult.skip();
        }
        if (check == null || !check.hasAsserts()) {
            return DBValidationResult.skip();
        }

        System.out.println("\n[DB] ─────────────────────────────────────────");
        System.out.println("[DB] Connecting " + config);

        try (Connection conn = connect(config)) {
            System.out.println("[DB] Connection OK");

            String query = buildQuery(config, check, snapshotId);
            System.out.println("[DB] Query: " + query);

            List<String[]> assertClauses = check.getAssertClauses();
            try (PreparedStatement ps = buildPreparedStatement(conn, query, config, check, snapshotId);
                 ResultSet rs = ps.executeQuery()) {

                if (!rs.next()) {
                    System.out.println("[DB] No rows found matching WHERE conditions");
                    return DBValidationResult.error("No rows found matching WHERE conditions");
                }

                // Compare each AssertCol
                Map<String, String[]> details = new LinkedHashMap<>();
                boolean allPassed = true;

                for (String[] assertPair : assertClauses) {
                    String col = assertPair[0];
                    String expected = assertPair[1];
                    String actual;
                    try {
                        actual = rs.getString(col);
                        if (actual == null) actual = "";
                    } catch (SQLException e) {
                        actual = "COLUMN_NOT_FOUND";
                    }

                    actual = actual.trim();
                    expected = expected.trim();
                    details.put(col, new String[]{expected, actual});

                    if (!expected.equals(actual)) {
                        allPassed = false;
                    }
                }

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

    // ────────────────────────────────────────────────────────────────
    // Query Builder
    // ────────────────────────────────────────────────────────────────

    private static String buildQuery(DBConfig config, DBCheck check, long snapshotId) {
        List<String[]> assertClauses = check.getAssertClauses();
        List<String[]> whereClauses  = check.getWhereClauses();
        DBAction action = config.getDbAction();
        DBType   type   = config.getDbType();

        // SELECT columns
        StringBuilder cols = new StringBuilder();
        for (String[] a : assertClauses) {
            if (cols.length() > 0) cols.append(", ");
            cols.append(a[0]);
        }

        StringBuilder sql = new StringBuilder();
        sql.append("SELECT ").append(cols)
           .append(" FROM ").append(config.getDbTable())
           .append(" WHERE 1=1");

        // WHERE conditions (QC-supplied)
        for (String[] w : whereClauses) {
            sql.append(" AND ").append(w[0]).append(" = ?");
        }

        // DBAction-specific conditions
        switch (action) {
            case INSERT:
                // id > snapshot (if snapshot available)
                if (snapshotId >= 0) {
                    sql.append(" AND id > ").append(snapshotId);
                }
                // time window on created_at
                sql.append(" AND ").append(config.resolveTimeCol())
                   .append(" >= ").append(nowMinusSeconds(type, config.getTimeWindowSeconds()));
                sql.append(" ORDER BY ").append(config.resolveTimeCol()).append(" DESC");
                break;

            case UPDATE:
                // time window on updated_at (helps filter right record if PK not available)
                sql.append(" AND ").append(config.resolveTimeCol())
                   .append(" >= ").append(nowMinusSeconds(type, config.getTimeWindowSeconds()));
                sql.append(" ORDER BY ").append(config.resolveTimeCol()).append(" DESC");
                break;

            case SELECT:
                // No time window — pure WHERE
                break;
        }

        // Return 1 row for INSERT/UPDATE
        if (action != DBAction.SELECT) {
            sql.append(limitOne(type));
        }

        return sql.toString();
    }

    private static PreparedStatement buildPreparedStatement(Connection conn,
                                                            String sql,
                                                            DBConfig config,
                                                            DBCheck check,
                                                            long snapshotId) throws SQLException {
        PreparedStatement ps = conn.prepareStatement(sql);
        int idx = 1;
        for (String[] w : check.getWhereClauses()) {
            ps.setString(idx++, w[1]);
        }
        return ps;
    }

    // ────────────────────────────────────────────────────────────────
    // SQL Syntax Helpers (per DB type)
    // ────────────────────────────────────────────────────────────────

    /**
     * Returns NOW()-N seconds expression for each DB type.
     */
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
            default:
                return "NOW() - INTERVAL " + seconds + " SECOND";
        }
    }

    /**
     * Returns LIMIT 1 clause for each DB type.
     */
    private static String limitOne(DBType type) {
        switch (type) {
            case SQLSERVER: return "";        // SQL Server uses TOP(1) in SELECT — handled separately
            case ORACLE:    return "";        // Oracle uses ROWNUM — handled separately
            default:        return " LIMIT 1";
        }
    }

    // ────────────────────────────────────────────────────────────────
    // JDBC Connection
    // ────────────────────────────────────────────────────────────────

    private static Connection connect(DBConfig config) throws SQLException {
        String url = buildJdbcUrl(config);
        System.out.println("[DB] JDBC URL: " + url);
        return DriverManager.getConnection(url, config.getDbUser(), config.getDbPass());
    }

    private static String buildJdbcUrl(DBConfig config) {
        String host = config.getDbUrl();  // e.g. "localhost:3306"
        String name = config.getDbName();
        switch (config.getDbType()) {
            case MYSQL:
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
            default:
                throw new IllegalArgumentException("Unsupported DBType: " + config.getDbType());
        }
    }
}
