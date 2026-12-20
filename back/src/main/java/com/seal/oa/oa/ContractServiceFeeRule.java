package com.seal.oa.oa;

import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/** Dictionary values identify the business rule independently of editable labels. */
public final class ContractServiceFeeRule {
    private ContractServiceFeeRule() {}
    private static String code(Object value) { return value==null?"":String.valueOf(value).toLowerCase(Locale.ROOT); }
    public static boolean management(Object value) { return Set.of("fee1","fee2","fee3","fee4","fee6","per_month","per_day","per_hour","per_occasion").contains(code(value)); }
    public static boolean percentage(Object value) { return Set.of("fee5","fee6","fixed_percent").contains(code(value)); }
    public static boolean fixed(Object value) { return "fee7".equals(code(value)); }
    public static boolean supported(Object value) { return management(value)||percentage(value)||fixed(value); }
    public static String settlementTemplate(Object rule,String legacy) {
        if(!supported(rule)) return legacy;
        return fixed(rule)?"person_acceptance_amount":percentage(rule)?"payroll_service_fee_percentage":"unit_price_quantity";
    }
    public static String unit(Object rule,Map<String,Object> config) {
        Object selection=config.get("managementFeeUnit");String selected=selection==null?"":String.valueOf(selection);
        if(!selected.isBlank()) return selected;
        return switch(code(rule)) {
            case "fee2","per_day" -> "t";
            case "fee3","per_hour" -> "h";
            case "fee4","per_occasion" -> "c";
            case "per_month" -> "m";
            default -> "";
        };
    }
    public static Map<String,Object> settlementConfig(Object rule,Map<String,Object> config) {
        Map<String,Object> result=new LinkedHashMap<>(config);
        result.put("serviceFeeRule",rule==null?"":rule);
        // Fee1 previously meant the monthly management fee. Preserve that meaning in signed historical versions.
        if("fee1".equals(code(rule)) && unit(rule,config).isBlank()) result.put("managementFeeUnit","m");
        return result;
    }
}
