package com.seal.oa.system;

import com.seal.oa.common.ApiException;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.jdbc.core.JdbcTemplate;

/** Keep the unique regular payroll month in sync with reversible business cleanup. */
final class PayrollMonthKeys {
    private PayrollMonthKeys() {}

    // Called in raw cleanup scope, including for payrolls hidden before this repair.
    static void release(JdbcTemplate jdbc, String operation) {
        String sql = """
                SELECT p.id, p.period FROM oa_hr_payroll p
                JOIN sys_business_deleted_record d ON d.table_name='oa_hr_payroll' AND %s
                WHERE p.batch_type='regular' AND p.regular_key=p.period
                  AND p.status IN ('draft','rejected') AND p.published=0
                  AND (p.status='rejected' OR p.workflow_request_id IS NULL)
                """.formatted(BusinessCleanupSql.idEquals("d.record_id", "p.id"));
        var hidden = operation == null ? jdbc.queryForList(sql)
                : jdbc.queryForList(sql + " AND d.cleanup_id=?", operation);
        for (var row : hidden) {
            Object id = row.get("id");
            // Never strand an active commission or allow a second payout.
            if (BusinessCleanupScope.business(() -> jdbc.queryForObject(
                    "SELECT COUNT(*) FROM oa_commission_batch WHERE payroll_id=? AND status='linked'",
                    Integer.class, id)) > 0) continue;
            if (jdbc.queryForObject("""
                    SELECT COUNT(*) FROM oa_hr_payroll_item i JOIN oa_commission_line l ON l.payroll_item_id=i.id
                    WHERE i.payroll_id=? AND NOT EXISTS (
                        SELECT 1 FROM sys_business_deleted_record d WHERE d.table_name='oa_commission_line' AND %s)
                    """.formatted(BusinessCleanupSql.idEquals("d.record_id", "l.id")), Integer.class, id) > 0) continue;
            jdbc.update("""
                    UPDATE oa_hr_payroll SET regular_key=NULL
                    WHERE id=? AND regular_key=? AND batch_type='regular' AND published=0
                      AND (status='rejected' OR (status='draft' AND workflow_request_id IS NULL))
                      AND EXISTS (SELECT 1 FROM sys_business_deleted_record WHERE table_name='oa_hr_payroll' AND record_id=?)
                      AND NOT EXISTS (SELECT 1 FROM oa_hr_payment pay JOIN oa_hr_payroll_item i ON i.id=pay.item_id
                                      WHERE i.payroll_id=? AND pay.status='paid')
                    """, id, row.get("period"), id.toString(), id);
        }
    }

    // Reserve before removing markers. A conflicting restoration must roll back in its entirety.
    static void restore(JdbcTemplate jdbc, String operation) {
        var rows = jdbc.queryForList("""
                SELECT p.id, p.period FROM oa_hr_payroll p
                JOIN sys_business_deleted_record d ON d.table_name='oa_hr_payroll' AND %s
                WHERE d.cleanup_id=? AND p.batch_type='regular' AND p.regular_key IS NULL
                  AND p.status IN ('draft','rejected') FOR UPDATE
                """.formatted(BusinessCleanupSql.idEquals("d.record_id", "p.id")), operation);
        for (var row : rows) {
            try {
                jdbc.update("UPDATE oa_hr_payroll SET regular_key=period WHERE id=?", row.get("id"));
            } catch (DuplicateKeyException conflict) {
                throw new ApiException(409, row.get("period") + " 已有内部工资表，不能同时恢复旧工资。本次未恢复任何数据，请先核对该月工资。");
            }
        }
    }
}
