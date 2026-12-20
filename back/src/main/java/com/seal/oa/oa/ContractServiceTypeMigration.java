package com.seal.oa.oa;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.core.annotation.Order;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;
import java.util.*;

/** Classifications carry no rules. Freeze old defaults once, outside the original snapshots. */
@Component @Order(2)
public class ContractServiceTypeMigration implements ApplicationRunner {
    private final JdbcTemplate jdbc;private final ObjectMapper mapper;
    public ContractServiceTypeMigration(JdbcTemplate jdbc,ObjectMapper mapper){this.jdbc=jdbc;this.mapper=mapper;}
    @Override @Transactional
    public void run(ApplicationArguments args) throws Exception {
        if(!tableExists("oa_contract_service_compat"))jdbc.execute("CREATE TABLE oa_contract_service_compat(contract_id BIGINT NOT NULL,version_no INT NOT NULL,config_json TEXT NOT NULL,settlement_template VARCHAR(64),PRIMARY KEY(contract_id,version_no),FOREIGN KEY(contract_id) REFERENCES oa_crm_contract(id) ON DELETE CASCADE)");
        if(!tableExists("oa_contract_service_type_archive"))jdbc.execute("CREATE TABLE oa_contract_service_type_archive(dict_value VARCHAR(64) PRIMARY KEY,dict_label VARCHAR(100) NOT NULL,replacement_value VARCHAR(64),delete_time DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP)");
        String key="contract_service_classification_v1";
        if(jdbc.queryForObject("SELECT COUNT(*) FROM sys_permission_migration WHERE migration_key=?",Integer.class,key)>0)return;
        if(jdbc.queryForObject("SELECT COUNT(*) FROM sys_dict_type WHERE dict_type=?",Integer.class,ContractServiceType.DICT_TYPE)==0)
            jdbc.update("INSERT INTO sys_dict_type(dict_name,dict_type,status,remark) VALUES(?,?,'0',?)","合同服务类型",ContractServiceType.DICT_TYPE,"合同分类标识；业务由独立服务配置决定");
        if(jdbc.queryForObject("SELECT COUNT(*) FROM sys_dict_data WHERE dict_type=?",Integer.class,ContractServiceType.DICT_TYPE)==0){
            int sort=0;for(var item:ContractServiceType.defaults().entrySet())jdbc.update("INSERT INTO sys_dict_data(dict_sort,dict_label,dict_value,dict_type,css_class,list_class,is_default,status) VALUES(?,?,?,?,'','default','N','0')",++sort,item.getValue(),item.getKey(),ContractServiceType.DICT_TYPE);
        }
        for(var row:jdbc.queryForList("SELECT id,effective_version,service_type,service_config_json,settlement_template FROM oa_crm_contract")){
            String type=String.valueOf(row.get("service_type")),code=ContractServiceType.code(type);
            save(((Number)row.get("id")).longValue(),0,type,object(row.get("service_config_json")),row.get("settlement_template"));
            long version=((Number)row.get("effective_version")).longValue();
            if(version>0 && jdbc.queryForObject("SELECT COUNT(*) FROM oa_crm_contract_version WHERE contract_id=? AND version_no=?",Integer.class,row.get("id"),version)==0)
                save(((Number)row.get("id")).longValue(),version,type,object(row.get("service_config_json")),row.get("settlement_template"));
            if(!type.equals(code))jdbc.update("UPDATE oa_crm_contract SET service_type=? WHERE id=?",code,row.get("id"));
        }
        for(var row:jdbc.queryForList("SELECT contract_id,version_no,snapshot_json FROM oa_crm_contract_version")){
            var snapshot=object(row.get("snapshot_json"));save(((Number)row.get("contract_id")).longValue(),((Number)row.get("version_no")).longValue(),String.valueOf(snapshot.getOrDefault("serviceType","")),object(snapshot.get("serviceConfig")),snapshot.get("settlementTemplate"));
        }
        jdbc.update("INSERT INTO sys_permission_migration(migration_key) VALUES(?)",key);
    }
    private boolean tableExists(String name){return Boolean.TRUE.equals(jdbc.execute((org.springframework.jdbc.core.ConnectionCallback<Boolean>)connection->{try(var rows=connection.getMetaData().getTables(connection.getCatalog(),null,name,new String[]{"TABLE"})){return rows.next();}}));}
    private void save(long contract,long version,String type,Map<String,Object> config,Object template) throws Exception {
        if(jdbc.queryForObject("SELECT COUNT(*) FROM oa_contract_service_compat WHERE contract_id=? AND version_no=?",Integer.class,contract,version)>0)return;
        String code=ContractServiceType.code(type);
        boolean noRecruit=Set.of("full_risk_transfer","partial_risk_transfer","full_risk_dispatch_existing","partial_risk_dispatch_existing","payroll_only","social_insurance_only","payroll_and_social").contains(code);
        var compatibility=new LinkedHashMap<String,Object>();compatibility.put("recruitmentRequired",config.getOrDefault("recruitmentRequired",!noRecruit));
        String responsibility=String.valueOf(config.getOrDefault("responsibility",config.getOrDefault("riskSharing",code.startsWith("full_risk")?"full":code.startsWith("partial_risk")?"partial":"none")));
        compatibility.put("responsibility",Set.of("full","partial","none").contains(responsibility)?responsibility:"none");
        String selected=template==null?"":String.valueOf(template);
        if(selected.isBlank())selected=noRecruit?"payroll_service_fee_percentage":Set.of("pure_recruitment_agency","recruitment_outsourcing").contains(code)?"person_acceptance_amount":"unit_price_quantity";
        jdbc.update("INSERT INTO oa_contract_service_compat(contract_id,version_no,config_json,settlement_template) VALUES(?,?,?,?)",contract,version,mapper.writeValueAsString(compatibility),selected);
    }
    private Map<String,Object> object(Object value) throws Exception {if(value instanceof Map<?,?> map){var result=new LinkedHashMap<String,Object>();map.forEach((k,v)->result.put(String.valueOf(k),v));return result;}return value==null||String.valueOf(value).isBlank()?new LinkedHashMap<>():mapper.readValue(String.valueOf(value),new com.fasterxml.jackson.core.type.TypeReference<LinkedHashMap<String,Object>>(){});}
}
