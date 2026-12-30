package com.seal.oa.commission;

import com.seal.oa.common.*;
import org.springframework.stereotype.Service;
import java.math.*;
import java.time.*;
import java.util.*;
import static com.seal.oa.commission.CommissionService.*;
import static com.seal.oa.commission.DepartmentCommissionCalculator.*;

/** Dictionary-driven monthly plans. Finance facts and plan/rule snapshots are frozen per bill. */
@Service
public class DepartmentCommissionService {
    @org.springframework.beans.factory.annotation.Autowired private ProjectCommissionSelection projectSelection;
    @org.springframework.beans.factory.annotation.Autowired private com.seal.oa.delivery.ProjectBusinessEligibility businessProjects;
    private final CommissionDictionary dictionary;
    public DepartmentCommissionService(CommissionDictionary dictionary){this.dictionary=dictionary;}
    private Map<String,Object> project(CommissionService s,long id){var p=s.one("SELECT p.*,m.name AS customer_name,m.owner_user_id,c.name AS contract_name FROM oa_delivery_project p JOIN oa_merchant m ON m.id=p.customer_id JOIN oa_crm_contract c ON c.id=p.contract_id WHERE p.id=? AND p.tenant_id=?",id,s.tenant());s.checkCustomer(number(p.get("customerId")));return p;}
    private List<Map<String,Object>> plans(CommissionService s,String type,long id){return s.rows("SELECT * FROM oa_commission_plan WHERE tenant_id=? AND entity_type=? AND entity_id=? ORDER BY effective_month DESC,id DESC",s.tenant(),type,id);}
    Map<String,Object> resolvedPlan(CommissionService s,long project,String month){
        var p=project(s,project);
        var selection=projectSelection.find(project,s.tenant());
        if(!selection.isEmpty()&&number(selection.get("enabled"))==0)return Map.of();
        for(String type:selection.isEmpty()?List.of("project","contract"):List.of("project"))for(var row:plans(s,type,"project".equals(type)?project:number(p.get("contractId"))))if(text(row.get("effectiveMonth")).compareTo(month)<=0){var result=s.object(row.get("snapshotJson"));result.put("planId",row.get("id"));return result;}
        return Map.of();
    }
    public Map<String,Object> plan(CommissionService s,String type,long id){
        s.require("access");if(!Set.of("project","contract").contains(type))throw new ApiException(400,"归属类型错误");
        var entity="project".equals(type)?project(s,id):s.contract(id);
        if("project".equals(type))projectSelection.decorate(entity);
        return Map.of("entity",entity,"plans",plans(s,type,id).stream().peek(r->r.put("plan",s.object(r.remove("snapshotJson")))).toList(),"rules",dictionary.options(),"people",s.people());
    }
    public Map<String,Object> savePlan(CommissionService s,String type,long id,Map<String,Object> body){
        s.require("attribute");s.mutex();plan(s,type,id);
        long contract="project".equals(type)?number(project(s,id).get("contractId")):id;
        if(!"monthly".equals(s.contract(contract).get("billingMode")))throw new ApiException(409,"部门月度方案适用于按月结算合同，固定节点合同请沿用原方式提成");
        requireNoLegacy(s,contract);
        String month=month(body.get("effectiveMonth"));
        var rule=dictionary.snapshot(required(body.get("ruleCode"),64));
        var config=s.object(rule.get("config"));
        boolean simpleRule=simple(config);
        var options=new LinkedHashMap<String,Object>();options.put("cooperationStart",simpleRule?month:month(body.getOrDefault("cooperationStart",month)));
        if(simpleRule)options.put("cooperationStart",month);
        else if(text(options.get("cooperationStart")).compareTo(month)>0)throw new ApiException(400,"合作起始月份不能晚于生效月份");
        options.put("pmCoefficient",simpleRule?new BigDecimal("100"):rate(body.getOrDefault("pmCoefficient",45)));
        String policy=simpleRule?"proportional":text(body.getOrDefault("cashPolicy","proportional"));if(!Set.of("proportional","full").contains(policy))throw new ApiException(400,"请选择分次回款按比例或收齐后结算");options.put("cashPolicy",policy);
        options.put("supervisorEnabled",!simpleRule&&Boolean.TRUE.equals(body.get("supervisorEnabled")));
        var requested=s.list(body.get("participants"));
        if(simpleRule)requested=requested.stream().filter(p->Set.of("development","commercial","pm","backoffice").contains(text(p.get("side")))).toList();
        var participants=participants(s,requested);
        for(String side:List.of("development","commercial","pm","backoffice")) {
            boolean needed="commercial".equals(side)?(simpleRule?decimal(config.get("commercialRate")).signum()>0:decimal(config.get("commercialLow")).signum()>0||decimal(config.get("commercialHigh")).signum()>0):decimal(config.get(switch(side){case "development"->"salesRate";case "pm"->"pmRate";default->"backofficeRate";})).signum()>0;
            if(needed&&participants.stream().noneMatch(p->side.equals(p.get("side"))))throw new ApiException(400,"请填写"+label(side)+"及份额；无此部门提成请在字典中把对应比例设为0");
        }
        if(Boolean.TRUE.equals(options.get("supervisorEnabled"))&&participants.stream().noneMatch(p->"supervisor".equals(p.get("side"))))throw new ApiException(400,"启用团提时请选择主管");
        var snapshot=new LinkedHashMap<String,Object>();snapshot.put("rule",rule);snapshot.put("options",options);snapshot.put("participants",participants);
        var old=s.rows("SELECT * FROM oa_commission_plan WHERE tenant_id=? AND entity_type=? AND entity_id=? AND effective_month=? FOR UPDATE",s.tenant(),type,id,month);
        long planId;
        if(old.isEmpty()&&type.equals("project"))businessProjects.require(id,s.tenant());
        if(old.isEmpty())planId=s.insert("INSERT INTO oa_commission_plan(tenant_id,entity_type,entity_id,effective_month,rule_code,snapshot_json,create_by) VALUES(?,?,?,?,?,?,?)",s.tenant(),type,id,month,rule.get("code"),s.json(snapshot),s.actor());
        else {s.version(old.get(0),body);planId=number(old.get(0).get("id"));s.jdbc().update("UPDATE oa_commission_plan SET rule_code=?,snapshot_json=?,revision=revision+1,update_time=CURRENT_TIMESTAMP WHERE id=?",rule.get("code"),s.json(snapshot),planId);}
        if("project".equals(type))projectSelection.planSaved(id,s.tenant(),rule);
        s.history("plan",planId,"保存项目／合同默认提成方案",Map.of("type",type,"entityId",id,"effectiveMonth",month,"snapshot",snapshot));return plan(s,type,id);
    }
    private List<Map<String,Object>> participants(CommissionService s,Object input){
        var result=new ArrayList<Map<String,Object>>();var sums=new HashMap<String,BigDecimal>();var keys=new HashSet<String>();
        for(var row:s.list(input)){
            if(result.size()>=100)throw new ApiException(400,"提成人员最多100行");String side=text(row.get("side"));if(!Set.of("development","commercial","pm","backoffice","supervisor","tax_bonus").contains(side))throw new ApiException(400,"请选择有效的提成角色");
            long user=number(row.get("userId"));if(user<=0)throw new ApiException(400,"请选择"+label(side)+"的内部员工");
            var share=rate(row.get("share"));if(share.signum()==0)throw new ApiException(400,label(side)+"的个人份额须大于0，不参与分配时请移除该行");
            var person=internal(s,user);if(!keys.add(side+":"+user))throw new ApiException(400,"同一角色不能重复选择同一员工");sums.merge(side,share,BigDecimal::add);
            result.add(new LinkedHashMap<>(Map.of("userId",user,"side",side,"share",share,"name",person.get("name"),"deptName",text(person.get("deptName")))));
        }
        if(result.isEmpty())throw new ApiException(400,"请选择提成人员");sums.forEach((k,v)->{if(v.compareTo(new BigDecimal("100"))!=0)throw new ApiException(400,label(k)+"内部份额须合计100%");});return result;
    }
    Map<String,Object> internal(CommissionService s,long user){
        var people=s.rows("SELECT u.user_id AS id,u.nick_name AS name,d.dept_name FROM sys_user u JOIN oa_hr_employee e ON e.user_id=u.user_id LEFT JOIN sys_dept d ON d.dept_id=u.dept_id WHERE u.user_id=? AND u.tenant_id=? AND u.status='0' AND u.del_flag='0' AND "+com.seal.oa.system.MemberIdentity.internalCondition("u"),user,s.tenant());
        if(people.isEmpty())throw new ApiException(400,"请选择本企业有效的内部员工，并确认该员工已有员工档案；人员已失效时请重新选择");
        return people.get(0);
    }
    private void requireNoLegacy(CommissionService s,long contract){if(s.count("SELECT COUNT(*) FROM oa_commission_attribution WHERE tenant_id=? AND contract_id=? AND source_type<>'department' AND status='confirmed'",s.tenant(),contract)>0)throw new ApiException(409,"该合同已有原方式确认归属，请继续沿用原规则，避免两套规则重复计提；新方案用于未确认原归属的合同项目");}
    public Map<String,Object> options(CommissionService s){
        s.require("access");var eligibleProjectIds=businessProjects.ids(s.tenant());var projects=s.rows("SELECT p.id,p.name,p.code,p.contract_id,p.customer_id,c.name AS contract_name FROM oa_delivery_project p JOIN oa_crm_contract c ON c.id=p.contract_id WHERE p.tenant_id=? AND c.deleted=0 ORDER BY p.id DESC",s.tenant()).stream().filter(p->eligibleProjectIds.contains(number(p.get("id")))).filter(p->{try{s.checkCustomer(number(p.get("customerId")));return true;}catch(ApiException e){if(e.code()==403)return false;throw e;}}).toList();
        return Map.of("projects",projects,"rules",dictionary.options(),"people",s.people(),"canAccount",s.system().hasModuleAction(s.actor(),341400,"statement_accounting"));
    }
    public Map<String,Object> catalog(CommissionService s){
        s.require("access");
        var rows=s.rows("""
                SELECT x.*,p.name AS project_name,c.id AS contract_id,c.name AS contract_name,
                       m.id AS customer_id,m.name AS customer_name
                FROM oa_commission_plan x
                LEFT JOIN oa_delivery_project p ON x.entity_type='project' AND p.id=x.entity_id AND p.tenant_id=x.tenant_id
                JOIN oa_crm_contract c ON c.id=CASE WHEN x.entity_type='contract' THEN x.entity_id ELSE p.contract_id END AND c.tenant_id=x.tenant_id
                JOIN oa_merchant m ON m.id=c.customer_id AND m.tenant_id=x.tenant_id
                WHERE x.tenant_id=? ORDER BY x.update_time DESC,x.id DESC
                """,s.tenant()).stream().filter(row->{try{s.checkCustomer(number(row.get("customerId")));return true;}catch(ApiException e){if(e.code()==403)return false;throw e;}}).toList();
        for(var row:rows)row.put("plan",s.object(row.remove("snapshotJson")));
        var result=new LinkedHashMap<String,Object>(options(s));result.put("plans",rows);return result;
    }
    private Map<String,Object> statement(CommissionService s,long id){var r=s.one("SELECT b.*,p.name AS project_name,p.contract_id,m.name AS customer_name,c.customer_id,c.tenant_id FROM oa_crm_contract_monthly_settlement b JOIN oa_delivery_project p ON p.id=b.project_id JOIN oa_crm_contract c ON c.id=p.contract_id JOIN oa_merchant m ON m.id=c.customer_id WHERE b.id=? AND c.tenant_id=?",id,s.tenant());s.checkCustomer(number(r.get("customerId")));return r;}
    public List<Map<String,Object>> statements(CommissionService s,long project){
        s.require("access");project(s,project);var rows=s.rows("SELECT b.id,b.service_month,b.amount,b.status,x.revision AS commission_revision,x.result_json FROM oa_crm_contract_monthly_settlement b LEFT JOIN oa_commission_statement_basis x ON x.statement_id=b.id WHERE b.project_id=? ORDER BY b.service_month DESC,b.id DESC",project);
        for(var row:rows){var json=row.remove("resultJson");row.put("commissionResult",text(json).isBlank()?Map.of():s.object(json));}return rows;
    }
    public Map<String,Object> basis(CommissionService s,long statement){
        s.require("access");var row=statement(s,statement);var existing=s.rows("SELECT * FROM oa_commission_statement_basis WHERE statement_id=? AND tenant_id=?",statement,s.tenant());
        var plan=existing.isEmpty()?resolvedPlan(s,number(row.get("projectId")),text(row.get("serviceMonth"))):s.object(existing.get(0).get("planJson"));
        var input=existing.isEmpty()?new LinkedHashMap<String,Object>():s.object(existing.get(0).get("inputJson"));
        var result=new LinkedHashMap<String,Object>();result.put("statement",row);result.put("plan",plan);result.put("input",input);result.put("revision",existing.isEmpty()?0:existing.get(0).get("revision"));result.put("invoicedAmount",invoice(s,row));result.put("result",existing.isEmpty()?Map.of():s.object(existing.get(0).get("resultJson")));result.put("costPrefill",costPrefill(s,row));return result;
    }
    private Map<String,Object> costPrefill(CommissionService s,Map<String,Object> statement){
        var details=text(statement.get("settlementDetailsJson")).isBlank()?Map.<String,Object>of():s.object(statement.get("settlementDetailsJson"));
        if(!Boolean.TRUE.equals(details.get("accountingConfirmed")))return Map.of("available",false);
        var defaults=new LinkedHashMap<String,Object>();
        // The bill stores a total, so do not invent a salary/insurance split or count employee tax twice.
        defaults.put("otherCost",money(statement.get("directCostAmount")));
        defaults.put("tax",money(details.get("accountingTaxAmount")));
        return Map.of("available",true,"defaults",defaults,"source", "estimate".equals(details.get("accountingBasisSource"))?"账单已录入的预计成本":"账单已核对的成本", "billRevision",statement.get("revision"));
    }
    private BigDecimal invoice(CommissionService s,Map<String,Object> statement){return s.moneyValue("SELECT COALESCE(SUM(amount),0) FROM oa_finance_record WHERE contract_id=? AND term_key=? AND record_type='invoice' AND status='confirmed'",statement.get("contractId"),statement.get("termKey"));}
    public Map<String,Object> saveBasis(CommissionService s,long id,Map<String,Object> body){
        if(!s.system().hasModuleAction(s.actor(),341400,"statement_accounting"))throw new ApiException(403,"需要财务核定毛利与提成权限");s.require("access");s.mutex();var row=statement(s,id);
        if(!"active".equals(row.get("status")))throw new ApiException(409,"请先确认客户账单");
        if(s.count("SELECT COUNT(*) FROM oa_commission_line l JOIN oa_commission_batch b ON b.id=l.batch_id JOIN oa_commission_statement_basis x ON x.attribution_id=l.attribution_id WHERE x.statement_id=? AND b.status='approving'",id)>0)throw new ApiException(409,"该账单提成正在审批，请先退回再修正");
        requireNoLegacy(s,number(row.get("contractId")));
        var old=s.rows("SELECT * FROM oa_commission_statement_basis WHERE statement_id=? FOR UPDATE",id);if(!old.isEmpty())s.version(old.get(0),body);
        var plan=old.isEmpty()?resolvedPlan(s,number(row.get("projectId")),text(row.get("serviceMonth"))):s.object(old.get(0).get("planJson"));if(plan.isEmpty())throw new ApiException(400,"请先为项目配置生效月份适用的提成规则和人员");
        if(s.list(plan.get("participants")).isEmpty())throw new ApiException(400,"该项目已选择基础提成方案，请先在项目提成方案中配置提成人员及份额");
        var config=s.object(s.object(plan.get("rule")).get("config"));var input=new LinkedHashMap<String,Object>();
        for(String k:List.of("wages","tax","insurance","contractFee","marketing","internalCost","otherCost","rebate"))input.put(k,nonnegative(body.get(k),k));
        boolean simpleRule=simple(config);
        input.put("operationRate",simpleRule?BigDecimal.ZERO:rate(body.getOrDefault("operationRate",config.get("operationRate"))));
        for(String k:List.of("headcount","taxSites")){long n=simpleRule?0:number(body.get(k));if(!simpleRule&&(n<0||n>10000000||decimal(body.getOrDefault(k,0)).compareTo(BigDecimal.valueOf(n))!=0))throw new ApiException(400,"人数及税源地数量须为非负整数");input.put(k,n);}
        if(simpleRule){input.put("headcount",0);input.put("taxSites",0);input.put("rebate",money(0));}
        input.put("formalHandover",!simpleRule&&Boolean.TRUE.equals(body.get("formalHandover")));input.put("taxRebateEligible",!simpleRule&&Boolean.TRUE.equals(body.get("taxRebateEligible")));
        String release=simpleRule?"":text(body.get("riskReleaseDate"));if(!release.isBlank()){LocalDate date=day(release);LocalDate quarter=quarterEnd(text(row.get("serviceMonth")));if(!date.isAfter(quarter)||date.isAfter(today()))throw new ApiException(400,"风险金释放日须在服务季度结束之后，且不能晚于今天");input.put("riskReleaseDate",date.toString());}
        input.put("accountingDate",today().toString());
        if(number(input.get("taxSites"))>0&&s.list(plan.get("participants")).stream().noneMatch(p->"tax_bonus".equals(p.get("side"))))throw new ApiException(400,"填写有效税源地时，请先在项目方案中明确税源地奖励领取人");
        input.put("remark",text(body.get("remark")));if(text(input.get("remark")).length()>2000)throw new ApiException(400,"备注最多2000字");
        var billed=invoice(s,row);if(billed.signum()<=0)throw new ApiException(409,"请先登记实际开票");if(billed.compareTo(money(body.get("invoicedAmount")))!=0)throw new ApiException(409,"开票金额已变化，请重新打开核定");
        var result=calculate(billed,input,config,s.object(plan.get("options")),text(row.get("serviceMonth")));long attribution;
        if(old.isEmpty()){
            attribution=s.insert("INSERT INTO oa_commission_attribution(tenant_id,customer_id,contract_id,term_key,rule_id,rule_json,participants_json,business_kind,basis_date,status,reason,create_by,source_type,settlement_mode) VALUES(?,?,?,?,0,?,?,'first',?,'confirmed','项目月份财务核定',?,'department','monthly')",s.tenant(),row.get("customerId"),row.get("contractId"),row.get("termKey"),s.json(plan.get("rule")),s.json(plan.get("participants")),YearMonth.parse(text(row.get("serviceMonth"))).atDay(1),s.actor());
            s.jdbc().update("INSERT INTO oa_commission_statement_basis(statement_id,tenant_id,attribution_id,input_json,plan_json,result_json,create_by) VALUES(?,?,?,?,?,?,?)",id,s.tenant(),attribution,s.json(input),s.json(plan),s.json(result),s.actor());
        } else {attribution=number(old.get(0).get("attributionId"));s.jdbc().update("UPDATE oa_commission_statement_basis SET input_json=?,result_json=?,revision=revision+1,update_time=CURRENT_TIMESTAMP WHERE statement_id=?",s.json(input),s.json(result),id);}
        s.history("attribution",attribution,"财务核定部门提成基数／释放条件",Map.of("before",old,"input",input,"result",result));return basis(s,id);
    }
    static String month(Object value){try{String text=text(value);YearMonth.parse(text);if(!text.matches("[1-9][0-9]{3}-(0[1-9]|1[0-2])"))throw new Exception();return text;}catch(Exception e){throw new ApiException(400,"月份格式须为YYYY-MM");}}
    static LocalDate quarterEnd(String month){var m=YearMonth.parse(month);return YearMonth.of(m.getYear(),((m.getMonthValue()-1)/3+1)*3).atEndOfMonth();}
    public static String label(String side){return Map.of("development","销售提成","commercial","商务提成","pm","PM提成","backoffice","中后台提成","supervisor","主管团提","quarter_bonus","季度奖励","tax_bonus","税源地奖励","manual","财务调整").getOrDefault(side,side);}

    void contribute(CommissionService s,LocalDate cutoff,long excluded,Set<Long> scope,Long self,List<Map<String,Object>> lines,List<Map<String,Object>> views,List<Object> evidence){
        var sources=CustomerStatementCommission.sources(s,cutoff);
        var receipts=new Receipts(s,sources,cutoff);
        var reviews=new CommissionReview(s,cutoff,false);
        var supervisorGroups=new LinkedHashMap<String,List<Map<String,Object>>>();var quarterGroups=new LinkedHashMap<String,List<Map<String,Object>>>();var taxGroups=new ArrayList<Map<String,Object>>();
        for(var source:sources){
            if(source.get("attributionId")==null||source.get("resultJson")==null||s.object(source.get("resultJson")).isEmpty())continue;
            long attr=number(source.get("attributionId"));if(scope!=null&&!scope.contains(attr)||YearMonth.parse(text(source.get("serviceMonth"))).atDay(1).isAfter(cutoff))continue;
            // Aggregate team/quarter sources before filtering the viewing employee. Customer scope must cover the full team.
            if(self==null){try{s.checkCustomer(number(source.get("customerId")));}catch(ApiException e){if(e.code()==403)continue;throw e;}}
            var plan=s.object(source.get("planJson"));var rule=s.object(plan.get("rule"));var config=s.object(rule.get("config"));var input=s.object(source.get("inputJson"));var result=s.object(source.get("resultJson"));
            if(!text(input.get("accountingDate")).isBlank()&&day(input.get("accountingDate")).isAfter(cutoff))continue;
            if(!simple(config)&&self==null&&(Boolean.TRUE.equals(s.object(plan.get("options")).get("supervisorEnabled"))||Boolean.TRUE.equals(config.get("quarterEnabled")))&&!s.allDataScope())throw new ApiException(403,"主管及季度汇总提成需要完整客户数据范围，请授权提成核算全部数据或由超级管理员核算");
            var people=s.list(source.getOrDefault("suggestedParticipants",plan.get("participants")));if(people.isEmpty())continue;
            boolean billBased=Boolean.TRUE.equals(source.get("customerAccounting"));
            var inv=billBased?money(source.get("billAmount")):invoice(s,source);
            if(!billBased&&inv.compareTo(money(result.get("invoiceAmount")))!=0)throw new ApiException(409,"项目“"+source.get("projectName")+"” "+source.get("serviceMonth")+"开票金额变化，请重新核定部门提成");
            var cash=receipts.net(source);
            if(billBased&&attr<0&&cash.signum()<=0)continue;
            var progress=new CustomerStatementCommission.Cash(inv,cash);
            BigDecimal ratio=billBased?progress.ratio():inv.signum()>0?cash.max(BigDecimal.ZERO).min(inv).divide(inv,8,RoundingMode.HALF_UP):BigDecimal.ZERO;
            if(billBased)source.put("netCash",cash);
            if(!billBased&&"full".equals(s.object(plan.get("options")).get("cashPolicy"))&&cash.compareTo(money(source.get("billAmount")))<0)ratio=BigDecimal.ZERO;
            BigDecimal groupRatio="active".equals(source.get("statementStatus"))&&(Boolean.TRUE.equals(result.get("qualified"))||decimal(result.get("residual")).signum()<0)?ratio:BigDecimal.ZERO;
            if(!"active".equals(source.get("statementStatus"))||!Boolean.TRUE.equals(result.get("qualified")))ratio=BigDecimal.ZERO;
            evidence.add(List.of(source,inv,cash,ratio));source.put("ratio",ratio);source.put("groupRatio",groupRatio);source.put("plan",plan);source.put("rule",rule);source.put("config",config);source.put("result",result);source.put("input",input);
            var participants=new ArrayList<Map<String,Object>>();boolean released=!text(input.get("riskReleaseDate")).isBlank()&&!day(input.get("riskReleaseDate")).isAfter(cutoff);
            for(String side:List.of("development","commercial","pm","backoffice")){
                var team=people.stream().filter(p->side.equals(p.get("side"))).toList();BigDecimal due=money(s.object(result.get("due")).get(side));
                BigDecimal qualified=money(due.multiply(ratio));BigDecimal held=Set.of("development","pm").contains(side)?pct(qualified,result.get("riskRate")):BigDecimal.ZERO;
                var eligible=released?qualified:qualified.subtract(held);
                addTeam(s,source,side,team,billBased?due:qualified,eligible,excluded,self,lines,participants,evidence,reviews);
            }
            views.add(view(source,participants));
            if(!simple(config)&&Boolean.TRUE.equals(s.object(plan.get("options")).get("supervisorEnabled")))for(var person:people)if("supervisor".equals(person.get("side")))supervisorGroups.computeIfAbsent(source.get("serviceMonth")+":"+person.get("userId"),k->new ArrayList<>()).add(withPerson(source,person));
            if(Boolean.TRUE.equals(config.get("quarterEnabled"))&&cutoff.isAfter(quarterEnd(text(source.get("serviceMonth")))))for(var person:people)if("development".equals(person.get("side")))quarterGroups.computeIfAbsent(quarterEnd(text(source.get("serviceMonth")))+":"+person.get("userId"),k->new ArrayList<>()).add(withPerson(source,person));
            if(Boolean.TRUE.equals(config.get("taxBonusEnabled")))taxGroups.add(source);
        }
        for(var group:supervisorGroups.values()){
            var first=group.get(0);var tiers=s.list(s.object(first.get("config")).get("supervisorTiers"));BigDecimal base=BigDecimal.ZERO;
            for(var row:group){if(!s.hash(tiers).equals(s.hash(s.object(row.get("config")).get("supervisorTiers"))))throw new ApiException(409,"同一主管同月的团队阶梯配置不一致，请统一项目规则后核算");base=base.add(decimal(s.object(row.get("result")).get("residual")).multiply(decimal(row.get("groupRatio"))).multiply(decimal(s.object(row.get("person")).get("share"))).divide(new BigDecimal("100"),8,RoundingMode.HALF_UP));}
            BigDecimal total=progressive(base,tiers);distributeGroup(s,group,"supervisor",total,excluded,self,lines,views,evidence);
        }
        for(var group:quarterGroups.values()){
            var first=group.get(0);var tiers=s.list(s.object(first.get("config")).get("quarterTiers"));BigDecimal gross=BigDecimal.ZERO,sales=BigDecimal.ZERO;
            for(var row:group){if(!s.hash(tiers).equals(s.hash(s.object(row.get("config")).get("quarterTiers"))))throw new ApiException(409,"同一销售同季度奖励档位不一致，请统一后核算");var result=s.object(row.get("result"));var factor=decimal(row.get("ratio")).multiply(decimal(s.object(row.get("person")).get("share"))).divide(new BigDecimal("100"),8,RoundingMode.HALF_UP);gross=gross.add(decimal(result.get("grossMargin")).multiply(decimal(row.get("groupRatio"))).multiply(decimal(s.object(row.get("person")).get("share"))).divide(new BigDecimal("100"),8,RoundingMode.HALF_UP));sales=sales.add(decimal(s.object(result.get("due")).get("development")).multiply(factor).multiply(new BigDecimal("100").subtract(decimal(result.get("riskRate")))).divide(new BigDecimal("100"),8,RoundingMode.HALF_UP));}
            distributeGroup(s,group,"quarter_bonus",pct(sales,band(gross,tiers)),excluded,self,lines,views,evidence);
        }
        // Tax-source rewards use the company's remainder after base departments, supervisor and quarterly rewards.
        for(var source:taxGroups){var config=s.object(source.get("config"));BigDecimal residual=decimal(s.object(source.get("result")).get("residual")).multiply(decimal(source.get("ratio")));
            for(var v:views)if(number(v.get("id"))==number(source.get("attributionId")))for(var p:s.list(v.get("participants")))if(Set.of("supervisor","quarter_bonus").contains(p.get("side")))residual=residual.subtract(decimal(p.get("eligible")));
            var rate=decimal(s.object(source.get("input")).get("rebate")).signum()>0?decimal(config.get("taxSiteRate")).multiply(BigDecimal.valueOf(number(s.object(source.get("input")).get("taxSites")))).min(decimal(config.get("taxBonusCap"))):BigDecimal.ZERO;
            var people=s.list(s.object(source.get("plan")).get("participants")).stream().filter(p->"tax_bonus".equals(p.get("side"))).toList();var participants=new ArrayList<Map<String,Object>>();BigDecimal total=pct(residual.max(BigDecimal.ZERO),rate);addTeam(s,source,"tax_bonus",people,total,total,excluded,self,lines,participants,evidence,null);views.add(view(source,participants));}
        if(self!=null)for(var view:views)if("department".equals(view.get("sourceType")))view.put("participants",s.list(view.get("participants")).stream().filter(p->number(p.get("userId"))==self).toList());
    }
    static boolean legacyRelease(CommissionService s,long attribution,long user,String side) {
        return s.rows("SELECT l.snapshot_json FROM oa_commission_line l JOIN oa_commission_batch b ON b.id=l.batch_id WHERE b.tenant_id=? AND l.attribution_id=? AND l.user_id=? AND l.side=? AND b.status IN ('approved','linked')",s.tenant(),attribution,user,side)
                .stream().anyMatch(r->"bill_confirmed".equals(s.object(r.get("snapshotJson")).get("calculationMode")));
    }
    /** One read per set of contracts. Refunds are charged to the original receipt, never to two months. */
    static final class Receipts {
        private record Key(long contract,String term) {}
        private final Map<Key,BigDecimal> totals=new HashMap<>();
        private final Map<Key,String> errors=new HashMap<>();
        Receipts(CommissionService s,List<Map<String,Object>> bills,LocalDate cutoff){
            var contracts=bills.stream().map(b->number(b.get("contractId"))).filter(id->id>0).distinct().toList();
            if(contracts.isEmpty())return;
            var args=new ArrayList<Object>(List.of(cutoff,cutoff));args.addAll(contracts);
            for(var receipt:s.rows("""
                    SELECT r.contract_id,r.term_key,r.amount,
                      (SELECT COALESCE(SUM(f.amount),0) FROM oa_finance_record f
                       WHERE f.original_receipt_id=r.id AND f.record_type IN ('refund','reversal')
                       AND f.status='confirmed' AND f.business_date<=?) AS refunded,
                      CASE WHEN r.amount<0 AND NOT EXISTS(SELECT 1 FROM oa_finance_record f
                       WHERE f.receipt_id=r.id AND f.status='confirmed' AND f.original_receipt_id IS NOT NULL)
                       THEN 1 ELSE 0 END AS unmatched
                    FROM oa_crm_contract_receipt r WHERE r.receipt_date<=? AND r.contract_id IN (
                    """+String.join(",",Collections.nCopies(contracts.size(),"?"))+")",args.toArray())){
                var key=key(receipt);
                if(number(receipt.get("unmatched"))==1)errors.put(key,"合同存在未关联原到账的负向流水，须先核对后才能计算提成");
                if(money(receipt.get("amount")).signum()<=0)continue;
                var net=money(receipt.get("amount")).subtract(money(receipt.get("refunded")));
                if(net.signum()<0)errors.put(key,"原到账的累计退款冲销超过到账金额");
                totals.merge(key,net,BigDecimal::add);
            }
        }
        private Key key(Map<String,Object> row){return new Key(number(row.get("contractId")),text(row.get("termKey")));}
        BigDecimal net(Map<String,Object> row){
            var key=key(row);
            if(errors.containsKey(key))throw new ApiException(409,errors.get(key));
            return totals.getOrDefault(key,money(0));
        }
    }
    private Map<String,Object> withPerson(Map<String,Object> source,Map<String,Object> person){var r=new LinkedHashMap<>(source);r.put("person",person);return r;}
    private void distributeGroup(CommissionService s,List<Map<String,Object>> group,String side,BigDecimal total,long excluded,Long self,List<Map<String,Object>> lines,List<Map<String,Object>> views,List<Object> evidence){
        // Weight a single team award back to its project/month sources for auditable company profit allocation.
        var weights=group.stream().map(r->{var result=s.object(r.get("result"));var base="quarter_bonus".equals(side)?decimal(s.object(result.get("due")).get("development")).multiply(decimal(r.get("ratio"))):decimal(result.get("residual")).multiply(decimal(r.get("groupRatio")));return base.multiply(decimal(s.object(r.get("person")).get("share"))).divide(new BigDecimal("100"),8,RoundingMode.HALF_UP).max(BigDecimal.ZERO);}).toList();BigDecimal sum=weights.stream().reduce(BigDecimal.ZERO,BigDecimal::add);var parts=sum.signum()==0?Collections.nCopies(group.size(),money(0)):s.weightedSplit(total,weights,sum);
        for(int i=0;i<group.size();i++){var source=group.get(i);var p=new LinkedHashMap<>(s.object(source.get("person")));p.put("share",100);var people=new ArrayList<Map<String,Object>>();addTeam(s,source,side,List.of(p),parts.get(i),parts.get(i),excluded,self,lines,people,evidence,null);views.add(view(source,people));}
    }
    private Map<String,Object> view(Map<String,Object> source,List<Map<String,Object>> participants){var r=new LinkedHashMap<String,Object>();r.put("id",source.get("attributionId"));r.put("applicationId",0);r.put("customerId",source.get("customerId"));r.put("customerName",source.get("customerName"));r.put("contractId",source.get("contractId"));r.put("projectId",source.get("projectId"));r.put("contractName",source.get("contractName"));r.put("projectName",source.get("projectName"));r.put("jobTitle",source.get("serviceMonth")+" 项目月度提成");r.put("talentName","");r.put("participants",participants);r.put("sourceType","department");r.put("basisDate",text(source.get("serviceMonth"))+"-01");return r;}
    private void addTeam(CommissionService s,Map<String,Object> source,String side,List<Map<String,Object>> team,BigDecimal total,BigDecimal eligible,long excluded,Long self,List<Map<String,Object>> lines,List<Map<String,Object>> persons,List<Object> evidence,CommissionReview reviews){
        if(team.isEmpty())return;
        var totals=s.split(total,team);
        boolean billBased=Boolean.TRUE.equals(source.get("customerAccounting"));
        var cash=new CustomerStatementCommission.Cash(money(source.get("billAmount")),money(source.get("netCash")));
        var earnings=billBased?List.<BigDecimal>of():s.split(eligible,team);
        for(int i=0;i<team.size();i++){
            var person=team.get(i);long user=number(person.get("userId"));long attribution=number(source.get("attributionId"));
            var full=totals.get(i);
            var review=billBased?reviews.state(source,person,full,cash):null;
            if(billBased){
                if(!review.current())continue;
                full=review.total();
                evidence.add(List.of("published",review.version(),full,review.paid()));
            }
            var earned=billBased?review.paid():earnings.get(i);
            var previous=s.reserved(attribution,user,side,excluded);
            var amount=earned.subtract(previous);
            // A previously approved bill-only entitlement was already released under the old policy.
            if(billBased&&previous.signum()>0&&amount.signum()<0&&legacyRelease(s,attribution,user,side))
                amount=full.min(previous).max(earned).subtract(previous);
            var snap=new LinkedHashMap<>(person);snap.put("side",side);snap.put("rule",source.get("rule"));snap.put("customerName",source.get("customerName"));snap.put("contractName",source.get("contractName"));snap.put("contractId",source.get("contractId"));snap.put("customerId",source.get("customerId"));snap.put("projectName",source.get("projectName"));snap.put("jobTitle",source.get("serviceMonth")+" "+label(side));snap.put("talentName","");snap.put("projectId",source.get("projectId"));snap.put("serviceMonth",source.get("serviceMonth"));snap.put("statementId",source.get("statementId"));snap.put("sourceType","department");snap.put("netAllocated",money(decimal(s.object(source.get("result")).get("grossMargin")).multiply(decimal(source.get("ratio")))));snap.put("totalCommission",full);snap.put("eligible",earned);snap.put("reserved",previous);snap.put("held",full.subtract(earned));snap.put("calculation",source.get("result"));snap.put("cutoffDate",source.get("serviceMonth"));snap.put("holdReason","按确认回款进度结算；风险暂扣单列，满足财务确认释放日期后结算");
            if(billBased){
                snap.put("calculationMode","bill_net_cash");snap.put("reviewId",review.version());snap.put("netCash",cash.net());snap.put("billAmount",cash.bill());
                snap.put("receiptPercent",money(cash.ratio().movePointRight(2)));snap.put("eligible",previous.add(amount));
                snap.put("held",full.subtract(previous.add(amount)).max(BigDecimal.ZERO));
                snap.put("holdReason","按账单累计净回款比例计算，扣除已核算金额，退款或冲销在后续批次补差");
            }
            persons.add(snap);evidence.add(List.of(attribution,user,side,previous,earned));if(amount.signum()!=0&&(self==null||self==user))lines.add(Map.of("attributionId",attribution,"userId",user,"side",side,"amount",amount,"snapshot",snap));
        }
    }
}
