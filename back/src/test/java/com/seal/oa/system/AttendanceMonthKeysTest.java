package com.seal.oa.system;

import static org.junit.jupiter.api.Assertions.*;

import com.seal.oa.common.ApiException;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;

class AttendanceMonthKeysTest {
    @Test
    void latestContentWinsOverLaterConfirmationWithoutBreakingPayrollOrReactivatingDeletedSheets() {
        var jdbc = new JdbcTemplate(new DriverManagerDataSource("jdbc:h2:mem:" + UUID.randomUUID()
                + ";MODE=MySQL;DATABASE_TO_LOWER=TRUE;DB_CLOSE_DELAY=-1","sa",""));
        jdbc.execute("CREATE TABLE sys_user(user_id BIGINT PRIMARY KEY, tenant_id BIGINT)");
        jdbc.execute("CREATE TABLE sys_business_deleted_record(table_name VARCHAR(100),record_id VARCHAR(128),cleanup_id VARCHAR(36))");
        jdbc.execute("CREATE TABLE sys_business_record_archive(table_name VARCHAR(100),record_id VARCHAR(128),"
                + " tenant_id BIGINT, original_status VARCHAR(32),operator_id BIGINT,PRIMARY KEY(table_name,record_id))");
        jdbc.execute("CREATE TABLE oa_hr_history(entity_type VARCHAR(24),entity_id BIGINT,action VARCHAR(100),"
                + " detail_json TEXT,operator_id BIGINT,create_time TIMESTAMP DEFAULT CURRENT_TIMESTAMP)");
        jdbc.execute("CREATE TABLE oa_hr_attendance_batch(id BIGINT PRIMARY KEY,period VARCHAR(7),kind VARCHAR(16),"
                + " status VARCHAR(24),confirmed_by BIGINT,create_by BIGINT,revision INT,archive_active_slot INT DEFAULT 1,"
                + " create_time TIMESTAMP DEFAULT CURRENT_TIMESTAMP)");
        jdbc.execute("CREATE TABLE oa_hr_payroll(id BIGINT PRIMARY KEY, attendance_id BIGINT, verified INT,commission INT)");
        jdbc.update("INSERT INTO sys_user VALUES(1,1),(2,2)");
        jdbc.update("INSERT INTO oa_hr_attendance_batch(id,period,kind,status,confirmed_by,create_by,revision) VALUES"
                + "(10,'2026-12','monthly','draft',NULL,1,0),(11,'2026-12','monthly','confirmed',1,1,1),"
                + "(12,'2026-12','monthly','superseded',1,1,2),(13,'2026-12','daily','draft',NULL,1,0),"
                + "(14,'2026-12','monthly','draft',NULL,2,0),(15,'2026-12','monthly','draft',NULL,1,0)");
        jdbc.update("INSERT INTO oa_hr_history(entity_type,entity_id,action,create_time) VALUES('attendance',11,'确认考勤','2030-01-01')");
        jdbc.update("INSERT INTO sys_business_deleted_record VALUES('oa_hr_attendance_batch','15','removed')");
        jdbc.update("INSERT INTO oa_hr_payroll VALUES(34,12,43,300)");
        AttendanceMonthKeys.migrate(jdbc);
        AttendanceMonthKeys.migrate(jdbc);
        assertEquals(2,jdbc.queryForObject("SELECT COUNT(*) FROM sys_business_record_archive",Integer.class));
        assertEquals(3,jdbc.queryForObject("SELECT COUNT(*) FROM oa_hr_attendance_batch WHERE archive_active_slot=1",Integer.class));
        assertEquals(1,jdbc.queryForObject("SELECT COUNT(*) FROM oa_hr_payroll p JOIN oa_hr_attendance_batch a"
                + " ON a.id=p.attendance_id WHERE p.id=34 AND a.id=12 AND a.status='confirmed' AND a.archive_active_slot=1"
                + " AND p.attendance_revision=a.revision AND p.verified=43 AND p.commission=300",Integer.class));
        assertThrows(DuplicateKeyException.class, () -> jdbc.update(
                "INSERT INTO oa_hr_attendance_batch(id,period,kind) VALUES(16,'2026-12','monthly')"));
        assertEquals(409,assertThrows(ApiException.class, () -> AttendanceMonthKeys.restore(jdbc,"removed")).code());
        jdbc.update("INSERT INTO sys_business_deleted_record VALUES('oa_hr_attendance_batch','12','recent')");
        AttendanceMonthKeys.release(jdbc,"recent");
        AttendanceMonthKeys.restore(jdbc,"removed");
        assertEquals(1,jdbc.queryForObject("SELECT archive_active_slot FROM oa_hr_attendance_batch WHERE id=15",Integer.class));
    }
}
