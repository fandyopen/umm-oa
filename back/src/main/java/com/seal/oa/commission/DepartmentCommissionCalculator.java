package com.seal.oa.commission;

import com.seal.oa.common.ApiException;
import java.math.*;
import java.time.*;
import java.util.*;
import static com.seal.oa.commission.CommissionService.*;

/** Named calculation steps, never arbitrary executable formulas or dictionary-label matching. */
public final class DepartmentCommissionCalculator {
    private DepartmentCommissionCalculator() {}
    static BigDecimal pct(BigDecimal base,Object rate){return money(base.multiply(decimal(rate)).divide(new BigDecimal("100"),8,RoundingMode.HALF_UP));}
    static BigDecimal nonnegative(Object value,String label){var n=decimal(value);if(n.signum()<0||n.scale()>2||n.abs().compareTo(new BigDecimal("999999999999.99"))>0)throw new ApiException(400,label+"须为非负金额，最多两位小数");return money(n);}
    public static Map<String,Object> defaults(String type){
        boolean transfer="transfer".equals(type),position="position".equals(type);
        var c=new LinkedHashMap<String,Object>();c.put("engine","department_v1");c.put("template",type);
        c.put("salesRate",transfer?30:position?15:10);c.put("pmRate",transfer?0:position?15:10);
        c.put("commercialLow",transfer?3:0);c.put("commercialHigh",transfer?5:0);c.put("commercialThreshold",100);
        c.put("backofficeRate",transfer||position?1:0);c.put("operationRate",transfer?20:25);
        c.put("riskRate",15);c.put("renewalReduction",transfer?20:0);c.put("renewalFloor",60);
        c.put("marginFloor",position?3:0);c.put("quarterEnabled",transfer);c.put("taxBonusEnabled",transfer);c.put("taxSiteRate",1);c.put("taxBonusCap",3);
        c.put("supervisorTiers",List.of(Map.of("from",1000,"rate",5),Map.of("from",30000,"rate",10),Map.of("from",45000,"rate",15),Map.of("from",60000,"rate",20),Map.of("from",75000,"rate",30),Map.of("from",150000,"rate",40)));
        c.put("quarterTiers",List.of(Map.of("from",10000,"rate",5),Map.of("from",30000,"rate",10),Map.of("from",50000,"rate",25)));
        c.put("conflictResolution","代理招聘销售10%、PM余额×10%×系数；风险按应发提成15%；税源地封顶3%；主管连续区间累进；下游扣应发提成，暂扣保留应付；亏损或岗位毛利率不足3%暂缓。税费及实际返税由财务核定，不预设税率。");
        return c;
    }
    public static Map<String,Object> normalize(Map<String,Object> input){
        String type=text(input.get("template"));if(!Set.of("transfer","position","recruitment").contains(type))throw new ApiException(400,"请选择转移外包、岗位外包或代理招聘模板");
        var c=defaults(type);
        for(String k:List.of("salesRate","pmRate","commercialLow","commercialHigh","backofficeRate","operationRate","riskRate","renewalReduction","renewalFloor","marginFloor","taxSiteRate","taxBonusCap"))if(input.containsKey(k))c.put(k,rate(input.get(k)));
        long threshold=number(input.getOrDefault("commercialThreshold",100));if(threshold<1||threshold>10000000)throw new ApiException(400,"人数分档门槛无效");c.put("commercialThreshold",threshold);
        for(String k:List.of("quarterEnabled","taxBonusEnabled"))if(input.containsKey(k)){if(!(input.get(k) instanceof Boolean))throw new ApiException(400,"请选择有效的奖励开关");c.put(k,input.get(k));}
        for(String k:List.of("supervisorTiers","quarterTiers"))if(input.containsKey(k)) {
            if(!(input.get(k) instanceof List<?> list)||list.isEmpty()||list.size()>20)throw new ApiException(400,"请填写1至20档奖励规则");
            var clean=new ArrayList<Map<String,Object>>();BigDecimal previous=new BigDecimal("-1");
            for(Object value:list){if(!(value instanceof Map<?,?> row))throw new ApiException(400,"档位格式错误");var from=nonnegative(row.get("from"),"档位起点");if(from.compareTo(previous)<=0)throw new ApiException(400,"档位起点须严格递增，不能重叠");previous=from;clean.add(Map.of("from",from,"rate",rate(row.get("rate"))));}c.put(k,clean);
        }
        return c;
    }
    public static BigDecimal progressive(BigDecimal base,List<Map<String,Object>> tiers){
        BigDecimal total=BigDecimal.ZERO;
        for(int i=0;i<tiers.size();i++){var t=tiers.get(i);var from=decimal(t.get("from"));var end=i+1<tiers.size()?base.min(decimal(tiers.get(i+1).get("from"))):base;var part=end.subtract(from).max(BigDecimal.ZERO);total=total.add(part.multiply(decimal(t.get("rate"))).divide(new BigDecimal("100"),8,RoundingMode.HALF_UP));}return money(total);
    }
    public static BigDecimal band(BigDecimal base,List<Map<String,Object>> tiers){Object selected=0;for(var t:tiers)if(base.compareTo(decimal(t.get("from")))>=0)selected=t.get("rate");return decimal(selected);}
    public static Map<String,Object> calculate(BigDecimal invoice,Map<String,Object> costs,Map<String,Object> c,Map<String,Object> options,String month){
        var amounts=new LinkedHashMap<String,Object>();BigDecimal cost=BigDecimal.ZERO;
        for(String key:List.of("wages","tax","insurance","contractFee","marketing","internalCost","otherCost")){var value=nonnegative(costs.get(key),key);cost=cost.add(value);amounts.put(key,value);}
        var rebate=nonnegative(costs.get("rebate"),"已确认返税");var operating=rate(costs.getOrDefault("operationRate",c.get("operationRate")));
        var before=invoice.add(rebate).subtract(cost);var operatingCost=pct(before.max(BigDecimal.ZERO),operating);var gross=money(before.subtract(operatingCost));
        var start=YearMonth.parse(text(options.get("cooperationStart")));var current=YearMonth.parse(month);long years=Math.max(0,java.time.temporal.ChronoUnit.MONTHS.between(start,current)/12);
        var factor=new BigDecimal("100").subtract(decimal(c.get("renewalReduction")).multiply(BigDecimal.valueOf(years))).max(decimal(c.get("renewalFloor")));
        var sales=pct(pct(gross.max(BigDecimal.ZERO),c.get("salesRate")),factor);
        long headcount=number(costs.get("headcount"));if(headcount<0||headcount>10000000)throw new ApiException(400,"请核对当期有效人数");
        var commercial=pct(gross.subtract(sales).max(BigDecimal.ZERO),headcount==0?0:headcount>=number(c.get("commercialThreshold"))?c.get("commercialHigh"):c.get("commercialLow"));
        var pm=pct(pct(gross.subtract(sales).max(BigDecimal.ZERO),c.get("pmRate")),rate(options.getOrDefault("pmCoefficient",45)));
        var backoffice=Boolean.TRUE.equals(costs.get("formalHandover"))?pct(gross.subtract(sales).subtract(commercial).subtract(pm).max(BigDecimal.ZERO),c.get("backofficeRate")):money(0);
        var residual=money(gross.subtract(sales).subtract(commercial).subtract(pm).subtract(backoffice));
        var risk=Boolean.TRUE.equals(costs.get("taxRebateEligible"))?decimal(c.get("riskRate")):BigDecimal.ZERO;
        boolean qualified=invoice.signum()>0&&residual.signum()>=0&&gross.multiply(new BigDecimal("100")).compareTo(invoice.multiply(decimal(c.get("marginFloor"))))>=0;
        var due=new LinkedHashMap<String,Object>();due.put("development",sales);due.put("commercial",commercial);due.put("pm",pm);due.put("backoffice",backoffice);
        amounts.put("invoiceAmount",money(invoice));amounts.put("rebate",rebate);amounts.put("directCostAmount",money(cost));amounts.put("operationRate",operating);amounts.put("operationCost",operatingCost);amounts.put("grossMargin",gross);amounts.put("residual",residual);amounts.put("due",due);amounts.put("riskRate",risk);amounts.put("qualified",qualified);amounts.put("renewalFactor",factor);
        return amounts;
    }
}
