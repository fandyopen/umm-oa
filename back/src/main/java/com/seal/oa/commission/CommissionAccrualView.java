package com.seal.oa.commission;

import com.seal.oa.common.ApiException;
import java.math.BigDecimal;
import java.time.*;
import java.util.*;
import static com.seal.oa.commission.CommissionService.*;
import static com.seal.oa.commission.DepartmentCommissionCalculator.pct;

/** Read-only entitlement and readiness. These rows never become payroll/commission ledger entries. */
final class CommissionAccrualView {
    private CommissionAccrualView() {}
    static List<Map<String,Object>> load(CommissionService s,String month,LocalDate cutoff,long excluded,
                                         CommissionService.Calculation live) {
        var plans=s.rows("SELECT * FROM oa_commission_plan WHERE tenant_id=? ORDER BY effective_month DESC,id DESC",s.tenant());
        var sources=new ArrayList<>(CustomerStatementCommission.sources(s,cutoff).stream().filter(r->"active".equals(r.get("statementStatus"))).toList());
        var receipts=new DepartmentCommissionService.Receipts(s,sources,cutoff);
        var reviews=new CommissionReview(s,cutoff,true);
        var projectsWithBill=new HashSet<Long>();
        sources.stream().filter(r->month.equals(r.get("serviceMonth"))).forEach(r->projectsWithBill.add(number(r.get("projectId"))));
        for(var p:s.rows("""
            SELECT p.id AS project_id,p.name AS project_name,p.contract_id,c.name AS contract_name,
                   c.customer_id,m.name AS customer_name,pc.enabled AS project_commission_enabled
            FROM oa_delivery_project p JOIN oa_crm_contract c ON c.id=p.contract_id AND c.tenant_id=p.tenant_id
            JOIN oa_merchant m ON m.id=c.customer_id AND m.tenant_id=c.tenant_id
            LEFT JOIN oa_project_commission_selection pc ON pc.project_id=p.id AND pc.tenant_id=p.tenant_id
            WHERE p.tenant_id=? AND p.deleted=0 AND p.status IN ('unassigned','pending','active','guarantee')
              AND c.deleted=0 AND c.status='active' AND c.effective_version>0 AND c.billing_mode='monthly'
              AND p.create_time<=? AND (pc.enabled IS NULL OR pc.enabled=1)
              AND NOT EXISTS(SELECT 1 FROM oa_commission_attribution a WHERE a.tenant_id=p.tenant_id
                AND a.contract_id=c.id AND a.source_type<>'department' AND a.status='confirmed')
            """,s.tenant(),cutoff.plusDays(1).atStartOfDay())) {
            if(projectsWithBill.contains(number(p.get("projectId")))||p.get("projectCommissionEnabled")!=null)continue;
            p.put("serviceMonth",month);p.put("statementId",0);sources.add(p);
        }
        var reserved=new HashMap<String,BigDecimal>();
        for(var r:s.rows("SELECT l.attribution_id,l.user_id,l.side,SUM(l.amount) AS amount FROM oa_commission_line l JOIN oa_commission_batch b ON b.id=l.batch_id WHERE b.tenant_id=? AND b.id<>? AND b.status IN ('draft','approving','approved','linked') GROUP BY l.attribution_id,l.user_id,l.side",s.tenant(),excluded))reserved.put(key(r.get("attributionId"),r.get("userId"),r.get("side")),money(r.get("amount")));
        var periodKeys=new HashSet<String>();
        for(var line:s.rows("SELECT DISTINCT l.attribution_id,l.user_id,l.side FROM oa_commission_line l JOIN oa_commission_batch b ON b.id=l.batch_id WHERE b.tenant_id=? AND b.period=? AND b.status IN ('approving','approved','linked')",s.tenant(),month))
            periodKeys.add(key(line.get("attributionId"),line.get("userId"),line.get("side")));
        var calculated=new HashMap<String,Map<String,Object>>();
        if(live!=null)for(var source:live.overview())for(var person:s.list(source.get("participants")))calculated.put(key(source.get("id"),person.get("userId"),person.get("side")),person);
        var result=new ArrayList<Map<String,Object>>();
        for(var source:sources) {
            try{s.checkCustomer(number(source.get("customerId")));}catch(ApiException e){if(e.code()==403)continue;throw e;}
            var plan=source.get("planJson")==null?resolve(s,plans,source):s.object(source.get("planJson"));
            if(plan.isEmpty())continue;
            var input=source.get("inputJson")==null?Map.<String,Object>of():s.object(source.get("inputJson"));
            var basis=source.get("resultJson")==null?Map.<String,Object>of():s.object(source.get("resultJson"));
            long statement=number(source.get("statementId"));
            BigDecimal invoice=statement==0?money(0):s.moneyValue("SELECT COALESCE(SUM(amount),0) FROM oa_finance_record WHERE contract_id=? AND term_key=? AND record_type='invoice' AND status='confirmed'",source.get("contractId"),source.get("termKey"));
            var reasons=new ArrayList<String>();String action="";BigDecimal cash=money(0);boolean cashValid=true;
            boolean billBased=Boolean.TRUE.equals(source.get("customerAccounting"));
            if(statement==0){reasons.add("待确认本月客户账单");action="statement";}
            else {
                if(!billBased&&invoice.signum()<=0){reasons.add("待登记实际开票");action="invoice";}
                if(basis.isEmpty()){reasons.add("待在客户账单核定毛利／提成");if(action.isEmpty())action="basis";}
                else if(!billBased&&invoice.compareTo(money(basis.get("invoiceAmount")))!=0){reasons.add("开票金额变化，待重新核定");if(action.isEmpty())action="basis";}
                try{cash=receipts.net(source);}catch(ApiException e){cashValid=false;reasons.add(e.getMessage());if(action.isEmpty())action="receipt";}
            }
            boolean full=!billBased&&"full".equals(s.object(plan.get("options")).get("cashPolicy"));
            if(statement>0&&cash.signum()<=0){reasons.add(full?"待收齐本账单回款（尚未回款）":"尚未回款，回款后按比例释放");if(action.isEmpty())action="receipt";}
            else if(!billBased&&statement>0&&full&&cash.compareTo(money(source.get("billAmount")))<0){reasons.add("回款未收齐，当前方案要求收齐后结算");if(action.isEmpty())action="receipt";}
            boolean known=!basis.isEmpty()&&(billBased||invoice.signum()>0&&invoice.compareTo(money(basis.get("invoiceAmount")))==0);
            if(!text(input.get("accountingDate")).isBlank()&&day(input.get("accountingDate")).isAfter(cutoff)){known=false;reasons.add("提成核定日期晚于本次截止日");}
            boolean unconfirmedPeople=source.containsKey("suggestedParticipants");
            if(unconfirmedPeople&&!billBased){reasons.add("待确认项目提成人员及份额");action="plan";}
            if(known&&!Boolean.TRUE.equals(basis.get("qualified")))reasons.add("未满足利润门槛，暂缓释放");
            boolean released=!text(input.get("riskReleaseDate")).isBlank()&&!day(input.get("riskReleaseDate")).isAfter(cutoff);
            var payment=new CustomerStatementCommission.Cash(money(source.get("billAmount")),cash);
            BigDecimal ratio=billBased?payment.ratio():invoice.signum()>0?cash.max(BigDecimal.ZERO).min(invoice).divide(invoice,8,java.math.RoundingMode.HALF_UP):BigDecimal.ZERO;
            if(!billBased&&full&&cash.compareTo(money(source.get("billAmount")))<0||!Boolean.TRUE.equals(basis.get("qualified")))ratio=BigDecimal.ZERO;
            var participants=unconfirmedPeople?s.list(source.get("suggestedParticipants")):s.list(plan.get("participants"));
            for(String side:new LinkedHashSet<>(participants.stream().map(p->text(p.get("side"))).toList())) {
                var team=participants.stream().filter(p->side.equals(p.get("side"))).toList();
                boolean basic=Set.of("development","commercial","pm","backoffice").contains(side);
                var due=money(s.object(basis.getOrDefault("due",Map.of())).get(side));
                var earned=money(due.multiply(ratio));
                var held=Set.of("development","pm").contains(side)&&!released?pct(earned,basis.get("riskRate")):money(0);
                var dues=s.split(due,team);var eligible=billBased?dues.stream().map(payment::received).toList():s.split(earned.subtract(held),team);
                for(int index=0;index<team.size();index++) {
                    var person=team.get(index);var row=new LinkedHashMap<String,Object>();
                    for(String field:List.of("statementId","projectId","projectName","contractId","contractName","customerId","customerName","serviceMonth"))row.put(field,source.get(field));
                    row.put("attributionId",source.get("attributionId"));
                    row.put("userId",person.get("userId"));row.put("name",person.get("name"));row.put("deptName",person.get("deptName"));row.put("side",side);row.put("share",person.get("share"));row.put("ruleName",s.object(plan.get("rule")).get("name"));
                    row.put("rule",plan.get("rule"));row.put("calculation",basis);row.put("grossMargin",basis.isEmpty()?null:basis.get("grossMargin"));row.put("commissionBase",basis.isEmpty()?null:basis.getOrDefault("commissionableAmount",basis.get("grossMargin")));row.put("reservedAmount",reserved.getOrDefault(key(source.get("attributionId"),person.get("userId"),side),money(0)));
                    row.put("rate",s.object(s.object(plan.get("rule")).get("config")).get(switch(side){case "development"->"salesRate";case "pm"->"pmRate";case "commercial"->"commercialRate";default->"backofficeRate";}));
                    row.put("key","progress:"+statement+":"+source.get("projectId")+":"+side+":"+person.get("userId"));row.put("accrualOnly",true);
                    var messages=new ArrayList<>(reasons);BigDecimal accrued=null,available=null,waiting=null;
                    String ledgerKey=key(source.get("attributionId"),person.get("userId"),side);
                    if(known&&basic){accrued=dues.get(index);if(cashValid){available=eligible.get(index).subtract(reserved.getOrDefault(ledgerKey,money(0)));waiting=accrued.subtract(eligible.get(index)).max(BigDecimal.ZERO);}if(held.signum()>0)messages.add("含风险暂扣，待确认释放日期");}
                    else if(!basic){var actual=calculated.get(ledgerKey);if(actual!=null){available=money(actual.get("eligible")).subtract(money(actual.get("reserved")));}messages.add("季度／团队等奖励按汇总条件计算，详见核算依据");}
                    if(billBased){
                        if(!basic||decimal(row.get("rate")).signum()<=0)continue;
                        row.put("billAmount",payment.bill());row.put("receiptPercent",money(payment.ratio().movePointRight(2)));
                        row.put("receivedCommission",known&&cashValid?eligible.get(index):null);
                        if(known&&cashValid){
                            var state=reviews.state(source,person,dues.get(index),payment);
                            state.finance(row,payment);row.put("suggested",Boolean.TRUE.equals(person.get("suggested")));
                            waiting=money(row.get("reviewEstimated"));row.put("receivedCommission",row.get("reviewReceived"));
                            if(!state.current()){
                                messages.add(0,state.visible().isEmpty()?"待财务人员核查":"金额有变动，待财务重新核查");
                                available=null;
                            }else{
                                available=state.paid().subtract(money(row.get("reservedAmount")));
                                if(calculated.containsKey(ledgerKey)){
                                    var actual=calculated.get(ledgerKey);
                                    available=money(actual.get("eligible")).subtract(money(actual.get("reserved")));
                                }
                            }
                        }
                        if(waiting!=null&&waiting.signum()>0&&cash.signum()>0)messages.add("部分回款，剩余提成待后续到账");
                    }
                    row.put("accruedAmount",accrued);row.put("availableAmount",available);row.put("waitingAmount",waiting);
                    row.put("reasons",messages);row.put("actionKind",action);row.put("invoicedAmount",invoice);row.put("netReceivedAmount",cash);row.put("cashPolicy",billBased?"按账单累计净回款比例结算":full?"收齐后结算":"按回款比例结算");row.put("calculationMode",billBased?"bill_net_cash":"legacy");
                    if(!periodKeys.contains(ledgerKey)&&!month.equals(text(source.get("serviceMonth")))&&accrued!=null&&waiting!=null&&available!=null&&waiting.signum()==0&&available.signum()==0)continue;
                    result.add(row);
                }
            }
        }
        // Existing contract/recruitment algorithms retain their own basis and settlement conditions.
        if(live!=null)for(var view:live.overview())if(!"department".equals(view.get("sourceType")))for(var person:s.list(view.get("participants"))) {
            var row=new LinkedHashMap<String,Object>(view);row.remove("participants");row.putAll(person);
            row.put("key","legacy-progress:"+key(view.get("id"),person.get("userId"),person.get("side")));row.put("accrualOnly",true);
            row.put("accruedAmount",money(person.get("totalCommission")));row.put("availableAmount",money(person.get("eligible")).subtract(money(person.get("reserved"))));row.put("waitingAmount",money(person.get("held")));
            row.put("reasons",text(person.get("holdReason")).isBlank()?List.of():List.of(person.get("holdReason")));row.put("actionKind","performance");result.add(row);
        }
        var people=new HashMap<Long,Object>();for(var r:s.rows("SELECT user_id,dept_id FROM sys_user WHERE tenant_id=?",s.tenant()))people.put(number(r.get("userId")),r.get("deptId"));
        for(var r:result)r.put("deptId",people.get(number(r.get("userId"))));
        return result;
    }
    private static String key(Object attribution,Object user,Object side){return number(attribution)+":"+number(user)+":"+text(side);}
    private static Map<String,Object> resolve(CommissionService s,List<Map<String,Object>> plans,Map<String,Object> source){
        for(String type:source.get("projectCommissionEnabled")==null?List.of("project","contract"):List.of("project"))for(var p:plans)if(type.equals(p.get("entityType"))&&number(p.get("entityId"))==number(source.get(type+"Id"))&&text(p.get("effectiveMonth")).compareTo(text(source.get("serviceMonth")))<=0)return s.object(p.get("snapshotJson"));
        return Map.of();
    }
}
