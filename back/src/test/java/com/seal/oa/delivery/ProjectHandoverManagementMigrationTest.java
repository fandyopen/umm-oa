package com.seal.oa.delivery;

import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import java.util.UUID;
import static org.junit.jupiter.api.Assertions.*;

class ProjectHandoverManagementMigrationTest {
    @ParameterizedTest
    @ValueSource(booleans={false,true})
    void repairsLegacySchemaEvenAfterPermissionMigrationWasRecorded(boolean partiallyMigrated) {
        var jdbc=new JdbcTemplate(new DriverManagerDataSource("jdbc:h2:mem:handover_upgrade_"+UUID.randomUUID()+";MODE=MySQL;DATABASE_TO_LOWER=TRUE;DB_CLOSE_DELAY=-1","sa",""));
        jdbc.execute("CREATE TABLE sys_permission_migration(migration_key VARCHAR(100) PRIMARY KEY)");
        jdbc.update("INSERT INTO sys_permission_migration VALUES('standalone_project_handover_management_v1')");
        jdbc.execute("CREATE TABLE oa_crm_contract(id BIGINT PRIMARY KEY,tenant_id BIGINT NOT NULL)");
        jdbc.execute("CREATE TABLE oa_delivery_project(id BIGINT PRIMARY KEY,contract_id BIGINT NOT NULL REFERENCES oa_crm_contract(id))");
        jdbc.execute("CREATE TABLE oa_project_handover(id BIGINT AUTO_INCREMENT PRIMARY KEY,project_id BIGINT NOT NULL REFERENCES oa_delivery_project(id),version_no INT NOT NULL,data_json TEXT NOT NULL,status VARCHAR(24) NOT NULL DEFAULT 'draft',UNIQUE(project_id,version_no)"+(partiallyMigrated?",tenant_id BIGINT,contract_id BIGINT":"")+")");
        jdbc.update("INSERT INTO oa_crm_contract VALUES(60,2)");
        jdbc.update("INSERT INTO oa_delivery_project VALUES(70,60)");
        jdbc.update("INSERT INTO oa_project_handover(project_id,version_no,data_json,status) VALUES(70,1,?,'confirmed')","{\"remark\":\"原交接资料\"}");

        var migration=new ProjectHandoverManagementMigration(jdbc);
        migration.run(null);
        var existing=jdbc.queryForMap("SELECT * FROM oa_project_handover WHERE project_id=70");
        assertEquals(60L,((Number)existing.get("contract_id")).longValue());
        assertEquals(2L,((Number)existing.get("tenant_id")).longValue());
        assertEquals("confirmed",existing.get("status"));
        assertEquals("{\"remark\":\"原交接资料\"}",existing.get("data_json"));
        assertEquals("",existing.get("title"));
        assertEquals(1,jdbc.update("INSERT INTO oa_project_handover(project_id,contract_id,tenant_id,title,version_no,data_json) VALUES(NULL,60,2,'销售先交接',0,'{}')"));
        migration.run(null);
        assertEquals(2,jdbc.queryForObject("SELECT COUNT(*) FROM oa_project_handover",Integer.class));
        assertEquals("销售先交接",jdbc.queryForObject("SELECT title FROM oa_project_handover WHERE project_id IS NULL",String.class));
        assertEquals(1,jdbc.queryForObject("SELECT COUNT(*) FROM information_schema.table_constraints WHERE table_name='oa_project_handover' AND constraint_type='FOREIGN KEY'",Integer.class));
    }
}
