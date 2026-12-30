package com.seal.oa.oa;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.seal.oa.auth.AuthContext;
import com.seal.oa.common.ApiException;
import com.seal.oa.common.JdbcMaps;
import com.seal.oa.system.SystemService;
import com.seal.oa.system.DataScopeService;
import com.seal.oa.system.BusinessDepartments;
import com.seal.oa.system.BusinessDepartments.Area;
import com.seal.oa.delivery.ProjectServiceConfiguration;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.*;
import java.util.*;

/** Read-only portfolio. Financial facts are joined by identity, never by names or participant counts. */
@Service
@Transactional(readOnly=true)
public class PersonalDashboardService {
    @org.springframework.beans.factory.annotation.Autowired private com.seal.oa.commission.ProjectNetProfitView netProfit;
    @org.springframework.beans.factory.annotation.Autowired private com.seal.oa.delivery.ProjectSpaceAccessService spaceAccess;
    @org.springframework.beans.factory.annotation.Autowired @org.springframework.context.annotation.Lazy
    private com.seal.oa.commission.CommissionService commissionsService;
    private final JdbcTemplate jdbc;
    private final ObjectMapper json;
    private final SystemService system;
    private final ContractServiceConfiguration serviceConfiguration;
    private final DataScopeService scopes;
    private final ProjectServiceConfiguration projectConfiguration;
    private static final BigDecimal ZERO = new BigDecimal("0.00");
    private static final Map<String,String> ROLES = Map.of("sales","销售负责人","manager","项目负责人","owner","交付负责人","collaborator","协作人员","jobOwner","职位负责人","handler","办事负责人","consultant","招聘顾问");
    private long departmentModule(Perspective view){return view==Perspective.DELIVERY?341802:view.departmentModule;}
    private enum Perspective {
        CUSTOMER(341207,341112), DELIVERY(341804,341805), RECRUITMENT(341306,341304);
        final long personalModule,departmentModule;
        Perspective(long personal,long department){personalModule=personal;departmentModule=department;}
        Area area(){return Area.valueOf(name());}
        boolean customer(){return this==CUSTOMER;}
        static Perspective of(boolean customer){return customer?CUSTOMER:DELIVERY;}
        static Perspective parse(String value){return switch(value){case "customer"->CUSTOMER;case "delivery"->DELIVERY;case "recruitment"->RECRUITMENT;default->throw new ApiException(400,"未知看板类型");};}
    }
    public PersonalDashboardService(JdbcTemplate jdbc, ObjectMapper json, SystemService system,ContractServiceConfiguration serviceConfiguration,DataScopeService scopes,ProjectServiceConfiguration projectConfiguration) { this.jdbc=jdbc; this.json=json; this.system=system;this.serviceConfiguration=serviceConfiguration;this.scopes=scopes;this.projectConfiguration=projectConfiguration; }

    public Map<String,Object> dashboard(boolean customerView, Map<String,String> query) {
        var data = load(Perspective.of(customerView), query);
        return dashboard(data,customerView,query);
    }
    public Map<String,Object> dashboard(String perspective,Map<String,String> query){var view=Perspective.parse(perspective);return dashboard(load(view,query),view.customer(),query);}
    private Map<String,Object> dashboard(Data data,boolean customerView,Map<String,String> query) {return dashboard(data,customerView,query,true);}
    private Map<String,Object> dashboard(Data data,boolean customerView,Map<String,String> query,boolean paginate) {
        var projects = data.projects.values().stream().filter(p -> matches(p, query)).toList();
        var ids = new HashSet<Long>(); var customerIds = new HashSet<Long>(); var contractIds = new HashSet<Long>();
        projects.forEach(p -> { ids.add(id(p.get("id"))); customerIds.add(id(p.get("customerId"))); contractIds.add(id(p.get("contractId"))); });
        // Customer view also includes customers/contracts which have not yet produced a project.
        boolean projectFilter = !text(query.get("contractId")).isBlank() || !text(query.get("status")).isBlank() || !text(query.get("role")).isBlank() || !text(query.get("recruitmentRequired")).isBlank();
        if (customerView && !projectFilter) {
            for (var c : data.customers.values()) if (customerMatches(c, query)) customerIds.add(id(c.get("id")));
            for (var c : data.contracts.values()) if (data.customers.containsKey(id(c.get("customerId"))) && (text(query.get("customerId")).isBlank() || text(query.get("customerId")).equals(text(c.get("customerId")))) && keywordMatches(c, query)) {contractIds.add(id(c.get("id")));customerIds.add(id(c.get("customerId")));}
        }
        var unassigned = data.charges.stream().filter(c -> id(c.get("projectId"))==0 && (contractIds.contains(id(c.get("contractId"))) || id(c.get("contractId"))==0 && customerIds.contains(id(c.get("customerId")))))
                .filter(c -> !customerView || !projectFilter).filter(c -> data.period.selected(text(c.get("serviceMonth"))) || hasPeriodCash(c, data.period)).toList();
        var pendingCosts=data.costRecords.stream().filter(c->id(c.get("projectId"))==0 && (contractIds.contains(id(c.get("contractId"))) || id(c.get("contractId"))==0 && customerIds.contains(id(c.get("customerId")))))
                .filter(c->(!customerView || !projectFilter)&&data.period.selected(month(c.get("businessDate")))).toList();
        var summary = emptyTotals(); int pendingCost = 0;
        for (var p : projects) { addTotals(summary, p); if (Boolean.TRUE.equals(p.get("costPending"))) pendingCost++; }
        if (customerView && !projectFilter) for (var charge : unassigned) addTotals(summary, totals(List.of(charge), data.period));
        summary.put("customerCount",customerIds.size()); summary.put("contractCount",contractIds.size()); summary.put("projectCount",projects.size());
        summary.put("pendingCostCount",pendingCost); summary.put("unassignedCount",unassigned.size());
        summary.put("unassignedPendingCostCount",customerView?unassigned.stream().filter(c->money(c.get("amount")).signum()>0&&!Boolean.TRUE.equals(c.get("costVerified"))).count():0);
        summary.put("unassignedCostCount",pendingCosts.size());
        BigDecimal signed = ZERO;
        for (long contractId : contractIds) { var c=data.contracts.get(contractId); if (c!=null && data.period.selected(text(c.get("signedMonth")))) signed=signed.add(money(c.get("signedAmount"))); }
        summary.put("signedAmount",signed); finishTotals(summary); commissionDefaults(summary);
        for(var line:data.commissions) if((ids.contains(id(line.get("projectId")))||id(line.get("projectId"))==0&&contractIds.contains(id(line.get("contractId"))))&&data.period.selected(text(line.get("period")))) {
            addCommission(summary,line);
        }
        if(money(summary.get("profitBaseAmount")).signum()==0){summary.put("grossMargin",null);summary.put("costAmount",null);}
        var visibleProjects = new ArrayList<Map<String,Object>>();
        for (var p : projects) { var row=new LinkedHashMap<>(p);row.remove("userRoles");commissionDefaults(row); if (!data.profit) redactProfit(row); visibleProjects.add(row); }
        String sort=text(query.get("sort"));
        if (Set.of("grossMargin","netReceivedAmount").contains(sort) && (!sort.equals("grossMargin") || data.profit))
            visibleProjects.sort(Comparator.comparing((Map<String,Object> p)->money(p.get(sort))).reversed().thenComparing(p->text(p.get("createTime")),Comparator.reverseOrder()));
        int size=integer(query.get("pageSize"),20,1,100), page=integer(query.get("pageNum"),1,1,Integer.MAX_VALUE);
        int from=(int)Math.min((long)(page-1)*size,visibleProjects.size());
        var pending = new ArrayList<Map<String,Object>>();
        if (customerView) for (var charge : unassigned) { var row=publicCharge(charge,data.period,data.profit); row.put("customerName",data.customers.getOrDefault(id(charge.get("customerId")),Map.of()).get("name")); row.put("contractName",data.contracts.getOrDefault(id(charge.get("contractId")),Map.of()).get("name")); pending.add(row); }
        if (!data.profit) redactProfit(summary);
        var result=new LinkedHashMap<String,Object>();
        result.put("summary",summary); result.put("rows",paginate?visibleProjects.subList(from,Math.min(from+size,visibleProjects.size())):visibleProjects); result.put("total",visibleProjects.size());
        result.put("unassigned",pending); result.put("canViewProfit",data.profit); result.put("perspective",customerView?"customer":"delivery"); result.put("asOf",data.period.cutoff.toString());
        result.put("pendingCosts",customerView&&data.profit?pendingCosts:List.of());
        result.put("customers",data.customers.values().stream().map(c->Map.of("id",c.get("id"),"name",c.get("name"))).toList());
        return result;
    }

    public Map<String,Object> detail(boolean customerView,long project,Map<String,String> query) {
        return detail(load(Perspective.of(customerView),query),project);
    }
    public Map<String,Object> detail(String perspective,long project,Map<String,String> query){return detail(load(Perspective.parse(perspective),query),project);}
    private Map<String,Object> detail(Data data,long project){
        var p=data.projects.get(project);
        if(p==null)throw new ApiException(403,"只能查看本人关联项目的看板明细");
        var result=new LinkedHashMap<>(p);result.remove("userRoles");commissionDefaults(result); if(!data.profit)redactProfit(result);
        result.put("charges",data.charges.stream().filter(c->id(c.get("projectId"))==project)
                .filter(c->data.period.selected(text(c.get("serviceMonth")))||hasPeriodCash(c,data.period)).map(c->publicCharge(c,data.period,data.profit)).toList());
        result.put("costRecords",data.profit?data.costRecords.stream().filter(c->id(c.get("projectId"))==project&&data.period.selected(month(c.get("businessDate")))).map(c->{var r=new LinkedHashMap<>(c);r.remove("projectId");return r;}).toList():List.of());
        result.put("canViewProfit",data.profit); return result;
    }

    private static void relate(Map<Long,Map<Long,Set<String>>> roles,long project,long user,String role,Set<Long> subjects){
        if(subjects.contains(user)&&roles.containsKey(project))roles.get(project).computeIfAbsent(user,k->new LinkedHashSet<>()).add(role);
    }
    private void commissionDefaults(Map<String,Object> row){for(String field:List.of("accountedCommission","pendingApprovalCommission","payrollCommission","estimatedCommission","receivedCommission"))row.putIfAbsent(field,ZERO);}
    @SuppressWarnings("unchecked")
    private void addCommission(Map<String,Object> row,Map<String,Object> line){
        commissionDefaults(row);String state=text(line.get("status"));
        if(line.get("detail") instanceof Map<?,?> value){
            var detail=(Map<String,Object>)value;
            add(row,"estimatedCommission",money(detail.get("estimatedCommission")));
            add(row,"receivedCommission",money(detail.get("receivedCommission")));
            ((List<Map<String,Object>>)row.computeIfAbsent("commissionDetails",k->new ArrayList<>())).add(detail);
            if(!line.containsKey("status"))return;
        }
        add(row,Set.of("approved","linked").contains(state)?"accountedCommission":"pendingApprovalCommission",money(line.get("amount")));
        if("linked".equals(state))add(row,"payrollCommission",money(line.get("amount")));
    }

    /** Department views reuse the same project facts; never impersonate the selected member. */
    public Map<String,Object> department(boolean customerView,Map<String,String> query){
        return department(Perspective.of(customerView),query);
    }
    public Map<String,Object> department(String perspective,Map<String,String> query){return department(Perspective.parse(perspective),query);}
    private Map<String,Object> department(Perspective view,Map<String,String> query){
        var selection=departmentSelection(view,query);var data=selection.data;var q=selection.query;boolean customerView=view.customer(),commission=selection.commission;
        var people=new ArrayList<Map<String,Object>>();
        for(var member:selection.members){var row=new LinkedHashMap<>(member);var own=memberData(data,customerView,id(member.get("userId")));row.putAll(object(dashboard(own,customerView,q).get("summary")));if(!commission)removeCommission(row);people.add(row);}
        var aggregate=dashboard(data,customerView,q);var result=new LinkedHashMap<String,Object>();
        // Project totals are deduplicated across people; personal commissions remain individual amounts.
        var summary=object(aggregate.get("summary"));if(!commission)removeCommission(summary);
        result.put("summary",summary);result.put("people",people);result.put("canViewProfit",data.profit);result.put("canViewCommission",commission);result.put("asOf",data.period.cutoff.toString());
        result.put("departmentName",selection.departmentName);
        result.put("departments",BusinessDepartments.options(selection.allMembers).get("departments"));
        result.put("customers",aggregate.get("customers"));result.put("members",selection.allMembers);result.put("scope",scopes.scopeName(AuthContext.userId()));return result;
    }
    private record DepartmentSelection(Data data,List<Map<String,Object>> members,List<Map<String,Object>> allMembers,Map<String,String> query,boolean commission,String departmentName) {}
    private DepartmentSelection departmentSelection(Perspective view,Map<String,String> query){
        long actor=AuthContext.userId(),module=departmentModule(view);
        if(!system.hasModuleAccess(actor,module)||(view==Perspective.DELIVERY&&!system.hasModuleAction(actor,module,"view_department")))throw new ApiException(403,"没有部门看板访问权限");
        if(view==Perspective.DELIVERY&&!system.hasModuleAction(actor,module,"view_business"))throw new ApiException(403,"没有部门经营金额查看权限");
        boolean profit=system.hasModuleAction(actor,module,"view_profit");
        boolean commission=system.hasModuleAction(actor,module,"view_commission")||(view!=Perspective.DELIVERY&&system.hasModuleAccess(actor,341410L));
        var business=new BusinessDepartments(jdbc,system.requireCurrentUser().tenantId());
        var allMembers=business.members(view.area(),actor,scopes.resolve(actor));
        var members=allMembers.stream().filter(u->BusinessDepartments.matches(u,query.get("deptId"))
                && (text(query.get("userId")).isBlank() || text(query.get("userId")).equals(text(u.get("userId"))))).toList();
        var subjects=new LinkedHashSet<Long>();members.forEach(u->subjects.add(id(u.get("userId"))));
        var q=new LinkedHashMap<>(query);
        for(String field:List.of("deptId","userId","customerId"))if(!text(q.get(field)).isBlank()&&!text(q.get(field)).matches("[1-9][0-9]*"))throw new ApiException(400,"筛选条件无效");
        if(!text(q.get("startDate")).isBlank())q.put("startMonth",month(q.get("startDate")));
        if(!text(q.get("endDate")).isBlank())q.put("endMonth",month(q.get("endDate")));
        return new DepartmentSelection(load(view,q,subjects,profit,commission),members,allMembers,q,commission,business.names(view.area()));
    }
    /** CRM department project rows share the personnel report's scope and financial facts. */
    public Map<String,Object> customerDepartmentProjects(Map<String,String> query){
        var selection=departmentSelection(Perspective.CUSTOMER,query);var data=selection.data;var q=new LinkedHashMap<>(selection.query);
        String status=q.getOrDefault("status","active");if(status.isBlank())status="active";
        if(!Set.of("active","draft","paused","completed","cancelled","all").contains(status))throw new ApiException(400,"项目状态筛选无效");
        String recruitment=text(q.get("recruitmentRequired"));if(!Set.of("","1","0").contains(recruitment))throw new ApiException(400,"招聘服务筛选无效");
        if("all".equals(status))q.remove("status");else q.put("status",status);
        var metadata=new LinkedHashMap<Long,Map<String,Object>>();
        if(!data.projects.isEmpty()){
            var args=new ArrayList<Object>();args.add(system.requireCurrentUser().tenantId());args.addAll(data.projects.keySet());
            for(var row:rows("""
                SELECT p.id,p.tenant_id,p.handler_user_id,p.service_type,c.status AS contract_status,c.deleted AS contract_deleted,c.start_date,c.end_date,
                       sales.nick_name AS sales_name,manager.nick_name AS manager_name,handler.nick_name AS handler_name
                FROM oa_delivery_project p JOIN oa_crm_contract c ON c.id=p.contract_id AND c.tenant_id=p.tenant_id
                JOIN oa_merchant m ON m.id=p.customer_id AND m.tenant_id=p.tenant_id
                LEFT JOIN sys_user sales ON sales.user_id=m.owner_user_id AND sales.tenant_id=p.tenant_id
                LEFT JOIN sys_user manager ON manager.user_id=p.manager_user_id AND manager.tenant_id=p.tenant_id
                LEFT JOIN sys_user handler ON handler.user_id=p.handler_user_id AND handler.tenant_id=p.tenant_id
                WHERE p.tenant_id=? AND p.deleted=0 AND p.id IN (
                """+String.join(",",Collections.nCopies(data.projects.size(),"?"))+")",args.toArray()))metadata.put(id(row.get("id")),row);
        }
        var types=new HashMap<String,String>();for(var type:rows("SELECT dict_value,dict_label FROM sys_dict_data WHERE dict_type='crm_contract_service_type' ORDER BY dict_sort,dict_code"))types.put(text(type.get("dictValue")),text(type.get("dictLabel")));
        var selected=new ArrayList<Map<String,Object>>();
        for(var project:data.projects.values()){
            long key=id(project.get("id"));if(!metadata.containsKey(key))continue;
            var row=new LinkedHashMap<>(project);row.putAll(metadata.get(key));
            if(!matches(row,q))continue;
            var contract=data.contracts.getOrDefault(id(row.get("contractId")),Map.of());
            var snapshot=projectConfiguration.snapshot(key,serviceConfiguration.snapshot(id(row.get("contractId")),id(contract.get("effectiveVersion")),object(contract.get("snapshot"))));
            var config=object(snapshot.get("serviceConfig"));boolean requiresRecruitment=ContractServiceType.requiresRecruitment(config);
            row.put("recruitmentRequired",requiresRecruitment);if(!recruitment.isBlank()&&!recruitment.equals(requiresRecruitment?"1":"0"))continue;
            row.put("serviceTypeLabel",types.getOrDefault(text(row.get("serviceType")),text(row.get("serviceType"))));
            row.put("projectStartDate",snapshot.getOrDefault("startDate",row.get("startDate")));row.put("projectEndDate",snapshot.getOrDefault("endDate",row.get("endDate")));row.remove("startDate");row.remove("endDate");
            var services=new ArrayList<String>();for(String[] field:new String[][]{{"recruitmentRequired","招聘服务"},{"payrollService","代发工资"},{"socialInsuranceService","代缴社保"},{"housingFundService","代缴公积金"},{"commercialInsuranceService","商业保险"}})if(Boolean.TRUE.equals(config.get(field[0])))services.add(field[1]);row.put("serviceContents",services);
            row.remove("userRoles");row.remove("roleCodes");row.remove("roles");commissionDefaults(row);if(!selection.commission)removeCommission(row);if(!data.profit)redactProfit(row);selected.add(row);
        }
        var newest=Comparator.comparing((Map<String,Object> p)->text(p.get("createTime")),Comparator.reverseOrder()).thenComparing(p->id(p.get("id")),Comparator.reverseOrder());
        String sort=text(q.get("sort"));if(Set.of("grossMargin","netReceivedAmount").contains(sort)&&(!sort.equals("grossMargin")||data.profit))selected.sort(Comparator.comparing((Map<String,Object> p)->money(p.get(sort))).reversed().thenComparing(newest));else selected.sort(newest);
        int size=integer(q.get("pageSize"),10,1,100),page=integer(q.get("pageNum"),1,1,Integer.MAX_VALUE),from=(int)Math.min((long)(page-1)*size,selected.size());
        var visible=selected.subList(from,Math.min(from+size,selected.size()));for(var row:visible)row.put("canOpenSpace",spaceAccess.canView(row,AuthContext.userId(),"view_space"));
        return Map.of("rows",visible,"total",selected.size(),"status",status,"canViewProfit",data.profit,"canViewCommission",selection.commission,"asOf",data.period.cutoff.toString(),"scope",scopes.scopeName(AuthContext.userId()));
    }
    public Map<String,Object> departmentPerson(boolean customerView,long user,Map<String,String> query){
        return departmentPerson(Perspective.of(customerView),user,query);
    }
    public Map<String,Object> departmentPerson(String perspective,long user,Map<String,String> query){return departmentPerson(Perspective.parse(perspective),user,query);}
    private Map<String,Object> departmentPerson(Perspective view,long user,Map<String,String> query){
        boolean customerView=view.customer();var data=departmentPersonData(view,user,query);boolean commission=canViewDepartmentCommission(view);
        var result=dashboard(data,customerView,query);if(!commission){removeCommission(objectReference(result.get("summary")));for(var row:(List<Map<String,Object>>)result.get("rows"))removeCommission(row);}
        result.put("canViewCommission",commission);return result;
    }
    public Map<String,Object> departmentProject(boolean customerView,long user,long project,Map<String,String> query){
        return departmentProject(Perspective.of(customerView),user,project,query);
    }
    public Map<String,Object> departmentProject(String perspective,long user,long project,Map<String,String> query){return departmentProject(Perspective.parse(perspective),user,project,query);}
    private Map<String,Object> departmentProject(Perspective view,long user,long project,Map<String,String> query){
        var result=detail(departmentPersonData(view,user,query),project);if(!canViewDepartmentCommission(view))removeCommission(result);return result;
    }
    private boolean canViewDepartmentCommission(Perspective view){return system.hasModuleAction(AuthContext.userId(),departmentModule(view),"view_commission")||(view!=Perspective.DELIVERY&&system.hasModuleAccess(AuthContext.userId(),341410L));}
    private Data departmentPersonData(Perspective view,long user,Map<String,String> query){
        long actor=AuthContext.userId(),module=departmentModule(view);
        if(!system.hasModuleAccess(actor,module)||(view==Perspective.DELIVERY&&!system.hasModuleAction(actor,module,"view_department"))||departmentMembers(view).stream().noneMatch(m->id(m.get("userId"))==user))throw new ApiException(403,"人员不在部门看板授权范围内");
        boolean commission=system.hasModuleAction(actor,module,"view_commission")||(view!=Perspective.DELIVERY&&system.hasModuleAccess(actor,341410L));
        if(view==Perspective.DELIVERY&&!system.hasModuleAction(actor,module,"view_business"))throw new ApiException(403,"没有部门经营金额查看权限");
        return load(view,query,Set.of(user),system.hasModuleAction(actor,module,"view_profit"),commission);
    }
    @SuppressWarnings("unchecked") private Map<String,Object> objectReference(Object value){return (Map<String,Object>)value;}
    private void removeCommission(Map<String,Object> row){for(String key:List.of("accountedCommission","pendingApprovalCommission","payrollCommission","estimatedCommission","receivedCommission"))row.remove(key);row.remove("commissionDetails");}
    private List<Map<String,Object>> departmentMembers(Perspective view){
        long actor=AuthContext.userId();
        return new BusinessDepartments(jdbc,system.requireCurrentUser().tenantId()).members(view.area(),actor,scopes.resolve(actor));
    }
    private Data memberData(Data data,boolean customerView,long user){return memberData(data,customerView,user,false);}
    @SuppressWarnings("unchecked") private Data memberData(Data data,boolean customerView,long user,boolean allRoles){
        var projects=new LinkedHashMap<Long,Map<String,Object>>();
        for(var p:data.projects.values()){var relations=(Map<Long,Set<String>>)p.get("userRoles");var set=relations.getOrDefault(user,Set.of());if(!(allRoles?!set.isEmpty():customerView?set.contains("sales"):set.stream().anyMatch(r->!r.equals("sales"))))continue;var copy=new LinkedHashMap<>(p);copy.put("roleCodes",set);copy.put("roles",set.stream().map(ROLES::get).toList());removeCommission(copy);commissionDefaults(copy);projects.put(id(p.get("id")),copy);}
        var customers=new LinkedHashMap<Long,Map<String,Object>>();data.customers.forEach((id,c)->{if(customerView?id(c.get("ownerUserId"))==user:projects.values().stream().anyMatch(p->id(p.get("customerId"))==id))customers.put(id,c);});
        var contracts=new LinkedHashMap<Long,Map<String,Object>>();data.contracts.forEach((id,c)->{if(customerView?customers.containsKey(id(c.get("customerId"))):projects.values().stream().anyMatch(p->id(p.get("contractId"))==id))contracts.put(id,c);});
        var commissions=data.commissions.stream().filter(l->id(l.get("userId"))==user).toList();for(var line:commissions)if(data.period.selected(text(line.get("period")))&&projects.containsKey(id(line.get("projectId"))))addCommission(projects.get(id(line.get("projectId"))),line);
        return new Data(customers,contracts,projects,data.charges.stream().filter(c->id(c.get("projectId"))>0?projects.containsKey(id(c.get("projectId"))):contracts.containsKey(id(c.get("contractId")))||customers.containsKey(id(c.get("customerId")))).toList(),data.costRecords,commissions,data.period,data.profit);
    }

    private record Data(Map<Long,Map<String,Object>> customers,Map<Long,Map<String,Object>> contracts,Map<Long,Map<String,Object>> projects,List<Map<String,Object>> charges,List<Map<String,Object>> costRecords,List<Map<String,Object>> commissions,Period period,boolean profit) {}
    private Data load(Perspective view,Map<String,String> query) {
        long user=AuthContext.userId(),module=view.personalModule;
        if(!system.hasModuleAccess(user,module))throw new ApiException(403,"没有我的看板访问权限");
        if(!system.hasModuleAction(user,module,"view_business"))throw new ApiException(403,"没有经营金额查看权限");
        return load(view,query,Set.of(user),system.hasModuleAction(user,module,"view_profit"),true);
    }
    Map<String,Object> personalPortfolio(String perspective,Map<Long,Map<String,Object>> projects,Map<String,String> query,boolean detail,long project){
        var view=Perspective.parse(perspective);long actor=AuthContext.userId();
        if(!system.hasModuleAccess(actor,view.personalModule)||!system.hasModuleAction(actor,view.personalModule,"view_business"))throw new ApiException(403,"没有经营金额查看权限");
        var data=load(view,query,Set.of(actor),system.hasModuleAction(actor,view.personalModule,"view_profit"),true,projects,true);
        return detail?detail(data,project):dashboard(data,view.customer(),query,false);
    }
    Map<String,Object> managementPortfolio(Map<Long,Map<String,Object>> projects,Map<String,String> query,List<Map<String,Object>> members){
        long actor=AuthContext.userId();if(!system.hasModuleAccess(actor,341802))throw new ApiException(403,"没有项目总览权限");
        boolean business=system.hasModuleAction(actor,341802,"view_business"),commission=system.hasModuleAction(actor,341802,"view_commission");
        if(!business&&!commission)throw new ApiException(403,"没有经营金额或提成查看权限");
        var subjects=new LinkedHashSet<Long>();members.forEach(m->subjects.add(id(m.get("userId"))));
        var data=load(Perspective.DELIVERY,query,subjects,business&&system.hasModuleAction(actor,341802,"view_profit"),commission,projects,business);
        var result=dashboard(data,false,query,false);var people=new ArrayList<Map<String,Object>>();
        for(var member:members){var row=new LinkedHashMap<>(member);row.putAll(object(dashboard(memberData(data,false,id(member.get("userId")),true),false,query,false).get("summary")));people.add(row);}
        result.put("people",people);return result;
    }
    private Data load(Perspective view,Map<String,String> query,Set<Long> subjects,boolean profit,boolean commissionVisible) {return load(view,query,subjects,profit,commissionVisible,null,true);}
    private Data load(Perspective view,Map<String,String> query,Set<Long> subjects,boolean profit,boolean commissionVisible,Map<Long,Map<String,Object>> portfolio,boolean business) {
        boolean customerView=view.customer();long tenant=system.requireCurrentUser().tenantId(); var period=new Period(query);
        var customers=index(rows("SELECT id,name,owner_user_id FROM oa_merchant WHERE tenant_id=?",tenant));
        var contracts=index(rows("""
                SELECT c.id,c.customer_id,c.name,c.code,c.status,c.deleted,c.effective_version,v.snapshot_json,
                       (SELECT MIN(first_sign.signed_date) FROM oa_crm_contract_version first_sign WHERE first_sign.contract_id=c.id) AS signed_date
                FROM oa_crm_contract c JOIN oa_merchant m ON m.id=c.customer_id AND m.tenant_id=c.tenant_id
                JOIN oa_crm_contract_version v ON v.contract_id=c.id AND v.version_no=c.effective_version
                WHERE c.tenant_id=? AND c.effective_version>0
                """,tenant));
        var allProjects=index(rows("""
                SELECT p.id,p.customer_id,p.contract_id,p.code,p.name,p.status,p.manager_user_id,p.create_time
                FROM oa_delivery_project p JOIN oa_crm_contract c ON c.id=p.contract_id AND c.tenant_id=p.tenant_id
                JOIN oa_merchant m ON m.id=p.customer_id AND m.tenant_id=p.tenant_id AND c.customer_id=m.id WHERE p.tenant_id=? AND p.deleted=0 ORDER BY p.create_time DESC,p.id DESC
                """,tenant));
        var roles=new HashMap<Long,Map<Long,Set<String>>>();var contractProjects=new HashMap<Long,List<Long>>();
        for(var p:allProjects.values()) {long key=id(p.get("id"));roles.put(key,new LinkedHashMap<>());relate(roles,key,id(p.get("managerUserId")),"manager",subjects);relate(roles,key,id(customers.getOrDefault(id(p.get("customerId")),Map.of()).get("ownerUserId")),"sales",subjects);contractProjects.computeIfAbsent(id(p.get("contractId")),k->new ArrayList<>()).add(key);}
        for(var m:rows("SELECT pm.project_id,pm.member_role,pm.user_id FROM oa_delivery_project_member pm JOIN oa_delivery_project p ON p.id=pm.project_id WHERE p.tenant_id=?",tenant))relate(roles,id(m.get("projectId")),id(m.get("userId")),"owner".equals(m.get("memberRole"))?"owner":"collaborator",subjects);
        var jobProjects=new HashMap<Long,Long>();
        for(var j:rows("""
                SELECT pj.project_id,j.id,j.owner_user_id,j.collaborators_json FROM oa_delivery_project_job pj
                JOIN oa_delivery_project p ON p.id=pj.project_id JOIN oa_recruit_job j ON j.id=pj.job_id AND j.tenant_id=p.tenant_id
                WHERE p.tenant_id=? AND j.status<>'deleted'
                """,tenant)) {long project=id(j.get("projectId"));jobProjects.put(id(j.get("id")),project);relate(roles,project,id(j.get("ownerUserId")),"jobOwner",subjects);for(var v:array(j.get("collaboratorsJson")))relate(roles,project,id(v),"collaborator",subjects);}
        if(view==Perspective.RECRUITMENT)for(var a:rows("SELECT pj.project_id,a.consultant_id FROM oa_recruit_application a JOIN oa_recruit_job j ON j.id=a.job_id AND j.tenant_id=a.tenant_id JOIN oa_delivery_project_job pj ON pj.job_id=j.id JOIN oa_delivery_project p ON p.id=pj.project_id AND p.tenant_id=a.tenant_id WHERE a.tenant_id=? AND j.job_kind='recruitment'",tenant))relate(roles,id(a.get("projectId")),id(a.get("consultantId")),"consultant",subjects);
        for(var f:rows("SELECT f.project_id,f.handler_user_id FROM oa_project_service_form f JOIN oa_delivery_project p ON p.id=f.project_id WHERE p.tenant_id=? AND f.status IN ('active','completed')",tenant))relate(roles,id(f.get("projectId")),id(f.get("handlerUserId")),"handler",subjects);
        // Confirmed project-space handovers replaced service forms. Their business handlers
        // participate by user ID; draft and superseded handovers do not grant current access.
        for(var h:rows("SELECT h.project_id,w.payload_json FROM oa_project_handover h JOIN oa_delivery_project p ON p.id=h.project_id LEFT JOIN oa_workflow_request w ON w.id=h.workflow_request_id AND w.tenant_id=p.tenant_id WHERE p.tenant_id=? AND h.status='confirmed' AND h.version_no=(SELECT MAX(v.version_no) FROM oa_project_handover v WHERE v.project_id=h.project_id AND v.status='confirmed')",tenant))relate(roles,id(h.get("projectId")),id(object(h.get("payloadJson")).get("handlerUserId")),"handler",subjects);
        var projects=new LinkedHashMap<Long,Map<String,Object>>();
        if(portfolio!=null)portfolio.forEach((key,row)->projects.put(key,new LinkedHashMap<>(row)));
        if(portfolio==null)for(var p:allProjects.values()) {var relations=roles.get(id(p.get("id")));var set=new LinkedHashSet<String>();relations.values().forEach(set::addAll);boolean related=customerView?set.contains("sales"):set.stream().anyMatch(r->!r.equals("sales"));if(!related)continue;
            var c=contracts.get(id(p.get("contractId")));if(c==null)continue;var snapshot=serviceConfiguration.snapshot(id(c.get("id")),id(c.get("effectiveVersion")),object(c.get("snapshotJson")));
            if(view==Perspective.RECRUITMENT){snapshot=projectConfiguration.snapshot(id(p.get("id")),snapshot);if(!ContractServiceType.requiresRecruitment(object(snapshot.get("serviceConfig"))))continue;}
            p.put("customerName",customers.getOrDefault(id(p.get("customerId")),Map.of()).get("name"));p.put("contractName",c.get("name"));p.put("contractCode",c.get("code"));p.put("roleCodes",set);p.put("roles",set.stream().map(ROLES::get).toList());
            p.put("userRoles",relations);
            String status=text(p.get("status"));var config=object(snapshot.get("serviceConfig"));
            p.put("lifecycleStatus",com.seal.oa.delivery.ProjectStatus.lifecycle(p));projects.put(id(p.get("id")),p);
        }
        if(customerView)customers.entrySet().removeIf(e->!subjects.contains(id(e.getValue().get("ownerUserId")))&&(portfolio==null||projects.values().stream().noneMatch(p->id(p.get("customerId"))==e.getKey())));
        else {var related=new HashSet<Long>();projects.values().forEach(p->related.add(id(p.get("customerId"))));customers.keySet().retainAll(related);}
        var allowedContracts=new HashSet<Long>();
        for(var p:projects.values())allowedContracts.add(id(p.get("contractId")));
        if(customerView)for(var c:contracts.values())if(customers.containsKey(id(c.get("customerId"))))allowedContracts.add(id(c.get("id")));
        contracts.keySet().retainAll(allowedContracts);
        for(var c:contracts.values()) {var snapshot=object(c.remove("snapshotJson"));c.put("snapshot",snapshot);c.put("signedAmount","void".equals(text(c.get("status")))?ZERO:money(snapshot.get("amount")));c.put("signedMonth",month(c.get("signedDate")));c.put("customerName",customers.getOrDefault(id(c.get("customerId")),Map.of()).get("name"));}
        var charges=new ArrayList<Map<String,Object>>();var sources=new LinkedHashMap<String,Map<String,Object>>();
        for(var c:contracts.values()) {var snapshot=object(c.get("snapshot"));if("monthly".equals(text(snapshot.get("billingMode")))||"void".equals(c.get("status")))continue;
            for(var term:records(snapshot.get("feeTerms"))) {String key=text(term.get("key"));var list=contractProjects.getOrDefault(id(c.get("id")),List.of());long project=list.size()==1?list.get(0):0;
                var charge=charge("contract:"+c.get("id")+":"+key,id(c.get("customerId")),id(c.get("id")),project,"收费节点",text(term.get("title")),month(term.get("dueDate")),term.get("amount"),term.get("dueDate"));charge.put("costHint","收费节点尚无完整成本核对依据");charges.add(charge);sources.put(text(charge.get("sourceKey")),charge);
            }
        }
        for(var s:rows("SELECT s.* FROM oa_crm_contract_monthly_settlement s JOIN oa_crm_contract c ON c.id=s.contract_id WHERE c.tenant_id=? AND s.status='active' ORDER BY s.service_month DESC,s.id DESC",tenant)) {var c=contracts.get(id(s.get("contractId")));if(c==null)continue;
            String key=text(s.get("termKey"));if(key.isBlank())key="month-"+text(s.get("serviceMonth")).replace("-","");
            var list=contractProjects.getOrDefault(id(c.get("id")),List.of());long project=id(s.get("projectId"));if(project==0&&list.size()==1)project=list.get(0);
            if(project>0&&(!allProjects.containsKey(project)||id(allProjects.get(project).get("contractId"))!=id(c.get("id"))))project=0;
            var charge=charge("contract:"+c.get("id")+":"+key,id(c.get("customerId")),id(c.get("id")),project,"月结账单",text(s.get("serviceMonth"))+" 月客户账单",text(s.get("serviceMonth")),s.get("amount"),s.get("dueDate"));
            var details=object(s.get("settlementDetailsJson"));boolean manual=Boolean.TRUE.equals(details.get("manualEntry"));
            charge.put("statementId",s.get("id"));charge.put("commissionBase",StatementAccounting.commissionBase(s,details));
            boolean automatic=manual&&StatementAccounting.automatic(details);
            boolean verified=manual?StatementAccounting.confirmed(details,automatic?StatementAccounting.invoiced(jdbc,c.get("id"),key):ZERO,money(s.get("amount"))):StatementPayrollReview.reviewed(details);
            charge.put("costVerified",verified);charge.put("costAmount",verified?money(s.get("directCostAmount")):ZERO);charge.put("grossMargin",verified?(manual?money(s.get("grossMargin")):money(s.get("amount")).subtract(money(s.get("directCostAmount")))):null);charge.put("serviceFeeAmount",money(s.get("serviceFeeAmount")));charge.put("costHint",verified?(manual?"财务手工核定的成本和毛利":"按已确认账单的核定成本估算，尚非最终净利润"):"财务尚未核定成本和毛利");
            if(automatic) {
                charge.put("profitBasisAmount",money(details.get("accountingBasisAmount")));
                if(verified)charge.put("costAmount",money(s.get("directCostAmount")).add(money(details.get("accountingTaxAmount"))));
                charge.put("costHint",verified?"按财务确认的基数减去核定成本和未计入成本的项目税费计算":"财务尚未核定毛利与提成，或核定资料已变化待复核");
            }
            charges.add(charge);sources.put(text(charge.get("sourceKey")),charge);
        }
        for(var r:rows("SELECT r.* FROM oa_finance_receivable r JOIN oa_merchant m ON m.id=r.customer_id WHERE m.tenant_id=? AND r.status='confirmed' ORDER BY r.create_time DESC,r.id DESC",tenant)) {if(!customerView||!customers.containsKey(id(r.get("customerId"))))continue;var charge=charge("manual:"+r.get("id"),id(r.get("customerId")),0,0,"手工应收",text(r.get("title")),month(r.get("dueDate")),r.get("amount"),r.get("dueDate"));charges.add(charge);sources.put(text(charge.get("sourceKey")),charge);}
        // Contract receipts are the authoritative cash facts, including negative refund/reversal entries.
        for(var r:rows("SELECT r.* FROM oa_crm_contract_receipt r JOIN oa_crm_contract c ON c.id=r.contract_id WHERE c.tenant_id=? ORDER BY r.receipt_date DESC,r.id DESC",tenant)) {var c=contracts.get(id(r.get("contractId")));if(c==null)continue;String source="contract:"+r.get("contractId")+":"+text(r.get("termKey"));var charge=sources.get(source);
            if(charge==null) {charge=charge(source,id(c.get("customerId")),id(c.get("id")),0,"待分配回款","尚未关联有效账单的合同回款",month(r.get("receiptDate")),ZERO,null);charges.add(charge);sources.put(source,charge);}
            events(charge).add(event(r.get("id"),money(r.get("amount")).signum()<0?"退款／冲销":"实际回款",r.get("receiptDate"),r.get("amount")));
        }
        var costRecords=new ArrayList<Map<String,Object>>();
        for(var r:rows("SELECT r.* FROM oa_finance_record r JOIN oa_merchant m ON m.id=r.customer_id WHERE m.tenant_id=? AND r.status='confirmed' ORDER BY r.business_date DESC,r.id DESC",tenant)) {
            String type=text(r.get("recordType"));String source=id(r.get("contractId"))>0?"contract:"+r.get("contractId")+":"+text(r.get("termKey")):"manual:"+r.get("receivableId");var charge=sources.get(source);
            if(charge!=null && type.equals("writeoff"))writeoffs(charge).add(event(r.get("id"),"坏账核销",r.get("businessDate"),r.get("amount")));
            if(charge!=null && id(r.get("contractId"))==0 && Set.of("receipt","refund","reversal").contains(type))events(charge).add(event(r.get("id"),type.equals("receipt")?"实际回款":"退款／冲销",r.get("businessDate"),type.equals("receipt")?money(r.get("amount")):money(r.get("amount")).negate()));
            if(type.equals("cost")) {long project=jobProjects.getOrDefault(id(r.get("jobId")),0L);var list=contractProjects.getOrDefault(id(r.get("contractId")),List.of());if(project==0&&list.size()==1)project=list.get(0);boolean unassigned=project==0&&(contracts.containsKey(id(r.get("contractId")))||customerView&&customers.containsKey(id(r.get("customerId"))));if(projects.containsKey(project)||unassigned) {var cost=new LinkedHashMap<String,Object>();cost.put("id",r.get("id"));cost.put("projectId",project);cost.put("contractId",r.get("contractId"));cost.put("customerId",r.get("customerId"));cost.put("customerName",customers.getOrDefault(id(r.get("customerId")),Map.of()).get("name"));cost.put("contractName",contracts.getOrDefault(id(r.get("contractId")),Map.of()).get("name"));cost.put("category",r.get("category"));cost.put("amount",r.get("amount"));cost.put("businessDate",r.get("businessDate"));costRecords.add(cost);}}
        }
        if(portfolio!=null){
            charges.removeIf(c->id(c.get("projectId"))==0&&(!customerView||!subjects.contains(id(customers.getOrDefault(id(c.get("customerId")),Map.of()).get("ownerUserId")))));
            costRecords.removeIf(c->id(c.get("projectId"))==0&&(!customerView||!subjects.contains(id(customers.getOrDefault(id(c.get("customerId")),Map.of()).get("ownerUserId")))));
        }
        // Never pass another project's facts to a participant, even when it shares a contract.
        charges.removeIf(c->id(c.get("projectId"))>0&&!projects.containsKey(id(c.get("projectId"))));
        for(var p:projects.values()) {long key=id(p.get("id"));var facts=charges.stream().filter(c->id(c.get("projectId"))==key).toList();p.putAll(totals(facts,period));
            long external=costRecords.stream().filter(c->id(c.get("projectId"))==key&&period.selected(month(c.get("businessDate")))).count();p.put("externalCostCount",external);
            boolean missing=facts.stream().noneMatch(c->period.selected(text(c.get("serviceMonth"))));boolean pending=missing||id(p.get("unknownCostCount"))>0||external>0;
            p.put("costPending",pending);p.put("costStatus",missing?"暂无已确认结算":external>0?"另有成本登记待核对":pending?"成本待核对":"按核定账单估算");
            if(external>0 || money(p.get("profitBaseAmount")).signum()==0) {p.put("grossMargin",null);p.put("costAmount",null);p.put("grossMarginRate",null);p.put("profitBaseAmount",ZERO);}
        }
        if(profit)netProfit.decorate(projects,charges,period::selected,tenant);
        var commissions=new ArrayList<Map<String,Object>>();
        if(commissionVisible&&!subjects.isEmpty()){
            if(view!=Perspective.RECRUITMENT)commissions.addAll(commissionsService.portfolioCommissions(period.cutoff,period.start,projects.keySet(),subjects,profit,business));
            // Retain batch counters for compatibility. The live bill projection already includes its own ledger.
            for(var line:rows("""
                    SELECT l.user_id,l.amount,l.side,l.snapshot_json,b.period,b.status,a.contract_id,a.job_id,
                           x.statement_id,ms.project_id AS bill_project_id
                    FROM oa_commission_line l JOIN oa_commission_batch b ON b.id=l.batch_id
                    JOIN oa_commission_attribution a ON a.id=l.attribution_id AND a.tenant_id=b.tenant_id
                    LEFT JOIN oa_commission_statement_basis x ON x.attribution_id=a.id AND x.tenant_id=b.tenant_id
                    LEFT JOIN oa_crm_contract_monthly_settlement ms ON ms.id=x.statement_id AND ms.contract_id=a.contract_id
                    WHERE b.tenant_id=? AND b.status IN ('draft','approving','approved','linked')
                    """,tenant)){
                if(!subjects.contains(id(line.get("userId")))||!contracts.containsKey(id(line.get("contractId")))||
                        view==Perspective.RECRUITMENT&&!"delivery".equals(line.get("side"))||!period.selected(text(line.get("period"))))continue;
                var snap=object(line.remove("snapshotJson"));var list=contractProjects.getOrDefault(id(line.get("contractId")),List.of());
                long target=id(line.get("billProjectId"));if(target==0)target=id(snap.get("projectId"));
                if(target==0)target=jobProjects.getOrDefault(id(line.get("jobId")),list.size()==1?list.get(0):0L);
                if(target!=0&&!projects.containsKey(target))continue;
                line.put("projectId",target);
                if((id(line.get("statementId"))>0||"bill_net_cash".equals(snap.get("calculationMode")))&&Set.of("draft","approving").contains(line.get("status")))continue;
                if(!Set.of("bill_confirmed","bill_net_cash").contains(text(snap.get("calculationMode")))&&!"manual".equals(line.get("side"))){
                    var detail=new LinkedHashMap<String,Object>();detail.put("projectName",projects.getOrDefault(target,Map.of()).getOrDefault("name",contracts.get(id(line.get("contractId"))).get("name")));
                    detail.put("serviceMonth",line.get("period"));detail.put("legacy",true);detail.put("name",snap.get("name"));
                    detail.put("receivedCommission",line.get("amount"));detail.put("estimatedCommission",ZERO);
                    line.put("detail",detail);
                }
                commissions.add(line);
            }
            for(var line:commissions){
                var project=projects.get(id(line.get("projectId")));
                if(project!=null)addCommission(project,line);
            }
        }
        return new Data(customers,contracts,projects,charges,costRecords,commissions,period,profit);
    }

    private Map<String,Object> charge(String source,long customer,long contract,long project,String kind,String title,String month,Object amount,Object due) {
        var row=new LinkedHashMap<String,Object>();row.put("sourceKey",source);row.put("customerId",customer);row.put("contractId",contract);row.put("projectId",project);row.put("kind",kind);row.put("title",title);row.put("serviceMonth",month);row.put("amount",money(amount));row.put("dueDate",due);row.put("costVerified",false);row.put("costAmount",ZERO);row.put("serviceFeeAmount",null);row.put("events",new ArrayList<Map<String,Object>>());row.put("writeoffs",new ArrayList<Map<String,Object>>());row.put("costHint","尚无完整成本核对依据");return row;
    }
    private Map<String,Object> totals(List<Map<String,Object>> facts,Period period) {
        var total=emptyTotals();int unknown=0;
        for(var c:facts) {BigDecimal amount=money(c.get("amount"));boolean selected=period.selected(text(c.get("serviceMonth")));if(selected){add(total,"settlementAmount",amount);add(total,"serviceFeeAmount",money(c.get("serviceFeeAmount")));if(Boolean.TRUE.equals(c.get("costVerified"))){add(total,"costAmount",money(c.get("costAmount")));add(total,"grossMargin",money(c.get("grossMargin")));add(total,"profitBaseAmount",c.containsKey("profitBasisAmount")?money(c.get("profitBasisAmount")):amount);}else if(amount.signum()>0)unknown++;}
            BigDecimal cash=ZERO;for(var e:events(c))if(period.beforeCutoff(e.get("date"))){cash=cash.add(money(e.get("amount")));if(period.selected(month(e.get("date")))){add(total,"netReceivedAmount",money(e.get("amount")));if(money(e.get("amount")).signum()<0)add(total,"refundedAmount",money(e.get("amount")).negate());}}
            BigDecimal written=ZERO;for(var e:writeoffs(c))if(period.beforeCutoff(e.get("date")))written=written.add(money(e.get("amount")));
            if(period.through(text(c.get("serviceMonth")))) {BigDecimal balance=amount.subtract(cash).subtract(written);add(total,"outstandingAmount",balance.max(ZERO));add(total,"creditAmount",balance.negate().max(ZERO));add(total,"writeoffAmount",written);if(c.get("dueDate")!=null&&text(c.get("dueDate")).compareTo(period.cutoff.toString())<0)add(total,"overdueAmount",balance.max(ZERO));}
        }
        total.put("unknownCostCount",unknown);finishTotals(total);return total;
    }
    private Map<String,Object> emptyTotals() {var m=new LinkedHashMap<String,Object>();for(String field:List.of("settlementAmount","serviceFeeAmount","netReceivedAmount","refundedAmount","outstandingAmount","writeoffAmount","creditAmount","overdueAmount","costAmount","grossMargin","profitBaseAmount"))m.put(field,ZERO);return m;}
    private void addTotals(Map<String,Object> target,Map<String,Object> source) {for(String field:emptyTotals().keySet())add(target,field,money(source.get(field)));}
    private void finishTotals(Map<String,Object> target) {var base=money(target.get("profitBaseAmount"));target.put("grossMarginRate",base.signum()>0?money(target.get("grossMargin")).multiply(BigDecimal.valueOf(100)).divide(base,2,RoundingMode.HALF_UP):null);}
    private Map<String,Object> publicCharge(Map<String,Object> charge,Period period,boolean profit) {var row=new LinkedHashMap<>(charge);row.putAll(totals(List.of(charge),period));row.remove("profitBaseAmount");if(!Boolean.TRUE.equals(charge.get("costVerified"))) {row.put("grossMargin",null);row.put("costAmount",null);row.put("grossMarginRate",null);}row.put("events",events(charge).stream().filter(e->period.selected(month(e.get("date")))&&period.beforeCutoff(e.get("date"))).toList());row.put("writeoffs",writeoffs(charge).stream().filter(e->period.beforeCutoff(e.get("date"))).toList());if(!profit)redactProfit(row);return row;}
    private void redactProfit(Map<String,Object> row) {for(String key:List.of("costAmount","grossMargin","grossMarginRate","profitBaseAmount","costHint","externalCostCount","projectNetProfit","netProfitCommissionAmount","netProfitGrossMargin","netProfitPendingCount","netProfitStatus","netProfitFormula","commissionBase"))row.remove(key);}
    private boolean hasPeriodCash(Map<String,Object> charge,Period period) {return events(charge).stream().anyMatch(e->period.selected(month(e.get("date")))&&period.beforeCutoff(e.get("date")));}
    private boolean matches(Map<String,Object> p,Map<String,String> q) {return (text(q.get("contractId")).isBlank()||text(q.get("contractId")).equals(text(p.get("contractId"))))&&(text(q.get("customerId")).isBlank()||text(q.get("customerId")).equals(text(p.get("customerId"))))&&(text(q.get("status")).isBlank()||text(q.get("status")).equals(text(p.get("lifecycleStatus"))))&&(text(q.get("role")).isBlank()||((Set<?>)p.get("roleCodes")).contains(q.get("role")))&&keywordMatches(p,q);}
    private boolean customerMatches(Map<String,Object> c,Map<String,String> q) {return (text(q.get("customerId")).isBlank()||text(q.get("customerId")).equals(text(c.get("id"))))&&(text(q.get("keyword")).isBlank()||text(c.get("name")).toLowerCase(Locale.ROOT).contains(text(q.get("keyword")).trim().toLowerCase(Locale.ROOT)));}
    private boolean keywordMatches(Map<String,Object> row,Map<String,String> q) {String keyword=text(q.get("keyword")).trim().toLowerCase(Locale.ROOT);return keyword.isBlank()||List.of("name","code","customerName","contractName","contractCode","managerName","salesName","handlerName","ownerName").stream().anyMatch(k->text(row.get(k)).toLowerCase(Locale.ROOT).contains(keyword));}
    @SuppressWarnings("unchecked") private List<Map<String,Object>> events(Map<String,Object> row) {return (List<Map<String,Object>>)row.get("events");}
    @SuppressWarnings("unchecked") private List<Map<String,Object>> writeoffs(Map<String,Object> row) {return (List<Map<String,Object>>)row.get("writeoffs");}
    private Map<String,Object> event(Object id,String title,Object date,Object amount) {var m=new LinkedHashMap<String,Object>();m.put("id",id);m.put("title",title);m.put("date",date);m.put("amount",money(amount));return m;}
    private List<Map<String,Object>> rows(String sql,Object... args) {return JdbcMaps.camelCase(jdbc.queryForList(sql,args));}
    private Map<Long,Map<String,Object>> index(List<Map<String,Object>> list) {var result=new LinkedHashMap<Long,Map<String,Object>>();list.forEach(row->result.put(id(row.get("id")),row));return result;}
    private Map<String,Object> object(Object value) {if(value instanceof Map<?,?> map){var result=new LinkedHashMap<String,Object>();map.forEach((k,v)->result.put(String.valueOf(k),v));return result;}if(value==null||text(value).isBlank())return Map.of();try{return json.readValue(text(value),new TypeReference<LinkedHashMap<String,Object>>(){});}catch(Exception e){throw new ApiException(409,"看板来源快照损坏，请核对业务数据");}}
    private List<?> array(Object value) {if(value instanceof List<?> list)return list;if(value==null||text(value).isBlank())return List.of();try{return json.readValue(text(value),List.class);}catch(Exception e){throw new ApiException(409,"看板参与人员数据格式错误");}}
    private List<Map<String,Object>> records(Object value) {return array(value).stream().map(this::object).toList();}
    private static long id(Object value) {if(value==null||String.valueOf(value).isBlank())return 0;try{return new BigDecimal(String.valueOf(value)).longValueExact();}catch(Exception e){return 0;}}
    private static String text(Object value) {return value==null?"":String.valueOf(value);}
    private static String month(Object value) {String s=text(value);return s.length()>=7?s.substring(0,7):"";}
    private static BigDecimal money(Object value) {return value==null?ZERO:new BigDecimal(text(value)).setScale(2,RoundingMode.HALF_UP);}
    private void add(Map<String,Object> row,String key,BigDecimal value) {row.put(key,money(row.get(key)).add(value));}
    private int integer(String value,int fallback,int min,int max) {try{return Math.max(min,Math.min(max,Integer.parseInt(value)));}catch(Exception e){return fallback;}}
    private static final class Period {
        final String start,end; final LocalDate cutoff;
        Period(Map<String,String> query) {start=validMonth(query.get("startMonth"));end=validMonth(query.get("endMonth"));if(!start.isBlank()&&!end.isBlank()&&start.compareTo(end)>0)throw new ApiException(400,"开始月份不能晚于结束月份");LocalDate today=LocalDate.now(ZoneId.of("Asia/Shanghai"));cutoff=end.isBlank()?today:YearMonth.parse(end).atEndOfMonth().isBefore(today)?YearMonth.parse(end).atEndOfMonth():today;}
        private static String validMonth(String value) {if(value==null||value.isBlank())return "";try {if(!YearMonth.parse(value).toString().equals(value))throw new IllegalArgumentException();return value;}catch(Exception e){throw new ApiException(400,"请选择有效月份（YYYY-MM）");}}
        boolean selected(String month) {return (start.isBlank()||!month.isBlank()&&month.compareTo(start)>=0)&&(end.isBlank()||!month.isBlank()&&month.compareTo(end)<=0);}
        boolean through(String month) {return end.isBlank()||!month.isBlank()&&month.compareTo(end)<=0;}
        boolean beforeCutoff(Object date) {return !text(date).isBlank()&&text(date).substring(0,10).compareTo(cutoff.toString())<=0;}
    }
}
