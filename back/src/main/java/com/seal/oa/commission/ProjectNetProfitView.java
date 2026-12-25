package com.seal.oa.commission;

import com.seal.oa.common.JdbcMaps;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import java.math.BigDecimal;
import java.util.*;
import java.util.function.Predicate;
import static com.seal.oa.commission.CommissionService.*;

/** Read-only project profit from approved bill accounting and each bill's applicable scheme snapshot. */
@Service
public class ProjectNetProfitView {
    private final JdbcTemplate jdbc;private final CommissionDictionary dictionary;
    public ProjectNetProfitView(JdbcTemplate jdbc,CommissionDictionary dictionary){this.jdbc=jdbc;this.dictionary=dictionary;}
    public void decorate(Map<Long,Map<String,Object>> projects,List<Map<String,Object>> charges,Predicate<String> selected,long tenant){
        if(projects.isEmpty())return;
        var plans=JdbcMaps.camelCase(jdbc.queryForList("SELECT * FROM oa_commission_plan WHERE tenant_id=? ORDER BY effective_month DESC,id DESC",tenant));
        var selections=new HashMap<Long,Map<String,Object>>();for(var row:JdbcMaps.camelCase(jdbc.queryForList("SELECT * FROM oa_project_commission_selection WHERE tenant_id=?",tenant)))selections.put(number(row.get("projectId")),row);
        var frozen=new HashMap<Long,Map<String,Object>>();for(var row:JdbcMaps.camelCase(jdbc.queryForList("SELECT statement_id,plan_json FROM oa_commission_statement_basis WHERE tenant_id=?",tenant)))frozen.put(number(row.get("statementId")),dictionary.object(row.get("planJson")));
        for(var project:projects.values()){
            long id=number(project.get("id"));var selection=selections.get(id);
            var facts=charges.stream().filter(c->number(c.get("projectId"))==id&&selected.test(text(c.get("serviceMonth")))).toList();
            int pending=0;BigDecimal total=money(0),deductions=money(0),gross=money(0);var formulas=new LinkedHashSet<String>();
            for(var charge:facts){
                if(!Boolean.TRUE.equals(charge.get("costVerified"))||charge.get("grossMargin")==null){pending++;continue;}
                BigDecimal profit=money(charge.get("grossMargin"));gross=gross.add(profit);
                var plan=frozen.get(number(charge.get("statementId")));
                if(plan==null&&selection!=null&&number(selection.get("enabled"))==0){total=total.add(profit);formulas.add("未设提成：项目净利润＝项目毛利润");continue;}
                if(plan==null)plan=resolve(plans,project,text(charge.get("serviceMonth")),selection!=null);
                if(plan.isEmpty()){
                    if(selection==null){total=total.add(profit);formulas.add("未设提成：项目净利润＝项目毛利润");}else pending++;
                    continue;
                }
                var rule=copy(plan.get("rule"));var config=copy(rule.get("config"));String type=ProjectNetProfitFormula.type(rule);
                if(type.isBlank()||charge.get("commissionBase")==null){pending++;continue;}
                // Financial facts and the rule snapshot are already established; people count never multiplies a department pool.
                Map<String,Object> due;
                if(DepartmentCommissionCalculator.simple(config))due=copy(DepartmentCommissionCalculator.calculate(money(charge.get("commissionBase")),Map.of(),config,copy(plan.get("options")),text(charge.get("serviceMonth"))).get("due"));
                else {pending++;continue;}
                var result=ProjectNetProfitFormula.calculate(type,profit,due);total=total.add(money(result.get("projectNetProfit")));deductions=deductions.add(money(result.get("netProfitCommissionAmount")));formulas.add(ProjectNetProfitFormula.LABELS.get(type)+"："+ProjectNetProfitFormula.formula(type));
            }
            boolean incomplete=facts.isEmpty()||pending>0||number(project.get("externalCostCount"))>0;
            project.put("projectNetProfit",incomplete?null:total);project.put("netProfitCommissionAmount",incomplete?null:deductions);project.put("netProfitGrossMargin",incomplete?null:gross);
            project.put("netProfitPendingCount",pending);project.put("netProfitStatus",facts.isEmpty()?"暂无已确认账单":incomplete?"待核定成本／提成公式":"按核定账单及方案计提");
            project.put("netProfitFormula",String.join("；",formulas));
        }
    }
    private Map<String,Object> resolve(List<Map<String,Object>> plans,Map<String,Object> project,String month,boolean explicit){
        for(String type:explicit?List.of("project"):List.of("project","contract"))for(var plan:plans)if(type.equals(plan.get("entityType"))&&number(plan.get("entityId"))==number(project.get("project".equals(type)?"id":"contractId"))&&text(plan.get("effectiveMonth")).compareTo(month)<=0)return dictionary.object(plan.get("snapshotJson"));
        return Map.of();
    }
    private Map<String,Object> copy(Object value){var result=new LinkedHashMap<String,Object>();if(value instanceof Map<?,?> map)map.forEach((k,v)->result.put(String.valueOf(k),v));return result;}
}
