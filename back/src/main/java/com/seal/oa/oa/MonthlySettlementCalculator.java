package com.seal.oa.oa;

import com.seal.oa.common.ApiException;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.*;

/** Stable template codes, decimal arithmetic and explicit costs; never evaluates a user formula. */
public final class MonthlySettlementCalculator {
    public static final Set<String> TEMPLATES=Set.of("payroll_service_fee_percentage","unit_price_quantity","person_acceptance_amount");
    private MonthlySettlementCalculator() {}
    public static Map<String,Object> calculate(String template,Map<String,Object> details,Map<String,Object> config) {
        if(!TEMPLATES.contains(template)) throw new ApiException(400,"不支持的月结模板");
        if(!(details.get("lines") instanceof List<?> lines)||lines.isEmpty()||lines.size()>2000) throw new ApiException(400,"结算明细须为1至2000行");
        BigDecimal revenue=BigDecimal.ZERO,pass=BigDecimal.ZERO,cost=BigDecimal.ZERO,base=BigDecimal.ZERO;
        for(Object item:lines) {
            if(!(item instanceof Map<?,?> row)) throw new ApiException(400,"结算明细格式无效");
            if(String.valueOf(row.getOrDefault("name",null)).length()>200) throw new ApiException(400,"明细名称不能超过200字");
            if("payroll_service_fee_percentage".equals(template)) {
                base=base.add(nonnegative(row.get("baseAmount"),"服务费计算基数"));
                pass=pass.add(nonnegative(row.containsKey("payableAmount")?row.get("payableAmount"):row.get("baseAmount"),"代付金额"));
                cost=cost.add(nonnegative(row.get("actualCost"),"其他直接成本"));
            } else {
                if("unit_price_quantity".equals(template)) revenue=revenue.add(nonnegative(row.get("quantity"),"工作量").multiply(nonnegative(row.get("unitPrice"),"结算单价")).setScale(2,RoundingMode.HALF_UP));
                else revenue=revenue.add(nonnegative(row.get("amount"),"客户确认金额"));
                pass=pass.add(nonnegative(row.get("passThroughAmount"),"代付金额"));
                cost=cost.add(nonnegative(row.get("directCostAmount"),"其他直接成本"));
            }
        }
        BigDecimal additional=nonnegative(details.get("additionalAmount"),"其他加收金额"),tax=nonnegative(details.get("taxAmount"),"本期预计税费");
        BigDecimal fee;
        if("payroll_service_fee_percentage".equals(template)) {
            BigDecimal percent=nonnegative(config.get("serviceFeePercent"),"服务费比例");
            if(percent.compareTo(BigDecimal.valueOf(100))>0) throw new ApiException(400,"服务费比例不能超过100%");
            fee=base.multiply(percent).divide(BigDecimal.valueOf(100),2,RoundingMode.HALF_UP);
            revenue=pass.add(fee).add(additional);
        } else { revenue=revenue.add(additional);fee=revenue.subtract(pass); }
        if(revenue.signum()<=0) throw new ApiException(400,"结算金额必须大于0");
        if(fee.signum()<0) throw new ApiException(400,"代付金额不能大于客户结算金额");
        BigDecimal totalCost=pass.add(cost).add(nonnegative(details.get("additionalCost"),"补充直接成本"));
        return Map.of("amount",revenue.setScale(2,RoundingMode.HALF_UP),"serviceFeeAmount",fee.setScale(2,RoundingMode.HALF_UP),
                "directCostAmount",totalCost.setScale(2,RoundingMode.HALF_UP),"grossMargin",revenue.subtract(totalCost).subtract(tax).setScale(2,RoundingMode.HALF_UP));
    }
    public static BigDecimal nonnegative(Object value,String label) {
        try { BigDecimal amount=value==null?BigDecimal.ZERO:new BigDecimal(String.valueOf(value));
            if(amount.signum()<0||amount.precision()>16||Math.max(0,amount.stripTrailingZeros().scale())>2) throw new IllegalArgumentException();
            return amount;
        } catch(Exception ex) {throw new ApiException(400,label+"必须为非负数，最多两位小数");}
    }
}
