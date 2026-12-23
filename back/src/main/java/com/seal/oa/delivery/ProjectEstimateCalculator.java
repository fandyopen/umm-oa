package com.seal.oa.delivery;

import com.seal.oa.common.ApiException;
import com.seal.oa.oa.ContractServiceFeeRule;
import java.math.*;
import java.util.*;

/** Management forecast: tax-inclusive invoice less entered costs and nonduplicated project tax. */
public final class ProjectEstimateCalculator {
    private ProjectEstimateCalculator() {}
    public static final List<String> COSTS=List.of("grossWages","incomeTaxAmount","socialCost","fundCost","insuranceCost","recruitmentCost","otherCost","projectTax");
    private static final BigDecimal ZERO=new BigDecimal("0.00"),MAX=new BigDecimal("999999999999.99");
    public static BigDecimal number(Object value,String label) {
        try {
            var n=new BigDecimal(value==null||value.toString().isBlank()?"0":value.toString());
            if(n.signum()<0||n.compareTo(MAX)>0||n.stripTrailingZeros().scale()>2)throw new IllegalArgumentException();
            return n.setScale(2,RoundingMode.HALF_UP);
        }catch(Exception e){throw new ApiException(400,label+"须为非负数，最多两位小数");}
    }
    private static BigDecimal n(Map<String,Object> row,String key){return number(row.get(key),key);}
    private static BigDecimal entered(Map<String,Object> row,String key){if(row.get(key)==null||row.get(key).toString().isBlank())throw new ApiException(400,"请补充收费明细的数量、单价、计费基数或费用金额");return n(row,key);}
    @SuppressWarnings("unchecked") public static Map<String,Object> object(Object value){return value instanceof Map<?,?>?(Map<String,Object>)value:Map.of();}
    private static BigDecimal amount(BigDecimal n){if(n.abs().compareTo(MAX)>0)throw new ApiException(400,"测算合计超出金额上限");return n.setScale(2,RoundingMode.HALF_UP);}
    public static Map<String,Object> calculate(Map<String,Object> input,Map<String,Object> config) {
        String mode=String.valueOf(input.getOrDefault("invoiceMode","manual"));
        if(!Set.of("manual","detail").contains(mode))throw new ApiException(400,"请选择开票金额录入方式");
        var result=new LinkedHashMap<String,Object>();
        BigDecimal service=ZERO,pass=ZERO;
        Object rows=input.getOrDefault("lines",List.of());
        if(!(rows instanceof List<?> lines)||lines.size()>200)throw new ApiException(400,"测算明细最多200行");
        String rule=String.valueOf(input.getOrDefault("serviceFeeRule",""));
        BigDecimal percent=number(input.get("serviceFeePercent"),"服务费比例");
        if(percent.compareTo(new BigDecimal("100"))>0)throw new ApiException(400,"服务费比例不能超过100%");
        if(mode.equals("detail")&&ContractServiceFeeRule.management(rule)&&ContractServiceFeeRule.unit(rule,input).isBlank())throw new ApiException(400,"请选择管理费计量单位");
        String pricing=String.valueOf(input.getOrDefault("pricingMode","separate"));
        if(mode.equals("detail")&&(!Set.of("separate","bundled").contains(pricing)||pricing.equals("bundled")&&(!ContractServiceFeeRule.management(rule)||ContractServiceFeeRule.percentage(rule))))throw new ApiException(400,"综合含税报价仅适用于管理费单价乘工作量规则");
        if(mode.equals("detail")&&lines.isEmpty())throw new ApiException(400,"请添加至少一条收费明细");
        if(mode.equals("detail"))for(Object value:lines) {
            if(!(value instanceof Map<?,?>))throw new ApiException(400,"测算明细格式错误");
            var row=object(value);BigDecimal fee=ZERO;
            if(ContractServiceFeeRule.management(rule))fee=fee.add(amount(entered(row,"quantity").multiply(entered(row,"unitPrice"))));
            if(ContractServiceFeeRule.percentage(rule))fee=fee.add(entered(row,"baseAmount").multiply(percent).divide(new BigDecimal("100"),2,RoundingMode.HALF_UP));
            if(ContractServiceFeeRule.fixed(rule)||!ContractServiceFeeRule.supported(rule))fee=fee.add(entered(row,"fixedFeeAmount"));
            service=amount(service.add(fee));
        }
        String[][] charges={{"customerPayrollAmount","payrollService"},{"customerSocialAmount","socialInsuranceService"},{"customerFundAmount","housingFundService"},{"customerInsuranceAmount","commercialInsuranceService"}};
        for(var field:charges)if(Boolean.TRUE.equals(config.get(field[1])))pass=pass.add(n(input,field[0]));
        boolean bundled="bundled".equals(input.get("pricingMode"));
        BigDecimal other=n(input,"additionalChargeAmount");
        BigDecimal invoice=mode.equals("manual")?number(input.get("invoiceAmount"),"预计开票金额"):amount(service.add(bundled?ZERO:pass).add(other));
        result.put("invoiceAmount",invoice);result.put("serviceFeeAmount",service);result.put("passThroughAmount",amount(pass));result.put("additionalChargeAmount",other);
        var costs=object(input.get("costs"));
        BigDecimal gross=Boolean.TRUE.equals(config.get("payrollService"))?n(costs,"grossWages"):ZERO;
        BigDecimal incomeTax=Boolean.TRUE.equals(config.get("payrollService"))?n(costs,"incomeTaxAmount"):ZERO;
        boolean companyTax=Boolean.TRUE.equals(costs.get("companyBearsIncomeTax"));
        if(!companyTax&&incomeTax.compareTo(gross)>0)throw new ApiException(400,"员工承担个税不能超过应发工资");
        BigDecimal direct=gross.add(companyTax?incomeTax:ZERO).add(n(costs,"otherCost"));
        String[][] insured={{"socialCost","socialInsuranceService"},{"fundCost","housingFundService"},{"insuranceCost","commercialInsuranceService"},{"recruitmentCost","recruitmentRequired"}};
        for(var field:insured)if(Boolean.TRUE.equals(config.get(field[1])))direct=direct.add(n(costs,field[0]));
        direct=amount(direct);BigDecimal tax=n(costs,"projectTax"),total=amount(direct.add(tax)),profit=amount(invoice.subtract(total));
        result.put("enteredCostAmount",total);result.put("companyIncomeTaxAmount",companyTax?incomeTax:ZERO);
        boolean confirmed=Boolean.TRUE.equals(costs.get("confirmed"));result.put("costConfirmed",confirmed);
        result.put("directCostAmount",confirmed?direct:null);result.put("projectTaxAmount",confirmed?tax:null);result.put("totalCostAmount",confirmed?total:null);result.put("grossMargin",confirmed?profit:null);
        result.put("grossMarginRate",confirmed&&invoice.signum()>0?profit.multiply(new BigDecimal("100")).divide(invoice,2,RoundingMode.HALF_UP):null);
        return result;
    }
}
