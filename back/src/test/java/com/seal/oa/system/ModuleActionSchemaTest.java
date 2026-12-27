package com.seal.oa.system;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.Mockito.mock;

class ModuleActionSchemaTest {
    @Test void aColumnInAnotherSchemaDoesNotPreventUpgradingTheSelectedDatabase() {
        var jdbc=new JdbcTemplate(new DriverManagerDataSource("jdbc:h2:mem:action_schema_isolation;MODE=MySQL;DATABASE_TO_LOWER=TRUE;DB_CLOSE_DELAY=-1","sa",""));
        jdbc.execute("CREATE SCHEMA other_database");
        jdbc.execute("CREATE TABLE other_database.sys_module_action(workflow_name VARCHAR(120))");
        new ModuleActionService(jdbc,new ObjectMapper(),mock(ObjectProvider.class)).ensureTables();
        assertEquals(1,jdbc.queryForObject("SELECT COUNT(*) FROM information_schema.columns WHERE table_schema='public' AND table_name='sys_module_action' AND column_name='workflow_name'",Integer.class));
    }
}
