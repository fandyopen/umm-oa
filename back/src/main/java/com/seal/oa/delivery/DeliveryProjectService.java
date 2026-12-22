package com.seal.oa.delivery;

import com.seal.oa.auth.AuthContext;
import com.seal.oa.common.ApiException;
import com.seal.oa.oa.ContractServiceFeeRule;
import com.seal.oa.oa.ContractServiceType;
import com.seal.oa.recruitment.RecruitmentService;
import com.seal.oa.system.DataScopeService;
import com.seal.oa.system.MemberIdentity;
import com.seal.oa.system.SystemService;
import com.seal.oa.workflow.WorkflowActionContext;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDate;
import java.util.*;
import java.util.stream.Collectors;

import static com.seal.oa.recruitment.RecruitmentService.*;

@Service
public class DeliveryProjectService {
    public static final long OVERVIEW = 341801, LEDGER = 341802, PEOPLE = 341803, MY_PROJECTS = 341305;
    public static final long DELIVERY_DEPARTMENT_ID = 335L;
    public static final long PROJECT_DEPARTMENT_ID = 330L;
    private static final Set<String> FINISHED = Set.of("completed", "cancelled");
    @org.springframework.beans.factory.annotation.Autowired private org.springframework.beans.factory.ObjectProvider<ProjectRecruitmentService> recruitmentRoster;
    @org.springframework.beans.factory.annotation.Autowired private org.springframework.beans.factory.ObjectProvider<ProjectSpaceService> projectSpace;
    private final RecruitmentService s;
    private final DataScopeService scopes;
    private final SystemService system;
    private final com.seal.oa.oa.ContractServiceConfiguration serviceConfiguration;
    private final ProjectServiceConfiguration projectConfiguration;
    private final org.springframework.beans.factory.ObjectProvider<com.seal.oa.hr.ProjectWorkforceService> workforce;

    public DeliveryProjectService(RecruitmentService s, DataScopeService scopes, SystemService system,
            org.springframework.beans.factory.ObjectProvider<com.seal.oa.hr.ProjectWorkforceService> workforce,com.seal.oa.oa.ContractServiceConfiguration serviceConfiguration,ProjectServiceConfiguration projectConfiguration) {
        this.s = s; this.scopes = scopes; this.system = system; this.workforce=workforce;this.serviceConfiguration=serviceConfiguration;this.projectConfiguration=projectConfiguration;
    }
    private long tenant() { return system.requireCurrentUser().tenantId(); }
    private long actor(WorkflowActionContext c) { return c.requestId() == 0 ? c.operatorId() : num(c.payload().get("submitterId")); }
    private long actorTenant(long actor) { return num(s.one("SELECT tenant_id FROM sys_user WHERE user_id=? AND status='0' AND del_flag='0'", actor).get("tenantId")); }
    private Map<String,Object> member(long id, long tenant, boolean delivery) {
        Map<String,Object> user = s.one("SELECT u.user_id,u.nick_name,u.dept_id FROM sys_user u LEFT JOIN oa_hr_employee e ON e.user_id=u.user_id WHERE u.user_id=? AND u.tenant_id=? AND u.status='0' AND u.del_flag='0' AND (e.employment_status IS NULL OR e.employment_status<>'departed') AND " + MemberIdentity.internalCondition("u"), id, tenant);
        if (delivery && !eligible(id)) throw new ApiException(400, "交付负责人须属于交付部并拥有启用的我的项目或招聘流程权限");
        return user;
    }
    private boolean eligible(long user) {
        return s.jdbc().queryForObject("""
                SELECT COUNT(*) FROM sys_user u JOIN sys_user_role ur ON ur.user_id=u.user_id JOIN sys_role r ON r.role_id=ur.role_id
                JOIN sys_role_module rm ON rm.role_id=r.role_id JOIN sys_module m ON m.module_id=rm.module_id
                WHERE u.user_id=? AND u.dept_id=? AND u.status='0' AND u.del_flag='0'
                  AND r.status='0' AND r.del_flag='0' AND rm.module_id IN (341305,341303) AND m.status='0'
                """, Long.class, user, DELIVERY_DEPARTMENT_ID) > 0;
    }
    private Set<Long> projectDepartments(long tenant) {
        List<Map<String,Object>> departments=s.rows("SELECT dept_id,parent_id FROM sys_dept WHERE tenant_id=? AND status='0' AND del_flag='0' AND COALESCE(dept_type,'internal')='internal'",tenant);
        Set<Long> ids=new HashSet<>();
        if(departments.stream().noneMatch(d -> num(d.get("deptId"))==PROJECT_DEPARTMENT_ID)) return ids;
        ids.add(PROJECT_DEPARTMENT_ID);
        boolean changed;
        do {
            changed=false;
            for(var department:departments) if(ids.contains(num(department.get("parentId")))) changed|=ids.add(num(department.get("deptId")));
        } while(changed);
        return ids;
    }
    private List<Map<String,Object>> projectManagers(long tenant) {
        Set<Long> departments=projectDepartments(tenant);
        return s.rows("SELECT u.user_id AS id,u.nick_name AS name,u.dept_id,d.dept_name FROM sys_user u JOIN sys_dept d ON d.dept_id=u.dept_id AND d.tenant_id=u.tenant_id LEFT JOIN oa_hr_employee e ON e.user_id=u.user_id WHERE u.tenant_id=? AND u.status='0' AND u.del_flag='0' AND (e.employment_status IS NULL OR e.employment_status<>'departed') AND " + MemberIdentity.internalCondition("u") + " ORDER BY d.order_num,u.user_id",tenant).stream()
                .filter(u -> departments.contains(num(u.get("deptId")))).toList();
    }
    private void requireProjectManager(long user,long tenant) {
        if(projectManagers(tenant).stream().noneMatch(u -> num(u.get("id"))==user))
            throw new ApiException(400,"项目负责人须选择项目部及其下属部门的内部在职人员，请重新选择");
    }
    private boolean canSee(Map<String,Object> p, long user) {
        if(num(p.get("salesUserId"))==user)return true;
        if(!recruitmentProject(p) && (num(p.get("salesUserId"))==user || com.seal.oa.workflow.WorkflowApprovalContext.active(user)))return true;
        DataScopeService.Scope scope = scopes.resolve(user);
        if (scope.all() || num(p.get("managerUserId")) == user || num(p.get("createBy")) == user) return true;
        if (!scope.selfOnly() && scope.deptIds().contains(num(p.get("managerDeptId")))) return true;
        if (s.jdbc().queryForObject("SELECT COUNT(*) FROM oa_delivery_project_member WHERE project_id=? AND user_id=?", Long.class, p.get("id"), user) > 0) return true;
        if (s.jdbc().queryForObject("SELECT COUNT(*) FROM oa_todo WHERE business_type='deliveryProjectFollowup' AND business_id=? AND user_id=?", Long.class, p.get("id"), user) > 0) return true;
        return jobs(num(p.get("id"))).stream().anyMatch(j -> num(j.get("ownerUserId")) == user || s.array(j.get("collaboratorsJson")).stream().anyMatch(v -> num(v) == user));
    }
    private boolean participates(Map<String,Object> p, long user) {
        // Sales owners need the same personal project entry as project and delivery owners.
        if (num(p.get("salesUserId")) == user || s.jdbc().queryForObject("SELECT COUNT(*) FROM oa_merchant WHERE id=? AND tenant_id=? AND owner_user_id=?",Long.class,p.get("customerId"),tenant(),user)>0) return true;
        if (num(p.get("managerUserId")) == user) return true;
        if (members(num(p.get("id"))).stream().anyMatch(m -> num(m.get("userId")) == user)) return true;
        return jobs(num(p.get("id"))).stream().anyMatch(j -> num(j.get("ownerUserId")) == user
                || s.array(j.get("collaboratorsJson")).stream().anyMatch(v -> num(v) == user));
    }
    private boolean leadsProject(Map<String,Object> p, long user) {
        return num(p.get("managerUserId")) == user || members(num(p.get("id"))).stream()
                .anyMatch(m -> "owner".equals(m.get("memberRole")) && num(m.get("userId")) == user);
    }
    private boolean visibleJob(Map<String,Object> j, long user) {
        boolean involved=num(j.get("ownerUserId"))==user || s.array(j.get("collaboratorsJson")).stream().anyMatch(v -> num(v)==user);
        return involved || (system.hasModuleAccess(user, RecruitmentService.JOB) && scopes.canAccess(user,j.get("ownerDeptId"),j.get("ownerUserId")));
    }
    private boolean riskService(Map<String,Object> project) {
        return Boolean.TRUE.equals(project.get("serviceJdRequired"));
    }
    private boolean recruitmentProject(Map<String,Object> project) { return Boolean.TRUE.equals(project.get("recruitmentRequired")); }
    private Map<String,Object> raw(long id, long tenant, boolean lock) {
        if (lock) s.one("SELECT id FROM oa_delivery_project WHERE id=? AND tenant_id=? FOR UPDATE", id, tenant);
        Map<String,Object> result = s.one("""
                SELECT p.*,m.name AS customer_name,c.name AS contract_name,c.code AS contract_code,c.service_type AS contract_service_type,c.billing_mode,c.service_fee_rule,c.effective_version AS contract_version,c.start_date AS contract_start_date,c.end_date AS contract_end_date,v.snapshot_json AS effective_contract_json,
                    u.nick_name AS manager_name,u.dept_id AS manager_dept_id,w.status AS workflow_status,
                    m.owner_user_id AS sales_user_id,sales.nick_name AS sales_name
                FROM oa_delivery_project p JOIN oa_merchant m ON m.id=p.customer_id
                JOIN oa_crm_contract c ON c.id=p.contract_id LEFT JOIN sys_user u ON u.user_id=p.manager_user_id
                LEFT JOIN oa_crm_contract_version v ON v.contract_id=c.id AND v.version_no=c.effective_version
                LEFT JOIN sys_user sales ON sales.user_id=m.owner_user_id AND sales.tenant_id=p.tenant_id
                LEFT JOIN oa_workflow_request w ON w.id=p.workflow_request_id WHERE p.id=? AND p.tenant_id=?
                """, id, tenant);
        Map<String,Object> effective=serviceConfiguration.snapshot(num(result.get("contractId")),num(result.get("contractVersion")),s.object(result.remove("effectiveContractJson")));
        effective=projectConfiguration.snapshot(id,effective);
        result.put("billingMode",effective.getOrDefault("billingMode",result.get("billingMode")));
        result.put("projectStartDate",text(effective.get("startDate")).isBlank()?result.get("contractStartDate"):effective.get("startDate"));
        result.put("projectEndDate",text(effective.get("endDate")).isBlank()?result.get("contractEndDate"):effective.get("endDate"));
        Object feeRule=effective.isEmpty()?result.get("serviceFeeRule"):effective.get("serviceFeeRule");
        Map<String,Object> config=ContractServiceFeeRule.settlementConfig(feeRule,s.object(effective.get("serviceConfig")));
        String type=text(result.get(num(result.get("serviceSettingsVersion"))>0?"serviceType":com.seal.oa.oa.ContractServiceType.requiresRecruitment(config)?"contractServiceType":"serviceType"));
        if(type.isBlank())type=text(result.get("contractServiceType"));
        result.put("serviceType",type);result.put("serviceConfig",config);
        result.put("serviceTypeLabel",dictionaryLabel(ContractServiceType.DICT_TYPE,type));
        result.put("serviceFeeRule",feeRule);
        result.put("projectServiceVersion",effective.getOrDefault("projectServiceVersion",0));
        result.put("serviceFeeRuleLabel",dictionaryLabel("ServiceFeeRules",text(feeRule)));
        String unit=ContractServiceFeeRule.management(feeRule)?ContractServiceFeeRule.unit(feeRule,config):"";
        result.put("managementFeeUnit",unit);
        result.put("managementFeeUnitLabel",dictionaryLabel("FeeJldw",unit));
        result.put("recruitmentRequired",com.seal.oa.oa.ContractServiceType.requiresRecruitment(config));
        result.put("serviceFormRequired",com.seal.oa.oa.ContractServiceType.requiresServiceForm(config));
        result.put("serviceJdRequired",com.seal.oa.oa.ContractServiceType.requiresServiceJd(config));
        return result;
    }
    private String dictionaryLabel(String type,String value) {
        if(value.isBlank()) return "";
        var labels=s.jdbc().query("SELECT dict_label FROM sys_dict_data WHERE dict_type=? AND dict_value=? ORDER BY dict_sort,dict_code",
                (rs,index)->rs.getString(1),type,value);
        return labels.isEmpty()?value:labels.get(0);
    }
    private Map<String,Object> accessible(long id) {
        Map<String,Object> p = raw(id, tenant(), false);
        if (!canSee(p, AuthContext.userId())) throw new ApiException(403, "无权访问该项目");
        return p;
    }
    /** Internal callback only: the current handover task authorizes this single project's approval effects. */
    Map<String,Object> handoverWorkflowProject(long id,long requestId) {
        var p=raw(id,tenant(),true);
        var rows=s.rows("SELECT w.payload_json,t.id AS task_id,t.instance_id,t.assignee_id FROM oa_workflow_request w JOIN oa_process_instance i ON i.id=w.process_instance_id AND i.business_id=w.id AND i.tenant_id=w.tenant_id JOIN oa_process_task t ON t.id=w.process_task_id AND t.instance_id=i.id WHERE w.id=? AND w.tenant_id=? AND w.module_id=341802 AND w.handler_key='delivery.space.handover' AND w.status='running'",requestId,tenant());
        if(rows.isEmpty())throw new ApiException(403,"交接审批请求不存在或已结束");
        var task=rows.get(0);var payload=s.object(task.get("payloadJson"));
        boolean delegated=com.seal.oa.workflow.WorkflowApprovalContext.permits(text(task.get("instanceId")),text(task.get("taskId")),AuthContext.userId(),num(task.get("assigneeId")));
        if(num(payload.get("projectId"))!=id || (num(task.get("assigneeId"))!=AuthContext.userId()&&!delegated))throw new ApiException(403,"只能办理当前本人获授权的交接任务");
        return p;
    }

    /** A workflow decision authorizes only its own frozen project payload and assigned task. */
    public Map<String,Object> recruitmentWorkflowProject(long id,long requestId){
        var rows=s.rows("SELECT w.payload_json,t.id AS task_id,t.instance_id,t.assignee_id FROM oa_workflow_request w JOIN oa_process_instance i ON i.id=w.process_instance_id AND i.business_id=w.id AND i.tenant_id=w.tenant_id JOIN oa_process_task t ON t.id=w.process_task_id AND t.instance_id=i.id WHERE w.id=? AND w.tenant_id=? AND w.module_id=341802 AND w.handler_key='delivery.recruit.staff' AND w.status='running'",requestId,tenant());
        if(rows.isEmpty())throw new ApiException(403,"增员审批请求不存在或已结束");
        var task=rows.get(0);boolean delegated=com.seal.oa.workflow.WorkflowApprovalContext.permits(text(task.get("instanceId")),text(task.get("taskId")),AuthContext.userId(),num(task.get("assigneeId")));
        if(num(s.object(task.get("payloadJson")).get("projectId"))!=id||(num(task.get("assigneeId"))!=AuthContext.userId()&&!delegated))throw new ApiException(403,"只能办理本人获授权的项目增员任务");
        return raw(id,tenant(),true);
    }
    /** Project employees share an external department, so access follows the project's manager. */
    public Map<String,Object> workforceProject(long id) {
        var p=raw(id,tenant(),false);
        long actor=AuthContext.userId();
        boolean handler=s.jdbc().queryForObject("SELECT COUNT(*) FROM oa_project_service_form WHERE project_id=? AND handler_user_id=?",Long.class,id,actor)>0;
        boolean approver=s.jdbc().queryForObject("""
                SELECT COUNT(*) FROM oa_project_service_form f
                JOIN oa_workflow_request r ON r.id=f.workflow_request_id AND r.tenant_id=?
                JOIN oa_process_instance i ON i.business_id=r.id AND i.business_type='workflowAction' AND i.tenant_id=r.tenant_id
                JOIN oa_process_task t ON t.instance_id=i.id
                WHERE f.project_id=? AND t.assignee_id=?
                """,Long.class,tenant(),id,actor)>0;
        if(!com.seal.oa.workflow.WorkflowApprovalContext.active(actor) && !handler && !approver &&
                !scopes.canAccess(actor,p.get("managerDeptId"),p.get("managerUserId")))
            throw new ApiException(403,"只能管理数据范围内项目的员工和服务资料");
        return p;
    }
    private void deliverable(long contract, long tenant) {
        Map<String,Object> c = s.one("SELECT * FROM oa_crm_contract WHERE id=? AND tenant_id=? FOR UPDATE", contract, tenant);
        if (num(c.get("effectiveVersion")) == 0 || num(c.get("deleted")) != 0 || FINISHED.contains(text(c.get("status"))) || Set.of("void", "terminated").contains(text(c.get("status"))))
            throw new ApiException(409, "请选择仍可履约的已签署生效合同");
        if (s.jdbc().queryForObject("SELECT COUNT(*) FROM oa_workflow_request WHERE id=? AND status='running'", Long.class, c.get("lifecycleRequestId")) > 0)
            throw new ApiException(409, "合同终止正在审批，暂不能新增或调整交付");
    }
    private List<Map<String,Object>> members(long id) {
        return s.rows("SELECT pm.*,u.nick_name AS user_name,u.create_time FROM oa_delivery_project_member pm LEFT JOIN sys_user u ON u.user_id=pm.user_id WHERE pm.project_id=? ORDER BY u.create_time DESC,u.user_id DESC", id);
    }
    private List<Map<String,Object>> jobs(long project) {
        return s.rows("""
                SELECT j.id,j.create_time,j.customer_id,j.contract_id,j.title,j.code,j.owner_user_id,j.collaborators_json,j.status,j.headcount,j.target_date,j.revision,
                    j.job_kind,j.service_details_json,j.handler_user_id,j.service_workflow_request_id,handler.nick_name AS handler_name,sw.status AS service_workflow_status,
                    j.demand_status,j.requirements,j.city,j.industry,j.experience,j.salary_min,j.salary_max,
                    u.nick_name AS owner_name,u.dept_id AS owner_dept_id,pj.custom_assignment,
                    (SELECT COUNT(*) FROM oa_recruit_application a WHERE a.job_id=j.id AND a.submitted_date IS NOT NULL AND a.stage<>'withdrawn') AS recommended,
                    (SELECT COUNT(*) FROM oa_recruit_application a WHERE a.job_id=j.id AND a.actual_entry_date IS NOT NULL AND (a.stage IN ('entered','guarantee','completed') OR (a.stage='exited' AND a.guarantee_status='completed'))) AS hired,
                    (SELECT COUNT(*) FROM oa_recruit_application a WHERE a.job_id=j.id AND a.guarantee_status='completed' AND a.actual_entry_date IS NOT NULL) AS guaranteed,
                    (SELECT COUNT(*) FROM oa_recruit_application a WHERE a.job_id=j.id AND a.stage IN ('recommended','feedback','interview','offer','entry','guarantee','entered')) AS active_candidates,
                    (SELECT COUNT(*) FROM oa_recruit_exception x JOIN oa_recruit_application a ON a.id=x.application_id WHERE a.job_id=j.id AND x.status='open') AS open_exceptions
                FROM oa_delivery_project_job pj JOIN oa_recruit_job j ON j.id=pj.job_id
                LEFT JOIN sys_user u ON u.user_id=j.owner_user_id
                LEFT JOIN sys_user handler ON handler.user_id=j.handler_user_id
                LEFT JOIN oa_workflow_request sw ON sw.id=j.service_workflow_request_id
                WHERE pj.project_id=? ORDER BY j.create_time DESC,j.id DESC
                """, project);
    }
    private Map<String,Object> decorate(Map<String,Object> p) {
        long id = num(p.get("id"));
        List<Map<String,Object>> jobs = jobs(id), members = members(id);
        p.put("members", members); p.put("jobs", jobs); p.put("jobCount", jobs.size());
        p.put("projectEmployeeCount",s.jdbc().queryForObject("SELECT COUNT(*) FROM oa_project_employee WHERE project_id=? AND end_date IS NULL",Long.class,id));
        var forms=s.rows("SELECT id,service_month,status FROM oa_project_service_form WHERE project_id=? AND status<>'void' ORDER BY service_month DESC,id DESC",id);
        p.put("serviceFormCount",forms.size());
        if(!recruitmentProject(p)){
            var handovers=s.rows("SELECT id,version_no,status,submit_by,confirmed_by,confirmed_time FROM oa_project_handover WHERE project_id=? ORDER BY version_no DESC",id);
            p.put("handoverStatus",handovers.isEmpty()?"missing":handovers.get(0).get("status"));
            p.put("handoverVersion",handovers.isEmpty()?0:handovers.get(0).get("versionNo"));
            p.put("confirmedHandoverVersion",handovers.stream().filter(h->"confirmed".equals(h.get("status"))).map(h->h.get("versionNo")).findFirst().orElse(0));
        }
        p.put("serviceFormPendingCount",forms.stream().filter(f->"approving".equals(f.get("status"))).count());
        p.put("serviceFormActiveCount",forms.stream().filter(f->Set.of("active","completed").contains(text(f.get("status")))).count());
        var progress=new LinkedHashMap<String,Object>();
        progress.put("month",forms.isEmpty()?"":forms.get(0).get("serviceMonth"));
        progress.put("status",forms.isEmpty()?"missing":forms.get(0).get("status"));
        progress.put("label",switch(text(progress.get("status"))){case "draft"->"待提交";case "rejected"->"已退回，待调整";case "approving"->"审批中";case "active"->"待办理";case "completed"->"已办结";default->"待填服务表单";});
        p.put("serviceProgress",progress);
        jobs.forEach(j -> j.put("serviceDetails",s.object(j.remove("serviceDetailsJson"))));
        p.put("servicePendingCount",jobs.stream().filter(j -> "running".equals(j.get("serviceWorkflowStatus"))).count());
        p.put("serviceApprovedCount",jobs.stream().filter(j -> "service".equals(j.get("jobKind")) && Set.of("active","completed").contains(text(j.get("status")))).count());
        p.put("riskService", riskService(p)); p.put("recruitmentRequired",recruitmentProject(p));
        p.put("ownerUserId", members.stream().filter(m -> "owner".equals(m.get("memberRole"))).map(m -> num(m.get("userId"))).findFirst().orElse(0L));
        p.put("ownerName", members.stream().filter(m -> "owner".equals(m.get("memberRole"))).map(m -> text(m.get("userName"))).findFirst().orElse(""));
        for (String key : List.of("headcount", "recommended", "hired", "guaranteed", "activeCandidates", "openExceptions")) p.put(key, jobs.stream().mapToLong(j -> num(j.get(key))).sum());
        p.put("vacancies", jobs.stream().filter(j -> !Set.of("closed","deleted").contains(text(j.get("status")))).mapToLong(j -> Math.max(0, num(j.get("headcount")) - num(j.get("hired")))).sum());
        boolean overdue = !FINISHED.contains(text(p.get("status"))) && !Set.of("paused","guarantee").contains(text(p.get("status"))) && p.get("targetDate") != null && today().isAfter(LocalDate.parse(text(p.get("targetDate"))));
        p.put("overdue", overdue);
        List<Map<String,Object>> followups = s.rows("SELECT create_time,content,payload_json FROM oa_delivery_project_event WHERE project_id=? AND event_type='followup' ORDER BY create_time DESC,id DESC LIMIT 1", id);
        p.put("lastFollowupTime", followups.isEmpty() ? null : followups.get(0).get("createTime"));
        p.put("lastFollowup", followups.isEmpty() ? "" : followups.get(0).get("content"));
        List<Map<String,Object>> serviceFollowups=s.rows("SELECT create_time,payload_json FROM oa_delivery_project_event WHERE project_id=? AND event_type='service_followup' ORDER BY create_time DESC,id DESC LIMIT 1",id);
        p.put("serviceFollowupTime",serviceFollowups.isEmpty()?null:serviceFollowups.get(0).get("createTime"));
        p.put("serviceFollowupCount",s.jdbc().queryForObject("SELECT COUNT(*) FROM oa_delivery_project_event WHERE project_id=? AND event_type='service_followup'",Long.class,id));
        p.put("canAccept", "pending".equals(p.get("status")) && num(p.get("ownerUserId")) == AuthContext.userId());
        p.put("canManageJobs", leadsProject(p,AuthContext.userId()));
        boolean ready=hasReadyJob(id);
        p.put("readyForAssignment",ready);
        p.put("assignmentBlockedReason",ready ? "" : "请由 PM 先创建并关联职位，完成需求确认后再分配交付人员");
        p.put("myRole", num(p.get("salesUserId")) == AuthContext.userId() ? "sales" : num(p.get("ownerUserId")) == AuthContext.userId() ? "owner" : num(p.get("managerUserId")) == AuthContext.userId() ? "manager"
                : members.stream().anyMatch(m -> num(m.get("userId")) == AuthContext.userId()) ? "collaborator" : "jobOwner");
        p.put("lifecycleStatus",lifecycleStatus(p));
        return p;
    }
    private String lifecycleStatus(Map<String,Object> p) {
        String state=text(p.get("status"));
        if(FINISHED.contains(state)||"paused".equals(state)) return state;
        if(num(p.get("managerUserId"))==0) return "manager_unassigned";
        return recruitmentProject(p)?state:"active";
    }
    private Map<String,Object> personal(Map<String,Object> project) {
        Map<String,Object> p = decorate(project);
        boolean projectMember=leadsProject(p,AuthContext.userId()) || members(num(p.get("id"))).stream().anyMatch(m -> num(m.get("userId"))==AuthContext.userId());
        p.put("jobs", ((List<Map<String,Object>>) p.get("jobs")).stream().filter(j -> projectMember || visibleJob(j,AuthContext.userId())).toList());
        p.put("canManageJobs",false);
        p.remove("managerDeptId");
        return p;
    }
    public List<Map<String,Object>> myProjects(Map<String,String> query) {
        Map<String,String> q = new LinkedHashMap<>(query);
        q.remove("mine"); q.remove("userId"); // The caller cannot expand the personal boundary.
        return s.rows("SELECT * FROM oa_delivery_project WHERE tenant_id=? ORDER BY create_time DESC,id DESC",tenant()).stream()
                .filter(p -> participates(p,AuthContext.userId())).map(p -> personal(raw(num(p.get("id")),tenant(),false)))
                .filter(p -> matches(p,q)).toList();
    }
    private Map<String,Object> personalProject(long id) {
        var p = raw(id,tenant(),false);
        if (!participates(p,AuthContext.userId())) throw new ApiException(403,"只能访问本人参与的项目");
        return p;
    }
    public Map<String,Object> myDetail(long id) {
        var p = personal(personalProject(id));
        var events = s.rows("SELECT e.id,e.event_type,e.content,e.payload_json,e.create_time,u.nick_name AS operator_name FROM oa_delivery_project_event e LEFT JOIN sys_user u ON u.user_id=e.operator_id WHERE project_id=? ORDER BY e.create_time DESC,e.id DESC",id);
        for (var event : events) {
            var payload = s.object(event.remove("payloadJson"));
            if ("followup".equals(event.get("eventType"))) for (String field : List.of("blocker","nextAction","nextDate")) event.put(field,text(payload.get(field)));
        }
        p.put("events",events);
        return p;
    }
    public List<Map<String,Object>> myAvailableJobs(long id) {
        throw new ApiException(403,"职位由项目部 PM 准备，请联系项目负责人维护 JD");
    }
    private boolean hasReadyJob(long project) {
        return s.jdbc().queryForObject("""
                SELECT COUNT(*) FROM oa_delivery_project_job pj JOIN oa_recruit_job j ON j.id=pj.job_id
                WHERE pj.project_id=? AND j.demand_status='approved' AND j.status='recruiting'
                    AND NOT EXISTS(SELECT 1 FROM oa_recruit_approval a WHERE a.entity_type='job' AND (a.entity_id=j.id OR a.related_id=j.id) AND a.status='pending')
                """,Long.class,project)>0;
    }
    private void requireReadyJob(long project) {
        if(!hasReadyJob(project))throw new ApiException(409,"请由 PM 先创建并关联至少一个已确认需求、可招聘的职位，再分配交付人员");
    }
    public List<Map<String,Object>> projects(Map<String,String> q) {
        List<Map<String,Object>> all = s.rows("SELECT p.*,u.dept_id AS manager_dept_id FROM oa_delivery_project p LEFT JOIN sys_user u ON u.user_id=p.manager_user_id WHERE p.tenant_id=? ORDER BY p.create_time DESC,p.id DESC", tenant());
        return all.stream().filter(p -> canSee(p, AuthContext.userId())).map(p -> decorate(raw(num(p.get("id")), tenant(), false)))
                .filter(p -> matches(p, q)).toList();
    }
    private boolean matches(Map<String,Object> p, Map<String,String> q) {
        String keyword = text(q.get("keyword")).toLowerCase(Locale.ROOT);
        boolean hit = List.of("name","code","customerName","contractName","ownerName","managerName","salesName").stream().anyMatch(k -> text(p.get(k)).toLowerCase(Locale.ROOT).contains(keyword));
        long user = num(q.get("userId"));
        boolean mine = !"1".equals(q.get("mine")) || num(p.get("managerUserId")) == AuthContext.userId()
                || ((List<?>) p.get("members")).stream().anyMatch(v -> num(s.object(v).get("userId")) == AuthContext.userId())
                || ((List<?>) p.get("jobs")).stream().anyMatch(v -> num(s.object(v).get("ownerUserId")) == AuthContext.userId() || s.array(s.object(v).get("collaboratorsJson")).stream().anyMatch(x -> num(x) == AuthContext.userId()));
        boolean managerUnassigned = !"1".equals(q.get("managerUnassigned")) || "manager_unassigned".equals(p.get("lifecycleStatus"));
        String recruitment=text(q.get("recruitmentRequired"));
        boolean recruitmentMatch=recruitment.isBlank() || (Set.of("1","true").contains(recruitment)==recruitmentProject(p));
        return hit && mine && managerUnassigned && recruitmentMatch
                && (num(q.get("contractId"))==0 || num(q.get("contractId"))==num(p.get("contractId")))
                && (text(q.get("serviceType")).isBlank()||text(q.get("serviceType")).equals(p.get("serviceType")))
                && (text(q.get("status")).isBlank() || text(q.get("status")).equals(p.get("lifecycleStatus")))
                && (!"1".equals(q.get("overdue")) || Boolean.TRUE.equals(p.get("overdue")))
                && (user == 0 || ((List<?>) p.get("members")).stream().anyMatch(v -> num(s.object(v).get("userId")) == user)
                    || ((List<?>) p.get("jobs")).stream().anyMatch(v -> num(s.object(v).get("ownerUserId")) == user || s.array(s.object(v).get("collaboratorsJson")).stream().anyMatch(x -> num(x) == user)));
    }
    public Map<String,Object> detail(long id) {
        Map<String,Object> p = decorate(accessible(id));
        p.put("events", s.rows("SELECT e.*,u.nick_name AS operator_name FROM oa_delivery_project_event e LEFT JOIN sys_user u ON u.user_id=e.operator_id WHERE project_id=? ORDER BY e.create_time DESC,e.id DESC", id));
        return p;
    }
    public Map<String,Object> spaceProject(long id){
        if(system.hasModuleAccess(AuthContext.userId(),LEDGER))return detail(id);
        if(system.hasModuleAccess(AuthContext.userId(),MY_PROJECTS))return myDetail(id);
        throw new ApiException(403,"没有项目空间访问权限");
    }
    // The estimate module has its own access permission; project data boundaries still apply.
    Map<String,Object> estimationProject(long id){return accessible(id);}
    List<Map<String,Object>> estimationProjects(){
        return s.rows("SELECT id FROM oa_delivery_project WHERE tenant_id=? ORDER BY create_time DESC,id DESC",tenant()).stream()
                .map(r->raw(num(r.get("id")),tenant(),false)).filter(p->canSee(p,AuthContext.userId())).toList();
    }
    public Map<String,Object> overview() {
        List<Map<String,Object>> all = projects(Map.of());
        Map<String,Object> counts = summarize(all);
        // Retain the original overview API for cached clients; the unified page uses /projects.
        counts.put("unassigned",counts.get("managerUnassigned"));
        return Map.of("summary", counts, "recent", all.stream().limit(8).toList());
    }
    private Map<String,Object> summarize(List<Map<String,Object>> all) {
        Map<String,Object> counts=new LinkedHashMap<>();
        for(String state:List.of("unassigned","pending","active","paused","guarantee","completed","cancelled"))
            counts.put(state,all.stream().filter(p->state.equals(p.get("lifecycleStatus"))).count());
        counts.put("managerUnassigned",all.stream().filter(p->"manager_unassigned".equals(p.get("lifecycleStatus"))).count());
        counts.put("overdue", all.stream().filter(p -> Boolean.TRUE.equals(p.get("overdue"))).count());
        counts.put("total", all.size());
        return counts;
    }
    public Map<String,Object> workspace(Map<String,String> query) {
        var baseQuery=new LinkedHashMap<>(query);
        // Cards follow the business filters, while state/overdue only select the table rows.
        for(String key:List.of("status","overdue","managerUnassigned"))baseQuery.remove(key);
        var all=projects(baseQuery);
        var result=new LinkedHashMap<>(s.page(all.stream().filter(p->matches(p,query)).toList(),query));
        result.put("summary",summarize(all));
        var types=new LinkedHashMap<String,Map<String,Object>>();
        for(var type:s.rows("SELECT dict_value,dict_label FROM sys_dict_data WHERE dict_type=? AND status='0' ORDER BY dict_sort,dict_code",ContractServiceType.DICT_TYPE))
            types.put(text(type.get("dictValue")),Map.of("value",type.get("dictValue"),"label",type.get("dictLabel")));
        for(var p:all){String code=text(p.get("serviceType"));if(!code.isBlank())types.putIfAbsent(code,Map.of("value",code,"label",p.get("serviceTypeLabel")));}
        result.put("serviceTypes",new ArrayList<>(types.values()));
        result.put("pendingContracts",system.hasModuleAction(AuthContext.userId(),LEDGER,"add")
                ? eligibleContracts().stream().filter(c -> !Boolean.TRUE.equals(c.get("recruitmentRequired")) && num(c.get("projectCount"))==0).toList()
                : List.of());
        return result;
    }
    public Map<String,Object> options() {
        long tenant = tenant(), actor = AuthContext.userId();
        List<Map<String,Object>> managers = projectManagers(tenant);
        return Map.of("managers", managers, "contracts", eligibleContracts(), "currentUserId", actor,"serviceFeeRules",s.rows("SELECT dict_value AS `value`,dict_label AS label FROM sys_dict_data WHERE dict_type='ServiceFeeRules' AND status='0' ORDER BY dict_sort,dict_code"),"feeUnits",s.rows("SELECT dict_value AS `value`,dict_label AS label FROM sys_dict_data WHERE dict_type='FeeJldw' AND status='0' ORDER BY dict_sort,dict_code"),"serviceTypes",s.rows("SELECT dict_value AS `value`,dict_label AS label FROM sys_dict_data WHERE dict_type='crm_contract_service_type' AND status='0' ORDER BY dict_sort,dict_code"));
    }
    public List<Map<String,Object>> followupAssignees(String instanceId, String taskId) {
        SystemService.UserAccount user = system.requireCurrentUser();
        List<Map<String,Object>> pending = s.rows("""
                SELECT t.assignee_id
                FROM oa_process_instance i
                JOIN oa_process_task t ON t.instance_id=i.id
                JOIN oa_workflow_request w ON w.id=i.business_id AND w.tenant_id=i.tenant_id
                WHERE i.id=? AND t.id=? AND i.tenant_id=? AND i.business_type='workflowAction'
                  AND i.process_key='business:341802:service_followup' AND i.status='running' AND t.status='todo'
                  AND w.status='running' AND w.handler_key='delivery.project.service_followup'
                """,instanceId,taskId,user.tenantId());
        if (pending.isEmpty()) throw new ApiException(409,"当前项目跟进审批节点已结束或无效");
        long assignee=num(pending.get(0).get("assigneeId"));
        if (assignee!=user.userId() && !system.hasModuleAction(user.userId(),341600L,"approve"))
            throw new ApiException(403,"仅当前审批人或有代审批权限的成员可选择办事负责人");
        return followupAssignees(user.tenantId());
    }
    private List<Map<String,Object>> followupAssignees(long tenant) {
        return s.rows("""
                SELECT u.user_id AS id,u.nick_name AS name,u.dept_id AS dept_id,d.dept_name AS dept_name
                FROM sys_user u LEFT JOIN oa_hr_employee e ON e.user_id=u.user_id
                LEFT JOIN sys_dept d ON d.dept_id=u.dept_id AND d.tenant_id=u.tenant_id
                WHERE u.tenant_id=? AND u.status='0' AND u.del_flag='0'
                  AND (e.employment_status IS NULL OR e.employment_status<>'departed')
                  AND EXISTS(SELECT 1 FROM sys_user_role ur JOIN sys_role r ON r.role_id=ur.role_id
                    JOIN sys_role_module rm ON rm.role_id=r.role_id WHERE ur.user_id=u.user_id AND rm.module_id=341802
                      AND r.status='0' AND r.del_flag='0')
                  """ + "AND " + MemberIdentity.internalCondition("u") + " ORDER BY u.nick_name,u.user_id", tenant);
    }
    private List<Map<String,Object>> eligibleContracts() {
        long actor = AuthContext.userId();
        return s.rows("""
                SELECT c.id,c.name,c.code,c.customer_id,c.effective_version,c.start_date,c.end_date,v.snapshot_json AS effective_contract_json,m.name AS customer_name,u.dept_id,m.owner_user_id,
                    (SELECT COUNT(*) FROM oa_delivery_project p WHERE p.contract_id=c.id) AS project_count
                FROM oa_crm_contract c JOIN oa_merchant m ON m.id=c.customer_id LEFT JOIN oa_crm_contract_version v ON v.contract_id=c.id AND v.version_no=c.effective_version LEFT JOIN sys_user u ON u.user_id=m.owner_user_id
                WHERE c.tenant_id=? AND c.effective_version>0 AND c.deleted=0 AND c.status NOT IN ('completed','cancelled','void','terminated')
                    AND NOT EXISTS(SELECT 1 FROM oa_workflow_request w WHERE w.id=c.lifecycle_request_id AND w.status='running')
                ORDER BY c.create_time DESC,c.id DESC
                """, tenant()).stream().filter(c -> scopes.canAccess(actor,c.get("deptId"),c.get("ownerUserId"))||assignedHandoverContract(num(c.get("id")),actor)).map(c -> {
                    var effective=serviceConfiguration.snapshot(num(c.get("id")),num(c.get("effectiveVersion")),s.object(c.remove("effectiveContractJson")));
                    c.put("recruitmentRequired",com.seal.oa.oa.ContractServiceType.requiresRecruitment(s.object(effective.get("serviceConfig"))));
                    c.put("projectStartDate",text(effective.get("startDate")).isBlank()?c.get("startDate"):effective.get("startDate"));
                    c.put("projectEndDate",text(effective.get("endDate")).isBlank()?c.get("endDate"):effective.get("endDate"));
                    c.remove("deptId"); c.remove("ownerUserId"); return c;
                }).toList();
    }
    private boolean assignedHandoverContract(long contract,long user){return s.jdbc().queryForObject("SELECT COUNT(*) FROM oa_project_handover WHERE tenant_id=? AND contract_id=? AND operator_user_id=? AND status='handling'",Integer.class,tenant(),contract,user)>0;}
    public List<Map<String,Object>> availableJobs(long project) {
        Map<String,Object> p = accessible(project);
        return availableJobsFor(p);
    }
    /** Service JDs share the job table but never enter recruitment or its approval chain. */
    @Transactional
    public Map<String,Object> saveServiceJob(long projectId,long jobId,Map<String,Object> body) {
        Map<String,Object> p=raw(projectId,tenant(),true);
        if(!canSee(p,AuthContext.userId())) throw new ApiException(403,"无权访问该项目");
        if(num(p.get("managerUserId"))==0) throw new ApiException(409,"请先指定项目负责人");
        if(!riskService(p)) throw new ApiException(409,"招聘交付项目请使用招聘 JD 表单");
        if(FINISHED.contains(text(p.get("status"))) || "paused".equals(p.get("status"))) throw new ApiException(409,"项目已暂停或结束");
        deliverable(num(p.get("contractId")),tenant());
        String title=required(body.get("title"),200,"职位名称");
        long owner=num(body.get("ownerUserId")); member(owner,tenant(),false);
        Map<String,Object> details=new LinkedHashMap<>();
        for(String key:List.of("socialInsurance","housingFund","commercialInsurance")) details.put(key,limited(body.get(key),4000,"购买说明"));
        if(jobId>0) {
            Map<String,Object> job=serviceJob(p,jobId,true);
            if(num(job.get("revision"))!=num(body.get("revision"))) throw new ApiException(409,"JD 已更新，请刷新");
            if("running".equals(job.get("serviceWorkflowStatus"))) throw new ApiException(409,"JD 正在审批，不能修改");
            if(!"draft".equals(job.get("status"))) throw new ApiException(409,"已生效 JD 保留审批依据，请另建新的服务 JD");
            s.jdbc().update("UPDATE oa_recruit_job SET title=?,owner_user_id=?,service_details_json=?,revision=revision+1,update_time=CURRENT_TIMESTAMP WHERE id=?",title,owner,s.json(details),jobId);
        } else {
            jobId=s.insert("INSERT INTO oa_recruit_job(tenant_id,customer_id,contract_id,owner_user_id,title,code,job_kind,service_details_json,headcount,collaborators_json,create_by) VALUES(?,?,?,?,?,?,'service',?,0,'[]',?)",
                    tenant(),p.get("customerId"),p.get("contractId"),owner,title,"JOB-"+UUID.randomUUID().toString().substring(0,12).toUpperCase(Locale.ROOT),s.json(details),AuthContext.userId());
            s.jdbc().update("INSERT INTO oa_delivery_project_job(project_id,job_id) VALUES(?,?)",projectId,jobId);
        }
        s.jdbc().update("INSERT INTO oa_delivery_project_event(project_id,event_type,content,payload_json,operator_id) VALUES(?,'service_job',?,?,?)",projectId,"保存服务 JD："+title,s.json(Map.of("jobId",jobId)),AuthContext.userId());
        return Map.of("id",jobId,"projectId",projectId);
    }
    private Map<String,Object> serviceJob(Map<String,Object> p,long jobId,boolean lock) {
        return s.one("SELECT j.*,w.status AS service_workflow_status FROM oa_recruit_job j JOIN oa_delivery_project_job pj ON pj.job_id=j.id LEFT JOIN oa_workflow_request w ON w.id=j.service_workflow_request_id WHERE j.id=? AND pj.project_id=? AND j.tenant_id=? AND j.job_kind='service'"+(lock?" FOR UPDATE":""),jobId,p.get("id"),p.get("tenantId"));
    }
    @Transactional
    public void completeServiceJob(long projectId,long jobId,Map<String,Object> body) {
        Map<String,Object> p=raw(projectId,tenant(),true),job=serviceJob(p,jobId,true);
        if(!canSee(p,AuthContext.userId()) || (num(job.get("handlerUserId"))!=AuthContext.userId() && num(p.get("managerUserId"))!=AuthContext.userId() && !scopes.resolve(AuthContext.userId()).all())) throw new ApiException(403,"仅办事负责人、项目负责人可确认办理完成");
        if(FINISHED.contains(text(p.get("status"))) || "paused".equals(p.get("status"))) throw new ApiException(409,"项目已暂停或结束");
        if(!"active".equals(job.get("status")) || "running".equals(job.get("serviceWorkflowStatus"))) throw new ApiException(409,"请先完成服务 JD 审批");
        if(num(job.get("revision"))!=num(body.get("revision"))) throw new ApiException(409,"JD 已更新，请刷新");
        s.jdbc().update("UPDATE oa_recruit_job SET status='completed',revision=revision+1,update_time=CURRENT_TIMESTAMP WHERE id=?",jobId);
        s.jdbc().update("UPDATE oa_todo SET status='done' WHERE business_type='deliveryProjectFollowup' AND business_id=? AND user_id=? AND task_id=?",projectId,job.get("handlerUserId"),"delivery-service-job-"+jobId);
        s.jdbc().update("INSERT INTO oa_delivery_project_event(project_id,event_type,content,payload_json,operator_id) VALUES(?,'service_complete',?,?,?)",projectId,"服务 JD 办理完成："+job.get("title"),s.json(Map.of("jobId",jobId)),AuthContext.userId());
    }
    private List<Map<String,Object>> availableJobsFor(Map<String,Object> p) {
        return s.rows("SELECT j.id,j.title,j.code,j.owner_user_id,j.collaborators_json,u.dept_id AS owner_dept_id,u.nick_name AS owner_name,j.status,j.headcount FROM oa_recruit_job j LEFT JOIN sys_user u ON u.user_id=j.owner_user_id WHERE j.tenant_id=? AND j.customer_id=? AND j.contract_id=? AND j.job_kind='recruitment' AND j.status<>'deleted' AND NOT EXISTS(SELECT 1 FROM oa_delivery_project_job pj WHERE pj.job_id=j.id) ORDER BY j.create_time DESC,j.id DESC",tenant(),p.get("customerId"),p.get("contractId"));
    }
    public List<Map<String,Object>> people(Map<String,String> q) {
        long tenant = tenant(), viewer = AuthContext.userId();
        boolean staffing = system.hasModuleAction(viewer, LEDGER, "assign") || system.hasModuleAction(viewer,MY_PROJECTS,"assign_job");
        DataScopeService.Scope scope = scopes.resolve(viewer);
        List<Map<String,Object>> people = s.rows("SELECT u.user_id AS id,u.create_time,u.nick_name AS name,u.phonenumber AS phone,COALESCE(e.employee_no,CONCAT('EMP',u.user_id)) AS employee_no,u.dept_id,d.dept_name FROM sys_user u LEFT JOIN sys_dept d ON d.dept_id=u.dept_id AND d.tenant_id=u.tenant_id LEFT JOIN oa_hr_employee e ON e.user_id=u.user_id WHERE u.tenant_id=? AND u.dept_id=? AND u.status='0' AND u.del_flag='0' AND (e.employment_status IS NULL OR e.employment_status<>'departed') AND " + MemberIdentity.internalCondition("u") + " ORDER BY u.create_time DESC,u.user_id DESC", tenant, DELIVERY_DEPARTMENT_ID)
                .stream().filter(u -> eligible(num(u.get("id")))).filter(u -> staffing || scope.all() || num(u.get("id")) == viewer || !scope.selfOnly() && scope.deptIds().contains(num(u.get("deptId")))).toList();
        List<Map<String,Object>> projects = s.rows("SELECT p.*,u.dept_id AS manager_dept_id FROM oa_delivery_project p LEFT JOIN sys_user u ON u.user_id=p.manager_user_id WHERE p.tenant_id=? AND p.status NOT IN ('completed','cancelled') ORDER BY p.create_time DESC,p.id DESC", tenant);
        List<Map<String,Object>> allMembers = s.rows("SELECT pm.* FROM oa_delivery_project_member pm JOIN oa_delivery_project p ON p.id=pm.project_id WHERE p.tenant_id=?", tenant);
        List<Map<String,Object>> allJobs = s.rows("""
                SELECT j.id,j.title,j.owner_user_id,j.collaborators_json,j.status,j.headcount,pj.project_id,
                  (SELECT COUNT(*) FROM oa_recruit_application a WHERE a.job_id=j.id AND a.actual_entry_date IS NOT NULL AND (a.stage IN ('entered','guarantee','completed') OR (a.stage='exited' AND a.guarantee_status='completed'))) AS hired,
                  (SELECT COUNT(*) FROM oa_recruit_application a WHERE a.job_id=j.id AND a.stage IN ('recommended','feedback','interview','offer','entry','guarantee','entered')) AS active_candidates,
                  (SELECT COUNT(*) FROM oa_recruit_application a WHERE a.job_id=j.id AND a.guarantee_status='active') AS guarantee_count
                FROM oa_recruit_job j LEFT JOIN oa_delivery_project_job pj ON pj.job_id=j.id WHERE j.tenant_id=? AND j.job_kind='recruitment'
                """, tenant);
        List<Map<String,Object>> out = new ArrayList<>();
        for (Map<String,Object> person : people) {
            long id = num(person.get("id"));
            List<Map<String,Object>> ownedJobs = allJobs.stream().filter(j -> num(j.get("ownerUserId")) == id || s.array(j.get("collaboratorsJson")).stream().anyMatch(v -> num(v) == id))
                    .filter(j -> Set.of("draft","recruiting","paused").contains(text(j.get("status"))) || num(j.get("activeCandidates")) > 0 || num(j.get("guaranteeCount")) > 0).toList();
            List<Map<String,Object>> workloads = new ArrayList<>();
            long main = 0, collaboration = 0, guarantee = 0;
            for (Map<String,Object> p : projects) {
                Optional<Map<String,Object>> membership = allMembers.stream().filter(m -> num(m.get("projectId")) == num(p.get("id")) && num(m.get("userId")) == id).findFirst();
                if (membership.isEmpty() && ownedJobs.stream().noneMatch(j -> num(j.get("projectId")) == num(p.get("id")))) continue;
                boolean owner = membership.isPresent() && "owner".equals(membership.get().get("memberRole"));
                if (owner) main++; else collaboration++;
                if ("guarantee".equals(p.get("status"))) guarantee++;
                boolean visible = canSee(p, viewer);
                Map<String,Object> workload = new LinkedHashMap<>();
                workload.put("id", visible ? p.get("id") : null); workload.put("name", visible ? p.get("name") : "权限范围外项目");
                workload.put("role", owner ? "主负责" : "协作 / 职位负责"); workload.put("status", p.get("status"));
                workload.put("targetDate", p.get("targetDate")); workload.put("visible", visible);
                List<Map<String,Object>> projectJobs = ownedJobs.stream().filter(j -> num(j.get("projectId")) == num(p.get("id"))).toList();
                workload.put("jobCount",projectJobs.size());
                workload.put("headcount",projectJobs.stream().mapToLong(j -> num(j.get("headcount"))).sum());
                workload.put("hired",projectJobs.stream().mapToLong(j -> num(j.get("hired"))).sum());
                workload.put("jobTitles",visible ? projectJobs.stream().map(j -> text(j.get("title"))).toList() : List.of());
                workloads.add(workload);
            }
            person.put("mainProjects", main); person.put("collaborationProjects", collaboration); person.put("guaranteeProjects", guarantee);
            person.put("projects", workloads); person.put("jobCount", ownedJobs.size());
            person.put("unlinkedJobCount", ownedJobs.stream().filter(j -> num(j.get("projectId")) == 0).count());
            person.put("vacancies", ownedJobs.stream().filter(j -> Set.of("draft","recruiting","paused").contains(text(j.get("status")))).mapToLong(j -> Math.max(0,num(j.get("headcount"))-num(j.get("hired")))).sum());
            person.put("activeCandidates", ownedJobs.stream().mapToLong(j -> num(j.get("activeCandidates"))).sum());
            person.put("guaranteeCount", ownedJobs.stream().mapToLong(j -> num(j.get("guaranteeCount"))).sum());
            person.put("idle", workloads.isEmpty() && ownedJobs.isEmpty());
            String keyword = text(q.get("keyword")).toLowerCase(Locale.ROOT);
            if (List.of("name","phone","employeeNo").stream().noneMatch(k -> text(person.get(k)).toLowerCase(Locale.ROOT).contains(keyword))) continue;
            if ("1".equals(q.get("idle")) && !Boolean.TRUE.equals(person.get("idle"))) continue;
            out.add(person);
        }
        return out;
    }

    /** Validation runs before both direct execution and published workflow submission. */
    @Transactional
    public void validate(WorkflowActionContext c) {
        if ("service_followup".equals(action(c)) && num(c.payload().get("formId"))>0) {workforce.getObject().validateWorkflow(c);return;}
        long actor = actor(c), tenant = actorTenant(actor);
        Map<String,Object> b = c.payload();
        String action = action(c);
        if ("followup".equals(action) && c.requestId() == 0) throw new ApiException(403,"项目登记跟进已停用，请在招聘流程记录实际招聘进展");
        boolean personal = c.moduleId() == MY_PROJECTS;
        if (!system.hasModuleAccess(actor,personal ? MY_PROJECTS : LEDGER)) throw new ApiException(403,"没有项目页面访问权限");
        if (personal && !Set.of("accept","jobs","unlink_job","assign_job").contains(c.actionCode())
                && !(c.requestId() > 0 && "followup".equals(c.actionCode()))) throw new ApiException(403,"我的项目不支持该管理操作");
        if (c.requestId() == 0) b.put("submitterId", actor);
        if(personal && c.requestId()==0 && Set.of("jobs","unlink_job","assign_job").contains(c.actionCode()))throw new ApiException(403,"职位由项目部 PM 准备，请从项目管理维护 JD");
        Map<String,Object> p = null;
        if (!"add".equals(action)) {
            p = raw(num(b.get("projectId")), tenant, true);
            if (!canSee(p, actor)) throw new ApiException(403, "无权操作该项目");
            if (personal && !participates(p,actor)) throw new ApiException(403,"只能操作本人参与的项目");
            if (personal && Set.of("jobs","unlink_job","assign_job").contains(c.actionCode()) && !leadsProject(p,actor))
                throw new ApiException(403,"只有项目经理或交付主负责人可以维护项目职位");
            boolean serviceJd="service_followup".equals(action) && num(b.get("jobId"))>0;
            if(!serviceJd) s.revision(p,b);
            if ("running".equals(p.get("workflowStatus")) && num(p.get("workflowRequestId")) != c.requestId()) throw new ApiException(409, "该项目有待审批操作，请先完成审批");
            if (FINISHED.contains(text(p.get("status")))) throw new ApiException(409, "项目已结案或取消，仅可查看历史");
            b.put("customerId",p.get("customerId")); b.put("contractId",p.get("contractId"));
        }
        switch (action) {
            case "add", "edit" -> {
                b.remove("_projectServices");
                b.put("name", required(b.get("name"),200,"项目名称"));
                b.put("requirements", limited(b.get("requirements"),4000,"交付要求"));
                b.put("targetDate", date(b.get("targetDate"),"交付期限").toString());
                long contract = num(b.get("contractId")); deliverable(contract,tenant);
                Map<String,Object> contractRow = s.one("SELECT c.customer_id,m.owner_user_id,u.dept_id FROM oa_crm_contract c JOIN oa_merchant m ON m.id=c.customer_id LEFT JOIN sys_user u ON u.user_id=m.owner_user_id WHERE c.id=? AND c.tenant_id=?",contract,tenant);
                if ("add".equals(action)) {
                    DataScopeService.Scope scope = scopes.resolve(actor);
                    if (!scope.all() && num(contractRow.get("ownerUserId")) != actor && (scope.selfOnly() || !scope.deptIds().contains(num(contractRow.get("deptId"))))&&!assignedHandoverContract(contract,actor)) throw new ApiException(403, "无权使用该客户合同建项目");
                    b.put("customerId",contractRow.get("customerId"));
                }
                long manager = num(b.get("managerUserId"));
                if(manager>0) requireProjectManager(manager,tenant);
                b.put("managerUserId",manager>0?manager:null);
                var versions=s.rows("SELECT c.effective_version,v.snapshot_json FROM oa_crm_contract c LEFT JOIN oa_crm_contract_version v ON v.contract_id=c.id AND v.version_no=c.effective_version WHERE c.id=?",contract);
                var basis=serviceConfiguration.snapshot(contract,num(versions.get(0).get("effectiveVersion")),s.object(versions.get(0).get("snapshotJson")));
                if(b.containsKey("serviceConfig")) {
                    var settings=projectConfiguration.normalize(b,p==null?"":text(p.get("serviceFeeRule")));
                    if(p!=null&&Boolean.TRUE.equals(s.object(settings.get("serviceConfig")).get("recruitmentRequired"))!=recruitmentProject(p)) {
                        long projectId=num(p.get("id"));
                        if(!members(projectId).isEmpty()||!jobs(projectId).isEmpty()||s.jdbc().queryForObject("SELECT COUNT(*) FROM oa_project_handover WHERE project_id=?",Long.class,projectId)>0||s.jdbc().queryForObject("SELECT COUNT(*) FROM oa_project_service_form WHERE project_id=?",Long.class,projectId)>0||s.jdbc().queryForObject("SELECT COUNT(*) FROM oa_crm_contract_monthly_settlement WHERE project_id=?",Long.class,projectId)>0)
                            throw new ApiException(409,"项目已有职位、交接或业务单据，不能切换是否招聘；请新建独立项目");
                    }
                    if(p!=null && s.jdbc().queryForObject("SELECT COUNT(*) FROM oa_project_handover WHERE project_id=? AND status='approving'",Long.class,p.get("id"))>0 && (!s.object(settings.get("serviceConfig")).equals(s.object(p.get("serviceConfig"))) || !text(settings.get("serviceFeeRule")).equals(text(p.get("serviceFeeRule")))))
                        throw new ApiException(409,"项目交接正在审批，请完成审批后再调整服务配置");
                    b.put("_projectServices",settings);basis.putAll(settings);
                } else if(p!=null) basis=projectConfiguration.snapshot(num(p.get("id")),basis);
                else b.put("_projectServices",projectConfiguration.inherited(contract));
                if(b.containsKey("serviceConfig")||!com.seal.oa.oa.ContractServiceType.requiresRecruitment(s.object(basis.get("serviceConfig")))){
                    String previousType=p==null?"":text(p.get("serviceType"));
                    String type=required(b.getOrDefault("serviceType",previousType),64,"项目服务类型");
                    if(!type.equals(previousType)&&s.jdbc().queryForObject("SELECT COUNT(*) FROM sys_dict_data WHERE dict_type='crm_contract_service_type' AND dict_value=? AND status='0'",Integer.class,type)!=1)throw new ApiException(400,"请选择启用的项目服务类型");
                    b.put("serviceType",type);
                }
            }
            case "assign" -> {
                if (!recruitmentProject(p)) throw new ApiException(409,"该项目未启用招聘交付，无需分配招聘交付人员");
                deliverable(num(p.get("contractId")),tenant);
                if ("paused".equals(p.get("status"))) throw new ApiException(409,"请先恢复项目再分配");
                if("unassigned".equals(p.get("status")) || members(num(p.get("id"))).stream().noneMatch(m -> "owner".equals(m.get("memberRole")))) requireReadyJob(num(p.get("id")));
                member(num(b.get("ownerUserId")),tenant,true);
                LinkedHashSet<Long> collaborators = new LinkedHashSet<>();
                for (Object value : s.array(b.get("collaborators"))) { member(num(value),tenant,true); collaborators.add(num(value)); }
                collaborators.remove(num(b.get("ownerUserId")));
                if (collaborators.size()>50) throw new ApiException(400,"协作人最多50名");
                b.put("collaborators",new ArrayList<>(collaborators));
                b.put("reason",limited(b.get("reason"),2000,"分配或移交说明"));
            }
            case "accept" -> {
                if (!recruitmentProject(p)) throw new ApiException(409,"该项目不需要招聘交付人员接单");
                deliverable(num(p.get("contractId")),tenant);
                if (!"pending".equals(p.get("status")) || s.jdbc().queryForObject("SELECT COUNT(*) FROM oa_delivery_project_member WHERE project_id=? AND user_id=? AND member_role='owner'",Long.class,p.get("id"),actor) == 0) throw new ApiException(403,"只有当前主负责人可以确认待接单项目");
            }
            case "jobs" -> {
                if (!recruitmentProject(p)) throw new ApiException(409,"该项目未启用招聘，请按月结模板办理");
                deliverable(num(p.get("contractId")),tenant);
                String operation = text(b.get("operation"));
                long jobId = num(b.get("jobId"));
                Map<String,Object> job = s.one("SELECT * FROM oa_recruit_job WHERE id=? AND tenant_id=? FOR UPDATE",jobId,tenant);
                Map<String,Object> jobScope = new LinkedHashMap<>(job);
                jobScope.put("ownerDeptId",s.one("SELECT dept_id FROM sys_user WHERE user_id=?",job.get("ownerUserId")).get("deptId"));
                if (personal && !visibleJob(jobScope,actor)) throw new ApiException(403,"无权操作该职位");
                if (num(job.get("customerId")) != num(p.get("customerId")) || num(job.get("contractId")) != num(p.get("contractId"))) throw new ApiException(400,"职位须属于项目的同一客户和合同");
                s.unlocked("job",jobId);
                if ("link".equals(operation)) {
                    if ("deleted".equals(job.get("status"))) throw new ApiException(409,"不能关联已删除职位");
                    if (s.jdbc().queryForObject("SELECT COUNT(*) FROM oa_delivery_project_job WHERE job_id=?",Long.class,jobId)>0) throw new ApiException(409,"该职位已关联项目，不能重复关联");
                } else if (Set.of("unlink","assign").contains(operation)) {
                    Map<String,Object> link = s.one("SELECT id,custom_assignment FROM oa_delivery_project_job WHERE project_id=? AND job_id=? FOR UPDATE",p.get("id"),jobId);
                    if ("assign".equals(operation)) {
                        String mode = text(b.getOrDefault("assignmentMode","individual"));
                        if (!Set.of("individual","project").contains(mode)) throw new ApiException(400,"无效职位分配方式");
                        // Pre-split jobs approvals retain their original execution path.
                        boolean legacy = c.requestId()>0 && "jobs".equals(c.actionCode());
                        Optional<Map<String,Object>> owner = members(num(p.get("id"))).stream().filter(m -> "owner".equals(m.get("memberRole"))).findFirst();
                        if (!legacy && (owner.isEmpty() || "unassigned".equals(p.get("status")))) throw new ApiException(409,"请先分配项目交付人员，再单独调整职位负责人");
                        if (!legacy && "paused".equals(p.get("status"))) throw new ApiException(409,"请先恢复项目再调整职位负责人");
                        if (!legacy && Set.of("closed","completed","deleted").contains(text(job.get("status")))) throw new ApiException(409,"已结束的职位不再调整负责人");
                        if ("project".equals(mode)) {
                            if (owner.isEmpty()) throw new ApiException(409,"项目尚未分配交付负责人");
                            if (num(link.get("customAssignment"))==0) throw new ApiException(409,"该职位已跟随项目，无需恢复");
                            b.put("ownerUserId",owner.get().get("userId"));
                        }
                        b.put("assignmentMode",mode);
                        member(num(b.get("ownerUserId")),tenant,true);
                        if (!b.containsKey("jobRevision") || num(b.get("jobRevision"))!=num(job.get("revision"))) throw new ApiException(409,"职位已变更，请刷新后分配");
                    }
                    else if (s.jdbc().queryForObject("SELECT COUNT(*) FROM oa_recruit_application WHERE job_id=?",Long.class,jobId)>0) throw new ApiException(409,"已有招聘记录的职位请保留项目关联");
                } else throw new ApiException(400,"无效职位操作");
                b.put("reason",limited(b.get("reason"),2000,"关联或分配说明"));
            }
            case "followup" -> {
                b.put("content",limited(b.get("content"),3000,"本次进展"));
                b.put("blocker",limited(b.get("blocker"),1000,"遇到的问题"));
                b.put("nextAction",limited(b.get("nextAction"),1000,"下一步安排"));
                b.put("nextDate",date(b.get("nextDate"),"下次跟进日期").toString());
            }
            case "service_followup" -> {
                if (!riskService(p)) throw new ApiException(409,"该项目不适用外包服务事项，请使用对应的项目操作");
                if(num(b.get("jobId"))>0) {
                    if(c.requestId()==0 && "paused".equals(p.get("status"))) throw new ApiException(409,"请先恢复项目再提交服务 JD 审批");
                    Map<String,Object> job=serviceJob(p,num(b.get("jobId")),true);
                    if(c.requestId()==0 && num(p.get("managerUserId"))!=actor && !scopes.resolve(actor).all()) throw new ApiException(403,"由项目负责人提交服务 JD 审批");
                    if(c.requestId()==0 && "running".equals(job.get("serviceWorkflowStatus"))) throw new ApiException(409,"该 JD 正在审批，请勿重复提交");
                    if(!"draft".equals(job.get("status"))) throw new ApiException(409,"该服务 JD 已生效或结束，不能重复提交");
                    if(num(job.get("revision"))!=num(b.get("jobRevision"))) throw new ApiException(409,"JD 已更新，请刷新后重新提交");
                    if(c.requestId()>0 && num(job.get("serviceWorkflowRequestId"))!=c.requestId()) throw new ApiException(409,"JD 的审批记录已变化");
                    b.putAll(s.object(job.get("serviceDetailsJson")));
                    b.put("jobTitle",job.get("title")); b.put("jobOwnerUserId",job.get("ownerUserId"));
                } else if(c.requestId()==0) throw new ApiException(409,"请先新建服务 JD，再从 JD 提交审批");
                b.put("socialInsurance",limited(b.get("socialInsurance"),4000,"社保购买说明"));
                b.put("housingFund",limited(b.get("housingFund"),4000,"公积金购买说明"));
                b.put("commercialInsurance",limited(b.get("commercialInsurance"),4000,"商保购买说明"));
                if (num(b.get("handlerUserId")) > 0) member(num(b.get("handlerUserId")),tenant,false);
            }
            case "status" -> {
                String next = text(b.get("status")), current = lifecycleStatus(p);
                if(FINISHED.contains(next) && s.jdbc().queryForObject("SELECT COUNT(*) FROM oa_project_service_form WHERE project_id=? AND status IN ('draft','approving','rejected','active')",Long.class,p.get("id"))>0)
                    throw new ApiException(409,"本项目仍有未完成的服务表单，请先处理审批和服务办理再结案");
                b.put("reason",limited(b.get("reason"),2000,"状态变更说明"));
                boolean valid = "paused".equals(next) && Set.of("pending","active","guarantee").contains(current)
                        || "resume".equals(next) && "paused".equals(current)
                        || "guarantee".equals(next) && "active".equals(current)
                        || "completed".equals(next) && Set.of("active","guarantee").contains(current)
                        || "cancelled".equals(next);
                if (!valid) throw new ApiException(409,"当前状态不允许此操作");
                List<Map<String,Object>> jobs = jobs(num(p.get("id")));
                if(!recruitmentProject(p) && "guarantee".equals(next)) throw new ApiException(409,"不招聘的服务项目不进入候选人保证期");
                if(riskService(p) && FINISHED.contains(next) && jobs.stream().anyMatch(j -> "running".equals(j.get("serviceWorkflowStatus")))) throw new ApiException(409,"请先处理 JD 审批");
                if (recruitmentProject(p) && Set.of("guarantee","completed").contains(next) && (jobs.isEmpty() || jobs.stream().anyMatch(j -> !Set.of("closed","deleted").contains(text(j.get("status"))) && num(j.get("hired"))<num(j.get("headcount"))))) throw new ApiException(409,"请先完成招聘目标，或核实并关闭不再招聘的职位");
                if (FINISHED.contains(next) && jobs.stream().anyMatch(j -> num(j.get("activeCandidates"))>0 || num(j.get("openExceptions"))>0 || !Set.of("completed","closed","deleted").contains(text(j.get("status"))))) throw new ApiException(409,riskService(p) ? "仍有未完成的服务 JD，请先完成办理后结案" : "仍有进行中职位、候选人保证期或未处理异常，请先完成或关闭后结案");
                if ("resume".equals(next)) deliverable(num(p.get("contractId")),tenant);
            }
            default -> throw new ApiException(400,"不支持的项目操作");
        }
        b.put("deliveryProject",true);
        List<Map<String,Object>> display = new ArrayList<>();
        display.add(Map.of("label","项目名称","value",p == null ? b.get("name") : p.get("name")));
        Map<String,Object> contractInfo = s.one("SELECT c.name,m.name AS customer_name FROM oa_crm_contract c JOIN oa_merchant m ON m.id=c.customer_id WHERE c.id=? AND c.tenant_id=?",b.get("contractId"),tenant);
        display.add(Map.of("label","客户","value",contractInfo.get("customerName")));
        display.add(Map.of("label","合同","value",contractInfo.get("name")));
        if(Set.of("add","edit").contains(action)&&b.containsKey("_projectServices")) {
            var settings=s.object(b.get("_projectServices"));var config=s.object(settings.get("serviceConfig"));
            display.add(Map.of("label","招聘交付","value",Boolean.TRUE.equals(config.get("recruitmentRequired"))?"需要招聘":"客户提供人员／不招聘"));
            var services=new ArrayList<String>();
            for(var field:Map.of("payrollService","代发工资","socialInsuranceService","代缴社保","housingFundService","代缴公积金","commercialInsuranceService","商业保险").entrySet())if(Boolean.TRUE.equals(config.get(field.getKey())))services.add(field.getValue());
            display.add(Map.of("label","项目服务内容","value",services.isEmpty()?"未勾选附加服务":String.join("、",services)));
            display.add(Map.of("label","服务费规则","value",text(settings.get("serviceFeeRule")).isBlank()?"未选择":dictionaryLabel("ServiceFeeRules",text(settings.get("serviceFeeRule")))));
            if(config.containsKey("managementFeeUnit"))display.add(Map.of("label","计量单位","value",dictionaryLabel("FeeJldw",text(config.get("managementFeeUnit")))));
            display.add(Map.of("label","服务费比例（%）","value",config.getOrDefault("serviceFeePercent",0)));
            display.add(Map.of("label","招聘保证期（天）","value",config.getOrDefault("guaranteeDays",0)));
        }
        if (b.get("targetDate") != null) display.add(Map.of("label","交付期限","value",b.get("targetDate")));
        if (b.get("managerUserId") != null) display.add(Map.of("label","项目经理","value",member(num(b.get("managerUserId")),tenant,false).get("nickName")));
        if (b.get("ownerUserId") != null) display.add(Map.of("label","jobs".equals(action)?"职位负责人":"交付负责人","value",member(num(b.get("ownerUserId")),tenant,true).get("nickName")));
        if ("jobs".equals(action) && "assign".equals(text(b.get("operation")))) display.add(Map.of("label","分配方式","value","project".equals(b.get("assignmentMode"))?"恢复跟随项目":"单独指定负责人"));
        if ("assign".equals(action)) display.add(Map.of("label","协作人员","value",s.array(b.get("collaborators")).stream().map(user -> text(member(num(user),tenant,true).get("nickName"))).collect(Collectors.joining("、"))));
        for (String[] field : new String[][]{{"requirements","交付要求"},{"reason","操作说明"},{"content","本次进展"},{"blocker","遇到的问题"},{"nextAction","下一步安排"},{"nextDate","下次跟进日期"}})
            if (!text(b.get(field[0])).isBlank()) display.add(Map.of("label",field[1],"value",b.get(field[0])));
        if ("service_followup".equals(action)) {
            if(b.get("jobTitle")!=null) display.add(Map.of("label","服务 JD","value",b.get("jobTitle")));
            if(num(b.get("jobOwnerUserId"))>0) display.add(Map.of("label","职位负责人","value",member(num(b.get("jobOwnerUserId")),tenant,false).get("nickName")));
            display.add(Map.of("label","社保购买说明","value",text(b.get("socialInsurance"))));
            display.add(Map.of("label","公积金购买说明","value",text(b.get("housingFund"))));
            display.add(Map.of("label","商保购买说明","value",text(b.get("commercialInsurance"))));
        }
        if ("jobs".equals(action)) display.add(Map.of("label","职位","value",s.one("SELECT title FROM oa_recruit_job WHERE id=?",b.get("jobId")).get("title")));
        if ("status".equals(action)) display.add(Map.of("label","变更状态","value",Map.of("paused","暂停项目","resume","恢复项目","guarantee","转入保证期","completed","验收结案","cancelled","取消项目").get(text(b.get("status")))));
        b.put("_workflowDisplay",display);
    }
    public static String action(WorkflowActionContext c) {
        String code = c.handlerKey().substring("delivery.project.".length());
        String expected = switch(code) { case "jobs" -> "link"; case "unlink_job" -> "unlink"; case "assign_job" -> "assign"; default -> ""; };
        if (!expected.isEmpty()) {
            String supplied = text(c.payload().get("operation"));
            boolean historic = c.moduleId() == LEDGER && c.requestId() > 0 && "jobs".equals(code);
            if (!supplied.isBlank() && !expected.equals(supplied) && !historic) throw new ApiException(403,"职位操作与按钮权限不匹配");
            if (!historic || supplied.isBlank()) c.payload().put("operation",expected);
            return "jobs";
        }
        return code;
    }
    public void validateApprovalFields(WorkflowActionContext c, Map<String,Object> fields, Long operatorId) {
        if (c.moduleId() != LEDGER || !"service_followup".equals(c.actionCode())
                || !"delivery.project.service_followup".equals(c.handlerKey())
                || !fields.keySet().equals(Set.of("handlerUserId")))
            throw new ApiException(403,"当前审批节点不允许修改办事负责人");
        long assignee = num(fields.get("handlerUserId"));
        if (assignee <= 0) throw new ApiException(400,"请选择办事负责人");
        member(assignee,actorTenant(actor(c)),false);
    }
    @Transactional
    public void submitted(WorkflowActionContext c) {
        if ("service_followup".equals(action(c)) && num(c.payload().get("formId"))>0) {workforce.getObject().formSubmitted(c);return;}
        if("service_followup".equals(action(c)) && num(c.payload().get("jobId"))>0) {
            s.jdbc().update("UPDATE oa_recruit_job SET service_workflow_request_id=?,demand_status='pending' WHERE id=?",c.requestId(),num(c.payload().get("jobId")));
        } else if (!"add".equals(action(c))) s.jdbc().update("UPDATE oa_delivery_project SET workflow_request_id=? WHERE id=?",c.requestId(),num(c.payload().get("projectId")));
    }
    @Transactional
    public void withdrawn(WorkflowActionContext c,String reason) {
        if (num(c.payload().get("formId"))>0) {workforce.getObject().formRejected(c);return;}
        serviceJobState(c,"withdrawn");
        long id=num(c.payload().get("projectId"));
        int changed=s.jdbc().update("UPDATE oa_delivery_project SET workflow_request_id=NULL,revision=revision+1,update_time=CURRENT_TIMESTAMP WHERE id=? AND workflow_request_id=?",id,c.requestId());
        if(changed==1)s.jdbc().update("INSERT INTO oa_delivery_project_event(project_id,event_type,content,payload_json,operator_id) VALUES(?,'withdraw',?,?,?)",
                id,"撤回项目审批："+limited(reason,2000,"撤回原因"),s.json(Map.of("requestId",c.requestId())),AuthContext.userId());
    }
    public void serviceJobState(WorkflowActionContext c,String state) {
        if (num(c.payload().get("formId"))>0) {workforce.getObject().formRejected(c);return;}
        if("service_followup".equals(action(c)) && num(c.payload().get("jobId"))>0 && Set.of("rejected","withdrawn").contains(state))
            s.jdbc().update("UPDATE oa_recruit_job SET demand_status=?,revision=revision+1,update_time=CURRENT_TIMESTAMP WHERE id=? AND service_workflow_request_id=? AND status='draft' AND demand_status='pending'",state,num(c.payload().get("jobId")),c.requestId());
    }
    @Transactional
    public Object execute(WorkflowActionContext c) {
        if ("service_followup".equals(action(c)) && num(c.payload().get("formId"))>0) return workforce.getObject().formApproved(c);
        validate(c);
        Map<String,Object> b = c.payload(); long actor = actor(c), tenant = actorTenant(actor), id = num(b.get("projectId"));
        String action = action(c);
        if ("add".equals(action)) {
            id = s.insert("INSERT INTO oa_delivery_project(tenant_id,customer_id,contract_id,code,name,manager_user_id,target_date,requirements,create_by,service_type) VALUES(?,?,?,?,?,?,?,?,?,?)",tenant,b.get("customerId"),b.get("contractId"),"PRJ-"+UUID.randomUUID().toString().substring(0,12).toUpperCase(Locale.ROOT),b.get("name"),b.get("managerUserId"),b.get("targetDate"),b.get("requirements"),actor,b.get("serviceType"));
            s.jdbc().update("UPDATE oa_todo SET status='done' WHERE tenant_id=? AND business_type='deliveryProjectSetup' AND business_id=?",tenant,b.get("contractId"));
            if(b.containsKey("_projectServices"))projectConfiguration.save(id,s.object(b.get("_projectServices")));
            if(num(b.get("handoverId"))>0)projectSpace.getObject().associateSubmittedHandover(id,num(b.get("handoverId")),num(b.get("contractId")),num(b.get("managerUserId")));
            Map<String,Object> created=raw(id,tenant,false);
            if(!recruitmentProject(created)) s.jdbc().update("UPDATE oa_delivery_project SET status='active' WHERE id=?",id);
        } else if ("edit".equals(action)) {
            s.jdbc().update("UPDATE oa_delivery_project SET name=?,manager_user_id=?,target_date=?,requirements=? WHERE id=?",b.get("name"),b.get("managerUserId"),b.get("targetDate"),b.get("requirements"),id);
            if(b.containsKey("serviceType")){
                var locked=s.jdbc().queryForObject("SELECT COUNT(*) FROM oa_project_handover WHERE project_id=? AND status IN ('confirmed','submitted','approving')",Long.class,id);
                if(locked>0&&!text(b.get("serviceType")).equals(text(raw(id,tenant,false).get("serviceType"))))throw new ApiException(409,"交接已提交，调整服务类型请在项目空间发起变更");
                s.jdbc().update("UPDATE oa_delivery_project SET service_type=? WHERE id=?",b.get("serviceType"),id);
            }
            if(b.containsKey("_projectServices"))projectConfiguration.save(id,s.object(b.get("_projectServices")));
            Map<String,Object> edited=raw(id,tenant,false);
            if(!recruitmentProject(edited)&&"unassigned".equals(edited.get("status"))&&num(edited.get("managerUserId"))>0) s.jdbc().update("UPDATE oa_delivery_project SET status='active' WHERE id=?",id);
        } else if ("assign".equals(action)) {
            List<Map<String,Object>> previous = members(id);
            b.put("previousMembers",previous);
            long owner = num(b.get("ownerUserId"));
            boolean sameOwner = previous.stream().anyMatch(m -> "owner".equals(m.get("memberRole")) && num(m.get("userId")) == owner);
            s.jdbc().update("DELETE FROM oa_delivery_project_member WHERE project_id=?",id);
            s.jdbc().update("INSERT INTO oa_delivery_project_member(project_id,user_id,member_role,accepted_at) VALUES(?,?,'owner',?)",id,owner,sameOwner?previous.stream().filter(m -> num(m.get("userId")) == owner).findFirst().get().get("acceptedAt"):null);
            for (Object user : s.array(b.get("collaborators"))) s.jdbc().update("INSERT INTO oa_delivery_project_member(project_id,user_id,member_role) VALUES(?,?,'collaborator')",id,num(user));
            if (!sameOwner || "unassigned".equals(raw(id,tenant,false).get("status"))) s.jdbc().update("UPDATE oa_delivery_project SET previous_status=CASE WHEN status='guarantee' THEN 'guarantee' ELSE NULL END,status='pending' WHERE id=?",id);
            synchronizeJobAccess(id,actor);
            s.jdbc().update("UPDATE oa_todo SET status='cancelled' WHERE business_type='deliveryProject' AND business_id=? AND status='todo'",id);
            if ("pending".equals(raw(id,tenant,false).get("status"))) s.jdbc().update("INSERT INTO oa_todo(tenant_id,user_id,title,business_type,business_id,task_id,status) VALUES(?,?,?,'deliveryProject',?,?,'todo')",tenant,owner,"项目待接单："+text(raw(id,tenant,false).get("name")).substring(0,Math.min(180,text(raw(id,tenant,false).get("name")).length())),id,"delivery-"+UUID.randomUUID());
        } else if ("service_followup".equals(action)) {
            long handler = num(b.get("handlerUserId"));
            if(handler>0) { Map<String,Object> assigned=member(handler,tenant,false);b.put("handlerUserName",assigned.get("nickName")); }
            long jobId=num(b.get("jobId"));
            if(jobId>0) {
                s.jdbc().update("UPDATE oa_recruit_job SET handler_user_id=?,status='active',demand_status='approved',revision=revision+1,update_time=CURRENT_TIMESTAMP WHERE id=?",handler>0?handler:null,jobId);
                s.jdbc().update("UPDATE oa_delivery_project SET status='active' WHERE id=? AND status='unassigned'",id);
            }
            String taskId = jobId>0 ? "delivery-service-job-"+jobId : "delivery-followup-" + UUID.randomUUID();
            String title = "项目待办理：" + text(raw(id,tenant,false).get("name"))+(jobId>0?" · "+text(b.get("jobTitle")):"");
            if(handler>0) s.jdbc().update("INSERT INTO oa_todo(tenant_id,user_id,title,business_type,business_id,task_id,status) VALUES(?,?,?,'deliveryProjectFollowup',?,?,'todo')",tenant,handler,title.substring(0,Math.min(200,title.length())),id,taskId);
        } else if ("accept".equals(action)) {
            s.jdbc().update("UPDATE oa_delivery_project SET status=COALESCE(previous_status,'active'),previous_status=NULL WHERE id=?",id);
            s.jdbc().update("UPDATE oa_delivery_project_member SET accepted_at=CURRENT_TIMESTAMP WHERE project_id=? AND user_id=? AND member_role='owner'",id,actor);
            s.jdbc().update("UPDATE oa_todo SET status='done' WHERE business_type='deliveryProject' AND business_id=? AND status='todo'",id);
        } else if ("jobs".equals(action)) {
            long job = num(b.get("jobId"));
            switch(text(b.get("operation"))) {
                case "link" -> { s.jdbc().update("INSERT INTO oa_delivery_project_job(project_id,job_id) VALUES(?,?)",id,job); synchronizeJobAccess(id,actor);for(long application:s.jdbc().queryForList("SELECT id FROM oa_recruit_application WHERE job_id=? AND actual_entry_date IS NOT NULL",Long.class,job))recruitmentRoster.getObject().confirmedEntry(application); }
                case "unlink" -> s.jdbc().update("DELETE FROM oa_delivery_project_job WHERE project_id=? AND job_id=?",id,job);
                case "assign" -> {
                    boolean follows = "project".equals(b.get("assignmentMode"));
                    s.jdbc().update("UPDATE oa_delivery_project_job SET custom_assignment=? WHERE project_id=? AND job_id=?",follows?0:1,id,job);
                    if (follows) synchronizeJobAccess(id,actor,job);
                    else {
                        List<Long> collaborators = members(id).stream().map(m -> num(m.get("userId"))).filter(user -> user!=num(b.get("ownerUserId"))).distinct().toList();
                        s.jdbc().update("UPDATE oa_recruit_job SET owner_user_id=?,collaborators_json=?,revision=revision+1,update_time=CURRENT_TIMESTAMP WHERE id=?",b.get("ownerUserId"),s.json(collaborators),job);
                        s.eventAs("job",job,"assign","项目内单独指定职位负责人；"+text(b.get("reason")),Map.of("projectId",id,"ownerUserId",b.get("ownerUserId")),actor);
                    }
                    b.putIfAbsent("reason",follows?"职位恢复跟随项目":"单独指定职位负责人");
                }
            }
        } else if ("status".equals(action)) {
            Map<String,Object> p = raw(id,tenant,false); String next = text(b.get("status"));
            if ("paused".equals(next)) s.jdbc().update("UPDATE oa_delivery_project SET previous_status=status,status='paused' WHERE id=?",id);
            else s.jdbc().update("UPDATE oa_delivery_project SET status=?,previous_status=NULL WHERE id=?","resume".equals(next)?p.get("previousStatus"):next,id);
            if (FINISHED.contains(next) || "paused".equals(next)) s.jdbc().update("UPDATE oa_todo SET status='cancelled' WHERE business_type='deliveryProject' AND business_id=? AND status='todo'",id);
            if ("resume".equals(next) && "pending".equals(p.get("previousStatus"))) {
                Object owner = members(id).stream().filter(m -> "owner".equals(m.get("memberRole"))).findFirst().get().get("userId");
                s.jdbc().update("INSERT INTO oa_todo(tenant_id,user_id,title,business_type,business_id,task_id,status) VALUES(?,?,?,'deliveryProject',?,?,'todo')",tenant,owner,"项目恢复待接单："+text(p.get("name")).substring(0,Math.min(170,text(p.get("name")).length())),id,"delivery-"+UUID.randomUUID());
            }
        }
        s.jdbc().update("UPDATE oa_delivery_project SET revision=revision+1,update_time=CURRENT_TIMESTAMP WHERE id=?",id);
        String content = "followup".equals(action) ? text(b.get("content"))
                : "service_followup".equals(action) ? (c.requestId()>0?"服务事项审批通过":"服务事项已提交生效")+(num(b.get("handlerUserId"))>0?"，办事负责人为"+text(b.get("handlerUserName")):"，未指定办事负责人")
                : text(b.getOrDefault("reason", "add".equals(action)?"新建项目":"accept".equals(action)?"确认接单":"修改项目信息"));
        s.jdbc().update("INSERT INTO oa_delivery_project_event(project_id,event_type,content,payload_json,operator_id) VALUES(?,?,?,?,?)",id,action,content,s.json(b),actor);
        return Map.of("id",id,"projectId",id);
    }
    private void synchronizeJobAccess(long id,long actor) {
        synchronizeJobAccess(id,actor,0);
    }
    private void synchronizeJobAccess(long id,long actor,long onlyJob) {
        List<Map<String,Object>> members = members(id);
        Optional<Map<String,Object>> owner = members.stream().filter(m -> "owner".equals(m.get("memberRole"))).findFirst();
        if (owner.isEmpty()) return;
        for (Map<String,Object> job : jobs(id)) {
            if (onlyJob>0 && num(job.get("id"))!=onlyJob) continue;
            if (num(job.get("customAssignment")) != 0 || Set.of("closed","completed","deleted").contains(text(job.get("status")))) continue;
            s.unlocked("job",num(job.get("id")));
            List<Long> collaborators = members.stream().map(m -> num(m.get("userId"))).filter(user -> user!=num(owner.get().get("userId"))).distinct().toList();
            s.jdbc().update("UPDATE oa_recruit_job SET owner_user_id=?,collaborators_json=?,revision=revision+1,update_time=CURRENT_TIMESTAMP WHERE id=?",owner.get().get("userId"),s.json(collaborators),job.get("id"));
            s.eventAs("job",num(job.get("id")),"assign","随交付项目更新负责人及协作人员",Map.of("projectId",id,"previousOwnerUserId",job.get("ownerUserId"),"ownerUserId",owner.get().get("userId")),actor);
        }
    }
}
