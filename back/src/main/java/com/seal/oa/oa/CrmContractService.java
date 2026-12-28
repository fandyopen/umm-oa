package com.seal.oa.oa;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.seal.oa.auth.AuthContext;
import com.seal.oa.common.ApiException;
import com.seal.oa.common.JdbcGeneratedKeys;
import com.seal.oa.common.JdbcMaps;
import com.seal.oa.system.DataScopeService;
import com.seal.oa.system.SystemService;
import com.seal.oa.lowcode.ModuleFlowBindingService;
import com.seal.oa.workflow.WorkflowApprovalContext;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.support.GeneratedKeyHolder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.sql.Date;
import java.sql.PreparedStatement;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

@Service
public class CrmContractService {
    @org.springframework.beans.factory.annotation.Autowired private ContractRelationshipService contractRelationships;
    @org.springframework.beans.factory.annotation.Autowired private org.springframework.beans.factory.ObjectProvider<PersonalWorkspaceService> personalWorkspace;
    @org.springframework.beans.factory.annotation.Autowired @org.springframework.context.annotation.Lazy
    private com.seal.oa.system.BusinessRecordDeletionService recordDeletion;
    private final JdbcTemplate jdbc;
    private final ObjectMapper mapper;
    private final DataScopeService scopes;
    private final SystemService system;
    private final ModuleFlowBindingService bindings;
    private final ParityRecordService parityRecords;
    private final CustomerAccessService customerAccess;
    private final ContractServiceConfiguration serviceConfiguration;
    private final com.seal.oa.delivery.ContractDeliveryProjectService deliveryProjects;
    private static final ZoneId ZONE = ZoneId.of("Asia/Shanghai");
    private static final String SELECT = """
            SELECT c.*, m.name AS customer_name, m.owner_user_id, m.owner_user_name,
                   m.public_pool, m.status AS customer_status, u.dept_id AS owner_dept_id,
                   approver.nick_name AS approval_user_name,
                   (SELECT d.dict_label FROM sys_dict_data d WHERE d.dict_type='crm_contract_service_type'
                    AND d.dict_value=c.service_type LIMIT 1) AS service_type_label
            FROM oa_crm_contract c JOIN oa_merchant m ON m.id = c.customer_id
            LEFT JOIN sys_user u ON u.user_id = m.owner_user_id
            LEFT JOIN sys_user approver ON approver.user_id = c.approval_user_id
            """;

    public CrmContractService(JdbcTemplate jdbc, ObjectMapper mapper, DataScopeService scopes, SystemService system,
                              ModuleFlowBindingService bindings, ParityRecordService parityRecords, CustomerAccessService customerAccess,
                              com.seal.oa.delivery.ContractDeliveryProjectService deliveryProjects,ContractServiceConfiguration serviceConfiguration) {
        this.jdbc = jdbc;
        this.mapper = mapper;
        this.scopes = scopes;
        this.system = system;
        this.bindings = bindings;
        this.parityRecords = parityRecords;
        this.customerAccess = customerAccess;
        this.deliveryProjects = deliveryProjects;
        this.serviceConfiguration=serviceConfiguration;
    }

    public List<Map<String, Object>> list(Map<String, String> query) {
        String relation=text(query.getOrDefault("contractRelation","owner"));if(!Set.of("owner","owner_or_creator","portfolio").contains(relation))throw new ApiException(400,"合同关联范围无效");
        long owner=number(query.get("ownerUserId"));if(query.containsKey("ownerUserId")&&!blank(query.get("ownerUserId"))&&owner<=0)throw new ApiException(400,"负责人编号无效");
        String account=owner>0?contractRelationships.username(owner):"";
        Set<Long> portfolio=Set.of();if(relation.equals("portfolio")){
            if(owner!=AuthContext.userId())throw new ApiException(403,"我的看板仅支持本人关联合同范围");
            var filters=new LinkedHashMap<String,String>();for(String key:List.of("keyword","customerId","contractId","role","recruitmentRequired")){String value=query.get("portfolio"+Character.toUpperCase(key.charAt(0))+key.substring(1));if(value!=null)filters.put(key,value);}
            portfolio=personalWorkspace.getObject().contractScope(query.getOrDefault("portfolioPerspective","customer"),filters);
        }
        final Set<Long> linked=portfolio;
        return rows().stream().filter(this::visible)
                .filter(row->relation.equals("portfolio")?linked.contains(number(row.get("id"))):owner==0||number(row.get("ownerUserId"))==owner||relation.equals("owner_or_creator")&&contractRelationships.createdBy(row,owner,account))
                .filter(row -> "true".equalsIgnoreCase(query.get("includeDeleted")) || number(row.get("deleted"))==0)
                .filter(row -> blank(query.get("customerId")) || text(row.get("customerId")).equals(query.get("customerId")))
                .filter(row -> blank(query.get("status")) || text(row.get("status")).equals(query.get("status")))
                .filter(row -> blank(query.get("keyword")) || (text(row.get("name")) + text(row.get("code"))
                        + text(row.get("customerName"))).toLowerCase().contains(query.get("keyword").trim().toLowerCase()))
                .map(this::decorate).toList();
    }
    public List<Map<String,Object>> responsiblePeople(){return contractRelationships.people(rows().stream().filter(this::visible).toList());}
    public Set<Long> readableContractIds(Set<Long> candidates){
        if(candidates.isEmpty())return Set.of();
        var result=new HashSet<Long>();
        rows().stream().filter(row->candidates.contains(number(row.get("id")))).filter(this::visible).forEach(row->result.add(number(row.get("id"))));
        return result;
    }

    public List<Map<String,Object>> settlementOptions() {
        return rows().stream().filter(this::visible).filter(r->number(r.get("deleted"))==0&&!Set.of("void","terminated","completed").contains(text(r.get("status"))))
                .map(row -> {
                    boolean signed=number(row.get("effectiveVersion"))>0; Map<String,Object> basis=signed?effective(row):row;
                    Map<String,Object> item=new LinkedHashMap<>();
                    for(String key:List.of("id","code","name","customerId","customerName"))item.put(key,row.get(key));
                    item.put("serviceType",row.get("serviceType"));item.put("serviceTypeLabel",serviceTypeLabel(text(row.get("serviceType"))));
                    item.put("basisVersion",signed?row.get("effectiveVersion"):row.get("versionNo"));item.put("signed",signed);
                    item.put("settlementTemplate",serviceConfiguration.template(number(row.get("id")),signed?number(row.get("effectiveVersion")):0,basis.get("settlementTemplate")));item.put("billingMode",basis.get("billingMode"));
                    item.put("remark",basis.get("remark"));
                    Object rule=basis.get("serviceFeeRule");item.put("serviceFeeRule",rule);
                    item.put("serviceConfig",ContractServiceFeeRule.settlementConfig(rule,signed?readMap(basis.get("serviceConfig")):serviceConfiguration.config(number(row.get("id")),0,readMap(row.get("serviceConfigJson")))));
                    return item;
                }).toList();
    }

    public Map<String, Object> detail(long id) {
        Map<String, Object> row = require(id, false);
        decorate(row);
        row.put("effectiveTerms", row.get("effectiveFeeTerms"));
        row.put("versions", versions(id));
        row.put("workflow", workflow(id));
        row.put("signingWorkflow", signingWorkflow(id));
        row.put("signApprovalEnabled", !bindings.activeDesign(1L, 341201L, "sign").isEmpty());
        var submit = bindings.activeDesign(1L, 341201L, "submit");
        row.put("submitAutoPass", !submit.isEmpty() && com.seal.oa.workflow.WorkflowHandlingForm.startEndOnly(
                com.seal.oa.workflow.WorkflowHandlingForm.withDefaultNodes(readMap(submit.get("process_data")))));
        row.put("reminders", reminders(true).stream().filter(item -> number(item.get("contractId")) == id).toList());
        row.put("receipts", JdbcMaps.camelCase(jdbc.queryForList(
                "SELECT * FROM oa_crm_contract_receipt WHERE contract_id = ? ORDER BY receipt_date DESC, id DESC", id)));
        row.put("operationHistory", JdbcMaps.camelCase(jdbc.queryForList("SELECT * FROM oa_crm_contract_history WHERE contract_id=? ORDER BY id DESC",id)));
        row.put("lifecycleHistory",JdbcMaps.camelCase(jdbc.queryForList("SELECT id AS request_id,process_instance_id AS instance_id,process_task_name AS task_name,status,action_code,payload_json FROM oa_workflow_request WHERE module_id=341201 AND handler_key IN ('crm.contract.void','crm.contract.terminate') ORDER BY id DESC"))
                .stream().filter(r -> number(readMap(r.get("payloadJson")).get("contractId"))==id).map(r -> {
                    r.remove("payloadJson");
                    r.put("history",JdbcMaps.camelCase(jdbc.queryForList("SELECT id AS task_id,task_name,assignee_name,status,complete_time FROM oa_process_task WHERE instance_id=? ORDER BY create_time,id",r.get("instanceId"))));
                    return r;
                }).toList());
        row.put("reminderLogs", JdbcMaps.camelCase(jdbc.queryForList(
                "SELECT * FROM oa_crm_contract_reminder_log WHERE contract_id = ? ORDER BY id DESC", id)));
        return row;
    }

    public List<Map<String, Object>> versions(long id) {
        require(id, false);
        List<Map<String, Object>> result = JdbcMaps.camelCase(jdbc.queryForList("""
                SELECT v.*, submitter.nick_name AS submit_user_name, approver.nick_name AS approval_user_name
                FROM oa_crm_contract_version v
                LEFT JOIN sys_user submitter ON submitter.user_id = v.submit_user_id
                LEFT JOIN sys_user approver ON approver.user_id = v.approval_user_id
                WHERE v.contract_id = ? ORDER BY v.version_no DESC
                """, id));
        result.forEach(row -> {
            Map<String, Object> snapshot = readMap(row.remove("snapshotJson"));
            snapshot.put("serviceTypeLabel", serviceTypeLabel(text(snapshot.get("serviceType"))));
            row.put("snapshot", snapshot);
            row.put("workflow", workflowInfo(snapshot, true));
            row.put("signingWorkflow", workflowInfo(snapshot, true, "signWorkflowRequestId", "sign"));
            row.put("signingHistory", signingRequestIds(snapshot).stream().map(requestId ->
                    workflowInfo(Map.of("signWorkflowRequestId", requestId), true, "signWorkflowRequestId", "sign")).toList());
        });
        return result;
    }

    public List<Map<String, Object>> customerOptions(String name) {
        return JdbcMaps.camelCase(jdbc.queryForList("""
                SELECT m.id, m.tenant_id, m.name, m.owner_user_id, m.owner_user_name, u.dept_id AS owner_dept_id
                FROM oa_merchant m LEFT JOIN sys_user u ON u.user_id = m.owner_user_id
                WHERE m.status = '0' AND m.public_pool = '0' AND m.owner_user_id IS NOT NULL
                AND LOWER(m.name) LIKE ? ORDER BY m.name
                """, "%" + text(name).toLowerCase() + "%")).stream().filter(this::customerVisible).toList();
    }

    public Map<String, Object> summary(List<Map<String, Object>> rows) {
        BigDecimal amount = rows.stream().map(row -> money(row.get("effectiveAmount"))).reduce(BigDecimal.ZERO, BigDecimal::add);
        BigDecimal received = rows.stream().map(row -> money(row.get("receivedAmount"))).reduce(BigDecimal.ZERO, BigDecimal::add);
        return Map.of("effectiveAmount", amount, "receivedAmount", received, "outstandingAmount", amount.subtract(received));
    }

    @Transactional
    public Map<String, Object> create(Map<String, Object> body) {
        jdbc.queryForList("SELECT dict_id FROM sys_dict_type WHERE dict_type=? FOR UPDATE",ContractServiceType.DICT_TYPE);
        Map<String, Object> customer = customer(number(body.get("customerId")));
        Map<String, Object> fields = validate(body);
        long parentId = number(body.get("parentContractId"));
        if (parentId > 0) {
            Map<String, Object> parent = require(parentId, false);
            if (number(parent.get("deleted"))!=0 || number(parent.get("customerId")) != number(customer.get("id")) || number(parent.get("effectiveVersion")) == 0) {
                throw new ApiException(400, "续约必须关联同一客户的已生效合同");
            }
        }
        String code = text(body.get("code")).trim();
        if (blank(code)) code = "HT-" + LocalDate.now(ZONE).toString().replace("-", "") + "-" + UUID.randomUUID().toString().substring(0, 8).toUpperCase();
        if (code.length() > 80 || jdbc.queryForObject("SELECT COUNT(*) FROM oa_crm_contract WHERE code = ?", Long.class, code) > 0) {
            throw new ApiException(409, "合同编号已存在或长度超过80字");
        }
        long opportunityId = number(body.get("opportunityId"));
        if (opportunityId > 0) validateOpportunity(opportunityId, number(customer.get("id")));
        final String finalCode = code;
        GeneratedKeyHolder keys = new GeneratedKeyHolder();
        jdbc.update(connection -> {
            PreparedStatement statement = connection.prepareStatement("""
                    INSERT INTO oa_crm_contract (customer_id, opportunity_id, parent_contract_id, code, name,
                    service_type, billing_mode, service_fee_rule, service_config_json, settlement_template, amount, start_date, end_date, terms_json, attachment, remark, create_by)
                    VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)
                    """, new String[] {"id"});
            Object[] args = {customer.get("id"), opportunityId > 0 ? opportunityId : null, parentId > 0 ? parentId : null,
                    finalCode, fields.get("name"), fields.get("serviceType"), fields.get("billingMode"), fields.get("serviceFeeRule"), json(fields.get("serviceConfig")), fields.get("settlementTemplate"), fields.get("amount"),
                    fields.get("startDate"), fields.get("endDate"), json(fields.get("feeTerms")),
                    fields.get("attachment"), fields.get("remark"), AuthContext.username()};
            for (int index = 0; index < args.length; index++) statement.setObject(index + 1, args[index]);
            return statement;
        }, keys);
        long createdId=JdbcGeneratedKeys.requireLong(keys, "id", "合同创建失败：未返回合同编号");
        recordDeletion.captureCreator("oa_crm_contract",createdId,AuthContext.userId());
        return detail(createdId);
    }

    @Transactional
    public Map<String, Object> update(long id, Map<String, Object> body) {
        jdbc.queryForList("SELECT dict_id FROM sys_dict_type WHERE dict_type=? FOR UPDATE",ContractServiceType.DICT_TYPE);
        Map<String, Object> row = require(id, true);
        requireCustomerAccess(row);
        expectRevision(row, body);
        expectStatus(row, "draft", "rejected");
        if (number(body.get("customerId")) != number(row.get("customerId"))) throw new ApiException(400, "合同创建后不能更换客户");
        var edited=new LinkedHashMap<String,Object>(body);
        var config=serviceConfiguration.config(id,0,readMap(row.get("serviceConfigJson")));
        config.putAll(readMap(body.get("serviceConfig")));edited.put("serviceConfig",config);
        Map<String, Object> fields = validate(edited,text(row.get("serviceType")));
        protectPaidTerms(id, fields);
        jdbc.update("""
                UPDATE oa_crm_contract SET name = ?, service_type = ?, billing_mode = ?, service_fee_rule = ?, service_config_json = ?, settlement_template = ?, amount = ?, start_date = ?, end_date = ?,
                terms_json = ?, attachment = ?, remark = ?, revision = revision + 1, update_time = CURRENT_TIMESTAMP
                WHERE id = ?
                """, fields.get("name"), fields.get("serviceType"), fields.get("billingMode"), fields.get("serviceFeeRule"), json(fields.get("serviceConfig")), fields.get("settlementTemplate"), fields.get("amount"), fields.get("startDate"),
                fields.get("endDate"), json(fields.get("feeTerms")), fields.get("attachment"), fields.get("remark"), id);
        return detail(id);
    }

    /** A display-name change never rewrites a signed/approval snapshot or any business identity. */
    @Transactional
    public Map<String,Object> rename(long id,Map<String,Object> body) {
        Map<String,Object> row=require(id,true);
        if(number(row.get("tenantId"))!=system.requireCurrentUser().tenantId() || !customerVisible(row)
                || !system.hasModuleAction(AuthContext.userId(),341201,"edit"))
            throw new ApiException(403,"无权修改该合同名称");
        if(number(row.get("deleted"))!=0)throw new ApiException(409,"合同已删除，仅可查看历史");
        expectRevision(row,body);
        String previous=text(row.get("name")),name=required(body.get("name"),200,"合同名称");
        // The original name also guards concurrent renames while an approval holds the business revision.
        if(!body.containsKey("originalName") || !previous.equals(text(body.get("originalName"))))
            throw new ApiException(409,"合同名称已修改，请刷新后重试");
        if(name.equals(previous))return detail(id);
        boolean workflowPending="pending".equals(row.get("status"))
                || "running".equals(signingWorkflow(id,false).get("status"))
                || jdbc.queryForObject("SELECT COUNT(*) FROM oa_workflow_request WHERE id=? AND status='running'",Long.class,row.get("lifecycleRequestId"))>0;
        // Pending signing/lifecycle approvals validate this revision. A label must not invalidate them.
        jdbc.update("UPDATE oa_crm_contract SET name=?,revision=revision+?,update_time=CURRENT_TIMESTAMP WHERE id=?",name,workflowPending?0:1,id);
        var audit=new LinkedHashMap<>(row);audit.put("previousName",previous);audit.put("newName",name);
        event(audit,"rename","修改合同名称："+previous+" → "+name,AuthContext.username());
        return detail(id);
    }

    public void refreshLifecycle(long contractId,long customerId) {
        syncCustomer(customerId);
        closeResolvedReminders(contractId);
    }
    public Map<String,Object> serviceSnapshot(long contract,long version,Map<String,Object> snapshot){return serviceConfiguration.snapshot(contract,version,snapshot);}

    public void validateWorkflowSubmission(long id, Map<String, Object> body) {
        submission(id, body);
    }

    private Map<String, Object> submission(long id, Map<String, Object> body) {
        Map<String, Object> row = require(id, true);
        requireCustomerAccess(row);
        customer(number(row.get("customerId")));
        expectRevision(row, body);
        expectStatus(row, "draft", "rejected");
        List<Map<String, Object>> terms = readTerms(row.get("termsJson"));
        BigDecimal total = terms.stream().map(term -> money(term.get("amount"))).reduce(BigDecimal.ZERO, BigDecimal::add);
        if ("fixed".equals(text(row.get("billingMode")))) {
            if (terms.isEmpty() || total.compareTo(money(row.get("amount"))) != 0) throw new ApiException(400, "提交前须填写收费条款，且收费合计必须等于合同金额");
            protectPaidTerms(id, Map.of("feeTerms", terms));
        } else if (!"monthly".equals(text(row.get("billingMode")))) throw new ApiException(400, "合同结算方式无效");
        return row;
    }

    @Transactional
    public Map<String, Object> prepareWorkflowSubmission(long id, Map<String, Object> body, long requestId) {
        if (requestId <= 0L) throw new ApiException(400, "合同审批必须通过已发布的审批流程发起");
        Map<String, Object> row = submission(id, body);
        List<Map<String, Object>> terms = readTerms(row.get("termsJson"));
        int version = jdbc.queryForObject("SELECT COALESCE(MAX(version_no), 0) + 1 FROM oa_crm_contract_version WHERE contract_id = ?", Integer.class, id);
        Map<String, Object> snapshot = new LinkedHashMap<>(row);
        snapshot.remove("termsJson");
        snapshot.put("feeTerms", terms);
        snapshot.put("billingMode", text(row.get("billingMode")));
        snapshot.put("serviceConfig",serviceConfiguration.config(id,0,readMap(row.get("serviceConfigJson"))));
        snapshot.put("versionNo", version);
        snapshot.put("contractId", id);
        snapshot.put("workflowRequestId", requestId);
        jdbc.update("""
                INSERT INTO oa_crm_contract_version (contract_id, version_no, snapshot_json, status, submit_user_id, approval_user_id)
                VALUES (?, ?, ?, 'pending', ?, 0)
                """, id, version, json(snapshot), AuthContext.userId());
        jdbc.update("""
                UPDATE oa_crm_contract SET status = 'pending', version_no = ?, approval_user_id = NULL,
                submit_user_id = ?, approval_comment = NULL, revision = revision + 1, update_time = CURRENT_TIMESTAMP WHERE id = ?
                """, version, AuthContext.userId(), id);
        return snapshot;
    }

    public Map<String, Object> workflow(long id) {
        List<String> snapshots = jdbc.queryForList("""
                SELECT v.snapshot_json FROM oa_crm_contract_version v
                JOIN oa_crm_contract c ON c.id = v.contract_id AND c.version_no = v.version_no
                WHERE c.id = ?
                """, String.class, id);
        return snapshots.isEmpty() ? Map.of() : workflowInfo(readMap(snapshots.get(0)), true);
    }

    private Map<String, Object> workflowInfo(Map<String, Object> snapshot, boolean includeHistory) {
        return workflowInfo(snapshot, includeHistory, "workflowRequestId", "submit");
    }

    public Map<String, Object> signingWorkflow(long id) {
        return signingWorkflow(id, true);
    }

    private Map<String, Object> signingWorkflow(long id, boolean includeHistory) {
        List<String> snapshots = jdbc.queryForList("SELECT v.snapshot_json FROM oa_crm_contract_version v JOIN oa_crm_contract c ON c.id = v.contract_id AND c.version_no = v.version_no WHERE c.id = ?", String.class, id);
        return snapshots.isEmpty() ? Map.of() : workflowInfo(readMap(snapshots.get(0)), includeHistory, "signWorkflowRequestId", "sign");
    }

    private List<Long> signingRequestIds(Map<String, Object> snapshot) {
        List<Long> requests = new ArrayList<>();
        if (snapshot.get("signWorkflowRequestIds") instanceof List<?> list) list.forEach(value -> requests.add(number(value)));
        long latest = number(snapshot.get("signWorkflowRequestId"));
        if (latest > 0 && !requests.contains(latest)) requests.add(latest);
        return requests;
    }

    private Map<String, Object> workflowInfo(Map<String, Object> snapshot, boolean includeHistory,
                                             String requestKey, String actionCode) {
        long requestId = number(snapshot.get(requestKey));
        if (requestId <= 0L) return Map.of();
        List<Map<String, Object>> rows = JdbcMaps.camelCase(jdbc.queryForList("""
                SELECT r.id AS request_id, r.process_instance_id AS instance_id,
                       r.process_task_id AS task_id, r.process_task_name AS task_name, r.status,
                       r.create_time AS submit_time, r.create_by AS submit_user_account,
                       COALESCE(i.starter_id, u.user_id) AS submit_user_id,
                       COALESCE(NULLIF(i.starter_name, ''), NULLIF(u.nick_name, ''), r.create_by) AS submit_user_name
                FROM oa_workflow_request r
                LEFT JOIN oa_process_instance i ON i.id = r.process_instance_id
                LEFT JOIN sys_user u ON u.user_name = r.create_by AND u.tenant_id = r.tenant_id
                WHERE r.id = ? AND r.module_id = 341201 AND r.action_code = ?
                """, requestId, actionCode));
        if (rows.isEmpty()) return Map.of();
        Map<String, Object> result = rows.get(0);
        if (includeHistory) {
            List<Map<String, Object>> tasks = JdbcMaps.camelCase(jdbc.queryForList("""
                    SELECT id AS task_id, task_name, assignee_id, assignee_name, status, create_time, complete_time
                    FROM oa_process_task WHERE instance_id = ? ORDER BY create_time, id
                    """, result.get("instanceId")));
            tasks.forEach(task -> task.put("comment", workflowComment(String.valueOf(task.get("taskId")))));
            result.put("history", tasks);
            tasks.stream().filter(task -> String.valueOf(result.get("taskId")).equals(String.valueOf(task.get("taskId"))))
                    .findFirst().ifPresent(task -> {
                        result.put("approvalUserId", task.get("assigneeId"));
                        result.put("approvalUserName", task.get("assigneeName"));
                    });
        }
        return result;
    }

    private String workflowComment(String taskId) {
        List<String> comments = jdbc.queryForList("""
                SELECT payload_json FROM biz_record WHERE module = 'lowcode:task-comment' AND business_key = ?
                ORDER BY id DESC LIMIT 1
                """, String.class, taskId);
        return comments.isEmpty() ? "" : String.valueOf(readMap(comments.get(0)).getOrDefault("comment", ""));
    }

    public void validateWorkflowRequest(long requestId, Map<String, Object> payload) {
        workflowContract(requestId, payload);
    }

    private Map<String, Object> workflowContract(long requestId, Map<String, Object> payload) {
        long id = number(payload.get("contractId"));
        List<Map<String, Object>> rows = JdbcMaps.camelCase(jdbc.queryForList(SELECT + " WHERE c.id = ? FOR UPDATE", id));
        if (rows.isEmpty()) throw new ApiException(404, "合同不存在");
        Map<String, Object> row = rows.get(0);
        expectStatus(row, "pending");
        List<String> snapshots = jdbc.queryForList("SELECT snapshot_json FROM oa_crm_contract_version WHERE contract_id = ? AND version_no = ?",
                String.class, id, row.get("versionNo"));
        if (requestId <= 0L || snapshots.isEmpty()
                || number(payload.get("versionNo")) != number(row.get("versionNo"))
                || number(readMap(snapshots.get(0)).get("workflowRequestId")) != requestId) {
            throw new ApiException(409, "审批申请与当前合同版本不一致，请刷新后重试");
        }
        return row;
    }

    @Transactional
    public void syncWorkflowState(long requestId, Map<String, Object> payload, String instanceId,
                                  String businessStatus, String taskId, String taskName) {
        Map<String, Object> row = workflowContract(requestId, payload);
        long id = number(row.get("id"));
        List<Map<String, Object>> tasks = jdbc.queryForList("SELECT * FROM oa_process_task WHERE id = ? AND instance_id = ?", taskId, instanceId);
        if (tasks.isEmpty()) throw new ApiException(409, "合同审批任务不存在");
        if ("撤回".equals(businessStatus)) {
            jdbc.update("UPDATE oa_crm_contract SET status='draft',approval_user_id=NULL,approval_comment=NULL,revision=revision+1,update_time=CURRENT_TIMESTAMP WHERE id=?", id);
            jdbc.update("UPDATE oa_crm_contract_version SET status='withdrawn',approval_user_id=0,approval_comment=?,approval_time=CURRENT_TIMESTAMP WHERE contract_id=? AND version_no=?",
                    text(payload.get("withdrawalReason")), id, row.get("versionNo"));
            event(row, "approval_withdraw", text(payload.get("withdrawalReason")), AuthContext.username());
            return;
        }
        // The workflow engine creates this system task only when no human step runs.
        // Do not attribute an automatic decision to the submitter or a fictitious employee.
        var task = tasks.get(0);
        if ("审批通过".equals(businessStatus) && "notify".equals(task.get("task_kind"))
                && instanceId.startsWith("auto-") && "系统".equals(task.get("assignee_name"))
                && jdbc.queryForObject("""
                    SELECT COUNT(*) FROM oa_process_instance i JOIN oa_workflow_request w
                      ON w.id=i.business_id AND w.process_instance_id=i.id AND w.tenant_id=i.tenant_id
                    WHERE i.id=? AND i.business_type='workflowAction' AND w.id=? AND w.process_task_id=?
                      AND w.module_id=341201 AND w.action_code='submit' AND w.status='running'
                    """, Integer.class, instanceId, requestId, taskId) == 1) {
            jdbc.update("""
                    UPDATE oa_crm_contract SET status='approved',approval_user_id=NULL,approval_comment='系统自动通过',
                        revision=revision+1,update_time=CURRENT_TIMESTAMP WHERE id=?
                    """, id);
            jdbc.update("""
                    UPDATE oa_crm_contract_version SET status='approved',approval_user_id=0,
                        approval_comment='系统自动通过',approval_time=CURRENT_TIMESTAMP WHERE contract_id=? AND version_no=?
                    """, id, row.get("versionNo"));
            return;
        }
        long assignee = number(task.get("assignee_id"));
        Long activeApprover = jdbc.queryForObject("SELECT COUNT(*) FROM sys_user WHERE user_id = ? AND status = '0' AND del_flag = '0'", Long.class, assignee);
        if (activeApprover == null || activeApprover == 0L) throw new ApiException(400, "流程节点审批人不是有效在职成员，请检查流程设计");
        if (assignee == number(row.get("submitUserId"))) throw new ApiException(400, "合同审批节点不能由提交人本人审批，请检查流程设计中的审批人配置");
        if (!system.hasModuleAction(assignee, 341202L, "approve")) throw new ApiException(400, "流程节点审批人没有合同审批权限，请在角色权限中授权");
        if ("等待审批".equals(businessStatus)) {
            jdbc.update("UPDATE oa_crm_contract SET revision = revision + ?, approval_user_id = ?, update_time = CURRENT_TIMESTAMP WHERE id = ?",
                    number(row.get("approvalUserId")) > 0L ? 1 : 0, assignee, id);
            jdbc.update("UPDATE oa_crm_contract_version SET approval_user_id = ? WHERE contract_id = ? AND version_no = ?", assignee, id, row.get("versionNo"));
            return;
        }
        String status = "审批通过".equals(businessStatus) ? "approved" : "rejected";
        String comment = limited(workflowComment(taskId), 2000, "审批意见");
        jdbc.update("UPDATE oa_crm_contract SET status = ?, approval_user_id = ?, approval_comment = ?, revision = revision + 1, update_time = CURRENT_TIMESTAMP WHERE id = ?",
                status, assignee, comment, id);
        jdbc.update("UPDATE oa_crm_contract_version SET status = ?, approval_user_id = ?, approval_comment = ?, approval_time = CURRENT_TIMESTAMP WHERE contract_id = ? AND version_no = ?",
                status, assignee, comment, id, row.get("versionNo"));
    }

    @Transactional
    public void withdrawSigningWorkflow(long requestId, Map<String, Object> payload, String reason) {
        long id = number(payload.get("contractId"));
        Map<String, Object> row = require(id, true);
        int versionNo = (int) number(payload.get("versionNo"));
        if (!"approved".equals(text(row.get("status"))) || versionNo <= 0 || versionNo != number(row.get("versionNo")))
            throw new ApiException(409, "签署审批申请已变化");
        List<String> snapshots = jdbc.queryForList(
                "SELECT snapshot_json FROM oa_crm_contract_version WHERE contract_id = ? AND version_no = ?",
                String.class, id, versionNo);
        if (snapshots.isEmpty() || !signingRequestIds(readMap(snapshots.get(0))).contains(requestId))
            throw new ApiException(409, "签署审批申请已变化");
        jdbc.update("UPDATE oa_crm_contract SET revision=revision+1,update_time=CURRENT_TIMESTAMP WHERE id=?", id);
        event(row, "sign_withdraw", reason, AuthContext.username());
    }

    public void validateWorkflowDecision(long requestId, Map<String, Object> payload, String instanceId,
                                         String taskId, Long operatorId,
                                         boolean pass, String comment) {
        Map<String, Object> row = workflowContract(requestId, payload);
        List<Map<String, Object>> requests = jdbc.queryForList("SELECT * FROM oa_workflow_request WHERE id = ? FOR UPDATE", requestId);
        if (requests.isEmpty() || !"running".equals(requests.get(0).get("status"))
                || !instanceId.equals(requests.get(0).get("process_instance_id"))
                || !taskId.equals(requests.get(0).get("process_task_id"))) {
            throw new ApiException(409, "当前审批节点已变更，请刷新待办后重试");
        }
        boolean delegated = WorkflowApprovalContext.permits(instanceId, taskId, operatorId, number(row.get("approvalUserId")));
        if (operatorId == null || (operatorId == number(row.get("submitUserId")) && !WorkflowApprovalContext.allowsSelfApproval(operatorId))
                || (!delegated && (operatorId != number(row.get("approvalUserId"))
                || !system.hasModuleAction(operatorId, 341202L, "approve")))) {
            throw new ApiException(403, "仅当前节点的合同审批人可以办理审批，提交人不能审批自己的合同");
        }
        limited(comment, 2000, "审批意见");
    }

    @Transactional
    public Map<String, Object> approveLegacy(long id, Map<String, Object> body) {
        Map<String, Object> row = require(id, true);
        if (!workflow(id).isEmpty()) throw new ApiException(409, "该合同已接入审批流程，请办理当前流程任务");
        expectRevision(row, body);
        expectStatus(row, "pending");
        if (number(row.get("approvalUserId")) != AuthContext.userId() || number(row.get("submitUserId")) == AuthContext.userId()) {
            throw new ApiException(403, "仅指定审批人可以审批，提交人不能审批自己的合同");
        }
        String decision = text(body.get("decision"));
        String comment = limited(body.get("comment"), 2000, "审批意见");
        if (!Set.of("approved", "rejected").contains(decision)) throw new ApiException(400, "审批结果无效");
        jdbc.update("UPDATE oa_crm_contract SET status = ?, approval_comment = ?, revision = revision + 1, update_time = CURRENT_TIMESTAMP WHERE id = ?", decision, comment, id);
        jdbc.update("UPDATE oa_crm_contract_version SET status = ?, approval_comment = ?, approval_time = CURRENT_TIMESTAMP WHERE contract_id = ? AND version_no = ?", decision, comment, id, row.get("versionNo"));
        jdbc.update("UPDATE oa_todo SET status = 'done' WHERE business_type = 'crmContractApproval' AND task_id = ?", approvalTask(id, number(row.get("versionNo"))));
        return detail(id);
    }

    @Transactional
    public Map<String, Object> sign(long id, Map<String, Object> body) {
        if (!bindings.activeDesign(1L, 341201L, "sign").isEmpty()) {
            throw new ApiException(409, "签署已启用审批，请通过签署申请完成审批后生效");
        }
        Map<String, Object> row = validateSigningSubmission(id, body);
        completeSigning(row, body);
        return detail(id);
    }

    public Map<String, Object> validateSigningSubmission(long id, Map<String, Object> body) {
        Map<String, Object> row = require(id, true);
        requireCustomerAccess(row);
        expectRevision(row, body);
        expectStatus(row, "approved");
        requireNoSigningApproval(id);
        LocalDate signed = date(body.get("signedDate"), "签署日期");
        if (signed.isAfter(LocalDate.now(ZONE))) throw new ApiException(400, "签署日期不能晚于今天");
        return row;
    }

    @Transactional
    public Map<String, Object> prepareSigningSubmission(long id, Map<String, Object> body, long requestId) {
        Map<String, Object> row = validateSigningSubmission(id, body);
        Map<String, Object> snapshot = readMap(jdbc.queryForObject("SELECT snapshot_json FROM oa_crm_contract_version WHERE contract_id = ? AND version_no = ?", String.class, id, row.get("versionNo")));
        List<Long> requests = signingRequestIds(snapshot);
        requests.add(requestId);
        snapshot.put("signWorkflowRequestIds", requests);
        snapshot.put("signWorkflowRequestId", requestId);
        jdbc.update("UPDATE oa_crm_contract_version SET snapshot_json = ? WHERE contract_id = ? AND version_no = ?", json(snapshot), id, row.get("versionNo"));
        jdbc.update("UPDATE oa_crm_contract SET revision = revision + 1, update_time = CURRENT_TIMESTAMP WHERE id = ?", id);
        Map<String, Object> frozen = new LinkedHashMap<>(row);
        frozen.remove("termsJson");
        frozen.put("feeTerms", readTerms(row.get("termsJson")));
        frozen.put("contractId", id);
        frozen.put("revision", number(row.get("revision")) + 1);
        frozen.put("signedDate", text(body.get("signedDate")));
        frozen.put("signSubmitUserId", AuthContext.userId());
        frozen.put("signWorkflowRequestId", requestId);
        return frozen;
    }

    public Map<String, Object> validateSigningRequest(long requestId, Map<String, Object> payload) {
        long id = number(payload.get("contractId"));
        List<Map<String, Object>> rows = JdbcMaps.camelCase(jdbc.queryForList(SELECT + " WHERE c.id = ? FOR UPDATE", id));
        if (rows.isEmpty()) throw new ApiException(404, "合同不存在");
        Map<String, Object> row = rows.get(0);
        expectStatus(row, "approved");
        expectRevision(row, payload);
        Map<String, Object> workflow = signingWorkflow(id);
        if (requestId <= 0 || number(workflow.get("requestId")) != requestId
                || number(payload.get("versionNo")) != number(row.get("versionNo"))) {
            throw new ApiException(409, "签署申请与当前合同版本不一致，请刷新后重试");
        }
        return row;
    }

    public void validateSigningDecision(long requestId, Map<String, Object> payload, String instanceId,
                                         String taskId, Long operatorId, boolean pass, String comment) {
        validateSigningRequest(requestId, payload);
        Map<String, Object> workflow = signingWorkflow(number(payload.get("contractId")));
        if (!"running".equals(workflow.get("status")) || !instanceId.equals(workflow.get("instanceId"))
                || !taskId.equals(workflow.get("taskId"))) throw new ApiException(409, "签署审批节点已变更，请刷新后重试");
        validateSigningApprover(payload, instanceId, taskId, operatorId);
        limited(comment, 2000, "审批意见");
    }

    private void validateSigningApprover(Map<String, Object> payload, String instanceId, String taskId, Long operatorId) {
        List<Long> users = jdbc.queryForList("SELECT t.assignee_id FROM oa_process_task t JOIN sys_user u ON u.user_id = t.assignee_id WHERE t.id = ? AND t.instance_id = ? AND u.status = '0' AND u.del_flag = '0'", Long.class, taskId, instanceId);
        if (users.isEmpty() || users.get(0) == number(payload.get("signSubmitUserId"))
                || !system.hasModuleAction(users.get(0), 341202L, "approve")) {
            throw new ApiException(400, "签署审批人须为具有合同审批权限的在职成员，且不能是签署申请人");
        }
        if (operatorId != null && ((operatorId == number(payload.get("signSubmitUserId")) && !WorkflowApprovalContext.allowsSelfApproval(operatorId))
                || (!operatorId.equals(users.get(0)) && !WorkflowApprovalContext.permits(instanceId, taskId, operatorId, users.get(0)))))
            throw new ApiException(403, "仅当前节点的签署审批人或授权代审批人可以办理，不能审批本人申请");
    }

    @Transactional
    public void syncSigningWorkflowState(long requestId, Map<String, Object> payload, String instanceId,
                                           String businessStatus, String taskId) {
        Map<String, Object> row = validateSigningRequest(requestId, payload);
        validateSigningApprover(payload, instanceId, taskId, null);
        if ("审批未通过".equals(businessStatus)) {
            jdbc.update("UPDATE oa_crm_contract SET revision = revision + 1, update_time = CURRENT_TIMESTAMP WHERE id = ?", row.get("id"));
        }
    }

    @Transactional
    public Object executeApprovedSigning(long requestId, Map<String, Object> payload) {
        Map<String, Object> row = validateSigningRequest(requestId, payload);
        completeSigning(row, payload);
        return Map.of("contractId", row.get("id"), "versionNo", row.get("versionNo"), "status", "active");
    }

    private void requireNoSigningApproval(long id) {
        if ("running".equals(signingWorkflow(id, false).get("status"))) throw new ApiException(409, "签署正在审批，请先完成当前申请");
    }

    private void completeSigning(Map<String, Object> row, Map<String, Object> body) {
        long id = number(row.get("id"));
        LocalDate signed = date(body.get("signedDate"), "签署日期");
        if (signed.isAfter(LocalDate.now(ZONE))) throw new ApiException(400, "签署日期不能晚于今天");
        protectPaidTerms(id, Map.of("feeTerms", readTerms(row.get("termsJson"))));
        jdbc.update("UPDATE oa_crm_contract SET status = 'active', effective_version = version_no, revision = revision + 1, update_time = CURRENT_TIMESTAMP WHERE id = ?", id);
        jdbc.update("UPDATE oa_crm_contract_version SET status = 'active', signed_date = ? WHERE contract_id = ? AND version_no = ?", Date.valueOf(signed), id, row.get("versionNo"));
        deliveryProjects.ensureProject(id, body.containsKey("signSubmitUserId") ? number(body.get("signSubmitUserId")) : AuthContext.userId());
        syncCustomer(number(row.get("customerId")));
        closeResolvedReminders(id);
        if (number(row.get("parentContractId")) > 0) closeResolvedReminders(number(row.get("parentContractId")));
    }

    @Transactional
    public Map<String, Object> revision(long id, Map<String, Object> body) {
        Map<String, Object> row = require(id, true);
        requireNoSigningApproval(id);
        requireCustomerAccess(row);
        expectRevision(row, body);
        expectStatus(row, "active", "approved");
        jdbc.update("UPDATE oa_crm_contract SET status = 'draft', version_no = version_no + 1, revision = revision + 1, update_time = CURRENT_TIMESTAMP WHERE id = ?", id);
        return detail(id);
    }

    @Transactional
    public Map<String, Object> finish(long id, Map<String, Object> body) {
        Map<String, Object> row = require(id, true);
        requireCustomerAccess(row);
        expectRevision(row, body);
        expectStatus(row, "active", "terminated");
        if(jdbc.queryForObject("SELECT COUNT(*) FROM oa_delivery_project WHERE contract_id=? AND status NOT IN ('completed','cancelled')",Long.class,id)>0)
            throw new ApiException(409,"仍有未结案的交付项目，请先完成项目结案");
        if (feeRows(row).stream().anyMatch(term -> money(term.get("outstandingAmount")).signum() > 0)) throw new ApiException(409, "仍有未结清收费，请先完成回款");
        if("terminated".equals(row.get("status"))) {
            if(jdbc.queryForObject("SELECT COUNT(*) FROM oa_finance_record WHERE contract_id=? AND status IN ('approving','approved')",Long.class,id)>0)
                throw new ApiException(409,"仍有在途财务记录，请先完成或作废");
            if(jdbc.queryForObject("SELECT COUNT(*) FROM oa_recruit_application a JOIN oa_recruit_job j ON j.id=a.job_id WHERE j.contract_id=? AND a.stage NOT IN ('completed','exited','terminated','withdrawn','rejected')",Long.class,id)>0)
                throw new ApiException(409,"仍有未结束的招聘流程或保证期，请先处理后结案");
        }
        jdbc.update("UPDATE oa_crm_contract SET status = 'completed', revision = revision + 1, update_time = CURRENT_TIMESTAMP WHERE id = ?", id);
        syncCustomer(number(row.get("customerId")));
        closeResolvedReminders(id);
        return detail(id);
    }

    private void closeResolvedReminders(long contractId) {
        Set<String> active = new HashSet<>();
        reminders(false).stream().filter(row -> number(row.get("contractId")) == contractId)
                .forEach(row -> active.add(text(row.get("taskId"))));
        for (String task : jdbc.queryForList("SELECT task_id FROM oa_todo WHERE business_type = 'crmRisk' AND task_id LIKE ? AND status = 'todo'",
                String.class, "crm-contract-" + contractId + "-%")) {
            if (!active.contains(task)) jdbc.update("UPDATE oa_todo SET status = 'done' WHERE business_type = 'crmRisk' AND task_id = ?", task);
        }
    }

    public List<Map<String, Object>> reminders(boolean scoped) {
        List<Map<String, Object>> result = new ArrayList<>();
        LocalDate today = LocalDate.now(ZONE);
        for (Map<String, Object> row : rows()) {
            if ((scoped && !customerVisible(row)) || number(row.get("effectiveVersion")) == 0
                    || number(row.get("deleted"))!=0 || Set.of("completed","void").contains(text(row.get("status"))) || !"0".equals(row.get("customerStatus"))
                    || "1".equals(row.get("publicPool")) || number(row.get("ownerUserId")) == 0) continue;
            Map<String, Object> effective = effective(row);
            LocalDate end = date(effective.get("endDate"), "到期日期");
            long days = ChronoUnit.DAYS.between(today, end);
            if (!"terminated".equals(row.get("status")) && days <= 30 && !hasSignedRenewal(number(row.get("id")), end)) {
                result.add(reminder(row, "expiry", "contract_expiry", days < 0 ? "合同已到期" : "合同即将到期",
                        days <= 7 ? "high" : "medium", days < 0 ? "已到期 " + (-days) + " 天，请办理续约或结案" : "将在 " + days + " 天后到期，请提前跟进续约", end));
            }
            for (Map<String, Object> term : feeRows(row)) {
                if (money(term.get("outstandingAmount")).signum() <= 0) continue;
                LocalDate due = date(term.get("dueDate"), "收费到期日");
                long dueDays = ChronoUnit.DAYS.between(today, due);
                if (dueDays <= 7) {
                    Map<String, Object> reminder = reminder(row, "fee-" + term.get("key"), dueDays < 0 ? "payment_overdue" : "payment_due",
                            dueDays < 0 ? "收费逾期" : "收费即将到期", dueDays < 0 ? "high" : "medium",
                            term.get("title") + "，待收 " + term.get("outstandingAmount") + " 元，" + (dueDays < 0 ? "逾期 " + (-dueDays) + " 天" : "距到期 " + dueDays + " 天"), due);
                    reminder.put("termKey", term.get("key"));
                    reminder.put("pendingReceiptCount", term.get("pendingReceiptCount"));
                    reminder.put("pendingReceiptId", term.get("pendingReceiptId"));
                    reminder.put("pendingReceiptStatus", term.get("pendingReceiptStatus"));
                    result.add(reminder);
                }
            }
        }
        return result;
    }

    @Transactional
    public void handleReminder(long id, Map<String, Object> body) {
        Map<String, Object> row = require(id, true);
        requireCustomerAccess(row);
        String taskId = text(body.get("taskId"));
        if (reminders(true).stream().noneMatch(item -> taskId.equals(item.get("taskId")) && number(item.get("contractId")) == id)) throw new ApiException(409, "提醒已消除或不存在，请刷新");
        String content = limited(body.get("content"), 2000, "处理记录").trim();
        jdbc.update("INSERT INTO oa_crm_contract_reminder_log (contract_id, task_id, content, create_by) VALUES (?, ?, ?, ?)", id, taskId, content, AuthContext.username());
    }

    public boolean managedCustomer(long customerId) {
        return jdbc.queryForObject("SELECT COUNT(*) FROM oa_crm_contract WHERE customer_id = ? AND effective_version > 0", Long.class, customerId) > 0;
    }

    @Transactional
    public void syncCustomer(long customerId) {
        jdbc.queryForList("SELECT id FROM oa_merchant WHERE id = ? FOR UPDATE", Long.class, customerId);
        if (!managedCustomer(customerId)) return;
        BigDecimal total = BigDecimal.ZERO;
        LocalDate expiry = null;
        for (Map<String, Object> row : rows()) {
            if (number(row.get("customerId")) != customerId || number(row.get("effectiveVersion")) == 0) continue;
            Map<String, Object> effective = effective(row);
            total = total.add(money(effective.get("amount")));
            LocalDate day = date(effective.get("endDate"), "到期日期");
            if (number(row.get("deleted"))==0 && !Set.of("completed","terminated","void").contains(text(row.get("status"))) && (expiry == null || day.isBefore(expiry))) expiry = day;
        }
        BigDecimal received = jdbc.queryForObject("""
                SELECT COALESCE(SUM(r.amount), 0) FROM oa_crm_contract_receipt r
                JOIN oa_crm_contract c ON c.id = r.contract_id WHERE c.customer_id = ?
                """, BigDecimal.class, customerId);
        Date latest = jdbc.queryForObject("""
                SELECT MAX(r.receipt_date) FROM oa_crm_contract_receipt r
                JOIN oa_crm_contract c ON c.id = r.contract_id WHERE c.customer_id = ? AND r.amount > 0
                """, Date.class, customerId);
        jdbc.update("""
                UPDATE oa_merchant SET contract_amount = ?, received_amount = ?, contract_expire_date = ?,
                last_payment_date = ?, cooperation_status = CASE
                  WHEN cooperation_status IN ('潜在客户', '初步接洽') THEN '合作中' ELSE cooperation_status END
                WHERE id = ?
                """, total, received, expiry == null ? null : Date.valueOf(expiry), latest, customerId);
    }

    public void requireReleasable(long customerId) {
        if (jdbc.queryForObject("""
                SELECT COUNT(*) FROM oa_crm_contract WHERE customer_id = ?
                AND deleted=0 AND ((effective_version > 0 AND status NOT IN ('completed','void')) OR status IN ('pending', 'approved'))
                """, Long.class, customerId) > 0) throw new ApiException(409, "客户仍有待审批、待签署或履约中的合同，请交接负责人而非转入公海");
    }

    public void syncOwnership(long customerId) {
        jdbc.update("""
                UPDATE oa_todo SET user_id = (SELECT COALESCE(owner_user_id, 0) FROM oa_merchant WHERE id = ?)
                WHERE business_type = 'crmRisk' AND business_id = ? AND status = 'todo'
                """, customerId, customerId);
    }

    private List<Map<String, Object>> rows() {
        return JdbcMaps.camelCase(jdbc.queryForList(SELECT + " ORDER BY c.create_time DESC,c.id DESC"));
    }

    private Map<String, Object> require(long id, boolean lock) {
        if (lock) {
            if (jdbc.queryForList("SELECT id FROM oa_crm_contract WHERE id = ? FOR UPDATE", Long.class, id).isEmpty()) throw new ApiException(404, "合同不存在");
        }
        List<Map<String, Object>> result = JdbcMaps.camelCase(jdbc.queryForList(SELECT + " WHERE c.id = ?", id));
        if (result.isEmpty()) throw new ApiException(404, "合同不存在");
        Map<String, Object> row = result.get(0);
        if (!visible(row)) throw new ApiException(403, "无权访问该客户的合同");
        return row;
    }

    private boolean visible(Map<String, Object> row) {
        var viewer=system.requireCurrentUser();
        if(number(row.get("tenantId"))!=viewer.tenantId())return false;
        if(system.hasModuleAction(AuthContext.userId(),341202L,"approve") && jdbc.queryForList("SELECT r.payload_json FROM oa_workflow_request r JOIN oa_process_task t ON t.instance_id=r.process_instance_id WHERE r.module_id=341201 AND r.handler_key IN ('crm.contract.void','crm.contract.terminate') AND t.assignee_id=?",String.class,AuthContext.userId()).stream().anyMatch(payload -> number(readMap(payload).get("contractId"))==number(row.get("id"))))return true;
        boolean assigned = number(row.get("approvalUserId")) == AuthContext.userId()
                && system.hasModuleAccess(AuthContext.userId(), 341202L);
        boolean customerRead = List.of(341201L, 341203L, 341204L, 341205L, 341101L).stream()
                .anyMatch(moduleId -> system.hasModuleAccess(AuthContext.userId(), moduleId));
        if(customerRead&&contractRelationships.createdBy(row,viewer.userId(),viewer.username()))return true;
        if ((customerRead && customerVisible(row)) || assigned) return true;
        if (!system.hasModuleAccess(AuthContext.userId(), 341202L)) return false;
        return jdbc.queryForList("SELECT snapshot_json FROM oa_crm_contract_version WHERE contract_id = ?", String.class, row.get("id"))
                .stream().map(this::readMap).flatMap(snapshot -> java.util.stream.Stream.concat(
                        java.util.stream.Stream.of(number(snapshot.get("workflowRequestId"))), signingRequestIds(snapshot).stream()))
                .filter(requestId -> requestId > 0L).anyMatch(requestId -> jdbc.queryForObject("""
                        SELECT COUNT(*) FROM oa_workflow_request r JOIN oa_process_task t ON t.instance_id = r.process_instance_id
                        WHERE r.id = ? AND t.assignee_id = ?
                        """, Long.class, requestId, AuthContext.userId()) > 0L);
    }

    private boolean customerVisible(Map<String, Object> row) {
        return customerAccess.canAccessRow(AuthContext.userId(), row, "ownerUserId");
    }

    private void requireCustomerAccess(Map<String, Object> row) {
        if (!customerVisible(row)) throw new ApiException(403, "无权操作该客户的合同");
        if(number(row.get("deleted"))!=0)throw new ApiException(409,"合同已删除，仅可查看历史");
        if(jdbc.queryForObject("SELECT COUNT(*) FROM oa_workflow_request WHERE id=? AND status='running'",Long.class,row.get("lifecycleRequestId"))>0)
            throw new ApiException(409,"合同作废或终止正在审批，请等待审批或先撤回");
    }

    private Map<String, Object> customer(long id) {
        List<Map<String, Object>> result = JdbcMaps.camelCase(jdbc.queryForList("""
                SELECT m.*, u.dept_id AS owner_dept_id FROM oa_merchant m
                LEFT JOIN sys_user u ON u.user_id = m.owner_user_id WHERE m.id = ? AND m.status = '0'
                """, id));
        if (result.isEmpty()) throw new ApiException(400, "请选择有效客户");
        Map<String, Object> row = result.get(0);
        if (!customerVisible(row)) throw new ApiException(403, "无权访问该客户");
        if ("1".equals(row.get("publicPool")) || number(row.get("ownerUserId")) <= 0) throw new ApiException(400, "请先领取或分配客户负责人，再起草合同");
        return row;
    }

    public Map<String, Object> approvalTask(long id) {
        return currentApprovalTask(require(id, false));
    }

    private Map<String, Object> currentApprovalTask(Map<String, Object> row) {
        long userId = AuthContext.userId();
        if (number(row.get("deleted")) != 0 || !system.hasModuleAction(userId, 341202L, "approve")) return Map.of();
        Set<Long> requests = new HashSet<>();
        jdbc.queryForList("SELECT snapshot_json FROM oa_crm_contract_version WHERE contract_id=? AND version_no=?",
                String.class, row.get("id"), row.get("versionNo")).stream().map(this::readMap).forEach(snapshot -> {
            requests.add(number(snapshot.get("workflowRequestId")));
            requests.add(number(snapshot.get("signWorkflowRequestId")));
        });
        requests.add(number(row.get("lifecycleRequestId")));
        requests.remove(0L);
        if (requests.isEmpty()) return Map.of();
        List<Object> args = new ArrayList<>(requests);
        args.add(userId);
        args.add(userId);
        var tasks = JdbcMaps.camelCase(jdbc.queryForList("""
                SELECT r.id AS request_id, r.action_code, t.id AS task_id, t.instance_id, t.task_name
                FROM oa_workflow_request r
                JOIN oa_process_instance i ON i.id=r.process_instance_id AND i.business_id=r.id AND i.business_type='workflowAction'
                JOIN oa_process_task t ON t.id=r.process_task_id AND t.instance_id=i.id
                JOIN oa_todo td ON td.task_id=t.id AND td.process_instance_id=i.id AND td.user_id=t.assignee_id
                JOIN sys_user u ON u.user_id=t.assignee_id AND u.status='0' AND u.del_flag='0'
                WHERE r.id IN (""" + String.join(",", java.util.Collections.nCopies(requests.size(), "?")) + """
                ) AND r.module_id=341201 AND r.status='running' AND i.status='running'
                  AND t.status='todo' AND td.status='todo' AND t.assignee_id=? AND i.starter_id<>?
                ORDER BY r.id DESC
                """, args.toArray()));
        return tasks.isEmpty() ? Map.of() : tasks.get(0);
    }

    private Map<String, Object> decorate(Map<String, Object> row) {
        row.put("serviceTypeLabel", serviceTypeLabel(text(row.get("serviceType"))));
        row.put("feeTerms", readTerms(row.get("termsJson")));
        row.put("serviceConfig",ContractServiceFeeRule.settlementConfig(row.get("serviceFeeRule"),serviceConfiguration.config(number(row.get("id")),0,readMap(row.get("serviceConfigJson")))));
        row.put("settlementTemplate",serviceConfiguration.template(number(row.get("id")),0,row.get("settlementTemplate")));
        Map<String,Object> effectiveConfig=effective(row);
        String effectiveType=text(effectiveConfig.getOrDefault("serviceType",row.get("serviceType")));
        row.put("effectiveServiceType",effectiveType);
        row.put("effectiveServiceTypeLabel",serviceTypeLabel(effectiveType));
        row.put("effectiveSettlementTemplate",effectiveConfig.isEmpty()?row.get("settlementTemplate"):effectiveConfig.get("settlementTemplate"));
        row.put("effectiveServiceConfig",effectiveConfig.isEmpty()?row.get("serviceConfig"):ContractServiceFeeRule.settlementConfig(effectiveConfig.get("serviceFeeRule"),readMap(effectiveConfig.get("serviceConfig"))));
        row.remove("termsJson");
        Map<String, Object> effective = effective(row);
        row.put("effectiveAmount", effective.isEmpty() ? BigDecimal.ZERO : money(effective.get("amount")));
        row.put("effectiveEndDate", effective.get("endDate"));
        Object effectiveServiceFeeRule = effective.isEmpty() ? row.get("serviceFeeRule") : effective.get("serviceFeeRule");
        row.put("effectiveServiceFeeRule", effectiveServiceFeeRule);
        row.put("serviceFeeRuleLabel", serviceFeeRuleLabel(text(row.get("serviceFeeRule"))));
        row.put("effectiveServiceFeeRuleLabel", serviceFeeRuleLabel(text(effectiveServiceFeeRule)));
        Map<String,Object> displayedConfig=readMap(row.get("effectiveServiceConfig"));
        String managementUnit=ContractServiceFeeRule.unit(effectiveServiceFeeRule,displayedConfig);
        row.put("managementFeeUnitLabel",ContractServiceFeeRule.management(effectiveServiceFeeRule)?managementFeeUnitLabel(managementUnit):"");
        row.put("effectiveFeeTerms", effective.isEmpty() ? List.of() : feeRows(row));
        row.put("receivedAmount", netReceived(number(row.get("id")), null));
        row.put("outstandingAmount", feeRows(row).stream().map(term -> money(term.get("outstandingAmount"))).reduce(BigDecimal.ZERO, BigDecimal::add));
        row.put("canEditCustomer", customerVisible(row) && number(row.get("deleted"))==0);
        row.put("signingPending", "running".equals(signingWorkflow(number(row.get("id")), false).get("status")));
        boolean retiring=jdbc.queryForObject("SELECT COUNT(*) FROM oa_workflow_request WHERE id=? AND status='running'",Long.class,row.get("lifecycleRequestId"))>0;
        row.put("lifecyclePending",retiring);
        row.put("approvalTask", currentApprovalTask(row));
        boolean idle=!retiring && !Boolean.TRUE.equals(row.get("signingPending")) && !"pending".equals(row.get("status"));
        boolean owned=Boolean.TRUE.equals(row.get("canEditCustomer"));
        row.put("canVoid",owned && idle && number(row.get("effectiveVersion"))==0 && Set.of("draft","rejected","approved").contains(text(row.get("status"))));
        row.put("canTerminate",owned && idle && number(row.get("effectiveVersion"))>0 && Set.of("active","draft","rejected","approved").contains(text(row.get("status"))));
        row.put("canWithdraw",owned && !idle);
        row.put("canDelete",owned && idle && Set.of("draft","completed","void").contains(text(row.get("status"))) && (number(row.get("effectiveVersion"))==0 || "completed".equals(row.get("status"))));
        return row;
    }

    private Map<String, Object> effective(Map<String, Object> row) {
        if (number(row.get("effectiveVersion")) == 0) return Map.of();
        List<String> snapshots = jdbc.queryForList("SELECT snapshot_json FROM oa_crm_contract_version WHERE contract_id = ? AND version_no = ?",
                String.class, row.get("id"), row.get("effectiveVersion"));
        if (snapshots.isEmpty()) return Map.of();
        Map<String,Object> snapshot = readMap(snapshots.get(0));
        snapshot.putIfAbsent("billingMode", "fixed");
        return serviceConfiguration.snapshot(number(row.get("id")),number(row.get("effectiveVersion")),snapshot);
    }

    private List<Map<String, Object>> feeRows(Map<String, Object> row) {
        Map<String, Object> effective = effective(row);
        if ("monthly".equals(text(effective.get("billingMode")))) return monthlyFeeRows(row);
        List<Map<String, Object>> terms = readTerms(effective.get("feeTerms"));
        for (Map<String, Object> term : terms) {
            term.put("contractId", row.get("id"));
            term.put("contractName", row.get("name"));
            term.put("customerId", row.get("customerId"));
            term.put("customerName", row.get("customerName"));
            term.put("ownerUserName", row.get("ownerUserName"));
            term.put("effectiveVersion", row.get("effectiveVersion"));
            term.put("contractStatus", row.get("status"));
            BigDecimal received = netReceived(number(row.get("id")), text(term.get("key")));
            term.put("receivedAmount", received);
            BigDecimal writtenOff = jdbc.queryForObject("SELECT COALESCE(SUM(amount),0) FROM oa_finance_record WHERE contract_id=? AND term_key=? AND record_type='writeoff' AND status='confirmed'", BigDecimal.class, row.get("id"), term.get("key"));
            term.put("writeoffAmount", writtenOff);
            BigDecimal outstanding = money(term.get("amount")).subtract(received).subtract(writtenOff);
            term.put("outstandingAmount", outstanding);
            var pending = JdbcMaps.camelCase(jdbc.queryForList("SELECT id,status,amount FROM oa_finance_record WHERE contract_id=? AND term_key=? AND record_type='receipt' AND status IN ('draft','rejected','approving','approved') ORDER BY id",
                    row.get("id"), term.get("key")));
            term.put("pendingReceiptCount", pending.size());
            term.put("pendingReceiptId", pending.isEmpty() ? null : pending.get(0).get("id"));
            term.put("pendingReceiptStatus", pending.isEmpty() ? null : pending.get(0).get("status"));
            BigDecimal reserved = jdbc.queryForObject("SELECT COALESCE(SUM(amount),0) FROM oa_finance_record WHERE contract_id=? AND term_key=? AND record_type IN ('receipt','writeoff') AND status='approving'", BigDecimal.class, row.get("id"), term.get("key"));
            term.put("receiptAvailable", outstanding.subtract(reserved).max(BigDecimal.ZERO));
            term.put("paymentStatus", outstanding.signum() <= 0 ? "paid" : date(term.get("dueDate"), "收费到期日").isBefore(LocalDate.now(ZONE)) ? "overdue" : "unpaid");
            term.put("rowKey", row.get("id") + "-" + term.get("key"));
        }
        return terms;
    }

    private List<Map<String, Object>> monthlyFeeRows(Map<String, Object> row) {
        List<Map<String,Object>> terms = JdbcMaps.camelCase(jdbc.queryForList("""
                SELECT s.id,s.service_month,s.term_key,s.project_id,s.amount,s.due_date,p.name AS project_name FROM oa_crm_contract_monthly_settlement s LEFT JOIN oa_delivery_project p ON p.id=s.project_id
                WHERE s.contract_id=? AND s.status='active' ORDER BY s.service_month DESC,s.project_id
                """, row.get("id")));
        for (Map<String,Object> term : terms) {
            String month = text(term.get("serviceMonth"));
            term.put("key", text(term.get("termKey")).isBlank() ? "month-" + month.replace("-", "") : term.get("termKey"));
            term.put("title", month + (term.get("projectName")==null?"":" · "+term.get("projectName")) + " 月度服务费");
            term.put("trigger", "按月结算");
            term.put("contractId", row.get("id")); term.put("contractName", row.get("name"));
            term.put("customerId", row.get("customerId")); term.put("customerName", row.get("customerName"));
            term.put("ownerUserName", row.get("ownerUserName")); term.put("effectiveVersion", row.get("effectiveVersion"));
            term.put("contractStatus", row.get("status"));
            BigDecimal received = netReceived(number(row.get("id")), text(term.get("key")));
            BigDecimal writtenOff = jdbc.queryForObject("SELECT COALESCE(SUM(amount),0) FROM oa_finance_record WHERE contract_id=? AND term_key=? AND record_type='writeoff' AND status='confirmed'", BigDecimal.class, row.get("id"), term.get("key"));
            BigDecimal outstanding = money(term.get("amount")).subtract(received).subtract(writtenOff);
            term.put("receivedAmount", received); term.put("writeoffAmount", writtenOff); term.put("outstandingAmount", outstanding);
            var pending = JdbcMaps.camelCase(jdbc.queryForList("SELECT id,status,amount FROM oa_finance_record WHERE contract_id=? AND term_key=? AND record_type='receipt' AND status IN ('draft','rejected','approving','approved') ORDER BY id", row.get("id"), term.get("key")));
            term.put("pendingReceiptCount", pending.size()); term.put("pendingReceiptId", pending.isEmpty() ? null : pending.get(0).get("id"));
            term.put("pendingReceiptStatus", pending.isEmpty() ? null : pending.get(0).get("status"));
            BigDecimal reserved = jdbc.queryForObject("SELECT COALESCE(SUM(amount),0) FROM oa_finance_record WHERE contract_id=? AND term_key=? AND record_type IN ('receipt','writeoff') AND status='approving'", BigDecimal.class, row.get("id"), term.get("key"));
            term.put("receiptAvailable", outstanding.subtract(reserved).max(BigDecimal.ZERO));
            term.put("paymentStatus", outstanding.signum() <= 0 ? "paid" : date(term.get("dueDate"), "收费到期日").isBefore(LocalDate.now(ZONE)) ? "overdue" : "unpaid");
            term.put("rowKey", row.get("id") + "-" + term.get("key"));
        }
        return terms;
    }

    private Map<String, Object> validate(Map<String, Object> body) {
        return validate(body,"");
    }
    private Map<String, Object> validate(Map<String, Object> body,String previousType) {
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("name", required(body.get("name"), 200, "合同名称"));
        Map<String,Object> config=body.get("serviceConfig") instanceof Map<?,?> rawConfig ? (Map<String,Object>)rawConfig : new LinkedHashMap<>();
        String service = limited(body.get("serviceType"), 64, "服务类型");
        if(service.isBlank()&&Boolean.TRUE.equals(config.get("recruitmentRequired")))throw new ApiException(400,"请选择招聘合同服务类型");
        if (!service.isBlank() && !service.equals(previousType) && jdbc.queryForObject("SELECT COUNT(*) FROM sys_dict_data WHERE dict_type=? AND dict_value=? AND status='0'",
                        Integer.class, ContractServiceType.DICT_TYPE, service) != 1)
            throw new ApiException(400, "服务类型无效或已停用");
        result.put("serviceType", service);
        Map<String,Object> safeConfig=new LinkedHashMap<>();
        if("project".equals(config.get("configurationScope")))safeConfig.put("configurationScope","project");
        safeConfig.put("recruitmentRequired",Boolean.TRUE.equals(config.getOrDefault("recruitmentRequired",false)));
        for(String field:List.of("payrollService","socialInsuranceService","housingFundService","commercialInsuranceService")) safeConfig.put(field,Boolean.TRUE.equals(config.getOrDefault(field,false)));
        String responsibility=text(config.getOrDefault("responsibility","none"));
        if(!Set.of("full","partial","none").contains(responsibility))throw new ApiException(400,"请选择全责任、半责任或无责任");
        safeConfig.put("responsibility",responsibility);
        String invoiceType=text(config.getOrDefault("invoiceType","special"));
        if(!Set.of("special","ordinary").contains(invoiceType)) throw new ApiException(400,"发票种类无效");
        safeConfig.put("invoiceType",invoiceType);
        String taxMethod=text(config.getOrDefault("taxMethod","general"));
        if(!Set.of("general","difference","exempt").contains(taxMethod)) throw new ApiException(400,"计税方式无效");
        safeConfig.put("taxMethod",taxMethod);
        BigDecimal taxRate=money(config.getOrDefault("taxRate",0));
        if(taxRate.signum()<0||taxRate.compareTo(BigDecimal.valueOf(100))>0) throw new ApiException(400,"税率须在0至100之间");
        safeConfig.put("taxRate",taxRate);
        BigDecimal serviceFeePercent=money(config.getOrDefault("serviceFeePercent",0));
        if(serviceFeePercent.signum()<0||serviceFeePercent.compareTo(BigDecimal.valueOf(100))>0) throw new ApiException(400,"服务费比例须在0至100之间");
        safeConfig.put("serviceFeePercent",serviceFeePercent);
        int guaranteeDays;
        try { guaranteeDays=new BigDecimal(String.valueOf(config.getOrDefault("guaranteeDays",0))).intValueExact(); }
        catch(Exception ex) { throw new ApiException(400,"招聘保证期须为0至3650的整数天数"); }
        if(guaranteeDays<0||guaranteeDays>3650) throw new ApiException(400,"招聘保证期须为0至3650的整数天数");
        safeConfig.put("guaranteeDays",guaranteeDays);
        result.put("serviceConfig",safeConfig);
        String billingMode = text(body.getOrDefault("billingMode", "fixed"));
        if (!Set.of("fixed", "monthly").contains(billingMode)) throw new ApiException(400, "合同结算方式无效");
        result.put("billingMode", billingMode);
        String serviceFeeRule = text(body.get("serviceFeeRule"));
        if ("monthly".equals(billingMode) && !serviceFeeRule.isBlank()) {
            if (serviceFeeRule.length() > 64 || jdbc.queryForObject(
                    "SELECT COUNT(*) FROM sys_dict_data WHERE dict_type='ServiceFeeRules' AND dict_value=? AND status='0'",
                    Integer.class, serviceFeeRule) == 0) throw new ApiException(400, "服务费规则无效或已停用");
            result.put("serviceFeeRule", serviceFeeRule);
        } else result.put("serviceFeeRule", null);
        String pricingMode="monthly".equals(billingMode)?text(config.getOrDefault("pricingMode","separate")):"separate";
        if(!Set.of("separate","bundled").contains(pricingMode))throw new ApiException(400,"计价口径无效");
        if("bundled".equals(pricingMode)&&(!ContractServiceFeeRule.management(serviceFeeRule)||ContractServiceFeeRule.percentage(serviceFeeRule)))throw new ApiException(400,"综合包干报价请选择单价乘工作量的管理费规则");
        safeConfig.put("pricingMode",pricingMode);
        if("monthly".equals(billingMode) && ContractServiceFeeRule.management(serviceFeeRule)) {
            String managementUnit=ContractServiceFeeRule.unit(serviceFeeRule,config);
            if(!Set.of("m","t","h","c").contains(managementUnit) || jdbc.queryForObject("SELECT COUNT(*) FROM sys_dict_data WHERE dict_type='FeeJldw' AND dict_value=? AND status='0'",Integer.class,managementUnit)==0)
                throw new ApiException(400,"请选择有效的管理费计量单位");
            safeConfig.put("managementFeeUnit",managementUnit);
        }
        String template=ContractServiceFeeRule.settlementTemplate(serviceFeeRule,text(body.get("settlementTemplate")));
        if("monthly".equals(billingMode)) {
            if(template.isBlank()) template=defaultSettlementTemplate(service);
            if(!Set.of("payroll_service_fee_percentage","unit_price_quantity","person_acceptance_amount").contains(template)) throw new ApiException(400,"请选择适用的月度结算模板");
        } else template=null;
        result.put("settlementTemplate",template);
        BigDecimal amount = "monthly".equals(billingMode) && blank(body.get("amount")) ? BigDecimal.ZERO : money(body.get("amount"));
        if ("monthly".equals(billingMode) ? amount.signum()<0 : amount.signum()<=0) throw new ApiException(400,"monthly".equals(billingMode)?"预估年金额不能小于0":"合同金额必须大于0");
        result.put("amount", amount);
        LocalDate start = date(body.get("startDate"), "开始日期");
        LocalDate end = date(body.get("endDate"), "结束日期");
        if (end.isBefore(start)) throw new ApiException(400, "合同结束日期不能早于开始日期");
        result.put("startDate", Date.valueOf(start));
        result.put("endDate", Date.valueOf(end));
        result.put("attachment", limited(body.get("attachment"), 8000, "合同附件"));
        String remark=limited(body.get("remark"),2000,"合同备注"),basis=limited(config.get("billingBasis"),500,"计费口径说明");
        if(!basis.isBlank() && !remark.contains(basis)) remark=(remark.isBlank()?"":remark+"\n")+"计费口径说明\n"+basis;
        result.put("remark",limited(remark,2000,"合同备注"));
        List<Map<String, Object>> terms = readTerms(body.get("feeTerms"));
        if ("monthly".equals(billingMode)) terms = new ArrayList<>();
        if (terms.size() > 100) throw new ApiException(400, "收费条款不能超过100条");
        Set<String> keys = new HashSet<>();
        for (Map<String, Object> term : terms) {
            String key = text(term.get("key"));
            if (blank(key)) key = UUID.randomUUID().toString();
            if (!key.matches("[A-Za-z0-9_-]{1,64}") || !keys.add(key)) throw new ApiException(400, "收费条款标识重复或无效");
            term.put("key", key);
            term.put("title", required(term.get("title"), 200, "收费名称"));
            term.put("trigger", required(term.get("trigger"), 500, "收费触发条件"));
            term.put("remark", limited(term.get("remark"), 1000, "收费说明"));
            String mode = text(term.getOrDefault("chargeMode", "fixed"));
            if (!Set.of("fixed", "rate").contains(mode)) throw new ApiException(400, "计费方式无效");
            term.put("chargeMode", mode);
            BigDecimal fee = money(term.get("amount"));
            if ("rate".equals(mode)) {
                BigDecimal base = money(term.get("baseAmount"));
                BigDecimal rate = money(term.get("rate"));
                if (base.signum() <= 0 || rate.signum() <= 0 || rate.compareTo(BigDecimal.valueOf(100)) > 0) throw new ApiException(400, "比例计费须填写有效基数和0至100之间的比例");
                fee = base.multiply(rate).divide(BigDecimal.valueOf(100), 2, RoundingMode.HALF_UP);
                term.put("baseAmount", base);
                term.put("rate", rate);
            }
            if (fee.signum() <= 0) throw new ApiException(400, "收费金额必须大于0");
            term.put("amount", fee);
            term.put("dueDate", date(term.get("dueDate"), "收费到期日").toString());
            long guarantee = number(term.get("guaranteeDays"));
            if (guarantee < 0 || guarantee > 3650) throw new ApiException(400, "保证期须在0至3650天之间");
            term.put("guaranteeDays", guarantee);
        }
        result.put("feeTerms", terms);
        return result;
    }

    private String defaultSettlementTemplate(String serviceType) {
        return "unit_price_quantity";
    }

    private String serviceTypeLabel(String code) {
        var labels = jdbc.query("SELECT dict_label FROM sys_dict_data WHERE dict_type=? AND dict_value=?",
                (rs, rowNum) -> rs.getString(1), ContractServiceType.DICT_TYPE, code);
        if(!labels.isEmpty())return labels.get(0);
        var archived=jdbc.query("SELECT dict_label FROM oa_contract_service_type_archive WHERE dict_value=?",(rs,rowNum)->rs.getString(1),code);
        if(!archived.isEmpty())return archived.get(0);
        String canonical=ContractServiceType.code(code);
        return canonical.equals(code)?code:serviceTypeLabel(canonical);
    }

    private String serviceFeeRuleLabel(String code) {
        if (blank(code)) return "";
        var labels = jdbc.query("SELECT dict_label FROM sys_dict_data WHERE dict_type='ServiceFeeRules' AND dict_value=?",
                (rs, rowNum) -> rs.getString(1), code);
        return labels.isEmpty() ? code : labels.get(0);
    }

    private String managementFeeUnitLabel(String code) {
        if(blank(code)) return "";
        var labels=jdbc.query("SELECT dict_label FROM sys_dict_data WHERE dict_type='FeeJldw' AND dict_value=?",(rs,rowNum)->rs.getString(1),code);
        return labels.isEmpty()?code:labels.get(0);
    }

    private void protectPaidTerms(long id, Map<String, Object> fields) {
        Map<String, BigDecimal> amounts = new LinkedHashMap<>();
        readTerms(fields.get("feeTerms")).forEach(term -> amounts.put(text(term.get("key")), money(term.get("amount"))));
        List<Map<String,Object>> obligations = JdbcMaps.camelCase(jdbc.queryForList("""
                SELECT term_key,
                  (SELECT COALESCE(SUM(amount),0) FROM oa_crm_contract_receipt r
                    WHERE r.contract_id=c.contract_id AND r.term_key=c.term_key) AS net_received,
                  (SELECT COALESCE(SUM(amount),0) FROM oa_finance_record w WHERE w.contract_id=c.contract_id
                    AND w.term_key=c.term_key AND w.record_type='writeoff' AND w.status IN ('approving','approved','confirmed')) AS writeoff_amount,
                  (SELECT COALESCE(SUM(amount),0) FROM oa_finance_record i WHERE i.contract_id=c.contract_id
                    AND i.term_key=c.term_key AND i.record_type='invoice' AND i.status IN ('approving','approved','confirmed')) AS invoiced_amount
                FROM (SELECT DISTINCT term_key, contract_id FROM oa_crm_contract_receipt WHERE contract_id=?
                      UNION SELECT DISTINCT term_key, contract_id FROM oa_finance_record WHERE contract_id=?) c
                """, id,id));
        for (Map<String, Object> paid : obligations) {
            BigDecimal cashAndWriteoff = money(paid.get("netReceived")).add(money(paid.get("writeoffAmount")));
            BigDecimal protectedAmount = cashAndWriteoff.max(money(paid.get("invoicedAmount")));
            if (!amounts.containsKey(text(paid.get("termKey"))) || amounts.get(text(paid.get("termKey"))).compareTo(protectedAmount) < 0) {
                throw new ApiException(409, "已收款条款不能删除，条款金额不能低于已收金额");
            }
        }
    }

    private BigDecimal netReceived(long contractId, String termKey) {
        String suffix = termKey == null ? "" : " AND term_key = ?";
        Object[] args = termKey == null ? new Object[] {contractId} : new Object[] {contractId, termKey};
        BigDecimal received = jdbc.queryForObject("SELECT COALESCE(SUM(amount), 0) FROM oa_crm_contract_receipt WHERE contract_id = ?" + suffix, BigDecimal.class, args);
        return received == null ? BigDecimal.ZERO : received;
    }

    private boolean hasSignedRenewal(long id, LocalDate end) {
        for (Map<String, Object> child : JdbcMaps.camelCase(jdbc.queryForList(
                "SELECT * FROM oa_crm_contract WHERE parent_contract_id = ? AND effective_version > 0", id))) {
            Map<String, Object> current = effective(child);
            if (!date(current.get("startDate"), "开始日期").isAfter(end.plusDays(1)) && date(current.get("endDate"), "结束日期").isAfter(end)) return true;
        }
        return false;
    }

    private Map<String, Object> reminder(Map<String, Object> row, String key, String type, String title, String level, String reason, LocalDate due) {
        Map<String, Object> item = new LinkedHashMap<>();
        item.put("taskId", "crm-contract-" + row.get("id") + "-" + key);
        item.put("contractId", row.get("id"));
        item.put("contractName", row.get("name"));
        item.put("customerId", row.get("customerId"));
        item.put("customerName", row.get("customerName"));
        item.put("ownerUserId", row.get("ownerUserId"));
        item.put("ownerUserName", row.get("ownerUserName"));
        item.put("riskType", type);
        item.put("title", title);
        item.put("level", level);
        item.put("reason", reason);
        item.put("dueDate", due.toString());
        item.put("status", "todo");
        item.put("source", "contract");
        return item;
    }

    private void validateOpportunity(long opportunityId, long customerId) {
        // Match the business ID exposed by the opportunity API, not the storage row ID.
        List<Map<String, Object>> matches = parityRecords.rows("/project/business/list").stream()
                .filter(row -> String.valueOf(opportunityId).equals(text(row.get("id"))))
                .toList();
        if (matches.isEmpty()) throw new ApiException(404, "关联商机不存在或已删除，请刷新商机后重试");
        if (matches.size() > 1) throw new ApiException(409, "商机标识重复，无法确定合同来源，请联系管理员核对商机数据");
        Map<String, Object> opportunity = matches.get(0);
        if (!scopes.canAccess(AuthContext.userId(),
                opportunity.containsKey("deptId") ? opportunity.get("deptId") : opportunity.get("dept_id"),
                opportunity.get("ownerUserId"), opportunity.get("ownerUserName"), opportunity.get("createBy"))) {
            throw new ApiException(403, "无权访问关联商机，无法从该商机创建合同");
        }
        long opportunityCustomerId;
        try {
            opportunityCustomerId = Long.parseLong(text(opportunity.get("customerId")).trim());
        } catch (NumberFormatException exception) {
            throw new ApiException(400, "商机未关联有效客户，请先在商机中关联客户后再创建合同");
        }
        if (opportunityCustomerId <= 0) throw new ApiException(400, "商机未关联有效客户，请先在商机中关联客户后再创建合同");
        if (opportunityCustomerId != customerId) throw new ApiException(400, "商机关联客户与合同客户不一致，请核对商机的关联客户");
    }

    private void expectRevision(Map<String, Object> row, Map<String, Object> body) {
        if (!body.containsKey("revision") || number(body.get("revision")) != number(row.get("revision"))) throw new ApiException(409, "合同已更新，请刷新后重试");
    }

    private void expectStatus(Map<String, Object> row, String... statuses) {
        if (!Set.of(statuses).contains(text(row.get("status")))) throw new ApiException(409, "当前合同状态不允许该操作，请刷新");
    }

    private String approvalTask(long id, long version) { return "crm-contract-approval-" + id + "-v" + version; }
    private boolean blank(Object value) { return value == null || text(value).isBlank(); }
    private String text(Object value) { return value == null ? "" : String.valueOf(value); }
    private long number(Object value) {
        if (blank(value)) return 0L;
        try { return Long.parseLong(text(value)); } catch (Exception e) { throw new ApiException(400, "整数参数无效"); }
    }
    private String required(Object value, int max, String label) {
        String result = limited(value, max, label).trim();
        if (result.isBlank()) throw new ApiException(400, label + "不能为空");
        return result;
    }
    private String limited(Object value, int max, String label) {
        String result = text(value);
        if (result.length() > max) throw new ApiException(400, label + "长度不能超过" + max + "字");
        return result;
    }
    private BigDecimal money(Object value) {
        try {
            BigDecimal amount = new BigDecimal(text(value)).setScale(2, RoundingMode.HALF_UP);
            if (amount.abs().compareTo(new BigDecimal("9999999999999999.99")) > 0) throw new IllegalArgumentException();
            return amount;
        } catch (Exception e) { throw new ApiException(400, "金额或比例格式无效"); }
    }
    private LocalDate date(Object value, String label) {
        try { return LocalDate.parse(text(value).substring(0, 10)); }
        catch (Exception e) { throw new ApiException(400, label + "格式无效"); }
    }
    private String json(Object value) {
        try { return mapper.writeValueAsString(value); }
        catch (Exception e) { throw new ApiException(400, "合同数据格式无效"); }
    }
    private void event(Map<String, Object> row, String action, String reason, String operator) {
        try {
            jdbc.update("INSERT INTO oa_crm_contract_history(customer_id,contract_id,action,reason,payload_json,operator_name) VALUES(?,?,?,?,?,?)",
                    row.get("customerId"), row.get("id"), action, reason == null ? "" : reason,
                    mapper.writeValueAsString(row), operator);
        } catch (com.fasterxml.jackson.core.JsonProcessingException e) {
            throw new ApiException(500, "合同操作记录保存失败");
        }
    }
    private Map<String, Object> readMap(Object value) {
        if (value == null || text(value).isBlank()) return new LinkedHashMap<>();
        try { return mapper.readValue(value instanceof String string?string:json(value), new TypeReference<LinkedHashMap<String, Object>>() {}); }
        catch (Exception e) { throw new ApiException(400, "合同快照格式无效"); }
    }
    private List<Map<String, Object>> readTerms(Object value) {
        if (value == null) return new ArrayList<>();
        try { return mapper.readValue(value instanceof String ? (String) value : json(value), new TypeReference<ArrayList<Map<String, Object>>>() {}); }
        catch (Exception e) { throw new ApiException(400, "收费条款格式无效"); }
    }
}
