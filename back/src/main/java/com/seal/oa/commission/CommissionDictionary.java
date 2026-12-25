package com.seal.oa.commission;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.seal.oa.common.*;
import com.seal.oa.auth.AuthContext;
import org.springframework.boot.*;
import org.springframework.core.annotation.Order;
import org.springframework.core.io.ClassPathResource;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.init.ResourceDatabasePopulator;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import java.util.*;

@Service @Order(25)
public class CommissionDictionary implements ApplicationRunner {
    public static final String TYPE="CommissionRules";
    private final JdbcTemplate jdbc;private final ObjectMapper mapper;
    public CommissionDictionary(JdbcTemplate jdbc,ObjectMapper mapper){this.jdbc=jdbc;this.mapper=mapper;}
    public Map<String,Object> object(Object value){if(value==null||value.toString().isBlank())return new LinkedHashMap<>();try{return mapper.readValue(value.toString(),new TypeReference<LinkedHashMap<String,Object>>(){});}catch(Exception e){throw new ApiException(409,"提成规则配置无法读取，请检查数据字典");}}
    public String json(Object value){try{return mapper.writeValueAsString(value);}catch(Exception e){throw new ApiException(400,"提成配置格式错误");}}
    @Override @Transactional public void run(ApplicationArguments args) {
        var populator=new ResourceDatabasePopulator(new ClassPathResource("department-commission.sql"));populator.setSqlScriptEncoding("UTF-8");populator.execute(jdbc.getDataSource());
        String marker="department_commission_dictionary_v1";
        if(jdbc.queryForObject("SELECT COUNT(*) FROM sys_permission_migration WHERE migration_key=?",Integer.class,marker)>0)return;
        jdbc.update("INSERT INTO sys_dict_type(dict_name,dict_type,status,remark) SELECT '各部门提成规则',?,'0','项目月度提成、主管累进、季度奖励及风险暂扣；按编码引用，业务单据冻结快照' WHERE NOT EXISTS(SELECT 1 FROM sys_dict_type WHERE dict_type=?)",TYPE,TYPE);
        String[][] seeds={{"transfer_monthly","转移外包月度提成","transfer"},{"position_monthly","岗位外包月度提成","position"},{"recruitment_monthly","代理招聘月度提成","recruitment"}};
        int sort=0;for(var seed:seeds){
            jdbc.update("INSERT INTO sys_dict_data(dict_sort,dict_label,dict_value,dict_type,list_class,is_default,status) SELECT ?,?,?,?,'default','N','0' WHERE NOT EXISTS(SELECT 1 FROM sys_dict_data WHERE dict_type=? AND dict_value=?)",++sort,seed[1],seed[0],TYPE,TYPE,seed[0]);
            jdbc.update("INSERT INTO oa_commission_dictionary(rule_code,config_json) SELECT ?,? WHERE NOT EXISTS(SELECT 1 FROM oa_commission_dictionary WHERE rule_code=?)",seed[0],json(DepartmentCommissionCalculator.defaults(seed[2])),seed[0]);
        }
        jdbc.update("INSERT INTO sys_module_action(module_id,action_code,action_name,permission_code,handler_key,builtin,status) SELECT 341410,'adjust','逐人核对调整提成','finance:commission:adjust','',0,'0' WHERE NOT EXISTS(SELECT 1 FROM sys_module_action WHERE module_id=341410 AND action_code='adjust')");
        // Existing generation rights do not silently grant financial overrides.
        jdbc.update("INSERT INTO sys_permission_migration(migration_key) VALUES(?)",marker);
    }
    public Map<String,Object> snapshot(String code){
        var rows=JdbcMaps.camelCase(jdbc.queryForList("SELECT d.dict_label,d.dict_value,c.config_json,c.revision FROM sys_dict_data d JOIN oa_commission_dictionary c ON c.rule_code=d.dict_value WHERE d.dict_type=? AND d.dict_value=? AND d.status='0'",TYPE,code));
        if(rows.size()!=1)throw new ApiException(400,"提成规则不存在、已删除或停用，请在基础数据字典中维护");
        var r=rows.get(0);return new LinkedHashMap<>(Map.of("code",code,"name",r.get("dictLabel"),"version",r.get("revision"),"config",object(r.get("configJson"))));
    }
    public List<Map<String,Object>> options(){return JdbcMaps.camelCase(jdbc.queryForList("SELECT d.dict_value AS code,d.dict_label AS name,c.revision,c.config_json FROM sys_dict_data d JOIN oa_commission_dictionary c ON c.rule_code=d.dict_value WHERE d.dict_type=? AND d.status='0' ORDER BY d.dict_sort,d.dict_code",TYPE)).stream().peek(r->{r.put("config",object(r.remove("configJson")));String type=ProjectNetProfitFormula.type(r);r.put("netProfitType",type);r.put("netProfitFormula",ProjectNetProfitFormula.formula(type));}).toList();}
    public void decorate(Map<String,Object> row){if(!TYPE.equals(row.get("dictType")))return;var found=JdbcMaps.camelCase(jdbc.queryForList("SELECT config_json,revision FROM oa_commission_dictionary WHERE rule_code=?",row.get("dictValue")));if(!found.isEmpty()){row.put("commissionConfig",object(found.get(0).get("configJson")));row.put("commissionRevision",found.get(0).get("revision"));}}
    public void validate(Map<String,Object> body,boolean editing){
        if(!TYPE.equals(body.get("dictType")))return;
        jdbc.queryForList("SELECT dict_id FROM sys_dict_type WHERE dict_type=? FOR UPDATE",TYPE);
        String code=Objects.toString(body.get("dictValue"),"").trim();if(!code.matches("[A-Za-z][A-Za-z0-9_]{0,63}"))throw new ApiException(400,"提成规则编码须以字母开头，仅含字母、数字、下划线，最多64位");body.put("dictValue",code);
        var old=JdbcMaps.camelCase(jdbc.queryForList("SELECT * FROM oa_commission_dictionary WHERE rule_code=? FOR UPDATE",code));
        if(!editing&&(!old.isEmpty()||jdbc.queryForObject("SELECT COUNT(*) FROM sys_dict_data WHERE dict_type=? AND dict_value=?",Integer.class,TYPE,code)>0))throw new ApiException(409,"规则编码已存在或曾被使用，请为新规则使用新编码");
        if(editing&&!old.isEmpty()&&CommissionService.number(body.get("commissionRevision"))!=CommissionService.number(old.get(0).get("revision")))throw new ApiException(409,"提成规则已修改，请重新打开后保存");
        if(!(body.get("commissionConfig") instanceof Map<?,?> raw))throw new ApiException(400,"请完善提成规则计算配置");
        var input=new LinkedHashMap<String,Object>();raw.forEach((k,v)->input.put(k.toString(),v));
        if(!input.containsKey("netProfitType")){var prior=old.isEmpty()?Map.<String,Object>of():object(old.get(0).get("configJson"));String type=ProjectNetProfitFormula.type(Map.of("code",code,"config",prior));if(type.isBlank()&&ProjectNetProfitFormula.LABELS.containsKey(CommissionService.text(input.get("template"))))type=CommissionService.text(input.get("template"));if(!type.isBlank())input.put("netProfitType",type);}
        if(CommissionService.text(input.get("netProfitType")).isBlank())throw new ApiException(400,"请选择项目净利润公式类型");
        body.put("commissionConfig",DepartmentCommissionCalculator.validateFourRates(input));
    }
    public void saved(Map<String,Object> body){
        if(!TYPE.equals(body.get("dictType")))return;String code=body.get("dictValue").toString();
        var old=jdbc.queryForList("SELECT config_json FROM oa_commission_dictionary WHERE rule_code=?",code);String next=json(body.get("commissionConfig"));
        if(old.isEmpty())jdbc.update("INSERT INTO oa_commission_dictionary(rule_code,config_json) VALUES(?,?)",code,next);
        else jdbc.update("UPDATE oa_commission_dictionary SET config_json=?,revision=revision+1,update_time=CURRENT_TIMESTAMP WHERE rule_code=?",next,code);
        jdbc.update("INSERT INTO oa_commission_history(tenant_id,entity_type,entity_id,action,detail_json,operator_id) VALUES(1,'dictionary',0,'维护提成字典规则',?,?)",json(Map.of("code",code,"before",old,"after",body)),AuthContext.userId());
    }
}
