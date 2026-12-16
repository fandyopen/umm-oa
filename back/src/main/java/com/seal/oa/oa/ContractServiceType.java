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
    public static final Set<String> CODES = Set.of(
            FULL_RISK_TRANSFER, PARTIAL_RISK_TRANSFER, POSITION_OUTSOURCING, RECRUITMENT_OUTSOURCING);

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
        result.put(POSITION_OUTSOURCING, "岗位外包");
        result.put(RECRUITMENT_OUTSOURCING, "招聘外包");
        return result;
    }
}
