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
        return CONTRACT_SERVICE.equals(type) || HR_EMPLOYMENT.equals(type) || CUSTOMER_COLUMNS.containsKey(type);
    }

    public static boolean fixedOptions(String type) {
        return CONTRACT_SERVICE.equals(type);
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
        if (CONTRACT_SERVICE.equals(type)) throw new ApiException(409, "合同服务类型为系统固定选项，不能删除，可停用选项");
        if (customerReferences(jdbc, type, value) > 0) throw new ApiException(409, "已有客户档案使用此选项，不能删除；可停用或修改显示名称");
        if (HR_EMPLOYMENT.equals(type) && employmentReferences(jdbc, value) > 0) throw new ApiException(409, "已有员工档案使用此选项，不能删除；可停用或修改显示名称");
    }
}
