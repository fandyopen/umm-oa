package com.seal.oa.workflow;

import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.core.annotation.Order;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

@Component
@Order(29)
public class WorkflowHandlingMigration implements ApplicationRunner {
    private final JdbcTemplate jdbc;
    public WorkflowHandlingMigration(JdbcTemplate jdbc) {this.jdbc=jdbc;}
    @Override public void run(ApplicationArguments args) throws Exception {
        try(var connection=jdbc.getDataSource().getConnection()) {
            String schema="MySQL".equals(connection.getMetaData().getDatabaseProductName())?connection.getCatalog():connection.getSchema();
            if(jdbc.queryForObject("SELECT COUNT(*) FROM information_schema.columns WHERE LOWER(table_schema)=LOWER(?) AND LOWER(table_name)='oa_process_instance' AND LOWER(column_name)='form_process_json'",Integer.class,schema)==0)
                jdbc.execute("ALTER TABLE oa_process_instance ADD COLUMN form_process_json LONGTEXT");
            if(jdbc.queryForObject("SELECT COUNT(*) FROM information_schema.columns WHERE LOWER(table_schema)=LOWER(?) AND LOWER(table_name)='oa_process_task' AND LOWER(column_name)='handling_data_json'",Integer.class,schema)==0)
                jdbc.execute("ALTER TABLE oa_process_task ADD COLUMN handling_data_json TEXT");
            if(jdbc.queryForObject("SELECT COUNT(*) FROM information_schema.columns WHERE LOWER(table_schema)=LOWER(?) AND LOWER(table_name)='oa_delivery_project' AND LOWER(column_name)='handler_user_id'",Integer.class,schema)==0)
                jdbc.execute("ALTER TABLE oa_delivery_project ADD COLUMN handler_user_id BIGINT");
        }
    }
}
