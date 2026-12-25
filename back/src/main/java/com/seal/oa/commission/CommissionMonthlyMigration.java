package com.seal.oa.commission;

import org.springframework.boot.*;
import org.springframework.core.annotation.Order;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;
import java.util.*;

/** Multiple approved monthly differences may feed one regular payroll; source rows remain unique. */
@Component @Order(26)
public class CommissionMonthlyMigration implements ApplicationRunner {
    private final JdbcTemplate jdbc;
    public CommissionMonthlyMigration(JdbcTemplate jdbc){this.jdbc=jdbc;}
    @Override public void run(ApplicationArguments args) throws Exception {
        try(var c=Objects.requireNonNull(jdbc.getDataSource()).getConnection()) {
            boolean mysql="MySQL".equals(c.getMetaData().getDatabaseProductName());
            String schema=mysql?c.getCatalog():c.getSchema();
            var groups=new LinkedHashMap<String,List<String>>();
            jdbc.query("SELECT tc.constraint_name,k.column_name FROM information_schema.table_constraints tc JOIN information_schema.key_column_usage k ON k.constraint_name=tc.constraint_name AND k.table_name=tc.table_name AND k.table_schema=tc.table_schema WHERE LOWER(tc.table_schema)=LOWER(?) AND LOWER(tc.table_name)='oa_commission_batch' AND tc.constraint_type='UNIQUE' ORDER BY k.ordinal_position",rs->{groups.computeIfAbsent(rs.getString(1),key->new ArrayList<>()).add(rs.getString(2).toLowerCase(Locale.ROOT));},schema);
            for(var entry:groups.entrySet())if(entry.getValue().equals(List.of("payroll_id"))) {
                String quoted=mysql?"`"+entry.getKey().replace("`","``")+"`":"\""+entry.getKey().replace("\"","\"\"")+"\"";
                jdbc.execute("ALTER TABLE oa_commission_batch "+(mysql?"DROP INDEX ":"DROP CONSTRAINT ")+quoted);
            }
            boolean exists=false;
            try(var indexes=c.getMetaData().getIndexInfo(c.getCatalog(),c.getSchema(),"oa_commission_batch",false,false)) {
                while(indexes.next())if("idx_commission_batch_payroll".equalsIgnoreCase(indexes.getString("INDEX_NAME")))exists=true;
            }
            if(!exists)jdbc.execute("CREATE INDEX idx_commission_batch_payroll ON oa_commission_batch(payroll_id)");
        }
    }
}
