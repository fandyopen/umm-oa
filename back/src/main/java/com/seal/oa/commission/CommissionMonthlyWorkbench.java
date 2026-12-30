package com.seal.oa.commission;

import com.seal.oa.common.ApiException;
import java.math.BigDecimal;
import java.time.*;
import java.util.*;
import static com.seal.oa.commission.CommissionService.*;

/** A read-only monthly view over the existing commission ledger, never another calculation ledger. */
public final class CommissionMonthlyWorkbench {
    private CommissionMonthlyWorkbench() {}

    public static Map<String,Object> load(CommissionService s,String requested,Long selected) {
        s.require("access");
        YearMonth month;
        try { month=YearMonth.parse(requested); }
        catch(Exception e) { throw new ApiException(400,"请选择有效的核算月份"); }
        LocalDate cutoff=month.atEndOfMonth().isAfter(today())?today():month.atEndOfMonth();
        var allBatches=s.batches();
        var batches=allBatches.stream().filter(b->requested.equals(b.get("period"))).toList();
        Map<String,Object> batch=null;
        if(selected!=null&&selected>0) {
            batch=s.detail(selected);
            if(!requested.equals(batch.get("period")))throw new ApiException(400,"核算记录与所选月份不一致");
        } else {
            var chosen=batches.stream().filter(b->Set.of("draft","rejected").contains(text(b.get("status")))).findFirst();
            if(chosen.isEmpty())chosen=batches.stream().filter(b->!"void".equals(b.get("status"))).findFirst();
            if(chosen.isPresent())batch=s.detail(number(chosen.get().get("id")));
        }
        var raw=new ArrayList<Map<String,Object>>();
        var pending=new ArrayList<Map<String,Object>>();
        CommissionService.Calculation live=null;
        String error="";
        if(batch!=null) {
            var sources=selected!=null&&selected>0?List.of(batch):batches.stream().filter(b->!"void".equals(b.get("status"))).toList();
            for(var source:sources) {
                var detail=number(source.get("id"))==number(batch.get("id"))?batch:s.detail(number(source.get("id")));
                for(var line:s.list(detail.get("lines"))) {
                    var item=new LinkedHashMap<String,Object>(line);
                    item.put("batchId",detail.get("id"));item.put("batchStatus",detail.get("status"));
                    raw.add(item);
                }
            }
        }
        else if(!month.isAfter(YearMonth.from(today()))) {
            try {
                if(allBatches.stream().anyMatch(b->Set.of("approved","linked").contains(text(b.get("status")))&&day(b.get("cutoffDate")).isAfter(cutoff)))
                    throw new ApiException(409,"该月份早于已有批准核算，未建档月份不倒算历史差额；请在当前月份处理补差，已有核算可在核算记录查看。");
                var calculated=s.calculate(cutoff,0);
                live=calculated;
                raw.addAll(calculated.lines());
                for(var view:calculated.overview())for(var person:s.list(view.get("participants"))) {
                    if(decimal(person.get("held")).signum()>0 || (decimal(person.get("eligible")).signum()==0&&decimal(person.get("reserved")).signum()==0)) {
                        var item=new LinkedHashMap<String,Object>(view);item.remove("participants");
                        item.put("name",text(person.get("name")));item.put("userId",person.get("userId"));
                        item.put("reason",text(person.get("holdReason")).isBlank()?"当前未满足结算条件":person.get("holdReason"));
                        item.put("heldAmount",money(person.get("held")));pending.add(item);
                    }
                }
            } catch(ApiException e) { if(e.code()==403)throw e;error=e.getMessage(); }
        }
        // Missing plans/bases must be visible even though the calculator has no eligible ledger entry yet.
        var statementSources=new HashMap<Long,Map<String,Object>>();
        for(var source:CustomerStatementCommission.sources(s,cutoff))statementSources.put(number(source.get("statementId")),source);
        var plans=s.rows("SELECT entity_type,entity_id,effective_month,snapshot_json FROM oa_commission_plan WHERE tenant_id=? ORDER BY effective_month DESC,id DESC",s.tenant());
        for(var row:s.rows("""
                SELECT b.id AS statement_id,b.project_id,b.service_month,p.name AS project_name,
                       p.contract_id,c.name AS contract_name,c.customer_id,m.name AS customer_name,pc.enabled AS project_commission_enabled
                FROM oa_crm_contract_monthly_settlement b
                JOIN oa_delivery_project p ON p.id=b.project_id AND p.tenant_id=?
                JOIN oa_crm_contract c ON c.id=p.contract_id AND c.tenant_id=p.tenant_id
                JOIN oa_merchant m ON m.id=c.customer_id AND m.tenant_id=c.tenant_id
                LEFT JOIN oa_commission_statement_basis x ON x.statement_id=b.id AND x.tenant_id=p.tenant_id
                LEFT JOIN oa_project_commission_selection pc ON pc.project_id=p.id AND pc.tenant_id=p.tenant_id
                WHERE b.status='active' AND b.service_month<=? AND c.deleted=0 AND (pc.enabled IS NULL OR pc.enabled=1)
                  AND NOT EXISTS(SELECT 1 FROM oa_commission_attribution a WHERE a.tenant_id=p.tenant_id
                      AND a.contract_id=c.id AND a.source_type<>'department' AND a.status='confirmed')
                ORDER BY b.service_month DESC,b.id DESC
                """,s.tenant(),month.toString())) {
            try { s.checkCustomer(number(row.get("customerId"))); }
            catch(ApiException e) { if(e.code()==403)continue;throw e; }
            // Compare month codes in Java: existing MySQL tables may use different collations.
            var selectedPlan=plans.stream().filter(p->"project".equals(p.get("entityType"))&&number(p.get("entityId"))==number(row.get("projectId"))&&text(p.get("effectiveMonth")).compareTo(text(row.get("serviceMonth")))<=0).findFirst();
            if(selectedPlan.isEmpty()&&row.get("projectCommissionEnabled")==null)selectedPlan=plans.stream().filter(p->"contract".equals(p.get("entityType"))&&number(p.get("entityId"))==number(row.get("contractId"))&&text(p.get("effectiveMonth")).compareTo(text(row.get("serviceMonth")))<=0).findFirst();
            boolean hasPlan=selectedPlan.isPresent()&&!s.list(s.object(selectedPlan.get().get("snapshotJson")).get("participants")).isEmpty();
            var source=statementSources.get(number(row.get("statementId")));
            if(source!=null&&source.containsKey("customerAccounting"))row.put("independentReview",true);
            if(source!=null&&source.containsKey("suggestedParticipants")){
                var missing=(List<?>)source.get("missingSides");
                var names=missing.stream().map(side->DepartmentCommissionService.label(text(side))).toList();
                if(names.isEmpty()&&!s.object(source.get("resultJson")).isEmpty())continue;
                row.put("reason",names.isEmpty()?"请先核定账单毛利和提成基数":"待分配："+String.join("、",names)+"。已明确的人员可先核查发布");
                row.put("kind",names.isEmpty()?"basis":"plan");pending.add(row);continue;
            }
            if((hasPlan||source!=null&&number(source.get("attributionId"))>0)&&source!=null&&source.get("resultJson")!=null&&!s.object(source.get("resultJson")).isEmpty())continue;
            row.put("reason",hasPlan?"待在客户账单核定毛利／提成":row.get("projectCommissionEnabled")!=null?"已选基础提成方案，待配置提成人员及份额":"待配置适用提成方案及人员");
            row.put("kind",hasPlan?"basis":"plan");pending.add(row);
        }
        boolean editable=batch!=null&&Set.of("draft","rejected").contains(text(batch.get("status")));
        boolean historical=allBatches.stream().anyMatch(b->Set.of("approved","linked").contains(text(b.get("status")))&&day(b.get("cutoffDate")).isAfter(cutoff));
        boolean showProgress=(selected==null||editable)&&!historical&&!month.isAfter(YearMonth.from(today()));
        long excluded=editable?number(batch.get("id")):0;
        if(showProgress&&batch!=null)try{live=s.calculate(cutoff,excluded);}catch(ApiException e){error=e.getMessage();}
        var progress=showProgress?CommissionAccrualView.load(s,requested,cutoff,excluded,live):List.<Map<String,Object>>of();
        var result=new LinkedHashMap<String,Object>();
        result.put("period",month.toString());result.put("cutoffDate",cutoff.toString());
        result.put("batch",batch);result.put("batches",batches);
        result.put("lines",normalize(s,raw));result.put("pending",pending);result.put("calculationError",error);
        result.put("progress",progress);result.put("progressScope",showProgress?"live":"snapshot");
        result.put("needsRecalculation",editable&&live!=null&&!text(batch.get("signature")).equals(live.signature()));
        result.put("previewSignature",!editable&&live!=null?live.signature():null);
        result.put("editSignature",live==null?null:live.signature());
        if(live!=null){
            var preview=normalize(s,live.lines());
            for(var line:preview){line.put("batchId",editable?batch.get("id"):null);line.put("batchStatus",editable?batch.get("status"):"preview");}
            result.put("previewLines",preview);
        }
        return result;
    }

    static List<Map<String,Object>> normalize(CommissionService s,List<Map<String,Object>> lines) {
        var attrs=new HashMap<Long,Map<String,Object>>();
        for(var a:s.rows("SELECT id,contract_id,customer_id,application_id FROM oa_commission_attribution WHERE tenant_id=?",s.tenant()))attrs.put(number(a.get("id")),a);
        var projects=new HashMap<Long,Map<String,Object>>();
        for(var p:s.rows("SELECT p.id,p.name,p.contract_id,c.name AS contract_name FROM oa_delivery_project p JOIN oa_crm_contract c ON c.id=p.contract_id AND c.tenant_id=p.tenant_id WHERE p.tenant_id=?",s.tenant()))projects.put(number(p.get("id")),p);
        var people=new HashMap<Long,Map<String,Object>>();
        for(var p:s.rows("SELECT u.user_id,u.nick_name,u.dept_id,d.dept_name FROM sys_user u LEFT JOIN sys_dept d ON d.dept_id=u.dept_id AND d.tenant_id=u.tenant_id WHERE u.tenant_id=?",s.tenant()))people.put(number(p.get("userId")),p);
        var recruitmentProjects=new HashMap<Long,Set<Long>>();
        for(var p:s.rows("SELECT a.id,pj.project_id FROM oa_recruit_application a JOIN oa_delivery_project_job pj ON pj.job_id=a.job_id JOIN oa_delivery_project p ON p.id=pj.project_id AND p.tenant_id=a.tenant_id WHERE a.tenant_id=?",s.tenant()))recruitmentProjects.computeIfAbsent(number(p.get("id")),k->new HashSet<>()).add(number(p.get("projectId")));
        var result=new ArrayList<Map<String,Object>>();
        int index=0;
        for(var input:lines) {
            var row=new LinkedHashMap<String,Object>(input);
            var snap=s.object(row.get("snapshot"));
            var attr=attrs.getOrDefault(number(row.get("attributionId")),Map.of());
            long project=number(snap.get("projectId"));
            var candidates=recruitmentProjects.getOrDefault(number(attr.get("applicationId")),Set.of());
            if(project==0&&candidates.size()==1)project=candidates.iterator().next();
            var p=projects.getOrDefault(project,Map.of());
            var person=people.getOrDefault(number(row.get("userId")),Map.of());
            long contract=number(snap.get("contractId"));
            if(contract==0)contract=number(p.get("contractId"));
            if(contract==0)contract=number(attr.get("contractId"));
            row.put("key",++index);row.put("projectId",project);row.put("contractId",contract);
            row.put("projectName",project==0?(contract==0?"未归属调整":"合同直属／未归属项目"):text(p.get("name")));
            row.put("contractName",text(p.getOrDefault("contractName",snap.get("contractName"))));
            row.put("customerId",snap.getOrDefault("customerId",attr.get("customerId")));
            row.put("customerName",text(snap.get("customerName")));
            row.put("name",text(snap.getOrDefault("name",person.get("nickName"))));
            row.put("deptId",person.get("deptId"));row.put("deptName",text(snap.getOrDefault("deptName",person.get("deptName"))));
            row.put("serviceMonth",text(snap.get("serviceMonth")));row.put("ruleName",text(s.object(snap.get("rule")).get("name")));
            row.put("automaticAmount","manual".equals(row.get("side"))?money(0):money(row.get("amount")));
            row.put("adjustmentAmount","manual".equals(row.get("side"))?money(row.get("amount")):money(0));
            result.add(row);
        }
        return result;
    }
}
