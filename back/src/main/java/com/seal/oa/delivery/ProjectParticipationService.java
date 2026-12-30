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
        return new BusinessDepartments(jdbc,tenant).members(BusinessDepartments.Area.DELIVERY,actor,scopes.resolve(actor));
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
        var business=new BusinessDepartments(jdbc,tenant);
        for(var area:BusinessDepartments.Area.values()){
            boolean allowed=switch(area){
                case CUSTOMER -> system.hasModuleAccess(actor,341112);
                case DELIVERY -> system.hasModuleAction(actor,341802,"view_department");
                case RECRUITMENT -> system.hasModuleAccess(actor,341304);
            };
            if(!allowed)continue;
            for(var member:business.members(area,actor,scope)){
                var roles=relations.getOrDefault(id(member.get("userId")),Set.of());
                if(area==BusinessDepartments.Area.CUSTOMER ? roles.contains("sales")
                        : roles.stream().anyMatch(r->!Set.of("sales","creator").contains(r)))return true;
            }
        }return false;
    }
}
