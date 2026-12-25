package com.seal.oa.oa;
import com.seal.oa.workflow.WorkflowApprovalContext;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.seal.oa.auth.AuthContext;
import com.seal.oa.common.ApiException;
import com.seal.oa.common.JdbcGeneratedKeys;
import com.seal.oa.common.JdbcMaps;
import com.seal.oa.system.SystemService;
import com.seal.oa.workflow.WorkflowActionContext;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.support.GeneratedKeyHolder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.sql.Date;
import java.sql.PreparedStatement;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.temporal.ChronoUnit;
import java.util.*;

/** Signed contract terms are the source of contract receivables. Only confirmed records affect balances. */
@Service
public class CustomerFinanceService {
    @org.springframework.beans.factory.annotation.Autowired private com.seal.oa.delivery.ProjectBusinessEligibility businessProjects;
    @org.springframework.beans.factory.annotation.Autowired @org.springframework.context.annotation.Lazy
    private com.seal.oa.system.BusinessRecordDeletionService recordDeletion;
    public static final long MODULE = 341400L;
    private static final ZoneId ZONE = ZoneId.of("Asia/Shanghai");
    private static final Set<String> TYPES = Set.of("invoice", "receipt", "refund", "cost", "writeoff", "reversal");
    private static final Set<String> RESERVED = Set.of("approving", "approved", "confirmed");
    private static final String STATEMENT_BLOCKED="账单已有关联财务申请、实际回款、核对或催收记录，请先处理关联记录后再修改或作废";
    private final JdbcTemplate jdbc;
    private final ObjectMapper mapper;
    private final CustomerAccessService access;
    private final SystemService system;
    private final CrmContractService contracts;
    private final DocumentLifecycleService lifecycle;
    private final com.seal.oa.hr.ProjectPayrollCostService projectPayroll;
    private final com.seal.oa.delivery.ProjectServiceConfiguration projectConfiguration;

    public CustomerFinanceService(JdbcTemplate jdbc, ObjectMapper mapper, CustomerAccessService access,
                                  SystemService system, CrmContractService contracts,DocumentLifecycleService lifecycle,com.seal.oa.hr.ProjectPayrollCostService projectPayroll,com.seal.oa.delivery.ProjectServiceConfiguration projectConfiguration) {
        this.jdbc = jdbc; this.mapper = mapper; this.access = access; this.system = system; this.contracts = contracts;
        this.lifecycle=lifecycle;
        this.projectPayroll=projectPayroll;
        this.projectConfiguration=projectConfiguration;
    }

    public void syncAfterDocumentVoid(long contractId){contracts.syncCustomer(id(one("SELECT customer_id FROM oa_crm_contract WHERE id=?",contractId).get("customerId")));}
    public void syncAfterRecordVoid(long document){sync(record(document,false));}

    public Map<String, Object> options() {
        List<Map<String, Object>> customers = JdbcMaps.camelCase(jdbc.queryForList(
                "SELECT id,tenant_id,name,owner_user_id FROM oa_merchant WHERE status='0' AND public_pool='0' AND owner_user_id IS NOT NULL"))
                .stream().filter(this::visible).toList();
        Set<Long> ids = new HashSet<>(); customers.forEach(c -> ids.add(id(c.get("id"))));
        List<Map<String, Object>> jobs = JdbcMaps.camelCase(jdbc.queryForList(
                "SELECT id,CASE WHEN status='deleted' THEN CONCAT(title,'（职位已删除）') ELSE title END AS title,customer_id,contract_id FROM oa_recruit_job"))
                .stream().filter(j -> ids.contains(id(j.get("customerId")))).toList();
        List<Map<String, Object>> linkedContracts = JdbcMaps.camelCase(jdbc.queryForList(
                "SELECT c.id,c.name,c.code,c.customer_id,m.name AS customer_name,c.billing_mode,c.service_type,c.effective_version,v.snapshot_json FROM oa_crm_contract c JOIN oa_merchant m ON m.id=c.customer_id JOIN oa_crm_contract_version v ON v.contract_id=c.id AND v.version_no=c.effective_version WHERE c.effective_version>0 AND c.status='active' AND c.deleted=0"))
                .stream().filter(c -> ids.contains(id(c.get("customerId")))).peek(c -> {
                    Map<String,Object> snapshot = contracts.serviceSnapshot(id(c.get("id")),id(c.get("effectiveVersion")),readSnapshot(c.remove("snapshotJson")));
                    c.put("serviceType", text(c.get("serviceType")));
                    c.put("billingMode", text(snapshot.get("billingMode")));
                    c.put("settlementTemplate",snapshot.get("settlementTemplate"));
                    c.put("serviceFeeRule",snapshot.get("serviceFeeRule"));
                    c.put("serviceConfig",ContractServiceFeeRule.settlementConfig(snapshot.get("serviceFeeRule"),castMap(snapshot.get("serviceConfig"))));
                }).toList();
        List<Map<String,Object>> monthlyContracts = linkedContracts.stream().filter(c ->
                "monthly".equals(text(c.get("billingMode")))).toList();
        var eligibleProjectIds=businessProjects.ids(system.requireCurrentUser().tenantId());
        List<Map<String,Object>> projects=JdbcMaps.camelCase(jdbc.queryForList("""
                SELECT p.id,p.tenant_id,p.contract_id,p.customer_id,p.name,p.status,c.name AS contract_name,c.code AS contract_code,m.name AS customer_name,m.owner_user_id
                FROM oa_delivery_project p JOIN oa_crm_contract c ON c.id=p.contract_id AND c.tenant_id=p.tenant_id
                JOIN oa_merchant m ON m.id=p.customer_id
                WHERE p.tenant_id=? AND p.status<>'cancelled' AND c.effective_version>0 AND c.status='active' AND c.deleted=0
                ORDER BY p.create_time DESC,p.id DESC
                """,system.requireCurrentUser().tenantId())).stream().filter(this::visible).filter(p->eligibleProjectIds.contains(id(p.get("id")))).peek(p -> {
                    var live=projectConfiguration.snapshot(id(p.get("id")),Map.of());
                    p.putAll(live);
                }).toList();
        List<Map<String,Object>> templates=JdbcMaps.camelCase(jdbc.queryForList("SELECT dict_value AS code,dict_label AS name FROM sys_dict_data WHERE dict_type='crm_monthly_settlement_template' AND status='0' ORDER BY dict_sort,dict_code"));
        List<Map<String,Object>> feeUnits=JdbcMaps.camelCase(jdbc.queryForList("SELECT dict_value,dict_label FROM sys_dict_data WHERE dict_type='FeeJldw' AND status='0' ORDER BY dict_sort,dict_code"));
        List<Map<String,Object>> feeRules=JdbcMaps.camelCase(jdbc.queryForList("SELECT dict_value,dict_label FROM sys_dict_data WHERE dict_type='ServiceFeeRules' AND status='0' ORDER BY dict_sort,dict_code"));
        List<Map<String, Object>> owners = JdbcMaps.camelCase(jdbc.queryForList(
                "SELECT user_id AS id,nick_name AS name FROM sys_user u WHERE status='0' AND del_flag='0' AND " + com.seal.oa.system.MemberIdentity.internalCondition("u") + " ORDER BY nick_name"));
        return Map.of("customers", customers, "jobs", jobs, "contracts", monthlyContracts, "invoiceContracts", linkedContracts, "projects",projects,"settlementTemplates",templates,"feeUnits",feeUnits,"serviceFeeRules",feeRules,"owners", owners, "sources", ledgerRows(Map.of()).stream()
                .filter(r -> "confirmed".equals(r.get("status"))).toList());
    }

    public Map<String, Object> ledger(Map<String, String> query) { return page(ledgerRows(query), query); }

    private List<Map<String, Object>> ledgerRows(Map<String, String> query) {
        List<Map<String, Object>> result = new ArrayList<>();
        List<Map<String, Object>> records = rawRecords();
        Map<String, String> serviceTypeLabels = new LinkedHashMap<>();
        JdbcMaps.camelCase(jdbc.queryForList("SELECT dict_value,dict_label FROM sys_dict_data WHERE dict_type=?",
                ContractServiceType.DICT_TYPE)).forEach(row -> serviceTypeLabels.put(text(row.get("dictValue")), text(row.get("dictLabel"))));
        List<Map<String, Object>> terms = JdbcMaps.camelCase(jdbc.queryForList("""
                SELECT c.id,c.tenant_id,c.customer_id,c.code,c.name,c.status,c.effective_version,c.deleted,c.service_type,c.create_time,v.snapshot_json,
                       m.name AS customer_name,m.owner_user_id,m.owner_user_name,m.create_time AS customer_create_time
                FROM oa_crm_contract c JOIN oa_merchant m ON m.id=c.customer_id
                JOIN oa_crm_contract_version v ON v.contract_id=c.id AND v.version_no=c.effective_version
                WHERE c.effective_version>0 ORDER BY c.id DESC
                """));
        for (Map<String, Object> c : terms) {
            if (!visible(c)) continue;
            if ("monthly".equals(text(readSnapshot(c.get("snapshotJson")).get("billingMode")))) continue;
            for (Map<String, Object> term : readTerms(c.get("snapshotJson"))) {
                Map<String, Object> row = new LinkedHashMap<>();
                row.put("sourceKey", "contract:" + c.get("id") + ":" + term.get("key"));
                row.put("contractId", c.get("id")); row.put("termKey", term.get("key"));
                row.put("createTime",c.get("createTime"));row.put("sourceId",c.get("id"));row.put("customerCreateTime",c.get("customerCreateTime"));
                Map<String, Object> snapshot = readSnapshot(c.get("snapshotJson"));
                row.put("serviceType",c.get("serviceType"));decorateContractSource(row, snapshot, serviceTypeLabels);
                row.put("contractCode", c.get("code")); row.put("contractName", c.get("name"));
                row.put("contractStatus", c.get("status")); row.put("effectiveVersion", c.get("effectiveVersion"));
                row.put("contractDeleted", c.get("deleted"));
                row.put("customerId", c.get("customerId")); row.put("customerName", c.get("customerName"));
                row.put("ownerUserName", c.get("ownerUserName")); row.put("ownerUserId", c.get("ownerUserId"));
                row.put("title", term.get("title")); row.put("amount", term.get("amount")); row.put("dueDate", term.get("dueDate"));
                row.put("sourceEvent", "签署生效合同 V" + c.get("effectiveVersion")); row.put("status", "confirmed");
                row.put("manual", false);
                BigDecimal cash = sum("SELECT COALESCE(SUM(amount),0) FROM oa_crm_contract_receipt WHERE contract_id=? AND term_key=?",
                        c.get("id"), term.get("key"));
                decorateBalance(row, records, cash); result.add(row);
            }
        }
        for (Map<String,Object> c : JdbcMaps.camelCase(jdbc.queryForList("""
                SELECT c.id,c.tenant_id,c.customer_id,c.code,c.name,c.status,c.effective_version,c.deleted,c.service_type,v.snapshot_json,s.project_id,s.term_key,s.settlement_template,s.settlement_details_json,s.service_fee_amount,s.direct_cost_amount,s.gross_margin,s.invoice_type,s.tax_method,
                       m.name AS customer_name,m.owner_user_id,m.owner_user_name,s.service_month,s.amount,s.commissionable_amount,s.due_date,p.name AS project_name,
                       s.statement_attachment,s.statement_summary,s.reconciled_amount,s.reconciled_at,s.reconciled_by,s.reconciliation_note,s.create_time,s.id AS statement_id,m.create_time AS customer_create_time
                FROM oa_crm_contract_monthly_settlement s
                JOIN oa_crm_contract c ON c.id=s.contract_id
                JOIN oa_crm_contract_version v ON v.contract_id=c.id AND v.version_no=c.effective_version
                JOIN oa_merchant m ON m.id=c.customer_id
                LEFT JOIN oa_delivery_project p ON p.id=s.project_id
                WHERE c.effective_version>0 AND s.status='active' ORDER BY s.service_month DESC,c.id DESC
                """))) {
            if (!visible(c) || !"monthly".equals(text(readSnapshot(c.get("snapshotJson")).get("billingMode")))) continue;
            String month = text(c.get("serviceMonth")); String key = "month-" + month.replace("-", "");
            Map<String,Object> row = new LinkedHashMap<>();
            row.put("statementId",c.get("statementId"));row.put("createTime",c.get("createTime"));row.put("sourceId",c.get("statementId"));row.put("customerCreateTime",c.get("customerCreateTime"));
                key=text(c.get("termKey")).isBlank()?key:text(c.get("termKey"));
                row.put("sourceKey", "contract:" + c.get("id") + ":" + key); row.put("contractId", c.get("id")); row.put("termKey", key);row.put("projectId",c.get("projectId"));row.put("projectName",c.get("projectName"));
            Map<String, Object> snapshot = readSnapshot(c.get("snapshotJson"));
            row.put("serviceType",c.get("serviceType"));decorateContractSource(row, snapshot, serviceTypeLabels);
            row.put("contractCode", c.get("code")); row.put("contractName", c.get("name")); row.put("contractStatus", c.get("status"));
            row.put("effectiveVersion", c.get("effectiveVersion")); row.put("contractDeleted", c.get("deleted"));
            row.put("customerId", c.get("customerId")); row.put("customerName", c.get("customerName"));
            row.put("ownerUserName", c.get("ownerUserName")); row.put("ownerUserId", c.get("ownerUserId"));
            row.put("title", month + " 月度服务费"); row.put("serviceMonth", month); row.put("amount", c.get("amount")); row.put("dueDate", c.get("dueDate"));
            row.put("commissionableAmount", c.get("commissionableAmount"));
            row.put("statementAttachment", c.get("statementAttachment")); row.put("statementSummary", c.get("statementSummary"));
            row.put("reconciledAmount", c.get("reconciledAmount")); row.put("reconciledAt", c.get("reconciledAt"));
            row.put("reconciledBy", c.get("reconciledBy")); row.put("reconciliationNote", c.get("reconciliationNote"));
            row.put("monthlyReconciled", c.get("reconciledAt") != null);
            row.put("sourceEvent", "月结合同实际结算"); row.put("status", "confirmed"); row.put("manual", false); row.put("monthlySettlement", true);
            BigDecimal cash = sum("SELECT COALESCE(SUM(amount),0) FROM oa_crm_contract_receipt WHERE contract_id=? AND term_key=?", c.get("id"), key);
            decorateBalance(row, records, cash);
            var accounting=statementDetails(c.get("settlementDetailsJson"));
            if(StatementAccounting.automatic(accounting)) {
                row.put("serviceFeeAmount",c.get("serviceFeeAmount"));row.put("directCostAmount",c.get("directCostAmount"));row.put("grossMargin",c.get("grossMargin"));
                StatementAccounting.decorate(row,accounting);
            }
            result.add(row);
        }
        for (Map<String, Object> r : JdbcMaps.camelCase(jdbc.queryForList("""
                SELECT r.*,m.tenant_id,m.name AS customer_name,m.owner_user_id,m.owner_user_name,m.create_time AS customer_create_time
                FROM oa_finance_receivable r JOIN oa_merchant m ON m.id=r.customer_id ORDER BY r.create_time DESC,r.id DESC
                """))) {
            if (!visible(r)) continue;
            r.put("manual", true); r.put("receivableId", r.get("id")); r.put("sourceKey", "manual:" + r.get("id"));r.put("sourceId",r.get("id"));
            r.put("billingModeLabel", "手工应收");
            BigDecimal cash = BigDecimal.ZERO;
            for (Map<String, Object> doc : records) if (sameSource(r, doc) && "confirmed".equals(doc.get("status"))) {
                String type = text(doc.get("recordType"));
                if ("receipt".equals(type)) cash = cash.add(money(doc.get("amount")));
                if (Set.of("refund", "reversal").contains(type)) cash = cash.subtract(money(doc.get("amount")));
            }
            decorateBalance(r, records, cash); result.add(r);
        }
        result.removeIf(r -> !matches(r, query, "dueDate") || (!blank(query.get("paymentStatus"))
                && !query.get("paymentStatus").equals(r.get("paymentStatus")))
                || (!blank(query.get("overdue")) && !"overdue".equals(r.get("paymentStatus"))));
        result.sort(com.seal.oa.common.ListOrder.newestFirst("createTime")
                .thenComparing(Comparator.comparingLong((Map<String,Object> r) -> id(r.get("sourceId"))).reversed())
                .thenComparing(r -> text(r.get("sourceKey")), Comparator.reverseOrder()));
        return result;
    }

    private void decorateContractSource(Map<String, Object> row, Map<String, Object> snapshot,
                                        Map<String, String> serviceTypeLabels) {
        String serviceType = text(row.getOrDefault("serviceType",snapshot.get("serviceType")));
        String billingMode = text(snapshot.get("billingMode"));
        row.put("serviceType", serviceType);
        row.put("serviceTypeLabel", serviceTypeLabels.getOrDefault(serviceType, serviceType));
        row.put("billingMode", billingMode);
        row.put("billingModeLabel", "monthly".equals(billingMode) ? "按月结算" : "固定金额");
        row.put("requiresInvoiceBeforeReceipt","project".equals(castMap(snapshot.get("serviceConfig")).get("configurationScope")));
    }

    @Transactional
    public Map<String,Object> saveMonthlySettlement(Map<String,Object> body) {
        return saveMonthlyStatement(0,body);
    }

    @Transactional
    public Map<String,Object> saveMonthlyStatement(long statementId,Map<String,Object> body) {
        body=new LinkedHashMap<>(body);
        Map<String,Object> initial=statementId>0?monthlyStatementRow(statementId):Map.of();
        boolean manualEntry=Boolean.TRUE.equals(body.get("manualEntry"))||Boolean.TRUE.equals(statementDetails(initial.get("settlementDetailsJson")).get("manualEntry"));
        if(manualEntry){
            if(statementId>0&&!Boolean.TRUE.equals(statementDetails(initial.get("settlementDetailsJson")).get("manualEntry")))throw new ApiException(409,"历史账单保留原核算口径，请作废后重新登记手工账单");
            if(id(body.get("sourceFormId"))>0)throw new ApiException(400,"手工账单不再关联服务表单或交接表");
            body.remove("sourceFormId");body.put("manualEntry",true);
        }
        if(statementId>0){
            if(body.containsKey("sourceFormId")&&id(body.get("sourceFormId"))!=id(initial.get("sourceFormId")))throw new ApiException(400,"账单来源不能修改");
            if(id(initial.get("sourceFormId"))>0)body.put("sourceFormId",initial.get("sourceFormId"));
        }
        Map<String,Object> sourceForm=Map.of();
        String sourceSnapshot=text(initial.get("sourceSnapshotJson"));
        if(id(body.get("sourceFormId"))>0) {
            sourceForm=one("SELECT f.*,p.contract_id,p.customer_id,p.tenant_id FROM oa_project_service_form f JOIN oa_delivery_project p ON p.id=f.project_id WHERE f.id=? FOR UPDATE",body.get("sourceFormId"));
            if(id(sourceForm.get("tenantId"))!=system.requireCurrentUser().tenantId()) throw new ApiException(403,"无权访问该服务表单");
            if(!Set.of("active","completed").contains(text(sourceForm.get("status"))) || id(sourceForm.get("statementId"))>0&&id(sourceForm.get("statementId"))!=statementId) throw new ApiException(409,"服务表单未生效或已经生成客户账单");
            for(String field:List.of("contractId","projectId","serviceMonth"))if(body.get(field)!=null&&!text(body.get(field)).equals(text(sourceForm.get(field))))throw new ApiException(400,"账单客户、项目和月份必须与来源服务表单一致");
            body.put("contractId",sourceForm.get("contractId"));body.put("projectId",sourceForm.get("projectId"));body.put("serviceMonth",sourceForm.get("serviceMonth"));
            body.put("settlementTemplate",sourceForm.get("settlementTemplate"));
            if(sourceSnapshot.isBlank())sourceSnapshot=text(sourceForm.get("detailsJson"));
            var baseline=readSnapshot(sourceSnapshot);
            var details=initial.isEmpty()?projectPayroll.seedReview(id(sourceForm.get("id")),baseline):statementDetails(initial.get("settlementDetailsJson"));
            var edits=castMap(body.get("settlementDetails"));
            if("2".equals(text(details.get("billQuoteVersion")))||details.containsKey("payrollRows"))details=StatementPayrollReview.merge(details,edits,initial.isEmpty());
            else for(String field:List.of("lines","additionalAmount","additionalCost","taxAmount"))if(edits.containsKey(field))details.put(field,edits.get(field));
            var lines=EmployeeCostCalculator.records(details.getOrDefault("lines",List.of()));
            for(var line:lines)if(text(line.get("lineId")).isBlank())line.put("lineId",UUID.randomUUID().toString());
            details.put("lines",lines);
            body.put("settlementDetails",details);
            projectPayroll.validateReview(id(sourceForm.get("id")),details);
        }
        Map<String,Object> old=statementId>0 ? monthlyStatementRow(statementId) : Map.of();
        long contractId = positiveId(body.get("contractId"));
        if(statementId>0 && contractId!=id(old.get("contractId"))) throw new ApiException(400,"账单所属合同不能修改");
        var contract = JdbcMaps.camelCase(jdbc.queryForList("""
                SELECT c.id,c.customer_id,c.status,c.start_date,c.end_date,c.effective_version,c.deleted,
                       m.owner_user_id,v.snapshot_json
                FROM oa_crm_contract c JOIN oa_merchant m ON m.id=c.customer_id
                LEFT JOIN oa_crm_contract_version v ON v.contract_id=c.id AND v.version_no=c.effective_version
                WHERE c.id=? FOR UPDATE
                """, contractId));
        if (contract.isEmpty()) throw new ApiException(404,"合同不存在");
        Map<String,Object> c=contract.get(0); checkCustomer(id(c.get("customerId")));
        if(!sourceForm.isEmpty()) {
            var signed=one("SELECT snapshot_json FROM oa_crm_contract_version WHERE contract_id=? AND version_no=?",contractId,sourceForm.get("contractVersion"));
            c.put("snapshotJson",signed.get("snapshotJson"));c.put("effectiveVersion",sourceForm.get("contractVersion"));
        } else if(statementId>0) {
            long version=id(statementDetails(initial.get("settlementDetailsJson")).get("contractVersion"));
            if(version>0){var signed=one("SELECT snapshot_json FROM oa_crm_contract_version WHERE contract_id=? AND version_no=?",contractId,version);c.put("snapshotJson",signed.get("snapshotJson"));c.put("effectiveVersion",version);}
        }
        if(statementId>0) {
            old=one("SELECT * FROM oa_crm_contract_monthly_settlement WHERE id=? FOR UPDATE",statementId);
            revision(old,body); expect(old,"draft","rejected"); requireStatementMutable(old);
        }
        if (id(c.get("deleted"))!=0 || id(c.get("effectiveVersion"))==0 || !"active".equals(text(c.get("status")))) throw new ApiException(409,"只能为已生效且履约中的合同登记月度结算");
        Map<String,Object> snapshot=contracts.serviceSnapshot(contractId,id(c.get("effectiveVersion")),readSnapshot(c.get("snapshotJson")));
        if(!sourceForm.isEmpty()){var baseline=readSnapshot(sourceSnapshot);for(String field:List.of("serviceConfig","serviceFeeRule","projectServiceVersion"))if(baseline.containsKey(field))snapshot.put(field,baseline.get(field));}
        if (!"monthly".equals(text(snapshot.get("billingMode")))) throw new ApiException(409,"只有按月结算合同可以登记月度账单");
        long projectId=body.containsKey("projectId")?id(body.get("projectId")):statementId>0?id(old.get("projectId")):0;
        if(body.containsKey("settlementDetails") && projectId<=0) throw new ApiException(400,"请为本次项目结算选择服务项目");
        if(projectId>0) {
            if(statementId==0)businessProjects.require(projectId,system.requireCurrentUser().tenantId());
            Map<String,Object> project=one("SELECT id,contract_id,customer_id,tenant_id FROM oa_delivery_project WHERE id=?",projectId);
            if(id(project.get("contractId"))!=contractId || id(project.get("customerId"))!=id(c.get("customerId")) || id(project.get("tenantId"))!=system.requireCurrentUser().tenantId()) throw new ApiException(400,"所选项目不属于当前客户和合同");
            if(statementId>0 && id(old.get("projectId"))!=projectId) throw new ApiException(400,"账单所属项目不能修改");
            if(sourceForm.isEmpty()) {
                var frozen=statementId>0?statementDetails(initial.get("settlementDetailsJson")):Map.<String,Object>of();
                if(statementId>0&&frozen.containsKey("serviceConfig")) {
                    for(String field:List.of("serviceConfig","serviceFeeRule","settlementTemplate","projectServiceVersion"))if(frozen.containsKey(field))snapshot.put(field,frozen.get(field));
                } else snapshot=projectConfiguration.snapshot(projectId,snapshot);
            }
        }
        String template=text(body.getOrDefault("settlementTemplate",snapshot.getOrDefault("settlementTemplate","payroll_service_fee_percentage")));
        if(!Set.of("payroll_service_fee_percentage","unit_price_quantity","person_acceptance_amount").contains(template)) throw new ApiException(400,"请选择有效的月度结算模板");
        String signedTemplate=text(snapshot.get("settlementTemplate"));
        if(!manualEntry&&!signedTemplate.isBlank()&&!signedTemplate.equals(template)) throw new ApiException(409,"结算模板需与合同生效版本一致");
        String month=required(body.get("serviceMonth"),7,"服务月份");
        if(manualEntry&&projectId<=0)throw new ApiException(400,"请选择本次账单所属项目");
        if(statementId>0 && !month.equals(text(old.get("serviceMonth")))) throw new ApiException(400,"账单服务月份不能修改，请作废后重新登记");
        if (!month.matches("\\d{4}-(0[1-9]|1[0-2])")) throw new ApiException(400,"服务月份格式应为 YYYY-MM");
        LocalDate first=LocalDate.parse(month+"-01");
        if (first.isBefore(day(snapshot.getOrDefault("startDate",c.get("startDate"))).withDayOfMonth(1)) || first.isAfter(day(snapshot.getOrDefault("endDate",c.get("endDate"))).withDayOfMonth(1))) throw new ApiException(400,"服务月份超出合同服务期限");
        Map<String,Object> calculation=calculateMonthlyStatement(template,body,snapshot,old);
        BigDecimal amount=positiveMoney(calculation.getOrDefault("amount",body.get("amount"))); Date due=Date.valueOf(day(body.get("dueDate")));
        BigDecimal commissionable=MonthlySettlementCalculator.nonnegative(calculation.get("commissionableAmount"),"提成基数");
        if(commissionable.signum()<0 || commissionable.compareTo(amount)>0 || body.containsKey("settlementDetails") && commissionable.compareTo(money(calculation.getOrDefault("serviceFeeAmount",amount)).max(BigDecimal.ZERO))>0) throw new ApiException(400,"提成基数不能小于零或超过账单金额及服务费／差价");
        String attachment=attachments(body.get("statementAttachment"));
        String summary=limited(body.get("statementSummary"),1000);
        int documentVersion=statementId>0?(int)id(old.get("documentVersion")):jdbc.queryForObject("SELECT COALESCE(MAX(document_version),0)+1 FROM oa_crm_contract_monthly_settlement WHERE contract_id=? AND COALESCE(project_id,0)=? AND service_month=?",Integer.class,contractId,projectId,month);
        String termKey=statementId>0?text(old.get("termKey")):monthlyTermKey(month,projectId)+(documentVersion>1?"-v"+documentVersion:"");
        Map<String,Object> frozenDetails=castMap(body.get("settlementDetails"));
        if(manualEntry){
            frozenDetails=new LinkedHashMap<>(statementDetails(initial.get("settlementDetailsJson")));
            if(statementId==0||money(initial.get("amount")).compareTo(amount)!=0){frozenDetails.clear();frozenDetails.put("accountingConfirmed",false);}
            frozenDetails.put("manualEntry",true);
        }
        frozenDetails.put("contractVersion",c.get("effectiveVersion"));frozenDetails.put("serviceConfig",snapshot.getOrDefault("serviceConfig",Map.of()));
        frozenDetails.put("serviceFeeRule",snapshot.get("serviceFeeRule"));
        frozenDetails.put("projectServiceVersion",snapshot.getOrDefault("projectServiceVersion",0));frozenDetails.put("settlementTemplate",template);
        String detailsJson=sJson(frozenDetails);
        Map<String,Object> serviceConfig=castMap(snapshot.get("serviceConfig"));
        String invoiceType=text(body.getOrDefault("invoiceType",serviceConfig.getOrDefault("invoiceType","special")));
        String taxMethod=text(body.getOrDefault("taxMethod",serviceConfig.getOrDefault("taxMethod","general")));
        if(!Set.of("special","ordinary").contains(invoiceType)||!Set.of("general","difference","exempt").contains(taxMethod)) throw new ApiException(400,"请核对发票种类和计税方式");
        long id=statementId;
        if(statementId>0) {
            jdbc.update("UPDATE oa_crm_contract_monthly_settlement SET term_key=?,settlement_template=?,settlement_details_json=?,amount=?,due_date=?,commissionable_amount=?,service_fee_amount=?,direct_cost_amount=?,gross_margin=?,invoice_type=?,tax_method=?,statement_attachment=?,statement_summary=?,status='draft',revision=revision+1 WHERE id=?",termKey,template,detailsJson,amount,due,commissionable,calculation.getOrDefault("serviceFeeAmount",commissionable),calculation.getOrDefault("directCostAmount",BigDecimal.ZERO),calculation.getOrDefault("grossMargin",BigDecimal.ZERO),invoiceType,taxMethod,attachment,summary,id);
        } else {
            var existing=JdbcMaps.camelCase(jdbc.queryForList("SELECT * FROM oa_crm_contract_monthly_settlement WHERE contract_id=? AND COALESCE(project_id,0)=? AND service_month=? AND status<>'void' FOR UPDATE",contractId,projectId,month));
            if(!existing.isEmpty()) {
                throw new ApiException(409,"该项目本月已有当前账单，请修改草稿或先作废原单");
            } else id=insert("INSERT INTO oa_crm_contract_monthly_settlement(contract_id,project_id,term_key,settlement_template,settlement_details_json,service_month,amount,due_date,commissionable_amount,service_fee_amount,direct_cost_amount,gross_margin,invoice_type,tax_method,statement_attachment,statement_summary,create_by,status) VALUES(?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,'draft')",contractId,projectId>0?projectId:null,termKey,template,detailsJson,month,amount,due,commissionable,calculation.getOrDefault("serviceFeeAmount",commissionable),calculation.getOrDefault("directCostAmount",BigDecimal.ZERO),calculation.getOrDefault("grossMargin",BigDecimal.ZERO),invoiceType,taxMethod,attachment,summary,AuthContext.username());
        }
        if(statementId==0)jdbc.update("UPDATE oa_crm_contract_monthly_settlement SET document_version=?,previous_id=(SELECT previous_doc FROM (SELECT MAX(id) AS previous_doc FROM oa_crm_contract_monthly_settlement WHERE contract_id=? AND COALESCE(project_id,0)=? AND service_month=? AND id<>?) history) WHERE id=?",documentVersion,contractId,projectId,month,id,id);
        if(!sourceForm.isEmpty())jdbc.update("UPDATE oa_crm_contract_monthly_settlement SET source_form_id=?,source_snapshot_json=? WHERE id=?",sourceForm.get("id"),sourceSnapshot,id);
        Map<String,Object> recorded=new LinkedHashMap<>(body);
        if(!sourceForm.isEmpty()&&statementId==0) jdbc.update("UPDATE oa_project_service_form SET statement_id=?,revision=revision+1 WHERE id=?",id,sourceForm.get("id"));
        recorded.put("amount",amount);recorded.put("commissionableAmount",commissionable);recorded.put("serviceFeeAmount",calculation.get("serviceFeeAmount"));recorded.put("settlementDetails",frozenDetails);
        history("monthlyStatement",id,statementId>0?"修改账单草稿":"保存账单草稿",Map.of("before",old,"after",recorded));
        contracts.syncCustomer(id(c.get("customerId")));
        return monthlyStatementDetail(id);
    }

    private Map<String,Object> calculateMonthlyStatement(String template,Map<String,Object> body,Map<String,Object> snapshot,Map<String,Object> old) {
        if(Boolean.TRUE.equals(body.get("manualEntry"))){
            BigDecimal amount=positiveMoney(body.get("amount"));var details=statementDetails(old.get("settlementDetailsJson"));boolean preserve=Boolean.TRUE.equals(details.get("accountingConfirmed"))&&money(old.get("amount")).compareTo(amount)==0;
            return Map.of("amount",amount,"serviceFeeAmount",preserve?money(old.get("serviceFeeAmount")):BigDecimal.ZERO,"commissionableAmount",preserve?money(old.get("commissionableAmount")):BigDecimal.ZERO,"directCostAmount",preserve?money(old.get("directCostAmount")):BigDecimal.ZERO,"grossMargin",preserve?money(old.get("grossMargin")):BigDecimal.ZERO);
        }
        if(!body.containsKey("settlementDetails")) {
            if(id(old.get("projectId"))>0) throw new ApiException(400,"请保留项目结算明细，不能通过手工总额覆盖项目账单");
            if(old.isEmpty() && (id(body.get("projectId"))>0 || MonthlySettlementCalculator.hasServiceConfig(castMap(snapshot.get("serviceConfig")))))
                throw new ApiException(400,"请填写项目结算明细，提成基数由系统自动计算");
            BigDecimal commissionable=money(old.isEmpty()?body.get("commissionableAmount"):old.get("commissionableAmount"));
            return Map.of("amount",positiveMoney(body.get("amount")),"serviceFeeAmount",old.isEmpty()?commissionable:money(old.get("serviceFeeAmount")),"commissionableAmount",commissionable,"directCostAmount",BigDecimal.ZERO,"grossMargin",commissionable);
        }
        var details=castMap(body.get("settlementDetails"));
        // Billing rows may be regrouped independently; employee costs remain the immutable source snapshot.
        if(id(body.get("sourceFormId"))>0&&"2".equals(text(details.get("billQuoteVersion")))){
            var wages=EmployeeCostCalculator.records(details.getOrDefault("payrollRows",List.of()));
            for(var wage:wages)wage.put("billingLineId","");details.put("payrollRows",wages);
        }
        return MonthlySettlementCalculator.calculate(template,details,ContractServiceFeeRule.settlementConfig(snapshot.get("serviceFeeRule"),castMap(snapshot.get("serviceConfig"))));
    }

    private String monthlyTermKey(String month,long projectId) { return "month-"+month.replace("-","")+(projectId>0?"-p"+projectId:""); }
    private Map<String,Object> statementDetails(Object value){return text(value).isBlank()?new LinkedHashMap<>():readSnapshot(value);}
    private Map<String,Object> castMap(Object value) { if(value instanceof Map<?,?> map) { Map<String,Object> result=new LinkedHashMap<>();map.forEach((k,v)->result.put(String.valueOf(k),v));return result;} return new LinkedHashMap<>(); }
    private String sJson(Object value) { try{return mapper.writeValueAsString(value);}catch(Exception e){throw new ApiException(400,"月结明细格式无效");} }

    private Map<String,Object> monthlyStatementRow(long statementId) {
        Map<String,Object> row=one("SELECT s.*,c.customer_id FROM oa_crm_contract_monthly_settlement s JOIN oa_crm_contract c ON c.id=s.contract_id WHERE s.id=?",statementId);
        checkCustomer(id(row.get("customerId"))); return row;
    }
    private void requireStatementMutable(Map<String,Object> row) {
        String key=text(row.get("termKey")); if(key.isBlank()) key=monthlyTermKey(text(row.get("serviceMonth")),id(row.get("projectId")));
        if(row.get("reconciledAt")!=null
                || count("SELECT COUNT(*) FROM oa_finance_record WHERE contract_id=? AND term_key=? AND status<>'void'",row.get("contractId"),key)>0
                || count("SELECT COUNT(*) FROM oa_crm_contract_receipt WHERE contract_id=? AND term_key=?",row.get("contractId"),key)>0
                || count("SELECT COUNT(*) FROM oa_finance_collection WHERE contract_id=? AND term_key=? AND status='open'",row.get("contractId"),key)>0)
            throw new ApiException(409,STATEMENT_BLOCKED);
    }
    private Map<String,Object> statementForChange(long statement) {
        var current=monthlyStatementRow(statement);
        if(id(current.get("sourceFormId"))>0){var form=one("SELECT project_id FROM oa_project_service_form WHERE id=?",current.get("sourceFormId"));one("SELECT id FROM oa_delivery_project WHERE id=? FOR UPDATE",form.get("projectId"));one("SELECT id FROM oa_project_service_form WHERE id=? FOR UPDATE",current.get("sourceFormId"));}
        one("SELECT id FROM oa_crm_contract WHERE id=? FOR UPDATE",current.get("contractId"));
        return one("SELECT s.*,c.customer_id FROM oa_crm_contract_monthly_settlement s JOIN oa_crm_contract c ON c.id=s.contract_id WHERE s.id=? FOR UPDATE",statement);
    }
    @Transactional
    public void validateStatementConfirmation(WorkflowActionContext ctx) {
        var row=statementForChange(positiveId(ctx.payload().get("statementId")));
        requireStatementMutable(row);
        if(ctx.requestId()==0){revision(row,ctx.payload());expect(row,"draft","rejected");ctx.payload().put("submitterId",AuthContext.userId());}
        else {expect(row,"approving");if(id(row.get("workflowRequestId"))!=ctx.requestId())throw new ApiException(409,"账单与审批记录已变化，请刷新");}
        var contract=one("SELECT status,deleted FROM oa_crm_contract WHERE id=?",row.get("contractId"));
        if(!"active".equals(contract.get("status"))||id(contract.get("deleted"))!=0)throw new ApiException(409,"合同已结束或失效，不能确认账单");
        if(id(row.get("sourceFormId"))>0&&!Set.of("active","completed").contains(text(one("SELECT status FROM oa_project_service_form WHERE id=?",row.get("sourceFormId")).get("status"))))throw new ApiException(409,"来源服务表单已失效");
        positiveMoney(row.get("amount"));day(row.get("dueDate"));
        var reviewedDetails=statementDetails(row.get("settlementDetailsJson"));
        if(id(row.get("sourceFormId"))>0){
            if(ctx.requestId()==0&&!StatementPayrollReview.reviewed(reviewedDetails)&&(reviewedDetails.containsKey("payrollRows")||"2".equals(text(reviewedDetails.get("billQuoteVersion")))))throw new ApiException(409,"请先点击核对／修改，核对员工工资、个税和公司成本并保存草稿，再确认账单");
            projectPayroll.validateReview(id(row.get("sourceFormId")),reviewedDetails);
        }
        if(ctx.requestId()==0&&id(row.get("projectId"))>0){
            var details=statementDetails(row.get("settlementDetailsJson"));
            if("2".equals(text(details.get("billQuoteVersion")))){
                var inputs=new LinkedHashMap<String,Object>();inputs.put("settlementDetails",details);inputs.put("sourceFormId",id(row.get("sourceFormId")));
                var expected=calculateMonthlyStatement(text(row.get("settlementTemplate")),inputs,details,row);
                if(money(row.get("amount")).compareTo(money(expected.get("amount")))!=0)throw new ApiException(409,"账单尚未包含本期代发工资，请先点击核对／修改并保存草稿，确认结算金额后再提交");
            }
        }
        if(!Boolean.TRUE.equals(reviewedDetails.get("manualEntry"))&&"[]".equals(attachments(row.get("statementAttachment"))))throw new ApiException(400,"确认前请上传客户账单附件");
    }
    @Transactional
    public void statementSubmitted(WorkflowActionContext ctx) {
        validateStatementConfirmation(new WorkflowActionContext(0,ctx.moduleId(),ctx.actionCode(),ctx.handlerKey(),ctx.config(),ctx.payload(),ctx.operatorId(),ctx.operatorName()));
        long statement=positiveId(ctx.payload().get("statementId")),submitter=AuthContext.userId();
        jdbc.update("UPDATE oa_crm_contract_monthly_settlement SET status='approving',workflow_request_id=?,revision=revision+1 WHERE id=?",ctx.requestId(),statement);
        var row=monthlyStatementDetail(statement);var details=statementDetails(row.get("settlementDetailsJson"));
        var display=new ArrayList<Map<String,Object>>();
        for(var field:List.of(List.of("客户","customerName"),List.of("合同","contractName"),List.of("项目","projectName"),List.of("服务月份","serviceMonth"),List.of("财务核定账单金额","amount"),List.of("预计付款日","dueDate"),List.of("核对说明","statementSummary")))
            display.add(Map.of("label",field.get(0),"value",text(row.get(field.get(1)))));
        display.add(Map.of("label","财务核定结算明细","value",statementLinesText(details)));
        if(StatementPayrollReview.reviewed(details)){
            display.add(Map.of("label","员工个税承担方","value",Boolean.TRUE.equals(details.get("companyBearsIncomeTax"))?"本公司承担，不扣员工工资":"员工承担，从工资扣除"));
            var people=new ArrayList<String>();for(var person:EmployeeCostCalculator.records(details.getOrDefault("payrollRows",List.of())))people.add(text(person.get("name"))+"（"+text(person.get("phone"))+"）：税前工资 "+text(person.get("grossPay"))+"，个税 "+text(person.get("incomeTax"))+"，实发 "+text(person.get("payrollAmount")));
            if(!people.isEmpty())display.add(Map.of("label","本期核定员工工资","value",String.join("\n",people)));
            var summary=castMap(row.get("payrollSummary"));display.add(Map.of("label","公司成本拆分","value","实发工资 "+text(summary.get("wageCostAmount"))+"；员工承担个税 "+text(summary.get("employeeIncomeTaxAmount"))+"；公司承担个税 "+text(summary.get("companyIncomeTaxAmount"))+"；其他个人代扣 "+text(summary.get("personalDeductionAmount"))+"；公司其他成本 "+text(summary.get("otherCostAmount"))));
        }
        if(id(row.get("sourceFormId"))>0)display.add(Map.of("label","项目提交原始明细","value",statementLinesText(statementDetails(statementForChange(statement).get("sourceSnapshotJson")))));
        Object definition=ctx.payload().get("_workflowDefinition");
        ctx.payload().clear();ctx.payload().putAll(Map.of("statementId",statement,"submitterId",submitter,"monthlyStatementReview",true,"_workflowDisplay",display,"attachment",attachments(row.get("statementAttachment")),"title",text(row.get("projectName"))+" "+row.get("serviceMonth")+" 客户账单核对"));
        if(definition!=null)ctx.payload().put("_workflowDefinition",definition);
        history("monthlyStatement",statement,"提交账单核对审批",Map.of("requestId",ctx.requestId(),"amount",row.get("amount"),"settlementDetails",details));
    }
    private String statementLinesText(Map<String,Object> details) {
        var result=new ArrayList<String>();int index=0;
        for(var row:EmployeeCostCalculator.records(details.getOrDefault("lines",List.of()))) {
            var fields=new ArrayList<String>();fields.add((++index)+". "+text(row.get("name")));
            for(var field:List.of(List.of("quantity","数量"),List.of("unitPrice","单价"),List.of("baseAmount","计费基数"),List.of("fixedFeeAmount","约定金额"),List.of("amount","金额"),List.of("otherFees","其他费用"),List.of("serviceFeeTotal","服务费总额"),List.of("remark","备注")))if(row.get(field.get(0))!=null)fields.add(field.get(1)+"："+row.get(field.get(0)));
            result.add(String.join("；",fields));
        }
        return String.join("\n",result);
    }
    @Transactional
    public Object confirmStatement(WorkflowActionContext ctx) {
        validateStatementConfirmation(ctx);long statement=positiveId(ctx.payload().get("statementId"));
        var row=monthlyStatementRow(statement);
        if(id(row.get("sourceFormId"))>0)projectPayroll.applyReview(id(row.get("sourceFormId")),statement,id(row.get("revision"))+1,statementDetails(row.get("settlementDetailsJson")));
        jdbc.update("UPDATE oa_crm_contract_monthly_settlement SET status='active',confirmed_at=CURRENT_TIMESTAMP,confirmed_by=?,revision=revision+1 WHERE id=?",AuthContext.userId(),statement);
        history("monthlyStatement",statement,ctx.requestId()>0?"账单审批通过，已确认":"财务确认账单",Map.of("requestId",ctx.requestId()));
        contracts.syncCustomer(id(row.get("customerId")));
        return Map.of("statementId",statement,"status","active","sourceKey","contract:"+row.get("contractId")+":"+row.get("termKey"));
    }
    @Transactional
    public void statementReturned(WorkflowActionContext ctx,boolean withdrawn,String reason) {
        var row=statementForChange(positiveId(ctx.payload().get("statementId")));
        if(!"approving".equals(row.get("status"))||id(row.get("workflowRequestId"))!=ctx.requestId())throw new ApiException(409,"账单审批记录已变化");
        jdbc.update("UPDATE oa_crm_contract_monthly_settlement SET status=?,workflow_request_id=NULL,revision=revision+1 WHERE id=?",withdrawn?"draft":"rejected",row.get("id"));
        history("monthlyStatement",id(row.get("id")),withdrawn?"撤回账单审批":"账单审批退回",Map.of("requestId",ctx.requestId(),"reason",reason));
    }
    public void validateStatementDecision(WorkflowActionContext ctx,Long operator) {
        validateStatementConfirmation(ctx);
        if(operator==null||(!WorkflowApprovalContext.active(operator)&&!system.hasModuleAction(operator,MODULE,"approve")))throw new ApiException(403,"需要财务审批权限");
        if(operator==id(ctx.payload().get("submitterId"))&&!WorkflowApprovalContext.allowsSelfApproval(operator))throw new ApiException(403,"不能审批本人提交的账单");
    }
    @Transactional
    public Map<String,Object> reopenMonthlyStatement(long statement,Map<String,Object> body) {
        var row=statementForChange(statement);revision(row,body);expect(row,"active");requireStatementMutable(row);
        jdbc.update("UPDATE oa_crm_contract_monthly_settlement SET status='draft',workflow_request_id=NULL,confirmed_at=NULL,confirmed_by=NULL,revision=revision+1 WHERE id=?",statement);
        history("monthlyStatement",statement,"撤回账单核对",Map.of("before",row));contracts.syncCustomer(id(row.get("customerId")));
        return monthlyStatementDetail(statement);
    }
    @Transactional
    public void voidMonthlyStatement(long statementId,Map<String,Object> body) {
        lifecycle.execute("statement",statementId,body);
    }
    public Map<String,Object> monthlyStatements(Map<String,String> query) { return page(monthlyStatementRows(query),query); }
    @Transactional
    public Map<String,Object> accountMonthlyStatement(long statement,Map<String,Object> body){
        if(!system.hasModuleAction(AuthContext.userId(),MODULE,"statement_accounting"))throw new ApiException(403,"没有财务核算权限");
        var row=statementForChange(statement);revision(row,body);expect(row,"draft","rejected","active");var details=statementDetails(row.get("settlementDetailsJson"));
        if(jdbc.queryForObject("SELECT COUNT(*) FROM oa_commission_statement_basis x JOIN oa_commission_line l ON l.attribution_id=x.attribution_id JOIN oa_commission_batch b ON b.id=l.batch_id WHERE x.statement_id=? AND b.status='approving'",Long.class,statement)>0)throw new ApiException(409,"该账单提成正在审批，请先退回提成核算再修改核定数据");
        if(!Boolean.TRUE.equals(details.get("manualEntry")))throw new ApiException(409,"历史明细账单继续使用原核算方式");
        String term=blank(text(row.get("termKey")))?monthlyTermKey(text(row.get("serviceMonth")),id(row.get("projectId"))):text(row.get("termKey"));
        BigDecimal invoice=StatementAccounting.invoiced(jdbc,row.get("contractId"),term);
        BigDecimal basis=money(row.get("amount"));
        if(body.get("accountingBasisAmount")==null||MonthlySettlementCalculator.nonnegative(body.get("accountingBasisAmount"),"核算基数").compareTo(basis)!=0)
            throw new ApiException(409,"账单金额已变化，请重新打开核算窗口");
        var calculated=StatementAccounting.calculate(money(row.get("amount")),invoice,body);
        details.putAll(calculated);
        details.put("accountingConfirmed",true);details.put("accountingBy",AuthContext.userId());details.put("accountingNote",limited(body.get("remark"),2000));details.put("accountingTime",java.time.LocalDateTime.now(java.time.ZoneId.of("Asia/Shanghai")).toString());
        jdbc.update("UPDATE oa_crm_contract_monthly_settlement SET service_fee_amount=?,direct_cost_amount=?,gross_margin=?,commissionable_amount=?,settlement_details_json=?,revision=revision+1 WHERE id=?",calculated.get("serviceFeeAmount"),calculated.get("directCostAmount"),calculated.get("grossMargin"),calculated.get("commissionableAmount"),sJson(details),statement);
        history("monthlyStatement",statement,"按客户账单核定毛利与提成",Map.of("before",row,"after",calculated,"remark",text(body.get("remark"))));return monthlyStatementDetail(statement);
    }
    public Map<String,Object> monthlyStatementDetail(long statementId) {
        monthlyStatementRow(statementId);
        Map<String,Object> row=monthlyStatementRows(Map.of()).stream().filter(r -> id(r.get("id"))==statementId).findFirst().orElseThrow();
        row.put("history",JdbcMaps.camelCase(jdbc.queryForList("SELECT * FROM oa_finance_history WHERE entity_type='monthlyStatement' AND entity_id=? ORDER BY create_time DESC,id DESC",statementId)));
        return row;
    }
    private List<Map<String,Object>> monthlyStatementRows(Map<String,String> query) {
        List<Map<String,Object>> result=new ArrayList<>();
        Map<String,List<Map<String,Object>>> recordsBySource=new HashMap<>();
        for(Map<String,Object> record:rawRecords()) if(id(record.get("contractId"))>0)
            recordsBySource.computeIfAbsent("contract:"+record.get("contractId")+":"+text(record.get("termKey")),key -> new ArrayList<>()).add(record);
        Map<String,BigDecimal> cashBySource=new HashMap<>();
        for(Map<String,Object> receipt:JdbcMaps.camelCase(jdbc.queryForList("SELECT contract_id,term_key,SUM(amount) AS net FROM oa_crm_contract_receipt GROUP BY contract_id,term_key")))
            cashBySource.put("contract:"+receipt.get("contractId")+":"+text(receipt.get("termKey")),money(receipt.get("net")));
        Set<String> openCollections=new HashSet<>();
        for(Map<String,Object> collection:JdbcMaps.camelCase(jdbc.queryForList("SELECT DISTINCT contract_id,term_key FROM oa_finance_collection WHERE status='open' AND contract_id IS NOT NULL")))
            openCollections.add("contract:"+collection.get("contractId")+":"+text(collection.get("termKey")));
        for(Map<String,Object> row:JdbcMaps.camelCase(jdbc.queryForList("""
                SELECT s.*,c.tenant_id,c.customer_id,c.name AS contract_name,c.code AS contract_code,c.status AS contract_status,c.deleted AS contract_deleted,
                       m.name AS customer_name,m.owner_user_id,v.snapshot_json,p.name AS project_name
                FROM oa_crm_contract_monthly_settlement s JOIN oa_crm_contract c ON c.id=s.contract_id
                JOIN oa_merchant m ON m.id=c.customer_id
                LEFT JOIN oa_delivery_project p ON p.id=s.project_id
                LEFT JOIN oa_crm_contract_version v ON v.contract_id=c.id AND v.version_no=c.effective_version
                ORDER BY s.create_time DESC,s.id DESC
                """))) {
            if(!visible(row)) continue;
            if(blank(text(row.get("termKey"))))row.put("termKey",monthlyTermKey(text(row.get("serviceMonth")),id(row.get("projectId"))));
            row.put("sourceKey","contract:"+row.get("contractId")+":"+row.get("termKey"));
            String sourceKey=text(row.get("sourceKey"));
            List<Map<String,Object>> records=recordsBySource.getOrDefault(sourceKey,List.of());
            row.put("title",row.get("serviceMonth")+(row.get("projectName")==null?"":" · "+row.get("projectName"))+" 客户账单");
            boolean active="active".equals(row.get("status"));
            boolean pendingInvoice=records.stream().anyMatch(r -> sameSource(row,r) && "invoice".equals(r.get("recordType")) && Set.of("draft","rejected","approving","approved").contains(text(r.get("status"))));
            boolean pendingReceipt=records.stream().anyMatch(r -> sameSource(row,r) && "receipt".equals(r.get("recordType")) && Set.of("draft","rejected","approving","approved").contains(text(r.get("status"))));
            row.put("monthlySettlement",true);decorateBalance(row,records,cashBySource.getOrDefault(sourceKey,BigDecimal.ZERO));
            row.put("paymentStatus","void".equals(row.get("status"))?"void":!active?"unpaid":money(row.get("outstandingAmount")).signum()<=0?"paid":id(row.get("overdueDays"))>0?"overdue":money(row.get("netReceivedAmount")).signum()>0?"partial":"unpaid");
            String invoiceStatus="void".equals(row.get("status"))?"void":!active?"unbilled":pendingInvoice?"pending":money(row.get("invoicedAmount")).signum()==0?"unbilled":money(row.get("invoicedAmount")).compareTo(money(row.get("amount")))>=0?"billed":"partial";
            row.put("invoiceStatus",invoiceStatus);
            boolean blocked=row.get("reconciledAt")!=null || cashBySource.containsKey(sourceKey) || openCollections.contains(sourceKey) || records.stream().anyMatch(r -> !"void".equals(r.get("status")));
            boolean mutable=Set.of("draft","rejected").contains(text(row.get("status"))) && !blocked;
            if(blocked) row.put("blockedReason",STATEMENT_BLOCKED);
            Map<String,Object> snapshot=readSnapshot(row.remove("snapshotJson"));
            boolean contractUsable="active".equals(row.get("contractStatus")) && id(row.get("contractDeleted"))==0 && "monthly".equals(snapshot.get("billingMode"));
            boolean usable=active&&contractUsable;
            row.put("canEdit",mutable&&contractUsable);row.put("canConfirm",mutable&&contractUsable);row.put("canReopen",usable&&!blocked);
            row.put("canVoid",Set.of("active","draft","rejected").contains(text(row.get("status"))));row.putAll(lifecycle.withdrawalInfo(row.get("workflowRequestId")));
            var original=statementDetails(row.remove("sourceSnapshotJson"));
            var accounting=statementDetails(row.get("settlementDetailsJson"));boolean manual=Boolean.TRUE.equals(accounting.get("manualEntry"));
            row.put("manualEntry",manual);row.put("accountingConfirmed",Boolean.TRUE.equals(accounting.get("accountingConfirmed")));row.put("accountingStatus","历史明细核算");
            if(manual)StatementAccounting.decorate(row,accounting);
            if(!original.isEmpty())row.put("sourceBillingSummary",statementLinesText(original));
            row.put("sourceCostHint",StatementPayrollReview.sourceCostHint(original));
            var details=statementDetails(row.get("settlementDetailsJson"));
            if(StatementPayrollReview.reviewed(details))row.put("payrollSummary",MonthlySettlementCalculator.calculate(text(row.get("settlementTemplate")),details,ContractServiceFeeRule.settlementConfig(details.get("serviceFeeRule"),castMap(details.get("serviceConfig")))));
            if(id(row.get("sourceFormId"))>0)row.putAll(projectPayroll.reviewInfo(id(row.get("sourceFormId"))));
            row.put("billingSummary",statementLinesText(statementDetails(row.get("settlementDetailsJson"))));
            row.put("canInvoice",usable && money(row.get("invoiceAvailable")).signum()>0);
            row.put("canReceipt",usable && !pendingReceipt && money(row.get("invoicedAmount")).signum()>0 && money(row.get("receiptAvailable")).signum()>0);
            row.put("hasInvoice",pendingInvoice || money(row.get("invoicedAmount")).signum()>0);
            row.put("hasReceipt",pendingReceipt || money(row.get("netReceivedAmount")).signum()!=0);
            if(!matches(row,query,"dueDate") || (!blank(query.get("projectId")) && id(query.get("projectId"))!=id(row.get("projectId"))) || (!blank(query.get("serviceMonth")) && !query.get("serviceMonth").equals(row.get("serviceMonth")))
                    || (!blank(query.get("invoiceStatus")) && !query.get("invoiceStatus").equals(invoiceStatus))
                    || (!blank(query.get("paymentStatus")) && !query.get("paymentStatus").equals(row.get("paymentStatus")))) continue;
            result.add(row);
        }
        return result;
    }

    @Transactional
    public Map<String,Object> reconcileMonthlySettlement(long contractId, String serviceMonth, Map<String,Object> body) {
        String month=required(serviceMonth,7,"服务月份");
        if(!month.matches("\\d{4}-(0[1-9]|1[0-2])")) throw new ApiException(400,"服务月份格式应为 YYYY-MM");
        var rows=JdbcMaps.camelCase(jdbc.queryForList("""
                SELECT s.*,c.customer_id FROM oa_crm_contract_monthly_settlement s
                JOIN oa_crm_contract c ON c.id=s.contract_id WHERE s.contract_id=? AND s.service_month=? AND s.status='active' FOR UPDATE
                """,contractId,month));
        if(!blank(text(body.get("termKey")))) rows=rows.stream().filter(r->text(body.get("termKey")).equals(text(r.get("termKey")))).toList();
        if(rows.isEmpty()) throw new ApiException(404,"客户账单不存在");
        if(rows.size()>1) throw new ApiException(400,"该合同当月有多个项目账单，请选择具体项目账单核对");
        Map<String,Object> settlement=rows.get(0); checkCustomer(id(settlement.get("customerId")));
        expect(settlement,"active");
        String key=text(settlement.get("termKey"));if(key.isBlank())key=monthlyTermKey(month,id(settlement.get("projectId")));
        BigDecimal invoiced=sum("SELECT COALESCE(SUM(amount),0) FROM oa_finance_record WHERE contract_id=? AND term_key=? AND record_type='invoice' AND status='confirmed'",contractId,key);
        if(invoiced.compareTo(money(settlement.get("amount")))<0) throw new ApiException(409,"请先完成本月客户账单的开票办理，再核对月度实收");
        BigDecimal net=sum("SELECT COALESCE(SUM(amount),0) FROM oa_crm_contract_receipt WHERE contract_id=? AND term_key=?",contractId,key);
        if(net.signum()<=0) throw new ApiException(409,"本月尚无已确认到账，不能核对月度结算");
        if(net.compareTo(money(settlement.get("amount")))<0) throw new ApiException(409,"本月实际净到账尚未达到账单金额，请先完成收款或调整账单");
        int changed=jdbc.update("UPDATE oa_crm_contract_monthly_settlement SET reconciled_amount=?,reconciled_at=CURRENT_TIMESTAMP,reconciled_by=?,reconciliation_note=? WHERE id=? AND reconciled_at IS NULL",
                net,AuthContext.username(),limited(body.get("note"),1000),settlement.get("id"));
        if(changed==0) throw new ApiException(409,"本月账单已核对，请刷新查看");
        history("receivable",id(settlement.get("id")),"核对月度实收",Map.of("netReceivedAmount",net,"note",text(body.get("note"))));
        final String sourceKey=key;
        return ledgerRows(Map.of()).stream().filter(r -> id(r.get("contractId"))==contractId && sourceKey.equals(r.get("termKey"))).findFirst().orElseThrow();
    }

    private void decorateBalance(Map<String, Object> r, List<Map<String, Object>> records, BigDecimal cash) {
        BigDecimal billed = BigDecimal.ZERO, refund = BigDecimal.ZERO, writeoff = BigDecimal.ZERO;
        BigDecimal invoiceReserved = BigDecimal.ZERO, receiptReserved = BigDecimal.ZERO;
        for (Map<String, Object> d : records) if (sameSource(r, d)) {
            String type = text(d.get("recordType")); BigDecimal amount = money(d.get("amount"));
            if("receipt".equals(type)&&id(r.get("contractId"))>0&&Set.of("draft","rejected","approving","approved").contains(text(d.get("status")))) {
                r.put("pendingReceiptId",d.get("id"));r.put("pendingReceiptStatus",d.get("status"));
            }
            if ("invoice".equals(type) && RESERVED.contains(text(d.get("status")))) invoiceReserved = invoiceReserved.add(amount);
            if (Set.of("receipt", "writeoff").contains(type) && "approving".equals(d.get("status"))) receiptReserved = receiptReserved.add(amount);
            if (!"confirmed".equals(d.get("status"))) continue;
            if ("invoice".equals(type)) billed = billed.add(amount);
            if ("refund".equals(type)) refund = refund.add(amount);
            if ("writeoff".equals(type)) writeoff = writeoff.add(amount);
        }
        BigDecimal due = money(r.get("amount")); BigDecimal outstanding = due.subtract(cash).subtract(writeoff);
        long days = Math.max(0, ChronoUnit.DAYS.between(day(r.get("dueDate")), today()));
        r.put("receivableAmount", due); r.put("netReceivedAmount", cash); r.put("refundedAmount", refund);
        r.put("invoicedAmount", billed); r.put("writeoffAmount", writeoff); r.put("outstandingAmount", outstanding);
        r.put("invoiceAvailable", due.subtract(invoiceReserved)); r.put("receiptAvailable", outstanding.subtract(receiptReserved));
        BigDecimal invoicedAvailable=outstanding.min(billed.subtract(cash).max(BigDecimal.ZERO)).subtract(receiptReserved).max(BigDecimal.ZERO);
        r.put("invoicedReceiptAvailable",invoicedAvailable);
        r.put("receiptReservedAmount",receiptReserved);
        if(Boolean.TRUE.equals(r.get("monthlySettlement"))||Boolean.TRUE.equals(r.get("requiresInvoiceBeforeReceipt")))r.put("receiptAvailable",invoicedAvailable);
        r.put("overdueDays", outstanding.signum() > 0 ? days : 0);
        r.put("paymentStatus", !"confirmed".equals(r.get("status")) ? "draft" : outstanding.signum() <= 0 ? "paid" : days > 0 ? "overdue" : "unpaid");
    }

    public Map<String, Object> records(String type, Map<String, String> query) {
        if ("receivable".equals(type)) return page(manualRows(query), query);
        validateType(type, true);
        Map<String, Object> result = page(filteredRecords(type, query), query);
        @SuppressWarnings("unchecked")
        List<Map<String, Object>> rows = (List<Map<String, Object>>) result.get("rows");
        decorateSubmission(rows);
        for(var row:rows)if("approving".equals(row.get("status")))row.putAll(lifecycle.withdrawalInfo(row.get("workflowRequestId")));
        return result;
    }

    private List<Map<String, Object>> manualRows(Map<String, String> query) {
        List<Map<String,Object>> rows = JdbcMaps.camelCase(jdbc.queryForList("""
                SELECT r.*,m.tenant_id,m.name AS customer_name,m.owner_user_id,m.owner_user_name,m.create_time AS customer_create_time
                FROM oa_finance_receivable r JOIN oa_merchant m ON m.id=r.customer_id ORDER BY r.create_time DESC,r.id DESC
                """));
        return rows.stream().filter(this::visible).filter(r -> matches(r, query, "dueDate")).toList();
    }

    private List<Map<String, Object>> filteredRecords(String type, Map<String, String> query) {
        return rawRecords().stream().filter(this::visible)
                .filter(r -> "all".equals(type) || ("adjustment".equals(type)
                        ? Set.of("writeoff", "reversal").contains(text(r.get("recordType"))) : type.equals(r.get("recordType"))))
                .filter(r -> matches(r, query, "businessDate")).toList();
    }

    private List<Map<String, Object>> rawRecords() {
        // Imported databases may use different collations for the two term_key columns.
        // Batch-index statement identities in Java, avoiding collation-dependent SQL equality and N+1 lookups.
        var statements=new HashMap<String,Map<String,Object>>();
        for(var statement:JdbcMaps.camelCase(jdbc.queryForList("SELECT s.id AS statement_id,s.contract_id,s.term_key,s.project_id,s.service_month,p.name AS source_project_name FROM oa_crm_contract_monthly_settlement s LEFT JOIN oa_delivery_project p ON p.id=s.project_id")))
            statements.put(id(statement.get("contractId"))+":"+text(statement.get("termKey")),statement);
        return JdbcMaps.camelCase(jdbc.queryForList("""
                SELECT r.*,m.tenant_id,m.name AS customer_name,m.owner_user_id,m.create_time AS customer_create_time,c.name AS contract_name,c.code AS contract_code,
                       CASE WHEN j.status='deleted' THEN CONCAT(j.title,'（职位已删除）') ELSE j.title END AS job_title,w.status AS workflow_status,w.process_instance_id AS instance_id,
                       w.process_task_name AS task_name
                FROM oa_finance_record r JOIN oa_merchant m ON m.id=r.customer_id
                LEFT JOIN oa_crm_contract c ON c.id=r.contract_id LEFT JOIN oa_recruit_job j ON j.id=r.job_id
                LEFT JOIN oa_workflow_request w ON w.id=r.workflow_request_id ORDER BY r.create_time DESC,r.id DESC
                """)).stream().peek(row -> {
                    var statement=statements.get(id(row.get("contractId"))+":"+text(row.get("termKey")));
                    if(statement!=null) {
                        for(String key:List.of("statementId","projectId","serviceMonth"))row.put(key,statement.get(key));
                        if(blank(text(row.get("projectName"))))row.put("projectName",statement.get("sourceProjectName"));
                    }
                    var context=statementDetails(row.get("contextJson"));
                    for(String key:List.of("projectId","projectName","serviceMonth","statementId","invoiceType","taxMethod","taxRate"))if(context.containsKey(key))row.put(key,context.get(key));
                }).toList();
    }

    public Map<String, Object> detail(long id) {
        Map<String, Object> row = rawRecords().stream().filter(r -> id(r.get("id")) == id).findFirst().orElseThrow(() -> new ApiException(404, "财务记录不存在")); checkCustomer(id(row.get("customerId")));
        row.put("history", JdbcMaps.camelCase(jdbc.queryForList("SELECT * FROM oa_finance_history WHERE entity_type='record' AND entity_id=? ORDER BY id DESC", id)));
        decorateSubmission(List.of(row));
        return row;
    }

    /** Read-only guidance uses the same balance rule as the final transactional check. */
    private void decorateSubmission(List<Map<String, Object>> rows) {
        List<Map<String, Object>> drafts = rows.stream()
                .filter(r -> Set.of("receipt", "writeoff").contains(text(r.get("recordType"))))
                .filter(r -> Set.of("draft", "rejected").contains(text(r.get("status")))).toList();
        if (drafts.isEmpty()) return;
        List<Map<String, Object>> sources = ledgerRows(Map.of()), records = rawRecords();
        for (Map<String, Object> row : drafts) {
            Map<String, Object> source = sources.stream().filter(s -> sameSource(row, s)).findFirst().orElse(null);
            if (source == null) {
                row.put("submissionBlockedReason", "应收节点不存在或不在数据范围内，请检查关联节点");
                continue;
            }
            BigDecimal outstanding = money(source.get("outstandingAmount"));
            BigDecimal available = money("2".equals(String.valueOf(statementDetails(row.get("contextJson")).get("bindingVersion")))?source.get("invoicedReceiptAvailable"):source.get("receiptAvailable"));
            row.put("outstandingAmount", outstanding);
            row.put("receiptAvailable", available);
            row.put("receiptReservedAmount", source.get("receiptReservedAmount"));
            row.put("submissionBlockedReason", receiptSubmissionReason(row, source, money(source.get("receiptReservedAmount"))));
            row.put("confirmedReceipts", records.stream().filter(this::visible)
                    .filter(r -> sameSource(row, r) && "receipt".equals(r.get("recordType")) && "confirmed".equals(r.get("status")))
                    .map(r -> { Map<String, Object> summary = new LinkedHashMap<>();
                        for (String key : List.of("id", "amount", "businessDate", "referenceNo")) summary.put(key, r.get(key));
                        return summary;
                    }).toList());
        }
    }

    private String receiptSubmissionReason(Map<String, Object> row, Map<String, Object> source, BigDecimal reserved) {
        if(id(source.get("contractDeleted"))>0) return "合同已删除，请先处理退款或冲销使合同重新打开";
        if (!"confirmed".equals(source.get("status"))) return "请先确认应收";
        BigDecimal outstanding = money(source.get("outstandingAmount")), amount = money(row.get("amount"));
        if (outstanding.signum() <= 0) return "该节点已收齐（未收余额为0），当前草稿无法提交；请核对已确认回款，无需保留的草稿可作废";
        if ("receipt".equals(row.get("recordType")) && "completed".equals(source.get("contractStatus")))
            return "已结案合同不能继续登记到账";
        if (amount.compareTo(outstanding) > 0) return "本次金额超过未收余额 " + outstanding.toPlainString() + " 元，请修改金额后提交";
        if (amount.add(reserved).compareTo(outstanding) > 0)
            return "待审申请已占用 " + reserved.toPlainString() + " 元，当前可提交金额为 " + outstanding.subtract(reserved).toPlainString() + " 元；请调整金额或等待审批结束";
        if("receipt".equals(row.get("recordType"))&&(Boolean.TRUE.equals(source.get("monthlySettlement"))||Boolean.TRUE.equals(source.get("requiresInvoiceBeforeReceipt"))||"2".equals(String.valueOf(statementDetails(row.get("contextJson")).get("bindingVersion"))))) {
            BigDecimal invoiceBalance=money(source.get("invoicedAmount")).subtract(money(source.get("netReceivedAmount"))).max(BigDecimal.ZERO).min(outstanding);
            if(invoiceBalance.signum()<=0)return "该项目账单尚未实际开票，或已开票部分已收齐，请先办理实际开票";
            if(amount.add(reserved).compareTo(invoiceBalance)>0)return "本次回款及待审占用超过已实际开票未收余额 "+invoiceBalance.toPlainString()+" 元，请核对项目和服务月份";
        }
        return "";
    }

    @Transactional
    public Map<String, Object> saveReceivable(long id, Map<String, Object> body) {
        long customer = positiveId(body.get("customerId")); checkCustomer(customer);
        if (id > 0) {
            Map<String, Object> current = manual(id, true); checkCustomer(id(current.get("customerId"))); revision(current, body);
            expect(current, "draft");
        }
        String title = required(body.get("title"), 200, "应收名称"); BigDecimal amount = positiveMoney(body.get("amount"));
        Date due = Date.valueOf(day(body.get("dueDate")));
        String event = limited(body.get("sourceEvent"), 200), remark = limited(body.get("remark"), 1000);
        String attachment = attachments(body.get("attachment"));
        if (id == 0) id = insert("INSERT INTO oa_finance_receivable(customer_id,title,amount,due_date,source_event,remark,attachment,create_by) VALUES(?,?,?,?,?,?,?,?)",
                customer, title, amount, due, event, remark, attachment, AuthContext.username());
        else jdbc.update("UPDATE oa_finance_receivable SET customer_id=?,title=?,amount=?,due_date=?,source_event=?,remark=?,attachment=?,revision=revision+1,update_time=CURRENT_TIMESTAMP WHERE id=?",
                customer, title, amount, due, event, remark, attachment, id);
        history("receivable", id, "保存草稿", body); return manual(id, false);
    }

    @Transactional
    public void confirmReceivable(long id, Map<String, Object> body, boolean confirm) {
        Map<String, Object> row = manual(id, true); checkCustomer(id(row.get("customerId"))); revision(row, body);
        expect(row, confirm ? "draft" : "confirmed");
        if (!confirm && count("SELECT COUNT(*) FROM oa_finance_record WHERE receivable_id=? AND status NOT IN ('void','rejected','draft')", id) > 0)
            throw new ApiException(409, "已有已提交财务记录，不能撤销应收确认");
        jdbc.update("UPDATE oa_finance_receivable SET status=?,revision=revision+1,update_time=CURRENT_TIMESTAMP WHERE id=?", confirm ? "confirmed" : "draft", id);
        history("receivable", id, confirm ? "确认应收" : "撤销确认", body);
    }

    @Transactional
    public Map<String, Object> save(String type, long id, Map<String, Object> body) {
        validateType(type, false);
        Map<String, Object> existing = id > 0 ? record(id, false) : Map.of();
        if (id > 0) {
            checkCustomer(id(existing.get("customerId"))); revision(existing, body); expect(existing, "draft", "rejected");
            if (!type.equals(existing.get("recordType"))) throw new ApiException(400, "不能更改记录类型");
        }
        Map<String, Object> source = "cost".equals(type) ? Map.of() : source(body, true);
        if (id > 0) { existing = record(id, true); revision(existing, body); expect(existing, "draft", "rejected"); }
        long customer = "cost".equals(type) ? positiveId(body.get("customerId")) : id(source.get("customerId"));
        checkCustomer(customer);
        long contractId = "cost".equals(type) ? id(body.get("contractId")) : id(source.get("contractId"));
        if ("cost".equals(type) && contractId > 0) {
            Map<String, Object> c = one("SELECT customer_id FROM oa_crm_contract WHERE id=?", contractId);
            if (id(c.get("customerId")) != customer) throw new ApiException(400, "成本合同与客户不匹配");
        }
        long job = id(body.get("jobId"));
        if (job > 0 && count("SELECT COUNT(*) FROM oa_recruit_job WHERE id=? AND customer_id=?", job, customer) == 0)
            throw new ApiException(400, "职位不属于所选客户");
        if (job > 0 && contractId > 0 && count("SELECT COUNT(*) FROM oa_recruit_job WHERE id=? AND contract_id IS NOT NULL AND contract_id<>?", job, contractId) > 0)
            throw new ApiException(400, "职位与所选合同不匹配");
        BigDecimal amount = positiveMoney(body.get("amount"));
        var context=financeContext(body,statementDetails(existing.get("contextJson")),source,type);
        if("receipt".equals(type)&&"2".equals(String.valueOf(context.get("bindingVersion")))) {
            var validation=new LinkedHashMap<String,Object>();validation.put("recordType","receipt");validation.put("amount",amount);validation.put("contextJson",sJson(context));
            String blocked=receiptSubmissionReason(validation,source,money(source.get("receiptReservedAmount")));
            if(!blocked.isEmpty())throw new ApiException(409,blocked);
        }
        String title = "invoice".equals(type) ? required(body.get("invoiceTitle"), 200, "发票抬头") : null;
        String category = "cost".equals(type) ? required(body.get("category"), 100, "成本类别") : null;
        String reason = Set.of("refund", "reversal", "writeoff").contains(type) ? required(body.get("reason"), 1000, "办理原因") : limited(body.get("reason"), 1000);
        Object[] fields = { customer, nullable(contractId), source.get("termKey"), source.get("receivableId"), nullable(job),
                limited(source.isEmpty()?body.get("projectName"):source.get("projectName"), 200), nullable(id(body.get("originalReceiptId"))), nullable(id(body.get("originalRecordId"))),
                amount, body.get("businessDate") == null || blank(text(body.get("businessDate"))) ? null : Date.valueOf(actualDay(body.get("businessDate"))),
                category, limited(body.get("payee"), 200), limited(body.get("channel"), 100), limited(body.get("referenceNo"), 100),
                title, limited(body.get("taxNo"), 100), reason, limited(body.get("remark"), 1000), attachments(body.get("attachment")) };
        if (id == 0) {
            String token = required(body.get("createToken"), 64, "提交标识");
            List<Map<String, Object>> duplicate = JdbcMaps.camelCase(jdbc.queryForList("SELECT * FROM oa_finance_record WHERE create_token=?", token));
            if (!duplicate.isEmpty()) {
                Map<String, Object> d = duplicate.get(0);
                if (id(d.get("createUserId")) != AuthContext.userId() || !type.equals(d.get("recordType"))) throw new ApiException(409, "提交标识已使用");
                return detail(id(d.get("id")));
            }
            if ("receipt".equals(type) && contractId > 0) validateContractReceiptDraft(source, amount, 0);
            List<Object> args = new ArrayList<>(Arrays.asList(fields)); args.add(type); args.add(token); args.add(AuthContext.username()); args.add(AuthContext.userId());
            id = insert("""
                    INSERT INTO oa_finance_record(customer_id,contract_id,term_key,receivable_id,job_id,project_name,
                    original_receipt_id,original_record_id,amount,business_date,category,payee,channel,reference_no,
                    invoice_title,tax_no,reason,remark,attachment,record_type,create_token,create_by,create_user_id)
                    VALUES(?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?)
                    """, args.toArray());
        } else {
            if ("receipt".equals(type) && contractId > 0) validateContractReceiptDraft(source, amount, id);
            List<Object> args = new ArrayList<>(Arrays.asList(fields)); args.add(id);
            jdbc.update("""
                    UPDATE oa_finance_record SET customer_id=?,contract_id=?,term_key=?,receivable_id=?,job_id=?,project_name=?,
                    original_receipt_id=?,original_record_id=?,amount=?,business_date=?,category=?,payee=?,channel=?,reference_no=?,
                    invoice_title=?,tax_no=?,reason=?,remark=?,attachment=?,status='draft',workflow_request_id=NULL,
                    revision=revision+1,update_time=CURRENT_TIMESTAMP WHERE id=?
                    """, args.toArray());
        }
        jdbc.update("UPDATE oa_finance_record SET context_json=? WHERE id=?",sJson(context),id);
        var audit=new LinkedHashMap<String,Object>(body);audit.putAll(context);history("record", id, "保存草稿", audit); return detail(id);
    }

    private Map<String,Object> financeContext(Map<String,Object> input,Map<String,Object> previous,Map<String,Object> source,String type) {
        var result=new LinkedHashMap<>(previous);
        if(Boolean.TRUE.equals(input.get("projectBillBinding")))result.put("bindingVersion",2);
        if(!source.isEmpty()) {
            result.put("projectId",id(source.get("projectId")));result.put("projectName",text(source.get("projectName")));
            result.put("serviceMonth",text(source.get("serviceMonth")));result.put("sourceKey",text(source.get("sourceKey")));
            result.put("statementId",Boolean.TRUE.equals(source.get("monthlySettlement"))?id(source.get("sourceId")):0);
        }
        if("invoice".equals(type)&&(input.containsKey("invoiceType")||result.containsKey("invoiceType")||"2".equals(String.valueOf(result.get("bindingVersion"))))) {
            String invoice=text(input.getOrDefault("invoiceType",result.get("invoiceType"))),tax=text(input.getOrDefault("taxMethod",result.get("taxMethod")));
            if(!Set.of("special","ordinary").contains(invoice)||!Set.of("general","difference","exempt").contains(tax))throw new ApiException(400,"请在开票申请选择实际发票类型和计税方式");
            Object rateValue=input.getOrDefault("taxRate",result.get("taxRate"));
            if(rateValue==null||blank(text(rateValue)))throw new ApiException(400,"请填写实际开票税率，免税填0");
            var rate=MonthlySettlementCalculator.nonnegative(rateValue,"实际开票税率");
            if(rate.compareTo(BigDecimal.valueOf(100))>0)throw new ApiException(400,"开票税率不能超过100%");
            result.put("invoiceType",invoice);result.put("taxMethod",tax);result.put("taxRate",rate);
        }
        return result;
    }

    /** Called exclusively through the generic button action service; freezes record and source, never trusts payload amounts. */
    @Transactional
    public void validateWorkflow(WorkflowActionContext ctx) {
        Map<String, Object> row = record(positiveId(ctx.payload().get("recordId")), false);
        String action = actionFor(text(row.get("recordType")));
        if (ctx.moduleId() != MODULE || !action.equals(ctx.actionCode()) || !("crm.finance." + action).equals(ctx.handlerKey()))
            throw new ApiException(400, "财务业务与流程按钮不匹配");
        if (ctx.requestId() == 0) {
            checkCustomer(id(row.get("customerId"))); lockSource(row); row = record(id(row.get("id")), true);
            revision(row, ctx.payload()); expect(row, "draft", "rejected"); validateAmount(row);
            if (Set.of("receipt", "cost", "reversal", "writeoff").contains(text(row.get("recordType"))))
                actualDay(row.get("businessDate"));
            if (Set.of("receipt", "cost", "reversal").contains(text(row.get("recordType")))) {
                if ("[]".equals(attachments(row.get("attachment"))))
                    throw new ApiException(400, "请先补充实际办理凭证，再提交确认");
            }
        } else {
            lockSource(row); row = record(id(row.get("id")), true); expect(row, "approving");
            if (id(row.get("workflowRequestId")) != ctx.requestId()) throw new ApiException(409, "审批与当前财务申请不一致");
        }
    }

    @Transactional
    public void submitted(WorkflowActionContext ctx) {
        validateWorkflow(new WorkflowActionContext(0, ctx.moduleId(), ctx.actionCode(), ctx.handlerKey(), ctx.config(), ctx.payload(), ctx.operatorId(), ctx.operatorName()));
        long id = positiveId(ctx.payload().get("recordId"));
        jdbc.update("UPDATE oa_finance_record SET status='approving',workflow_request_id=?,revision=revision+1,update_time=CURRENT_TIMESTAMP WHERE id=?", ctx.requestId(), id);
        Map<String, Object> row = detail(id);
        if (!"cost".equals(row.get("recordType"))) row.put("receivableTitle", source(row, false).get("title"));
        ctx.payload().clear(); ctx.payload().putAll(row); ctx.payload().put("recordId", id); ctx.payload().put("financeRecord", true);
        ctx.payload().put("title", "财务申请：" + row.get("customerName") + " / " + row.get("recordType") + " / " + row.get("amount"));
        history("record", id, "提交审批", Map.of("requestId", ctx.requestId()));
    }

    @Transactional
    public Object execute(WorkflowActionContext ctx) {
        validateWorkflow(ctx);
        long id = positiveId(ctx.payload().get("recordId")); Map<String, Object> row = record(id, true); validateAmount(row);
        String type = text(row.get("recordType"));
        if (Set.of("invoice", "refund").contains(type)) {
            jdbc.update("UPDATE oa_finance_record SET status='approved',revision=revision+1,update_time=CURRENT_TIMESTAMP WHERE id=?", id);
            history("record", id, ctx.requestId() > 0 ? "审批通过，等待实际办理" : "直接确认，等待实际办理", Map.of());
        } else settle(row, row, "财务确认");
        return Map.of("recordId", id, "status", record(id, false).get("status"));
    }

    @Transactional
    public void workflowRejected(WorkflowActionContext ctx, String status) {
        if (!"审批未通过".equals(status)) return;
        validateWorkflow(ctx); long id = positiveId(ctx.payload().get("recordId"));
        jdbc.update("UPDATE oa_finance_record SET status='rejected',revision=revision+1,update_time=CURRENT_TIMESTAMP WHERE id=?", id);
        history("record", id, "审批驳回", Map.of("requestId", ctx.requestId()));
    }

    @Transactional
    public void workflowWithdrawn(WorkflowActionContext ctx, String reason) {
        long id = positiveId(ctx.payload().get("recordId"));
        Map<String, Object> row = record(id, true);
        if (!"approving".equals(text(row.get("status"))) || id(row.get("workflowRequestId")) != ctx.requestId())
            throw new ApiException(409, "财务申请已变化，不能撤回");
        jdbc.update("UPDATE oa_finance_record SET status='draft',workflow_request_id=NULL,revision=revision+1,update_time=CURRENT_TIMESTAMP WHERE id=?", id);
        history("record", id, "撤回审批", Map.of("requestId", ctx.requestId(), "reason", reason));
    }

    public void validateDecision(WorkflowActionContext ctx, boolean pass, String comment, Long operator) {
        validateWorkflow(ctx);
        if (operator == null || (!WorkflowApprovalContext.active(operator) && !system.hasModuleAction(operator, MODULE, "approve"))) throw new ApiException(403, "审批人需要财务审批权限");
        Map<String, Object> row = record(positiveId(ctx.payload().get("recordId")), false);
        if (operator == id(row.get("createUserId")) && !WorkflowApprovalContext.allowsSelfApproval(operator)) throw new ApiException(403, "不能审批本人提交的财务申请");
        Map<String, Object> customer = one("SELECT owner_user_id FROM oa_merchant WHERE id=?", row.get("customerId"));
        if (!WorkflowApprovalContext.active(operator) && !access.canAccessOwner(operator, customer.get("ownerUserId"))) throw new ApiException(403, "无权审批该客户的财务申请");
        if (!pass && blank(comment)) throw new ApiException(400, "驳回时必须填写意见");
    }

    @Transactional
    public Map<String, Object> operate(long id, String action, Map<String, Object> body) {
        Map<String, Object> row = record(id, false); checkCustomer(id(row.get("customerId"))); lockSource(row);
        row = record(id, true); revision(row, body); String type = text(row.get("recordType"));
        switch (action) {
            case "issue", "pay" -> {
                if (!("issue".equals(action) && "invoice".equals(type)) && !("pay".equals(action) && "refund".equals(type)))
                    throw new ApiException(400, "办理动作不匹配");
                expect(row, "approved"); validateAmount(row); settle(row, body, "issue".equals(action) ? "登记实际开票" : "登记实际退款");
            }
            case "void" -> {
                lifecycle.execute("record",id,body);
            }
            default -> throw new ApiException(400, "财务操作无效");
        }
        return detail(id);
    }

    private void settle(Map<String, Object> row, Map<String, Object> body, String action) {
        long id = id(row.get("id")); String type = text(row.get("recordType"));
        LocalDate day = actualDay(body.get("businessDate")); String attachment = attachments(body.get("attachment"));
        if (Set.of("refund", "reversal").contains(type) && day.isBefore(day(original(row).get("businessDate"))))
            throw new ApiException(400, "退款或冲销日期不能早于原到账");
        if ("[]".equals(attachment) && Set.of("invoice", "receipt", "refund", "cost", "reversal").contains(type))
            throw new ApiException(400, "请上传实际办理凭证");
        String invoiceNo = "invoice".equals(type) ? required(body.get("invoiceNo"), 100, "发票号码") : null;
        if (invoiceNo != null && count("SELECT COUNT(*) FROM oa_finance_record WHERE invoice_no=? AND id<>?", invoiceNo, id) > 0)
            throw new ApiException(409, "发票号码已登记");
        Long receiptId = null;
        if (id(row.get("contractId")) > 0 && Set.of("receipt", "refund", "reversal").contains(type)) {
            BigDecimal amount = money(row.get("amount")); if (!"receipt".equals(type)) amount = amount.negate();
            receiptId = insert("INSERT INTO oa_crm_contract_receipt(contract_id,term_key,amount,receipt_date,remark,create_by) VALUES(?,?,?,?,?,?)",
                    row.get("contractId"), row.get("termKey"), amount, Date.valueOf(day), action + " #" + id + " " + text(row.get("reason")), AuthContext.username());
        }
        jdbc.update("""
                UPDATE oa_finance_record SET status='confirmed',business_date=?,attachment=?,invoice_no=?,
                reference_no=?,receipt_id=?,confirm_by=?,confirm_time=CURRENT_TIMESTAMP,revision=revision+1,update_time=CURRENT_TIMESTAMP WHERE id=?
                """, Date.valueOf(day), attachment, invoiceNo, limited(body.get("referenceNo"), 100), receiptId, AuthContext.username(), id);
        if("invoice".equals(type)) {
            var context=financeContext(body,statementDetails(row.get("contextJson")),Map.of(),type);
            jdbc.update("UPDATE oa_finance_record SET context_json=? WHERE id=?",sJson(context),id);
        }
        history("record", id, action, body); sync(row);
    }

    private void validateAmount(Map<String, Object> row) {
        String type = text(row.get("recordType"));
        if ("cost".equals(type)) return;
        Map<String, Object> source = source(row, false);
        if (!"confirmed".equals(source.get("status"))) throw new ApiException(409, "请先确认应收");
        BigDecimal amount = money(row.get("amount"));
        List<Map<String, Object>> others = rawRecords().stream().filter(d -> id(d.get("id")) != id(row.get("id")) && sameSource(row, d)).toList();
        BigDecimal used = BigDecimal.ZERO;
        if ("invoice".equals(type)) {
            for (Map<String, Object> d : others) if ("invoice".equals(d.get("recordType")) && RESERVED.contains(text(d.get("status")))) used = used.add(money(d.get("amount")));
            if (amount.add(used).compareTo(money(source.get("amount"))) > 0) throw new ApiException(409, "累计开票申请不能超过应收金额");
        } else if (Set.of("receipt", "writeoff").contains(type)) {
            for (Map<String, Object> d : others) if (Set.of("receipt", "writeoff").contains(text(d.get("recordType"))) && "approving".equals(d.get("status"))) used = used.add(money(d.get("amount")));
            String reason = receiptSubmissionReason(row, source, used);
            if (!reason.isEmpty()) throw new ApiException(409, reason);
        } else {
            Map<String, Object> original = original(row);
            for (Map<String, Object> d : others) if (Set.of("refund", "reversal").contains(text(d.get("recordType"))) && RESERVED.contains(text(d.get("status")))
                    && sameOriginal(row, d)) used = used.add(money(d.get("amount")));
            if (amount.add(used).compareTo(money(original.get("amount"))) > 0 || amount.compareTo(money(source.get("netReceivedAmount"))) > 0)
                throw new ApiException(409, "退款或冲销超过原到账可退金额");
            if (row.get("businessDate") != null && day(row.get("businessDate")).isBefore(day(original.get("businessDate")))) throw new ApiException(400, "退款或冲销日期不能早于原到账");
        }
    }

    public List<Map<String, Object>> receipts(Map<String, String> query) {
        Set<Long> customers = new HashSet<>();
        JdbcMaps.camelCase(jdbc.queryForList("SELECT id,owner_user_id FROM oa_merchant")).stream().filter(this::visible).forEach(c -> customers.add(id(c.get("id"))));
        List<Map<String, Object>> rows = new ArrayList<>(JdbcMaps.camelCase(jdbc.queryForList("""
                SELECT r.id,r.id AS original_receipt_id,r.create_time,r.contract_id,r.term_key,r.amount,r.receipt_date AS business_date,
                       c.customer_id,c.name AS contract_name,m.name AS customer_name FROM oa_crm_contract_receipt r
                JOIN oa_crm_contract c ON c.id=r.contract_id JOIN oa_merchant m ON m.id=c.customer_id WHERE r.amount>0 ORDER BY r.receipt_date DESC,r.id DESC
                """)));
        for (Map<String, Object> doc : rawRecords()) if ("receipt".equals(doc.get("recordType")) && "confirmed".equals(doc.get("status")) && id(doc.get("contractId")) == 0) {
            Map<String, Object> r = new LinkedHashMap<>(doc); r.put("originalRecordId", r.get("id")); rows.add(r);
        }
        return rows.stream().filter(r -> customers.contains(id(r.get("customerId"))))
                .filter(r -> matches(r, query, "businessDate"))
                .sorted(com.seal.oa.common.ListOrder.newestFirst("createTime")).toList();
    }

    private Map<String, Object> original(Map<String, Object> row) {
        Map<String, Object> original;
        if (id(row.get("contractId")) > 0) original = one("SELECT contract_id,term_key,amount,receipt_date AS business_date FROM oa_crm_contract_receipt WHERE id=? AND amount>0", positiveId(row.get("originalReceiptId")));
        else {
            original = record(positiveId(row.get("originalRecordId")), false);
            expect(original, "confirmed");
            if (!"receipt".equals(original.get("recordType"))) throw new ApiException(400, "必须关联原到账记录");
        }
        if (!sameSource(row, original)) throw new ApiException(400, "原到账与应收节点不一致");
        return original;
    }

    private boolean sameOriginal(Map<String, Object> a, Map<String, Object> b) {
        return id(a.get("originalReceiptId")) > 0 ? id(a.get("originalReceiptId")) == id(b.get("originalReceiptId"))
                : id(a.get("originalRecordId")) > 0 && id(a.get("originalRecordId")) == id(b.get("originalRecordId"));
    }

    private Map<String, Object> source(Map<String, Object> row, boolean lock) {
        if (lock) lockSource(row);
        long contract = id(row.get("contractId")), manual = id(row.get("receivableId"));
        if ((contract > 0) == (manual > 0)) throw new ApiException(400, "请选择一个明确的应收节点");
        return ledgerRows(Map.of()).stream().filter(r -> sameSource(r, row)).findFirst().orElseThrow(() -> new ApiException(404, "应收节点不存在或不在数据范围内"));
    }

    private void lockSource(Map<String, Object> row) {
        if (id(row.get("contractId")) > 0) one("SELECT id FROM oa_crm_contract WHERE id=? FOR UPDATE", row.get("contractId"));
        else if (id(row.get("receivableId")) > 0) manual(id(row.get("receivableId")), true);
        else if (!"cost".equals(row.get("recordType"))) throw new ApiException(400, "请选择应收节点");
    }

    private void sync(Map<String, Object> row) {
        if (id(row.get("contractId")) > 0) {
            // A refund after close reopens the contract when its receivable is no longer settled.
            if (Set.of("refund", "reversal").contains(text(row.get("recordType"))))
                jdbc.update("UPDATE oa_crm_contract SET status=CASE WHEN EXISTS (SELECT 1 FROM oa_crm_contract_history h WHERE h.contract_id=oa_crm_contract.id AND h.action='terminate') THEN 'terminated' ELSE 'active' END,deleted=0,revision=revision+1,update_time=CURRENT_TIMESTAMP WHERE id=? AND status='completed'", row.get("contractId"));
            contracts.syncCustomer(id(row.get("customerId")));
        }
        Map<String, Object> source = "cost".equals(row.get("recordType")) ? Map.of() : source(row, false);
        if (!source.isEmpty() && money(source.get("outstandingAmount")).signum() <= 0) {
            if (id(row.get("contractId")) > 0) {
                String task = "crm-contract-" + row.get("contractId") + "-fee-" + row.get("termKey");
                jdbc.update("UPDATE oa_todo SET status='done' WHERE business_type='crmRisk' AND task_id=?", task);
            }
            closeSettledCollections(source);
        }
    }

    private void closeSettledCollections(Map<String, Object> source) {
        String where = id(source.get("contractId")) > 0
                ? "contract_id=? AND term_key=?" : "receivable_id=?";
        Object[] args = id(source.get("contractId")) > 0
                ? new Object[] {source.get("contractId"), source.get("termKey")}
                : new Object[] {source.get("receivableId")};
        List<Map<String, Object>> open = JdbcMaps.camelCase(jdbc.queryForList(
                "SELECT id,content FROM oa_finance_collection WHERE status='open' AND " + where, args));
        for (Map<String, Object> collection : open) {
            long collectionId = id(collection.get("id"));
            jdbc.update("UPDATE oa_finance_collection SET status='closed',content='应收已结清，系统自动关闭催收任务' WHERE id=?", collectionId);
            history("collection", collectionId, "应收结清自动关闭", Map.of("previousContent", text(collection.get("content"))));
        }
    }

    public Map<String, Object> report(Map<String, String> query) {
        List<Map<String, Object>> ledger = ledgerRows(query).stream().filter(r -> "confirmed".equals(r.get("status"))).toList();
        Map<Long, Map<String, Object>> grouped = new LinkedHashMap<>();
        for (Map<String, Object> row : ledger) {
            Map<String, Object> g = grouped.computeIfAbsent(id(row.get("customerId")), ignored -> {
                Map<String, Object> m = new LinkedHashMap<>(); m.put("customerId", row.get("customerId")); m.put("customerName", row.get("customerName"));m.put("createTime",row.get("customerCreateTime")); return m;
            });
            for (String key : List.of("receivableAmount", "netReceivedAmount", "refundedAmount", "invoicedAmount", "outstandingAmount", "writeoffAmount")) add(g, key, money(row.get(key)));
        }
        for (Map<String, Object> doc : filteredRecords("cost", query)) if ("confirmed".equals(doc.get("status"))) {
            Map<String, Object> g = grouped.computeIfAbsent(id(doc.get("customerId")), ignored -> new LinkedHashMap<>(Map.of("customerId", doc.get("customerId"), "customerName", doc.get("customerName"))));
            g.put("createTime",doc.get("customerCreateTime"));
            add(g, "costAmount", money(doc.get("amount")));
        }
        List<Map<String, Object>> ages = new ArrayList<>();
        for (String bucket : List.of("未到期", "1–30天", "31–60天", "61–90天", "90天以上")) ages.add(new LinkedHashMap<>(Map.of("bucket", bucket, "amount", BigDecimal.ZERO)));
        for (Map<String, Object> row : ledger) if (money(row.get("outstandingAmount")).signum() > 0) {
            long days = id(row.get("overdueDays")); int index = days == 0 ? 0 : days <= 30 ? 1 : days <= 60 ? 2 : days <= 90 ? 3 : 4;
            add(ages.get(index), "amount", money(row.get("outstandingAmount")));
        }
        Map<String, Object> summary = new LinkedHashMap<>();
        grouped.values().forEach(g -> {
            g.put("cashContribution", money(g.get("netReceivedAmount")).subtract(money(g.get("costAmount"))));
            for (String key : List.of("receivableAmount", "netReceivedAmount", "refundedAmount", "invoicedAmount", "outstandingAmount", "writeoffAmount", "costAmount", "cashContribution")) add(summary, key, money(g.get(key)));
        });
        return Map.of("summary", summary, "rows", grouped.values().stream().sorted(com.seal.oa.common.ListOrder.newestFirst("createTime")
                .thenComparing(Comparator.comparingLong((Map<String,Object> r)->id(r.get("customerId"))).reversed())).toList(), "aging", ages,
                "basis", "应收/账龄按到期日筛选，成本按发生日筛选；净回款含退款和到账冲销；核销不计现金。现金贡献=净回款-直接成本，非会计利润。期间资金明细请按实际办理日导出。");
    }

    public List<Map<String,Object>> exportRows(String type, Map<String,String> query) {
        List<Map<String,Object>> rows = switch (type) {
            case "ledger" -> ledgerRows(query);
            case "receivable" -> manualRows(query);
            case "collections" -> collections(query);
            case "receipts" -> receipts(query);
            case "statements" -> monthlyStatementRows(query);
            case "reconcile" -> new ArrayList<>((List<Map<String,Object>>) report(query).get("rows"));
            case "invoice", "receipt", "refund", "cost", "adjustment", "all" -> filteredRecords(type,query);
            default -> throw new ApiException(400,"财务导出类型无效");
        };
        if (rows.size() > 5000) throw new ApiException(400,"每次最多导出5000条，请缩小筛选范围");
        return rows;
    }

    public List<Map<String, Object>> collections(Map<String, String> query) {
        List<Map<String,Object>> rows = JdbcMaps.camelCase(jdbc.queryForList("""
                SELECT l.*,m.name AS customer_name,m.owner_user_id AS customer_owner_user_id,u.nick_name AS owner_name
                FROM oa_finance_collection l JOIN oa_merchant m ON m.id=l.customer_id
                LEFT JOIN sys_user u ON u.user_id=l.owner_user_id ORDER BY l.create_time DESC,l.id DESC
                """)).stream().filter(r -> access.canAccessOwner(AuthContext.userId(), r.get("customerOwnerUserId")))
                .filter(r -> matches(r, query, "nextDate")).toList();
        for (Map<String,Object> row : rows) {
            Map<String,Object> balance = ledgerRows(Map.of()).stream().filter(s -> sameSource(row,s)).findFirst().orElse(Map.of());
            row.put("outstandingAmount", balance.getOrDefault("outstandingAmount", BigDecimal.ZERO));
            row.put("history", JdbcMaps.camelCase(jdbc.queryForList("SELECT * FROM oa_finance_history WHERE entity_type='collection' AND entity_id=? ORDER BY id DESC", row.get("id"))));
        }
        return rows;
    }

    @Transactional
    public void collect(Map<String, Object> body) {
        Map<String, Object> source = source(body, true); checkCustomer(id(source.get("customerId")));
        long owner = positiveId(body.get("ownerUserId"));
        if (count("SELECT COUNT(*) FROM sys_user u WHERE user_id=? AND status='0' AND del_flag='0' AND " + com.seal.oa.system.MemberIdentity.internalCondition("u"), owner) == 0) throw new ApiException(400, "请选择在职催收负责人");
        String content = required(body.get("content"), 2000, "催收内容");
        boolean close = Boolean.TRUE.equals(body.get("close"));
        if (close) required(body.get("reason"), 1000, "关闭原因");
        if (!close && !"confirmed".equals(source.get("status")))
            throw new ApiException(409, "请先确认应收，再登记催收计划");
        if (!close && money(source.get("outstandingAmount")).signum() <= 0)
            throw new ApiException(409, "当前应收已结清，不能新增催收任务");
        LocalDate next = close ? null : day(body.get("nextDate"));
        if (next != null && next.isBefore(today())) throw new ApiException(400, "下次催收日期不能早于今天");
        long existing = id(body.get("collectionId"));
        if (existing > 0) {
            Map<String,Object> old = one("SELECT * FROM oa_finance_collection WHERE id=? FOR UPDATE", existing);
            checkCustomer(id(old.get("customerId")));
            if (!sameSource(old, source)) throw new ApiException(409,"催收记录关联的应收已变更");
            if (!"open".equals(old.get("status"))) throw new ApiException(409,"该催收任务已关闭");
            if (close) jdbc.update("UPDATE oa_finance_collection SET status='closed',content=? WHERE id=?",content,existing);
            else jdbc.update("UPDATE oa_finance_collection SET owner_user_id=?,next_date=?,content=? WHERE id=?",owner,Date.valueOf(next),content,existing);
            history("collection",existing,close?"关闭催收":"更新催收计划",body);
            return;
        }
        if (close) throw new ApiException(400,"关闭任务时请关联现有催收任务");
        long id = insert("INSERT INTO oa_finance_collection(customer_id,contract_id,term_key,receivable_id,owner_user_id,next_date,content,status,create_by) VALUES(?,?,?,?,?,?,?,?,?)",
                source.get("customerId"), source.get("contractId"), source.get("termKey"), source.get("receivableId"), owner,
                Date.valueOf(next), content, "open", AuthContext.username());
        if (id(source.get("contractId")) > 0) {
            String task = "crm-contract-" + source.get("contractId") + "-fee-" + source.get("termKey");
            jdbc.update("INSERT INTO oa_crm_contract_reminder_log(contract_id,task_id,content,create_by) VALUES(?,?,?,?)", source.get("contractId"), task, content, AuthContext.username());
        }
        history("collection", id, "登记催收计划", body);
    }

    @Transactional
    public Map<String, Object> registerFromContract(long contractId, Map<String, Object> body) {
        one("SELECT id FROM oa_crm_contract WHERE id=? FOR UPDATE", contractId);
        Map<String, Object> contract = contracts.detail(contractId);
        checkCustomer(id(contract.get("customerId")));
        if(id(contract.get("deleted"))>0)throw new ApiException(409,"合同已删除，不能新增回款申请");
        if(Boolean.TRUE.equals(contract.get("lifecyclePending")))throw new ApiException(409,"合同作废或终止正在审批，请先处理当前申请");
        if ("completed".equals(contract.get("status"))) throw new ApiException(409, "已结案合同不能继续登记回款申请");
        String key = required(body.get("termKey"), 64, "收费节点");
        BigDecimal amount = positiveMoney(body.get("amount"));
        Map<String,Object> source = source(Map.of("contractId", contractId, "termKey", key), false);
        validateContractReceiptDraft(source, amount, 0);
        long id = insert("""
                INSERT INTO oa_finance_record(record_type,customer_id,contract_id,term_key,amount,business_date,channel,
                reference_no,remark,status,create_token,create_by,create_user_id)
                VALUES('receipt',?,?,?,?,?,?,?,?,'draft',?,?,?)
                """, contract.get("customerId"), contractId, key, amount, Date.valueOf(actualDay(body.get("receiptDate"))),
                limited(body.get("channel"),100), limited(body.get("referenceNo"),100), limited(body.get("remark"),1000),
                UUID.randomUUID().toString(), AuthContext.username(), AuthContext.userId());
        history("record", id, "合同详情登记回款申请草稿", body);
        return detail(id);
    }

    /** Both contract and finance entry points hold the same contract lock before creating a draft. */
    private void validateContractReceiptDraft(Map<String, Object> source, BigDecimal amount, long currentId) {
        if (money(source.get("outstandingAmount")).signum() <= 0) throw new ApiException(409, "该收费节点已收齐，无需重复登记回款");
        if (id(source.get("contractDeleted")) > 0 || "completed".equals(source.get("contractStatus")))
            throw new ApiException(409, "该合同已删除或结案，不能新增回款申请");
        var pending = jdbc.queryForList("SELECT id,status FROM oa_finance_record WHERE contract_id=? AND term_key=? AND record_type='receipt' AND status IN ('draft','rejected','approving','approved') AND id<>? ORDER BY id LIMIT 1",
                source.get("contractId"), source.get("termKey"), currentId);
        if (!pending.isEmpty()) throw new ApiException(409, "该收费节点已有待处理回款申请 #" + pending.get(0).get("id") + "，请到回款登记继续处理或作废，不能重复登记");
        if (amount.compareTo(money(source.get("receiptAvailable"))) > 0) throw new ApiException(409, "回款金额超过当前可登记金额，请刷新核对余额及待审申请");
    }

    private Map<String, Object> checkCustomer(long id) {
        Map<String, Object> c = one("SELECT id,tenant_id,owner_user_id,status,public_pool FROM oa_merchant WHERE id=?", id);
        if (!visible(c)) throw new ApiException(403, "无权访问该客户的财务数据");
        return c;
    }
    private boolean visible(Map<String, Object> row) {
        return WorkflowApprovalContext.active(AuthContext.userId()) || access.canAccessRow(AuthContext.userId(), row, "ownerUserId");
    }
    private Map<String, Object> manual(long id, boolean lock) { return one("SELECT * FROM oa_finance_receivable WHERE id=?" + (lock ? " FOR UPDATE" : ""), id); }
    private Map<String, Object> record(long id, boolean lock) { return one("SELECT * FROM oa_finance_record WHERE id=?" + (lock ? " FOR UPDATE" : ""), id); }
    private Map<String, Object> one(String sql, Object... args) {
        List<Map<String, Object>> rows = JdbcMaps.camelCase(jdbc.queryForList(sql, args));
        if (rows.isEmpty()) throw new ApiException(404, "财务关联记录不存在"); return rows.get(0);
    }
    private long insert(String sql, Object... args) {
        GeneratedKeyHolder key = new GeneratedKeyHolder();
        jdbc.update(c -> { PreparedStatement s = c.prepareStatement(sql, new String[]{"id"}); for (int i=0;i<args.length;i++) s.setObject(i+1,args[i]); return s; }, key);
        long createdId=JdbcGeneratedKeys.requireLong(key, "id", "财务记录保存失败：未返回记录编号");
        var target=java.util.regex.Pattern.compile("(?is)\\s*INSERT\\s+INTO\\s+([a-z_]+)").matcher(sql);
        if(target.find())recordDeletion.captureCreator(target.group(1).toLowerCase(java.util.Locale.ROOT),createdId,AuthContext.userId());
        return createdId;
    }
    private void history(String type, long id, String action, Object content) {
        try { jdbc.update("INSERT INTO oa_finance_history(entity_type,entity_id,action,content,create_by) VALUES(?,?,?,?,?)", type, id, action, mapper.writeValueAsString(content), AuthContext.username()); }
        catch (com.fasterxml.jackson.core.JsonProcessingException e) { throw new ApiException(400, "财务记录格式无效"); }
    }
    private List<Map<String, Object>> readTerms(Object snapshot) {
        try { Map<String, Object> m = mapper.readValue(text(snapshot), new TypeReference<>(){}); return mapper.convertValue(m.get("feeTerms"), new TypeReference<List<Map<String, Object>>>(){}); }
        catch (Exception e) { throw new ApiException(409, "生效合同收费快照损坏，请先修复合同"); }
    }
    private Map<String,Object> readSnapshot(Object snapshot) {
        try { return mapper.readValue(text(snapshot), new TypeReference<>(){}); }
        catch (Exception e) { throw new ApiException(409, "生效合同快照损坏，请先修复合同"); }
    }
    private boolean sameSource(Map<String, Object> a, Map<String, Object> b) {
        return id(a.get("contractId")) > 0 ? id(a.get("contractId")) == id(b.get("contractId")) && text(a.get("termKey")).equals(text(b.get("termKey")))
                : id(a.get("receivableId")) > 0 && id(a.get("receivableId")) == id(b.get("receivableId"));
    }
    private boolean matches(Map<String, Object> r, Map<String, String> q, String dateKey) {
        if (!blank(q.get("customerId")) && id(q.get("customerId")) != id(r.get("customerId"))) return false;
        if (!blank(q.get("contractId")) && id(q.get("contractId")) != id(r.get("contractId"))) return false;
        if (!blank(q.get("termKey")) && !q.get("termKey").equals(r.get("termKey"))) return false;
        if (!blank(q.get("status")) && !q.get("status").equals(r.get("status"))) return false;
        if (!blank(q.get("keyword")) && !(text(r.get("customerName")) + text(r.get("contractName")) + text(r.get("contractCode")) + text(r.get("title")) + text(r.get("invoiceNo")) + text(r.get("referenceNo")) + text(r.get("content")) + text(r.get("reason")) + text(r.get("remark"))).toLowerCase(Locale.ROOT).contains(q.get("keyword").trim().toLowerCase(Locale.ROOT))) return false;
        if (!blank(q.get("startDate")) && (r.get(dateKey) == null || day(r.get(dateKey)).isBefore(day(q.get("startDate"))))) return false;
        return blank(q.get("endDate")) || r.get(dateKey) != null && !day(r.get(dateKey)).isAfter(day(q.get("endDate")));
    }
    private Map<String, Object> page(List<Map<String, Object>> rows, Map<String, String> q) {
        long page = Math.max(1,id(q.get("pageNum"))); int size = (int)Math.max(1,Math.min(200,id(q.getOrDefault("pageSize","20")))) ;
        int from=(int)Math.min((page-1)*size,rows.size()); return new LinkedHashMap<>(Map.of("rows", rows.subList(from,Math.min(from+size,rows.size())),"total",rows.size()));
    }
    public static String actionFor(String type) { return switch(type) { case "invoice" -> "invoice_submit"; case "receipt" -> "receipt_confirm"; case "refund" -> "refund_submit"; case "cost" -> "cost_confirm"; case "writeoff", "reversal" -> "adjust_confirm"; default -> throw new ApiException(400,"财务类型无效"); }; }
    private void validateType(String type, boolean read) { if (!TYPES.contains(type) && !(read && Set.of("all","adjustment").contains(type))) throw new ApiException(400,"财务记录类型无效"); }
    private void revision(Map<String,Object> row, Map<String,Object> body) { if (!body.containsKey("revision") || id(body.get("revision")) != id(row.get("revision"))) throw new ApiException(409,"记录已变更，请刷新后重试"); }
    private void expect(Map<String,Object> row, String... states) { if (!Arrays.asList(states).contains(text(row.get("status")))) throw new ApiException(409,"当前状态不允许此操作，请刷新"); }
    private BigDecimal sum(String sql, Object... args) { BigDecimal v=jdbc.queryForObject(sql,BigDecimal.class,args);return v==null?BigDecimal.ZERO:v; }
    private long count(String sql, Object... args) { Long v=jdbc.queryForObject(sql,Long.class,args);return v==null?0:v; }
    private void add(Map<String,Object> row,String key,BigDecimal amount) { row.put(key,money(row.get(key)).add(amount)); }
    private BigDecimal money(Object v) { return v==null?BigDecimal.ZERO:new BigDecimal(text(v)); }
    private BigDecimal positiveMoney(Object v) { try { BigDecimal n=new BigDecimal(text(v)).setScale(2, java.math.RoundingMode.UNNECESSARY); if(n.signum()<=0 || n.precision()>18) throw new IllegalArgumentException(); return n; } catch(Exception e) { throw new ApiException(400,"金额必须大于0且最多两位小数"); } }
    private LocalDate today() { return LocalDate.now(ZONE); }
    private LocalDate actualDay(Object v) { LocalDate d=day(v); if(d.isAfter(today()))throw new ApiException(400,"实际办理日期不能晚于今天");return d; }
    private LocalDate day(Object v) { try {return v instanceof Date d?d.toLocalDate():LocalDate.parse(text(v));}catch(Exception e){throw new ApiException(400,"请填写有效日期（YYYY-MM-DD）");} }
    private long positiveId(Object v) {long n=id(v);if(n<=0)throw new ApiException(400,"关联编号无效");return n;}
    private long id(Object v) {try{return Long.parseLong(text(v));}catch(Exception e){return 0;}}
    private Long nullable(long v) {return v>0?v:null;}
    private String text(Object v) {return v==null?"":String.valueOf(v);}
    private boolean blank(String v) {return v==null||v.isBlank();}
    private String required(Object v,int max,String name) {String s=limited(v,max);if(s.isBlank())throw new ApiException(400,name+"不能为空");return s;}
    private String limited(Object v,int max) {String s=text(v).trim();if(s.length()>max)throw new ApiException(400,"字段长度超过"+max);return s;}
    private String attachments(Object v) {
        if(v==null||blank(text(v)))return "[]";
        try { List<Map<String,Object>> files=mapper.readValue(text(v), new TypeReference<>(){}); if(files.size()>20)throw new IllegalArgumentException();
            for(Map<String,Object> f:files) {String path=text(f.get("fileName"));if(!path.startsWith("/profile/")||path.contains(".."))throw new IllegalArgumentException();}
            return mapper.writeValueAsString(files);
        }catch(Exception e){throw new ApiException(400,"附件格式无效，请使用系统上传凭证");}
    }
}
