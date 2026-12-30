package com.seal.oa.oa;

import com.seal.oa.auth.AuthContext;
import com.seal.oa.common.ApiException;
import com.seal.oa.delivery.*;
import com.seal.oa.recruitment.RecruitmentService;
import com.seal.oa.system.SystemService;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import java.util.*;
import static com.seal.oa.recruitment.RecruitmentService.*;

/** A single authorized project collection drives operations, staff statistics and financial totals. */
@Service @Transactional(readOnly=true)
public class ProjectManagementWorkspaceService {
    @org.springframework.beans.factory.annotation.Autowired private ProjectSpaceAccessService spaceAccess;
    private final DeliveryProjectService projects;
    private final ProjectParticipationService participation;
    private final PersonalDashboardService financials;
    private final SystemService system;
    private final RecruitmentService db;
    private static final List<String> BUSINESS=List.of("settlementAmount","serviceFeeAmount","netReceivedAmount","refundedAmount","outstandingAmount","writeoffAmount","overdueAmount","signedAmount");
    private static final List<String> PROFIT=List.of("costAmount","grossMargin","grossMarginRate","costPending","costStatus","pendingCostCount","projectNetProfit","netProfitCommissionAmount","netProfitGrossMargin","netProfitPendingCount","netProfitStatus","netProfitFormula");
    private static final List<String> COMMISSION=List.of("accountedCommission","pendingApprovalCommission","payrollCommission","estimatedCommission","receivedCommission","commissionDetails");
    public ProjectManagementWorkspaceService(DeliveryProjectService projects,ProjectParticipationService participation,PersonalDashboardService financials,SystemService system,RecruitmentService db){this.projects=projects;this.participation=participation;this.financials=financials;this.system=system;this.db=db;}
    private boolean inDepartment(Map<String,Object> member,long dept){
        return num(member.get("deptId"))==dept || member.get("deptPath") instanceof List<?> path &&
                path.stream().anyMatch(d->d instanceof Map<?,?> part && num(part.get("id"))==dept);
    }
    private boolean action(String code){return system.hasModuleAction(AuthContext.userId(),341802,code);}
    private boolean related(Map<Long,Set<String>> relations,Set<Long> users){return users.stream().anyMatch(u->!relations.getOrDefault(u,Set.of()).isEmpty());}
    private Set<Long> ids(List<Map<String,Object>> members){var result=new LinkedHashSet<Long>();members.forEach(m->result.add(num(m.get("userId"))));return result;}
    private void copy(Map<String,Object> target,Map<String,Object> source,List<String> keys){for(String key:keys)if(source.containsKey(key))target.put(key,source.get(key));}
    public Map<String,Object> view(Map<String,String> query){
        long actor=AuthContext.userId(),tenant=system.requireCurrentUser().tenantId();
        if(!system.hasModuleAccess(actor,341802)||!action("view_projects")&&!action("view_department"))throw new ApiException(403,"没有项目列表或人员统计查看权限");
        for(String key:List.of("deptId","userId","customerId"))if(!text(query.get(key)).isBlank()&&!text(query.get(key)).matches("[1-9][0-9]*"))throw new ApiException(400,"筛选条件无效");
        String status=query.getOrDefault("status","active");if(!Set.of("all","draft","active","paused","completed","cancelled","manager_unassigned","unassigned","pending","guarantee").contains(status))throw new ApiException(400,"项目状态筛选无效");
        var members=participation.projectDepartmentMembers();
        var subjects=members.stream().filter(m->(text(query.get("deptId")).isBlank()||inDepartment(m,num(query.get("deptId"))))&&(text(query.get("userId")).isBlank()||num(query.get("userId"))==num(m.get("userId")))).toList();
        var baseQuery=new LinkedHashMap<>(query);for(String key:List.of("status","overdue","managerUnassigned","recruitmentStage","userId","mine","startMonth","endMonth"))baseQuery.remove(key);baseQuery.put("status","all");
        var all=projects.projects(baseQuery);var relations=participation.relations(all.stream().map(p->num(p.get("id"))).toList(),tenant,null);
        var selected=new LinkedHashMap<Long,Map<String,Object>>();boolean memberFilter=!text(query.get("deptId")).isBlank()||!text(query.get("userId")).isBlank();
        for(var p:all){long id=num(p.get("id"));var roles=relations.getOrDefault(id,Map.of());
            if(!text(query.get("customerId")).isBlank()&&num(query.get("customerId"))!=num(p.get("customerId")))continue;
            if(memberFilter&&!related(roles,ids(subjects))||"1".equals(query.get("mine"))&&roles.getOrDefault(actor,Set.of()).isEmpty())continue;
            var row=new LinkedHashMap<>(p);row.put("userRoles",roles);row.put("roleCodes",Set.of());selected.put(id,row);
        }
        boolean business=action("view_business"),commission=action("view_commission"),profit=business&&action("view_profit");
        var financeProjects=new LinkedHashMap<Long,Map<String,Object>>();
        // The old department report's financial scope is preserved for ordinary roles.
        var financialMembers=ids(members);
        if(business||commission)selected.forEach((id,p)->{if(system.isUnrestricted(actor)||financialMembers.stream().anyMatch(u->relations.getOrDefault(id,Map.of()).getOrDefault(u,Set.of()).stream().anyMatch(r->!Set.of("sales","creator").contains(r))))financeProjects.put(id,p);});
        var period=new LinkedHashMap<String,String>();for(String key:List.of("startMonth","endMonth"))if(query.containsKey(key))period.put(key,query.get(key));
        Map<String,Object> amounts=business||commission?financials.managementPortfolio(financeProjects,period,subjects):Map.of();
        var financialRows=new HashMap<Long,Map<String,Object>>();for(Object value:(List<?>)amounts.getOrDefault("rows",List.of())){var row=db.object(value);financialRows.put(num(row.get("id")),row);}
        var tableQuery=new LinkedHashMap<>(query);tableQuery.remove("userId");tableQuery.remove("mine");tableQuery.putIfAbsent("status","active");
        var rows=new ArrayList<Map<String,Object>>();for(var p:selected.values()){
            var amount=financialRows.getOrDefault(num(p.get("id")),Map.of());
            if(business)copy(p,amount,BUSINESS);if(profit)copy(p,amount,PROFIT);if(commission)copy(p,amount,COMMISSION);p.remove("userRoles");p.remove("roleCodes");
            if(projects.listMatches(p,tableQuery))rows.add(p);
        }
        var result=new LinkedHashMap<String,Object>(db.page(rows,query));
        @SuppressWarnings("unchecked")
        var pageRows=(List<Map<String,Object>>)result.get("rows");
        spaceAccess.addListNavigation(pageRows,actor,tenant);
        var projectSummary=projects.summarize(new ArrayList<>(selected.values()));
        projectSummary.putAll(projects.pendingHandoverSummary());
        result.put("summary",projectSummary);
        var summary=new LinkedHashMap<String,Object>();var financialSummary=db.object(amounts.get("summary"));if(business)copy(summary,financialSummary,BUSINESS);if(profit)copy(summary,financialSummary,PROFIT);if(commission)copy(summary,financialSummary,COMMISSION);summary.put("projectCount",selected.size());summary.put("businessProjectCount",financeProjects.size());result.put("businessSummary",summary);
        var financialPeople=new HashMap<Long,Map<String,Object>>();for(Object value:(List<?>)amounts.getOrDefault("people",List.of())){var row=db.object(value);financialPeople.put(num(row.get("userId")),row);}
        var people=new ArrayList<Map<String,Object>>();if(action("view_department"))for(var member:subjects){long user=num(member.get("userId"));var row=new LinkedHashMap<>(member);row.put("projectCount",selected.keySet().stream().filter(id->!relations.getOrDefault(id,Map.of()).getOrDefault(user,Set.of()).isEmpty()).count());var amount=financialPeople.getOrDefault(user,Map.of());if(business)copy(row,amount,BUSINESS);if(profit)copy(row,amount,PROFIT);if(commission)copy(row,amount,COMMISSION);people.add(row);}
        var customers=new LinkedHashMap<Long,Map<String,Object>>();for(var p:all)customers.put(num(p.get("customerId")),Map.of("id",p.get("customerId"),"name",p.get("customerName")));
        result.put("people",people);result.put("members",members);result.put("customers",customers.values());result.put("canDeleteProjectTree",system.isSuperAdminIdentity(actor));result.put("canViewDepartment",action("view_department"));result.put("canViewBusiness",business);result.put("canViewProfit",profit);result.put("canViewCommission",commission);result.put("asOf",amounts.getOrDefault("asOf",""));result.put("serviceTypes",projects.workspaceServiceTypes(all));result.put("pendingContracts",projects.pendingContracts());return result;
    }
}
