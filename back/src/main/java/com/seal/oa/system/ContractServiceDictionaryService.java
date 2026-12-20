package com.seal.oa.system;

import com.seal.oa.common.ApiException;
import com.seal.oa.common.JdbcMaps;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import java.util.*;

/** Classification maintenance never changes business settings or original approval snapshots. */
@Service
public class ContractServiceDictionaryService {
    private final JdbcTemplate jdbc;
    public ContractServiceDictionaryService(JdbcTemplate jdbc){this.jdbc=jdbc;}
    private void lockType(){jdbc.queryForList("SELECT dict_id FROM sys_dict_type WHERE dict_type=? FOR UPDATE",BusinessDictionary.CONTRACT_SERVICE);}
    private Map<String,Object> row(long code){var rows=JdbcMaps.camelCase(jdbc.queryForList("SELECT * FROM sys_dict_data WHERE dict_code=? FOR UPDATE",code));if(rows.isEmpty())throw new ApiException(404,"字典选项不存在，请刷新");return rows.get(0);}
    public void validateNew(Map<String,Object> body){
        if(!BusinessDictionary.CONTRACT_SERVICE.equals(body.get("dictType")))return;lockType();
        String value=Objects.toString(body.get("dictValue"),"").trim(),label=Objects.toString(body.get("dictLabel"),"").trim();
        if(value.isBlank()||value.length()>64||label.isBlank()||label.length()>100)throw new ApiException(400,"请填写分类名称和不超过64字的唯一编码");
        if(jdbc.queryForObject("SELECT COUNT(*) FROM sys_dict_data WHERE dict_type=? AND dict_value=?",Long.class,BusinessDictionary.CONTRACT_SERVICE,value)>0||jdbc.queryForObject("SELECT COUNT(*) FROM oa_contract_service_type_archive WHERE dict_value=?",Long.class,value)>0)throw new ApiException(409,"分类编码已存在或曾用于历史记录，请使用新编码");
        body.put("dictValue",value);body.put("dictLabel",label);
    }
    @Transactional(readOnly=true)
    public Map<String,Object> usage(long code){
        var rows=JdbcMaps.camelCase(jdbc.queryForList("SELECT * FROM sys_dict_data WHERE dict_code=?",code));if(rows.isEmpty())throw new ApiException(404,"字典选项不存在");var option=rows.get(0);
        if(!BusinessDictionary.CONTRACT_SERVICE.equals(option.get("dictType")))return Map.of("references",0,"options",List.of());
        return Map.of("references",BusinessDictionary.contractReferences(jdbc,option.get("dictValue")),"options",JdbcMaps.camelCase(jdbc.queryForList("SELECT dict_value,dict_label FROM sys_dict_data WHERE dict_type=? AND status='0' AND dict_code<>? ORDER BY dict_sort,dict_code",BusinessDictionary.CONTRACT_SERVICE,code)));
    }
    private void archive(Map<String,Object> row,String replacement){
        jdbc.update("INSERT INTO oa_contract_service_type_archive(dict_value,dict_label,replacement_value) SELECT ?,?,? WHERE NOT EXISTS(SELECT 1 FROM oa_contract_service_type_archive WHERE dict_value=?)",row.get("dictValue"),row.get("dictLabel"),replacement,row.get("dictValue"));
    }
    @Transactional
    public void delete(String codes){
        lockType();var selected=new ArrayList<Map<String,Object>>();
        for(long code:codes(codes)){var option=row(code);BusinessDictionary.requireDeletable(jdbc,String.valueOf(option.get("dictType")),option.get("dictValue"));selected.add(option);}
        for(var option:selected){if(BusinessDictionary.CONTRACT_SERVICE.equals(option.get("dictType")))archive(option,null);jdbc.update("DELETE FROM sys_dict_data WHERE dict_code=?",option.get("dictCode"));}
    }
    @Transactional
    public Map<String,Object> replaceAndDelete(long code,String replacement){
        lockType();var option=row(code);if(!BusinessDictionary.CONTRACT_SERVICE.equals(option.get("dictType")))throw new ApiException(400,"仅支持替换合同服务分类");
        var targets=jdbc.queryForList("SELECT dict_value FROM sys_dict_data WHERE dict_type=? AND dict_value=? AND status='0' AND dict_code<>? FOR UPDATE",BusinessDictionary.CONTRACT_SERVICE,replacement,code);
        if(targets.size()!=1)throw new ApiException(400,"请选择其他启用的替代分类");
        int count=jdbc.update("UPDATE oa_crm_contract SET service_type=?,update_time=CURRENT_TIMESTAMP WHERE service_type=?",replacement,option.get("dictValue"));
        count+=jdbc.update("UPDATE oa_delivery_project SET service_type=?,update_time=CURRENT_TIMESTAMP WHERE service_type=?",replacement,option.get("dictValue"));
        archive(option,replacement);jdbc.update("DELETE FROM sys_dict_data WHERE dict_code=?",code);
        return Map.of("reclassifiedContracts",count);
    }
    private List<Long> codes(String value){try{var codes=Arrays.stream(value.split(",")).map(Long::parseLong).distinct().sorted().toList();if(codes.isEmpty()||codes.size()>1000||codes.stream().anyMatch(id->id<=0))throw new IllegalArgumentException();return codes;}catch(Exception e){throw new ApiException(400,"字典选项编号无效");}}
}
