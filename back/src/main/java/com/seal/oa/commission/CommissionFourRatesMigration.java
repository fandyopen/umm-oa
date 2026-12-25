package com.seal.oa.commission;

import org.springframework.boot.*;
import org.springframework.core.annotation.Order;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;
import java.util.*;

/** Simplify editable rules once. Business plan, accounting and approved snapshots are left intact. */
@Component @Order(27)
public class CommissionFourRatesMigration implements ApplicationRunner {
    private final JdbcTemplate jdbc;private final CommissionDictionary dictionary;
    public CommissionFourRatesMigration(JdbcTemplate jdbc,CommissionDictionary dictionary){this.jdbc=jdbc;this.dictionary=dictionary;}
    @Override @Transactional public void run(ApplicationArguments args){
        String marker="department_commission_four_rates_v2";
        if(jdbc.queryForObject("SELECT COUNT(*) FROM sys_permission_migration WHERE migration_key=?",Integer.class,marker)>0)return;
        for(var row:jdbc.queryForList("SELECT rule_code,config_json FROM oa_commission_dictionary")){
            var old=dictionary.object(row.get("config_json"));if(DepartmentCommissionCalculator.simple(old))continue;
            var next=DepartmentCommissionCalculator.fourRates(old);
            jdbc.update("UPDATE oa_commission_dictionary SET config_json=?,revision=revision+1,update_time=CURRENT_TIMESTAMP WHERE rule_code=?",dictionary.json(next),row.get("rule_code"));
            jdbc.update("INSERT INTO oa_commission_history(tenant_id,entity_type,entity_id,action,detail_json,operator_id) VALUES(1,'dictionary',0,'简化为四部门比例',?,1)",dictionary.json(Map.of("code",row.get("rule_code"),"before",old,"after",next)));
        }
        // Unaccounted plans can adopt the simplified configuration. Once any bill has frozen a
        // plan, preserve that plan and every bill snapshot; subsequent versions are selected explicitly.
        var frozen=new HashSet<Long>();
        for(var row:jdbc.queryForList("SELECT plan_json FROM oa_commission_statement_basis")) {
            var snapshot=dictionary.object(row.get("plan_json"));frozen.add(CommissionService.number(snapshot.get("planId")));
        }
        for(var row:jdbc.queryForList("SELECT id,tenant_id,effective_month,rule_code,snapshot_json FROM oa_commission_plan")) {
            long id=CommissionService.number(row.get("id"));if(frozen.contains(id))continue;
            var before=dictionary.object(row.get("snapshot_json"));
            var rule=copy(before.get("rule"));if(DepartmentCommissionCalculator.simple(copy(rule.get("config"))))continue;
            var current=jdbc.queryForList("SELECT config_json,revision FROM oa_commission_dictionary WHERE rule_code=?",row.get("rule_code"));if(current.isEmpty())continue;
            rule.put("config",dictionary.object(current.get(0).get("config_json")));rule.put("version",current.get(0).get("revision"));
            var options=copy(before.get("options"));options.put("cooperationStart",row.get("effective_month"));options.put("pmCoefficient",100);options.put("supervisorEnabled",false);
            var people=new ArrayList<Object>();
            if(before.get("participants") instanceof List<?> participants)for(Object participant:participants){var person=copy(participant);if(Set.of("development","pm","commercial","backoffice").contains(String.valueOf(person.get("side"))))people.add(person);}
            var after=new LinkedHashMap<>(before);after.put("rule",rule);after.put("options",options);after.put("participants",people);
            jdbc.update("UPDATE oa_commission_plan SET snapshot_json=?,revision=revision+1,update_time=CURRENT_TIMESTAMP WHERE id=?",dictionary.json(after),id);
            jdbc.update("INSERT INTO oa_commission_history(tenant_id,entity_type,entity_id,action,detail_json,operator_id) VALUES(?,'plan',?,'未核定方案切换四部门比例',?,1)",row.get("tenant_id"),id,dictionary.json(Map.of("before",before,"after",after)));
        }
        jdbc.update("UPDATE sys_dict_type SET remark='仅配置销售、PM、商务、中后台四个比例；统一按核定毛利计算' WHERE dict_type=?",CommissionDictionary.TYPE);
        jdbc.update("INSERT INTO sys_permission_migration(migration_key) VALUES(?)",marker);
    }
    private static Map<String,Object> copy(Object value){var result=new LinkedHashMap<String,Object>();if(value instanceof Map<?,?> map)map.forEach((k,v)->result.put(String.valueOf(k),v));return result;}
}
