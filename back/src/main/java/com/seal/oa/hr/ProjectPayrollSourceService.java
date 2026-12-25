package com.seal.oa.hr;

import com.seal.oa.auth.AuthContext;
import com.seal.oa.common.ApiException;
import com.seal.oa.delivery.DeliveryProjectService;
import com.seal.oa.oa.EmployeeCostCalculator;
import com.seal.oa.system.MemberIdentity;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import java.math.BigDecimal;
import java.time.*;
import java.util.*;
import static com.seal.oa.hr.HrData.*;
import static com.seal.oa.recruitment.RecruitmentService.num;

/** Project personnel submit wages independently from customer statements. */
@Service
public class ProjectPayrollSourceService {
    @org.springframework.beans.factory.annotation.Autowired private com.seal.oa.delivery.ProjectBusinessEligibility businessProjects;
    @org.springframework.beans.factory.annotation.Autowired private com.seal.oa.delivery.ProjectHandoverLinks handoverLinks;
    @org.springframework.beans.factory.annotation.Autowired private com.seal.oa.delivery.ProjectSpaceOperationNotifications operationNotices;
    @org.springframework.beans.factory.annotation.Autowired private com.seal.oa.delivery.ProjectMonthlySequenceService monthlySequence;
    private final HrData d;private final DeliveryProjectService projects;
    public ProjectPayrollSourceService(HrData d,DeliveryProjectService projects){this.d=d;this.projects=projects;}
    private Map<String,Object> project(long id,boolean write){
        var p=write?projects.workforceProject(id):projects.spaceProject(id);
        if(write)projects.requireSpaceOperation(p,"payroll_source");
        else projects.requireSpaceView(p,"view_payroll");
        if(Boolean.TRUE.equals(p.get("recruitmentRequired"))&&!"company".equals(d.object(p.get("serviceConfig")).get("employmentEmployer")))throw new ApiException(409,"客户聘用人员不纳入本公司项目工资");
        if(write&&(num(p.get("managerUserId"))==0||Set.of("draft","paused","completed","cancelled").contains(text(p.get("status")))))throw new ApiException(409,"请先指定项目负责人并恢复项目履约");return p;
    }
    private Map<String,Object> source(long project,long id,boolean lock){return d.one("SELECT * FROM oa_project_payroll_source WHERE id=? AND project_id=?"+(lock?" FOR UPDATE":""),id,project);}
    public List<Map<String,Object>> list(long project){project(project,false);var rows=d.rows("SELECT s.*,p.status AS payroll_status,p.published FROM oa_project_payroll_source s LEFT JOIN oa_hr_payroll p ON p.id=s.payroll_id WHERE s.project_id=? ORDER BY s.create_time DESC,s.id DESC",project);rows.forEach(r->{r.put("details",d.object(r.remove("detailsJson")));String block=monthlySequence.payrollBlock(project,d.system.requireCurrentUser().tenantId(),text(r.get("serviceMonth")));r.put("canSubmit",block.isBlank());r.put("handoffHint",block);});return rows;}
    Map<String,Object> config(long project,Map<String,Object> fallback){var h=handoverLinks.effective(project);return h.isEmpty()||num(h.get("projectId"))!=project?d.object(fallback.get("serviceConfig")):d.object(d.object(h.get("dataJson")).get("serviceConfig"));}
    private void validateSourceStaff(long project,Map<String,Object> source){
        YearMonth month=YearMonth.parse(text(source.get("serviceMonth")));
        for(var row:d.records(d.object(source.get("detailsJson")).get("rows"))){
            long user=id(row.get("userId"));
            int matches=d.jdbc.queryForObject("SELECT COUNT(*) FROM oa_project_employee a JOIN sys_user u ON u.user_id=a.user_id JOIN sys_dept dept ON dept.dept_id=u.dept_id WHERE a.project_id=? AND a.user_id=? AND a.start_date<=? AND (a.end_date IS NULL OR a.end_date>=?) AND u.status='0' AND u.del_flag='0' AND dept.dept_type='outsourced' AND "+MemberIdentity.condition("u"),Integer.class,project,user,month.atEndOfMonth(),month.atDay(1));
            if(matches==0)throw new ApiException(409,"员工项目关联或账号状态已变化，请退回核对本月人员资料："+text(row.get("name")));
        }
    }
    @Transactional public Map<String,Object> save(long project,Map<String,Object> body){
        var p=project(project,true);d.one("SELECT id FROM oa_delivery_project WHERE id=? FOR UPDATE",project);long id=optionalId(body.get("id"));if(id==0)businessProjects.require(project,d.system.requireCurrentUser().tenantId());
        String month=required(body.get("serviceMonth"),"工资月份",7);YearMonth period;try{period=YearMonth.parse(month);}catch(Exception e){throw new ApiException(400,"工资月份格式应为YYYY-MM");}
        LocalDate first=period.atDay(1),last=period.atEndOfMonth();
        if(first.isBefore(date(p.get("projectStartDate")).withDayOfMonth(1))||first.isAfter(date(p.get("projectEndDate")).withDayOfMonth(1)))throw new ApiException(400,"工资月份超出项目服务期限");
        if(id>0){var old=source(project,id,true);d.revision(old,body);if(!Set.of("draft","rejected").contains(text(old.get("status")))||optionalId(old.get("payrollId"))>0)throw new ApiException(409,"已提交的月度工资不能直接修改，请先撤回或由人事退回");if(!month.equals(text(old.get("serviceMonth"))))throw new ApiException(400,"已保存资料不能更换工资月份");}
        else if(d.jdbc.queryForObject("SELECT COUNT(*) FROM oa_project_payroll_source WHERE project_id=? AND service_month=?",Long.class,project,month)>0)throw new ApiException(409,"该项目本月已有工资资料，请打开已有记录");
        var config=config(project,p);if(!Boolean.TRUE.equals(config.get("payrollService")))throw new ApiException(409,"项目未包含代发工资服务");
        var data=d.object(body.get("details"));boolean company=Boolean.TRUE.equals(data.get("companyBearsIncomeTax"));var clean=new LinkedHashMap<String,Object>();var rows=new ArrayList<Map<String,Object>>();var seen=new HashSet<Long>();
        for(var input:d.records(data.get("rows"))){long user=id(input.get("userId"));if(!seen.add(user))throw new ApiException(400,"同一员工不能重复录入本月工资");
            var employee=d.one("SELECT DISTINCT u.user_id,u.nick_name,u.phonenumber,e.employee_no FROM oa_project_employee a JOIN sys_user u ON u.user_id=a.user_id JOIN oa_hr_employee e ON e.user_id=u.user_id JOIN sys_dept dept ON dept.dept_id=u.dept_id WHERE a.project_id=? AND u.user_id=? AND a.start_date<=? AND (a.end_date IS NULL OR a.end_date>=?) AND u.status='0' AND u.del_flag='0' AND dept.dept_type='outsourced' AND "+MemberIdentity.condition("u"),project,user,last,first);
            var wage=new LinkedHashMap<String,Object>();for(String field:EmployeeCostCalculator.FIELDS)wage.put(field,input.getOrDefault(field,0));wage.put("companyBearsIncomeTax",company);
            var value=EmployeeCostCalculator.employee(wage,config);value.putAll(employee);value.put("name",employee.get("nickName"));value.put("phone",employee.get("phonenumber"));rows.add(value);
        }
        if(rows.isEmpty()||rows.size()>500)throw new ApiException(400,"请录入1至500名真实项目员工的工资");
        clean.put("rows",rows);clean.put("serviceConfig",config);clean.put("companyBearsIncomeTax",company);clean.put("remark",limited(data.get("remark"),2000));
        if(id==0)id=d.insert("INSERT INTO oa_project_payroll_source(project_id,service_month,details_json,create_by) VALUES(?,?,?,?)",project,month,d.json(clean),AuthContext.userId());
        else d.jdbc.update("UPDATE oa_project_payroll_source SET details_json=?,status='draft',revision=revision+1 WHERE id=?",d.json(clean),id);
        d.history("projectPayrollSource",id,null,"保存项目月度工资资料",Map.of("projectId",project,"serviceMonth",month));releaseAfterFulfillment(project,month);return source(project,id,false);
    }
    @Transactional public void submit(long project,long id,Map<String,Object> body){
        var p=project(project,true);d.one("SELECT id FROM oa_delivery_project WHERE id=? FOR UPDATE",project);var s=source(project,id,true);d.revision(s,body);d.expect(s,"draft","rejected");
        monthlySequence.requirePayroll(project,d.system.requireCurrentUser().tenantId(),text(s.get("serviceMonth")));
        if(handoverLinks.effective(project).isEmpty())throw new ApiException(409,"请先完成项目交接确认，再提交工资核对");
        if(!Boolean.TRUE.equals(config(project,p).get("payrollService")))throw new ApiException(409,"当前项目未包含代发工资服务");
        validateSourceStaff(project,s);
        var notice=operationNotices.before("payroll_source");
        d.jdbc.update("UPDATE oa_project_payroll_source SET status='submitted',submit_time=CURRENT_TIMESTAMP,revision=revision+1 WHERE id=?",id);
        notifyHr(p,s);
        d.history("projectPayrollSource",id,null,"提交人事核对",Map.of("projectId",project));
        operationNotices.completed(notice,project,"payroll_source","项目月度工资已提交人事核对："+p.get("name")+" "+s.get("serviceMonth"),Map.of("projectId",project,"sourceId",id));
    }
    private void notifyHr(Map<String,Object> p,Map<String,Object> s){
        for(var reviewer:d.rows("SELECT DISTINCT u.user_id FROM sys_user u JOIN sys_user_role ur ON ur.user_id=u.user_id JOIN sys_role r ON r.role_id=ur.role_id JOIN sys_role_module rm ON rm.role_id=r.role_id AND rm.module_id=? JOIN sys_role_module_action a ON a.role_id=r.role_id AND a.module_id=rm.module_id AND a.action_code='generate' WHERE u.tenant_id=? AND u.status='0' AND u.del_flag='0' AND r.status='0' AND r.del_flag='0' AND "+MemberIdentity.internalCondition("u"),PAYROLL,d.system.requireCurrentUser().tenantId()))
            if(d.scope.canAccess(id(reviewer.get("userId")),p.get("managerDeptId"),p.get("managerUserId")))d.todo(id(reviewer.get("userId")),"项目月度履约已完成，工资资料待人事核对："+p.get("name")+" "+s.get("serviceMonth"),"projectPayrollSource",id(s.get("id")),"project-payroll-source-"+s.get("id")+"-r"+s.get("revision")+"-"+reviewer.get("userId"));
    }
    /** Trusted business handoff after completed fulfillment; creates no payroll batch and approves nothing. */
    @Transactional public void releaseAfterFulfillment(long project,String month){
        long tenant=d.system.requireCurrentUser().tenantId();
        if(!monthlySequence.payrollBlock(project,tenant,month).isBlank())return;
        var rows=d.rows("SELECT s.* FROM oa_project_payroll_source s JOIN oa_delivery_project p ON p.id=s.project_id WHERE s.project_id=? AND p.tenant_id=? AND s.service_month=? AND s.status='draft' AND s.payroll_id IS NULL FOR UPDATE",project,tenant,month);
        if(rows.isEmpty())return;var s=rows.get(0);if(d.records(d.object(s.get("detailsJson")).get("rows")).isEmpty())return;
        var p=d.one("SELECT p.*,u.dept_id AS manager_dept_id FROM oa_delivery_project p LEFT JOIN sys_user u ON u.user_id=p.manager_user_id AND u.tenant_id=p.tenant_id WHERE p.id=? AND p.tenant_id=?",project,tenant);
        var notice=operationNotices.before("payroll_source");
        d.jdbc.update("UPDATE oa_project_payroll_source SET status='submitted',submit_time=CURRENT_TIMESTAMP,revision=revision+1 WHERE id=? AND status='draft'",s.get("id"));
        s.put("revision",num(s.get("revision"))+1);notifyHr(p,s);
        d.history("projectPayrollSource",id(s.get("id")),null,"月度履约已完成，自动移交人事核对",Map.of("projectId",project,"serviceMonth",month));
        operationNotices.completed(notice,project,"payroll_source","项目月度工资已提交人事核对："+p.get("name")+" "+month,Map.of("projectId",project,"sourceId",s.get("id")));
    }
    @Transactional public void withdraw(long project,long id,Map<String,Object> body){project(project,true);var s=source(project,id,true);d.revision(s,body);d.expect(s,"submitted");d.jdbc.update("UPDATE oa_project_payroll_source SET status='draft',revision=revision+1 WHERE id=?",id);closeTodos(id);d.history("projectPayrollSource",id,null,"撤回人事核对",Map.of());}
    public List<Map<String,Object>> sources(){d.require(PAYROLL,"generate");var rows=d.rows("SELECT s.*,p.name AS project_name,p.manager_user_id,u.dept_id,m.name AS customer_name FROM oa_project_payroll_source s JOIN oa_delivery_project p ON p.id=s.project_id JOIN oa_merchant m ON m.id=p.customer_id LEFT JOIN sys_user u ON u.user_id=p.manager_user_id WHERE p.tenant_id=? AND s.status='submitted' AND s.payroll_id IS NULL ORDER BY s.create_time DESC,s.id DESC",d.system.requireCurrentUser().tenantId());return rows.stream().filter(r->monthlySequence.payrollBlock(id(r.get("projectId")),d.system.requireCurrentUser().tenantId(),text(r.get("serviceMonth"))).isBlank()).filter(r->d.scope.canAccess(AuthContext.userId(),r.get("deptId"),r.get("managerUserId"))).map(r->{var details=d.object(r.remove("detailsJson"));r.put("netAmount",d.records(details.get("rows")).stream().map(v->optionalMoney(v.get("payrollAmount"))).reduce(BigDecimal.ZERO,BigDecimal::add));r.put("sourceKind","space");return r;}).toList();}
    @Transactional public void reject(long project,long id,Map<String,Object> body){d.require(PAYROLL,"generate");var p=projects.workforceProject(project);var s=source(project,id,true);d.revision(s,body);d.expect(s,"submitted");d.jdbc.update("UPDATE oa_project_payroll_source SET status='rejected',revision=revision+1 WHERE id=?",id);closeTodos(id);d.history("projectPayrollSource",id,null,"人事退回项目调整",Map.of("reason",limited(body.get("reason"),2000)));if(num(p.get("managerUserId"))>0)d.todo(num(p.get("managerUserId")),"项目月度工资已退回，请调整："+p.get("name")+" "+s.get("serviceMonth"),"deliveryProjectFollowup",project,"project-payroll-return-"+id+"-"+s.get("revision"));}
    private void closeTodos(long source){d.jdbc.update("UPDATE oa_todo SET status='done' WHERE business_type='projectPayrollSource' AND business_id=? AND status='todo'",source);}
    @Transactional public Map<String,Object> generate(long project,long id,Map<String,Object> body){
        d.require(PAYROLL,"generate");var p=projects.workforceProject(project);d.one("SELECT id FROM oa_delivery_project WHERE id=? FOR UPDATE",project);var s=source(project,id,true);
        if(optionalId(s.get("payrollId"))>0)return Map.of("payrollId",s.get("payrollId"),"existing",true);
        monthlySequence.requirePayroll(project,d.system.requireCurrentUser().tenantId(),text(s.get("serviceMonth")));
        d.revision(s,body);d.expect(s,"submitted");var details=d.object(s.get("detailsJson"));String month=text(s.get("serviceMonth"));
        validateSourceStaff(project,s);
        var rules=new LinkedHashMap<String,Object>();rules.put("projectId",project);rules.put("projectName",p.get("name"));rules.put("customerName",p.get("customerName"));rules.put("projectPayrollSourceId",id);rules.put("employeeCostVersion",2);rules.put("netOnly",false);rules.put("companyBearsIncomeTax",Boolean.TRUE.equals(details.get("companyBearsIncomeTax")));
        long batch=d.insert("INSERT INTO oa_hr_payroll(period,batch_type,rules_json,create_by,reason) VALUES(?,'project',?,?,?)",month,d.json(rules),AuthContext.userId(),"项目空间月度工资资料 #"+id+"，待人事核对");
        for(var row:d.records(details.get("rows"))){
            long user=id(row.get("userId"));var e=d.employee(user);if(!"outsourced".equals(e.get("workforceType")))throw new ApiException(409,"工资人员已不属于项目外包人员，请退回项目核实");
            var wage=EmployeeCostCalculator.employee(row,d.object(details.get("serviceConfig")));var snapshot=new LinkedHashMap<>(e);snapshot.putAll(rules);snapshot.put("projectWage",wage);snapshot.put("importedNetAmount",wage.get("payrollAmount"));
            d.insert("INSERT INTO oa_hr_payroll_item(payroll_id,user_id,snapshot_json,base_amount,allowance,tax_entered,gross_amount,net_amount,adjustment,tax,contribution,deduction) VALUES(?,?,?,?,0,1,?,?,?,?,?,?)",batch,user,d.json(snapshot),wage.get("grossPay"),wage.get("grossAmount"),wage.get("payrollAmount"),wage.get("wageAdjustment"),wage.get("incomeTax"),EmployeeCostCalculator.n(wage,"employeeSocial").add(EmployeeCostCalculator.n(wage,"employeeFund")),wage.get("otherDeduction"));
        }
        d.jdbc.update("UPDATE oa_project_payroll_source SET status='generated',payroll_id=?,revision=revision+1 WHERE id=?",batch,id);closeTodos(id);d.history("payroll",batch,null,"从项目空间生成工资草稿",Map.of("projectPayrollSourceId",id,"projectId",project));return Map.of("payrollId",batch,"existing",false);
    }
}
