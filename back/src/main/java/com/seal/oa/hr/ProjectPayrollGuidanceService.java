package com.seal.oa.hr;

import com.seal.oa.auth.AuthContext;
import com.seal.oa.common.ApiException;
import com.seal.oa.delivery.DeliveryProjectService;
import com.seal.oa.delivery.ProjectMonthlySequenceService;
import com.seal.oa.delivery.ProjectServiceConfiguration;
import org.springframework.stereotype.Service;
import java.time.YearMonth;
import java.util.*;
import static com.seal.oa.hr.HrData.*;

/** Read-only HR handoff guidance; payroll batches and project sources are never created by this query. */
@Service
public class ProjectPayrollGuidanceService {
    private final HrData d;
    private final DeliveryProjectService projects;
    private final ProjectServiceConfiguration settings;
    private final ProjectPayrollSourceService sources;
    private final ProjectWorkforceService legacy;
    private final ProjectMonthlySequenceService sequence;
    public ProjectPayrollGuidanceService(HrData d,DeliveryProjectService projects,ProjectServiceConfiguration settings,ProjectPayrollSourceService sources,ProjectWorkforceService legacy,ProjectMonthlySequenceService sequence){this.d=d;this.projects=projects;this.settings=settings;this.sources=sources;this.legacy=legacy;this.sequence=sequence;}

    public Map<String,Object> overview(String requested){
        d.require(PAYROLL,"generate");
        YearMonth month;try{month=requested==null||requested.isBlank()?YearMonth.now(java.time.ZoneId.of("Asia/Shanghai")):YearMonth.parse(requested);if(!month.toString().matches("[1-9][0-9]{3}-(0[1-9]|1[0-2])"))throw new Exception();}catch(Exception e){throw new ApiException(400,"请选择有效的工资月份");}
        String period=month.toString();long tenant=d.system.requireCurrentUser().tenantId(),actor=AuthContext.userId();
        var visible=new LinkedHashMap<Long,Map<String,Object>>();
        for(var p:d.rows("""
            SELECT p.id,p.tenant_id,p.name AS project_name,p.status AS project_status,p.contract_id,p.manager_user_id,
                   u.dept_id AS manager_dept_id,u.nick_name AS manager_name,dept.dept_name AS manager_dept_name,m.name AS customer_name,
                   c.status AS contract_status,c.effective_version
            FROM oa_delivery_project p JOIN oa_merchant m ON m.id=p.customer_id AND m.tenant_id=p.tenant_id
            JOIN oa_crm_contract c ON c.id=p.contract_id AND c.tenant_id=p.tenant_id
            LEFT JOIN sys_user u ON u.user_id=p.manager_user_id AND u.tenant_id=p.tenant_id
            LEFT JOIN sys_dept dept ON dept.dept_id=u.dept_id AND dept.tenant_id=p.tenant_id
            WHERE p.tenant_id=? AND p.deleted=0 AND (p.status IN ('active','unassigned','pending','guarantee')
                OR EXISTS(SELECT 1 FROM oa_project_payroll_source s WHERE s.project_id=p.id AND s.service_month=?)
                OR EXISTS(SELECT 1 FROM oa_project_service_form f WHERE f.project_id=p.id AND f.service_month=?))
            ORDER BY p.create_time DESC,p.id DESC
            """,tenant,period,period)){
            if(d.scope.canAccess(actor,p.get("managerDeptId"),p.get("managerUserId")))visible.put(id(p.get("id")),p);
        }
        var ready=new HashMap<String,Map<String,Object>>();
        for(var row:sources.sources())if(period.equals(row.get("serviceMonth")))ready.put("space:"+row.get("id"),row);
        for(var row:legacy.payrollSources())if(period.equals(row.get("serviceMonth")))ready.put("legacy:"+row.get("id"),row);
        var records=new HashMap<Long,List<Map<String,Object>>>();
        collect(records,visible,d.rows("SELECT s.*,b.status AS payroll_status FROM oa_project_payroll_source s JOIN oa_delivery_project p ON p.id=s.project_id LEFT JOIN oa_hr_payroll b ON b.id=s.payroll_id WHERE p.tenant_id=? AND s.service_month=? ORDER BY s.create_time DESC,s.id DESC",tenant,period),"space");
        collect(records,visible,d.rows("SELECT s.*,b.status AS payroll_status FROM oa_project_service_form s JOIN oa_delivery_project p ON p.id=s.project_id LEFT JOIN oa_hr_payroll b ON b.id=s.payroll_id WHERE p.tenant_id=? AND s.service_month=? AND (s.payroll_id IS NOT NULL OR s.status IN ('active','completed','draft','rejected','approving')) ORDER BY s.create_time DESC,s.id DESC",tenant,period),"legacy");
        var people=new HashMap<Long,Long>();
        for(var row:d.rows("SELECT a.project_id,COUNT(DISTINCT a.user_id) AS staff_count FROM oa_project_employee a JOIN oa_delivery_project p ON p.id=a.project_id JOIN sys_user u ON u.user_id=a.user_id AND u.tenant_id=p.tenant_id JOIN sys_dept dept ON dept.dept_id=u.dept_id AND dept.tenant_id=p.tenant_id WHERE p.tenant_id=? AND a.start_date<=? AND (a.end_date IS NULL OR a.end_date>=?) AND u.status='0' AND u.del_flag='0' AND dept.dept_type='outsourced' AND "+com.seal.oa.system.MemberIdentity.condition("u")+" GROUP BY a.project_id",tenant,month.atEndOfMonth(),month.atDay(1)))if(visible.containsKey(id(row.get("projectId"))))people.put(id(row.get("projectId")),id(row.get("staffCount")));
        var rows=new ArrayList<Map<String,Object>>();
        for(var p:visible.values()){
            long project=id(p.get("id"));var found=records.getOrDefault(project,List.of());
            if(found.isEmpty())rows.add(describe(p,null,ready,period,people.getOrDefault(project,0L)));
            else for(var source:found)rows.add(describe(p,source,ready,period,people.getOrDefault(project,0L)));
        }
        var summary=new LinkedHashMap<String,Object>();summary.put("readyCount",rows.stream().filter(r->"ready".equals(r.get("state"))).count());summary.put("generatedCount",rows.stream().filter(r->"generated".equals(r.get("state"))).count());summary.put("notRequiredCount",rows.stream().filter(r->"not_required".equals(r.get("state"))).count());summary.put("blockedCount",rows.stream().filter(r->!Set.of("ready","generated","not_required").contains(text(r.get("state")))).count());
        return Map.of("period",period,"rows",rows,"summary",summary,"scopeHint","仅显示当前账号有权查看的项目；若缺少应有项目，请核对工资管理的数据范围授权。");
    }
    private void collect(Map<Long,List<Map<String,Object>>> grouped,Map<Long,Map<String,Object>> visible,List<Map<String,Object>> records,String kind){
        for(var row:records){long project=id(row.get("projectId"));if(!visible.containsKey(project))continue;row.put("sourceKind",kind);grouped.computeIfAbsent(project,k->new ArrayList<>()).add(row);}
    }
    private Map<String,Object> describe(Map<String,Object> p,Map<String,Object> source,Map<String,Map<String,Object>> ready,String month,long staff){
        long project=id(p.get("id"));var row=new LinkedHashMap<String,Object>();
        row.put("projectId",project);row.put("projectName",p.get("projectName"));row.put("customerName",p.get("customerName"));row.put("serviceMonth",month);row.put("managerName",text(p.get("managerName")));row.put("managerDeptName",text(p.get("managerDeptName")));row.put("canGenerate",false);row.put("canReturn",false);row.put("payrollId",source==null?0:optionalId(source.get("payrollId")));row.put("canViewPayroll",false);row.put("staffCount",staff);
        String key=source==null?"project:"+project:source.get("sourceKind")+":"+source.get("id");row.put("key",key);row.put("id",source==null?0:source.get("id"));row.put("sourceKind",source==null?"space":source.get("sourceKind"));row.put("revision",source==null?0:source.get("revision"));row.put("createTime",source==null?null:source.get("createTime"));row.put("netAmount",null);
        if(source!=null&&optionalId(source.get("payrollId"))>0){
            String status=text(source.get("payrollStatus"));row.put("payrollStatus",status);row.put("canViewPayroll",!status.isBlank()&&d.allowed(PAYROLL,"access"));
            if(status.isBlank())state(row,"broken","资料关联待核对","关联的工资表已不存在，请联系人事管理员核对清理记录。","核对项目工资来源与历史记录","");
            else state(row,"generated","已生成工资","本月资料已生成工资批次 #"+source.get("payrollId")+"（"+payrollLabel(status)+"），因此不再列为待接收资料。",Set.of("draft","rejected").contains(status)?"直接查看已有工资表，核对工资与个税后提交审批。":"查看工资表，继续办理审批、发放或工资条。","");
            return navigation(row,p);
        }
        if(ready.containsKey(key)){row.put("netAmount",ready.get(key).get("netAmount"));row.put("canGenerate",true);row.put("canReturn","space".equals(row.get("sourceKind")));state(row,"ready","待人事接收","工资资料已移交，可以生成工资草稿。","生成后由人事核对，提交审批后交财务发放。","");return navigation(row,p);}
        var current=settings.snapshot(project,Map.of());var config=sources.config(project,Map.of("serviceConfig",d.object(current.get("serviceConfig"))));
        if(!Boolean.TRUE.equals(config.get("payrollService"))){state(row,"not_required","无需项目工资","该项目未包含代发工资服务。","内部员工工资及已批准提成请使用“生成工资草稿”。","");return navigation(row,p);}
        if(!Set.of("active","unassigned","pending","guarantee").contains(text(p.get("projectStatus")))||!"active".equals(p.get("contractStatus"))||optionalId(p.get("effectiveVersion"))==0){state(row,"inactive","项目暂不可办理","项目或合同已暂停、结束或尚未生效。","联系项目负责人核对履约状态及本月工资资料。","overview");return navigation(row,p);}
        if(Boolean.TRUE.equals(config.get("recruitmentRequired"))&&!"company".equals(config.get("employmentEmployer"))){state(row,"not_required","无需项目工资","该项目由客户聘用员工，不纳入本公司项目工资。","如实际由本公司代发，请项目负责人核对服务配置。","");return navigation(row,p);}
        if(staff==0){state(row,"missing_people","待录入项目人员","本月没有有效关联的项目外包员工。","到项目空间的人员台账录入或关联员工，核对本月在岗日期。","people");return navigation(row,p);}
        if(source==null){state(row,"missing_wages","待录入月度工资","项目已有员工，但尚未保存 "+month+" 工资资料。","到人员台账的月度工资区域录入并保存本月工资。","people");return navigation(row,p);}
        if("rejected".equals(source.get("status"))){state(row,"returned","待项目更正","人事已退回本月工资资料。","请项目负责人修改工资并重新提交人事核对。","people");return navigation(row,p);}
        String block=sequence.payrollBlock(project,id(p.get("tenantId")),month);
        if(!block.isBlank()){state(row,"awaiting_fulfillment","待完成月度履约",block,"到项目空间完成本月履约；工资资料准备好后会移交人事。","monthly");return navigation(row,p);}
        state(row,"awaiting_submission","待提交工资资料","本月工资资料尚未处于可接收状态。","到人员台账检查本月工资资料，并提交人事核对。","people");return navigation(row,p);
    }
    private Map<String,Object> navigation(Map<String,Object> row,Map<String,Object> p){
        String tab=text(row.get("nextTab"));boolean people="missing_people".equals(row.get("state"));
        String view="monthly".equals(tab)?"view_monthly":"people".equals(tab)?(people?"view_workforce":"view_payroll"):"view_space";
        row.put("canOpenProject",!tab.isBlank()&&projects.canSpaceView(p,"view_space")&&projects.canSpaceView(p,view));
        boolean manage=projects.canSpaceOperate(p,"monthly".equals(tab)?"month_complete":people?"workforce":"payroll_source");
        row.put("nextActionLabel","monthly".equals(tab)?(manage?"去完成月度履约":"查看月度履约"):people?(manage?"去录入项目人员":"查看项目人员"):"people".equals(tab)?(manage?"去完善项目工资资料":"查看项目工资资料"):"查看项目空间");
        row.put("canManageSource",manage);return row;
    }
    private void state(Map<String,Object> row,String state,String label,String reason,String next,String tab){row.put("state",state);row.put("stateLabel",label);row.put("reason",reason);row.put("nextStep",next);row.put("nextTab",tab);}
    private String payrollLabel(String status){return Map.of("draft","草稿","rejected","已退回","approving","审批中","approved","已批准","void","已作废").getOrDefault(status,status);}
}
