package com.seal.oa.delivery;

import com.seal.oa.auth.AuthContext;
import com.seal.oa.common.ApiException;
import com.seal.oa.recruitment.RecruitmentService;
import com.seal.oa.workflow.*;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import java.time.*;
import java.util.*;
import static com.seal.oa.recruitment.RecruitmentService.*;

/** Monthly operational completion never changes project lifetime or financial documents. */
@Service
public class ProjectMonthlyService implements WorkflowActionHandler {
    private final RecruitmentService db;
    private final DeliveryProjectService projects;
    private final ProjectServiceConfiguration settings;
    @org.springframework.beans.factory.annotation.Autowired private ProjectMonthlySequenceService sequence;
    @org.springframework.beans.factory.annotation.Autowired private org.springframework.beans.factory.ObjectProvider<com.seal.oa.hr.ProjectPayrollSourceService> payrollSources;
    @org.springframework.beans.factory.annotation.Autowired private ProjectSpaceAccessService spaceAccess;
    @org.springframework.beans.factory.annotation.Autowired private ProjectSpaceOperationNotifications operationNotices;
    @org.springframework.beans.factory.annotation.Autowired private org.springframework.beans.factory.ObjectProvider<com.seal.oa.lowcode.LowCodeWorkflowService> engine;
    private static final Map<String,String> SERVICES=new LinkedHashMap<>();
    static { SERVICES.put("payrollService","本月工资资料");SERVICES.put("socialInsuranceService","代缴社保");SERVICES.put("housingFundService","代缴公积金");SERVICES.put("commercialInsuranceService","商业保险"); }
    public ProjectMonthlyService(RecruitmentService db,DeliveryProjectService projects,ProjectServiceConfiguration settings){this.db=db;this.projects=projects;this.settings=settings;}
    private long tenant(){return db.system().requireCurrentUser().tenantId();}
    private Map<String,Object> rawProject(long project){return db.one("SELECT p.*,c.billing_mode,c.start_date,c.end_date,c.status AS contract_status,c.deleted AS contract_deleted FROM oa_delivery_project p JOIN oa_crm_contract c ON c.id=p.contract_id AND c.tenant_id=p.tenant_id WHERE p.id=? AND p.tenant_id=? AND p.deleted=0 FOR UPDATE",project,tenant());}
    private void writable(Map<String,Object> p){
        if(!"monthly".equals(p.get("billingMode")))throw new ApiException(409,"月度履约适用于月结合同项目");
        if(Set.of("draft","paused","completed","cancelled").contains(text(p.get("status")))||num(p.get("managerUserId"))==0)throw new ApiException(409,"项目尚未生效、已暂停或结束，不能办理月度履约");
        if(num(p.get("contractDeleted"))!=0||Set.of("completed","terminated","void").contains(text(p.get("contractStatus"))))throw new ApiException(409,"合同已结束，不能新增履约办理");
        if(db.jdbc().queryForObject("SELECT COUNT(*) FROM oa_workflow_request WHERE id=? AND status='running'",Integer.class,p.get("workflowRequestId"))>0)throw new ApiException(409,"项目设置正在审批，请完成后再办理");
    }
    private boolean authorized(Map<String,Object> p,String action){
        return spaceAccess.canOperate(p,AuthContext.userId(),action);
    }
    private Map<String,Object> row(long project,long id){return db.one("SELECT f.*,u.nick_name AS completed_name FROM oa_project_monthly_fulfillment f LEFT JOIN sys_user u ON u.user_id=f.completed_by AND u.tenant_id=f.tenant_id WHERE f.id=? AND f.project_id=? AND f.tenant_id=? FOR UPDATE",id,project,tenant());}
    private Map<String,Object> config(long project){return db.object(settings.snapshot(project,Map.of()).get("serviceConfig"));}
    private YearMonth month(Object value,Map<String,Object> p){
        YearMonth month;try{month=YearMonth.parse(text(value));}catch(Exception e){throw new ApiException(400,"履约月份格式应为YYYY-MM");}
        if(month.isAfter(YearMonth.now()))throw new ApiException(400,"不能提前确认未来月份履约");
        for(String field:List.of("startDate","endDate"))if(p.get(field)!=null){var bound=YearMonth.from(LocalDate.parse(text(p.get(field)).substring(0,10)));if("startDate".equals(field)?month.isBefore(bound):month.isAfter(bound))throw new ApiException(400,"履约月份须在合同服务起止月份内");}
        return month;
    }
    private Map<String,Object> payroll(long project,String month){
        var sources=db.rows("SELECT id,status,details_json,payroll_id FROM oa_project_payroll_source WHERE project_id=? AND service_month=?",project,month);
        YearMonth period=YearMonth.parse(month);
        long people=db.jdbc().queryForObject("SELECT COUNT(*) FROM oa_project_employee WHERE project_id=? AND start_date<=? AND (end_date IS NULL OR end_date>=?)",Long.class,project,period.atEndOfMonth(),period.atDay(1));
        if(sources.isEmpty())return Map.of("done",people==0,"label",people==0?"本月无应发人员，无需准备工资资料":"尚未录入本月工资资料","nextStep",people==0?"":"由项目负责人在人员台账录入本月工资资料并保存；人事核算、审批和发放在履约与客户账单之后办理");
        var source=sources.get(0);var rows=db.array(db.object(source.get("detailsJson")).get("rows"));
        boolean ready=people==0||num(source.get("payrollId"))>0||!rows.isEmpty();
        return Map.of("done",ready,"label",ready?"本月工资资料已准备，工资核算与发放由后续人事流程办理":"本月工资资料缺少人员明细","nextStep",ready?"":"请在人员台账补齐本月人员工资资料并保存草稿，无需先提交工资审批");
    }
    private Map<String,Object> completion(long project,String month,Map<String,Object> details,Map<String,Object> payroll){
        var services=db.object(details.get("services"));var checks=db.object(details.get("checks"));var items=new ArrayList<Map<String,Object>>();
        for(var service:SERVICES.entrySet())if(Boolean.TRUE.equals(services.get(service.getKey()))){
            boolean wage="payrollService".equals(service.getKey()),done=wage?Boolean.TRUE.equals(payroll.get("done")):Boolean.TRUE.equals(checks.get(service.getKey()));
            var item=new LinkedHashMap<String,Object>();item.put("key",service.getKey());item.put("label",service.getValue());item.put("done",done);
            item.put("description",wage?payroll.get("label"):done?"已办理":"尚未勾选“"+service.getValue()+"已办理”");
            item.put("nextStep",wage?payroll.getOrDefault("nextStep",done?"":"由项目负责人在人员台账录入本月工资并提交人事核对"):done?"":"请在月度履约的“修改 → 服务办理情况”核对后勾选已办理并保存");
            if(wage){item.put("payrollId",payroll.getOrDefault("payrollId",0));item.put("stage",payroll.getOrDefault("stage","unrecorded"));}
            items.add(item);
        }
        var missing=items.stream().filter(item->!Boolean.TRUE.equals(item.get("done"))).toList();
        return Map.of("serviceMonth",month,"ready",missing.isEmpty(),"items",items,"missing",missing);
    }
    private Map<String,Object> decorate(Map<String,Object> r){
        var details=db.object(r.remove("detailsJson"));r.put("details",details);
        var snapshot=db.object(details.get("services"));var wages=Boolean.TRUE.equals(snapshot.get("payrollService"))?payroll(num(r.get("projectId")),text(r.get("serviceMonth"))):Map.<String,Object>of();if(!wages.isEmpty())r.put("payrollProgress",wages);
        r.put("completionCheck",completion(num(r.get("projectId")),text(r.get("serviceMonth")),details,wages));
        var bill=sequence.statement(num(r.get("projectId")),tenant(),text(r.get("serviceMonth")));
        r.put("statementId",bill.getOrDefault("id",0));r.put("statementStatus",bill.getOrDefault("status",""));
        if("completed".equals(r.get("status")))r.put("nextStep",bill.isEmpty()?"本月履约已完成，下一步请财务登记客户月账单":"本月客户账单已登记；含代发工资的项目由人事核对工资资料并生成工资");
        return r;
    }
    public Map<String,Object> view(long project){
        projects.requireSpaceView(projects.spaceProject(project),"view_monthly");
        var p=projects.spaceProject(project);var rows=db.rows("SELECT f.*,u.nick_name AS completed_name,w.status AS workflow_status FROM oa_project_monthly_fulfillment f LEFT JOIN sys_user u ON u.user_id=f.completed_by AND u.tenant_id=f.tenant_id LEFT JOIN oa_workflow_request w ON w.id=f.workflow_request_id AND w.tenant_id=f.tenant_id WHERE f.project_id=? AND f.tenant_id=? ORDER BY f.service_month DESC,f.id DESC",project,tenant());rows.forEach(this::decorate);
        boolean live="active".equals(ProjectStatus.lifecycle(p))&&"monthly".equals(p.get("billingMode"))&&!"running".equals(p.get("workflowStatus"));
        return Map.of("rows",rows,"services",config(project),"canManage",live&&authorized(p,"monthly_manage"),"canComplete",live&&authorized(p,"month_complete"));
    }
    public Map<String,Object> task(long project,long id){
        projects.spaceProject(project);var f=row(project,id);
        var tasks=db.rows("SELECT t.id,t.assignee_id,t.status,i.status AS instance_status FROM oa_workflow_request w JOIN oa_process_instance i ON i.id=w.process_instance_id AND i.tenant_id=w.tenant_id JOIN oa_process_task t ON t.instance_id=i.id WHERE w.id=? AND w.tenant_id=? ORDER BY CASE WHEN t.status='todo' AND i.status='running' THEN 0 ELSE 1 END,t.create_time DESC,t.id DESC",f.get("workflowRequestId"),tenant());
        if(tasks.isEmpty())throw new ApiException(409,"本月履约尚未发起审批流程");var task=tasks.get(0);
        if(num(task.get("assigneeId"))==AuthContext.userId()&&"todo".equals(task.get("status"))&&"running".equals(task.get("instanceStatus")))return engine.getObject().pendingTask(text(task.get("id")),AuthContext.userId());
        var result=engine.getObject().approvalDetail(text(task.get("id")),tenant());result.put("canApprove",false);result.put("canHandle",false);result.put("approvalEditableFields",List.of());result.put("handlingEditableFields",List.of());return result;
    }
    public Map<String,Object> completionCheck(long project,long id){
        projects.requireSpaceView(projects.spaceProject(project),"view_monthly");
        return db.object(decorate(row(project,id)).get("completionCheck"));
    }
    @Transactional public Map<String,Object> save(long project,Map<String,Object> body){
        projects.spaceProject(project);var p=rawProject(project);writable(p);if(!authorized(p,"monthly_manage"))throw new ApiException(403,"仅有月度履约权限的项目负责人、办事负责人或创建人可维护");
        String period=month(body.get("serviceMonth"),p).toString();long id=num(body.get("id"));
        var notice=operationNotices.before("monthly_manage");
        Map<String,Object> services=config(project);
        if(id>0){var old=row(project,id);db.revision(old,body);if(!Set.of("pending","rejected","withdrawn").contains(text(old.get("status"))))throw new ApiException(409,"本月履约正在确认或已完成，不能直接修改");if(!period.equals(text(old.get("serviceMonth"))))throw new ApiException(400,"已保存的履约记录不能更换月份");services=db.object(db.object(old.get("detailsJson")).get("services"));}
        else if(db.jdbc().queryForObject("SELECT COUNT(*) FROM oa_project_monthly_fulfillment WHERE project_id=? AND service_month=?",Integer.class,project,period)>0)throw new ApiException(409,"本月已有履约记录，请打开已有记录");
        var checks=new LinkedHashMap<String,Object>();var submitted=db.object(body.get("checks"));
        for(String key:SERVICES.keySet())if(Boolean.TRUE.equals(services.get(key))&&!"payrollService".equals(key))checks.put(key,Boolean.TRUE.equals(submitted.get(key)));
        var details=Map.of("services",services,"checks",checks,"remark",limited(body.get("remark"),4000,"履约说明"));
        if(id==0)id=db.insert("INSERT INTO oa_project_monthly_fulfillment(tenant_id,project_id,service_month,details_json,create_by) VALUES(?,?,?,?,?)",tenant(),project,period,db.json(details),AuthContext.userId());
        else db.jdbc().update("UPDATE oa_project_monthly_fulfillment SET details_json=?,status='pending',revision=revision+1 WHERE id=?",db.json(details),id);
        operationNotices.completed(notice,project,"monthly_manage","项目月度履约资料已维护："+p.get("name")+" "+period,Map.of("projectId",project,"fulfillmentId",id));
        return decorate(row(project,id));
    }
    @Override public Set<String> handlerKeys(){return Set.of("delivery.project.month_complete");}
    @Override public boolean supportsAction(long module,String action){return module==341802&&"month_complete".equals(action);}
    @Override public void validate(WorkflowActionContext c){
        var b=c.payload();long project=num(b.get("projectId"));var p=rawProject(project);writable(p);var f=row(project,num(b.get("fulfillmentId")));
        if(c.requestId()==0){projects.spaceProject(project);if(!authorized(p,"month_complete"))throw new ApiException(403,"没有确认本月履约完成权限");db.revision(f,Map.of("revision",b.getOrDefault("revision",-1)));if(!Set.of("pending","rejected","withdrawn").contains(text(f.get("status"))))throw new ApiException(409,"本月履约已提交或完成");b.put("submitterId",AuthContext.userId());}
        else if(!"approving".equals(f.get("status"))||num(f.get("workflowRequestId"))!=c.requestId())throw new ApiException(409,"月度履约流程已变化");
        month(f.get("serviceMonth"),p);var details=db.object(f.get("detailsJson"));var services=db.object(details.get("services"));var checks=db.object(details.get("checks"));
        var wages=Boolean.TRUE.equals(services.get("payrollService"))?payroll(project,text(f.get("serviceMonth"))):Map.<String,Object>of();
        var check=completion(project,text(f.get("serviceMonth")),details,wages);
        if(!Boolean.TRUE.equals(check.get("ready")))throw new ApiException(409,text(f.get("serviceMonth"))+" 月度履约尚未完成："+db.array(check.get("missing")).stream().map(db::object).map(item->text(item.get("label"))+"："+text(item.get("description"))+"；下一步："+text(item.get("nextStep"))).collect(java.util.stream.Collectors.joining("；")));
        var display=new ArrayList<Map<String,Object>>();display.add(Map.of("label","项目","value",p.get("name")));display.add(Map.of("label","履约月份","value",f.get("serviceMonth")));
        for(String key:SERVICES.keySet())if(Boolean.TRUE.equals(services.get(key)))display.add(Map.of("label",SERVICES.get(key),"value","payrollService".equals(key)?wages.get("label"):"已办理"));
        display.add(Map.of("label","确认范围","value","仅确认当月项目服务完成；提示财务登记客户月账单，人事根据已完成履约的工资资料生成工资，项目继续履约"));display.add(Map.of("label","履约说明","value",text(details.get("remark"))));b.put("_workflowDisplay",display);
    }
    @Override public void submitted(WorkflowActionContext c){db.jdbc().update("UPDATE oa_project_monthly_fulfillment SET status='approving',workflow_request_id=? WHERE id=? AND project_id=?",c.requestId(),c.payload().get("fulfillmentId"),c.payload().get("projectId"));}
    @Override public void validateCompletion(WorkflowActionContext c,String instance,String task,boolean pass,String comment,Long operator){
        if(pass&&num(c.payload().get("submitterId"))==operator&&!WorkflowApprovalContext.allowsSelfApproval(operator))throw new ApiException(403,"不能审批本人提交的月度履约确认");
        if(pass)validate(c);
    }
    @Override public Object execute(WorkflowActionContext c){
        validate(c);var b=c.payload();db.jdbc().update("UPDATE oa_project_monthly_fulfillment SET status='completed',completed_by=?,completed_time=CURRENT_TIMESTAMP,revision=revision+1 WHERE id=? AND project_id=?",AuthContext.userId(),b.get("fulfillmentId"),b.get("projectId"));
        String period=text(row(num(b.get("projectId")),num(b.get("fulfillmentId"))).get("serviceMonth"));
        db.jdbc().update("INSERT INTO oa_delivery_project_event(project_id,event_type,content,payload_json,operator_id) VALUES(?,'month_complete',?,?,?)",b.get("projectId"),period+"履约已完成，项目继续履约",db.json(Map.of("fulfillmentId",b.get("fulfillmentId"),"serviceMonth",period)),AuthContext.userId());
        payrollSources.getObject().releaseAfterFulfillment(num(b.get("projectId")),period);
        return Map.of("projectId",b.get("projectId"),"fulfillmentId",b.get("fulfillmentId"),"serviceMonth",period,"nextStep","生成本月客户账单");
    }
    @Override public void workflowStateChanged(WorkflowActionContext c,String instance,String state,String task,String name){if("审批未通过".equals(state))returned(c,"rejected");}
    @Override public void withdrawn(WorkflowActionContext c,String instance,String task,String reason){returned(c,"withdrawn");}
    private void returned(WorkflowActionContext c,String state){db.jdbc().update("UPDATE oa_project_monthly_fulfillment SET status=?,revision=revision+1 WHERE id=? AND workflow_request_id=? AND status='approving'",state,c.payload().get("fulfillmentId"),c.requestId());}
}
