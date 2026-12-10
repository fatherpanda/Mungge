package com.fnthero.manhwacloud.config;

import org.hibernate.community.dialect.SQLiteDialect;
import org.hibernate.type.SqlTypes;

/**
 * Custom SQLiteDialect aligning Hibernate 6 `ddl-auto: validate` column types
 * with SQLite's native storage classes (INTEGER, REAL, TEXT) used in Flyway DDL.
 */
public class ManhwaSqliteDialect extends SQLiteDialect {

    @Override
    protected String columnType(int sqlTypeCode) {
        return switch (sqlTypeCode) {
            case SqlTypes.BIGINT, SqlTypes.BOOLEAN, SqlTypes.BIT, SqlTypes.TINYINT, SqlTypes.SMALLINT -> "integer";
            case SqlTypes.DOUBLE, SqlTypes.FLOAT -> "real";
            case SqlTypes.VARCHAR, SqlTypes.NVARCHAR, SqlTypes.LONGVARCHAR, SqlTypes.CLOB -> "text";
            default -> super.columnType(sqlTypeCode);
        };
    }
}
