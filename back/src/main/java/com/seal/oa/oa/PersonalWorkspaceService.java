package com.seal.oa.oa;

import com.seal.oa.auth.AuthContext;
import com.seal.oa.common.ApiException;
import com.seal.oa.common.JdbcMaps;
import com.seal.oa.delivery.*;
import com.seal.oa.system.SystemService;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import java.util.*;
import static com.seal.oa.recruitment.RecruitmentService.*;

/** Personal workspaces share project identity and financial facts, with separate module grants. */
@Service @Transactional(readOnly=true)
public class PersonalWorkspaceService {
    @org.springframework.beans.factory.annotation.Autowired private ContractRelationshipService contractRelationships;
    @org.springframework.beans.factory.annotation.Autowired private org.springframework.beans.factory.ObjectProvider<CrmContractService> contractReader;
    @org.springframework.beans.factory.annotation.Autowired private CustomerAccessService customerAccess;
    @org.springframework.beans.factory.annotation.Autowired private com.seal.oa.workflow.WorkflowHandlingService handling;
    @org.springframework.beans.factory.annotation.Autowired private ProjectHandoverLinks handovers;
    @org.springframework.beans.factory.annotation.Autowired private ProjectSpaceAccessService spaceAccess;
    private final JdbcTemplate jdbc;
    private final SystemService system;
    private final ProjectParticipationService participation;
    private final ContractServiceConfiguration contracts;
    private final ProjectServiceConfiguration configuration;
    private final PersonalDashboardService financials;
    public PersonalWorkspaceService(JdbcTemplate jdbc,SystemService system,ProjectParticipationService participation,ContractServiceConfiguration contracts,ProjectServiceConfiguration configuration,PersonalDashboardService financials){this.jdbc=jdbc;this.system=system;this.participation=participation;this.contracts=contracts;this.configuration=configuration;this.financials=financials;}
    private long tenant(){return system.requireCurrentUser().tenantId();}
    private enum Area {
        CUSTOMER("customer",341207,341208), DELIVERY("delivery",341804,341305), RECRUITMENT("recruitment",341306,341307);
        final String code; final long dashboard,legacy;
        Area(String code,long dashboard,long legacy){this.code=code;this.dashboard=dashboard;this.legacy=legacy;}
        static Area parse(String code){for(var area:values())if(area.code.equals(code))return area;throw new ApiException(400,"未知看板类型");}
    }
    private void access(Area area){long actor=AuthContext.userId();if(!system.hasModuleAccess(actor,area.dashboard)&&!system.hasModuleAccess(actor,area.legacy))throw new ApiException(403,"没有个人项目看板访问权限");}
    private boolean money(Area area){long actor=AuthContext.userId();return system.hasModuleAccess(actor,area.dashboard)&&system.hasModuleAction(actor,area.dashboard,"view_business");}
    private List<Map<String,Object>> rows(String sql,Object...args){return JdbcMaps.camelCase(jdbc.queryForList(sql,args));}
    private Map<Long,Map<String,Object>> projects(){
        long tenant=tenant(),actor=AuthContext.userId();
        String month=ProjectListFacts.currentMonth();
        var selected=rows("""
            SELECT p.id,p.customer_id,p.contract_id,p.code,p.name,p.status,p.previous_status,p.create_time,p.target_date,p.service_settings_version,p.manager_user_id,p.handler_user_id,p.service_type,p.launch_status,p.launch_request_id,
                   c.name AS contract_name,c.code AS contract_code,c.status AS contract_status,c.deleted AS contract_deleted,c.billing_mode,c.service_type AS contract_service_type,
                   c.start_date AS contract_start_date,c.end_date AS contract_end_date,c.effective_version,v.snapshot_json,
                   m.name AS customer_name,m.owner_user_id AS sales_user_id,sales.nick_name AS sales_name,manager.nick_name AS manager_name,handler.nick_name AS handler_name,
                   w.status AS workflow_status,f.status AS current_month_status
            FROM oa_delivery_project p JOIN oa_crm_contract c ON c.id=p.contract_id AND c.tenant_id=p.tenant_id
            JOIN oa_merchant m ON m.id=p.customer_id AND m.tenant_id=p.tenant_id
            LEFT JOIN oa_crm_contract_version v ON v.contract_id=c.id AND v.version_no=c.effective_version
            LEFT JOIN sys_user sales ON sales.user_id=m.owner_user_id AND sales.tenant_id=p.tenant_id
            LEFT JOIN sys_user manager ON manager.user_id=p.manager_user_id AND manager.tenant_id=p.tenant_id
            LEFT JOIN sys_user handler ON handler.user_id=p.handler_user_id AND handler.tenant_id=p.tenant_id
            LEFT JOIN oa_workflow_request w ON w.id=p.workflow_request_id AND w.tenant_id=p.tenant_id
            LEFT JOIN oa_project_monthly_fulfillment f ON f.tenant_id=p.tenant_id AND f.project_id=p.id AND f.service_month=?
            WHERE p.tenant_id=? AND p.deleted=0 ORDER BY p.create_time DESC,p.id DESC
            """,month,tenant);
        var relations=participation.relations(selected.stream().map(p->num(p.get("id"))).toList(),tenant,Set.of(actor));
        var types=new HashMap<String,String>();for(var t:rows("SELECT dict_value,dict_label FROM sys_dict_data WHERE dict_type='crm_contract_service_type' ORDER BY dict_sort,dict_code"))types.putIfAbsent(text(t.get("dictValue")),text(t.get("dictLabel")));
        var result=new LinkedHashMap<Long,Map<String,Object>>();
        for(var p:selected){long id=num(p.get("id"));var roles=relations.getOrDefault(id,Map.of()).getOrDefault(actor,Set.of());if(roles.isEmpty())continue;
            p.put("executionProgress",handling.projectProgress(id,tenant));
            var snapshot=configuration.snapshot(id,contracts.snapshot(num(p.get("contractId")),num(p.get("effectiveVersion")),contracts.object(p.remove("snapshotJson"))));
            var config=contracts.object(snapshot.get("serviceConfig"));
            ProjectListFacts.applyService(p,snapshot,config);
            p.put("overdue",ProjectListFacts.overdue(p));
            Object monthlyStatus=p.remove("currentMonthStatus");
            if("monthly".equals(p.remove("billingMode")))p.put("monthlyProgress",ProjectListFacts.monthlyProgress(month,monthlyStatus));
            for(String key:List.of("effectiveVersion","contractStartDate","contractEndDate","contractServiceType","serviceSettingsVersion"))p.remove(key);
            p.put("serviceTypeLabel",types.getOrDefault(text(p.get("serviceType")),text(p.get("serviceType"))));
            var services=new ArrayList<String>();for(String[] field:new String[][]{{"recruitmentRequired","招聘服务"},{"payrollService","代发工资"},{"socialInsuranceService","代缴社保"},{"housingFundService","代缴公积金"},{"commercialInsuranceService","商业保险"}})if(Boolean.TRUE.equals(config.get(field[0])))services.add(field[1]);p.put("serviceContents",services);
            p.put("lifecycleStatus",ProjectStatus.lifecycle(p));p.put("recruitmentStage",ProjectStatus.recruitment(p));p.put("roleCodes",roles);p.put("roles",roles.stream().map(ProjectParticipationService.LABELS::get).toList());p.put("userRoles",Map.of(actor,roles));result.put(id,p);
        }
        // Batch project facts. No employee wage rows, bank accounts or cost inputs are exposed here.
        for(var p:rows("""
                SELECT pj.project_id,COUNT(*) AS job_count,COALESCE(SUM(j.headcount),0) AS headcount,
                       MAX(CASE WHEN %s THEN 1 ELSE 0 END) AS ready_for_assignment
                FROM oa_delivery_project_job pj JOIN oa_delivery_project p ON p.id=pj.project_id
                JOIN oa_recruit_job j ON j.id=pj.job_id AND j.tenant_id=p.tenant_id
                WHERE p.tenant_id=? AND j.status<>'deleted' AND j.job_kind='recruitment' GROUP BY pj.project_id
                """.formatted(ProjectListFacts.READY_JOB),tenant)){
            p.put("readyForAssignment",num(p.get("readyForAssignment"))>0);
            merge(result,p,"projectId");
        }
        for(var p:rows("""
                SELECT pj.project_id,COUNT(DISTINCT a.talent_id) AS candidate_count,
                       SUM(CASE WHEN %s THEN 1 ELSE 0 END) AS hired,
                       SUM(CASE WHEN a.actual_entry_date IS NOT NULL AND a.guarantee_status='completed' THEN 1 ELSE 0 END) AS guaranteed
                FROM oa_recruit_application a JOIN oa_recruit_job j ON j.id=a.job_id AND j.tenant_id=a.tenant_id
                JOIN oa_delivery_project_job pj ON pj.job_id=j.id
                WHERE a.tenant_id=? AND j.status<>'deleted' AND j.job_kind='recruitment' GROUP BY pj.project_id
                """.formatted(ProjectListFacts.HIRED),tenant))merge(result,p,"projectId");
        for(var p:rows("SELECT e.project_id,COUNT(*) AS project_employee_count FROM oa_project_employee e JOIN oa_delivery_project p ON p.id=e.project_id WHERE p.tenant_id=? AND e.end_date IS NULL AND e.start_date<=? GROUP BY e.project_id",tenant,com.seal.oa.recruitment.RecruitmentService.today()))merge(result,p,"projectId");
        for(var p:rows("SELECT pm.project_id,u.nick_name AS owner_name,pm.user_id AS owner_user_id FROM oa_delivery_project_member pm JOIN oa_delivery_project p ON p.id=pm.project_id JOIN sys_user u ON u.user_id=pm.user_id AND u.tenant_id=p.tenant_id WHERE p.tenant_id=? AND pm.member_role='owner' ORDER BY pm.id",tenant))merge(result,p,"projectId");
        for(var p:result.values()){
            long owner=num(p.remove("ownerUserId"));
            p.put("canAccept","pending".equals(p.get("status")) && owner==actor);
        }
        for(var p:rows("SELECT f.project_id,f.service_month AS latest_fulfillment_month,f.status AS latest_fulfillment_status FROM oa_project_monthly_fulfillment f JOIN oa_delivery_project p ON p.id=f.project_id AND p.tenant_id=f.tenant_id WHERE f.tenant_id=? AND NOT EXISTS(SELECT 1 FROM oa_project_monthly_fulfillment newer WHERE newer.project_id=f.project_id AND newer.tenant_id=f.tenant_id AND newer.service_month>f.service_month)",tenant))merge(result,p,"projectId");
        return result;
    }
    private void merge(Map<Long,Map<String,Object>> projects,Map<String,Object> facts,String key){var row=projects.get(num(facts.get(key)));if(row!=null){facts.remove(key);row.putAll(facts);}}
    private boolean common(Map<String,Object> p,Map<String,String> q){
        String keyword=text(q.get("keyword")).trim().toLowerCase(Locale.ROOT),role=text(q.get("role")),recruitment=text(q.get("recruitmentRequired"));
        return (keyword.isBlank()||List.of("name","code","customerName","contractName","contractCode","managerName","salesName","handlerName","ownerName").stream().anyMatch(k->text(p.get(k)).toLowerCase(Locale.ROOT).contains(keyword)))
            &&(text(q.get("customerId")).isBlank()||text(q.get("customerId")).equals(text(p.get("customerId"))))
            &&(text(q.get("contractId")).isBlank()||text(q.get("contractId")).equals(text(p.get("contractId"))))
            &&(role.isBlank()||((Set<?>)p.get("roleCodes")).contains(role))
            &&(recruitment.isBlank()||recruitment.equals(Boolean.TRUE.equals(p.get("recruitmentRequired"))?"1":"0"));
    }
    private Map<Long,Map<String,Object>> filtered(Map<Long,Map<String,Object>> projects,Map<String,String> q){var result=new LinkedHashMap<Long,Map<String,Object>>();projects.forEach((id,p)->{if(common(p,q))result.put(id,p);});return result;}
    public Map<Long,Long> contractProjectCounts(String perspective,Collection<Long> contracts){
        var counts=new LinkedHashMap<Long,Long>();
        for(var row:visibleContractProjects(perspective,contracts))counts.merge(num(row.get("contractId")),1L,Long::sum);
        return counts;
    }
    public List<Map<String,Object>> visibleContractProjects(String perspective,Collection<Long> contracts){
        access(Area.parse(perspective));var counts=new ArrayList<Map<String,Object>>();if(contracts.isEmpty())return counts;
        long actor=AuthContext.userId();var args=new ArrayList<Object>();args.add(tenant());args.addAll(contracts);
        var selected=rows("SELECT p.id,p.contract_id,p.name,p.service_settings_json FROM oa_delivery_project p JOIN oa_crm_contract c ON c.id=p.contract_id AND c.tenant_id=p.tenant_id JOIN oa_merchant m ON m.id=p.customer_id AND m.tenant_id=p.tenant_id WHERE p.tenant_id=? AND p.deleted=0 AND p.contract_id IN ("+String.join(",",Collections.nCopies(contracts.size(),"?"))+")",args.toArray());
        var relations=participation.relations(selected.stream().map(p->num(p.get("id"))).toList(),tenant(),Set.of(actor));
        for(var project:selected)if(!relations.getOrDefault(num(project.get("id")),Map.of()).getOrDefault(actor,Set.of()).isEmpty())counts.add(project);
        return counts;
    }
    public Set<Long> contractScope(String perspective,Map<String,String> query){
        var area=Area.parse(perspective);access(area);var q=new LinkedHashMap<>(query);if(area==Area.RECRUITMENT)q.putIfAbsent("recruitmentRequired","1");
        return contractScope(area,filtered(projects(),q).values(),q);
    }
    private Set<Long> contractScope(Area area,Collection<Map<String,Object>> projects,Map<String,String> query){
        var ids=contractRelationships.scope(projects,query,area==Area.CUSTOMER&&text(query.get("role")).isBlank()&&text(query.get("recruitmentRequired")).isBlank());
        // A clickable count must use the contract list's existing read permissions as well.
        return system.hasModuleAccess(AuthContext.userId(),341201)?contractReader.getObject().readableContractIds(ids):ids;
    }
    public Set<Long> customerScope(String perspective,Map<String,String> query){
        var area=Area.parse(perspective);access(area);var q=new LinkedHashMap<>(query);if(area==Area.RECRUITMENT)q.putIfAbsent("recruitmentRequired","1");
        return customerScope(area,filtered(projects(),q).values(),q);
    }
    private Set<Long> customerScope(Area area,Collection<Map<String,Object>> projects,Map<String,String> query){
        var linked=new HashSet<Long>();projects.forEach(p->linked.add(num(p.get("customerId"))));
        boolean personal=area==Area.CUSTOMER&&text(query.get("contractId")).isBlank()&&text(query.get("role")).isBlank()&&text(query.get("recruitmentRequired")).isBlank();
        String keyword=text(query.get("keyword")).trim().toLowerCase(Locale.ROOT);var ids=new LinkedHashSet<Long>();
        var customers=rows("SELECT id,tenant_id,name,owner_user_id FROM oa_merchant WHERE tenant_id=? AND status='0' AND public_pool='0'",tenant());
        for(var customer:customerAccess.filterRows(AuthContext.userId(),customers,"ownerUserId")){
            long id=num(customer.get("id"));boolean matches=(text(query.get("customerId")).isBlank()||num(query.get("customerId"))==id)&&(keyword.isBlank()||text(customer.get("name")).toLowerCase(Locale.ROOT).contains(keyword));
            if(linked.contains(id)||personal&&num(customer.get("ownerUserId"))==AuthContext.userId()&&matches)ids.add(id);
        }
        return ids;
    }
    public Map<String,Object> view(String perspective,Map<String,String> query){
        var area=Area.parse(perspective);access(area);
        query=new LinkedHashMap<>(query);if(area==Area.RECRUITMENT)query.putIfAbsent("recruitmentRequired","1");
        var all=projects();var selected=filtered(all,query);boolean money=money(area);
        var q=new LinkedHashMap<>(query);q.remove("status");q.remove("listStatus");
        // Keyword applies to the project portfolio as well as owned pre-project customers/contracts.
        Map<String,Object> result=money?financials.personalPortfolio(area.code,selected,q,false,0):new LinkedHashMap<>();
        var cards=new LinkedHashMap<String,Object>(contracts.object(result.get("summary")));cards.put("projectCount",selected.size());
        if(!money){cards.put("customerCount",selected.values().stream().map(p->p.get("customerId")).distinct().count());cards.put("contractCount",selected.values().stream().map(p->p.get("contractId")).distinct().count());}
        var contractIds=contractScope(area,selected.values(),q);
        cards.put("contractCount",contractIds.size());
        cards.put("customerCount",customerScope(area,selected.values(),q).size());
        var contractQuery=new LinkedHashMap<String,Object>();contractQuery.put("ownerUserId",AuthContext.userId());contractQuery.put("contractRelation","portfolio");contractQuery.put("portfolioPerspective",area.code);
        for(String key:List.of("keyword","customerId","contractId","role","recruitmentRequired"))if(query.containsKey(key))contractQuery.put("portfolio"+Character.toUpperCase(key.charAt(0))+key.substring(1),query.get(key));
        result.put("contractQuery",contractQuery);result.put("canViewContracts",system.hasModuleAccess(AuthContext.userId(),341201));
        var customerQuery=new LinkedHashMap<>(contractQuery);customerQuery.remove("contractRelation");customerQuery.put("customerRelation","portfolio");
        result.put("customerQuery",customerQuery);result.put("canViewCustomers",system.hasModuleAccess(AuthContext.userId(),340352));
        var list=new ArrayList<Map<String,Object>>();
        if(money)for(Object row:(List<?>)result.get("rows"))list.add(new LinkedHashMap<>(contracts.object(row)));else selected.values().forEach(p->list.add(new LinkedHashMap<>(p)));
        String state=query.getOrDefault("listStatus",query.getOrDefault("status","active"));if(state.isBlank())state="active";
        if(!Set.of("active","draft","paused","completed","cancelled","all").contains(state))throw new ApiException(400,"项目状态筛选无效");
        final String selectedState=state;list.removeIf(p->!selectedState.equals("all")&&!selectedState.equals(p.get("lifecycleStatus")));
        String sort=text(query.get("sort"));if(money&&Set.of("netReceivedAmount","grossMargin").contains(sort)&&(!sort.equals("grossMargin")||Boolean.TRUE.equals(result.get("canViewProfit"))))list.sort(Comparator.comparing((Map<String,Object> p)->decimal(p.get(sort))).reversed().thenComparing(p->text(p.get("createTime")),Comparator.reverseOrder()));
        int page=positive(query.get("pageNum"),1,Integer.MAX_VALUE),size=positive(query.get("pageSize"),20,100);int from=(int)Math.min((long)(page-1)*size,list.size());
        for(var row:list)row.remove("userRoles");
        result.put("perspective",area.code);result.put("recruitmentRequired",query.getOrDefault("recruitmentRequired",""));
        var pageRows=list.subList(from,Math.min(from+size,list.size()));
        long tenant=tenant();
        handovers.addListProgress(tenant,pageRows);
        spaceAccess.addListNavigation(pageRows,AuthContext.userId(),tenant);
        result.put("summary",cards);result.put("total",list.size());result.put("rows",pageRows);result.put("listStatus",state);
        result.put("canViewBusiness",money);result.put("canViewCommission",money);result.put("canViewProfit",money&&Boolean.TRUE.equals(result.get("canViewProfit")));
        if(!money){result.put("unassigned",List.of());result.put("pendingCosts",List.of());}
        var customers=new LinkedHashMap<Long,Map<String,Object>>();for(Object c:(List<?>)result.getOrDefault("customers",List.of())){var row=contracts.object(c);customers.put(num(row.get("id")),row);}all.values().forEach(p->customers.put(num(p.get("customerId")),Map.of("id",p.get("customerId"),"name",p.get("customerName"))));result.put("customers",customers.values());
        return result;
    }
    public Map<String,Object> detail(String perspective,long project,Map<String,String> query){var area=Area.parse(perspective);access(area);if(!money(area))throw new ApiException(403,"没有经营金额查看权限");var projects=projects();if(!projects.containsKey(project))throw new ApiException(403,"只能查看本人关联项目的金额明细");return financials.personalPortfolio(area.code,projects,query,true,project);}
    private int positive(String raw,int fallback,int max){if(raw==null||raw.isBlank())return fallback;try{int n=Integer.parseInt(raw);if(n<1||n>max)throw new NumberFormatException();return n;}catch(NumberFormatException e){throw new ApiException(400,"分页参数无效");}}
    private java.math.BigDecimal decimal(Object value){return value==null?java.math.BigDecimal.ZERO:new java.math.BigDecimal(value.toString());}
}
