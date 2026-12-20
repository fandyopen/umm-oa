package com.seal.oa.oa;

import com.seal.oa.common.ApiException;
import java.math.BigDecimal;
import java.util.*;

/** Versioned employee accruals. Personal deductions are already included in gross wages. */
public final class EmployeeCostCalculator {
    private EmployeeCostCalculator() {}
    public static final List<String> FIELDS=List.of("grossPay","wageAdjustment","employeeSocial","employerSocial","employeeFund","employerFund","commercialInsurance","incomeTax","otherDeduction","socialBase","fundBase");
    /** Project operators may enter personal income tax; insurance remains subject to HR/finance review. */
    public static Map<String,Object> projectInput(Map<String,Object> input){var row=new LinkedHashMap<String,Object>(input);for(String field:FIELDS)if(!Set.of("grossPay","wageAdjustment","otherDeduction","incomeTax").contains(field))row.put(field,0);row.putIfAbsent("incomeTax",0);row.put("allocationConfirmed",false);return row;}
    public static boolean detailed(Map<String,Object> details) {return "2".equals(String.valueOf(details.get("employeeCostVersion")));}
    public static final List<String> SERVICES=List.of("payrollService","socialInsuranceService","housingFundService","commercialInsuranceService");
    public static boolean hasServices(Map<String,Object> config){return SERVICES.stream().anyMatch(f->Boolean.TRUE.equals(config.get(f)));}
    public static String service(String field){return switch(field){case "employeeSocial","employerSocial","socialBase"->"socialInsuranceService";case "employeeFund","employerFund","fundBase"->"housingFundService";case "commercialInsurance"->"commercialInsuranceService";default->"payrollService";};}
    public static Map<String,Object> employee(Map<String,Object> input,Map<String,Object> config){
        var covered=new LinkedHashMap<String,Object>(input);
        for(String field:FIELDS)if(!Boolean.TRUE.equals(config.get(service(field))))covered.put(field,0);
        return employee(covered,Boolean.TRUE.equals(config.get("payrollService")));
    }
    public static BigDecimal amount(Object value,String label) {return MonthlySettlementCalculator.nonnegative(value,label);}
    public static Map<String,Object> employee(Map<String,Object> input) {
        return employee(input,true);
    }
    private static Map<String,Object> employee(Map<String,Object> input,boolean payroll) {
        var row=new LinkedHashMap<String,Object>(input);
        for(String field:FIELDS) {
            if(field.equals("wageAdjustment")) {
                try {var a=new BigDecimal(String.valueOf(input.get(field)==null?0:input.get(field)));if(a.precision()>16||Math.max(0,a.stripTrailingZeros().scale())>2)throw new IllegalArgumentException();row.put(field,a.setScale(2));}
                catch(Exception e){throw new ApiException(400,"本期调整须为最多两位小数的金额");}
            } else row.put(field,amount(input.get(field),label(field)));
        }
        BigDecimal gross=n(row,"grossPay").add(n(row,"wageAdjustment"));
        boolean companyTax=payroll&&Boolean.TRUE.equals(input.get("companyBearsIncomeTax"));
        row.put("companyBearsIncomeTax",companyTax);row.put("employeeIncomeTax",payroll&&!companyTax?n(row,"incomeTax"):BigDecimal.ZERO);row.put("companyIncomeTax",companyTax?n(row,"incomeTax"):BigDecimal.ZERO);
        BigDecimal net=payroll?gross.subtract(n(row,"employeeSocial")).subtract(n(row,"employeeFund")).subtract(n(row,"employeeIncomeTax")).subtract(n(row,"otherDeduction")):BigDecimal.ZERO;
        if(gross.signum()<0||net.signum()<0)throw new ApiException(400,"员工应发和实发不能为负数，请核对工资及个人扣款");
        row.put("grossAmount",gross.setScale(2));row.put("payrollAmount",net.setScale(2));
        row.put("laborCost",gross.add(n(row,"companyIncomeTax")).add(n(row,"employerSocial")).add(n(row,"employerFund")).add(n(row,"commercialInsurance")).add(payroll?BigDecimal.ZERO:n(row,"employeeSocial").add(n(row,"employeeFund"))).setScale(2));
        return row;
    }
    public static Map<String,Object> normalize(Map<String,Object> input,Map<String,Object> config) {
        if(!detailed(input)) return input;
        var details=new LinkedHashMap<String,Object>(input);var lines=new ArrayList<Map<String,Object>>();var index=new LinkedHashMap<String,Map<String,Object>>();
        for(var original:records(input.get("lines"))) {
            var line=new LinkedHashMap<String,Object>(original);String id=String.valueOf(line.getOrDefault("lineId",""));
            if(id.isBlank()||id.length()>64||index.put(id,line)!=null)throw new ApiException(400,"计费岗位标识缺失或重复，请重新添加岗位行");
            for(String field:List.of("payrollAmount","socialInsuranceAmount","housingFundAmount","commercialInsuranceAmount","employeeNetAmount","employeeTaxAmount","employeePersonalContribution","laborCost"))line.put(field,BigDecimal.ZERO);
            lines.add(line);
        }
        var employees=new ArrayList<Map<String,Object>>();var phones=new HashSet<String>();
        for(var source:records(hasServices(config)?input.getOrDefault("payrollRows",List.of()):List.of())) {
            source.put("companyBearsIncomeTax",Boolean.TRUE.equals(input.get("companyBearsIncomeTax"))&&Boolean.TRUE.equals(config.get("payrollService")));
            var row=StatementPayrollReview.reviewed(input)&&Boolean.TRUE.equals(config.get("payrollService"))?employee(source):employee(source,config);String phone=String.valueOf(row.getOrDefault("phone",""));
            if(!phone.matches("1\\d{10}")||!phones.add(phone))throw new ApiException(400,"员工手机号须为11位且不能重复，请合并同一员工的费用");
            var line=index.get(String.valueOf(row.getOrDefault("billingLineId","")));
            if(line==null&&(!"2".equals(String.valueOf(input.get("billQuoteVersion")))||!String.valueOf(row.getOrDefault("billingLineId","")).isBlank()))throw new ApiException(400,"请为员工选择有效的计费岗位／服务地点，或直接填写服务岗位");
            if(!Boolean.TRUE.equals(config.get("payrollService"))&&n(row,"grossAmount").signum()!=0)throw new ApiException(400,"合同未包含代发工资，不能填写员工工资");
            employees.add(row);
            // Unified bills allow a manually entered employee position without creating a customer fee line.
            if(line==null)continue;
            add(line,"payrollAmount",Boolean.TRUE.equals(config.get("payrollService"))?n(row,"grossAmount"):BigDecimal.ZERO);
            boolean payroll=Boolean.TRUE.equals(config.get("payrollService"));
            add(line,"socialInsuranceAmount",Boolean.TRUE.equals(config.get("socialInsuranceService"))?n(row,"employerSocial").add(payroll?BigDecimal.ZERO:n(row,"employeeSocial")):BigDecimal.ZERO);
            add(line,"housingFundAmount",Boolean.TRUE.equals(config.get("housingFundService"))?n(row,"employerFund").add(payroll?BigDecimal.ZERO:n(row,"employeeFund")):BigDecimal.ZERO);
            add(line,"commercialInsuranceAmount",Boolean.TRUE.equals(config.get("commercialInsuranceService"))?n(row,"commercialInsurance"):BigDecimal.ZERO);
            add(line,"employeeNetAmount",n(row,"payrollAmount"));add(line,"employeeTaxAmount",n(row,"incomeTax"));
            add(line,"employeePersonalContribution",n(row,"employeeSocial").add(n(row,"employeeFund")));add(line,"laborCost",n(row,"laborCost"));
        }
        details.put("lines",lines);details.put("payrollRows",employees);return details;
    }
    public static List<Map<String,Object>> records(Object value) {
        if(!(value instanceof List<?> list)||list.size()>2000)throw new ApiException(400,"员工或岗位明细格式错误，最多2000行");
        var result=new ArrayList<Map<String,Object>>();for(Object row:list){if(!(row instanceof Map<?,?> m))throw new ApiException(400,"明细格式错误");var copy=new LinkedHashMap<String,Object>();m.forEach((k,v)->copy.put(String.valueOf(k),v));result.add(copy);}return result;
    }
    public static BigDecimal n(Map<String,Object> row,String key) {return new BigDecimal(String.valueOf(row.getOrDefault(key,0)));}
    private static void add(Map<String,Object> row,String field,BigDecimal amount) {row.put(field,n(row,field).add(amount));}
    public static String label(String field) {return Map.ofEntries(Map.entry("grossPay","应发工资"),Map.entry("employeeSocial","个人社保（含医保）"),Map.entry("employerSocial","公司社保"),Map.entry("employeeFund","个人公积金"),Map.entry("employerFund","公司公积金"),Map.entry("commercialInsurance","公司商保"),Map.entry("incomeTax","个人所得税"),Map.entry("otherDeduction","其他个人扣款"),Map.entry("socialBase","个人社保缴费基数"),Map.entry("fundBase","个人公积金缴费基数")).getOrDefault(field,field);}
}
