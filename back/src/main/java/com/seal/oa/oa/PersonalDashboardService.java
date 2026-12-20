package com.seal.oa.oa;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.seal.oa.auth.AuthContext;
import com.seal.oa.common.ApiException;
import com.seal.oa.common.JdbcMaps;
import com.seal.oa.system.SystemService;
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
    private final JdbcTemplate jdbc;
    private final ObjectMapper json;
    private final SystemService system;
    private final ContractServiceConfiguration serviceConfiguration;
    private static final BigDecimal ZERO = new BigDecimal("0.00");
    private static final Map<String,String> ROLES = Map.of("sales","销售负责人","manager","项目负责人","owner","交付负责人","collaborator","协作人员","jobOwner","职位负责人","handler","办事负责人");
    public PersonalDashboardService(JdbcTemplate jdbc, ObjectMapper json, SystemService system,ContractServiceConfiguration serviceConfiguration) { this.jdbc=jdbc; this.json=json; this.system=system;this.serviceConfiguration=serviceConfiguration; }

    public Map<String,Object> dashboard(boolean customerView, Map<String,String> query) {
        var data = load(customerView, query);
        var projects = data.projects.values().stream().filter(p -> matches(p, query)).toList();
        var ids = new HashSet<Long>(); var customerIds = new HashSet<Long>(); var contractIds = new HashSet<Long>();
        projects.forEach(p -> { ids.add(id(p.get("id"))); customerIds.add(id(p.get("customerId"))); contractIds.add(id(p.get("contractId"))); });
        // Customer view also includes customers/contracts which have not yet produced a project.
        boolean projectFilter = !text(query.get("status")).isBlank() || !text(query.get("role")).isBlank();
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
        summary.put("signedAmount",signed); finishTotals(summary);
        if(money(summary.get("profitBaseAmount")).signum()==0){summary.put("grossMargin",null);summary.put("costAmount",null);}
        var visibleProjects = new ArrayList<Map<String,Object>>();
        for (var p : projects) { var row=new LinkedHashMap<>(p); if (!data.profit) redactProfit(row); visibleProjects.add(row); }
        String sort=text(query.get("sort"));
        if (Set.of("grossMargin","netReceivedAmount").contains(sort) && (!sort.equals("grossMargin") || data.profit))
            visibleProjects.sort(Comparator.comparing((Map<String,Object> p)->money(p.get(sort))).reversed().thenComparing(p->text(p.get("createTime")),Comparator.reverseOrder()));
        int size=integer(query.get("pageSize"),20,1,100), page=integer(query.get("pageNum"),1,1,Integer.MAX_VALUE);
        int from=(int)Math.min((long)(page-1)*size,visibleProjects.size());
        var pending = new ArrayList<Map<String,Object>>();
        if (customerView) for (var charge : unassigned) { var row=publicCharge(charge,data.period,data.profit); row.put("customerName",data.customers.getOrDefault(id(charge.get("customerId")),Map.of()).get("name")); row.put("contractName",data.contracts.getOrDefault(id(charge.get("contractId")),Map.of()).get("name")); pending.add(row); }
        if (!data.profit) redactProfit(summary);
        var result=new LinkedHashMap<String,Object>();
        result.put("summary",summary); result.put("rows",visibleProjects.subList(from,Math.min(from+size,visibleProjects.size()))); result.put("total",visibleProjects.size());
        result.put("unassigned",pending); result.put("canViewProfit",data.profit); result.put("perspective",customerView?"customer":"delivery"); result.put("asOf",data.period.cutoff.toString());
        result.put("pendingCosts",customerView&&data.profit?pendingCosts:List.of());
        result.put("customers",data.customers.values().stream().map(c->Map.of("id",c.get("id"),"name",c.get("name"))).toList());
        return result;
    }

    public Map<String,Object> detail(boolean customerView,long project,Map<String,String> query) {
        var data=load(customerView,query); var p=data.projects.get(project);
        if(p==null)throw new ApiException(403,"只能查看本人关联项目的看板明细");
        var result=new LinkedHashMap<>(p); if(!data.profit)redactProfit(result);
        result.put("charges",data.charges.stream().filter(c->id(c.get("projectId"))==project)
                .filter(c->data.period.selected(text(c.get("serviceMonth")))||hasPeriodCash(c,data.period)).map(c->publicCharge(c,data.period,data.profit)).toList());
        result.put("costRecords",data.profit?data.costRecords.stream().filter(c->id(c.get("projectId"))==project&&data.period.selected(month(c.get("businessDate")))).map(c->{var r=new LinkedHashMap<>(c);r.remove("projectId");return r;}).toList():List.of());
        result.put("canViewProfit",data.profit); return result;
    }

    private record Data(Map<Long,Map<String,Object>> customers,Map<Long,Map<String,Object>> contracts,Map<Long,Map<String,Object>> projects,List<Map<String,Object>> charges,List<Map<String,Object>> costRecords,Period period,boolean profit) {}
    private Data load(boolean customerView,Map<String,String> query) {
        long user=AuthContext.userId(),tenant=system.requireCurrentUser().tenantId(),module=customerView?341207:341804;
        if(!system.hasModuleAccess(user,module))throw new ApiException(403,"没有我的看板访问权限");
        boolean profit=system.hasModuleAction(user,module,"view_profit"); var period=new Period(query);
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
                JOIN oa_merchant m ON m.id=p.customer_id AND m.tenant_id=p.tenant_id AND c.customer_id=m.id WHERE p.tenant_id=? ORDER BY p.create_time DESC,p.id DESC
                """,tenant));
        var roles=new HashMap<Long,Set<String>>();var contractProjects=new HashMap<Long,List<Long>>();
        for(var p:allProjects.values()) {long key=id(p.get("id"));var set=new LinkedHashSet<String>();roles.put(key,set);if(id(p.get("managerUserId"))==user)set.add("manager");if(id(customers.getOrDefault(id(p.get("customerId")),Map.of()).get("ownerUserId"))==user)set.add("sales");contractProjects.computeIfAbsent(id(p.get("contractId")),k->new ArrayList<>()).add(key);}
        for(var m:rows("SELECT pm.project_id,pm.member_role FROM oa_delivery_project_member pm JOIN oa_delivery_project p ON p.id=pm.project_id WHERE p.tenant_id=? AND pm.user_id=?",tenant,user))roles.getOrDefault(id(m.get("projectId")),new HashSet<>()).add("owner".equals(m.get("memberRole"))?"owner":"collaborator");
        var jobProjects=new HashMap<Long,Long>();
        for(var j:rows("""
                SELECT pj.project_id,j.id,j.owner_user_id,j.collaborators_json FROM oa_delivery_project_job pj
                JOIN oa_delivery_project p ON p.id=pj.project_id JOIN oa_recruit_job j ON j.id=pj.job_id AND j.tenant_id=p.tenant_id
                WHERE p.tenant_id=? AND j.status<>'deleted'
                """,tenant)) {long project=id(j.get("projectId"));jobProjects.put(id(j.get("id")),project);var set=roles.getOrDefault(project,new HashSet<>());if(id(j.get("ownerUserId"))==user)set.add("jobOwner");if(array(j.get("collaboratorsJson")).stream().anyMatch(v->id(v)==user))set.add("collaborator");}
        for(var f:rows("SELECT f.project_id FROM oa_project_service_form f JOIN oa_delivery_project p ON p.id=f.project_id WHERE p.tenant_id=? AND f.handler_user_id=? AND f.status IN ('active','completed')",tenant,user))roles.getOrDefault(id(f.get("projectId")),new HashSet<>()).add("handler");
        var projects=new LinkedHashMap<Long,Map<String,Object>>();
        for(var p:allProjects.values()) {var set=roles.get(id(p.get("id")));boolean related=customerView?set.contains("sales"):set.stream().anyMatch(r->!r.equals("sales"));if(!related)continue;
            var c=contracts.get(id(p.get("contractId")));if(c==null)continue;var snapshot=serviceConfiguration.snapshot(id(c.get("id")),id(c.get("effectiveVersion")),object(c.get("snapshotJson")));
            p.put("customerName",customers.getOrDefault(id(p.get("customerId")),Map.of()).get("name"));p.put("contractName",c.get("name"));p.put("contractCode",c.get("code"));p.put("roleCodes",set);p.put("roles",set.stream().map(ROLES::get).toList());
            String status=text(p.get("status"));var config=object(snapshot.get("serviceConfig"));
            p.put("lifecycleStatus",Set.of("completed","cancelled","paused").contains(status)?status:id(p.get("managerUserId"))==0?"manager_unassigned":ContractServiceType.requiresRecruitment(config)?status:"active");projects.put(id(p.get("id")),p);
        }
        if(customerView)customers.entrySet().removeIf(e->id(e.getValue().get("ownerUserId"))!=user);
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
            boolean automatic=manual&&StatementAccounting.automatic(details);
            boolean verified=manual?StatementAccounting.confirmed(details,automatic?StatementAccounting.invoiced(jdbc,c.get("id"),key):ZERO):StatementPayrollReview.reviewed(details);
            charge.put("costVerified",verified);charge.put("costAmount",verified?money(s.get("directCostAmount")):ZERO);charge.put("grossMargin",verified?(manual?money(s.get("grossMargin")):money(s.get("amount")).subtract(money(s.get("directCostAmount")))):null);charge.put("serviceFeeAmount",money(s.get("serviceFeeAmount")));charge.put("costHint",verified?(manual?"财务手工核定的成本和毛利":"按已确认账单的核定成本估算，尚非最终净利润"):"财务尚未核定成本和毛利");
            if(automatic) {
                charge.put("profitBasisAmount",money(details.get("accountingBasisAmount")));
                if(verified)charge.put("costAmount",money(s.get("directCostAmount")).add(money(details.get("accountingTaxAmount"))));
                charge.put("costHint",verified?"按实际开票基数减去财务核定成本和未计入成本的项目税费计算":"尚未按实际开票核定，或开票金额变化待财务复核");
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
        // Never pass another project's facts to a participant, even when it shares a contract.
        charges.removeIf(c->id(c.get("projectId"))>0&&!projects.containsKey(id(c.get("projectId"))));
        for(var p:projects.values()) {long key=id(p.get("id"));var facts=charges.stream().filter(c->id(c.get("projectId"))==key).toList();p.putAll(totals(facts,period));
            long external=costRecords.stream().filter(c->id(c.get("projectId"))==key&&period.selected(month(c.get("businessDate")))).count();p.put("externalCostCount",external);
            boolean missing=facts.stream().noneMatch(c->period.selected(text(c.get("serviceMonth"))));boolean pending=missing||id(p.get("unknownCostCount"))>0||external>0;
            p.put("costPending",pending);p.put("costStatus",missing?"暂无已确认结算":external>0?"另有成本登记待核对":pending?"成本待核对":"按核定账单估算");
            if(external>0 || money(p.get("profitBaseAmount")).signum()==0) {p.put("grossMargin",null);p.put("costAmount",null);p.put("grossMarginRate",null);p.put("profitBaseAmount",ZERO);}
        }
        return new Data(customers,contracts,projects,charges,costRecords,period,profit);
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
    private void redactProfit(Map<String,Object> row) {for(String key:List.of("costAmount","grossMargin","grossMarginRate","profitBaseAmount","costHint","externalCostCount"))row.remove(key);}
    private boolean hasPeriodCash(Map<String,Object> charge,Period period) {return events(charge).stream().anyMatch(e->period.selected(month(e.get("date")))&&period.beforeCutoff(e.get("date")));}
    private boolean matches(Map<String,Object> p,Map<String,String> q) {return (text(q.get("customerId")).isBlank()||text(q.get("customerId")).equals(text(p.get("customerId"))))&&(text(q.get("status")).isBlank()||text(q.get("status")).equals(text(p.get("lifecycleStatus"))))&&(text(q.get("role")).isBlank()||((Set<?>)p.get("roleCodes")).contains(q.get("role")))&&keywordMatches(p,q);}
    private boolean customerMatches(Map<String,Object> c,Map<String,String> q) {return (text(q.get("customerId")).isBlank()||text(q.get("customerId")).equals(text(c.get("id"))))&&(text(q.get("keyword")).isBlank()||text(c.get("name")).toLowerCase(Locale.ROOT).contains(text(q.get("keyword")).trim().toLowerCase(Locale.ROOT)));}
    private boolean keywordMatches(Map<String,Object> row,Map<String,String> q) {String keyword=text(q.get("keyword")).trim().toLowerCase(Locale.ROOT);return keyword.isBlank()||List.of("name","code","customerName","contractName","contractCode").stream().anyMatch(k->text(row.get(k)).toLowerCase(Locale.ROOT).contains(keyword));}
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
