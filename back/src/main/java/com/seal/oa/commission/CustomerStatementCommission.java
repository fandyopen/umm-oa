package com.seal.oa.commission;

import com.seal.oa.common.ApiException;
import com.seal.oa.oa.StatementAccounting;
import java.time.LocalDate;
import java.util.*;
import static com.seal.oa.commission.CommissionService.*;

/** Projects the bill's approved financial facts; reading never creates a commission ledger entry. */
final class CustomerStatementCommission {
    private CustomerStatementCommission() {}

    static List<Map<String,Object>> sources(CommissionService s,LocalDate cutoff) {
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
        Map<Long,Map<String,Object>> internalPeople=null;
        for(var row:sources) {
            var plan=row.get("planJson")==null?resolve(s,plans,row):s.object(row.get("planJson"));
            row.put("planJson",plan);
            var details=text(row.get("settlementDetailsJson")).isBlank()?Map.<String,Object>of():s.object(row.get("settlementDetailsJson"));
            if(plan.isEmpty()||!Boolean.TRUE.equals(details.get("manualEntry")) || !DepartmentCommissionCalculator.simple(s.object(s.object(plan.get("rule")).get("config"))))continue;
            row.put("customerAccounting",true);
            if(s.list(plan.get("participants")).isEmpty()){
                if(internalPeople==null){internalPeople=new HashMap<>();for(var person:s.rows("SELECT u.user_id,u.nick_name AS name,d.dept_name FROM sys_user u JOIN oa_hr_employee e ON e.user_id=u.user_id LEFT JOIN sys_dept d ON d.dept_id=u.dept_id AND d.tenant_id=u.tenant_id WHERE u.tenant_id=? AND u.status='0' AND u.del_flag='0' AND "+com.seal.oa.system.MemberIdentity.internalCondition("u"),s.tenant()))internalPeople.put(number(person.get("userId")),person);}
                var suggestions=new ArrayList<Map<String,Object>>();var rates=s.object(s.object(plan.get("rule")).get("config"));
                for(String side:List.of("development","pm")){
                    long user=number(row.get("development".equals(side)?"salesUserId":"managerUserId"));var person=internalPeople.get(user);
                    if(person!=null&&decimal(rates.get("development".equals(side)?"salesRate":"pmRate")).signum()>0)suggestions.add(Map.of("userId",user,"name",person.get("name"),"deptName",text(person.get("deptName")),"side",side,"share",100));
                }
                row.put("suggestedParticipants",suggestions);
            }
            if(row.get("attributionId")==null)row.put("attributionId",-number(row.get("statementId")));
            var invoice=StatementAccounting.invoiced(s.jdbc(),row.get("contractId"),text(row.get("termKey")));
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

    private static Map<String,Object> resolve(CommissionService s,List<Map<String,Object>> plans,Map<String,Object> row) {
        for(String type:row.get("projectCommissionEnabled")==null?List.of("project","contract"):List.of("project"))
            for(var plan:plans)if(type.equals(plan.get("entityType"))&&number(plan.get("entityId"))==number(row.get(type+"Id"))&&text(plan.get("effectiveMonth")).compareTo(text(row.get("serviceMonth")))<=0)return s.object(plan.get("snapshotJson"));
        return Map.of();
    }

    /** Only an explicit generate/recalculate command materializes the source identity for deduplication. */
    static void prepare(CommissionService s,LocalDate cutoff) {
        for(var row:sources(s,cutoff)) {
            if(!Boolean.TRUE.equals(row.get("customerAccounting"))||number(row.get("attributionId"))>=0||!"active".equals(row.get("statementStatus")))continue;
            var plan=s.object(row.get("planJson"));var input=s.object(row.get("inputJson"));
            if(s.object(row.get("resultJson")).isEmpty()||s.list(plan.get("participants")).isEmpty())continue;
            if(!text(input.get("accountingDate")).isBlank()&&day(input.get("accountingDate")).isAfter(cutoff))continue;
            try{s.checkCustomer(number(row.get("customerId")));}catch(ApiException e){if(e.code()==403)continue;throw e;}
            long attribution=s.insert("INSERT INTO oa_commission_attribution(tenant_id,customer_id,contract_id,term_key,rule_id,rule_json,participants_json,business_kind,basis_date,status,reason,create_by,source_type,settlement_mode) VALUES(?,?,?,?,0,?,?,'first',?,'confirmed','客户账单核定毛利与提成',?,'department','monthly')",s.tenant(),row.get("customerId"),row.get("contractId"),row.get("termKey"),s.json(plan.get("rule")),s.json(plan.get("participants")),text(row.get("serviceMonth"))+"-01",s.actor());
            s.jdbc().update("INSERT INTO oa_commission_statement_basis(statement_id,tenant_id,attribution_id,input_json,plan_json,result_json,create_by) VALUES(?,?,?,?,?,?,?)",row.get("statementId"),s.tenant(),attribution,s.json(input),s.json(plan),s.json(row.get("resultJson")),s.actor());
        }
    }
}
