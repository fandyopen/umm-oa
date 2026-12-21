package com.seal.oa;

import com.seal.oa.system.BusinessCleanupSql;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import static org.junit.jupiter.api.Assertions.*;

class BusinessCleanupSqlTest {
    @Test void identifiersOfDifferentJdbcTypesMatchAndStringIdsRemainDistinct(){
        var jdbc=new JdbcTemplate(new DriverManagerDataSource("jdbc:h2:mem:cleanup_sql;MODE=MySQL;DB_CLOSE_DELAY=-1","sa",""));
        jdbc.execute("CREATE TABLE IF NOT EXISTS sys_business_deleted_record(table_name VARCHAR(100),record_id VARCHAR(128))");jdbc.execute("CREATE TABLE IF NOT EXISTS oa_merchant(id BIGINT,name VARCHAR(100))");jdbc.execute("DELETE FROM sys_business_deleted_record");jdbc.execute("DELETE FROM oa_merchant");
        jdbc.update("INSERT INTO oa_merchant VALUES(12345,'kept raw'),(12346,'visible')");jdbc.update("INSERT INTO sys_business_deleted_record VALUES('oa_merchant','12345')");
        assertEquals(1,jdbc.queryForObject(BusinessCleanupSql.rewrite("SELECT COUNT(*) FROM oa_merchant"),Integer.class));
        assertEquals(0,jdbc.update(BusinessCleanupSql.rewrite("UPDATE oa_merchant SET name='no' WHERE id=12345 OR id=3")));
        assertEquals(0,jdbc.update(BusinessCleanupSql.rewrite("DELETE FROM oa_merchant WHERE id=12345")));
        assertEquals("FROM oa_merchant",jdbc.queryForObject(BusinessCleanupSql.rewrite("SELECT 'FROM oa_merchant'"),String.class));
        assertFalse(BusinessCleanupSql.rewrite("SELECT * FROM oa_merchant a LEFT JOIN oa_merchant b ON b.id=a.id").contains(" oa_merchant a"));
        jdbc.execute("CREATE TABLE IF NOT EXISTS oa_process_instance(id VARCHAR(128))");jdbc.execute("DELETE FROM oa_process_instance");jdbc.update("INSERT INTO oa_process_instance VALUES('uuid-test-12345'),('uuid-test-12346')");jdbc.update("INSERT INTO sys_business_deleted_record VALUES('oa_process_instance','uuid-test-12345')");assertEquals(1,jdbc.queryForObject(BusinessCleanupSql.rewrite("SELECT COUNT(*) FROM oa_process_instance"),Integer.class));
        jdbc.execute("CREATE TABLE IF NOT EXISTS oa_hr_salary_effective(salary_id BIGINT,snapshot_json VARCHAR(100))");assertEquals(0,jdbc.queryForObject(BusinessCleanupSql.rewrite("SELECT COUNT(*) FROM oa_hr_salary_effective"),Integer.class));
    }
}
