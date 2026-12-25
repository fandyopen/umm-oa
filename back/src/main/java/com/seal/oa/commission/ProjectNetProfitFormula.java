package com.seal.oa.commission;

import com.seal.oa.common.ApiException;
import java.math.BigDecimal;
import java.util.*;
import static com.seal.oa.commission.CommissionService.*;

/** Stable formula identifiers, independent of mutable scheme labels and contract service types. */
public final class ProjectNetProfitFormula {
    private ProjectNetProfitFormula() {}
    public static final Map<String,String> LABELS=Map.of("transfer","转移外包","position","岗位外包","recruitment","代理招聘");
    public static String type(Map<String,Object> rule){
        Object raw=rule.get("config");Map<?,?> config=raw instanceof Map<?,?> m?m:Map.of();
        String type=text(config.get("netProfitType"));
        if(!type.isBlank())return LABELS.containsKey(type)?type:"";
        return switch(text(rule.get("code"))){case "transfer_monthly"->"transfer";case "position_monthly"->"position";case "recruitment_monthly"->"recruitment";default->"";};
    }
    public static String validate(Object value){String type=text(value);if(!type.isBlank()&&!LABELS.containsKey(type))throw new ApiException(400,"请选择转移外包、岗位外包或代理招聘净利润公式");return type;}
    public static List<String> sides(String type){return switch(type){case "transfer"->List.of("development","commercial","backoffice");case "position"->List.of("development","pm","backoffice");case "recruitment"->List.of("development","pm");default->List.of();};}
    public static String formula(String type){return switch(type){case "transfer"->"项目毛利润－应发业务提成－商务部提成－中后台提成";case "position"->"项目毛利润－应发业务提成－PM提成－中后台提成";case "recruitment"->"项目毛利润－应发业务提成－PM提成";default->"待配置净利润公式";};}
    public static Map<String,Object> calculate(String type,Object gross,Map<String,Object> due){
        if(!LABELS.containsKey(type))throw new ApiException(400,"请先为基础提成方案配置项目净利润公式");
        BigDecimal deducted=BigDecimal.ZERO;for(String side:sides(type))deducted=deducted.add(money(due.get(side)));
        return Map.of("projectNetProfit",money(gross).subtract(deducted),"netProfitCommissionAmount",money(deducted),"netProfitType",type,"netProfitFormula",formula(type));
    }
}
