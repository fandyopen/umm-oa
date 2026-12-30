package com.seal.oa.hr;

import static com.seal.oa.hr.HrData.*;

import com.seal.oa.auth.AuthContext;
import com.seal.oa.common.ApiException;
import com.seal.oa.delivery.DeliveryProjectService;
import com.seal.oa.oa.ContractServiceFeeRule;
import com.seal.oa.oa.MonthlySettlementCalculator;
import com.seal.oa.oa.EmployeeCostCalculator;
import com.seal.oa.system.HrMemberService;
import com.seal.oa.system.MemberIdentity;
import com.seal.oa.workflow.WorkflowActionContext;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.YearMonth;
import java.util.*;

/** Project assignment is independent of the company's employment relationship and payroll history. */
@Service
public class ProjectWorkforceService {
    @org.springframework.beans.factory.annotation.Autowired private com.seal.oa.delivery.ProjectBusinessEligibility businessProjects;
    @org.springframework.beans.factory.annotation.Autowired private com.seal.oa.delivery.ProjectSpaceOperationNotifications operationNotices;
    @org.springframework.beans.factory.annotation.Autowired private org.springframework.beans.factory.ObjectProvider<com.seal.oa.workflow.WorkflowActionService> workflows;
    private final HrData d;
    private final DeliveryProjectService projects;
    private final HrMemberService members;
    private final com.seal.oa.system.ProjectEmployeeRoleService projectRoles;
    private final ProjectFormEmployeeService formEmployees;
    private final ProjectWorkforceDepartmentService departments;
    private final HrWorkLocations locations;
    private final ProjectPayrollCostService projectCosts;
    private final com.seal.oa.oa.DocumentLifecycleService lifecycle;
    private final com.seal.oa.delivery.ProjectServiceConfiguration projectConfiguration;
    public ProjectWorkforceService(HrData d, DeliveryProjectService projects, HrMemberService members,com.seal.oa.system.ProjectEmployeeRoleService projectRoles,ProjectFormEmployeeService formEmployees,ProjectPayrollCostService projectCosts,com.seal.oa.oa.DocumentLifecycleService lifecycle,com.seal.oa.delivery.ProjectServiceConfiguration projectConfiguration,ProjectWorkforceDepartmentService departments,HrWorkLocations locations) {
        this.d=d; this.projects=projects; this.members=members;this.projectRoles=projectRoles;this.formEmployees=formEmployees;
        this.projectCosts=projectCosts;
        this.projectConfiguration=projectConfiguration;
        this.lifecycle=lifecycle;
        this.departments=departments;
        this.locations=locations;
    }
    private long tenant() { return d.system.requireCurrentUser().tenantId(); }
    private Map<String,Object> project(long id, boolean write) {
        if(!write){
            var readable=projects.spaceProject(id);
            if(projects.canSpaceView(readable,"view_workforce")||projects.canSpaceView(readable,"view_payroll"))return readable;
        }
        if(write)d.require(341802,"workforce");
        else if(!d.allowed(341802,"workforce")&&!d.allowed(341802,"payroll_source")&&!d.allowed(341802,"service_followup")&&!d.allowed(341802,"service_void")&&!d.allowed(PAYROLL,"generate"))throw new ApiException(403,"没有项目人员查看权限");
        var p=projects.workforceProject(id);
        projects.requireSpaceRead(p);
        if(write){projects.requireSpaceOperation(p,"workforce");mutableProject(p);}
        return p;
    }
    private void mutableProject(Map<String,Object> p) {
        if(Set.of("draft","completed","cancelled","paused").contains(text(p.get("status"))))
            throw new ApiException(409,"项目已暂停或结束，仅可查看历史资料");
        if(optionalId(p.get("managerUserId"))==0) throw new ApiException(409,"请先指定项目负责人");
    }
    public Map<String,Object> options(long project) {
        var readable=project(project,false);
        boolean manage=projects.canSpaceOperate(readable,"workforce");
        var options=new LinkedHashMap<String,Object>();
        var parent=departments.parent();
        options.put("departments",parent.isEmpty()?List.of():List.of(parent));
        options.put("canManage",manage);
        options.put("canExport",d.allowed(341802,"workforce_export"));
        options.put("canGeneratePayroll",d.allowed(PAYROLL,"generate"));
        options.put("defaultDepartment",parent);
        options.put("projectDepartmentName",departments.displayName(project,text(readable.get("name"))));
        if(!Boolean.TRUE.equals(readable.get("recruitmentRequired"))){
            if(manage)options.put("staffApproval",operationNotices.beforeStaffAddition().containsKey("staffApproval"));
            if(projects.canSpaceView(readable,"view_workforce")||manage)options.put("staffBatches",staffBatches(project,manage));
        }
        return options;
    }
    // startDate is still accepted for historical requests and confirmed recruitment entries.
    private static final List<String> STAFF_FIELDS=List.of("name","phone","positionName","cityName","idCard","personnelTypeName","startDate","contractStart","contractEnd","accountName","bankName","bankAccount");
    private String staffCard(Map<String,Object> row){
        String card=text(row.get("idCard"));
        if(row.get("idCard") instanceof Number || card.matches("(?i)[0-9.]+e[+-]?[0-9]+"))
            throw new ApiException(400,row.get("name")+"的身份证号请使用文本格式填写，避免精度丢失");
        if(card.length()>32)throw new ApiException(400,row.get("name")+"的身份证号不能超过32个字符");
        return card;
    }
    private List<Map<String,Object>> staffRows(Object raw){
        var rows=d.records(raw);
        if(rows.size()>500)throw new ApiException(400,"每次最多导入500名项目员工");
        var clean=new ArrayList<Map<String,Object>>();
        for(var row:rows){
            var person=new LinkedHashMap<String,Object>();
            for(var key:STAFF_FIELDS)person.put(key,"idCard".equals(key)?staffCard(row):limited(row.get(key),200));
            clean.add(person);
        }
        return clean;
    }
    // Pending batches are workflow snapshots, never active employee or payroll records.
    private List<Map<String,Object>> staffBatches(long project,boolean includeReturns){
        var result=new ArrayList<Map<String,Object>>();
        var newer=new HashSet<String>();
        // Batch payloads store a numeric projectId. Narrow the query before decoding them in Java.
        String states=includeReturns?"('running','withdrawn','rejected','approved')":"('running')";
        for(var request:d.rows("""
                SELECT id,status,payload_json,process_task_name,create_time FROM oa_workflow_request
                WHERE tenant_id=? AND module_id=341802 AND action_code='recruit_staff' AND handler_key='delivery.recruit.staff'
                AND status IN %s AND payload_json LIKE ? AND REPLACE(payload_json,' ','') LIKE ? ORDER BY id DESC
                """.formatted(states),tenant(),"%\"staffBatch\"%","%\"projectId\":"+project+",%")){
            var payload=d.object(request.remove("payloadJson"));
            if(!"projectStaff".equals(payload.get("staffBatch"))||optionalId(payload.get("projectId"))!=project)continue;
            boolean pending="running".equals(request.get("status"));
            boolean retry=includeReturns && optionalId(payload.get("submitterId"))==AuthContext.userId()
                    && Set.of("withdrawn","rejected").contains(text(request.get("status")));
            var rows=new ArrayList<Map<String,Object>>();
            for(var person:d.records(payload.get("rows"))){
                boolean latest=newer.add(text(person.get("phone")));
                if(retry && latest)rows.add(person);
                if(pending)rows.add(Map.of("name",text(person.get("name")),"phone",text(person.get("phone")),
                        "positionName",text(person.get("positionName")),"startDate",text(person.get("startDate")),
                        "cityName",text(person.get("cityName")),"personnelTypeName",text(person.get("personnelTypeName"))));
            }
            if(rows.isEmpty())continue;
            request.put("source",payload.get("source"));request.put("deptId",payload.get("deptId"));
            request.put("rows",rows);result.add(request);
        }
        return result;
    }
    private void checkPending(long project,List<Map<String,Object>> rows,long except){
        var phones=new HashSet<String>();rows.forEach(p->phones.add(text(p.get("phone"))));
        for(var batch:staffBatches(project,false))if(id(batch.get("id"))!=except)
            for(var person:d.records(batch.get("rows")))if(phones.contains(text(person.get("phone"))))
                throw new ApiException(409,person.get("name")+"已有待审批增员申请，请勿重复提交");
    }
    public List<Map<String,Object>> roster(long project) {
        return roster(project,false);
    }
    private List<Map<String,Object>> roster(long project,boolean export) {
        project(project,false);
        var roster=d.rows("""
                SELECT a.*,u.nick_name,u.phonenumber,u.email,e.employee_no,e.employment_status,e.contract_start,e.contract_end,
                  dept.dept_name FROM oa_project_employee a JOIN sys_user u ON u.user_id=a.user_id
                  JOIN oa_hr_employee e ON e.user_id=u.user_id LEFT JOIN sys_dept dept ON dept.dept_id=u.dept_id
                WHERE a.project_id=? ORDER BY a.create_time DESC,a.id DESC
                """,project);
        var sources=new HashMap<Long,String>();
        for(var event:d.rows("SELECT detail_json FROM oa_hr_history WHERE entity_type='projectEmployee' AND entity_id=? AND action='关联项目员工'",project)){
            var details=d.object(event.get("detailJson"));
            if(details.get("assignmentId")!=null)sources.put(id(details.get("assignmentId")),text(details.get("source")));
        }
        for(var employee:roster){
            if(!export) {
                String card=text(employee.remove("idCard"));
                if(!card.isEmpty())employee.put("maskedIdCard",card.length()>4?"****"+card.substring(card.length()-4):"****");
            }
            LocalDate start=nullableDate(employee.get("startDate"));
            boolean scheduled=start!=null && start.isAfter(com.seal.oa.recruitment.RecruitmentService.today());
            employee.put("personnelStatus",employee.get("endDate")!=null?"已离职":scheduled?"待入职":"在职中");
            employee.put("staffSource",sources.getOrDefault(id(employee.get("id")),"历史关联"));
        }
        return roster;
    }
    public List<Map<String,Object>> exportRoster(long project){d.require(341802,"workforce_export");return roster(project,true);}
    @Transactional
    public Map<String,Object> associate(long project,Map<String,Object> body) {
        var p=project(project,true);
        if(Boolean.TRUE.equals(p.get("recruitmentRequired")))throw new ApiException(409,"招聘项目请从已确认入职记录或已有员工派驻流程办理");
        var notice=operationNotices.beforeStaffAddition();
        var input=new LinkedHashMap<>(body);
        input.put("source","import".equals(body.get("source"))?"import":"manual");
        if(notice.containsKey("staffApproval")){
            var rows=staffRows(input.get("rows"));
            var payload=Map.<String,Object>of("projectId",project,"deptId",text(input.get("deptId")),"rows",rows,
                    "source",input.get("source"),"staffBatch","projectStaff","title","项目增员："+p.get("name")+"（"+rows.size()+"人）");
            return workflows.getObject().execute(Map.of("moduleId",341802,"actionCode","recruit_staff","payload",payload));
        }
        return associateInternal(p,input,false,0,false,notice);
    }
    public void validateStaffBatch(WorkflowActionContext c) {
        if(c.requestId()!=0)return;
        var b=c.payload();
        if(!b.containsKey("_workflowDefinition"))throw new ApiException(409,"项目增员流程配置已变化，请刷新后提交");
        long project=id(b.get("projectId")),dept=departments.requireParent(b.get("deptId"));
        var p=project(project,true);
        var rows=staffRows(b.get("rows"));
        String source="import".equals(b.get("source"))?"import":"manual";
        Object definition=b.get("_workflowDefinition");
        b.clear();b.put("_workflowDefinition",definition);b.put("staffBatch","projectStaff");b.put("projectId",project);
        b.put("deptId",dept);b.put("source",source);b.put("rows",rows);b.put("submitterId",AuthContext.userId());
        b.put("title","项目增员："+p.get("name")+"（"+rows.size()+"人）");
        associateInternal(p,b,false,0,true,Map.of());
        var fields=new ArrayList<Map<String,Object>>();
        fields.add(Map.of("label","项目","value",p.get("name")));
        fields.add(Map.of("label","增员方式","value",("import".equals(source)?"批量导入":"手动录入")+" · "+rows.size()+"人"));
        for(var row:rows){
            var parts=new ArrayList<String>();
            for(String key:List.of("positionName","cityName","personnelTypeName"))
                if(!text(row.get(key)).isEmpty())parts.add(text(row.get(key)));
            parts.add(text(row.get("startDate")).isEmpty()?"审批通过当天入职":text(row.get("startDate")));
            parts.add("手机尾号 "+text(row.get("phone")).substring(7));
            fields.add(Map.of("label",row.get("name"),"value",String.join(" · ",parts)));
        }
        b.put("_workflowDisplay",fields);
    }
    @Transactional public Object approveStaffBatch(WorkflowActionContext c){
        if(c.requestId()<=0 || !"recruit_staff".equals(c.actionCode()))throw new ApiException(409,"请从项目增员流程办理");
        var p=projects.recruitmentWorkflowProject(id(c.payload().get("projectId")),c.requestId());
        mutableProject(p);
        return associateInternal(p,c.payload(),false,c.requestId(),false,Map.of());
    }
    @Transactional public Map<String,Object> associateRecruitment(long project,Map<String,Object> body,long request){
        var p=request>0?projects.recruitmentWorkflowProject(project,request):project(project,true);
        mutableProject(p);
        return associateInternal(p,body,true,request,false,Map.of());
    }
    private Map<String,Object> associateInternal(Map<String,Object> p,Map<String,Object> body,boolean verifiedRecruitment,long request,boolean validateOnly,Map<String,Object> notice) {
        long project=id(p.get("id"));
        businessProjects.require(project,tenant());
        if(Boolean.TRUE.equals(p.get("recruitmentRequired"))!=verifiedRecruitment)throw new ApiException(409,"项目招聘服务配置已变化，请重新核对增员来源");
        d.one("SELECT id FROM oa_delivery_project WHERE id=? FOR UPDATE",project);
        var rows=d.records(body.get("rows"));
        if(rows.size()>500) throw new ApiException(400,"每次最多导入500名项目员工");
        long parent=validateOnly?id(body.get("deptId")):departments.requireParent(body.get("deptId"));
        if(!verifiedRecruitment)checkPending(project,rows,request);
        var seen=new HashSet<String>();int created=0,associated=0,unchanged=0;
        // Validate the whole file before creating any account, including when called inside a larger transaction.
        for(var row:rows) {
            String phone=required(row.get("phone"),"手机号",32);
            required(row.get("name"),"姓名",100);required(row.get("positionName"),"服务岗位",200);nullableDate(row.get("startDate"));
            limited(row.get("cityName"),64);limited(row.get("personnelTypeName"),100);
            staffCard(row);
            LocalDate begin=nullableDate(row.get("contractStart")),end=nullableDate(row.get("contractEnd"));
            limited(row.get("accountName"),100);limited(row.get("bankAccount"),100);limited(row.get("bankName"),200);
            if(begin!=null&&end!=null&&end.isBefore(begin))throw new ApiException(400,"劳动合同截止日不能早于开始日");
            if(!phone.matches("1\\d{10}")||!seen.add(phone)) throw new ApiException(400,"手机号须为11位且不能重复："+phone);
        }
        long dept=0;
        LocalDate effectiveDay=com.seal.oa.recruitment.RecruitmentService.today();
        for(var row:rows) {
            String phone=required(row.get("phone"),"手机号",32),name=required(row.get("name"),"姓名",100),position=required(row.get("positionName"),"服务岗位",200);
            String city=text(row.get("cityName")),card=text(row.get("idCard")),type=text(row.get("personnelTypeName"));
            LocalDate suppliedStart=nullableDate(row.get("startDate"));
            LocalDate start=suppliedStart==null?effectiveDay:suppliedStart;
            var users=d.rows("SELECT u.*,dept.dept_type,h.id_card AS profile_card FROM sys_user u LEFT JOIN sys_dept dept ON dept.dept_id=u.dept_id AND dept.tenant_id=u.tenant_id LEFT JOIN oa_hr_employee h ON h.user_id=u.user_id WHERE (u.phonenumber=? OR u.user_name=?) FOR UPDATE",phone,phone);
            long user;
            boolean fresh=users.isEmpty();
            if(fresh) {
                if(validateOnly)continue;
                String password=limited(body.get("initialPassword"),128);
                if(!password.isEmpty()&&password.length()<8) throw new ApiException(400,"新账号初始密码至少8位，请在导入窗口填写");
                if(dept==0)dept=departments.ensure(project,parent);
                user=members.invite(Map.of("tenantId_",tenant(),"deptId",dept,"nickName",name,"phonenumber",phone,"password",password),AuthContext.username());
                created++;
            } else {
                if(users.size()!=1) throw new ApiException(409,"手机号匹配多个账号，请先在组织架构修正："+phone);
                var u=users.get(0);user=id(u.get("userId"));
                if(id(u.get("tenantId"))!=tenant() || !"outsourced".equals(u.get("deptType")) || !"0".equals(u.get("delFlag")) || !"0".equals(u.get("status"))
                        || user==1 || d.system.isSuperAdminIdentity(user))
                    throw new ApiException(409,"手机号已属于内部员工、停用或其他身份，不能自动转换："+phone);
                if(!name.equals(text(u.get("nickName")))) throw new ApiException(409,"手机号对应姓名不一致，请先核实："+phone);
                if(!card.isEmpty()&&!text(u.get("profileCard")).isEmpty()&&!card.equalsIgnoreCase(text(u.get("profileCard"))))
                    throw new ApiException(409,name+"的身份证号与已有员工档案不一致，请先核实");
                if(!validateOnly)projectRoles.grantIfUnassigned(user);
            }
            String active=project+":"+user;
            var current=d.rows("SELECT * FROM oa_project_employee WHERE active_key=?",active);
            if(!current.isEmpty()) {
                if(validateOnly)throw new ApiException(409,name+"已关联本项目，请先移除重复人员再提交审批");
                if(!position.equals(current.get(0).get("positionName"))||(suppliedStart!=null&&!suppliedStart.equals(date(current.get(0).get("startDate")))))
                    throw new ApiException(409,name+"已有在岗关联；变更岗位请先结束原关联，再建立新记录");
                unchanged++;continue;
            }
            if(validateOnly)continue;
            if(dept==0)dept=departments.ensure(project,parent);
            long assignment=d.insert("""
                    INSERT INTO oa_project_employee(project_id,user_id,position_name,city_name,id_card,personnel_type_name,start_date,active_key,create_by)
                    VALUES(?,?,?,?,?,?,?,?,?)
                    """,project,user,position,city,card,type,start,active,AuthContext.userId());
            if(fresh) {
                LocalDate contractStart=nullableDate(row.get("contractStart")),contractEnd=nullableDate(row.get("contractEnd"));
                if(contractStart!=null && contractEnd!=null && contractEnd.isBefore(contractStart)) throw new ApiException(400,"劳动合同截止日不能早于开始日");
                var location=locations.findCity(city);
                d.jdbc.update("""
                        UPDATE oa_hr_employee SET entry_date=?,contract_start=?,contract_end=?,id_card=?,
                        work_province=COALESCE(?,work_province),work_city=COALESCE(?,work_city),
                        account_name=?,bank_name=?,bank_account=?,revision=revision+1 WHERE user_id=?
                        """,start,contractStart,contractEnd,card,location.map(HrWorkLocations.Workplace::province).orElse(null),location.map(HrWorkLocations.Workplace::city).orElse(null),
                        text(row.get("accountName")).isEmpty()?name:limited(row.get("accountName"),100),limited(row.get("bankName"),200),limited(row.get("bankAccount"),100),user);
                d.insert("INSERT INTO oa_hr_employment_period(user_id,entry_date) VALUES(?,?)",user,start);
            }
            String source=verifiedRecruitment?"招聘或派驻":"import".equals(body.get("source"))?"批量导入":"手动录入";
            d.history("projectEmployee",project,user,"关联项目员工",Map.of("positionName",position,"startDate",start,"customerId",p.get("customerId"),"assignmentId",assignment,"source",source));
            associated++;
        }
        var result=Map.<String,Object>of("createdCount",created,"associatedCount",associated,"unchangedCount",unchanged);
        if(associated>0)operationNotices.completed(notice,project,"workforce","项目人员已录入："+p.get("name"),result);
        return result;
    }
    @Transactional
    public void endAssignment(long project,long assignment,Map<String,Object> body) {
        project(project,true);
        var notice=operationNotices.before("workforce");
        var row=d.one("SELECT * FROM oa_project_employee WHERE id=? AND project_id=? FOR UPDATE",assignment,project);
        d.revision(row,body);
        if(row.get("endDate")!=null) throw new ApiException(409,"该项目关联已结束");
        var end=date(body.get("endDate"));
        if(end.isBefore(date(row.get("startDate")))) throw new ApiException(400,"结束日不能早于开始日");
        // Payroll snapshots remain valid even after a project transfer.
        d.jdbc.update("UPDATE oa_project_employee SET end_date=?,active_key=NULL,revision=revision+1 WHERE id=?",end,assignment);
        d.history("projectEmployee",project,id(row.get("userId")),"结束项目关联（保留劳动关系）",Map.of("endDate",end));
        operationNotices.completed(notice,project,"workforce","项目人员已离场",Map.of("projectId",project,"assignmentId",assignment));
    }
    private Map<String,Object> rawForm(long project,long form,boolean lock) {
        return d.one("SELECT f.* FROM oa_project_service_form f JOIN oa_delivery_project p ON p.id=f.project_id WHERE f.id=? AND f.project_id=? AND p.tenant_id=?"+(lock?" FOR UPDATE":""),form,project,tenant());
    }
    private Map<String,Object> formConfig(Map<String,Object> form){return d.object(d.object(form.get("detailsJson")).getOrDefault("serviceConfig",Map.of()));}
    private Map<String,Object> signed(long project) {
        var p=d.one("SELECT c.effective_version,c.start_date,c.end_date,v.snapshot_json FROM oa_delivery_project p JOIN oa_crm_contract c ON c.id=p.contract_id JOIN oa_crm_contract_version v ON v.contract_id=c.id AND v.version_no=c.effective_version WHERE p.id=? AND p.tenant_id=?",project,tenant());
        var snapshot=d.object(p.get("snapshotJson"));
        snapshot.put("version",p.get("effectiveVersion"));
        snapshot.putIfAbsent("startDate",p.get("startDate"));snapshot.putIfAbsent("endDate",p.get("endDate"));
        snapshot.put("serviceConfig",ContractServiceFeeRule.settlementConfig(snapshot.get("serviceFeeRule"),d.object(snapshot.getOrDefault("serviceConfig",Map.of()))));
        return projectConfiguration.snapshot(project,snapshot);
    }
    private void requireLegacyForms(long project){
        var p=projects.workforceProject(project);
        if(!projects.canSpaceView(p,"view_payroll")&&!d.allowed(341802,"workforce")&&!d.allowed(341802,"service_followup")&&!d.allowed(341802,"service_void")&&!d.allowed(PAYROLL,"generate"))throw new ApiException(403,"没有历史服务表单明细查看权限");
    }
    public Map<String,Object> forms(long project) {
        requireLegacyForms(project);
        var p=project(project,false);
        var list=d.rows("SELECT f.*,u.nick_name AS handler_name,h.status AS payroll_status,h.published,s.status AS statement_status FROM oa_project_service_form f LEFT JOIN sys_user u ON u.user_id=f.handler_user_id LEFT JOIN oa_hr_payroll h ON h.id=f.payroll_id LEFT JOIN oa_crm_contract_monthly_settlement s ON s.id=f.statement_id WHERE f.project_id=? ORDER BY f.create_time DESC,f.id DESC",project);
        for(var f:list) {
            if("approving".equals(f.get("status")))f.putAll(lifecycle.withdrawalInfo(f.get("workflowRequestId")));
            if(Set.of("active","completed").contains(text(f.get("status")))&&optionalId(f.get("payrollId"))==0) {
                var check=formEmployees.preview(project,text(f.get("serviceMonth")),formEmployees.formRows(f),formConfig(f));
                f.put("employeeAssociationReady",Boolean.TRUE.equals(check.get("ready"))&&((List<?>)check.get("rows")).stream().allMatch(r->"linked".equals(d.object(r).get("status"))));
            }
            f.put("details",d.object(f.remove("detailsJson")));
        }
        var contract=signed(project);
        return Map.of("rows",list,"contract",contract,"projectName",p.get("name"));
    }
    private void editable(Map<String,Object> f) {
        d.expect(f,"draft","rejected");
        if(optionalId(f.get("payrollId"))>0 || optionalId(f.get("statementId"))>0) throw new ApiException(409,"该服务表单已生成工资或客户账单，不能覆盖原始资料");
    }
    @Transactional
    public Map<String,Object> saveForm(long project,long form,Map<String,Object> body) {
        var p=project(project,false);d.require(341802,"service_followup");mutableProject(p);
        if(form==0)businessProjects.require(project,tenant());
        if(Boolean.TRUE.equals(p.get("recruitmentRequired"))) throw new ApiException(409,"需要招聘的项目请先按职位推进招聘流程");
        d.one("SELECT id FROM oa_delivery_project WHERE id=? FOR UPDATE",project);
        var old=form>0?rawForm(project,form,true):Map.<String,Object>of();
        if(form>0) {d.revision(old,body);editable(old);}
        var contract=signed(project);String month=period(body.get("serviceMonth"));
        if(form>0) {
            var frozen=d.object(old.get("detailsJson"));
            for(String field:List.of("serviceConfig","serviceFeeRule","projectServiceVersion"))if(frozen.containsKey(field))contract.put(field,frozen.get(field));
            if(old.get("settlementTemplate")!=null)contract.put("settlementTemplate",old.get("settlementTemplate"));
        }
        if(form>0&&!month.equals(old.get("serviceMonth"))) throw new ApiException(400,"原表单月份不能修改");
        var first=YearMonth.parse(month).atDay(1);
        if(first.isBefore(date(contract.get("startDate")).withDayOfMonth(1))||first.isAfter(date(contract.get("endDate")).withDayOfMonth(1))) throw new ApiException(400,"服务月份超出合同期限");
        String template=text(contract.getOrDefault("settlementTemplate","payroll_service_fee_percentage"));
        var details=d.object(body.get("details"));var config=d.object(contract.getOrDefault("serviceConfig",Map.of()));
        config=ContractServiceFeeRule.settlementConfig(contract.get("serviceFeeRule"),config);
        if(!config.containsKey("pricingMode")&&details.containsKey("pricingMode"))config.put("pricingMode",text(details.get("pricingMode")));
        if(!Set.of("separate","bundled").contains(text(config.getOrDefault("pricingMode","separate"))))throw new ApiException(400,"请选择有效的计价口径");
        boolean detailed=EmployeeCostCalculator.detailed(details);
        // Whitelist persisted values. Submitters cannot set approvers, status, handler, payroll or statement ids.
        var clean=new LinkedHashMap<String,Object>();
        boolean companyTax=Boolean.TRUE.equals(config.get("payrollService"))&&Boolean.TRUE.equals(details.get("companyBearsIncomeTax"));clean.put("companyBearsIncomeTax",companyTax);
        if("2".equals(String.valueOf(details.get("billQuoteVersion"))))clean.put("billQuoteVersion",2);
        if("2".equals(String.valueOf(clean.get("billQuoteVersion")))&&"separate".equals(details.get("payrollBillingMode")))clean.put("payrollBillingMode","separate");
        if(detailed)clean.put("employeeCostVersion",2);
        clean.put("pricingMode",config.getOrDefault("pricingMode","separate"));
        var lines=new ArrayList<Map<String,Object>>();
        for(var row:d.records(details.get("lines"))) {
            var line=new LinkedHashMap<String,Object>();
            for(String field:List.of("lineId","name","unit","quantity","unitPrice","otherFees","serviceFeeTotal","baseAmount","payableAmount","passThroughAmount","payrollAmount","socialInsuranceAmount","housingFundAmount","commercialInsuranceAmount","amount","fixedFeeAmount"))
                if(row.containsKey(field)) line.put(field,row.get(field));
            line.put("remark",limited(row.get("remark"),1000));
            for(var field:Map.of("payrollAmount","payrollService","socialInsuranceAmount","socialInsuranceService","housingFundAmount","housingFundService","commercialInsuranceAmount","commercialInsuranceService").entrySet())if(!Boolean.TRUE.equals(config.get(field.getValue())))line.put(field.getKey(),0);
            lines.add(line);
        }
        clean.put("lines",lines);
        if(EmployeeCostCalculator.hasServices(config)&&details.get("payrollRows") instanceof List<?> wages && !wages.isEmpty()) {
            if(!detailed&&!Boolean.TRUE.equals(config.get("payrollService"))) throw new ApiException(400,"合同未包含代发工资，不能填写员工工资明细");
            var wageRows=new ArrayList<Map<String,Object>>();BigDecimal net=BigDecimal.ZERO;
            for(var wage:d.records(wages)) {
                wage.put("companyBearsIncomeTax",companyTax);
                String phone=required(wage.get("phone"),"工资明细手机号",32);
                if(!phone.matches("1\\d{10}")) throw new ApiException(400,"工资明细手机号格式错误");
                var evaluated=detailed?EmployeeCostCalculator.employee("2".equals(String.valueOf(clean.get("billQuoteVersion")))?EmployeeCostCalculator.projectInput(wage):wage,config):wage;
                BigDecimal amount=currency(evaluated.get("payrollAmount"),"员工实发工资");
                if(amount.signum()<0) throw new ApiException(400,"员工实发工资不能为负数");
                var entry=new LinkedHashMap<String,Object>();
                entry.put("phone",phone);entry.put("name",required(wage.get("name"),"工资明细姓名",100));entry.put("payrollAmount",amount);
                entry.put("companyBearsIncomeTax",companyTax);
                if(!detailed)entry.put("incomeTax",Boolean.TRUE.equals(config.get("payrollService"))?EmployeeCostCalculator.amount(wage.get("incomeTax"),"个人所得税"):BigDecimal.ZERO);
                for(String field:ProjectFormEmployeeService.PROFILE_FIELDS)if(Boolean.TRUE.equals(config.get("payrollService"))||!Set.of("accountName","bankName","bankAccount").contains(field))entry.put(field,limited(wage.get(field),200));
                if(detailed) {
                    for(String field:EmployeeCostCalculator.FIELDS)entry.put(field,evaluated.get(field));
                    entry.put("billingLineId",limited(wage.get("billingLineId"),64));
                    entry.put("allocationConfirmed",!"2".equals(String.valueOf(clean.get("billQuoteVersion")))&&Boolean.TRUE.equals(wage.get("allocationConfirmed")));
                }
                wageRows.add(entry);
                net=net.add(amount);
            }
            BigDecimal billingPayroll=lines.stream().map(r->optionalMoney(r.get("payrollAmount"))).reduce(BigDecimal.ZERO,BigDecimal::add);
            if(!detailed&&!"2".equals(String.valueOf(clean.get("billQuoteVersion")))&&net.compareTo(billingPayroll)!=0) throw new ApiException(400,"员工实发合计须与本期费用明细中的代发工资合计一致");
            clean.put("payrollRows",wageRows);
        }
        clean.put("additionalAmount",0);
        for(var field:Map.of("socialInsurance","socialInsuranceService","housingFund","housingFundService","commercialInsurance","commercialInsuranceService").entrySet())if(Boolean.TRUE.equals(config.get(field.getValue())))clean.put(field.getKey(),limited(details.get(field.getKey()),4000));
        clean.put("remark",limited(details.get("remark"),4000));
        // Freeze signed rules for invoice/payroll traceability; no auto-recalculation of historic amounts.
        clean.put("serviceConfig",config);clean.put("serviceFeeRule",contract.get("serviceFeeRule"));clean.put("contractVersion",contract.get("version"));clean.put("projectServiceVersion",contract.getOrDefault("projectServiceVersion",0));
        clean=new LinkedHashMap<>(EmployeeCostCalculator.normalize(clean,config));
        MonthlySettlementCalculator.calculateBill(template,clean,config);
        // Keep bill inputs; finance and HR derive their own cost and payroll results later.
        if(clean.get("payrollRows") instanceof List<?> rows)for(Object row:rows)((Map<?,?>)row).remove("laborCost");
        for(Object row:(List<?>)clean.get("lines")){var line=(Map<?,?>)row;line.remove("laborCost");line.remove("employeeTaxAmount");line.remove("employeePersonalContribution");}
        if(form==0) {
            if(d.jdbc.queryForObject("SELECT COUNT(*) FROM oa_project_service_form WHERE project_id=? AND service_month=? AND status<>'void'",Long.class,project,month)>0) throw new ApiException(409,"该项目本月已有当前服务表单，请修改草稿或先处理原单");
            int version=d.jdbc.queryForObject("SELECT COALESCE(MAX(document_version),0)+1 FROM oa_project_service_form WHERE project_id=? AND service_month=?",Integer.class,project,month);
            Long previous=d.jdbc.queryForObject("SELECT MAX(id) FROM oa_project_service_form WHERE project_id=? AND service_month=? AND status='void'",Long.class,project,month);
            form=d.insert("INSERT INTO oa_project_service_form(project_id,service_month,settlement_template,contract_version,details_json,create_by,document_version,previous_id) VALUES(?,?,?,?,?,?,?,?)",project,month,template,contract.get("version"),d.json(clean),AuthContext.userId(),version,previous);
        } else d.jdbc.update("UPDATE oa_project_service_form SET settlement_template=?,contract_version=?,details_json=?,status='draft',handler_user_id=NULL,revision=revision+1 WHERE id=?",template,contract.get("version"),d.json(clean),form);
        d.history("serviceForm",form,null,"保存服务表单",Map.of("projectId",project,"serviceMonth",month));
        return Map.of("id",form,"employeeCheck",formEmployees.preview(project,month,formEmployees.wages(clean),config));
    }
    public Map<String,Object> previewEmployees(long project,Map<String,Object> body) {
        project(project,false);d.require(341802,"service_followup");
        Object value=body.get("rows");
        var rows=value instanceof List<?> list && list.isEmpty()?List.<Map<String,Object>>of():d.records(value);
        var config=optionalId(body.get("formId"))>0?formConfig(rawForm(project,id(body.get("formId")),false)):d.object(signed(project).get("serviceConfig"));
        return formEmployees.preview(project,period(body.get("serviceMonth")),rows,config);
    }
    public Map<String,Object> formEmployeeInfo(long project,long form) {
        requireLegacyForms(project);
        project(project,false);
        var f=rawForm(project,form,false);var rows=formEmployees.formRows(f);
        return Map.of("rows",rows,"check",formEmployees.preview(project,text(f.get("serviceMonth")),rows,formConfig(f)));
    }
    @Transactional
    public Map<String,Object> completeEmployees(long project,long form,Map<String,Object> body) {
        projects.workforceProject(project);
        if(!d.allowed(341802,"service_followup")&&!d.allowed(PAYROLL,"generate")) throw new ApiException(403,"没有补齐项目员工资料权限");
        var f=rawForm(project,form,true);d.revision(f,body);d.expect(f,"active","completed");
        if(optionalId(f.get("payrollId"))>0) throw new ApiException(409,"已生成工资，员工资料请在人事档案维护，历史工资快照不变");
        var source=formEmployees.formRows(f);var supplied=d.records(body.get("rows"));
        if(source.size()!=supplied.size()) throw new ApiException(400,"只能补齐原表单员工资料，不能增删员工或修改工资");
        var byPhone=new HashMap<String,Map<String,Object>>();
        for(var row:supplied) if(byPhone.put(text(row.get("phone")),row)!=null) throw new ApiException(400,"员工手机号不能重复");
        var completed=new ArrayList<Map<String,Object>>();
        for(var row:source) {
            var input=byPhone.get(text(row.get("phone")));
            if(input==null||!text(input.get("name")).equals(text(row.get("name")))) throw new ApiException(400,"不能修改原表单员工姓名或手机号");
            if(input.containsKey("payrollAmount")&&currency(input.get("payrollAmount"),"实发工资").compareTo(currency(row.get("payrollAmount"),"实发工资"))!=0) throw new ApiException(400,"补齐员工资料不能修改核定实发工资");
            var copy=new LinkedHashMap<String,Object>(row);
            for(String field:ProjectFormEmployeeService.PROFILE_FIELDS) {
                String value=limited(input.get(field),200),old=text(row.get(field));
                if(!old.isEmpty()&&!value.isEmpty()&&!old.equals(value)) throw new ApiException(409,"仅可补齐缺少的员工资料，不能覆盖原表单已有信息");
                if(old.isEmpty()) copy.put(field,value);
            }
            completed.add(copy);
        }
        var result=formEmployees.apply(project,text(f.get("serviceMonth")),completed,id(f.get("createBy")),formConfig(f));
        for(var row:completed) {
            var profile=new LinkedHashMap<String,Object>();for(String field:ProjectFormEmployeeService.PROFILE_FIELDS) profile.put(field,text(row.get(field)));
            d.jdbc.update("DELETE FROM oa_project_form_employee WHERE form_id=? AND phone=?",form,row.get("phone"));
            d.insert("INSERT INTO oa_project_form_employee(form_id,phone,profile_json,create_by) VALUES(?,?,?,?)",form,row.get("phone"),d.json(profile),AuthContext.userId());
        }
        d.jdbc.update("UPDATE oa_project_service_form SET revision=revision+1 WHERE id=?",form);
        d.history("serviceForm",form,null,"补齐员工资料并关联（保留原审批与金额）",result);
        return result;
    }
    /** Called by the existing service_followup action, preserving the user's published approval design. */
    public void validateWorkflow(WorkflowActionContext c) {
        long project=id(c.payload().get("projectId")),form=id(c.payload().get("formId"));
        var p=projects.workforceProject(project);mutableProject(p);
        if(Boolean.TRUE.equals(p.get("recruitmentRequired"))) throw new ApiException(409,"招聘项目不使用服务表单审批");
        var f=rawForm(project,form,true);
        if(c.requestId()==0) {
            c.payload().remove("handlerUserId");
            d.revision(f,Map.of("revision",c.payload().get("formRevision")));editable(f);
            if(id(p.get("managerUserId"))!=AuthContext.userId()&&!d.scope.resolve(AuthContext.userId()).all()) throw new ApiException(403,"由项目负责人提交服务表单");
            c.payload().put("submitterId",AuthContext.userId());
        } else if(!"approving".equals(f.get("status"))||optionalId(f.get("workflowRequestId"))!=c.requestId()) throw new ApiException(409,"服务表单审批版本已变化");
        var details=d.object(f.get("detailsJson"));
        formEmployees.validate(project,text(f.get("serviceMonth")),formEmployees.formRows(f),formConfig(f));
        c.payload().put("deliveryProjectFollowup",true);
        c.payload().put("_workflowDisplay",List.of(Map.of("label","项目","value",p.get("name")),Map.of("label","服务月份","value",f.get("serviceMonth")),Map.of("label","服务资料","value",details)));
    }
    public void formSubmitted(WorkflowActionContext c) {
        d.closeTodos("project-form-return-"+c.payload().get("formId"));
        d.jdbc.update("UPDATE oa_project_service_form SET status='approving',workflow_request_id=? WHERE id=?",c.requestId(),c.payload().get("formId"));
    }
    public void formRejected(WorkflowActionContext c) {
        d.jdbc.update("UPDATE oa_project_service_form SET status='rejected',revision=revision+1 WHERE id=? AND workflow_request_id=? AND status='approving'",c.payload().get("formId"),c.requestId());
    }
    public Object formApproved(WorkflowActionContext c) {
        validateWorkflow(c);
        d.closeTodos("project-form-return-"+c.payload().get("formId"));
        long handler=optionalId(c.payload().get("handlerUserId")),project=id(c.payload().get("projectId"));
        if(handler>0) d.one("SELECT u.user_id FROM sys_user u WHERE u.user_id=? AND u.tenant_id=? AND u.status='0' AND u.del_flag='0' AND "+MemberIdentity.internalCondition("u"),handler,tenant());
        var f=rawForm(project,id(c.payload().get("formId")),true);
        long submitter=optionalId(c.payload().get("submitterId"));
        formEmployees.apply(project,text(f.get("serviceMonth")),formEmployees.formRows(f),submitter>0?submitter:id(f.get("createBy")),formConfig(f));
        d.jdbc.update("UPDATE oa_project_service_form SET status='active',handler_user_id=?,revision=revision+1 WHERE id=?",handler>0?handler:null,c.payload().get("formId"));
        d.jdbc.update("UPDATE oa_delivery_project SET status='active',revision=revision+1,update_time=CURRENT_TIMESTAMP WHERE id=? AND status='unassigned'",project);
        if(handler>0) d.todo(handler,"项目服务表单待办理："+projects.workforceProject(project).get("name"),"deliveryProjectFollowup",project,"project-form-"+c.payload().get("formId"));
        d.history("serviceForm",id(c.payload().get("formId")),null,"服务表单已生效",Map.of("handlerUserId",handler,"requestId",c.requestId()));
        return Map.of("projectId",project,"formId",c.payload().get("formId"));
    }
    @Transactional
    public void completeForm(long project,long form,Map<String,Object> body) {
        d.require(341802,"service_followup");
        var p=project(project,false);var f=rawForm(project,form,true);
        d.revision(f,body);d.expect(f,"active");
        if(optionalId(f.get("handlerUserId"))!=AuthContext.userId() && optionalId(p.get("managerUserId"))!=AuthContext.userId() && !d.scope.resolve(AuthContext.userId()).all())
            throw new ApiException(403,"仅办事负责人或项目负责人可确认办理完成");
        d.jdbc.update("UPDATE oa_project_service_form SET status='completed',revision=revision+1 WHERE id=?",form);
        d.closeTodos("project-form-"+form);
        d.history("serviceForm",form,null,"服务办理完成",Map.of("projectId",project));
    }
    @Transactional
    public void voidForm(long project,long form,Map<String,Object> body) {
        project(project,false);rawForm(project,form,false);lifecycle.execute("service-form",form,body);
    }
    @Transactional
    public Map<String,Object> generatePayroll(long project,long form,Map<String,Object> body) {
        d.require(PAYROLL,"generate");
        projects.workforceProject(project);
        var f=rawForm(project,form,true);d.expect(f,"active","completed");
        if(optionalId(f.get("payrollId"))>0) return Map.of("payrollId",f.get("payrollId"),"existing",true);
        d.revision(f,body);
        var p=projects.workforceProject(project);var details=projectCosts.payrollInput(f,d.object(f.get("detailsJson")));var config=d.object(details.get("serviceConfig"));
        boolean detailed=EmployeeCostCalculator.detailed(details);
        d.one("SELECT tenant_id FROM sys_tenant WHERE tenant_id=? FOR UPDATE",tenant());
        if(!Boolean.TRUE.equals(config.get("payrollService"))) throw new ApiException(409,"合同未包含代发工资，无需生成项目工资");
        String month=text(f.get("serviceMonth"));var first=YearMonth.parse(month).atDay(1);var last=YearMonth.parse(month).atEndOfMonth();
        // Phone is the unique person key. Names or client-supplied user ids cannot redirect a wage payment.
        var amounts=new LinkedHashMap<Long,BigDecimal>();var snapshots=new LinkedHashMap<Long,Map<String,Object>>();
        var payrollSource=new LinkedHashMap<>(f);payrollSource.put("detailsJson",d.json(details));
        for(var row:formEmployees.formRows(payrollSource)) {
            BigDecimal amount=currency(row.getOrDefault("payrollAmount",0),"员工实发工资");
            BigDecimal legacyTax=detailed?BigDecimal.ZERO:EmployeeCostCalculator.amount(row.get("incomeTax"),"个人所得税");
            if(amount.signum()==0&&!detailed&&legacyTax.signum()==0) continue;
            if(amount.signum()<0) throw new ApiException(400,"项目工资不能为负数");
            String phone=required(row.get("phone"),"工资明细手机号",32);
            var employees=d.rows("""
                    SELECT DISTINCT u.user_id,u.nick_name,u.dept_id,u.phonenumber,e.employee_no,e.account_name,e.bank_name,e.bank_account,dept.dept_name
                    FROM sys_user u JOIN oa_hr_employee e ON e.user_id=u.user_id JOIN sys_dept dept ON dept.dept_id=u.dept_id
                    JOIN oa_project_employee a ON a.user_id=u.user_id WHERE a.project_id=? AND u.tenant_id=? AND u.phonenumber=?
                    AND dept.dept_type='outsourced' AND a.start_date<=? AND (a.end_date IS NULL OR a.end_date>=?)
                    """,project,tenant(),phone,last,first);
            if(employees.size()!=1) throw new ApiException(409,"员工资料尚未关联，请在该服务表单点击“补齐员工资料并关联”："+phone);
            var e=employees.get(0);long user=id(e.get("userId"));d.employee(user);
            Map<String,Object> wage=row;
            boolean itemDetailed=detailed||legacyTax.signum()>0||Boolean.TRUE.equals(details.get("companyBearsIncomeTax"));
            if(!detailed&&itemDetailed){wage=new LinkedHashMap<>(row);for(String field:EmployeeCostCalculator.FIELDS)wage.put(field,0);boolean companyTax=Boolean.TRUE.equals(details.get("companyBearsIncomeTax"));wage.put("companyBearsIncomeTax",companyTax);wage.put("grossPay",amount.add(companyTax?BigDecimal.ZERO:legacyTax));wage.put("incomeTax",legacyTax);wage=EmployeeCostCalculator.employee(wage);}
            if(itemDetailed)projectCosts.checkAllocation(user,month,0,wage);
            if(!text(e.get("nickName")).equals(text(row.get("name")))) throw new ApiException(409,"工资明细姓名与手机号不匹配："+phone);
            if(!text(row.get("bankAccount")).isBlank()&&!text(row.get("bankAccount")).equals(text(e.get("bankAccount")))) throw new ApiException(409,"结算资料银行卡与员工档案不一致，请先核实："+phone);
            e.put("netOnly",!itemDetailed);e.put("projectId",project);e.put("projectName",p.get("name"));e.put("customerName",p.get("customerName"));e.put("serviceFormId",form);
            if(itemDetailed){e.put("employeeCostVersion",2);e.put("projectWage",EmployeeCostCalculator.employee(wage));}
            if(details.containsKey("financialStatementId")){e.put("financialStatementId",details.get("financialStatementId"));e.put("financialStatementRevision",details.get("financialStatementRevision"));}
            e.put("positionNames",d.rows("SELECT DISTINCT position_name FROM oa_project_employee WHERE project_id=? AND user_id=? AND start_date<=? AND (end_date IS NULL OR end_date>=?)",project,user,last,first));
            amounts.merge(user,amount,BigDecimal::add);snapshots.put(user,e);
        }
        if(amounts.isEmpty()) throw new ApiException(400,"没有可生成的员工实发工资；岗位汇总工时不等于个人工资，请按人填写工资明细");
        boolean detailedBatch=detailed||Boolean.TRUE.equals(details.get("companyBearsIncomeTax"));
        long batch=d.insert("INSERT INTO oa_hr_payroll(period,batch_type,rules_json,create_by,reason) VALUES(?,'project',?,?,?)",month,d.json(Map.of("projectId",project,"projectName",p.get("name"),"customerName",p.get("customerName"),"serviceFormId",form,"netOnly",!detailedBatch,"employeeCostVersion",detailedBatch?2:1,"companyBearsIncomeTax",Boolean.TRUE.equals(details.get("companyBearsIncomeTax")))),AuthContext.userId(),"来自服务表单 #"+form+(detailedBatch?"，按约定工资及承担方式核算，待人事核对":"，保留历史核定实发，不重复扣款"));
        for(var entry:amounts.entrySet()) {
            var snapshot=snapshots.get(entry.getKey());snapshot.put("importedNetAmount",money(entry.getValue()));
            if(snapshot.containsKey("projectWage")){
                var wage=d.object(snapshot.get("projectWage"));
                d.insert("INSERT INTO oa_hr_payroll_item(payroll_id,user_id,snapshot_json,base_amount,allowance,tax_entered,gross_amount,net_amount,adjustment,tax,contribution,deduction) VALUES(?,?,?,?,0,1,?,?,?,?,?,?)",batch,entry.getKey(),d.json(snapshot),wage.get("grossPay"),wage.get("grossAmount"),wage.get("payrollAmount"),wage.get("wageAdjustment"),wage.get("incomeTax"),EmployeeCostCalculator.n(wage,"employeeSocial").add(EmployeeCostCalculator.n(wage,"employeeFund")),wage.get("otherDeduction"));
            }else d.insert("INSERT INTO oa_hr_payroll_item(payroll_id,user_id,snapshot_json,base_amount,allowance,tax_entered,gross_amount,net_amount,adjustment) VALUES(?,?,?,0,0,1,?,?,?)",batch,entry.getKey(),d.json(snapshot),money(entry.getValue()),money(entry.getValue()),money(entry.getValue()));
        }
        d.jdbc.update("UPDATE oa_project_service_form SET payroll_id=?,revision=revision+1 WHERE id=?",batch,form);
        d.history("payroll",batch,null,"按项目服务表单生成工资",Map.of("serviceFormId",form,"projectId",project,"netOnly",true));
        return Map.of("payrollId",batch,"employeeCount",amounts.size(),"existing",false);
    }
    /** Finance keeps its own module and row-scope checks; this method never accepts a caller's project id. */
    public Map<String,Object> financeSource(long form) {
        if(!d.allowed(341400,"add")&&!d.allowed(341400,"edit")) throw new ApiException(403,"没有客户账单登记权限");
        var f=d.one("SELECT f.*,p.customer_id,p.contract_id,p.name AS project_name,p.manager_user_id,u.dept_id FROM oa_project_service_form f JOIN oa_delivery_project p ON p.id=f.project_id LEFT JOIN sys_user u ON u.user_id=p.manager_user_id WHERE f.id=? AND p.tenant_id=?",form,tenant());
        if(!d.scope.canAccess(AuthContext.userId(),f.get("deptId"),f.get("managerUserId"))) throw new ApiException(403,"服务表单超出财务数据范围");
        d.expect(f,"active","completed");var original=d.object(f.remove("detailsJson"));f.put("details",original);f.put("reviewDetails",projectCosts.seedReview(form,original));f.putAll(projectCosts.reviewInfo(form));return f;
    }
    public List<Map<String,Object>> payrollSources() {
        d.require(PAYROLL,"generate");
        var out=new ArrayList<Map<String,Object>>();
        for(var f:sourceRows()) {
            if(!d.scope.canAccess(AuthContext.userId(),f.get("deptId"),f.get("managerUserId"))) continue;
            var details=d.object(f.get("detailsJson"));
            if(optionalId(f.get("payrollId"))>0 || !Boolean.TRUE.equals(d.object(details.get("serviceConfig")).get("payrollService"))) continue;
            var source=new LinkedHashMap<String,Object>();
            for(String field:List.of("id","projectId","projectName","customerName","serviceMonth","revision","createTime")) source.put(field,f.get(field));
            source.put("netAmount",d.records(details.getOrDefault("payrollRows",details.get("lines"))).stream().map(r->optionalMoney(r.get("payrollAmount"))).reduce(BigDecimal.ZERO,BigDecimal::add));
            out.add(source);
        }
        return out;
    }
    public List<Map<String,Object>> financeSources() {
        if(!d.allowed(341400,"add")&&!d.allowed(341400,"edit")) throw new ApiException(403,"没有客户账单登记权限");
        var out=new ArrayList<Map<String,Object>>();
        for(var f:sourceRows()) {
            if(!"monthly".equals(f.get("billingMode")) || optionalId(f.get("statementId"))>0 || !d.scope.canAccess(AuthContext.userId(),f.get("deptId"),f.get("managerUserId"))) continue;
            var source=new LinkedHashMap<String,Object>();
            for(String field:List.of("id","projectId","projectName","customerName","serviceMonth","createTime")) source.put(field,f.get(field));
            out.add(source);
        }
        return out;
    }
    private List<Map<String,Object>> sourceRows() {
        return d.rows("SELECT f.*,p.name AS project_name,m.name AS customer_name,c.billing_mode,p.manager_user_id,u.dept_id FROM oa_project_service_form f JOIN oa_delivery_project p ON p.id=f.project_id JOIN oa_merchant m ON m.id=p.customer_id JOIN oa_crm_contract c ON c.id=p.contract_id LEFT JOIN sys_user u ON u.user_id=p.manager_user_id WHERE p.tenant_id=? AND f.status IN ('active','completed') ORDER BY f.create_time DESC,f.id DESC",tenant());
    }
}
