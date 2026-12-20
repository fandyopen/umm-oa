package com.seal.oa.hr;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.seal.oa.common.ApiException;
import com.seal.oa.common.JdbcMaps;
import com.seal.oa.oa.EmployeeCostCalculator;
import com.seal.oa.oa.StatementPayrollReview;
import com.seal.oa.auth.AuthContext;
import java.math.BigDecimal;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import java.util.*;

/** Reads the confirmed wage version without changing the original service-form approval snapshot. */
@Service
public class ProjectPayrollCostService {
    private final JdbcTemplate jdbc;private final ObjectMapper mapper;
    public ProjectPayrollCostService(JdbcTemplate jdbc,ObjectMapper mapper){this.jdbc=jdbc;this.mapper=mapper;}
    private long id(Object value){return value==null?0:Long.parseLong(String.valueOf(value));}
    private String json(Object value){try{return mapper.writeValueAsString(value);}catch(Exception e){throw new ApiException(400,"工资核定资料格式错误");}}
    private List<Map<String,Object>> rows(String sql,Object... args){return JdbcMaps.camelCase(jdbc.queryForList(sql,args));}
    private Map<String,Object> linkedPayroll(long form,boolean lock){var result=rows("SELECT p.* FROM oa_project_service_form f JOIN oa_hr_payroll p ON p.id=f.payroll_id WHERE f.id=?"+(lock?" FOR UPDATE":""),form);return result.isEmpty()?Map.of():result.get(0);}
    private boolean locked(Map<String,Object> batch){return !Set.of("draft","rejected").contains(String.valueOf(batch.get("status")))||id(batch.get("published"))>0||jdbc.queryForObject("SELECT COUNT(*) FROM oa_hr_payment p JOIN oa_hr_payroll_item i ON i.id=p.item_id WHERE i.payroll_id=? AND p.status='paid'",Long.class,batch.get("id"))>0;}
    public Map<String,Object> reviewInfo(long form){
        var batch=linkedPayroll(form,false);if(batch.isEmpty())return Map.of("payrollReviewLocked",false);
        boolean immutable=locked(batch);
        return Map.of("linkedPayrollId",batch.get("id"),"linkedPayrollStatus",batch.get("status"),"payrollReviewLocked",immutable,"payrollReviewHint",immutable?"关联工资正在审批、已批准或已发放。需更正工资时先撤回／退回工资；已发放请走差额更正。":"账单确认后，会同步本期工资草稿并重置变动人员的核对标识。");
    }
    /** Prefer current HR figures when a new bill is opened, without changing either source. */
    public Map<String,Object> seedReview(long form,Map<String,Object> original){
        var batch=linkedPayroll(form,false);if(batch.isEmpty()||Set.of("void","superseded").contains(String.valueOf(batch.get("status"))))return original;
        var byPhone=new HashMap<String,Map<String,Object>>();
        for(var item:rows("SELECT snapshot_json,gross_amount,net_amount,tax,contribution,deduction FROM oa_hr_payroll_item WHERE payroll_id=?",batch.get("id"))){
            var snapshot=object(item.get("snapshotJson"));var wage=StatementPayrollReview.map(snapshot.get("projectWage"));
            if(wage.isEmpty()){wage.put("grossPay",EmployeeCostCalculator.amount(item.get("netAmount"),"实发工资").add(EmployeeCostCalculator.amount(item.get("tax"),"个税")).add(EmployeeCostCalculator.amount(item.get("contribution"),"个人缴费")).add(EmployeeCostCalculator.amount(item.get("deduction"),"个人扣款")));wage.put("incomeTax",item.get("tax"));wage.put("employeeSocial",item.get("contribution"));wage.put("otherDeduction",item.get("deduction"));}
            byPhone.put(String.valueOf(snapshot.getOrDefault("phonenumber",wage.get("phone"))),wage);
        }
        var source=StatementPayrollReview.normalize(original,true);var people=EmployeeCostCalculator.records(source.getOrDefault("payrollRows",List.of()));
        for(var person:people){var wage=byPhone.get(String.valueOf(person.get("phone")));if(wage!=null){for(String field:EmployeeCostCalculator.FIELDS)person.put(field,wage.getOrDefault(field,0));source.put("companyBearsIncomeTax",Boolean.TRUE.equals(wage.get("companyBearsIncomeTax")));}}
        source.put("payrollRows",people);return StatementPayrollReview.normalize(source,false);
    }
    private List<Map<String,Object>> reviewChanges(Map<String,Object> batch,Map<String,Object> details){
        var expected=new HashMap<String,Map<String,Object>>();for(var row:EmployeeCostCalculator.records(details.getOrDefault("payrollRows",List.of())))expected.put(String.valueOf(row.get("phone")),EmployeeCostCalculator.employee(row));
        var changes=new ArrayList<Map<String,Object>>();
        for(var item:rows("SELECT * FROM oa_hr_payroll_item WHERE payroll_id=? FOR UPDATE",batch.get("id"))){
            var snapshot=object(item.get("snapshotJson"));var oldWage=StatementPayrollReview.map(snapshot.get("projectWage"));
            String phone=String.valueOf(snapshot.getOrDefault("phonenumber",oldWage.get("phone")));var wage=expected.remove(phone);
            if(wage==null)throw new ApiException(409,"工资批次名册与本期账单不一致，请先核对工资来源");
            var contribution=EmployeeCostCalculator.n(wage,"employeeSocial").add(EmployeeCostCalculator.n(wage,"employeeFund"));
            boolean changed=EmployeeCostCalculator.amount(item.get("grossAmount"),"应发工资").compareTo(EmployeeCostCalculator.n(wage,"grossAmount"))!=0||EmployeeCostCalculator.amount(item.get("netAmount"),"实发工资").compareTo(EmployeeCostCalculator.n(wage,"payrollAmount"))!=0||EmployeeCostCalculator.amount(item.get("tax"),"个税").compareTo(EmployeeCostCalculator.n(wage,"incomeTax"))!=0||EmployeeCostCalculator.amount(item.get("contribution"),"个人缴费").compareTo(contribution)!=0||EmployeeCostCalculator.amount(item.get("deduction"),"个人扣款").compareTo(EmployeeCostCalculator.n(wage,"otherDeduction"))!=0;
            changed=changed||Boolean.TRUE.equals(wage.get("companyBearsIncomeTax"))!=Boolean.TRUE.equals(oldWage.get("companyBearsIncomeTax"));
            if(changed)changes.add(new LinkedHashMap<>(Map.of("item",item,"snapshot",snapshot,"wage",wage)));
        }
        if(expected.values().stream().anyMatch(w->EmployeeCostCalculator.n(w,"grossAmount").signum()>0))throw new ApiException(409,"工资批次缺少本期员工，请先在人事重新生成工资草稿");
        if(!changes.isEmpty()&&locked(batch))throw new ApiException(409,"关联工资正在审批、已批准或已发放，不能直接修改工资和个税；请先撤回／退回工资，已发放走差额更正");
        return changes;
    }
    public void validateReview(long form,Map<String,Object> details){if(!StatementPayrollReview.reviewed(details))return;var batch=linkedPayroll(form,true);if(!batch.isEmpty())reviewChanges(batch,details);}
    /** Called only after the configured statement-confirm action has passed its business authorization. */
    public void applyReview(long form,long statement,long revision,Map<String,Object> details){
        if(!StatementPayrollReview.reviewed(details))return;var batch=linkedPayroll(form,true);if(batch.isEmpty())return;
        var changes=reviewChanges(batch,details);
        for(var change:changes){
            var item=StatementPayrollReview.map(change.get("item"));var snapshot=StatementPayrollReview.map(change.get("snapshot"));var wage=StatementPayrollReview.map(change.get("wage"));
            checkAllocation(id(item.get("userId")),String.valueOf(batch.get("period")),id(batch.get("id")),wage);
            snapshot.put("projectWage",wage);snapshot.put("employeeCostVersion",2);snapshot.put("netOnly",false);snapshot.put("financialStatementId",statement);snapshot.put("financialStatementRevision",revision);
            jdbc.update("UPDATE oa_hr_payroll_item SET snapshot_json=?,base_amount=?,gross_amount=?,net_amount=?,adjustment=?,tax=?,contribution=?,deduction=?,verified=0,tax_entered=1,tax_operator_id=?,tax_update_time=CURRENT_TIMESTAMP WHERE id=?",json(snapshot),wage.get("grossPay"),wage.get("grossAmount"),wage.get("payrollAmount"),wage.get("wageAdjustment"),wage.get("incomeTax"),EmployeeCostCalculator.n(wage,"employeeSocial").add(EmployeeCostCalculator.n(wage,"employeeFund")),wage.get("otherDeduction"),AuthContext.userId(),item.get("id"));
            jdbc.update("INSERT INTO oa_hr_history(entity_type,entity_id,user_id,action,detail_json,operator_id) VALUES('payroll',?,?,'客户账单核定工资同步，需重新核对',?,?)",batch.get("id"),item.get("userId"),json(Map.of("statementId",statement,"statementRevision",revision,"before",item,"after",wage)),AuthContext.userId());
        }
        if(!changes.isEmpty()){var rules=object(batch.get("rulesJson"));rules.put("companyBearsIncomeTax",Boolean.TRUE.equals(details.get("companyBearsIncomeTax")));rules.put("employeeCostVersion",2);rules.put("netOnly",false);jdbc.update("UPDATE oa_hr_payroll SET rules_json=?,revision=revision+1 WHERE id=?",json(rules),batch.get("id"));}
    }
    public Map<String,Object> payrollInput(Map<String,Object> form,Map<String,Object> original){
        var bills=rows("SELECT id,revision,settlement_details_json FROM oa_crm_contract_monthly_settlement WHERE source_form_id=? AND status='active' ORDER BY id DESC",form.get("id"));
        if(bills.isEmpty())return original;var bill=bills.get(0);var details=object(bill.get("settlementDetailsJson"));if(!StatementPayrollReview.reviewed(details))return original;
        details.put("financialStatementId",bill.get("id"));details.put("financialStatementRevision",bill.get("revision"));return details;
    }
    public void requireReviewedWage(long payroll,long user,Map<String,Object> wage){
        var bills=rows("SELECT s.settlement_details_json FROM oa_project_service_form f JOIN oa_crm_contract_monthly_settlement s ON s.source_form_id=f.id AND s.status='active' WHERE f.payroll_id=? ORDER BY s.id DESC",payroll);
        if(bills.isEmpty())return;var details=object(bills.get(0).get("settlementDetailsJson"));if(!StatementPayrollReview.reviewed(details))return;
        var phone=jdbc.queryForObject("SELECT phonenumber FROM sys_user WHERE user_id=?",String.class,user);
        var reviewed=EmployeeCostCalculator.records(details.getOrDefault("payrollRows",List.of())).stream().filter(r->Objects.equals(String.valueOf(r.get("phone")),phone)).findFirst().orElseThrow(()->new ApiException(409,"已确认账单中缺少该员工"));
        for(String field:List.of("grossAmount","payrollAmount","incomeTax"))if(EmployeeCostCalculator.n(EmployeeCostCalculator.employee(reviewed),field).compareTo(EmployeeCostCalculator.n(wage,field))!=0)throw new ApiException(409,"本期工资已由客户账单核定，请先撤回账单核对后更正工资");
        if(Boolean.TRUE.equals(reviewed.get("companyBearsIncomeTax"))!=Boolean.TRUE.equals(wage.get("companyBearsIncomeTax")))throw new ApiException(409,"个税承担方式已由客户账单核定，请先撤回账单核对后更正");
    }
    private Map<String,Object> object(Object value){try{return mapper.readValue(String.valueOf(value),new TypeReference<LinkedHashMap<String,Object>>(){});}catch(Exception e){throw new ApiException(400,"工资来源资料格式错误");}}
    public Map<String,Object> confirmed(Map<String,Object> form,Map<String,Object> original) {
        if(!EmployeeCostCalculator.detailed(original)||!Boolean.TRUE.equals(((Map<?,?>)original.getOrDefault("serviceConfig",Map.of())).get("payrollService"))||EmployeeCostCalculator.records(original.getOrDefault("payrollRows",List.of())).isEmpty())return original;
        var batches=JdbcMaps.camelCase(jdbc.queryForList("SELECT id,status,revision,rules_json FROM oa_hr_payroll WHERE id=? FOR UPDATE",form.get("payrollId")));
        if(batches.isEmpty()||!"approved".equals(batches.get(0).get("status")))throw new ApiException(409,"请先生成人事项目工资，完成人事核对及财务审批，再生成客户账单");
        var batch=batches.get(0);var rules=object(batch.get("rulesJson"));
        if(!String.valueOf(form.get("id")).equals(String.valueOf(rules.get("serviceFormId"))))throw new ApiException(409,"项目工资与来源服务表单不一致");
        var byPhone=new LinkedHashMap<String,Map<String,Object>>();
        for(var item:JdbcMaps.camelCase(jdbc.queryForList("SELECT snapshot_json FROM oa_hr_payroll_item WHERE payroll_id=?",batch.get("id")))){
            var snapshot=object(item.get("snapshotJson"));Object wage=snapshot.get("projectWage");
            if(wage instanceof Map<?,?> map){var row=new LinkedHashMap<String,Object>();map.forEach((k,v)->row.put(String.valueOf(k),v));byPhone.put(String.valueOf(row.get("phone")),row);}
        }
        var details=new LinkedHashMap<String,Object>(original);var rows=new ArrayList<Map<String,Object>>();
        for(var source:EmployeeCostCalculator.records(original.getOrDefault("payrollRows",List.of()))) {
            var row=new LinkedHashMap<String,Object>(source);var confirmed=byPhone.get(String.valueOf(row.get("phone")));
            if(confirmed==null&&EmployeeCostCalculator.n(EmployeeCostCalculator.employee(source),"laborCost").signum()>0)throw new ApiException(409,"已批准工资缺少来源员工明细，请核实工资批次完整性");
            if(confirmed!=null)for(String field:EmployeeCostCalculator.FIELDS)row.put(field,confirmed.getOrDefault(field,0));
            rows.add(row);
        }
        details.put("payrollRows",rows);details.put("confirmedPayrollId",batch.get("id"));details.put("confirmedPayrollRevision",batch.get("revision"));
        return EmployeeCostCalculator.normalize(details,(Map<String,Object>)original.get("serviceConfig"));
    }
    public void requireMutable(long payroll) {
        if(jdbc.queryForObject("SELECT COUNT(*) FROM oa_project_service_form WHERE payroll_id=? AND statement_id IS NOT NULL",Long.class,payroll)>0)throw new ApiException(409,"项目工资已用于客户结算，不能覆盖金额；请使用差额批次更正并处理对应结算差额");
    }
    public void checkAllocation(long user,String period,long payroll,Map<String,Object> wage) {
        boolean hasCharges=List.of("employeeSocial","employeeFund","incomeTax","employerSocial","employerFund").stream().anyMatch(f->EmployeeCostCalculator.amount(wage.get(f),f).signum()>0);
        if(!hasCharges||Boolean.TRUE.equals(wage.get("allocationConfirmed")))return;
        long others=jdbc.queryForObject("SELECT COUNT(*) FROM oa_hr_payroll_item i JOIN oa_hr_payroll p ON p.id=i.payroll_id WHERE i.user_id=? AND p.period=? AND p.id<>? AND p.batch_type='project' AND p.status NOT IN ('void','superseded')",Long.class,user,period,payroll);
        if(others>0)throw new ApiException(409,"该员工本月已有其他项目工资，请确认本项目社保、公积金、个税已按月分摊，避免重复扣缴");
    }
}
