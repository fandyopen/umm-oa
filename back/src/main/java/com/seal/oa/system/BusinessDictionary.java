package com.seal.oa.system;

import com.seal.oa.common.ApiException;
import org.springframework.jdbc.core.JdbcTemplate;

import java.util.LinkedHashMap;
import java.util.Map;

/** Stable, centrally managed dictionaries used by business records. */
public final class BusinessDictionary {
    public static final String CONTRACT_SERVICE = "crm_contract_service_type";
    public static final String HR_EMPLOYMENT = "hr_employment_type";
    public static final String CUSTOMER_INDUSTRY = "crm_customer_industry";
    public static final String CUSTOMER_SCALE = "crm_customer_company_scale";
    public static final String CUSTOMER_NATURE = "crm_customer_enterprise_nature";
    public static final String CUSTOMER_SOURCE = "crm_customer_source";
    public static final String CUSTOMER_TAXPAYER = "crm_customer_taxpayer_type";

    private static final Map<String, String> CUSTOMER_COLUMNS = new LinkedHashMap<>();
    static {
        CUSTOMER_COLUMNS.put(CUSTOMER_INDUSTRY, "industry");
        CUSTOMER_COLUMNS.put(CUSTOMER_SCALE, "company_scale");
        CUSTOMER_COLUMNS.put(CUSTOMER_NATURE, "enterprise_nature");
        CUSTOMER_COLUMNS.put(CUSTOMER_SOURCE, "customer_source");
        CUSTOMER_COLUMNS.put(CUSTOMER_TAXPAYER, "taxpayer_type");
    }

    private BusinessDictionary() {}

    public static boolean managed(String type) {
        return OpportunityDictionaryMigration.TYPES.contains(type) || "CommissionRules".equals(type) || CONTRACT_SERVICE.equals(type) || HR_EMPLOYMENT.equals(type) || CUSTOMER_COLUMNS.containsKey(type);
    }

    public static boolean fixedOptions(String type) {
        return false;
    }

    public static boolean stableValue(String type) {
        return managed(type);
    }

    public static String customerColumn(String type) {
        return CUSTOMER_COLUMNS.get(type);
    }

    public static long customerReferences(JdbcTemplate jdbc, String type, Object value) {
        String column = customerColumn(type);
        if (column == null) return 0;
        Long count = jdbc.queryForObject("SELECT COUNT(*) FROM oa_merchant WHERE " + column + "=?", Long.class, value);
        return count == null ? 0 : count;
    }

    public static long employmentReferences(JdbcTemplate jdbc, Object value) {
        Long count = jdbc.queryForObject("SELECT COUNT(*) FROM oa_hr_employee WHERE employment_type=?", Long.class, value);
        return count == null ? 0 : count;
    }

    public static void requireDeletable(JdbcTemplate jdbc, String type, Object value) {
        if ("OpportunitySourceDetails".equals(type) && jdbc.queryForObject("SELECT COUNT(*) FROM oa_merchant WHERE source_detail=?",Long.class,value)>0)
            throw new ApiException(409,"已有客户引用此来源明细，请改用停用");
        if (CUSTOMER_SOURCE.equals(type)) {
            for (String code:jdbc.queryForList("SELECT dict_value FROM sys_dict_data WHERE dict_type='OpportunitySourceDetails'",String.class))
                if (code.startsWith(value+"_")) throw new ApiException(409,"请先处理此来源下的明细，或停用一级来源");
        }
        if (OpportunityDictionaryMigration.TYPES.contains(type)) {
            String field=switch(type){
                case "OpportunityTypes" -> "opportunityTypes";
                case "OpportunityInvoiceTypes" -> "invoiceTypes";
                case "OpportunityFollowupFrequency" -> "frequency";
                default -> "";
            };
            if(!field.isEmpty()) {
                var mapper=new com.fasterxml.jackson.databind.ObjectMapper();
                for(String json:jdbc.queryForList("SELECT payload_json FROM biz_record WHERE module='/project/business/list' UNION ALL SELECT payload_json FROM oa_workflow_request WHERE module_id=340590 AND status='running'",String.class)){
                    try {
                        var node=mapper.readTree(json).path(field);
                        if(node.isArray()){
                            for(var item:node) if(value.equals(item.asText()))throw new ApiException(409,"已有商机引用此选项，请改用停用");
                        }else if(value.equals(node.asText()))throw new ApiException(409,"已有商机引用此选项，请改用停用");
                    }catch(com.fasterxml.jackson.core.JsonProcessingException ex){
                        throw new ApiException(409,"商机历史格式异常，暂时无法检查引用");
                    }
                }
            }
        }
        if (CONTRACT_SERVICE.equals(type) && contractReferences(jdbc,value)>0) throw new ApiException(409, "已有合同或历史版本使用此分类，请停用或选择替代分类后删除");
        if (customerReferences(jdbc, type, value) > 0) throw new ApiException(409, "已有客户档案使用此选项，不能删除；可停用或修改显示名称");
        if (HR_EMPLOYMENT.equals(type) && employmentReferences(jdbc, value) > 0) throw new ApiException(409, "已有员工档案使用此选项，不能删除；可停用或修改显示名称");
    }
    public static long contractReferences(JdbcTemplate jdbc,Object value) {
        long count=jdbc.queryForObject("SELECT COUNT(*) FROM oa_crm_contract WHERE service_type=?",Long.class,value);
        count+=jdbc.queryForObject("SELECT COUNT(*) FROM oa_delivery_project WHERE service_type=?",Long.class,value);
        var mapper=new com.fasterxml.jackson.databind.ObjectMapper();
        for(String source:jdbc.queryForList("SELECT snapshot_json FROM oa_crm_contract_version",String.class)){
            try {String type=mapper.readTree(source).path("serviceType").asText();if(String.valueOf(value).equals(type)||String.valueOf(value).equals(com.seal.oa.oa.ContractServiceType.code(type)))count++;}
            catch(Exception e){throw new ApiException(409,"历史合同快照格式异常，暂不能确认分类未被使用");}
        }
        for(String source:jdbc.queryForList("SELECT data_json FROM oa_project_handover",String.class)){
            try {if(String.valueOf(value).equals(mapper.readTree(source).path("serviceType").asText()))count++;}
            catch(Exception e){throw new ApiException(409,"历史项目交接格式异常，暂不能确认分类未被使用");}
        }
        return count;
    }
}
