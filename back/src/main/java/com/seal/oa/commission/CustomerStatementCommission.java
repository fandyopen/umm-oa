package com.seal.oa.commission;

import com.seal.oa.common.ApiException;
import com.seal.oa.oa.StatementAccounting;
import java.time.LocalDate;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.*;
import static com.seal.oa.commission.CommissionService.*;

/** Projects the bill's approved financial facts; reading never creates a commission ledger entry. */
final class CustomerStatementCommission {
    private CustomerStatementCommission() {}

    static List<Map<String,Object>> sources(CommissionService s,LocalDate cutoff) {
        return sources(s,cutoff,null,"");
    }

    private static List<Map<String,Object>> sources(CommissionService s,LocalDate cutoff,Set<Long> projects,String start) {
        var plans=s.rows("SELECT * FROM oa_commission_plan WHERE tenant_id=? ORDER BY effective_month DESC,id DESC",s.tenant());
        var sources=s.rows("""
            SELECT b.id AS statement_id,b.project_id,b.contract_id,b.service_month,b.term_key,
                   b.status AS statement_status,b.amount AS bill_amount,b.direct_cost_amount,
                   b.gross_margin AS bill_gross_margin,b.commissionable_amount,b.settlement_details_json,
                   p.name AS project_name,p.manager_user_id,m.owner_user_id AS sales_user_id,c.name AS contract_name,c.customer_id,m.name AS customer_name,
                   x.attribution_id,x.plan_json,x.input_json,x.result_json,pc.enabled AS project_commission_enabled
            FROM oa_crm_contract_monthly_settlement b
            JOIN oa_delivery_project p ON p.id=b.project_id AND p.tenant_id=?
            JOIN oa_crm_contract c ON c.id=b.contract_id AND c.tenant_id=p.tenant_id
            JOIN oa_merchant m ON m.id=c.customer_id AND m.tenant_id=p.tenant_id
            LEFT JOIN oa_commission_statement_basis x ON x.statement_id=b.id AND x.tenant_id=p.tenant_id
            LEFT JOIN oa_project_commission_selection pc ON pc.project_id=p.id AND pc.tenant_id=p.tenant_id
            WHERE b.service_month<=? AND (pc.enabled IS NULL OR pc.enabled=1 OR x.statement_id IS NOT NULL)
              AND (x.statement_id IS NOT NULL OR (b.status='active' AND p.deleted=0 AND c.deleted=0
                AND NOT EXISTS(SELECT 1 FROM oa_commission_attribution a WHERE a.tenant_id=p.tenant_id
                  AND a.contract_id=c.id AND a.source_type<>'department' AND a.status='confirmed')))
            ORDER BY b.service_month,b.id
            """,s.tenant(),cutoff.toString().substring(0,7));
        if(projects!=null)sources=sources.stream().filter(r->projects.contains(number(r.get("projectId")))&&text(r.get("serviceMonth")).compareTo(start)>=0).toList();
        Map<Long,Map<String,Object>> internalPeople=null;
        for(var row:sources) {
            var plan=row.get("planJson")==null?resolve(s,plans,row):s.object(row.get("planJson"));
            row.put("planJson",plan);
            var details=text(row.get("settlementDetailsJson")).isBlank()?Map.<String,Object>of():s.object(row.get("settlementDetailsJson"));
            if(plan.isEmpty()||!Boolean.TRUE.equals(details.get("manualEntry")) || !DepartmentCommissionCalculator.simple(s.object(s.object(plan.get("rule")).get("config"))))continue;
            row.put("customerAccounting",true);
            // A released role is frozen. A later assignment may still fill an entirely missing role.
            if(row.get("attributionId")!=null){
                row.put("frozenPeople",s.list(plan.get("participants")));
                var current=resolve(s,plans,row);
                if(!current.isEmpty()&&Objects.equals(s.object(current.get("rule")).get("code"),s.object(plan.get("rule")).get("code"))){
                    var original=s.list(plan.get("participants"));
                    var extended=new ArrayList<>(original);
                    for(var person:s.list(current.get("participants")))if(original.stream().noneMatch(p->p.get("side").equals(person.get("side"))))extended.add(person);
                    plan.put("participants",extended);
                }
            }
            var assigned=s.list(plan.get("participants"));
            var rates=s.object(s.object(plan.get("rule")).get("config"));
            var missing=SIDES.stream().filter(side->decimal(rates.get(rateKey(side))).signum()>0
                    &&assigned.stream().noneMatch(p->side.equals(p.get("side")))).toList();
            if(!missing.isEmpty()){
                if(internalPeople==null){internalPeople=new HashMap<>();for(var person:s.rows("SELECT u.user_id,u.nick_name AS name,d.dept_name FROM sys_user u JOIN oa_hr_employee e ON e.user_id=u.user_id LEFT JOIN sys_dept d ON d.dept_id=u.dept_id AND d.tenant_id=u.tenant_id WHERE u.tenant_id=? AND u.status='0' AND u.del_flag='0' AND "+com.seal.oa.system.MemberIdentity.internalCondition("u"),s.tenant()))internalPeople.put(number(person.get("userId")),person);}
                var suggestions=new ArrayList<>(assigned);
                for(String side:List.of("development","pm")){
                    long user=number(row.get("development".equals(side)?"salesUserId":"managerUserId"));var person=internalPeople.get(user);
                    if(person!=null&&missing.contains(side))suggestions.add(Map.of("userId",user,"name",text(person.get("name")),"deptName",text(person.get("deptName")),"side",side,"share",100,"suggested",true));
                }
                row.put("suggestedParticipants",suggestions);
                row.put("missingSides",missing.stream().filter(side->suggestions.stream().noneMatch(p->side.equals(p.get("side")))).toList());
            }
            if(row.get("attributionId")==null)row.put("attributionId",-number(row.get("statementId")));
            var invoice="invoice".equals(details.get("accountingBasisSource"))?StatementAccounting.invoiced(s.jdbc(),row.get("contractId"),text(row.get("termKey"))):BigDecimal.ZERO;
            String date=text(details.get("accountingTime"));
            var input=new LinkedHashMap<String,Object>();
            input.put("source","customerStatement");input.put("accountingDate",date.length()>=10?date.substring(0,10):"");
            row.put("inputJson",input);
            row.put("resultJson",Map.of());
            if(!StatementAccounting.confirmed(details,invoice,money(row.get("billAmount"))))continue;
            var config=s.object(s.object(plan.get("rule")).get("config"));
            var base=StatementAccounting.commissionBase(row,details).max(java.math.BigDecimal.ZERO);
            var result=DepartmentCommissionCalculator.calculate(base,Map.of(),config,s.object(plan.get("options")),text(row.get("serviceMonth")));
            var total=s.object(result.get("due")).values().stream().map(CommissionService::decimal).reduce(java.math.BigDecimal.ZERO,java.math.BigDecimal::add);
            result.put("invoiceAmount",money(details.get("accountingBasisAmount")));result.put("accountingBasisAmount",money(details.get("accountingBasisAmount")));result.put("grossMargin",money(row.get("billGrossMargin")));
            result.put("commissionableAmount",base);result.put("commissionBasis",details.getOrDefault("commissionBasis","gross_margin"));
            result.put("directCostAmount",money(row.get("directCostAmount")));result.put("tax",money(details.get("accountingTaxAmount")));
            result.put("residual",money(row.get("billGrossMargin")).subtract(total));result.put("qualified",true);
            String profitType=ProjectNetProfitFormula.type(s.object(plan.get("rule")));
            if(!profitType.isBlank())result.putAll(ProjectNetProfitFormula.calculate(profitType,row.get("billGrossMargin"),s.object(result.get("due"))));
            row.put("resultJson",result);
        }
        return sources;
    }

    static final List<String> SIDES=List.of("development","pm","commercial","backoffice");
    static String rateKey(String side){return "development".equals(side)?"salesRate":side+"Rate";}

    // Split the full entitlement first. Each person's two balances always add up to the same cents.
    record Cash(BigDecimal bill,BigDecimal net) {
        BigDecimal applied(){return net.max(BigDecimal.ZERO).min(bill.max(BigDecimal.ZERO));}
        BigDecimal ratio(){return bill.signum()<=0?BigDecimal.ZERO:applied().divide(bill,12,RoundingMode.HALF_UP);}
        BigDecimal received(BigDecimal total){return bill.signum()<=0?money(0):total.multiply(applied()).divide(bill,2,RoundingMode.HALF_UP);}
    }

    static List<Map<String,Object>> portfolio(CommissionService s,LocalDate cutoff,String start,Set<Long> projects,
                                              Set<Long> users,boolean profit,boolean business) {
        var rows=new ArrayList<Map<String,Object>>();
        if(projects.isEmpty()||users.isEmpty())return rows;
        var sources=sources(s,cutoff,projects,start);
        var receipts=new DepartmentCommissionService.Receipts(s,sources,cutoff);
        var reviews=new CommissionReview(s,cutoff,false);
        for(var source:sources){
            if(!Boolean.TRUE.equals(source.get("customerAccounting"))||!"active".equals(source.get("statementStatus")))continue;
            var result=s.object(source.get("resultJson"));var input=s.object(source.get("inputJson"));
            if(!result.isEmpty()&&text(input.get("accountingDate")).compareTo(cutoff.toString())>0)continue;
            var plan=s.object(source.get("planJson"));var config=s.object(s.object(plan.get("rule")).get("config"));
            var people=s.list(source.getOrDefault("suggestedParticipants",plan.get("participants")));
            if(people.stream().noneMatch(p->users.contains(number(p.get("userId")))))continue;
            Cash cash=null;
            try{cash=new Cash(money(source.get("billAmount")),receipts.net(source));}
            catch(ApiException ex){if(ex.code()!=409)throw ex;} // No release until finance reconciles the receipt.
            for(String side:SIDES){
                var team=people.stream().filter(p->side.equals(p.get("side"))).toList();
                var due=money(s.object(result.getOrDefault("due",Map.of())).get(side));
                if(team.isEmpty()||decimal(config.get(rateKey(side))).signum()<=0)continue;
                var totals=s.split(due,team);
                for(int i=0;i<team.size();i++){
                    var person=team.get(i);long user=number(person.get("userId"));if(!users.contains(user))continue;
                    var state=reviews.state(source,person,totals.get(i),cash);
                    var detail=new LinkedHashMap<String,Object>();
                    for(String key:List.of("statementId","projectId","projectName","serviceMonth"))detail.put(key,source.get(key));
                    detail.put("name",person.get("name"));detail.put("role",DepartmentCommissionService.label(side));
                    state.employee(s,detail,profit,business);
                    rows.add(Map.of("userId",user,"contractId",source.get("contractId"),"projectId",source.get("projectId"),
                            "period",source.get("serviceMonth"),"side",side,"detail",detail));
                }
            }
        }
        return rows;
    }

    private static Map<String,Object> resolve(CommissionService s,List<Map<String,Object>> plans,Map<String,Object> row) {
        for(String type:row.get("projectCommissionEnabled")==null?List.of("project","contract"):List.of("project"))
            for(var plan:plans)if(type.equals(plan.get("entityType"))&&number(plan.get("entityId"))==number(row.get(type+"Id"))&&text(plan.get("effectiveMonth")).compareTo(text(row.get("serviceMonth")))<=0)return s.object(plan.get("snapshotJson"));
        return Map.of();
    }

    /** Only an explicit generate/recalculate command materializes the source identity for deduplication. */
    static void prepare(CommissionService s,LocalDate cutoff) {
        var sources=sources(s,cutoff);
        var receipts=new DepartmentCommissionService.Receipts(s,sources,cutoff);
        var reviews=new CommissionReview(s,cutoff,false);
        for(var row:sources) {
            if(!Boolean.TRUE.equals(row.get("customerAccounting"))||!"active".equals(row.get("statementStatus")))continue;
            var plan=s.object(row.get("planJson"));var input=s.object(row.get("inputJson"));
            var people=s.list(row.getOrDefault("suggestedParticipants",plan.get("participants")));
            if(s.object(row.get("resultJson")).isEmpty()||people.isEmpty())continue;
            if(!text(input.get("accountingDate")).isBlank()&&day(input.get("accountingDate")).isAfter(cutoff))continue;
            try{s.checkCustomer(number(row.get("customerId")));}catch(ApiException e){if(e.code()==403)continue;throw e;}
            var cash=new Cash(money(row.get("billAmount")),receipts.net(row));
            if(cash.net().signum()<=0)continue;
            var original=s.list(row.get("frozenPeople"));
            var frozen=new ArrayList<>(original);
            boolean ready=false;
            var due=s.object(s.object(row.get("resultJson")).get("due"));
            for(String side:SIDES){
                if(original.stream().anyMatch(p->side.equals(p.get("side"))))continue;
                var team=people.stream().filter(p->side.equals(p.get("side"))).toList();
                var totals=s.split(money(due.get(side)),team);boolean confirmed=false;
                for(int i=0;i<team.size();i++){
                    var state=reviews.state(row,team.get(i),totals.get(i),cash);
                    if(state.current()){confirmed=true;if(state.paid().signum()>0)ready=true;}
                }
                if(confirmed)for(var member:team){var copy=new LinkedHashMap<>(member);copy.remove("suggested");frozen.add(copy);}
            }
            if(!ready)continue;
            plan.put("participants",frozen);
            if(number(row.get("attributionId"))>0){
                // Only append newly confirmed roles, never replace a previously settled team.
                s.jdbc().update("UPDATE oa_commission_statement_basis SET plan_json=? WHERE tenant_id=? AND statement_id=?",
                        s.json(plan),s.tenant(),row.get("statementId"));
                s.jdbc().update("UPDATE oa_commission_attribution SET participants_json=? WHERE tenant_id=? AND id=?",
                        s.json(frozen),s.tenant(),row.get("attributionId"));
                continue;
            }
            long attribution=s.insert("INSERT INTO oa_commission_attribution(tenant_id,customer_id,contract_id,term_key,rule_id,rule_json,participants_json,business_kind,basis_date,status,reason,create_by,source_type,settlement_mode) VALUES(?,?,?,?,0,?,?,'first',?,'confirmed','客户账单核定毛利与提成',?,'department','monthly')",s.tenant(),row.get("customerId"),row.get("contractId"),row.get("termKey"),s.json(plan.get("rule")),s.json(plan.get("participants")),text(row.get("serviceMonth"))+"-01",s.actor());
            s.jdbc().update("INSERT INTO oa_commission_statement_basis(statement_id,tenant_id,attribution_id,input_json,plan_json,result_json,create_by) VALUES(?,?,?,?,?,?,?)",row.get("statementId"),s.tenant(),attribution,s.json(input),s.json(plan),s.json(row.get("resultJson")),s.actor());
        }
    }
}
