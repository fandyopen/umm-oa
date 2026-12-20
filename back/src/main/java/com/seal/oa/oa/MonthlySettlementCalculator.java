package com.seal.oa.oa;

import com.seal.oa.common.ApiException;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.*;

/** Stable template codes, decimal arithmetic and explicit costs; never evaluates a user formula. */
public final class MonthlySettlementCalculator {
    public static final Set<String> TEMPLATES=Set.of("payroll_service_fee_percentage","unit_price_quantity","person_acceptance_amount");
    private static final String[][] SERVICE_FIELDS={
            {"payrollAmount","payrollService","代发工资"},
            {"socialInsuranceAmount","socialInsuranceService","代缴社保"},
            {"housingFundAmount","housingFundService","代缴公积金"},
            {"commercialInsuranceAmount","commercialInsuranceService","商业保险"}
    };
    private MonthlySettlementCalculator() {}
    public static Map<String,Object> calculate(String template,Map<String,Object> details,Map<String,Object> config) {
        return calculate(template,details,config,false);
    }
    public static Map<String,Object> calculateBill(String template,Map<String,Object> details,Map<String,Object> config) {
        return calculate(template,details,config,true);
    }
    private static Map<String,Object> calculate(String template,Map<String,Object> details,Map<String,Object> config,boolean billOnly) {
        details=EmployeeCostCalculator.normalize(details,config);
        if("2".equals(String.valueOf(details.get("billQuoteVersion"))))return explicitBill(template,details,config,billOnly);
        boolean detailed=EmployeeCostCalculator.detailed(details),bundled="bundled".equals(config.get("pricingMode"));
        if(bundled&&(!ContractServiceFeeRule.management(config.get("serviceFeeRule"))||ContractServiceFeeRule.percentage(config.get("serviceFeeRule"))))throw new ApiException(400,"综合包干报价只支持单价乘工作量，不同时叠加代发比例费用");
        if(!TEMPLATES.contains(template)) throw new ApiException(400,"不支持的月结模板");
        if(!(details.get("lines") instanceof List<?> lines)||lines.isEmpty()||lines.size()>2000) throw new ApiException(400,"结算明细须为1至2000行");
        BigDecimal revenue=BigDecimal.ZERO,pass=BigDecimal.ZERO,cost=BigDecimal.ZERO,base=BigDecimal.ZERO;
        Object rule=config.get("serviceFeeRule");boolean configuredRule=ContractServiceFeeRule.supported(rule);
        BigDecimal management=BigDecimal.ZERO,percentageBase=BigDecimal.ZERO,fixedAmount=BigDecimal.ZERO;
        if(configuredRule && ContractServiceFeeRule.management(rule) && !Set.of("m","t","h","c").contains(ContractServiceFeeRule.unit(rule,config))) throw new ApiException(400,"合同尚未设置有效的管理费计量单位，请先完善合同规则");
        for(Object item:lines) {
            if(!(item instanceof Map<?,?> row)) throw new ApiException(400,"结算明细格式无效");
            if(String.valueOf(row.getOrDefault("name",null)).length()>200) throw new ApiException(400,"明细名称不能超过200字");
            if(configuredRule && !ContractServiceFeeRule.management(rule) && (nonnegative(row.get("quantity"),"管理费数量").signum()!=0 || nonnegative(row.get("unitPrice"),"管理费单价").signum()!=0)) throw new ApiException(400,"当前服务费规则不包含管理费，请清除管理费数量和单价");
            if(configuredRule && !ContractServiceFeeRule.percentage(rule) && nonnegative(row.get("baseAmount"),"代发计费基数").signum()!=0) throw new ApiException(400,"当前服务费规则不包含代发比例费用，请清除代发计费基数");
            if(configuredRule && !ContractServiceFeeRule.fixed(rule) && nonnegative(row.get("amount"),"客户确认金额").signum()!=0) throw new ApiException(400,"当前服务费规则按管理费及代发比例计算，请使用对应规则明细模板");
            BigDecimal rowPass=passThrough(template,row,config);pass=pass.add(rowPass);
            if(ContractServiceFeeRule.fixed(rule)) {
                BigDecimal original=nonnegative(row.get("amount"),"历史客户确认金额"),fixed=nonnegative(row.get("fixedFeeAmount"),"固定服务费");
                if(original.signum()!=0 && fixed.signum()!=0) throw new ApiException(400,"固定服务费与历史客户确认金额不能重复填写");
                fixedAmount=fixedAmount.add(original.signum()!=0?original.subtract(rowPass):fixed);
            }
            BigDecimal rowServiceFee=row.get("serviceFeeTotal")==null||String.valueOf(row.get("serviceFeeTotal")).isBlank()?nonnegative(row.get("quantity"),"计费数量").multiply(nonnegative(row.get("unitPrice"),"结算单价")).setScale(2,RoundingMode.HALF_UP):nonnegative(row.get("serviceFeeTotal"),"服务费总额");
            if(configuredRule && ContractServiceFeeRule.management(rule)) management=management.add(rowServiceFee);
            if(configuredRule && ContractServiceFeeRule.percentage(rule)) percentageBase=percentageBase.add(nonnegative(row.get("baseAmount"),"代发计费基数"));
            if("payroll_service_fee_percentage".equals(template)) {
                base=base.add(nonnegative(row.get("baseAmount"),"服务费计算基数"));
                if(!billOnly)cost=cost.add(nonnegative(row.get("actualCost"),"其他直接成本"));
            } else {
                if("unit_price_quantity".equals(template)) revenue=revenue.add(rowServiceFee);
                else revenue=revenue.add(nonnegative(row.get("amount"),"客户确认金额"));
                if(!billOnly)cost=cost.add(nonnegative(row.get("directCostAmount"),"其他直接成本"));
            }
        }
        BigDecimal additional=nonnegative(details.get("additionalAmount"),"其他加收金额"),tax=nonnegative(details.get("taxAmount"),"本期预计税费");
        BigDecimal fee;
        if(configuredRule) {
            BigDecimal percentage=BigDecimal.ZERO;
            if(ContractServiceFeeRule.percentage(rule)) {
                BigDecimal percent=nonnegative(config.get("serviceFeePercent"),"代发服务费比例");
                if(percent.compareTo(BigDecimal.valueOf(100))>0) throw new ApiException(400,"服务费比例不能超过100%");
                percentage=percentageBase.multiply(percent).divide(BigDecimal.valueOf(100),2,RoundingMode.HALF_UP);
            }
            fee=management.add(percentage).add(fixedAmount);revenue=pass.add(fee).add(additional);
        } else if("payroll_service_fee_percentage".equals(template)) {
            BigDecimal percent=nonnegative(config.get("serviceFeePercent"),"服务费比例");
            if(percent.compareTo(BigDecimal.valueOf(100))>0) throw new ApiException(400,"服务费比例不能超过100%");
            fee=base.multiply(percent).divide(BigDecimal.valueOf(100),2,RoundingMode.HALF_UP);
            revenue=pass.add(fee).add(additional);
        } else { revenue=revenue.add(additional);fee=revenue.subtract(pass); }
        if(bundled) {revenue=management.add(additional);fee=revenue.subtract(pass);}
        if(revenue.signum()<=0) throw new ApiException(400,"结算金额必须大于0");
        if(!bundled&&fee.signum()<0) throw new ApiException(400,"代付合计不能超过客户结算金额，请核对客户单价、工作量及代付费用是否已包含在报价中");
        if(billOnly)return Map.of("amount",revenue.setScale(2,RoundingMode.HALF_UP));
        BigDecimal labor=BigDecimal.ZERO;
        if(detailed) for(var row:EmployeeCostCalculator.records(details.getOrDefault("payrollRows",List.of())))labor=labor.add(EmployeeCostCalculator.n(row,"laborCost"));
        BigDecimal totalCost=(detailed?labor:pass).add(cost).add(nonnegative(details.get("additionalCost"),"补充直接成本"));
        return Map.of("amount",revenue.setScale(2,RoundingMode.HALF_UP),"serviceFeeAmount",fee.setScale(2,RoundingMode.HALF_UP),"commissionableAmount",fee.max(BigDecimal.ZERO).setScale(2,RoundingMode.HALF_UP),
                "directCostAmount",totalCost.setScale(2,RoundingMode.HALF_UP),"grossMargin",revenue.subtract(totalCost).subtract(tax).setScale(2,RoundingMode.HALF_UP));
    }
    public static boolean hasServiceConfig(Map<String,Object> config) {
        return Arrays.stream(SERVICE_FIELDS).anyMatch(field->config.containsKey(field[1]));
    }
    private static Map<String,Object> explicitBill(String template,Map<String,Object> details,Map<String,Object> config,boolean billOnly){
        if(!TEMPLATES.contains(template))throw new ApiException(400,"不支持的月结模板");
        var rows=EmployeeCostCalculator.records(details.get("lines"));if(rows.isEmpty())throw new ApiException(400,"请填写客户计费明细");
        Object rule=config.get("serviceFeeRule");BigDecimal amount=BigDecimal.ZERO,other=BigDecimal.ZERO,cost=BigDecimal.ZERO;
        for(var row:rows){
            BigDecimal base=BigDecimal.ZERO,extra=nonnegative(row.get("otherFees"),"其他费用");
            if(ContractServiceFeeRule.supported(rule)){
                if(ContractServiceFeeRule.management(rule))base=base.add(nonnegative(row.get("quantity"),"计费数量").multiply(nonnegative(row.get("unitPrice"),"结算单价")).setScale(2,RoundingMode.HALF_UP));
                if(ContractServiceFeeRule.percentage(rule))base=base.add(nonnegative(row.get("baseAmount"),"计费基数").multiply(nonnegative(config.get("serviceFeePercent"),"服务费比例")).divide(BigDecimal.valueOf(100),2,RoundingMode.HALF_UP));
                if(ContractServiceFeeRule.fixed(rule))base=base.add(nonnegative(row.containsKey("fixedFeeAmount")?row.get("fixedFeeAmount"):row.get("amount"),"约定服务费"));
            }else if("unit_price_quantity".equals(template))base=nonnegative(row.get("quantity"),"计费数量").multiply(nonnegative(row.get("unitPrice"),"结算单价")).setScale(2,RoundingMode.HALF_UP);
            else if("payroll_service_fee_percentage".equals(template))base=nonnegative(row.get("baseAmount"),"计费基数").multiply(nonnegative(config.get("serviceFeePercent"),"服务费比例")).divide(BigDecimal.valueOf(100),2,RoundingMode.HALF_UP);
            else base=nonnegative(row.get("amount"),"约定金额");
            amount=amount.add(row.get("serviceFeeTotal")==null||String.valueOf(row.get("serviceFeeTotal")).isBlank()?base.add(extra):nonnegative(row.get("serviceFeeTotal"),"服务费总额"));other=other.add(extra);
            if(!billOnly){cost=cost.add(nonnegative(row.get("actualCost"),"其他直接成本")).add(nonnegative(row.get("directCostAmount"),"其他直接成本"));if(!EmployeeCostCalculator.detailed(details))for(String[] field:SERVICE_FIELDS)cost=cost.add(nonnegative(row.get(field[0]),field[2]));}
        }
        BigDecimal fee=amount.subtract(other),payrollExpense=BigDecimal.ZERO;
        if(Boolean.TRUE.equals(config.get("payrollService")))
            for(var row:EmployeeCostCalculator.records(details.getOrDefault("payrollRows",List.of())))
                payrollExpense=payrollExpense.add(EmployeeCostCalculator.detailed(details)?nonnegative(row.get("grossAmount"),"约定工资"):nonnegative(row.get("payrollAmount"),"核定实发工资").add(Boolean.TRUE.equals(details.get("companyBearsIncomeTax"))?BigDecimal.ZERO:nonnegative(row.get("incomeTax"),"个人所得税")));
        BigDecimal companyTax=BigDecimal.ZERO;if(Boolean.TRUE.equals(config.get("payrollService"))&&Boolean.TRUE.equals(details.get("companyBearsIncomeTax")))for(var row:EmployeeCostCalculator.records(details.getOrDefault("payrollRows",List.of())))companyTax=companyTax.add(nonnegative(row.get("incomeTax"),"公司承担个税"));
        amount=amount.add(payrollExpense);
        if(amount.signum()<=0)throw new ApiException(400,"客户账单金额必须大于0");
        if(billOnly)return Map.of("amount",amount.setScale(2,RoundingMode.HALF_UP));
        if(StatementPayrollReview.reviewed(details)){
            BigDecimal net=BigDecimal.ZERO,tax=BigDecimal.ZERO;
            for(var row:EmployeeCostCalculator.records(details.getOrDefault("payrollRows",List.of()))){net=net.add(EmployeeCostCalculator.n(row,"payrollAmount"));tax=tax.add(EmployeeCostCalculator.n(row,"incomeTax"));}
            BigDecimal employeeTax=tax.subtract(companyTax),otherCost=nonnegative(details.get("additionalCost"),"公司其他成本"),totalCost=payrollExpense.add(companyTax).add(otherCost);
            var result=new LinkedHashMap<String,Object>(Map.of("amount",amount.setScale(2,RoundingMode.HALF_UP),"serviceFeeAmount",fee.setScale(2,RoundingMode.HALF_UP),"commissionableAmount",fee.max(BigDecimal.ZERO).setScale(2,RoundingMode.HALF_UP),"directCostAmount",totalCost.setScale(2,RoundingMode.HALF_UP),"grossMargin",amount.subtract(totalCost).setScale(2,RoundingMode.HALF_UP),"wageCostAmount",net.setScale(2,RoundingMode.HALF_UP),"incomeTaxAmount",tax.setScale(2,RoundingMode.HALF_UP),"personalDeductionAmount",payrollExpense.subtract(net).subtract(employeeTax).setScale(2,RoundingMode.HALF_UP),"otherCostAmount",otherCost.setScale(2,RoundingMode.HALF_UP)));
            result.put("employeeIncomeTaxAmount",employeeTax.setScale(2,RoundingMode.HALF_UP));result.put("companyIncomeTaxAmount",companyTax.setScale(2,RoundingMode.HALF_UP));return result;
        }
        if(EmployeeCostCalculator.detailed(details))for(var row:EmployeeCostCalculator.records(details.getOrDefault("payrollRows",List.of())))cost=cost.add(EmployeeCostCalculator.n(row,"laborCost"));
        else if(Boolean.TRUE.equals(config.get("payrollService"))){
            for(var row:rows)cost=cost.subtract(nonnegative(row.get("payrollAmount"),"代发工资"));
            cost=cost.add(payrollExpense).add(companyTax);
        }
        cost=cost.add(nonnegative(details.get("additionalCost"),"补充直接成本"));
        return Map.of("amount",amount.setScale(2,RoundingMode.HALF_UP),"serviceFeeAmount",fee.setScale(2,RoundingMode.HALF_UP),"commissionableAmount",fee.max(BigDecimal.ZERO).setScale(2,RoundingMode.HALF_UP),"directCostAmount",cost.setScale(2,RoundingMode.HALF_UP),"grossMargin",amount.subtract(cost).subtract(nonnegative(details.get("taxAmount"),"项目税负")).setScale(2,RoundingMode.HALF_UP));
    }
    private static BigDecimal passThrough(String template,Map<?,?> row,Map<String,Object> config) {
        BigDecimal total=BigDecimal.ZERO;
        boolean configured=hasServiceConfig(config),breakdown=false;
        for(String[] field:SERVICE_FIELDS) {
            breakdown|=row.containsKey(field[0]);
            BigDecimal value=nonnegative(row.get(field[0]),field[2]);
            if(configured && !Boolean.TRUE.equals(config.get(field[1])) && value.signum()!=0)
                throw new ApiException(400,"合同生效版本未包含"+field[2]+"，请移除对应金额");
            total=total.add(value);
        }
        boolean payrollTemplate="payroll_service_fee_percentage".equals(template);
        String legacyKey=payrollTemplate?"payableAmount":"passThroughAmount";
        String otherKey=payrollTemplate?"passThroughAmount":"payableAmount";
        if(nonnegative(row.get(otherKey),"代付金额").signum()!=0) throw new ApiException(400,"代付字段与当前结算模板不匹配");
        BigDecimal legacy=nonnegative(row.containsKey(legacyKey)?row.get(legacyKey):payrollTemplate&&!breakdown&&!ContractServiceFeeRule.supported(config.get("serviceFeeRule"))?row.get("baseAmount"):null,"代付金额");
        if(configured && legacy.signum()!=0) throw new ApiException(400,"历史代付合计尚未拆分，请按合同服务内容填写各项金额，再清零历史代付合计");
        if(legacy.signum()!=0 && total.signum()!=0) throw new ApiException(400,"请清零历史代付合计，避免与已拆分的代付金额重复计算");
        return total.add(legacy);
    }
    public static BigDecimal nonnegative(Object value,String label) {
        try { BigDecimal amount=value==null?BigDecimal.ZERO:new BigDecimal(String.valueOf(value));
            if(amount.signum()<0||amount.precision()>16||Math.max(0,amount.stripTrailingZeros().scale())>2) throw new IllegalArgumentException();
            return amount;
        } catch(Exception ex) {throw new ApiException(400,label+"必须为非负数，最多两位小数");}
    }
}
