package com.seal.oa.delivery;

import com.seal.oa.common.ApiException;
import com.seal.oa.system.DataScopeService;
import com.seal.oa.system.ProjectSpacePermissions;
import com.seal.oa.system.SystemService;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import java.util.Map;
import java.util.Set;

import static com.seal.oa.recruitment.RecruitmentService.num;

/** Project duties constrain space operations independently of a role's company-wide data scope. */
@Service
public class ProjectSpaceAccessService {
    private final SystemService system;
    private final DataScopeService scopes;
    private final ProjectParticipationService participation;
    private final JdbcTemplate jdbc;
    public ProjectSpaceAccessService(SystemService system, DataScopeService scopes, ProjectParticipationService participation, JdbcTemplate jdbc) {
        this.system=system; this.scopes=scopes; this.participation=participation; this.jdbc=jdbc;
    }

    public boolean overview(Map<String,Object> p,long user) {
        if(system.isUnrestricted(user))return true;
        if(!system.hasModuleAccess(user,341802))return false;
        if(system.hasModuleAction(user,341802,"view_department")&&participation.projectDepartmentAccess(num(p.get("id")),num(p.get("tenantId")),user))return true;
        if(!system.hasModuleAction(user,341802,"view_projects"))return false;
        Object dept=p.get("managerDeptId");
        if(dept==null)dept=jdbc.queryForList("SELECT dept_id FROM sys_user WHERE user_id=?",Long.class,p.get("managerUserId")).stream().findFirst().orElse(0L);
        return scopes.canAccess(user,dept,p.get("managerUserId"));
    }

    public boolean responsible(Map<String,Object> p,long user) {
        if(system.isUnrestricted(user))return true;
        if(!participation.personalAccess(user))return false;
        return num(p.get("managerUserId"))==user||num(p.get("handlerUserId"))==user
                ||participation.roles(num(p.get("id")),num(p.get("tenantId")),user).contains("handler");
    }

    public boolean canOperate(Map<String,Object> p,long user,String action) {
        if(!system.hasModuleAction(user,ProjectSpacePermissions.ACTION_MODULE,action))return false;
        if(system.isUnrestricted(user))return true;
        if("space_members".equals(action))return participation.personalAccess(user)&&num(p.get("managerUserId"))==user;
        if(overview(p,user)||responsible(p,user))return true;
        Set<String> roles=participation.roles(num(p.get("id")),num(p.get("tenantId")),user);
        if(!participation.personalAccess(user))return false;
        if("space_files".equals(action)||"space_events".equals(action))return !roles.isEmpty();
        return Set.of("accept","jobs","unlink_job","assign_job").contains(action)&&roles.contains("owner");
    }

    public void requireOperation(Map<String,Object> p,long user,String action) {
        if(!canOperate(p,user,action))throw new ApiException(403,"没有该项目的空间操作权限，请核对项目职责和操作授权");
    }

    public void requireRead(Map<String,Object> p,long user) {
        long project=num(p.get("id")),tenant=num(p.get("tenantId"));
        if(!overview(p,user)&&!(participation.personalAccess(user)&&participation.related(project,tenant,user))&&!participation.departmentAccess(project,tenant,user))
            throw new ApiException(403,"只能查看本人关联或部门授权的项目空间");
    }

    /** A view grant gives related people read access only, never project duties or mutations. */
    public boolean canView(Map<String,Object> p,long user,String view) {
        try { requireRead(p,user); } catch(ApiException ex) { if(ex.code()==403)return false; throw ex; }
        if(system.isUnrestricted(user)||system.hasModuleAction(user,341802,view))return true;
        // Existing operators retain the minimum reading needed for their granted project duty.
        return switch(view) {
            case "view_space" -> ProjectSpacePermissions.VIEWS.keySet().stream().anyMatch(code->system.hasModuleAction(user,341802,code))
                    ||ProjectSpacePermissions.ACTIONS.stream().filter(code->!code.startsWith("view_")).anyMatch(code->canOperate(p,user,code));
            case "view_handover" -> canOperate(p,user,"launch_submit")||canOperate(p,user,"handover_save")||canOperate(p,user,"handover_submit");
            case "view_workforce" -> (responsible(p,user)||overview(p,user)||payrollReviewer(p,user))
                    && (system.hasModuleAction(user,341802,"workforce")||system.hasModuleAction(user,341802,"payroll_source"));
            case "view_payroll" -> canOperate(p,user,"payroll_source")||payrollReviewer(p,user);
            case "view_jobs" -> canOperate(p,user,"jobs")||canOperate(p,user,"accept");
            case "view_monthly" -> canOperate(p,user,"monthly_manage")||canOperate(p,user,"month_complete");
            case "view_files" -> canOperate(p,user,"space_files");
            case "view_events" -> canOperate(p,user,"space_events");
            case "view_members" -> canOperate(p,user,"space_members");
            case "view_pipeline" -> system.hasModuleAccess(user,341303);
            default -> false;
        };
    }

    public void requireView(Map<String,Object> p,long user,String view) {
        if(!canView(p,user,view))throw new ApiException(403,"没有该项目资料的查看权限");
    }

    public boolean payrollReviewer(Map<String,Object> p,long user) {
        return system.hasModuleAction(user,341005,"generate")&&scopes.canAccess(user,p.get("managerDeptId"),p.get("managerUserId"));
    }
}
