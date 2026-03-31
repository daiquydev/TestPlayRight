package testplayright.model;

/**
 * Database connection configuration read from Excel columns.
 */
public class DBConfig {

    public enum DBType { MYSQL, POSTGRESQL, SQLSERVER, ORACLE }
    public enum DBAction { INSERT, UPDATE, SELECT }

    private DBType dbType;
    private String dbUrl;       // host:port
    private String dbUser;
    private String dbPass;
    private String dbName;      // database/schema name
    private String dbTable;     // table to query
    private DBAction dbAction;  // INSERT | UPDATE | SELECT
    private int timeWindowSeconds; // for INSERT: how many seconds back to look (default 30)
    private String timeCol;        // datetime column name (default: created_at / updated_at)

    public DBConfig() {
        this.timeWindowSeconds = 30;
        this.timeCol = null; // resolved per dbAction at runtime
    }

    // --- Getters & Setters ---

    public DBType getDbType() { return dbType; }
    public void setDbType(DBType dbType) { this.dbType = dbType; }

    public String getDbUrl() { return dbUrl; }
    public void setDbUrl(String dbUrl) { this.dbUrl = dbUrl; }

    public String getDbUser() { return dbUser; }
    public void setDbUser(String dbUser) { this.dbUser = dbUser; }

    public String getDbPass() { return dbPass; }
    public void setDbPass(String dbPass) { this.dbPass = dbPass; }

    public String getDbName() { return dbName; }
    public void setDbName(String dbName) { this.dbName = dbName; }

    public String getDbTable() { return dbTable; }
    public void setDbTable(String dbTable) { this.dbTable = dbTable; }

    public DBAction getDbAction() { return dbAction; }
    public void setDbAction(DBAction dbAction) { this.dbAction = dbAction; }

    public int getTimeWindowSeconds() { return timeWindowSeconds; }
    public void setTimeWindowSeconds(int timeWindowSeconds) { this.timeWindowSeconds = timeWindowSeconds; }

    public String getTimeCol() { return timeCol; }
    public void setTimeCol(String timeCol) { this.timeCol = timeCol; }

    /**
     * Returns the effective time column based on DBAction.
     * INSERT → created_at, UPDATE → updated_at (unless overridden by TimeCol)
     */
    public String resolveTimeCol() {
        if (timeCol != null && !timeCol.isEmpty()) return timeCol;
        if (dbAction == DBAction.UPDATE) return "updated_at";
        return "created_at";
    }

    public boolean isValid() {
        return dbType != null && dbUrl != null && !dbUrl.isEmpty()
                && dbUser != null && dbTable != null && !dbTable.isEmpty()
                && dbAction != null;
    }

    @Override
    public String toString() {
        return String.format("DBConfig[%s @ %s/%s table=%s action=%s]",
                dbType, dbUrl, dbName, dbTable, dbAction);
    }
}
