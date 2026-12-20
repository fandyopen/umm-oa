package com.seal.oa.oa;

import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.core.annotation.Order;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

@Component @Order(19)
public class FinanceContextMigration implements ApplicationRunner {
    private final JdbcTemplate jdbc;
    public FinanceContextMigration(JdbcTemplate jdbc){this.jdbc=jdbc;}
    @Override public void run(ApplicationArguments args) throws Exception {
        try(var c=jdbc.getDataSource().getConnection()) {
            String schema=c.getMetaData().getDatabaseProductName().equals("MySQL")?c.getCatalog():c.getSchema();
            if(jdbc.queryForObject("SELECT COUNT(*) FROM information_schema.columns WHERE LOWER(table_schema)=LOWER(?) AND LOWER(table_name)='oa_finance_record' AND LOWER(column_name)='context_json'",Integer.class,schema)==0)
                jdbc.execute("ALTER TABLE oa_finance_record ADD COLUMN context_json LONGTEXT");
        }
    }
}
