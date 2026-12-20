package com.seal.oa.oa;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.seal.oa.common.ApiException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import java.util.*;

/** Explicit settings; compatibility is saved separately from immutable signed snapshots. */
@Service
public class ContractServiceConfiguration {
    private final JdbcTemplate jdbc; private final ObjectMapper mapper;
    public ContractServiceConfiguration(JdbcTemplate jdbc,ObjectMapper mapper){this.jdbc=jdbc;this.mapper=mapper;}
    public Map<String,Object> config(long contract,long version,Map<String,Object> original){
        var result=new LinkedHashMap<String,Object>();
        var rows=jdbc.queryForList("SELECT config_json FROM oa_contract_service_compat WHERE contract_id=? AND version_no=?",contract,version);
        if(!rows.isEmpty())result.putAll(object(rows.get(0).get("config_json")));
        original.forEach((key,value)->{if(value!=null)result.put(key,value);});
        result.putIfAbsent("recruitmentRequired",false);result.putIfAbsent("responsibility","none");return result;
    }
    public String template(long contract,long version,Object existing){
        if(existing!=null&&!String.valueOf(existing).isBlank())return String.valueOf(existing);
        var rows=jdbc.queryForList("SELECT settlement_template FROM oa_contract_service_compat WHERE contract_id=? AND version_no=?",contract,version);
        return rows.isEmpty()||rows.get(0).get("settlement_template")==null?"unit_price_quantity":String.valueOf(rows.get(0).get("settlement_template"));
    }
    public Map<String,Object> snapshot(long contract,long version,Map<String,Object> original){
        var result=new LinkedHashMap<>(original);result.put("serviceConfig",config(contract,version,object(original.get("serviceConfig"))));
        result.put("settlementTemplate",template(contract,version,original.get("settlementTemplate")));return result;
    }
    public Map<String,Object> object(Object value){
        if(value instanceof Map<?,?> map){var result=new LinkedHashMap<String,Object>();map.forEach((k,v)->result.put(String.valueOf(k),v));return result;}
        if(value==null||String.valueOf(value).isBlank())return new LinkedHashMap<>();
        try{return mapper.readValue(String.valueOf(value),new TypeReference<LinkedHashMap<String,Object>>(){});}catch(Exception e){throw new ApiException(409,"合同服务配置格式错误，请核对历史记录");}
    }
}
