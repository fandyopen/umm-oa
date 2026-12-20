package com.seal.oa.oa;

import com.seal.oa.common.ApiException;
import java.math.BigDecimal;
import java.util.*;

/** A financial review is a copy of source people and prices, with explicitly reviewed company costs. */
public final class StatementPayrollReview {
    private StatementPayrollReview() {}
    public static boolean reviewed(Map<String,Object> details){return "1".equals(String.valueOf(details.get("financePayrollVersion")));}
    public static Map<String,Object> normalize(Map<String,Object> original,boolean fromSource){
        var details=new LinkedHashMap<>(original);
        if(!"2".equals(String.valueOf(details.get("billQuoteVersion")))&&!details.containsKey("payrollRows"))return details;
        details.put("billQuoteVersion",2);
        var config=map(details.get("serviceConfig"));boolean detailed=EmployeeCostCalculator.detailed(details);
        boolean companyTax=Boolean.TRUE.equals(config.get("payrollService"))&&Boolean.TRUE.equals(details.get("companyBearsIncomeTax"));details.put("companyBearsIncomeTax",companyTax);
        var wages=new ArrayList<Map<String,Object>>();
        for(var source:EmployeeCostCalculator.records(details.getOrDefault("payrollRows",List.of()))){
            var row=new LinkedHashMap<>(source);
            row.put("companyBearsIncomeTax",companyTax);
            BigDecimal tax=EmployeeCostCalculator.amount(row.get("incomeTax"),"个人所得税");
            BigDecimal gross=detailed?EmployeeCostCalculator.n(Boolean.TRUE.equals(config.get("payrollService"))?EmployeeCostCalculator.employee(row):EmployeeCostCalculator.employee(row,config),"grossAmount"):EmployeeCostCalculator.amount(row.get("payrollAmount"),"原实发工资").add(companyTax?BigDecimal.ZERO:tax);
            if(!detailed)for(String field:EmployeeCostCalculator.FIELDS)row.put(field,0);
            row.put("grossPay",gross);row.put("wageAdjustment",0);row.put("incomeTax",tax);row.put("billingLineId","");
            row.put("companyBearsIncomeTax",companyTax);
            wages.add(Boolean.TRUE.equals(config.get("payrollService"))?EmployeeCostCalculator.employee(row):EmployeeCostCalculator.employee(row,config));
        }
        var lines=EmployeeCostCalculator.records(details.getOrDefault("lines",List.of()));
        for(var row:lines){
            if(String.valueOf(row.getOrDefault("lineId","")).isBlank())row.put("lineId",UUID.randomUUID().toString());
            for(String field:List.of("payrollAmount","socialInsuranceAmount","housingFundAmount","commercialInsuranceAmount","actualCost","directCostAmount","laborCost"))row.put(field,0);
        }
        BigDecimal other=fromSource?BigDecimal.ZERO:EmployeeCostCalculator.amount(details.get("additionalCost"),"公司其他成本");
        if(!fromSource&&!reviewed(details))other=other.add(EmployeeCostCalculator.amount(details.get("taxAmount"),"原项目税负"));
        details.put("lines",lines);details.put("payrollRows",wages);details.put("employeeCostVersion",2);details.put("financePayrollVersion",1);details.put("additionalCost",other);details.put("taxAmount",0);
        return new LinkedHashMap<>(EmployeeCostCalculator.normalize(details,config));
    }
    public static Map<String,Object> merge(Map<String,Object> original,Map<String,Object> edits,boolean fromSource){
        var details=normalize(original,fromSource);
        if(edits.containsKey("companyBearsIncomeTax"))details.put("companyBearsIncomeTax",Boolean.TRUE.equals(edits.get("companyBearsIncomeTax")));
        for(String field:List.of("lines","additionalAmount","additionalCost"))if(edits.containsKey(field))details.put(field,edits.get(field));
        if(edits.containsKey("taxAmount"))details.put("additionalCost",EmployeeCostCalculator.amount(details.get("additionalCost"),"公司其他成本").add(EmployeeCostCalculator.amount(edits.get("taxAmount"),"公司税费")));
        if(edits.containsKey("payrollRows")){
            var existing=EmployeeCostCalculator.records(details.getOrDefault("payrollRows",List.of()));
            var supplied=EmployeeCostCalculator.records(edits.get("payrollRows"));
            if(existing.size()!=supplied.size())throw new ApiException(400,"财务核对只能修改原员工工资和个税，不能增删员工");
            var byPhone=new HashMap<String,Map<String,Object>>();
            for(var row:supplied)if(byPhone.put(String.valueOf(row.get("phone")),row)!=null)throw new ApiException(400,"员工手机号不能重复");
            for(var row:existing){
                var edit=byPhone.remove(String.valueOf(row.get("phone")));
                if(edit==null||edit.containsKey("name")&&!Objects.equals(edit.get("name"),row.get("name")))throw new ApiException(400,"员工姓名和手机号不能在财务账单修改");
                for(String field:List.of("grossPay","incomeTax"))if(edit.containsKey(field))row.put(field,edit.get(field));
            }
            details.put("payrollRows",existing);
        }
        return normalize(details,false);
    }
    public static Map<String,Object> map(Object value){var result=new LinkedHashMap<String,Object>();if(value instanceof Map<?,?> map)map.forEach((k,v)->result.put(String.valueOf(k),v));return result;}
    public static String sourceCostHint(Map<String,Object> details){
        var labels=List.of("社保","公积金","商保");var fields=EmployeeCostCalculator.detailed(details)?List.of("employerSocial","employerFund","commercialInsurance"):List.of("socialInsuranceAmount","housingFundAmount","commercialInsuranceAmount");
        var rows=EmployeeCostCalculator.records(details.getOrDefault(EmployeeCostCalculator.detailed(details)?"payrollRows":"lines",List.of()));var parts=new ArrayList<String>();
        for(int i=0;i<fields.size();i++){BigDecimal amount=BigDecimal.ZERO;for(var row:rows)amount=amount.add(EmployeeCostCalculator.amount(row.get(fields.get(i)),labels.get(i)));if(amount.signum()>0)parts.add(labels.get(i)+" "+amount.setScale(2)+" 元");}
        return parts.isEmpty()?"":"来源资料保留"+String.join("、",parts)+"。请核对本期实际承担金额后，在公司其他成本明确录入；本单不自动加收客户费用。";
    }
}
