package com.seal.oa.commission;

import com.seal.oa.common.*;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import java.time.YearMonth;
import java.util.*;
import static com.seal.oa.commission.CommissionService.*;

/** Project scheme choice, separate from participant assignment. Absence of a row means legacy behavior. */
@Service
public class ProjectCommissionSelection {
    private final JdbcTemplate jdbc;private final CommissionDictionary dictionary;
    public ProjectCommissionSelection(JdbcTemplate jdbc,CommissionDictionary dictionary){this.jdbc=jdbc;this.dictionary=dictionary;}
    public List<Map<String,Object>> options(){return dictionary.options();}
    public Map<String,Object> prepare(Object selected){
        String code=text(selected).trim();
        if(code.isBlank())return Map.of("enabled",false);
        var rule=dictionary.snapshot(code);
        if(!DepartmentCommissionCalculator.simple(object(rule.get("config"))))throw new ApiException(400,"请选择启用的公司基础提成方案");
        return Map.of("enabled",true,"rule",rule);
    }
    public Map<String,Object> freeze(Map<String,Object> body,boolean approval){
        Map<String,Object> choice;
        if(approval&&body.get("_projectCommission") instanceof Map<?,?>)choice=object(body.get("_projectCommission"));
        else choice=prepare(body.get("commissionSchemeCode"));
        body.put("commissionSchemeCode",Boolean.TRUE.equals(choice.get("enabled"))?object(choice.get("rule")).get("code"):null);
        body.put("_projectCommission",choice);return choice;
    }
    public Map<String,Object> find(long project,long tenant){
        var rows=JdbcMaps.camelCase(jdbc.queryForList("SELECT * FROM oa_project_commission_selection WHERE project_id=? AND tenant_id=?",project,tenant));
        return rows.isEmpty()?Map.of():rows.get(0);
    }
    public void decorate(Map<String,Object> project){
        var selection=find(number(project.get("id")),number(project.get("tenantId")));
        var plan=currentPlan(project);
        boolean enabled=selection.isEmpty()?!plan.isEmpty():number(selection.get("enabled"))==1;
        var rule=enabled?(!plan.isEmpty()?object(object(plan.get("snapshotJson")).get("rule")):object(selection.get("ruleJson"))):new LinkedHashMap<String,Object>();
        String type=ProjectNetProfitFormula.type(rule);
        rule.put("netProfitType",type);rule.put("netProfitFormula",ProjectNetProfitFormula.formula(type));
        project.put("commissionConfigured",true);project.put("commissionEnabled",enabled);project.put("commissionSchemeCode",enabled?rule.get("code"):null);project.put("commissionSchemeName",enabled?rule.get("name"):"不设提成");
        project.put("commissionSchemeSnapshot",rule);project.put("commissionInherited",selection.isEmpty()&&"contract".equals(plan.get("entityType")));
    }
    private Map<String,Object> currentPlan(Map<String,Object> project){
        long id=number(project.get("id")),tenant=number(project.get("tenantId"));
        var selection=find(id,tenant);
        if(!selection.isEmpty()&&number(selection.get("enabled"))==0)return Map.of();
        for(String type:selection.isEmpty()?List.of("project","contract"):List.of("project")){
            var rows=JdbcMaps.camelCase(jdbc.queryForList("SELECT * FROM oa_commission_plan WHERE tenant_id=? AND entity_type=? AND entity_id=? ORDER BY effective_month DESC,id DESC",tenant,type,"project".equals(type)?id:project.get("contractId")));
            if(!rows.isEmpty()){
                String month=YearMonth.from(today()).toString();
                return rows.stream().filter(r->text(r.get("effectiveMonth")).compareTo(month)<=0).findFirst().orElse(rows.get(rows.size()-1));
            }
        }
        return Map.of();
    }
    public void freezeEdit(Map<String,Object> body,Map<String,Object> project,boolean approval){
        if(approval)return; // Only replay the validated snapshot saved with the request.
        body.remove("_projectCommission");body.remove("_previousProjectCommission");
        if(!body.containsKey("commissionSchemeCode"))return; // Older clients do not modify this setting.
        String selected=text(body.get("commissionSchemeCode")).trim();
        if(selected.equals(text(project.get("commissionSchemeCode"))))return;
        body.put("_previousProjectCommission",Map.of("name",text(project.get("commissionSchemeName")),"code",text(project.get("commissionSchemeCode"))));
        freeze(body,false);
    }
    public void edit(Map<String,Object> project,Map<String,Object> body,long actor){
        if(!body.containsKey("_projectCommission"))return;
        long id=number(project.get("id")),tenant=number(project.get("tenantId"));
        var previous=currentPlan(project);var choice=object(body.get("_projectCommission"));
        save(id,tenant,choice,null,false,actor);
        if(Boolean.TRUE.equals(choice.get("enabled"))){
            var rule=object(choice.get("rule"));var snapshot=previous.isEmpty()?new LinkedHashMap<String,Object>():object(previous.get("snapshotJson"));
            String month=previous.isEmpty()?text(project.get("projectStartDate")):text(previous.get("effectiveMonth"));
            month=month.length()>=7?month.substring(0,7):YearMonth.from(today()).toString();
            List<Map<String,Object>> people=snapshot.get("participants") instanceof List<?> raw?raw.stream().map(this::object).toList():List.of();var config=object(rule.get("config"));
            for(var side:Map.of("development","salesRate","pm","pmRate","commercial","commercialRate","backoffice","backofficeRate").entrySet())
                if(decimal(config.get(side.getValue())).signum()>0&&people.stream().noneMatch(p->side.getKey().equals(p.get("side")))){people=List.of();break;}
            people=people.stream().filter(p->Set.of("development","pm","commercial","backoffice").contains(text(p.get("side")))).toList();
            snapshot.put("rule",rule);snapshot.put("participants",people);
            snapshot.put("options",Map.of("cooperationStart",month,"pmCoefficient",100,"supervisorEnabled",false,"cashPolicy","bill_confirmed"));
            var own=JdbcMaps.camelCase(jdbc.queryForList("SELECT id FROM oa_commission_plan WHERE tenant_id=? AND entity_type='project' AND entity_id=? AND effective_month=?",tenant,id,month));
            if(own.isEmpty())jdbc.update("INSERT INTO oa_commission_plan(tenant_id,entity_type,entity_id,effective_month,rule_code,snapshot_json,create_by) VALUES(?,'project',?,?,?,?,?)",tenant,id,month,rule.get("code"),dictionary.json(snapshot),actor);
            else jdbc.update("UPDATE oa_commission_plan SET rule_code=?,snapshot_json=?,revision=revision+1,update_time=CURRENT_TIMESTAMP WHERE id=?",rule.get("code"),dictionary.json(snapshot),own.get(0).get("id"));
        }
        jdbc.update("INSERT INTO oa_commission_history(tenant_id,entity_type,entity_id,action,detail_json,operator_id) VALUES(?,'project',?,'修改项目基础提成方案',?,?)",tenant,id,dictionary.json(Map.of("before",body.getOrDefault("_previousProjectCommission",Map.of()),"after",choice)),actor);
    }
    public void save(long project,long tenant,Map<String,Object> choice,Object startDate,boolean createPlan,long actor){
        boolean enabled=Boolean.TRUE.equals(choice.get("enabled"));
        var rule=enabled?object(choice.get("rule")):Map.<String,Object>of();
        jdbc.update("DELETE FROM oa_project_commission_selection WHERE project_id=? AND tenant_id=?",project,tenant);
        jdbc.update("INSERT INTO oa_project_commission_selection(project_id,tenant_id,enabled,scheme_code,rule_json) VALUES(?,?,?,?,?)",project,tenant,enabled?1:0,enabled?rule.get("code"):null,dictionary.json(rule));
        if(enabled&&createPlan){
            String month=text(startDate).length()>=7?text(startDate).substring(0,7):YearMonth.from(today()).toString();
            var snapshot=Map.of("rule",rule,"options",Map.of("cooperationStart",month,"pmCoefficient",100,"supervisorEnabled",false,"cashPolicy","bill_confirmed"),"participants",List.of());
            jdbc.update("INSERT INTO oa_commission_plan(tenant_id,entity_type,entity_id,effective_month,rule_code,snapshot_json,create_by) VALUES(?,'project',?,?,?,?,?)",tenant,project,month,rule.get("code"),dictionary.json(snapshot),actor);
        }
    }
    public void planSaved(long project,long tenant,Map<String,Object> rule){
        // A deliberate later project-plan edit may enable commission; contract defaults cannot do so.
        jdbc.update("UPDATE oa_project_commission_selection SET enabled=1,scheme_code=?,rule_json=? WHERE project_id=? AND tenant_id=?",rule.get("code"),dictionary.json(rule),project,tenant);
    }
    private Map<String,Object> object(Object value){
        if(value instanceof Map<?,?> raw){var result=new LinkedHashMap<String,Object>();raw.forEach((k,v)->result.put(String.valueOf(k),v));return result;}
        return dictionary.object(value);
    }
}
