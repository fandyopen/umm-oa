package com.seal.oa.commission;

import com.seal.oa.auth.AuthContext;
import com.seal.oa.common.*;
import com.seal.oa.system.SystemService;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import java.util.*;
import static com.seal.oa.commission.CommissionService.*;

/** Company-wide schemes and dictionary maintenance share the same rows and version checks. */
@Service
public class CommissionBaseSchemeService {
    private final JdbcTemplate jdbc;private final CommissionDictionary dictionary;private final SystemService system;
    public CommissionBaseSchemeService(JdbcTemplate jdbc,CommissionDictionary dictionary,SystemService system){this.jdbc=jdbc;this.dictionary=dictionary;this.system=system;}
    private void require(String action){if(!system.hasModuleAction(AuthContext.userId(),CommissionService.MODULE,action))throw new ApiException(403,"没有基础提成方案"+("rule".equals(action)?"维护":"查看")+"权限");}
    public List<Map<String,Object>> list(){
        require("access");var rows=JdbcMaps.camelCase(jdbc.queryForList("SELECT d.dict_code AS id,d.dict_value AS code,d.dict_label AS name,d.status,c.revision,c.config_json,c.update_time FROM sys_dict_data d JOIN oa_commission_dictionary c ON c.rule_code=d.dict_value WHERE d.dict_type=? ORDER BY d.dict_sort,d.dict_code",CommissionDictionary.TYPE));
        for(var row:rows)row.put("config",dictionary.object(row.remove("configJson")));return rows;
    }
    @Transactional public Map<String,Object> save(Long id,Map<String,Object> input){
        require("rule");jdbc.queryForList("SELECT dict_id FROM sys_dict_type WHERE dict_type=? FOR UPDATE",CommissionDictionary.TYPE);
        String name=required(input.get("name"),100);String status=text(input.getOrDefault("status","0"));if(!Set.of("0","1").contains(status))throw new ApiException(400,"请选择有效的方案状态");
        var old=id==null?List.<Map<String,Object>>of():JdbcMaps.camelCase(jdbc.queryForList("SELECT d.dict_code,d.dict_value,c.revision FROM sys_dict_data d JOIN oa_commission_dictionary c ON c.rule_code=d.dict_value WHERE d.dict_code=? AND d.dict_type=? FOR UPDATE",id,CommissionDictionary.TYPE));
        if(id!=null&&old.isEmpty())throw new ApiException(404,"基础提成方案不存在或已删除，请刷新后重试");
        if(id!=null&&(input.get("revision")==null||number(input.get("revision"))!=number(old.get(0).get("revision"))))throw new ApiException(409,"基础提成方案已修改，请重新打开后保存");
        if(!(input.get("config") instanceof Map<?,?> raw))throw new ApiException(400,"请填写四个部门的提成比例");
        var config=new LinkedHashMap<String,Object>();raw.forEach((k,v)->config.put(k.toString(),v));
        for(String key:List.of("salesRate","pmRate","commercialRate","backofficeRate"))if(config.get(key)==null)throw new ApiException(400,"请填写销售、PM、商务、中后台四个比例，不参与时填0");
        String code=id==null?"scheme_"+UUID.randomUUID().toString().replace("-",""):text(old.get(0).get("dictValue"));
        var body=new LinkedHashMap<String,Object>();body.put("dictType",CommissionDictionary.TYPE);body.put("dictValue",code);body.put("commissionConfig",config);body.put("commissionRevision",id==null?0:input.get("revision"));
        dictionary.validate(body,id!=null);
        if(id==null)jdbc.update("INSERT INTO sys_dict_data(dict_sort,dict_label,dict_value,dict_type,list_class,is_default,status) VALUES(0,?,?,?,'default','N',?)",name,code,CommissionDictionary.TYPE,status);
        else jdbc.update("UPDATE sys_dict_data SET dict_label=?,status=? WHERE dict_code=? AND dict_type=?",name,status,id,CommissionDictionary.TYPE);
        dictionary.saved(body);
        return Map.of("code",code,"name",name);
    }
}
