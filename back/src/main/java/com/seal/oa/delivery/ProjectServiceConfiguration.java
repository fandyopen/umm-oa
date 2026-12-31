package com.seal.oa.delivery;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.seal.oa.common.ApiException;
import com.seal.oa.common.JdbcMaps;
import com.seal.oa.oa.ContractServiceConfiguration;
import com.seal.oa.oa.ContractServiceFeeRule;
import com.seal.oa.oa.MonthlySettlementCalculator;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.core.annotation.Order;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;

import java.math.BigDecimal;
import java.util.*;

/** Project-owned live settings; submitted documents keep their own frozen copies. */
@Service @Order(18)
public class ProjectServiceConfiguration implements ApplicationRunner {
    private final JdbcTemplate jdbc;
    private final ObjectMapper mapper;
    private final ContractServiceConfiguration contracts;
    public ProjectServiceConfiguration(JdbcTemplate jdbc,ObjectMapper mapper,ContractServiceConfiguration contracts) {this.jdbc=jdbc;this.mapper=mapper;this.contracts=contracts;}
    private static long id(Object value){return value==null?0:Long.parseLong(value.toString());}
    private static String text(Object value){return value==null?"":value.toString();}
    private String json(Object value){try{return mapper.writeValueAsString(value);}catch(Exception e){throw new ApiException(400,"项目服务配置格式错误");}}
    public Map<String,Object> snapshot(long project,Map<String,Object> contract) {
        var rows=JdbcMaps.camelCase(jdbc.queryForList("SELECT contract_id,service_settings_json,service_settings_version FROM oa_delivery_project WHERE id=?",project));
        var result=new LinkedHashMap<>(contract);
        if(result.isEmpty()&&!rows.isEmpty())result.putAll(inherited(id(rows.get(0).get("contractId"))));
        if(!rows.isEmpty()&&id(rows.get(0).get("serviceSettingsVersion"))>0) {
            result.putAll(contracts.object(rows.get(0).get("serviceSettingsJson")));
            result.put("projectServiceVersion",rows.get(0).get("serviceSettingsVersion"));
        }
        result.put("serviceConfig",ContractServiceFeeRule.settlementConfig(result.get("serviceFeeRule"),contracts.object(result.get("serviceConfig"))));
        return result;
    }
    public Map<String,Object> inherited(long contract) {
        var rows=JdbcMaps.camelCase(jdbc.queryForList("SELECT c.effective_version,c.service_type,v.snapshot_json FROM oa_crm_contract c LEFT JOIN oa_crm_contract_version v ON v.contract_id=c.id AND v.version_no=c.effective_version WHERE c.id=?",contract));
        if(rows.isEmpty())throw new ApiException(404,"合同不存在");
        var row=rows.get(0);var base=contracts.snapshot(contract,id(row.get("effectiveVersion")),contracts.object(row.get("snapshotJson")));
        var result=new LinkedHashMap<String,Object>();
        result.put("serviceConfig",base.getOrDefault("serviceConfig",Map.of()));
        result.put("serviceFeeRule",text(base.get("serviceFeeRule")));
        result.put("settlementTemplate",base.getOrDefault("settlementTemplate","unit_price_quantity"));
        return result;
    }
    public Map<String,Object> normalize(Map<String,Object> body,String previousRule) {
        var input=contracts.object(body.get("serviceConfig"));var config=new LinkedHashMap<String,Object>();
        for(String key:List.of("recruitmentRequired","payrollService","socialInsuranceService","housingFundService","commercialInsuranceService")) {
            if(input.containsKey(key)&&!(input.get(key) instanceof Boolean))throw new ApiException(400,"请选择有效的项目服务内容");
            config.put(key,Boolean.TRUE.equals(input.get(key)));
        }
        String rule=text(body.get("serviceFeeRule"));
        if(!rule.isBlank()&&!rule.equals(previousRule)&&jdbc.queryForObject("SELECT COUNT(*) FROM sys_dict_data WHERE dict_type='ServiceFeeRules' AND dict_value=? AND status='0'",Integer.class,rule)==0)throw new ApiException(400,"项目服务费规则无效或已停用");
        var percent=MonthlySettlementCalculator.nonnegative(input.get("serviceFeePercent"),"项目服务费比例");
        if(percent.compareTo(BigDecimal.valueOf(100))>0)throw new ApiException(400,"项目服务费比例不能超过100%");
        config.put("serviceFeePercent",ContractServiceFeeRule.percentage(rule)?percent:BigDecimal.ZERO);
        int guarantee;
        try{guarantee=new BigDecimal(String.valueOf(input.getOrDefault("guaranteeDays",0))).intValueExact();}catch(Exception e){throw new ApiException(400,"招聘保证期须为0至3650的整数");}
        if(guarantee<0||guarantee>3650)throw new ApiException(400,"招聘保证期须为0至3650的整数");
        config.put("guaranteeDays",Boolean.TRUE.equals(config.get("recruitmentRequired"))?guarantee:0);
        String employer=text(input.getOrDefault("employmentEmployer",Boolean.TRUE.equals(config.get("recruitmentRequired"))?"client":"company"));
        if(!Set.of("client","company").contains(employer))throw new ApiException(400,"请选择有效的人员劳动关系归属");
        config.put("employmentEmployer",employer);
        String mode=text(input.getOrDefault("pricingMode","separate"));
        if(!Set.of("separate","bundled").contains(mode)||"bundled".equals(mode)&&(!ContractServiceFeeRule.management(rule)||ContractServiceFeeRule.percentage(rule)))throw new ApiException(400,"综合报价仅适用于单价乘工作量规则");
        config.put("pricingMode",mode);
        if(ContractServiceFeeRule.management(rule)) {
            String unit=ContractServiceFeeRule.unit(rule,input);
            if(!Set.of("m","t","h","c").contains(unit)||jdbc.queryForObject("SELECT COUNT(*) FROM sys_dict_data WHERE dict_type='FeeJldw' AND dict_value=? AND status='0'",Integer.class,unit)==0)throw new ApiException(400,"请选择项目管理费计量单位");
            config.put("managementFeeUnit",unit);
            if(!text(input.get("signedUnitPrice")).isBlank())
                config.put("signedUnitPrice",MonthlySettlementCalculator.nonnegative(input.get("signedUnitPrice"),"签约服务单价"));
        }
        return new LinkedHashMap<>(Map.of("serviceConfig",config,"serviceFeeRule",rule,"settlementTemplate",ContractServiceFeeRule.settlementTemplate(rule,"unit_price_quantity")));
    }
    public void save(long project,Map<String,Object> settings) {
        jdbc.update("UPDATE oa_delivery_project SET service_settings_json=?,service_settings_version=service_settings_version+1 WHERE id=?",json(settings),project);
    }
    @Override public void run(ApplicationArguments args) throws Exception {
        // Also supports existing persistent H2 installations; MySQL normally gets these columns from its versioned migration.
        try(var connection=jdbc.getDataSource().getConnection()) {
            String schema=connection.getMetaData().getDatabaseProductName().equals("MySQL")?connection.getCatalog():connection.getSchema();
            for(String[] field:new String[][]{{"service_settings_json","LONGTEXT"},{"service_settings_version","INT NOT NULL DEFAULT 0"}})
                if(jdbc.queryForObject("SELECT COUNT(*) FROM information_schema.columns WHERE LOWER(table_schema)=LOWER(?) AND LOWER(table_name)='oa_delivery_project' AND LOWER(column_name)=?",Integer.class,schema,field[0])==0)jdbc.execute("ALTER TABLE oa_delivery_project ADD COLUMN "+field[0]+" "+field[1]);
        }
        for(var row:JdbcMaps.camelCase(jdbc.queryForList("SELECT p.id,p.contract_id,c.service_type AS contract_service_type FROM oa_delivery_project p JOIN oa_crm_contract c ON c.id=p.contract_id WHERE p.service_settings_version=0 ORDER BY p.id"))) {
            var inherited=inherited(id(row.get("contractId")));
            jdbc.update("UPDATE oa_delivery_project SET service_settings_json=?,service_settings_version=1,service_type=CASE WHEN service_type IS NULL OR service_type='' THEN ? ELSE service_type END WHERE id=? AND service_settings_version=0",json(inherited),row.get("contractServiceType"),row.get("id"));
        }
    }
}
