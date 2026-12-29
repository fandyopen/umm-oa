package com.seal.oa.delivery;

import com.seal.oa.auth.AuthContext;
import com.seal.oa.common.ApiException;
import com.seal.oa.hr.ProjectWorkforceService;
import com.seal.oa.recruitment.RecruitmentService;
import com.seal.oa.system.MemberIdentity;
import com.seal.oa.workflow.*;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import java.time.LocalDate;
import java.util.*;
import static com.seal.oa.recruitment.RecruitmentService.*;

@Service
public class ProjectRecruitmentService {
    private final RecruitmentService db;
    private final DeliveryProjectService projects;
    private final ProjectServiceConfiguration settings;
    private final ObjectProvider<ProjectWorkforceService> workforce;
    public ProjectRecruitmentService(RecruitmentService db,DeliveryProjectService projects,ProjectServiceConfiguration settings,ObjectProvider<ProjectWorkforceService> workforce){this.db=db;this.projects=projects;this.settings=settings;this.workforce=workforce;}
    private long tenant(){return db.system().requireCurrentUser().tenantId();}
    private Map<String,Object> project(long id){return projects.spaceProject(id);}
    public List<Map<String,Object>> progress(long project){
        projects.requireSpaceView(project(project),"view_pipeline");
        return db.rows("SELECT a.id,t.name AS talent_name,j.title AS job_title,a.stage,a.guarantee_status,a.guarantee_end,u.nick_name AS consultant_name,a.submitted_date,a.actual_entry_date FROM oa_delivery_project_job pj JOIN oa_recruit_job j ON j.id=pj.job_id JOIN oa_recruit_application a ON a.job_id=j.id AND a.tenant_id=j.tenant_id JOIN oa_recruit_talent t ON t.id=a.talent_id AND t.tenant_id=a.tenant_id LEFT JOIN sys_user u ON u.user_id=a.consultant_id AND u.tenant_id=a.tenant_id WHERE pj.project_id=? AND a.tenant_id=? ORDER BY a.create_time DESC,a.id DESC",project,tenant());
    }
    private String employer(Map<String,Object> p){return text(db.object(p.get("serviceConfig")).getOrDefault("employmentEmployer","client"));}
    /** Called only after the existing recruitment entry validation and evidence checks succeed. */
    @Transactional public void confirmedEntry(long application){
        var a=db.one("SELECT a.*,t.name AS staff_name,t.phone AS mobile FROM oa_recruit_application a JOIN oa_recruit_talent t ON t.id=a.talent_id WHERE a.id=?",application);
        if(a.get("actualEntryDate")==null||!Set.of("entered","guarantee","completed","exited").contains(text(a.get("stage"))))return;
        for(var link:db.rows("SELECT p.id,p.contract_id FROM oa_delivery_project_job pj JOIN oa_delivery_project p ON p.id=pj.project_id WHERE pj.job_id=? AND p.tenant_id=?",a.get("jobId"),a.get("tenantId"))){
            var prior=db.rows("SELECT entry_date,project_employee_id FROM oa_project_recruit_entry WHERE project_id=? AND application_id=?",link.get("id"),application);
            if(!prior.isEmpty()&&num(prior.get(0).get("projectEmployeeId"))>0&&!text(prior.get(0).get("entryDate")).substring(0,10).equals(text(a.get("actualEntryDate")).substring(0,10)))throw new ApiException(409,"该入职已关联员工档案，请先核对项目派驻记录及工资后办理日期更正");
            var snapshot=settings.snapshot(num(link.get("id")),Map.of());var config=db.object(snapshot.get("serviceConfig"));
            String employment=text(config.getOrDefault("employmentEmployer","client"));
            db.jdbc().update("INSERT INTO oa_project_recruit_entry(project_id,application_id,job_id,staff_name,mobile,entry_date,employment_employer) SELECT ?,?,?,?,?,?,? WHERE NOT EXISTS(SELECT 1 FROM oa_project_recruit_entry WHERE project_id=? AND application_id=?)",link.get("id"),application,a.get("jobId"),a.get("staffName"),text(a.get("mobile")),a.get("actualEntryDate"),employment,link.get("id"),application);
            db.jdbc().update("UPDATE oa_project_recruit_entry SET entry_date=? WHERE project_id=? AND application_id=? AND project_employee_id IS NULL",a.get("actualEntryDate"),link.get("id"),application);
        }
    }
    public void confirmedDeparture(long application,Object date){
        var a=db.one("SELECT stage FROM oa_recruit_application WHERE id=?",application);if(!"exited".equals(a.get("stage")))return;
        LocalDate end=date(date,"离场日期");
        for(var row:db.rows("SELECT e.project_id,e.project_employee_id FROM oa_project_recruit_entry e JOIN oa_project_employee p ON p.id=e.project_employee_id WHERE e.application_id=? AND p.end_date IS NULL FOR UPDATE",application)){
            db.jdbc().update("UPDATE oa_project_employee SET end_date=?,active_key=NULL,revision=revision+1 WHERE id=?",end,row.get("projectEmployeeId"));
            db.jdbc().update("INSERT INTO oa_delivery_project_event(project_id,event_type,content,operator_id) VALUES(?,'recruit_exit','招聘流程已确认离场，结束本项目关联并保留员工账号和劳动关系',?)",row.get("projectId"),AuthContext.userId());
        }
    }
    public Map<String,Object> roster(long project){
        var p=project(project);
        projects.requireSpaceView(p,"view_workforce");
        if(!Boolean.TRUE.equals(p.get("recruitmentRequired")))throw new ApiException(409,"该项目按服务人员台账管理");
        var rows=db.rows("""
                SELECT e.*,COALESCE(j.title,pe.position_name) AS job_title,pe.revision AS employee_revision,a.stage,a.guarantee_status,a.guarantee_end,u.user_id,u.nick_name AS employee_name,
                       h.employee_no,COALESCE(pe.end_date, CASE WHEN a.stage='exited' THEN
                           (SELECT MAX(g.event_date) FROM oa_recruit_guarantee_handling g
                            WHERE g.application_id=a.id AND g.operation IN ('exit','refund','replacement')) END) AS end_date,
                       w.status AS onboarding_status
                FROM oa_project_recruit_entry e LEFT JOIN oa_recruit_job j ON j.id=e.job_id
                LEFT JOIN oa_recruit_application a ON a.id=e.application_id
                LEFT JOIN oa_project_employee pe ON pe.id=e.project_employee_id
                LEFT JOIN sys_user u ON u.user_id=pe.user_id
                LEFT JOIN oa_hr_employee h ON h.user_id=u.user_id
                LEFT JOIN oa_workflow_request w ON w.id=e.onboarding_request_id
                WHERE e.project_id=? AND (e.application_id IS NULL OR (a.actual_entry_date IS NOT NULL AND a.stage IN ('entered','guarantee','completed','exited')))
                ORDER BY e.create_time DESC,e.id DESC
                """,project);
        rows.forEach(r->{
            boolean ended=r.get("endDate")!=null||"exited".equals(r.get("stage"));
            boolean company="company".equals(r.get("employmentEmployer"));
            boolean linked=num(r.get("projectEmployeeId"))>0;
            boolean reviewing="running".equals(r.get("onboardingStatus"));
            r.put("personnelStatus",ended?"已离职":"在职中");
            r.put("staffSource",num(r.get("applicationId"))>0?"招聘入职":"已有员工派驻");
            r.put("profileStatus",!company?"客户聘用，无需建档":linked?"已建档":reviewing?"增员审批中":ended?"未建档":"待建立外包档案");
            r.put("canOnboard",!ended&&company&&!linked&&!reviewing);
        });
        boolean allowed=db.system().hasModuleAction(AuthContext.userId(),341802L,"recruit_staff")&&db.system().hasModuleAction(AuthContext.userId(),341802L,"workforce");
        var result=new LinkedHashMap<String,Object>();result.put("rows",rows);result.put("employmentEmployer",employer(p));result.put("canManage",allowed);return result;
    }
    public List<Map<String,Object>> existingEmployees(long project,String keyword){
        var p=projects.workforceProject(project);require();projects.requireSpaceOperation(p,"recruit_staff");projects.requireSpaceOperation(p,"workforce");
        if(!"company".equals(employer(p)))throw new ApiException(409,"客户聘用项目不新增本公司外包员工");
        String q=text(keyword).trim();if(!q.matches("1\\d{10}|UMM\\d{6}"))return List.of();
        return db.rows("SELECT u.user_id AS id,u.nick_name AS name,u.phonenumber AS phone,u.dept_id,h.employee_no FROM sys_user u JOIN sys_dept d ON d.dept_id=u.dept_id JOIN oa_hr_employee h ON h.user_id=u.user_id WHERE u.tenant_id=? AND d.dept_type='outsourced' AND u.status='0' AND u.del_flag='0' AND h.employment_status<>'departed' AND "+MemberIdentity.condition("u")+" AND (u.nick_name=? OR u.phonenumber=? OR h.employee_no=?) ORDER BY u.user_id DESC LIMIT 50",tenant(),q,q,q);
    }
    private void require(){if(!db.system().hasModuleAction(AuthContext.userId(),341802L,"recruit_staff")||!db.system().hasModuleAction(AuthContext.userId(),341802L,"workforce"))throw new ApiException(403,"没有项目增员及人员管理权限");}
    private Map<String,Object> workflowProject(WorkflowActionContext c){
        long id=num(c.payload().get("projectId"));
        if(c.requestId()==0){require();var p=projects.workforceProject(id);projects.requireSpaceOperation(p,"recruit_staff");projects.requireSpaceOperation(p,"workforce");return p;}
        return projects.recruitmentWorkflowProject(id,c.requestId());
    }
    public void validate(WorkflowActionContext c){
        var p=workflowProject(c);var b=c.payload();long project=num(p.get("id"));db.one("SELECT id FROM oa_delivery_project WHERE id=? FOR UPDATE",project);
        if(!Boolean.TRUE.equals(db.object(p.get("serviceConfig")).get("recruitmentRequired"))||!"company".equals(employer(p)))throw new ApiException(409,"仅为本公司聘用的招聘项目办理外包增员");
        if(num(p.get("managerUserId"))==0||Set.of("draft","paused","completed","cancelled").contains(text(p.get("status"))))throw new ApiException(409,"请先指定项目负责人，并确认项目可履约");
        db.one("SELECT dept_id FROM sys_dept WHERE dept_id=? AND tenant_id=? AND dept_type='outsourced' AND status='0' AND del_flag='0'",num(b.get("deptId")),tenant());
        b.remove("initialPassword");
        long entry=num(b.get("entryId"));var person=new LinkedHashMap<String,Object>();
        if(entry>0){
            var row=db.one("SELECT e.*,a.stage,a.actual_entry_date,j.title AS job_title FROM oa_project_recruit_entry e JOIN oa_recruit_application a ON a.id=e.application_id JOIN oa_recruit_job j ON j.id=e.job_id WHERE e.id=? AND e.project_id=? FOR UPDATE",entry,project);
            if(row.get("actualEntryDate")==null||!Set.of("entered","guarantee","completed").contains(text(row.get("stage"))))throw new ApiException(409,"该人员尚未确认实际入职，或已离场");
            if(!"company".equals(row.get("employmentEmployer")))throw new ApiException(409,"该入职记录属于客户聘用，不能直接转为本公司员工");
            if(num(row.get("projectEmployeeId"))>0)throw new ApiException(409,"该入职记录已完成建档关联");
            long request=num(row.get("onboardingRequestId"));if(request>0&&request!=c.requestId()&&db.jdbc().queryForObject("SELECT COUNT(*) FROM oa_workflow_request WHERE id=? AND status='running'",Integer.class,request)>0)throw new ApiException(409,"该人员增员申请正在审批");
            person.put("name",row.get("staffName"));person.put("phone",row.get("mobile"));person.put("positionName",row.get("jobTitle"));person.put("startDate",text(row.get("actualEntryDate")).substring(0,10));
        }else{
            var u=db.one("SELECT u.user_id,u.nick_name,u.phonenumber,h.* FROM sys_user u JOIN sys_dept d ON d.dept_id=u.dept_id JOIN oa_hr_employee h ON h.user_id=u.user_id WHERE u.user_id=? AND u.tenant_id=? AND u.status='0' AND u.del_flag='0' AND d.dept_type='outsourced' AND h.employment_status<>'departed' AND "+MemberIdentity.condition("u"),num(b.get("existingUserId")),tenant());
            person.put("name",u.get("nickName"));person.put("phone",u.get("phonenumber"));person.put("positionName",required(b.get("positionName"),200,"派驻岗位"));person.put("startDate",date(b.get("startDate"),"派驻日期").toString());
        }
        if(date(person.get("startDate"),"入职／派驻日期").isAfter(LocalDate.now()))throw new ApiException(400,"尚未实际到岗，请到岗后确认增员");
        var profile=db.object(b.get("profile"));for(String field:List.of("contractStart","contractEnd","accountName","bankName","bankAccount"))person.put(field,limited(profile.get(field),200,field));
        if(entry>0&&text(person.get("contractStart")).isBlank())throw new ApiException(400,"请核实与本公司的劳动关系，填写劳动合同开始日期");
        if(!text(person.get("phone")).matches("1\\d{10}"))throw new ApiException(400,"请先在候选人档案补齐有效的11位手机号");
        if(!text(person.get("contractStart")).isBlank())date(person.get("contractStart"),"劳动合同开始日期");
        if(!text(person.get("contractEnd")).isBlank()&&(text(person.get("contractStart")).isBlank()||date(person.get("contractEnd"),"劳动合同结束日期").isBefore(date(person.get("contractStart"),"劳动合同开始日期"))))throw new ApiException(400,"劳动合同起止日期无效");
        b.put("_person",person);b.put("_workflowDisplay",List.of(Map.of("label","项目","value",p.get("name")),Map.of("label","人员","value",person.get("name")+" / "+person.get("phone")),Map.of("label","增员来源","value",entry>0?"招聘流程已确认入职":"已有外包员工派驻"),Map.of("label","劳动关系","value","本公司聘用")));
    }
    public void submitted(WorkflowActionContext c){if(num(c.payload().get("entryId"))>0)db.jdbc().update("UPDATE oa_project_recruit_entry SET onboarding_request_id=? WHERE id=? AND project_id=?",c.requestId(),c.payload().get("entryId"),c.payload().get("projectId"));}
    public void returned(WorkflowActionContext c){db.jdbc().update("UPDATE oa_project_recruit_entry SET onboarding_request_id=NULL WHERE id=? AND onboarding_request_id=?",c.payload().get("entryId"),c.requestId());}
    public Object execute(WorkflowActionContext c){
        validate(c);var b=c.payload();long project=num(b.get("projectId"));var person=db.object(b.get("_person"));
        var body=new LinkedHashMap<String,Object>();body.put("deptId",b.get("deptId"));body.put("initialPassword",UUID.randomUUID().toString()+"Aa1!");body.put("rows",List.of(person));
        workforce.getObject().associateRecruitment(project,body,c.requestId());
        var employee=db.one("SELECT pe.id FROM oa_project_employee pe JOIN sys_user u ON u.user_id=pe.user_id WHERE pe.project_id=? AND u.phonenumber=? AND pe.active_key IS NOT NULL",project,person.get("phone"));
        if(num(b.get("entryId"))>0)db.jdbc().update("UPDATE oa_project_recruit_entry SET project_employee_id=?,revision=revision+1 WHERE id=? AND project_id=?",employee.get("id"),b.get("entryId"),project);
        else db.jdbc().update("INSERT INTO oa_project_recruit_entry(project_id,staff_name,mobile,entry_date,employment_employer,project_employee_id) SELECT ?,?,?,?,'company',? WHERE NOT EXISTS(SELECT 1 FROM oa_project_recruit_entry WHERE project_id=? AND project_employee_id=?)",project,person.get("name"),person.get("phone"),person.get("startDate"),employee.get("id"),project,employee.get("id"));
        db.jdbc().update("INSERT INTO oa_delivery_project_event(project_id,event_type,content,operator_id) VALUES(?,'recruit_staff',?,?)",project,"确认项目增员："+person.get("name"),AuthContext.userId());return Map.of("projectId",project,"projectEmployeeId",employee.get("id"));
    }
}
