package com.seal.oa.oa;

import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Set;

public final class ContractServiceType {
    public static final String DICT_TYPE = "crm_contract_service_type";
    public static final String FULL_RISK_TRANSFER = "full_risk_transfer";
    public static final String PARTIAL_RISK_TRANSFER = "partial_risk_transfer";
    public static final String POSITION_OUTSOURCING = "position_outsourcing";
    public static final String RECRUITMENT_OUTSOURCING = "recruitment_outsourcing";
    public static final String FULL_RISK_DISPATCH = "full_risk_dispatch_existing";
    public static final String PARTIAL_RISK_DISPATCH = "partial_risk_dispatch_existing";
    public static final String PAYROLL_ONLY = "payroll_only";
    public static final String SOCIAL_INSURANCE_ONLY = "social_insurance_only";
    public static final String PAYROLL_AND_SOCIAL = "payroll_and_social";
    public static final String LABOR_OUTSOURCING = "labor_outsourcing";
    public static final String BUSINESS_OUTSOURCING = "business_outsourcing";
    public static final String LABOR_DISPATCH = "labor_dispatch_recruitment";
    public static final String FLEXIBLE_EMPLOYMENT = "flexible_employment";
    public static final String PURE_RECRUITMENT = "pure_recruitment_agency";
    public static final Set<String> CODES = Set.of(
            FULL_RISK_TRANSFER, PARTIAL_RISK_TRANSFER, POSITION_OUTSOURCING, RECRUITMENT_OUTSOURCING,
            FULL_RISK_DISPATCH, PARTIAL_RISK_DISPATCH, PAYROLL_ONLY, SOCIAL_INSURANCE_ONLY,
            PAYROLL_AND_SOCIAL, LABOR_OUTSOURCING, BUSINESS_OUTSOURCING, LABOR_DISPATCH,
            FLEXIBLE_EMPLOYMENT, PURE_RECRUITMENT);

    private static final Map<String, String> LEGACY_LABELS = Map.of(
            "全风险转移外包", FULL_RISK_TRANSFER,
            "半风险转移外包", PARTIAL_RISK_TRANSFER,
            "岗位外包", POSITION_OUTSOURCING,
            "招聘外包", RECRUITMENT_OUTSOURCING);

    private ContractServiceType() {}

    public static String code(String value) {
        return LEGACY_LABELS.getOrDefault(value, value);
    }

    public static Map<String, String> defaults() {
        var result = new LinkedHashMap<String, String>();
        result.put(FULL_RISK_TRANSFER, "全风险转移外包");
        result.put(PARTIAL_RISK_TRANSFER, "半风险转移外包");
        result.put(PARTIAL_RISK_DISPATCH, "半风险劳务派遣（存量人员代管）");
        result.put(FULL_RISK_DISPATCH, "全风险劳务派遣（存量人员代管）");
        result.put(PAYROLL_ONLY, "纯代发薪资");
        result.put(SOCIAL_INSURANCE_ONLY, "纯代缴社保");
        result.put(PAYROLL_AND_SOCIAL, "代发薪资＋代缴社保");
        result.put(LABOR_OUTSOURCING, "劳务外包");
        result.put(POSITION_OUTSOURCING, "岗位外包");
        result.put(BUSINESS_OUTSOURCING, "业务外包");
        result.put(LABOR_DISPATCH, "劳务派遣（招聘交付）");
        result.put(FLEXIBLE_EMPLOYMENT, "灵活用工");
        result.put(RECRUITMENT_OUTSOURCING, "招聘外包");
        result.put(PURE_RECRUITMENT, "纯代理招聘");
        return result;
    }

    public static boolean requiresRecruitment(String code,Map<String,Object> config) {
        if(config.containsKey("recruitmentRequired")) return Boolean.TRUE.equals(config.get("recruitmentRequired"));
        return !Set.of(FULL_RISK_TRANSFER,PARTIAL_RISK_TRANSFER,FULL_RISK_DISPATCH,PARTIAL_RISK_DISPATCH,PAYROLL_ONLY,SOCIAL_INSURANCE_ONLY,PAYROLL_AND_SOCIAL).contains(code(code));
    }
    public static boolean requiresServiceJd(String code,Map<String,Object> config) {
        if(config.containsKey("serviceJdRequired")) return Boolean.TRUE.equals(config.get("serviceJdRequired"));
        return Set.of(FULL_RISK_TRANSFER,PARTIAL_RISK_TRANSFER,FULL_RISK_DISPATCH,PARTIAL_RISK_DISPATCH).contains(code(code));
    }
}
