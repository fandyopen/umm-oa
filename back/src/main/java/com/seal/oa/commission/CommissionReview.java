package com.seal.oa.commission;

import com.seal.oa.common.ApiException;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.*;
import static com.seal.oa.commission.CommissionService.*;

/** Finance reviews are append-only and independent from the monthly payroll ledger. */
final class CommissionReview {
    private record Key(long statement,long user,String side) {}
    private final CommissionService s;
    private final LocalDate cutoff;
    private final Map<Key,Map<String,Object>> latest=new HashMap<>(),published=new HashMap<>();
    private final Set<Key> newer=new HashSet<>(),approving=new HashSet<>();
    private final Set<Long> settled=new HashSet<>();

    private static Key key(Map<String,Object> row){
        return new Key(number(row.get("statementId")),number(row.get("userId")),text(row.get("side")));
    }
    CommissionReview(CommissionService s,LocalDate cutoff,boolean finance){
        this.s=s;this.cutoff=cutoff;
        for(var row:s.rows("""
                SELECT r.*,u.nick_name AS operator_name FROM oa_commission_review r
                LEFT JOIN sys_user u ON u.user_id=r.operator_id AND u.tenant_id=r.tenant_id
                JOIN (
                    SELECT statement_id,user_id,side,MAX(id) AS newest,
                           MAX(CASE WHEN cutoff_date<=? THEN id END) AS applicable,
                           MAX(CASE WHEN cutoff_date<=? AND status='published' THEN id END) AS visible_id
                    FROM oa_commission_review WHERE tenant_id=? GROUP BY statement_id,user_id,side
                ) h ON h.statement_id=r.statement_id AND h.user_id=r.user_id AND h.side=r.side
                AND r.id IN (h.newest,h.applicable,h.visible_id) WHERE r.tenant_id=? ORDER BY r.id
                """,cutoff,cutoff,s.tenant(),s.tenant())){
            Key key=key(row);
            if(day(row.get("cutoffDate")).isAfter(cutoff)){newer.add(key);continue;}
            latest.put(key,row);
            if("published".equals(row.get("status")))published.put(key,row);
        }
        if(finance)for(var row:s.rows("""
                SELECT x.statement_id,l.user_id,l.side,b.status,l.snapshot_json
                FROM oa_commission_line l JOIN oa_commission_batch b ON b.id=l.batch_id
                JOIN oa_commission_statement_basis x ON x.attribution_id=l.attribution_id AND x.tenant_id=b.tenant_id
                WHERE b.tenant_id=? AND b.status IN ('approving','approved','linked') AND l.side<>'manual'
                """,s.tenant())){
            if("approving".equals(row.get("status")))approving.add(key(row));
            else settled.add(number(s.object(row.get("snapshotJson")).get("reviewId")));
        }
    }

    record State(Map<String,Object> facts,String basisSignature,String signature,Map<String,Object> last,
                 Map<String,Object> visible,boolean locked,boolean valid) {
        boolean current(){return valid&&"published".equals(last.get("status"))&&signature.equals(last.get("sourceSignature"));}
        long version(){return number(last.get("id"));}
        BigDecimal estimate(){return money(last.get("estimatedAmount"));}
        BigDecimal paid(){return money(last.get("receivedAmount"));}
        BigDecimal total(){return estimate().add(paid());}
        String status(){
            if(!valid)return "blocked";
            if(current())return "published";
            if(signature.equals(last.get("sourceSignature")))return "draft";
            return last.isEmpty()?"pending":"changed";
        }
        void finance(Map<String,Object> row,CustomerStatementCommission.Cash cash){
            var total=money(facts.get("systemTotal"));
            var paid=cash.received(total);
            row.put("systemEstimated",total.subtract(paid));row.put("systemReceived",paid);
            row.put("reviewStatus",status());row.put("reviewId",version());row.put("reviewSignature",signature);
            row.put("reviewLocked",locked||!valid);row.put("reviewReason",text(last.get("reason")));
            row.put("reviewOperator",last.get("operatorId"));row.put("reviewOperatorName",last.get("operatorName"));row.put("reviewTime",last.get("createTime"));
            row.put("publishedEstimated",visible.get("estimatedAmount"));row.put("publishedReceived",visible.get("receivedAmount"));
            if(signature.equals(last.get("sourceSignature"))){
                total=total();paid=paid();
            }else if(basisSignature.equals(last.get("basisSignature"))){
                // A receipt movement must not discard a manually agreed total.
                total=total();paid=cash.received(total);
            }
            row.put("reviewEstimated",total.subtract(paid));row.put("reviewReceived",paid);
        }

        // Deliberately whitelist employee-visible fields. Do not return draft values, basis or rates before publication.
        void employee(CommissionService s,Map<String,Object> detail,boolean profit,boolean business){
            detail.put("pendingReview",!current());detail.put("published",!visible.isEmpty());
            if(visible.isEmpty())return;
            var frozen=s.object(visible.get("factsJson"));
            detail.put("estimatedCommission",money(visible.get("estimatedAmount")));
            detail.put("receivedCommission",money(visible.get("receivedAmount")));
            detail.put("asOf",text(visible.get("cutoffDate")));detail.put("share",frozen.get("share"));
            if(business)for(String field:List.of("billAmount","netCash","receiptPercent"))detail.put(field,frozen.get(field));
            if(profit)for(String field:List.of("commissionBase","basis","rate"))detail.put(field,frozen.get(field));
        }
    }

    State state(Map<String,Object> source,Map<String,Object> person,BigDecimal total,CustomerStatementCommission.Cash cash){
        String side=text(person.get("side"));
        Key key=new Key(number(source.get("statementId")),number(person.get("userId")),side);
        var result=s.object(source.get("resultJson"));
        var rule=s.object(s.object(source.get("planJson")).get("rule"));
        var facts=new LinkedHashMap<String,Object>();
        for(String field:List.of("statementId","projectId","contractId","serviceMonth","termKey"))facts.put(field,source.get(field));
        facts.put("side",side);facts.put("userId",key.user());facts.put("share",decimal(person.get("share")).stripTrailingZeros());
        facts.put("billAmount",money(source.get("billAmount")));facts.put("systemTotal",money(total));
        facts.put("commissionBase",money(result.get("commissionableAmount")));facts.put("basis",result.get("commissionBasis"));
        facts.put("rate",decimal(s.object(rule.get("config")).get(CustomerStatementCommission.rateKey(side))).stripTrailingZeros());
        facts.put("ruleCode",rule.get("code"));facts.put("ruleVersion",rule.get("version"));
        var basis=s.hash(facts);
        boolean valid=cash!=null&&cash.bill().signum()>0&&!result.isEmpty()&&"active".equals(source.get("statementStatus"))
                &&text(s.object(source.get("inputJson")).get("accountingDate")).compareTo(cutoff.toString())<=0;
        if(cash!=null){facts.put("netCash",cash.net());facts.put("receiptPercent",money(cash.ratio().movePointRight(2)));}
        String signature=s.hash(facts);
        var last=latest.getOrDefault(key,Map.of());
        boolean locked=newer.contains(key)||approving.contains(key)||
                (signature.equals(last.get("sourceSignature"))&&settled.contains(number(last.get("id"))));
        return new State(facts,basis,signature,last,published.getOrDefault(key,Map.of()),locked,valid);
    }

    private static BigDecimal amount(Object input){
        if(input==null||text(input).isBlank())throw new ApiException(400,"请填写预估和已回款提成");
        var value=decimal(input);
        if(value.signum()<0||value.scale()>2||value.compareTo(new BigDecimal("999999999999.99"))>0)
            throw new ApiException(400,"提成金额须为非负数，最多两位小数");
        return money(value);
    }

    static Map<String,Object> save(CommissionService s,String period,LocalDate cutoff,Map<String,Object> body,boolean publish){
        var edits=s.list(body.get("items"));
        if(edits.isEmpty()||edits.size()>2000)throw new ApiException(400,"请勾选 1 至 2000 条账单提成");
        var wanted=new LinkedHashMap<Key,Map<String,Object>>();
        for(var edit:edits)if(wanted.put(key(edit),edit)!=null)throw new ApiException(400,"同一员工的账单角色重复");
        var reviews=new CommissionReview(s,cutoff,true);
        var sources=CustomerStatementCommission.sources(s,cutoff);
        var receipts=new DepartmentCommissionService.Receipts(s,sources,cutoff);
        var changes=new ArrayList<Object[]>();
        var statements=new HashSet<Long>();wanted.keySet().forEach(k->statements.add(k.statement()));
        for(var source:sources){
            long statement=number(source.get("statementId"));
            if(!statements.contains(statement)||!Boolean.TRUE.equals(source.get("customerAccounting")))continue;
            s.checkCustomer(number(source.get("customerId")));
            var plan=s.object(source.get("planJson"));var result=s.object(source.get("resultJson"));
            if(result.isEmpty())throw new ApiException(409,"请先在客户账单核定提成基数");
            var people=s.list(source.getOrDefault("suggestedParticipants",plan.get("participants")));
            var cash=new CustomerStatementCommission.Cash(money(source.get("billAmount")),receipts.net(source));
            for(String side:CustomerStatementCommission.SIDES){
                var team=people.stream().filter(p->side.equals(p.get("side"))).toList();
                var totals=s.split(money(s.object(result.get("due")).get(side)),team);
                for(int i=0;i<team.size();i++){
                    var person=team.get(i);long user=number(person.get("userId"));
                    var edit=wanted.remove(new Key(statement,user,side));if(edit==null)continue;
                    var state=reviews.state(source,person,totals.get(i),cash);
                    if(!state.valid()||state.locked())throw new ApiException(409,"该提成已有后续核查、已提交审批或来源不可用，请刷新核对");
                    if(!edit.containsKey("reviewId")||number(edit.get("reviewId"))!=state.version()||!state.signature().equals(edit.get("reviewSignature")))
                        throw new ApiException(409,"账单、人员、回款或核查版本已变化，请刷新后重新核查");
                    if(decimal(state.facts().get("rate")).signum()<=0)throw new ApiException(400,"该角色未设置提成比例");
                    var expected=new LinkedHashMap<String,Object>();state.finance(expected,cash);
                    var estimate=amount(edit.get("reviewEstimated"));var received=amount(edit.get("reviewReceived"));
                    String reason=text(edit.get("reviewReason")).trim();
                    if(reason.length()>1000)throw new ApiException(400,"核查说明最多1000字");
                    if(!estimate.equals(expected.get("reviewEstimated"))||!received.equals(expected.get("reviewReceived"))||!reason.equals(text(expected.get("reviewReason"))))s.require("adjust");
                    if(cash.received(estimate.add(received)).compareTo(received)<0)
                        throw new ApiException(400,"已回款提成不能超过确认总额对应的净回款比例");
                    if(cash.applied().compareTo(cash.bill())==0&&estimate.signum()!=0)
                        throw new ApiException(400,"账单已收齐，待回款提成应为零");
                    if(state.current()&&estimate.equals(state.estimate())&&received.equals(state.paid())&&reason.equals(text(state.last().get("reason"))))continue;
                    changes.add(new Object[]{s.tenant(),statement,user,side,cutoff,publish?"published":"draft",
                            state.basisSignature(),state.signature(),estimate,received,s.json(state.facts()),reason,s.actor()});
                }
            }
        }
        if(!wanted.isEmpty())throw new ApiException(409,"提成归属已变化或账单不可用，请刷新后重试");
        for(var args:changes)s.jdbc().update("""
                INSERT INTO oa_commission_review(tenant_id,statement_id,user_id,side,cutoff_date,status,
                       basis_signature,source_signature,estimated_amount,received_amount,facts_json,reason,operator_id)
                VALUES(?,?,?,?,?,?,?,?,?,?,?,?,?)
                """,args);
        return Map.of("period",period,"count",changes.size(),"published",publish);
    }
}
