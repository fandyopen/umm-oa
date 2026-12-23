package com.seal.oa.delivery;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import java.util.UUID;
import static org.junit.jupiter.api.Assertions.*;

class ProjectHandoverReuseMigrationTest {
    @Test void upgradesExistingVersionsAndPreservesSharedHandoverWhenItsOriginalProjectIsDeleted()throws Exception {
        var jdbc=new JdbcTemplate(new DriverManagerDataSource("jdbc:h2:mem:handover_reuse_"+UUID.randomUUID()+";MODE=MySQL;DATABASE_TO_LOWER=TRUE;DB_CLOSE_DELAY=-1","sa",""));
        jdbc.execute("CREATE TABLE sys_permission_migration(migration_key VARCHAR(100) PRIMARY KEY)");
        jdbc.execute("CREATE TABLE oa_delivery_project(id BIGINT PRIMARY KEY,tenant_id BIGINT NOT NULL,status VARCHAR(24))");
        jdbc.execute("CREATE TABLE oa_project_handover(id BIGINT PRIMARY KEY,tenant_id BIGINT NOT NULL,project_id BIGINT NULL,contract_id BIGINT NOT NULL,title VARCHAR(200),version_no INT,data_json LONGTEXT,status VARCHAR(24),create_by BIGINT,FOREIGN KEY(project_id) REFERENCES oa_delivery_project(id) ON DELETE CASCADE)");
        jdbc.update("INSERT INTO oa_delivery_project VALUES(10,1,'cancelled'),(11,1,'active')");
        jdbc.update("INSERT INTO oa_project_handover VALUES(100,1,10,20,'原交接',1,'{\"requirements\":\"原内容\"}','confirmed',4),(101,1,10,20,'交接第二版',2,'{\"requirements\":\"第二版\"}','approved',4),(102,1,NULL,20,'独立交接',0,'{}','approved',4)");
        var migration=new ProjectHandoverReuseMigration(jdbc,new ObjectMapper());migration.run(null);
        assertEquals(101L,jdbc.queryForObject("SELECT handover_id FROM oa_project_handover_link WHERE project_id=10",Long.class));
        assertEquals(100L,jdbc.queryForObject("SELECT handover_source_id FROM oa_project_handover_link WHERE project_id=10",Long.class));
        assertEquals(2,jdbc.queryForObject("SELECT version_no FROM oa_project_handover_link WHERE project_id=10",Integer.class));
        String frozen=jdbc.queryForObject("SELECT snapshot_json FROM oa_project_handover_link WHERE project_id=10",String.class);
        jdbc.update("INSERT INTO oa_project_handover_link(project_id,tenant_id,handover_id,handover_source_id,version_no,snapshot_json) SELECT 11,tenant_id,handover_id,handover_source_id,version_no,snapshot_json FROM oa_project_handover_link WHERE project_id=10");
        migration.run(null);
        assertEquals(frozen,jdbc.queryForObject("SELECT snapshot_json FROM oa_project_handover_link WHERE project_id=10",String.class));
        assertEquals(2,jdbc.queryForObject("SELECT COUNT(*) FROM oa_project_handover_link",Integer.class));
        jdbc.update("DELETE FROM oa_delivery_project WHERE id=10");
        assertEquals(3,jdbc.queryForObject("SELECT COUNT(*) FROM oa_project_handover",Integer.class));
        assertNull(jdbc.queryForObject("SELECT project_id FROM oa_project_handover WHERE id=101",Long.class));
        assertEquals(frozen,jdbc.queryForObject("SELECT snapshot_json FROM oa_project_handover_link WHERE project_id=11",String.class));
        assertThrows(org.springframework.dao.DataIntegrityViolationException.class,()->jdbc.update("INSERT INTO oa_project_handover_link(project_id,tenant_id,handover_id,handover_source_id,version_no,snapshot_json) VALUES(11,1,102,102,1,'{}')"));
    }
}
