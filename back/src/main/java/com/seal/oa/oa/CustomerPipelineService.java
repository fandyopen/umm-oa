package com.seal.oa.oa;

import com.seal.oa.auth.AuthContext;
import com.seal.oa.common.ApiException;
import com.seal.oa.common.JdbcMaps;
import com.seal.oa.system.DataScopeService;
import com.seal.oa.system.SystemService;
import com.seal.oa.workflow.WorkflowActionService;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.*;

import static com.seal.oa.oa.CustomerOpportunityStore.*;

@Service
public class CustomerPipelineService {
    static final long BUSINESS = 340590L;
    private static final List<String> FIELDS = List.of("potentialCooperation","requirement","cooperationIntent","expectedAmount","expectedCloseDate");
    @org.springframework.beans.factory.annotation.Autowired private OpportunityProfile profile;
    private final CustomerOpportunityStore store;
    private final JdbcTemplate jdbc;
    private final SystemService system;
    private final DataScopeService scopes;
    private final ObjectProvider<WorkflowActionService> workflows;
    private final BusinessFollowupReminderService reminders;
    private final ObjectProvider<ContractListGuidanceService> guidance;

    CustomerPipelineService(CustomerOpportunityStore store, JdbcTemplate jdbc, SystemService system,
            DataScopeService scopes, ObjectProvider<WorkflowActionService> workflows,
            BusinessFollowupReminderService reminders, ObjectProvider<ContractListGuidanceService> guidance) {
        this.store=store;
        this.jdbc=jdbc;
        this.system=system;
        this.scopes=scopes;
        this.workflows=workflows;
        this.reminders=reminders;
        this.guidance=guidance;
    }

    private static final Map<String,String> SERVICE_TYPES=Map.ofEntries(
        Map.entry("A1","partial_risk_transfer"),Map.entry("A2","full_risk_transfer"),Map.entry("A3","payroll_only"),
        Map.entry("A4","social_insurance_only"),Map.entry("A5","payroll_and_social"),Map.entry("B1","position_outsourcing"),
        Map.entry("B2","labor_dispatch_recruitment"),Map.entry("B3","business_outsourcing"),Map.entry("C1","partial_risk_transfer"),
        Map.entry("C2","full_risk_transfer"),Map.entry("C3","position_outsourcing"),Map.entry("C4","labor_dispatch_recruitment"),
        Map.entry("C5","business_outsourcing"),Map.entry("D1","pure_recruitment_agency"),Map.entry("D2","flexible_employment"));

    /** Only called on authorized, effective contracts. A later round must not populate an earlier contract. */
    public void prefillHandovers(List<Map<String,Object>> contracts){
        long actor=AuthContext.userId();
        if(contracts.isEmpty()||!system.hasModuleAccess(actor,BUSINESS)||!system.hasModuleAccess(actor,340352))return;
        var visible=scopes.filterRows(actor,store.all(),List.of("deptId"),List.of("ownerUserId","ownerUserName","createBy"));
        var byId=new HashMap<Long,Map<String,Object>>();
        for(var sale:visible)byId.put(id(sale.get("id")),sale);
        var labels=profile.labels();
        for(var contract:contracts){
            var sale=byId.get(id(contract.get("opportunityId")));
            if(sale==null||id(sale.get("customerId"))!=id(contract.get("customerId")))continue;
            if(!scopes.canAccess(actor,contract.get("salesDeptId"),contract.get("ownerUserId")))continue;
            @SuppressWarnings("unchecked") var draft=(Map<String,Object>)contract.get("defaults");
            draft.put("industry",OpportunityProfile.joined(labels,"crm_customer_industry",contract.get("industry")));
            draft.put("socialInsurance",OpportunityProfile.str(sale.get("socialInsurance")));
            draft.put("risks",OpportunityProfile.str(sale.get("businessRisk")));
            draft.put("requirements",OpportunityProfile.str(sale.get("requirement")));
            draft.put("invoiceNote",OpportunityProfile.joined(labels,"OpportunityInvoiceTypes",sale.get("invoiceTypes")));
            var types=OpportunityProfile.list(sale.get("opportunityTypes")).stream().map(SERVICE_TYPES::get).filter(Objects::nonNull).distinct().toList();
            draft.put("suggestedTypes",types);
            if(types.size()==1&&blank(draft.get("serviceType"))){
                String type=types.get(0);
                var names=jdbc.queryForList("SELECT dict_label FROM sys_dict_data WHERE dict_type='crm_contract_service_type' AND dict_value=? AND status='0'",String.class,type);
                if(!names.isEmpty()){
                    draft.put("serviceType",type);
                    draft.put("serviceTypeLabel",names.get(0));
                }
            }
            var positions=new ArrayList<Map<String,Object>>();
            for(var item:OpportunityProfile.list(sale.get("positions")))if(item instanceof Map<?,?> row){
                var price=OpportunityProfile.str(row.get("price"));
                String note=price.isBlank()?"":"销售报价（待核对）"+price+("percent".equals(row.get("unit"))?"%":OpportunityProfile.UNITS.get(row.get("unit")));
                positions.add(Map.of("name",blank(row.get("name"))?"服务人员":row.get("name"),"count",id(row.get("count")),"remark",note));
            }
            draft.put("positions",positions);
            var contacts=jdbc.queryForList("SELECT name,position,phone,wechat FROM oa_merchant_contact WHERE merchant_id=? ORDER BY primary_contact DESC,id",contract.get("customerId"));
            draft.put("salesContact",contacts.stream().limit(5).map(c->String.join(" ",OpportunityProfile.str(c.get("name")),OpportunityProfile.str(c.get("position")),OpportunityProfile.str(c.get("phone")),OpportunityProfile.str(c.get("wechat")))).collect(java.util.stream.Collectors.joining("、")));
            draft.put("customerFiles",OpportunityProfile.list(sale.get("customerFiles")));
        }
    }

    private Map<Long,String> pending() {
        var result = new HashMap<Long,String>();
        for (var request : jdbc.queryForList("""
                SELECT action_code,payload_json FROM oa_workflow_request WHERE tenant_id=? AND module_id=?
                AND status='running' AND action_code IN ('add','edit')
                """,system.requireCurrentUser().tenantId(),BUSINESS)) {
            var data=store.parse(request.get("payload_json"));
            result.put(id(data.get("customerId")), "add".equals(request.get("action_code")) ? "新增商机审批中" : "修改商机审批中");
        }
        return result;
    }

    /** 客户权限已经过滤。商机与合同行仍需校验其各自的查看范围。 */
    void enrich(List<Map<String,Object>> rows) {
        if (rows.isEmpty()) return;
        long actor=AuthContext.userId();
        var labels=profile.labels();
        boolean canRead=system.hasModuleAccess(actor,BUSINESS);
        boolean canReadContracts=system.hasModuleAccess(actor,341201L);
        var latest=current(canRead ? store.all() : List.of());
        var visible=current(scopes.filterRows(actor,new ArrayList<>(latest.values()),
                List.of("deptId","dept_id"),List.of("ownerUserId","ownerUserName","createBy")));
        var waiting=canRead ? pending() : Map.<Long,String>of();
        var byCustomer = new HashMap<Long,Map<String,Object>>();
        for (var row:rows) if (!"1".equals(row.get("publicPool"))) byCustomer.put(id(row.get("id")),row);

        if (canReadContracts && !byCustomer.isEmpty()) {
            var contracts=JdbcMaps.camelCase(jdbc.queryForList("""
                    SELECT c.id,c.customer_id,c.opportunity_id,c.status,c.effective_version,c.name,v.signed_date,
                        (SELECT COUNT(*) FROM oa_project_handover h WHERE h.tenant_id=c.tenant_id
                           AND h.contract_id=c.id AND h.deleted=0) AS handover_count
                    FROM oa_crm_contract c LEFT JOIN oa_crm_contract_version v ON v.contract_id=c.id AND v.version_no=c.effective_version WHERE c.tenant_id=? AND c.deleted=0 AND c.status NOT IN ('void','cancelled')
                    ORDER BY CASE WHEN c.effective_version>0 THEN 0 ELSE 1 END,v.signed_date DESC,c.create_time DESC,c.id DESC
                    """,system.requireCurrentUser().tenantId()));
            for (var contract:contracts) {
                long customerId=id(contract.get("customerId"));
                var customer=byCustomer.get(customerId);
                if (customer==null || customer.containsKey("pipelineContract")) continue;
                var sale=visible.get(customerId);
                long linked=id(contract.get("opportunityId"));
                if (sale!=null && linked!=id(sale.get("id"))
                        && (linked>0 || Boolean.TRUE.equals(sale.get("reactivated")))) continue;
                customer.put("pipelineContract",contract);
                customer.put("signedDate",contract.get("signedDate"));
            }
        }
        for (var row:rows) {
            long customerId=id(row.get("id"));
            var sale=visible.get(customerId);
            boolean pool="1".equals(row.get("publicPool"));
            String phase="待跟进";
            if (!pool && canRead) {
                if (waiting.containsKey(customerId)) row.put("salesPending",waiting.get(customerId));
                if (sale!=null) {
                    row.put("opportunityId",sale.get("id"));
                    row.put("opportunityCode",sale.get("code"));
                    for (var key:FIELDS) row.put(key,sale.get(key));
                    for (var key:OpportunityProfile.FIELDS) row.put(key,sale.get(key));
                    if(row.containsKey("followups")) row.put("quoteHistory",sale.get("quoteHistory"));
                    if (row.get("expectedAmount")==null) row.put("expectedAmount",sale.get("amount"));
                    phase=stage(sale);
                    row.put("opportunityStage",phase);
                    if ("初步接洽".equals(phase) && Boolean.TRUE.equals(sale.get("unifiedCustomer"))
                            && !Boolean.TRUE.equals(sale.get("reactivated")) && blank(row.get("lastFollowupTime"))) phase="待跟进";
                } else if (latest.containsKey(customerId)) {
                    row.put("salesRestricted",true);
                } else if (!blank(row.get("lastFollowupTime"))) phase="待完善";
            }
            if (row.get("pipelineContract") instanceof Map<?,?> contract && !"输单".equals(phase)) {
                if (id(contract.get("effectiveVersion"))>0) phase="已签约";
                else if (!"赢单".equals(phase)) phase="合同跟进";
            } else if (sale==null && Boolean.TRUE.equals(row.get("contractManaged"))) phase="已签约";
            if(row.get("followups") instanceof List<?> records&&!records.isEmpty()&&records.get(0) instanceof Map<?,?> last){
                row.put("lastFollowupResult",last.get("content"));
                row.put("nextFollowupPlan",last.get("nextPlan"));
                row.put("nextFollowupTime",last.get("nextFollowupTime"));
            }
            if(sale!=null && Boolean.TRUE.equals(sale.get("reactivated")) &&
                    OpportunityProfile.str(row.get("lastFollowupTime")).compareTo(OpportunityProfile.str(sale.get("createTime")).replace('T',' '))<0) {
                for(String key:List.of("lastFollowupResult","lastFollowupTime","nextFollowupTime","nextFollowupPlan"))row.remove(key);
            }
            OpportunityProfile.describe(row,labels);
            if(canReadContracts&&!pool) {
                String status="未签约";
                if(row.get("pipelineContract") instanceof Map<?,?> c)
                    status=id(c.get("effectiveVersion"))>0 ? switch(String.valueOf(c.get("status"))){
                        case "terminated" -> "已终止"; case "completed" -> "已完成"; default -> "已签约";
                    } : switch(String.valueOf(c.get("status"))){
                        case "pending" -> "审批中"; case "approved" -> "待签署"; default -> "未签约";
                    };
                row.put("signStatus",status);
            }
            row.put("pipelineStage",pool?"待领取":phase);
            row.put("pipelineGroup",switch(phase) {
                case "待跟进" -> "new";
                case "赢单","已签约" -> "won";
                case "输单" -> "lost";
                default -> "active";
            });
            Object next=row.get("nextFollowupTime");
            boolean overdue=next instanceof java.sql.Timestamp stamp ? stamp.toLocalDateTime().isBefore(LocalDateTime.now())
                    : next instanceof LocalDateTime time && time.isBefore(LocalDateTime.now());
            if(next instanceof String date&&!date.isBlank()){
                try{overdue=LocalDateTime.parse(date.replace(' ','T')).isBefore(LocalDateTime.now());}
                catch(java.time.DateTimeException ignored){}
            }
            if(!pool)row.put("followupOverdue",overdue&&!Set.of("赢单","输单","已签约").contains(phase));
            if(next!=null)row.put("nextFollowupTime",next.toString().replace("T"," ").replaceFirst("[.]0$",""));
        }
    }

    @SuppressWarnings("unchecked")
    void guideContracts(List<Map<String,Object>> rows) {
        // 列表按页加载，导出按批加载。服务费仅来自有权限查看的项目。
        var contracts=new ArrayList<Map<String,Object>>();
        for (var row:rows) {
            if (row.get("pipelineContract") instanceof Map<?,?> contract)
                contracts.add((Map<String,Object>)contract);
        }
        if (contracts.isEmpty())return;
        guidance.getObject().enrich(contracts);
        var allowed=new LinkedHashMap<Long,Map<String,Object>>();
        for(var row:rows)if(row.get("pipelineContract") instanceof Map<?,?> c && Boolean.TRUE.equals(c.get("canViewProjects"))
                && id(c.get("effectiveVersion"))>0 && id(c.get("projectCount"))>0)allowed.put(id(c.get("id")),row);
        if(allowed.isEmpty())return;
        var labels=profile.labels();
        var fees=new HashMap<Long,List<String>>();
        for(var item:guidance.getObject().visibleProjects(allowed.keySet())){
            if(blank(item.get("serviceSettingsJson")))continue;
            var data=store.parse(item.get("serviceSettingsJson"));
            String fee=OpportunityProfile.joined(labels,"ServiceFeeRules",data.get("serviceFeeRule"));
            if(fee.isBlank())continue;
            if(data.get("serviceConfig") instanceof Map<?,?> config){
                if(!blank(config.get("managementFeeUnit")))fee+=" "+Objects.toString(config.get("signedUnitPrice"),"单价待确认 ")+OpportunityProfile.UNITS.getOrDefault(String.valueOf(config.get("managementFeeUnit")),"");
                if(ContractServiceFeeRule.percentage(String.valueOf(data.get("serviceFeeRule"))))fee+=" "+Objects.toString(config.get("serviceFeePercent"),"待确认")+"%";
            }
            fees.computeIfAbsent(id(item.get("contractId")),k->new ArrayList<>()).add(item.get("name")+" · "+fee);
        }
        fees.forEach((key,items)->allowed.get(key).put("signedServiceFee",String.join("；",items)));
    }

    static List<Map<String,Object>> filter(List<Map<String,Object>> rows,Map<String,String> query,Map<String,Object> totals) {
        String stage=query.getOrDefault("pipelineStage","");
        String selected=query.getOrDefault("pipelineGroup","");
        var filtered=new ArrayList<Map<String,Object>>();
        for (String key:List.of("all","new","active","won","lost","overdue","priority","month","signed")) totals.put(key,0L);
        BigDecimal profit=BigDecimal.ZERO;
        String month=java.time.YearMonth.now().toString();
        for(var row:rows){
            String date=OpportunityProfile.str(row.get("expectedCloseDate"));
            if(!stage.isBlank()&&!stage.equals(row.get("pipelineStage")))continue;
            if(!query.getOrDefault("opportunityType","").isBlank()&&!OpportunityProfile.list(row.get("opportunityTypes")).contains(query.get("opportunityType")))continue;
            if(!query.getOrDefault("frequency","").isBlank()&&!query.get("frequency").equals(row.get("frequency")))continue;
            if(!query.getOrDefault("signStatus","").isBlank()&&!query.get("signStatus").equals(row.get("signStatus")))continue;
            if(!query.getOrDefault("hasRisk","").isBlank()&&!query.get("hasRisk").equals(blank(row.get("businessRisk"))?"0":"1"))continue;
            if(!query.getOrDefault("closeFrom","").isBlank()&&date.compareTo(query.get("closeFrom"))<0)continue;
            if(!query.getOrDefault("closeTo","").isBlank()&&(date.isBlank()||date.compareTo(query.get("closeTo"))>0))continue;
            String group=String.valueOf(row.get("pipelineGroup"));
            var matches=new HashSet<>(List.of("all",group));
            if(Boolean.TRUE.equals(row.get("followupOverdue")))matches.add("overdue");
            if("priority".equals(row.get("frequency")))matches.add("priority");
            if("已签约".equals(row.get("pipelineStage")))matches.add("signed");
            else if(!group.equals("lost")&&date.startsWith(month))matches.add("month");
            for(String key:matches)totals.put(key,id(totals.get(key))+1);
            if(!selected.isBlank()&&!matches.contains(selected))continue;
            filtered.add(row);
            if(!blank(row.get("monthlyProfit")))profit=profit.add(new BigDecimal(row.get("monthlyProfit").toString()));
        }
        totals.put("monthlyProfit",profit);
        return filtered;
    }

    private static boolean blank(Object value) { return value==null || value.toString().isBlank(); }

    Map<String,Object> importFields(Map<?,?> row) {
        var result=fields(row,true);
        result.putAll(profile.normalize(row,Map.of(),true));
        return result;
    }

    static Map<String,Object> fields(Map<?,?> input, boolean importing) {
        var result=new LinkedHashMap<String,Object>();
        for (var key:FIELDS) {
            if (!input.containsKey(key) || importing && blank(input.get(key))) continue;
            var value=Objects.toString(input.get(key),"").trim();
            if (key.equals("expectedAmount") && !value.isBlank()) {
                try {
                    var amount=new BigDecimal(value.replace(",","")).setScale(2,java.math.RoundingMode.UNNECESSARY);
                    if (amount.signum()<0 || amount.precision()>18) throw new NumberFormatException();
                    result.put(key,amount);
                } catch (NumberFormatException | ArithmeticException e) { throw new ApiException(400,"预计金额应为非负金额，最多两位小数"); }
            } else {
                if (key.equals("expectedCloseDate") && !value.isEmpty()) {
                    try { LocalDate.parse(value); }
                    catch (java.time.DateTimeException e) { throw new ApiException(400,"预计成交日期请填写 YYYY-MM-DD"); }
                }
                if (key.equals("cooperationIntent") && !Set.of("","高","中","低").contains(value))
                    throw new ApiException(400,"合作意向请填写高、中或低");
                result.put(key,value);
            }
        }
        return result;
    }

    // 只从客户主档取关联信息，不信任表单提交的商机身份、归属、阶段和历史。
    String submit(long customerId, Map<?,?> input, boolean importing, boolean reactivate) {
        var customer=store.customer(customerId);
        if (!"0".equals(customer.get("status")) || "1".equals(customer.get("publicPool")))
            throw new ApiException(409,"请先领取有效客户再维护商机");
        if (pending().containsKey(customerId)) throw new ApiException(409,"商机正在审批，请勿重复提交");
        var existing=current(store.all()).get(customerId);
        if (reactivate && existing==null && jdbc.queryForObject("SELECT COUNT(*) FROM oa_crm_contract WHERE customer_id=? AND deleted=0 AND effective_version>0", Long.class, customerId)==0)
            throw new ApiException(409,"仅已结束商机或已有生效合同的客户可重新激活");
        if (reactivate && existing!=null && !ended(existing)) throw new ApiException(409,"已有进行中的商机，请刷新后继续推进");
        if (!importing && id(input.get("id"))!=(existing==null?0:id(existing.get("id"))))
            throw new ApiException(409,"当前商机已变化，请刷新客户后重试");
        if (existing!=null && !scopes.canAccess(AuthContext.userId(),existing.get("deptId"),existing.get("ownerUserId"),
                existing.get("ownerUserName"),existing.get("createBy"))) throw new ApiException(403,"无权操作当前商机");
        var payload=fields(input,importing);
        payload.putAll(profile.normalize(input,existing==null||reactivate?Map.of():existing,importing));
        if (existing!=null && importing && payload.isEmpty()) return "";
        payload.put("unifiedCustomer",true);
        align(payload,customer);
        if (reactivate) {
            payload.put("reactivated",true);
            payload.put("previousOpportunityId",existing==null?0:existing.get("id"));
        } else if (existing!=null) payload.put("id",existing.get("id"));
        var response=workflows.getObject().execute(Map.of("moduleId",BUSINESS,
                "actionCode",payload.containsKey("id")?"edit":"add","payload",payload));
        return String.valueOf(response.get("status"));
    }

    void syncOwner(long customerId) {
        var customer=store.customer(customerId);
        var sale=current(store.all()).get(customerId);
        if (sale==null) return;
        if (Objects.equals(sale.get("ownerUserName"),customer.get("ownerUserName"))
                && id(sale.get("ownerUserId"))==id(customer.get("ownerUserId"))
                && Objects.equals(sale.get("customerName"),customer.get("name"))
                && Objects.equals(sale.get("publicPool"),customer.get("publicPool"))) return;
        var row=store.locked(id(sale.get("id")));
        align(row,customer);
        store.save(row);
        if ("1".equals(customer.get("publicPool")) || !"0".equals(customer.get("status"))) reminders.cancel(id(row.get("id")));
        else reminders.synchronize(row);
    }
}
