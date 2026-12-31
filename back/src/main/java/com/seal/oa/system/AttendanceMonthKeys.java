package com.seal.oa.system;

import com.seal.oa.common.ApiException;
import java.util.*;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.jdbc.core.ConnectionCallback;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

/** One editable attendance sheet per company, month and kind. Archived sources remain auditable. */
final class AttendanceMonthKeys {
    private AttendanceMonthKeys() {}

    static void migrate(JdbcTemplate jdbc) {
        String schema = jdbc.execute((ConnectionCallback<String>) c ->
                c.getMetaData().getDatabaseProductName().equals("MySQL") ? c.getCatalog() : c.getSchema());
        addColumn(jdbc, schema, "oa_hr_attendance_batch", "tenant_id", "BIGINT NOT NULL DEFAULT 1");
        addColumn(jdbc, schema, "oa_hr_payroll", "attendance_revision", "INT");
        if (jdbc.queryForObject("""
                SELECT COUNT(*) FROM information_schema.table_constraints
                WHERE table_schema=? AND LOWER(table_name)='oa_hr_attendance_batch'
                  AND LOWER(constraint_name)='uk_attendance_month_kind'
                """, Integer.class, schema) > 0) return;

        // MySQL commits DDL implicitly. The data repair is atomic and safe to retry before adding the key.
        new TransactionTemplate(new DataSourceTransactionManager(jdbc.getDataSource()))
                .executeWithoutResult(tx -> consolidate(jdbc));
        jdbc.execute("ALTER TABLE oa_hr_attendance_batch ADD CONSTRAINT uk_attendance_month_kind"
                + " UNIQUE(tenant_id,period,kind,archive_active_slot)");
    }

    private static void addColumn(JdbcTemplate jdbc, String schema, String table, String column, String definition) {
        if (jdbc.queryForObject("SELECT COUNT(*) FROM information_schema.columns WHERE table_schema=?"
                + " AND LOWER(table_name)=? AND LOWER(column_name)=?", Integer.class, schema, table, column) == 0)
            jdbc.execute("ALTER TABLE " + table + " ADD COLUMN " + column + " " + definition);
    }

    // Called with raw visibility. Confirmation time must never make an older sheet win.
    static void consolidate(JdbcTemplate jdbc) {
        release(jdbc, null);
        var sheets = jdbc.queryForList("""
                SELECT b.id,b.period,b.kind,b.status,b.confirmed_by,b.tenant_id,
                       COALESCE(u.tenant_id,b.tenant_id) AS company_id
                FROM oa_hr_attendance_batch b LEFT JOIN sys_user u ON u.user_id=b.create_by
                LEFT JOIN (SELECT entity_id,MAX(create_time) AS changed FROM oa_hr_history
                    WHERE entity_type='attendance' AND action IN ('修改考勤','生成正常考勤','导入覆盖考勤')
                    GROUP BY entity_id) h ON h.entity_id=b.id
                WHERE b.archive_active_slot=1 AND NOT EXISTS
                    (SELECT 1 FROM sys_business_record_archive a WHERE a.table_name='oa_hr_attendance_batch'
                     AND %s)
                ORDER BY COALESCE(h.changed,b.create_time) DESC,b.id DESC FOR UPDATE
                """.formatted(BusinessCleanupSql.idEquals("a.record_id","b.id")));
        var current = new HashMap<List<Object>,Object>();
        for (var row : sheets) {
            Object id = row.get("id"), tenant = row.get("company_id");
            if (!tenant.equals(row.get("tenant_id")))
                jdbc.update("UPDATE oa_hr_attendance_batch SET tenant_id=? WHERE id=?", tenant, id);
            var key = List.of(tenant, row.get("period"), row.get("kind"));
            Object keep = current.putIfAbsent(key, id);
            if (keep == null) {
                if ("superseded".equals(row.get("status"))) {
                    String state = row.get("confirmed_by") == null ? "draft" : "confirmed";
                    jdbc.update("UPDATE oa_hr_attendance_batch SET status=?,revision=revision+1 WHERE id=?",state,id);
                    history(jdbc, id, "保留最新考勤", id);
                }
                continue;
            }
            jdbc.update("""
                    INSERT INTO sys_business_record_archive(table_name,record_id,tenant_id,original_status,operator_id)
                    VALUES('oa_hr_attendance_batch',?,?,?,0)
                    """, id.toString(), tenant, row.get("status"));
            jdbc.update("UPDATE oa_hr_attendance_batch SET archive_active_slot=NULL WHERE id=?",id);
            history(jdbc, id, "归档同月旧考勤", keep);
        }
        jdbc.update("""
                UPDATE oa_hr_payroll SET attendance_revision=(
                    SELECT a.revision FROM oa_hr_attendance_batch a WHERE a.id=oa_hr_payroll.attendance_id
                    AND a.status='confirmed' AND a.archive_active_slot=1)
                WHERE attendance_id IS NOT NULL AND attendance_revision IS NULL
                """);
    }

    private static void history(JdbcTemplate jdbc, Object id, String action, Object keep) {
        jdbc.update("INSERT INTO oa_hr_history(entity_type,entity_id,action,detail_json,operator_id)"
                + " VALUES('attendance',?,?,?,0)",id,action,"{\"currentId\":" + keep + "}");
    }

    static void release(JdbcTemplate jdbc, String operation) {
        String sql = "UPDATE oa_hr_attendance_batch SET archive_active_slot=NULL WHERE EXISTS ("
                + "SELECT 1 FROM sys_business_deleted_record d WHERE d.table_name='oa_hr_attendance_batch' AND "
                + BusinessCleanupSql.idEquals("d.record_id","oa_hr_attendance_batch.id");
        if (operation == null) jdbc.update(sql + ")");
        else jdbc.update(sql + " AND d.cleanup_id=?)",operation);
    }

    static void restore(JdbcTemplate jdbc, String operation) {
        try {
            jdbc.update("UPDATE oa_hr_attendance_batch SET archive_active_slot=1 WHERE EXISTS ("
                    + "SELECT 1 FROM sys_business_deleted_record d WHERE d.table_name='oa_hr_attendance_batch' AND "
                    + BusinessCleanupSql.idEquals("d.record_id","oa_hr_attendance_batch.id")
                    + " AND d.cleanup_id=?)", operation);
        } catch (DuplicateKeyException conflict) {
            throw new ApiException(409, "该月已有同类型考勤，无法恢复重复数据。本次未恢复任何记录。");
        }
    }
}
