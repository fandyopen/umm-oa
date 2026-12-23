package com.seal.oa.delivery;

import com.seal.oa.auth.AuthContext;
import com.seal.oa.common.ApiException;
import com.seal.oa.recruitment.RecruitmentService;
import com.seal.oa.system.SystemService;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import java.math.BigDecimal;
import java.time.YearMonth;
import java.util.*;
import static com.seal.oa.recruitment.RecruitmentService.*;

@Service
public class ProjectEstimateService {
    @org.springframework.beans.factory.annotation.Autowired private com.seal.oa.delivery.ProjectBusinessEligibility businessProjects;
    @org.springframework.beans.factory.annotation.Autowired private ProjectHandoverLinks handovers;
    public static final long MODULE=341806;
    private final RecruitmentService db;
    private final DeliveryProjectService projects;
    private final SystemService system;
    public ProjectEstimateService(RecruitmentService db,DeliveryProjectService projects,SystemService system){this.db=db;this.projects=projects;this.system=system;}
    private long tenant(){return system.requireCurrentUser().tenantId();}
    private boolean allowed(String action){return system.hasModuleAccess(AuthContext.userId(),MODULE)&&system.hasModuleAction(AuthContext.userId(),MODULE,action);}
    private void require(String action){if(!allowed(action))throw new ApiException(403,"没有项目费用测算的"+(action.equals("view_profit")?"成本与毛利":"访问或操作")+"权限");}
    private Map<String,Object> permissions(){return Map.of("canAdd",allowed("add"),"canEdit",allowed("edit"),"canRemove",allowed("remove"),"canViewProfit",allowed("view_profit"));}
    private boolean contains(Object value,String query){return text(value).toLowerCase(Locale.ROOT).contains(text(query).toLowerCase(Locale.ROOT));}
    private Map<String,Object> snapshot(Map<String,Object> p){return snapshot(p,true);}
    private Map<String,Object> snapshot(Map<String,Object> p,boolean includePositions){
        var result=new LinkedHashMap<String,Object>();
        for(String key:List.of("id","name","code","customerId","customerName","contractId","contractName","managerName","projectServiceVersion","serviceFeeRule","serviceFeeRuleLabel","managementFeeUnit","managementFeeUnitLabel","projectStartDate","projectEndDate","serviceType","serviceTypeLabel"))result.put(key,p.get(key));
        result.put("lifecycleStatus",ProjectStatus.lifecycle(p));
        var config=db.object(p.get("serviceConfig"));var clean=new LinkedHashMap<String,Object>();
        for(String flag:List.of("payrollService","socialInsuranceService","housingFundService","commercialInsuranceService"))clean.put(flag,Boolean.TRUE.equals(config.get(flag)));
        clean.put("recruitmentRequired",Boolean.TRUE.equals(p.get("recruitmentRequired")));
        for(String key:List.of("serviceFeePercent","pricingMode","employmentEmployer"))clean.put(key,config.get(key));
        result.put("config",clean);if(includePositions)positionDefaults(p,result);return result;
    }
    private void positionDefaults(Map<String,Object> project,Map<String,Object> snapshot){
        var positions=new ArrayList<Map<String,Object>>();String source="";
        if(Boolean.TRUE.equals(project.get("recruitmentRequired"))){
            for(var job:db.rows("SELECT j.title AS name,j.headcount AS reference_headcount FROM oa_delivery_project_job pj JOIN oa_recruit_job j ON j.id=pj.job_id AND j.tenant_id=? WHERE pj.project_id=? AND j.job_kind='recruitment' AND j.status<>'deleted' ORDER BY j.create_time DESC,j.id DESC",tenant(),project.get("id")))positions.add(job);
            if(!positions.isEmpty())source="本项目关联招聘职位（人数为需求参考，不代表当期工作量）";
        }
        if(positions.isEmpty()){
            var handover=handovers.effective(num(project.get("id")));
            if(!handover.isEmpty()&&num(handover.get("tenantId"))==tenant()){
                for(Object value:db.array(db.object(handover.get("dataJson")).get("positions"))){var row=db.object(value);if(text(row.get("name")).isBlank())continue;var item=new LinkedHashMap<String,Object>();item.put("name",row.get("name"));item.put("referenceHeadcount",num(row.get("count")));item.put("location",text(row.get("location")));item.put("remark",text(row.get("remark")));positions.add(item);}
                if(!positions.isEmpty())source="本项目已生效交接 V"+handover.get("versionNo")+"（人数为初始参考）";
            }
        }
        snapshot.put("positions",positions.stream().limit(200).toList());snapshot.put("positionsSource",source);
    }
    private void period(Map<String,Object> row,Map<String,Object> snapshot,String month){
        String start=text(snapshot.get("projectStartDate")),end=text(snapshot.get("projectEndDate"));
        boolean outside=!start.isBlank()&&month.compareTo(start.substring(0,Math.min(start.length(),7)))<0||!end.isBlank()&&month.compareTo(end.substring(0,Math.min(end.length(),7)))>0;
        row.put("outsideServicePeriod",outside);row.put("periodLabel",outside?"超出服务期测算":start.isBlank()&&end.isBlank()?"未记录服务期":"服务期内测算");
    }
    private String signature(Map<String,Object> snapshot){return db.json(List.of(snapshot.getOrDefault("projectServiceVersion",0),text(snapshot.get("serviceFeeRule")),text(snapshot.get("managementFeeUnit")),db.object(snapshot.get("config")),text(snapshot.get("projectStartDate")),text(snapshot.get("projectEndDate"))));}
    public Map<String,Object> options(){
        require("access");var result=new LinkedHashMap<>(permissions());var eligible=businessProjects.ids(tenant());result.put("projects",projects.estimationProjects().stream().filter(p->eligible.contains(num(p.get("id")))).map(p->snapshot(p,false)).toList());return result;
    }
    public Map<String,Object> project(long id){require("access");var project=projects.estimationProject(id);businessProjects.require(id,tenant());return snapshot(project);}
    private String month(Object value){String month=text(value);try{if(!month.matches("[1-9][0-9]{3}-(0[1-9]|1[0-2])"))throw new IllegalArgumentException();YearMonth.parse(month);return month;}catch(Exception e){throw new ApiException(400,"测算月份格式应为YYYY-MM");}}
    private Map<String,Object> record(long id,boolean lock){return db.one("SELECT e.*,p.name AS project_name,p.code AS project_code,m.name AS customer_name,c.name AS contract_name,p.status AS project_status,u.nick_name AS creator_name FROM oa_project_cost_estimate e JOIN oa_delivery_project p ON p.id=e.project_id AND p.tenant_id=e.tenant_id JOIN oa_merchant m ON m.id=p.customer_id JOIN oa_crm_contract c ON c.id=p.contract_id LEFT JOIN sys_user u ON u.user_id=e.create_by WHERE e.id=? AND e.tenant_id=?"+(lock?" FOR UPDATE":""),id,tenant());}
    private Map<String,Object> publicRecord(Map<String,Object> original,boolean detail){
        var row=new LinkedHashMap<>(original);var input=db.object(row.remove("inputJson"));var snap=db.object(row.remove("snapshotJson"));
        period(row,snap,text(row.get("serviceMonth")));row.put("lifecycleStatus",ProjectStatus.lifecycle(Map.of("status",text(row.get("projectStatus")))));
        boolean profit=allowed("view_profit");
        if(!profit)for(String key:List.of("directCostAmount","projectTaxAmount","totalCostAmount","grossMargin"))row.remove(key);
        if(detail){
            input=new LinkedHashMap<>(input);
            if(!profit){input.remove("costs");input.remove("payrollSource");}
            row.put("input",input);row.put("snapshot",snap);
            var current=snapshot(projects.estimationProject(num(row.get("projectId"))));row.put("configChanged",!signature(snap).equals(signature(current)));
            if(profit&&input.get("payrollSource") instanceof Map<?,?>){
                var previous=db.object(input.get("payrollSource"));
                var source=payrollSource(num(row.get("projectId")),text(row.get("serviceMonth")));
                row.put("sourceChanged",!Objects.equals(previous.get("fingerprint"),db.object(source.get("source")).get("fingerprint")));
            }
        }
        BigDecimal invoice=(BigDecimal)row.get("invoiceAmount");
        row.put("costStatus",original.get("totalCostAmount")==null?"成本待补充":"已核对测算成本");
        if(profit)row.put("grossMarginRate",invoice.signum()>0&&row.get("grossMargin")!=null?((BigDecimal)row.get("grossMargin")).multiply(BigDecimal.valueOf(100)).divide(invoice,2,java.math.RoundingMode.HALF_UP):null);
        return row;
    }
    public Map<String,Object> list(Map<String,String> q){
        require("access");var visible=new HashSet<Long>();for(var p:projects.estimationProjects())visible.add(num(p.get("id")));
        long filter=num(q.get("projectId"));if(filter>0)projects.estimationProject(filter);
        var all=db.rows("SELECT e.*,p.name AS project_name,p.code AS project_code,p.status AS project_status,m.name AS customer_name,u.nick_name AS creator_name FROM oa_project_cost_estimate e JOIN oa_delivery_project p ON p.id=e.project_id AND p.tenant_id=e.tenant_id JOIN oa_merchant m ON m.id=p.customer_id LEFT JOIN sys_user u ON u.user_id=e.create_by WHERE e.tenant_id=? ORDER BY e.create_time DESC,e.id DESC",tenant()).stream()
                .filter(r->visible.contains(num(r.get("projectId")))&&(filter==0||filter==num(r.get("projectId"))))
                .filter(r->text(q.get("serviceMonth")).isBlank()||text(q.get("serviceMonth")).equals(text(r.get("serviceMonth"))))
                .filter(r->contains(r.get("name"),q.get("keyword"))||contains(r.get("projectName"),q.get("keyword"))||contains(r.get("customerName"),q.get("keyword")))
                .filter(r->text(q.get("projectStatus")).isBlank()||text(q.get("projectStatus")).equals(ProjectStatus.lifecycle(Map.of("status",text(r.get("projectStatus"))))))
                .map(r->publicRecord(r,false)).toList();
        return db.page(all,q);
    }
    public Map<String,Object> detail(long id){require("access");var row=record(id,false);projects.estimationProject(num(row.get("projectId")));return publicRecord(row,true);}
    private String limited(Object value,int max,String label){String s=text(value).trim();if(s.length()>max)throw new ApiException(400,label+"最多"+max+"字");return s;}
    private Map<String,Object> normalize(Map<String,Object> body,Map<String,Object> old,Map<String,Object> snap){
        var input=new LinkedHashMap<String,Object>();
        for(String key:List.of("invoiceMode","invoiceAmount","serviceFeeRule","managementFeeUnit","serviceFeePercent","pricingMode","customerPayrollAmount","customerSocialAmount","customerFundAmount","customerInsuranceAmount","additionalChargeAmount"))
            if(body.containsKey(key))input.put(key,body.get(key));
        if("manual".equals(input.getOrDefault("invoiceMode","manual"))&&(input.get("invoiceAmount")==null||text(input.get("invoiceAmount")).isBlank()))throw new ApiException(400,"请填写预计开票金额");
        input.put("remark",limited(body.get("remark"),2000,"测算备注"));
        Object raw=body.getOrDefault("lines",List.of());if(!(raw instanceof List<?> rows)||rows.size()>200)throw new ApiException(400,"测算明细最多200行");
        var lines=new ArrayList<Map<String,Object>>();
        for(var value:rows){if(!(value instanceof Map<?,?>))throw new ApiException(400,"测算明细格式错误");var row=db.object(value);var clean=new LinkedHashMap<String,Object>();
            clean.put("name",limited(row.get("name"),120,"费用项目"));clean.put("remark",limited(row.get("remark"),500,"明细备注"));
            for(String key:List.of("quantity","unitPrice","baseAmount","fixedFeeAmount"))clean.put(key,row.get(key)==null||text(row.get(key)).isBlank()?null:ProjectEstimateCalculator.number(row.get(key),key));
            if(row.containsKey("referenceHeadcount"))clean.put("referenceHeadcount",ProjectEstimateCalculator.number(row.get("referenceHeadcount"),"参考人数"));clean.put("location",limited(row.get("location"),200,"服务地点"));lines.add(clean);
        }input.put("lines",lines);
        if(allowed("view_profit")){
            var costs=db.object(body.get("costs"));var clean=new LinkedHashMap<String,Object>();
            for(String key:ProjectEstimateCalculator.COSTS)clean.put(key,ProjectEstimateCalculator.number(costs.get(key),key));
            clean.put("confirmed",Boolean.TRUE.equals(costs.get("confirmed")));clean.put("companyBearsIncomeTax",Boolean.TRUE.equals(costs.get("companyBearsIncomeTax")));input.put("costs",clean);
            var source=db.object(body.get("payrollSource"));
            if(!source.isEmpty()){var valid=new LinkedHashMap<String,Object>();for(String key:List.of("id","label","fingerprint","serviceMonth","sourceKind","sourceStatus","payrollStatus","employeeCount","payrollId"))valid.put(key,limited(source.get(key),2000,"工资来源"));input.put("payrollSource",valid);}
        }else{
            if(body.containsKey("costs")||body.containsKey("payrollSource"))throw new ApiException(403,"未授权填写成本与毛利");
            if(old.containsKey("costs"))input.put("costs",old.get("costs"));if(old.containsKey("payrollSource"))input.put("payrollSource",old.get("payrollSource"));
        }
        return input;
    }
    @Transactional public Map<String,Object> save(long id,Map<String,Object> body){
        require(id==0?"add":"edit");
        var previous=id==0?Map.<String,Object>of():record(id,true);long project=num(id==0?body.get("projectId"):previous.get("projectId"));
        if(id>0&&body.containsKey("projectId")&&num(body.get("projectId"))!=project)throw new ApiException(400,"已有方案不能更换项目，请新建方案");
        var p=projects.estimationProject(project);if(id==0)businessProjects.require(project,tenant());if(id>0)db.revision(previous,body);
        long copyOf=num(body.get("copyOf"));if(id==0&&copyOf>0){var origin=record(copyOf,false);if(num(origin.get("projectId"))!=project)throw new ApiException(400,"复制方案须保留原项目");projects.estimationProject(project);}
        String month=month(body.get("serviceMonth"));String name=limited(body.get("name"),120,"方案名称");if(name.isBlank())name=limited(text(p.get("name"))+" "+month+" 测算",120,"方案名称");
        var old=db.object(previous.get("inputJson"));var snap=id==0||Boolean.TRUE.equals(body.get("refreshProject"))?snapshot(p):db.object(previous.get("snapshotJson"));
        if(id>0&&!allowed("view_profit")&&Boolean.TRUE.equals(body.get("refreshProject")))throw new ApiException(403,"重新带入项目配置需要成本与毛利权限");
        var input=normalize(db.object(body.get("input")),old,snap);
        boolean periodChanged=id>0&&!month.equals(text(previous.get("serviceMonth")));
        boolean refresh=Boolean.TRUE.equals(body.get("refreshProject"));
        if(periodChanged)input.remove("payrollSource");
        if(periodChanged||refresh||id==0&&copyOf>0){var costs=new LinkedHashMap<String,Object>(db.object(input.get("costs")));if(!allowed("view_profit")||!Boolean.TRUE.equals(body.get("costReviewAcknowledged")))costs.put("confirmed",false);if(!costs.isEmpty())input.put("costs",costs);}
        if(refresh)input.remove("payrollSource");
        var result=ProjectEstimateCalculator.calculate(input,db.object(snap.get("config")));
        long user=AuthContext.userId();
        if(id==0)id=db.insert("INSERT INTO oa_project_cost_estimate(tenant_id,project_id,name,service_month,input_json,snapshot_json,invoice_amount,direct_cost_amount,project_tax_amount,total_cost_amount,gross_margin,create_by,update_by) VALUES(?,?,?,?,?,?,?,?,?,?,?,?,?)",tenant(),project,name,month,db.json(input),db.json(snap),result.get("invoiceAmount"),result.get("directCostAmount"),result.get("projectTaxAmount"),result.get("totalCostAmount"),result.get("grossMargin"),user,user);
        else db.jdbc().update("UPDATE oa_project_cost_estimate SET name=?,service_month=?,input_json=?,snapshot_json=?,invoice_amount=?,direct_cost_amount=?,project_tax_amount=?,total_cost_amount=?,gross_margin=?,revision=revision+1,update_by=?,update_time=CURRENT_TIMESTAMP WHERE id=? AND tenant_id=?",name,month,db.json(input),db.json(snap),result.get("invoiceAmount"),result.get("directCostAmount"),result.get("projectTaxAmount"),result.get("totalCostAmount"),result.get("grossMargin"),user,id,tenant());
        return detail(id);
    }
    @Transactional public void remove(long id,int revision){require("remove");var row=record(id,true);projects.estimationProject(num(row.get("projectId")));db.revision(row,Map.of("revision",revision));db.jdbc().update("DELETE FROM oa_project_cost_estimate WHERE id=? AND tenant_id=?",id,tenant());}
    public Map<String,Object> payrollSource(long project,String month){
        require("view_profit");var p=projects.estimationProject(project);month=month(month);
        if(!Boolean.TRUE.equals(db.object(p.get("serviceConfig")).get("payrollService")))return Map.of("available",false,"message","本项目未包含代发工资");
        var sources=db.rows("SELECT s.*,p.status AS payroll_status,p.period AS payroll_period,p.revision AS payroll_revision,p.rules_json AS payroll_rules FROM oa_project_payroll_source s LEFT JOIN oa_hr_payroll p ON p.id=s.payroll_id WHERE s.project_id=? AND s.service_month=? ORDER BY s.create_time DESC,s.id DESC",project,month);
        if(sources.isEmpty())return Map.of("available",false,"message","该项目本月尚无工资资料，可手动填写预计成本");
        var source=sources.get(0);if(!Set.of("draft","submitted","rejected","generated").contains(text(source.get("status"))))return Map.of("available",false,"message","本月工资资料已不可用，请手动核对成本");
        var details=db.object(source.get("detailsJson"));
        var wages=db.array(details.get("rows")).stream().map(db::object).toList();
        var costs=new LinkedHashMap<String,Object>();for(String field:ProjectEstimateCalculator.COSTS)costs.put(field,new BigDecimal("0.00"));
        boolean generated=num(source.get("payrollId"))>0;
        if(generated){if(text(source.get("payrollStatus")).isBlank()||Set.of("void","cancelled").contains(text(source.get("payrollStatus"))))return Map.of("available",false,"message","本月工资批次已作废，请手动核对成本");
            if(!month.equals(text(source.get("payrollPeriod"))))return Map.of("available",false,"message","工资批次月份与测算月份不一致");
            long originalProject=num(db.object(source.get("payrollRules")).get("projectId"));if(originalProject>0&&originalProject!=project)throw new ApiException(409,"工资批次项目不一致，请先核对工资来源");
            wages=db.rows("SELECT i.gross_amount,i.net_amount,i.tax,i.snapshot_json,COALESCE((SELECT SUM(pay.amount) FROM oa_hr_payment pay WHERE pay.item_id=i.id AND pay.status='paid'),0) AS paid_amount FROM oa_hr_payroll_item i WHERE i.payroll_id=? ORDER BY i.id",source.get("payrollId"));
            if(wages.isEmpty())return Map.of("available",false,"message","本月工资批次没有人员明细，请手动核对成本");}
        for(var wage:wages){var values=generated?db.object(db.object(wage.get("snapshotJson")).get("projectWage")):wage;
            add(costs,"grossWages",generated?wage.get("grossAmount"):ProjectEstimateCalculator.number(values.get("grossPay"),"工资").add(new BigDecimal(text(values.getOrDefault("wageAdjustment",0)))));
            add(costs,"incomeTaxAmount",generated?wage.get("tax"):values.get("incomeTax"));
            add(costs,"socialCost",values.get("employerSocial"));add(costs,"fundCost",values.get("employerFund"));add(costs,"insuranceCost",values.get("commercialInsurance"));
        }
        costs.put("companyBearsIncomeTax",Boolean.TRUE.equals((generated?db.object(source.get("payrollRules")):details).get("companyBearsIncomeTax")));
        String status=Map.of("draft","项目草稿，未核对","submitted","待人事核对","rejected","已退回调整","generated","已生成人事工资批次，仍须核对").getOrDefault(text(source.get("status")),"工资资料，仍须核对");
        if(generated){
            String batch=text(source.get("payrollStatus"));status=switch(batch){case "draft"->"人事工资草稿";case "rejected"->"人事工资已退回";case "approving"->"工资审批中";case "approved"->"工资已审批";default->"人事工资待核对";};
            boolean paid=wages.stream().allMatch(w->new BigDecimal(text(w.get("paidAmount"))).compareTo(new BigDecimal(text(w.get("netAmount"))))>=0);
            boolean partial=wages.stream().anyMatch(w->new BigDecimal(text(w.get("paidAmount"))).signum()>0);
            if(batch.equals("approved"))status=paid?"工资已发放":partial?"工资部分发放":"工资已审批，待发放";
        }
        String label=month+" 工资资料 #"+source.get("id")+"（"+status+"，"+wages.size()+"人）";
        var meta=new LinkedHashMap<String,Object>();meta.put("id",text(source.get("id")));meta.put("label",label);meta.put("serviceMonth",month);meta.put("employeeCount",wages.size());meta.put("sourceKind",generated?"payroll":"project");meta.put("sourceStatus",text(source.get("status")));meta.put("payrollStatus",text(source.get("payrollStatus")));meta.put("payrollId",num(source.get("payrollId")));
        meta.put("fingerprint",db.json(List.of(source.get("id"),source.get("revision"),text(source.get("payrollRevision")),status,costs)));
        return Map.of("available",true,"costs",costs,"source",meta);
    }
    private void add(Map<String,Object> out,String field,Object value){out.put(field,((BigDecimal)out.get(field)).add(ProjectEstimateCalculator.number(value,field)));}
}
