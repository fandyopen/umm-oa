package com.seal.oa.delivery;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.seal.oa.system.*;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import java.util.*;

/** Shared identity-based project relations. Page access never grants financial or write actions. */
@Service
public class ProjectParticipationService {
    public static final long DELIVERY=341305, CUSTOMER=341208, RECRUITMENT=341307;
    public static final Map<String,String> LABELS=Map.of("sales","销售负责人","manager","项目负责人","owner","交付负责人","handler","办事负责人","collaborator","协作人员","jobOwner","职位负责人","consultant","招聘顾问","creator","创建人");
    private final JdbcTemplate jdbc;
    private final ObjectMapper json;
    private final SystemService system;
    private final DataScopeService scopes;
    public ProjectParticipationService(JdbcTemplate jdbc,ObjectMapper json,SystemService system,DataScopeService scopes){this.jdbc=jdbc;this.json=json;this.system=system;this.scopes=scopes;}
    private long id(Object value){try{return Long.parseLong(String.valueOf(value));}catch(Exception e){return 0;}}
    public boolean personalAccess(long user){return List.of(DELIVERY,CUSTOMER,RECRUITMENT,341802L,341207L,341804L,341306L,ProjectSpacePermissions.MODULE).stream().anyMatch(module->system.hasModuleAccess(user,module));}
    private void add(Map<Long,Map<Long,Set<String>>> out,long project,long user,String role,Set<Long> subjects){
        if(user>0&&(subjects==null||subjects.contains(user)))out.computeIfAbsent(project,k->new LinkedHashMap<>()).computeIfAbsent(user,k->new LinkedHashSet<>()).add(role);
    }
    public Map<Long,Map<Long,Set<String>>> relations(Collection<Long> ids,long tenant,Set<Long> subjects){
        var out=new LinkedHashMap<Long,Map<Long,Set<String>>>();if(ids.isEmpty())return out;
        // Projects are selected by tenant before relation expansion; joined tables are checked again.
        String selected=String.join(",",Collections.nCopies(ids.size(),"?"));var args=new ArrayList<Object>();args.add(tenant);args.addAll(ids);
        for(var p:jdbc.queryForList("SELECT p.id,p.manager_user_id,p.handler_user_id,p.create_by,m.owner_user_id FROM oa_delivery_project p JOIN oa_merchant m ON m.id=p.customer_id AND m.tenant_id=p.tenant_id WHERE p.tenant_id=? AND p.deleted=0 AND p.id IN ("+selected+")",args.toArray())){
            long project=id(p.get("id"));out.put(project,new LinkedHashMap<>());
            add(out,project,id(p.get("owner_user_id")),"sales",subjects);add(out,project,id(p.get("manager_user_id")),"manager",subjects);
            add(out,project,id(p.get("handler_user_id")),"handler",subjects);add(out,project,id(p.get("create_by")),"creator",subjects);
        }
        for(var m:jdbc.queryForList("SELECT pm.project_id,pm.user_id,pm.member_role FROM oa_delivery_project_member pm JOIN oa_delivery_project p ON p.id=pm.project_id WHERE p.tenant_id=? AND p.deleted=0 AND p.id IN ("+selected+")",args.toArray()))
            if(out.containsKey(id(m.get("project_id"))))add(out,id(m.get("project_id")),id(m.get("user_id")),"owner".equals(m.get("member_role"))?"owner":"collaborator",subjects);
        for(var j:jdbc.queryForList("SELECT pj.project_id,j.owner_user_id,j.handler_user_id,j.collaborators_json FROM oa_delivery_project_job pj JOIN oa_delivery_project p ON p.id=pj.project_id JOIN oa_recruit_job j ON j.id=pj.job_id AND j.tenant_id=p.tenant_id WHERE p.tenant_id=? AND p.deleted=0 AND j.status<>'deleted' AND p.id IN ("+selected+")",args.toArray())){
            long project=id(j.get("project_id"));if(!out.containsKey(project))continue;
            add(out,project,id(j.get("owner_user_id")),"jobOwner",subjects);add(out,project,id(j.get("handler_user_id")),"handler",subjects);
            try{var collaborators=json.readValue(String.valueOf(j.get("collaborators_json")),List.class);if(collaborators!=null)for(Object user:collaborators)add(out,project,id(user),"collaborator",subjects);}catch(com.fasterxml.jackson.core.JsonProcessingException ignored){}
        }
        for(var f:jdbc.queryForList("SELECT f.project_id,f.handler_user_id FROM oa_project_service_form f JOIN oa_delivery_project p ON p.id=f.project_id WHERE p.tenant_id=? AND p.deleted=0 AND f.status IN ('active','completed') AND p.id IN ("+selected+")",args.toArray()))
            if(out.containsKey(id(f.get("project_id"))))add(out,id(f.get("project_id")),id(f.get("handler_user_id")),"handler",subjects);
        for(var a:jdbc.queryForList("SELECT pj.project_id,a.consultant_id FROM oa_recruit_application a JOIN oa_recruit_job j ON j.id=a.job_id AND j.tenant_id=a.tenant_id JOIN oa_delivery_project_job pj ON pj.job_id=j.id JOIN oa_delivery_project p ON p.id=pj.project_id AND p.tenant_id=a.tenant_id WHERE a.tenant_id=? AND p.deleted=0 AND j.status<>'deleted' AND j.job_kind='recruitment' AND p.id IN ("+selected+")",args.toArray()))
            if(out.containsKey(id(a.get("project_id"))))add(out,id(a.get("project_id")),id(a.get("consultant_id")),"consultant",subjects);
        return out;
    }
    public Set<String> roles(long project,long tenant,long user){return relations(List.of(project),tenant,Set.of(user)).getOrDefault(project,Map.of()).getOrDefault(user,Set.of());}
    public boolean related(long project,long tenant,long user){return !roles(project,tenant,user).isEmpty();}

    public List<Map<String,Object>> projectDepartmentMembers(){
        long actor=com.seal.oa.auth.AuthContext.userId(),tenant=system.requireCurrentUser().tenantId();
        var all=jdbc.queryForList("SELECT dept_id,parent_id FROM sys_dept WHERE tenant_id=? AND status='0' AND del_flag='0' AND COALESCE(dept_type,'internal')='internal'",tenant);
        var ids=new HashSet<Long>();if(all.stream().anyMatch(d->id(d.get("dept_id"))==330))ids.add(330L);
        boolean added;do{added=false;for(var d:all)if(ids.contains(id(d.get("parent_id"))))added|=ids.add(id(d.get("dept_id")));}while(added);
        return com.seal.oa.common.JdbcMaps.camelCase(jdbc.queryForList("SELECT u.user_id,u.nick_name AS user_name,u.dept_id,d.dept_name FROM sys_user u JOIN sys_dept d ON d.dept_id=u.dept_id AND d.tenant_id=u.tenant_id LEFT JOIN oa_hr_employee e ON e.user_id=u.user_id WHERE u.tenant_id=? AND u.status='0' AND u.del_flag='0' AND (e.employment_status IS NULL OR e.employment_status<>'departed') AND "+MemberIdentity.internalCondition("u")+" ORDER BY u.user_id",tenant)).stream().filter(u->ids.contains(id(u.get("deptId")))&&scopes.canAccess(actor,u.get("deptId"),u.get("userId"))).toList();
    }
    public boolean projectDepartmentAccess(long project,long tenant,long actor){
        if(!system.hasModuleAction(actor,341802,"view_department"))return false;
        var roles=relations(List.of(project),tenant,null).getOrDefault(project,Map.of());
        return projectDepartmentMembers().stream().anyMatch(m->roles.getOrDefault(id(m.get("userId")),Set.of()).stream().anyMatch(r->!Set.of("sales","creator").contains(r)));
    }
    /** Department-board drill-through follows the board's existing department ID and data scope. */
    public boolean departmentAccess(long project,long tenant,long actor){
        var relations=relations(List.of(project),tenant,null).getOrDefault(project,Map.of());if(relations.isEmpty())return false;
        var scope=scopes.resolve(actor);
        var departments=jdbc.queryForList("SELECT dept_id,parent_id FROM sys_dept WHERE tenant_id=? AND status='0' AND del_flag='0' AND COALESCE(dept_type,'internal')='internal'",tenant);
        for(long[] spec:new long[][]{{341112,326},{341805,330},{341304,335}}){
            if(spec[0]==341805 ? !system.hasModuleAction(actor,341802,"view_department") : !system.hasModuleAccess(actor,spec[0]))continue;
            var permitted=new HashSet<Long>();if(departments.stream().anyMatch(d->id(d.get("dept_id"))==spec[1]))permitted.add(spec[1]);
            boolean changed;do{changed=false;for(var d:departments)if(permitted.contains(id(d.get("parent_id"))))changed|=permitted.add(id(d.get("dept_id")));}while(changed);
            for(var u:jdbc.queryForList("SELECT user_id,dept_id FROM sys_user WHERE NOT EXISTS(SELECT 1 FROM oa_hr_employee e WHERE e.user_id=sys_user.user_id AND e.employment_status='departed') AND tenant_id=? AND status='0' AND del_flag='0' AND "+MemberIdentity.internalCondition("sys_user"),tenant)){
                long user=id(u.get("user_id")),dept=id(u.get("dept_id"));if(!permitted.contains(dept)||scope.selfOnly()&&user!=actor||!scope.all()&&!scope.selfOnly()&&!scope.deptIds().contains(dept))continue;
                var roles=relations.getOrDefault(user,Set.of());
                if(spec[0]==341112?roles.contains("sales"):roles.stream().anyMatch(r->!Set.of("sales","creator").contains(r)))return true;
            }
        }return false;
    }
}
