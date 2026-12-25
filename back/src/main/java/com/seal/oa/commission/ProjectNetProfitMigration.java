package com.seal.oa.commission;

import org.springframework.boot.*;
import org.springframework.core.annotation.Order;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;
import java.util.*;

@Component @Order(29)
public class ProjectNetProfitMigration implements ApplicationRunner {
    private final JdbcTemplate jdbc;private final CommissionDictionary dictionary;
    public ProjectNetProfitMigration(JdbcTemplate jdbc,CommissionDictionary dictionary){this.jdbc=jdbc;this.dictionary=dictionary;}
    @Override @Transactional public void run(ApplicationArguments args){
        String marker="commission_project_net_profit_formula_v1";
        if(jdbc.queryForObject("SELECT COUNT(*) FROM sys_permission_migration WHERE migration_key=?",Integer.class,marker)>0)return;
        for(var row:jdbc.queryForList("SELECT rule_code,config_json FROM oa_commission_dictionary")){
            var config=dictionary.object(row.get("config_json"));if(config.containsKey("netProfitType"))continue;
            String type=ProjectNetProfitFormula.type(Map.of("code",row.get("rule_code"),"config",config));if(type.isBlank())continue;
            var before=new LinkedHashMap<>(config);config.put("netProfitType",type);
            jdbc.update("UPDATE oa_commission_dictionary SET config_json=?,revision=revision+1,update_time=CURRENT_TIMESTAMP WHERE rule_code=?",dictionary.json(config),row.get("rule_code"));
            jdbc.update("INSERT INTO oa_commission_history(tenant_id,entity_type,entity_id,action,detail_json,operator_id) VALUES(1,'dictionary',0,'关联项目净利润公式',?,1)",dictionary.json(Map.of("code",row.get("rule_code"),"before",before,"after",config)));
        }
        jdbc.update("INSERT INTO sys_permission_migration(migration_key) VALUES(?)",marker);
    }
}
