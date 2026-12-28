package com.seal.oa;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.seal.oa.common.ApiException;
import com.seal.oa.oa.CrmContractService;
import com.seal.oa.system.ModuleActionService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest(properties = "spring.datasource.url=jdbc:h2:mem:umm_oa_contracts;MODE=MySQL;DATABASE_TO_LOWER=TRUE;CASE_INSENSITIVE_IDENTIFIERS=TRUE;DB_CLOSE_DELAY=-1")
@AutoConfigureMockMvc
@Transactional
class CustomerContractIntegrationTest {
    @Autowired MockMvc mvc;
    @Autowired ObjectMapper mapper;
    @Autowired JdbcTemplate jdbc;
    @Autowired CrmContractService contracts;
    @Autowired com.seal.oa.oa.CustomerAccessService customerAccess;
    @Autowired com.seal.oa.oa.ContractServiceTypeMigration contractServiceTypeMigration;
    @Autowired ModuleActionService moduleActions;
    @Autowired com.seal.oa.oa.CustomerFinanceService finance;
    @Autowired com.seal.oa.workflow.WorkflowActionService workflowActions;
    String admin;
    String reviewer;
    String outsider;
    final String base = "/project/crm/contracts";
    final LocalDate today = LocalDate.now(ZoneId.of("Asia/Shanghai"));

    @BeforeEach
    void setup() throws Exception {
        jdbc.update("INSERT INTO sys_role (role_id, role_name, role_key, data_scope) VALUES (991, '合同审批测试', 'contract_test', '5')");
        for (long id : List.of(901L, 902L)) {
            jdbc.update("""
                    INSERT INTO sys_user (user_id, tenant_id, dept_id, user_name, nick_name, password, status, del_flag)
                    SELECT ?, 1, 325, ?, ?, password, '0', '0' FROM sys_user WHERE user_id = 4
                    """, id, "17690000" + id, "合同审批员" + id);
            jdbc.update("INSERT INTO sys_user_role (user_id, role_id) VALUES (?, 991)", id);
        }
        jdbc.update("INSERT INTO sys_role_module (role_id, module_id) VALUES (991, 341202)");
        jdbc.update("INSERT INTO sys_role_module_action (role_id, module_id, action_code) VALUES (991, 341202, 'approve')");
        admin = login("13610316814");
        reviewer = login("17690000901");
        outsider = login("17690000902");
        publishContractFlow("17690000901");
    }

    @Test
    void moduleTreeShowsOneContractEntryAndKeepsLegacyPermissionModulesHidden() throws Exception {
        JsonNode roots = call(admin, get("/getRouters"), null, 200).path("data");
        JsonNode root = find(roots, 340310);
        assertNotNull(root);
        assertEquals("客户与合同管理", root.path("moduleName").asText());
        JsonNode group = find(root.path("children"), 341200);
        assertTrue(group.path("hidden").asBoolean());
        assertEquals("/crm/contracts/list", group.path("redirect").asText());
        assertEquals(4, group.path("children").size());
        JsonNode list = find(root.path("children"), 341201);
        assertEquals(340310, list.path("parentId").asInt());
        assertEquals("contracts/list", list.path("path").asText());
        assertFalse(list.path("hidden").asBoolean());
        for (long module : List.of(341202L, 341203L, 341204L, 341205L)) {
            assertTrue(find(roots, module).path("hidden").asBoolean());
        }
        assertEquals(340310, find(root.path("children"), 341101).path("parentId").asInt());
        assertEquals("eos/crm/contract/fees", find(roots, 341203).path("component").asText());
        assertEquals(1, jdbc.queryForObject("SELECT COUNT(*) FROM sys_module_action WHERE module_id = 341202 AND action_code = 'approve'", Integer.class));
    }

    @Test
    void monthlyContractUsesActualMonthlySettlementAsReceivableSource() throws Exception {
        jdbc.update("INSERT INTO sys_dict_data (dict_label,dict_value,dict_type) VALUES ('按实际服务费结算','actual_service_fee','ServiceFeeRules')");
        long customer = createCustomer("月结合同集成测试客户");
        Map<String,Object> request = payload(customer);
        request.put("billingMode", "monthly");
        request.put("serviceFeeRule", "actual_service_fee");
        request.put("settlementTemplate", "person_acceptance_amount");
        request.put("serviceConfig", Map.of("payrollService",true));
        request.put("feeTerms", List.of());
        JsonNode draft = call(admin, post(base), request, 200).path("data");
        long id = draft.path("id").asLong();
        assertEquals("actual_service_fee", draft.path("serviceFeeRule").asText());
        JsonNode pending = action(admin, id, "submit", Map.of("revision", draft.path("revision").asInt()));
        JsonNode approved = completeContract(reviewer, id, Map.of("revision", pending.path("revision").asInt(), "decision", "approved"));
        JsonNode active = action(admin, id, "sign", Map.of("revision", approved.path("revision").asInt(), "signedDate", today.toString()));
        assertEquals("monthly", active.path("billingMode").asText());
        assertEquals("actual_service_fee", active.path("serviceFeeRule").asText());
        assertEquals("按实际服务费结算", active.path("serviceFeeRuleLabel").asText());
        assertEquals(0, active.path("effectiveFeeTerms").size());
        assertEquals(0,jdbc.queryForObject("SELECT COUNT(*) FROM oa_delivery_project WHERE contract_id=?",Integer.class,id));
        jdbc.update("INSERT INTO oa_delivery_project(customer_id,contract_id,code,name,service_type,target_date,status,create_by) VALUES(?,?,?,'月结测试项目','payroll_only',?,'active',1)",customer,id,"MONTHLY-"+id,today.plusDays(15));
        long project=jdbc.queryForObject("SELECT id FROM oa_delivery_project WHERE contract_id=?",Long.class,id);

        com.seal.oa.auth.AuthContext.set(new com.seal.oa.auth.AuthContext.CurrentUser(1L, "13610316814"));
        try {
            var statement=finance.saveMonthlySettlement(Map.of("contractId", id, "projectId",project,"serviceMonth", today.toString().substring(0, 7),
                    "dueDate", today.plusDays(30).toString(),
                    "settlementDetails",Map.of("lines",List.of(Map.of("name","本月服务","amount",725,"payrollAmount",600))),
                    "statementAttachment", "[{\"name\":\"客户账单.xlsx\",\"url\":\"/profile/customer-bill.xlsx\",\"fileName\":\"/profile/customer-bill.xlsx\"}]",
                    "statementSummary", "客户提供的上月员工账单"));
            assertEquals("draft",statement.get("status"));
            workflowActions.execute(new LinkedHashMap<>(Map.of("moduleId",341400,"actionCode","statement_confirm","submissionKey","contract_test_"+UUID.randomUUID(),"payload",Map.of("statementId",statement.get("id"),"revision",statement.get("revision")))));
            assertThrows(ApiException.class, () -> finance.reconcileMonthlySettlement(id, today.toString().substring(0, 7), Map.of()));
        } finally {
            com.seal.oa.auth.AuthContext.clear();
        }
        JsonNode ledger = call(admin, get("/project/crm/finance/ledger").param("contractId", String.valueOf(id)), null, 200).path("data").path("rows").get(0);
        String termKey = "month-" + today.toString().substring(0, 7).replace("-", "")+"-p"+project;
        assertEquals(termKey, ledger.path("termKey").asText());
        assertEquals(725, ledger.path("receivableAmount").asInt());
        assertEquals("monthly", ledger.path("billingMode").asText());
        assertEquals("按月结算", ledger.path("billingModeLabel").asText());
        assertEquals(today.toString().substring(0, 7), ledger.path("serviceMonth").asText());
        JsonNode invoiceSource = call(admin, get("/project/crm/finance/options"), null, 200).path("data").path("sources");
        JsonNode monthlySource = invoiceSource.findParents("sourceKey").stream()
                .filter(source -> source.path("sourceKey").asText().equals("contract:" + id + ":" + termKey))
                .findFirst().orElseThrow();
        assertEquals("monthly", monthlySource.path("billingMode").asText());
        assertEquals(today.toString().substring(0, 7), monthlySource.path("serviceMonth").asText());
        assertEquals("客户提供的上月员工账单", monthlySource.path("statementSummary").asText());
        assertEquals(125, monthlySource.path("commissionableAmount").asInt());
        assertTrue(monthlySource.path("statementAttachment").asText().contains("customer-bill.xlsx"));
        JsonNode detail = call(admin, get(base + "/" + id), null, 200).path("data");
        assertEquals(termKey, detail.path("effectiveFeeTerms").get(0).path("key").asText());
    }

    @Test
    void managementUnitIsDictionaryValidatedAndTheSignedUnitSurvivesDraftChanges() throws Exception {
        jdbc.update("INSERT INTO sys_dict_data(dict_label,dict_value,dict_type) VALUES('已改名的管理方案','Fee6','ServiceFeeRules')");
        jdbc.update("INSERT INTO sys_dict_data(dict_label,dict_value,dict_type) VALUES('代发比例','Fee5','ServiceFeeRules')");
        jdbc.update("INSERT INTO sys_dict_data(dict_label,dict_value,dict_type) VALUES('小时计费','h','FeeJldw')");
        long customer=createCustomer("管理费联动客户");
        var request=payload(customer);request.put("billingMode","monthly");request.put("serviceFeeRule","Fee6");request.put("feeTerms",List.of());
        call(admin,post(base),request,400);
        request.put("serviceConfig",Map.of("managementFeeUnit","not-a-unit","serviceFeePercent",2));
        call(admin,post(base),request,400);
        request.put("serviceConfig",Map.of("managementFeeUnit","h","serviceFeePercent",2));
        var draft=call(admin,post(base),request,200).path("data");long id=draft.path("id").asLong();
        assertEquals("h",draft.path("serviceConfig").path("managementFeeUnit").asText());
        var pending=action(admin,id,"submit",Map.of("revision",draft.path("revision").asInt()));
        var approved=completeContract(reviewer,id,Map.of("revision",pending.path("revision").asInt(),"decision","approved"));
        var active=action(admin,id,"sign",Map.of("revision",approved.path("revision").asInt(),"signedDate",today.toString()));
        assertEquals("h",active.path("effectiveServiceConfig").path("managementFeeUnit").asText());
        assertEquals("小时计费",active.path("managementFeeUnitLabel").asText());
        var revision=action(admin,id,"revision",Map.of("revision",active.path("revision").asInt()));
        request.put("serviceFeeRule","Fee5");request.put("revision",revision.path("revision").asInt());
        var changed=call(admin,put(base+"/"+id),request,200).path("data");
        assertFalse(changed.path("serviceConfig").has("managementFeeUnit"));
        assertEquals("h",changed.path("effectiveServiceConfig").path("managementFeeUnit").asText());
    }

    @Test
    void monthlyAnnualEstimateIsOptionalAndRemovedContractFieldsCannotControlWorkflow() throws Exception {
        long customer=createCustomer("简化月结合同客户");
        var request=payload(customer);request.put("billingMode","monthly");request.put("serviceFeeRule","Fee7");request.put("amount",null);request.put("settlementTemplate","payroll_service_fee_percentage");
        request.put("serviceConfig",Map.of("billingBasis","服务费按双方确认的含税金额结算","serviceJdRequired",false,"riskSharing","full","responsibility","partial"));
        var draft=call(admin,post(base),request,200).path("data");long id=draft.path("id").asLong();
        assertEquals(0,draft.path("amount").asInt());
        assertEquals("person_acceptance_amount",draft.path("settlementTemplate").asText());
        assertTrue(draft.path("remark").asText().contains("服务费按双方确认的含税金额结算"));
        assertFalse(draft.path("serviceConfig").has("billingBasis"));
        assertFalse(draft.path("serviceConfig").has("serviceJdRequired"));
        assertFalse(draft.path("serviceConfig").has("riskSharing"));
        assertEquals("partial",draft.path("serviceConfig").path("responsibility").asText());
        var pending=action(admin,id,"submit",Map.of("revision",draft.path("revision").asInt()));
        var approved=completeContract(reviewer,id,Map.of("revision",pending.path("revision").asInt(),"decision","approved"));
        var active=action(admin,id,"sign",Map.of("revision",approved.path("revision").asInt(),"signedDate",today.toString()));
        assertEquals(0,active.path("effectiveAmount").asInt());
        var fixed=payload(customer);fixed.put("amount",0);call(admin,post(base),fixed,400);
    }

    @Test
    void entryMigrationPreservesActionsAndDoesNotRestoreRevokedAccess() {
        jdbc.update("INSERT INTO sys_role (role_id, role_name, role_key, data_scope) VALUES (992, '财务入口迁移测试', 'contract_navigation_test', '5')");
        for (long module : List.of(341203L, 341204L, 341205L)) {
            jdbc.update("INSERT INTO sys_role_module (role_id, module_id) VALUES (992, ?)", module);
        }
        jdbc.update("INSERT INTO sys_role_module_action (role_id, module_id, action_code) VALUES (992, 341203, 'receive')");
        jdbc.update("DELETE FROM sys_permission_migration WHERE migration_key = 'contract_navigation_consolidation_v1'");
        moduleActions.bootstrap();
        assertEquals(1, jdbc.queryForObject("SELECT COUNT(*) FROM sys_role_module WHERE role_id = 991 AND module_id = 340341", Integer.class));
        assertEquals(2, jdbc.queryForObject("SELECT COUNT(*) FROM sys_role_module WHERE role_id = 992 AND module_id IN (341201, 341101)", Integer.class));
        assertEquals(1, jdbc.queryForObject("SELECT COUNT(*) FROM sys_role_module_action WHERE role_id = 992", Integer.class));
        assertEquals("5", jdbc.queryForObject("SELECT data_scope FROM sys_role WHERE role_id = 992", String.class));
        assertEquals(1, jdbc.queryForObject("SELECT COUNT(*) FROM sys_role_module_action WHERE role_id = 991 AND module_id = 341202 AND action_code = 'approve'", Integer.class));
        jdbc.update("DELETE FROM sys_role_module WHERE role_id = 991 AND module_id = 340341");
        jdbc.update("DELETE FROM sys_role_module WHERE role_id = 992 AND module_id IN (341201, 341101)");
        moduleActions.bootstrap();
        assertEquals(0, jdbc.queryForObject("SELECT COUNT(*) FROM sys_role_module WHERE role_id = 991 AND module_id = 340341", Integer.class));
        assertEquals(0, jdbc.queryForObject("SELECT COUNT(*) FROM sys_role_module WHERE role_id = 992 AND module_id IN (341201, 341101)", Integer.class));
        assertEquals(3, jdbc.queryForObject("SELECT COUNT(*) FROM sys_role_module WHERE role_id = 992 AND module_id IN (341203, 341204, 341205)", Integer.class));
    }

    @Test
    void unifiedContractFilterRunsBeforePaginationAndIncludesLegacyTasks() throws Exception {
        long customer = createCustomer("统一待办筛选客户");
        List<Long> contractIds = new ArrayList<>();
        for (int index = 0; index < 3; index++) {
            long id = createDraft(customer).path("id").asLong();
            action(admin, id, "submit", Map.of("revision", 0));
            contractIds.add(id);
        }
        long legacyId = createDraft(customer).path("id").asLong();
        contractIds.add(legacyId);
        jdbc.update("INSERT INTO oa_todo (tenant_id, user_id, title, business_type, business_id, task_id, status) VALUES (1, 901, '历史合同审批筛选', 'crmContractApproval', ?, 'legacy-contract-filter', 'todo')", legacyId);
        for (int index = 0; index < 12; index++) {
            jdbc.update("INSERT INTO oa_todo (tenant_id, user_id, title, business_type, business_id, task_id, status) VALUES (1, 901, '无关客户风险', 'crmRisk', ?, ?, 'todo')", customer, "unrelated-risk-" + index);
        }
        List<Long> foundIds = new ArrayList<>();
        for (int page = 1; page <= 2; page++) {
            JsonNode response = call(reviewer, get("/project/activity/taskWaitList").param("businessCategory", "contract")
                    .param("pageNum", String.valueOf(page)).param("pageSize", "2"), null, 200);
            assertEquals(4, response.path("total").asInt());
            assertEquals(16, response.path("unfilteredTotal").asInt());
            assertEquals(2, response.path("rows").size());
            for (JsonNode row : response.path("rows")) foundIds.add(row.path("form").path("contractId").asLong());
        }
        assertEquals(contractIds.stream().sorted().toList(), foundIds.stream().sorted().toList());
        JsonNode legacy = call(reviewer, get("/project/activity/taskWaitList").param("businessCategory", "contract").param("queryAll", "历史合同审批筛选"), null, 200);
        assertEquals(1, legacy.path("total").asInt());
        assertEquals("crmContractApproval", legacy.path("rows").get(0).path("businessType").asText());
        assertEquals(0, call(outsider, get("/project/activity/taskWaitList").param("businessCategory", "contract"), null, 200).path("total").asInt());
        assertEquals(0, call(reviewer, get("/project/activity/taskWaitList").param("businessCategory", "contract").param("queryAll", "不存在的合同筛选"), null, 200).path("total").asInt());
    }

    @Test
    void contractServiceTypeUsesStableCodeAndReadsTheCurrentDictionaryLabel() throws Exception {
        long customer = createCustomer("合同类型编码客户");
        var body = payload(customer);
        body.put("serviceType", "full_risk_transfer");

        var contract = contracts.create(body);
        long id = ((Number) contract.get("id")).longValue();

        assertEquals("full_risk_transfer", jdbc.queryForObject(
                "SELECT service_type FROM oa_crm_contract WHERE id=?", String.class, id));
        jdbc.update("UPDATE sys_dict_data SET dict_label='风险整体转移服务' WHERE dict_type='crm_contract_service_type' AND dict_value='full_risk_transfer'");
        var detail = contracts.detail(id);
        assertEquals("full_risk_transfer", detail.get("serviceType"));
        assertEquals("风险整体转移服务", detail.get("serviceTypeLabel"));
    }

    @Test
    void configurableClassificationPreservesServicesAndIndependentResponsibility() throws Exception {
        call(admin,post("/system/dict/data"),Map.of("dictType","crm_contract_service_type","dictValue","custom_service","dictLabel","自定义服务","status","0"),200);
        var request=payload(createCustomer("独立责任合同客户"));request.put("serviceType","custom_service");
        request.put("serviceConfig",Map.of("recruitmentRequired",true,"payrollService",true,"taxMethod","difference","taxRate",5,"responsibility","partial"));
        var draft=call(admin,post(base),request,200).path("data");long id=draft.path("id").asLong();
        assertEquals("partial",draft.path("serviceConfig").path("responsibility").asText());
        request.put("revision",draft.path("revision").asInt());request.put("serviceType","social_insurance_only");
        request.remove("serviceConfig");
        var changed=call(admin,put(base+"/"+id),request,200).path("data");
        assertEquals(draft.path("serviceConfig"),changed.path("serviceConfig"));
        jdbc.update("UPDATE sys_dict_data SET status='1' WHERE dict_type='crm_contract_service_type' AND dict_value='social_insurance_only'");
        request.put("revision",changed.path("revision").asInt());request.put("name","停用分类仍可修改原合同");
        call(admin,put(base+"/"+id),request,200);
        call(admin,post(base),request,400);
        request.put("serviceType","custom_service");request.put("serviceConfig",Map.of("responsibility","invalid"));
        call(admin,post(base),request,400);
    }

    @Test
    void replacingUsedClassificationKeepsPendingApprovalAndFrozenSnapshot() throws Exception {
        var draft=createDraft(createCustomer("分类替换在途审批客户"));long id=draft.path("id").asLong();
        var pending=action(admin,id,"submit",Map.of("revision",draft.path("revision").asInt()));
        String snapshot=jdbc.queryForObject("SELECT snapshot_json FROM oa_crm_contract_version WHERE contract_id=?",String.class,id);
        String config=jdbc.queryForObject("SELECT service_config_json FROM oa_crm_contract WHERE id=?",String.class,id);
        long code=jdbc.queryForObject("SELECT dict_code FROM sys_dict_data WHERE dict_type='crm_contract_service_type' AND dict_value='full_risk_transfer'",Long.class);
        call(admin,delete("/system/dict/data/"+code),null,409);
        call(admin,post("/system/dict/data/"+code+"/replace"),Map.of("replacementValue","position_outsourcing"),200);
        assertEquals("position_outsourcing",jdbc.queryForObject("SELECT service_type FROM oa_crm_contract WHERE id=?",String.class,id));
        assertEquals(snapshot,jdbc.queryForObject("SELECT snapshot_json FROM oa_crm_contract_version WHERE contract_id=?",String.class,id));
        assertEquals(config,jdbc.queryForObject("SELECT service_config_json FROM oa_crm_contract WHERE id=?",String.class,id));
        assertEquals(pending.path("revision").asInt(),jdbc.queryForObject("SELECT revision FROM oa_crm_contract WHERE id=?",Integer.class,id));
        assertEquals("全风险转移外包",call(admin,get(base+"/"+id),null,200).path("data").path("versions").get(0).path("snapshot").path("serviceTypeLabel").asText());
        completeContract(reviewer,id,Map.of("revision",pending.path("revision").asInt(),"decision","approved"));
        call(admin,post("/system/dict/data"),Map.of("dictType","crm_contract_service_type","dictValue","full_risk_transfer","dictLabel","禁止复用历史编码","status","0"),409);
    }

    @Test
    void batchClassificationDeletionPreflightsAllOptionsAndDoesNotReseed() throws Exception {
        call(admin,post("/system/dict/data"),Map.of("dictType","crm_contract_service_type","dictValue","unused_custom","dictLabel","未使用分类","status","0"),200);
        createDraft(createCustomer("分类批量删除客户"));
        long unused=jdbc.queryForObject("SELECT dict_code FROM sys_dict_data WHERE dict_value='unused_custom' AND dict_type='crm_contract_service_type'",Long.class);
        long used=jdbc.queryForObject("SELECT dict_code FROM sys_dict_data WHERE dict_value='full_risk_transfer' AND dict_type='crm_contract_service_type'",Long.class);
        call(admin,delete("/system/dict/data/"+unused+","+used),null,409);
        assertEquals(1,jdbc.queryForObject("SELECT COUNT(*) FROM sys_dict_data WHERE dict_code=?",Integer.class,unused));
        call(admin,delete("/system/dict/data/"+unused),null,200);
        contractServiceTypeMigration.run(null);
        assertEquals(0,jdbc.queryForObject("SELECT COUNT(*) FROM sys_dict_data WHERE dict_code=?",Integer.class,unused));
    }

    @Test
    void businessDictionariesSeedCustomerClassificationsAndKeepStoredValuesWhenLabelsChange() throws Exception {
        assertTrue(jdbc.queryForObject("SELECT COUNT(*) FROM sys_dict_data WHERE dict_type='crm_contract_service_type' AND status='0'", Integer.class)>=13);
        assertEquals(5, jdbc.queryForObject("SELECT COUNT(*) FROM sys_dict_type WHERE dict_type IN ('crm_customer_industry','crm_customer_company_scale','crm_customer_enterprise_nature','crm_customer_source','crm_customer_taxpayer_type')", Integer.class));
        jdbc.update("UPDATE sys_dict_data SET dict_label='官网线索' WHERE dict_type=? AND dict_value=?",
                com.seal.oa.system.BusinessDictionary.CUSTOMER_SOURCE, "官网咨询");
        long id = call(admin, post("/project/merchant"), Map.of("name", "客户分类字典测试", "industry", "软件与信息服务", "customerSource", "官网线索", "ownerUserId", 4), 200).path("data").asLong();
        assertEquals("官网咨询", jdbc.queryForObject("SELECT customer_source FROM oa_merchant WHERE id=?", String.class, id));
        assertEquals("官网线索", call(admin, get("/project/merchant/{id}", id), null, 200).path("data").path("customerSourceLabel").asText());
    }

    @Test
    void contractServiceTypeMigrationPreservesSnapshotsAndFreezesLegacySettingsOnce() throws Exception {
        long customer = createCustomer("合同类型迁移客户");
        long id = createDraft(customer).path("id").asLong();
        jdbc.update("UPDATE oa_crm_contract SET service_type='岗位外包' WHERE id=?", id);
        jdbc.update("INSERT INTO oa_crm_contract_version(contract_id,version_no,snapshot_json,status,submit_user_id,approval_user_id) VALUES(?,1,?,'pending',1,0)",
                id, mapper.writeValueAsString(Map.of("serviceType", "岗位外包")));

        jdbc.update("DELETE FROM sys_permission_migration WHERE migration_key='contract_service_classification_v1'");
        contractServiceTypeMigration.run(null);

        assertEquals("position_outsourcing", jdbc.queryForObject(
                "SELECT service_type FROM oa_crm_contract WHERE id=?", String.class, id));
        var snapshot = mapper.readTree(jdbc.queryForObject(
                "SELECT snapshot_json FROM oa_crm_contract_version WHERE contract_id=?", String.class, id));
        assertEquals("岗位外包", snapshot.path("serviceType").asText());
        assertFalse(snapshot.has("serviceConfig"));
        var saved=mapper.readTree(jdbc.queryForObject("SELECT config_json FROM oa_contract_service_compat WHERE contract_id=? AND version_no=1",String.class,id));
        assertTrue(saved.path("recruitmentRequired").asBoolean());
        jdbc.update("DELETE FROM sys_dict_data WHERE dict_type='crm_contract_service_type' AND dict_value='social_insurance_only'");
        contractServiceTypeMigration.run(null);
        assertEquals(0,jdbc.queryForObject("SELECT COUNT(*) FROM sys_dict_data WHERE dict_type='crm_contract_service_type' AND dict_value='social_insurance_only'",Integer.class));
        assertEquals("岗位外包",mapper.readTree(jdbc.queryForObject("SELECT snapshot_json FROM oa_crm_contract_version WHERE contract_id=?",String.class,id)).path("serviceType").asText());
    }

    @Test
    void unifiedContractsCannotUseTheLegacyApprovalEndpoint() throws Exception {
        long id = createDraft(createCustomer("统一审批入口清理客户")).path("id").asLong();
        JsonNode pending = action(admin, id, "submit", Map.of("revision", 0));
        call(reviewer, post(base + "/" + id + "/approve"), Map.of("revision", pending.path("revision").asInt(), "decision", "approved"), 409);
        assertEquals("todo", jdbc.queryForObject("SELECT status FROM oa_process_task WHERE id = ?", String.class, pending.path("workflow").path("taskId").asText()));
        assertEquals("pending", call(admin, get(base + "/" + id), null, 200).path("data").path("status").asText());
        completeContractTask(reviewer, pending, true, "统一待办通过", 200);
        assertEquals("approved", call(admin, get(base + "/" + id), null, 200).path("data").path("status").asText());
    }

    @Test
    void legacyPendingContractCanStillBeCompletedFromTodo() throws Exception {
        long customer = createCustomer("历史在途审批客户");
        long id = createDraft(customer).path("id").asLong();
        jdbc.update("UPDATE oa_crm_contract SET status = 'pending', approval_user_id = 901, submit_user_id = 1, revision = 1 WHERE id = ?", id);
        jdbc.update("INSERT INTO oa_crm_contract_version (contract_id, version_no, snapshot_json, status, submit_user_id, approval_user_id) VALUES (?, 1, ?, 'pending', 1, 901)", id, mapper.writeValueAsString(payload(customer)));
        String taskId = "crm-contract-approval-" + id + "-v1";
        jdbc.update("INSERT INTO oa_todo (tenant_id, user_id, title, business_type, business_id, task_id, status) VALUES (1, 901, '历史合同审批', 'crmContractApproval', ?, ?, 'todo')", id, taskId);
        JsonNode task = call(reviewer, get("/project/activity/taskWaitList").param("businessCategory", "contract"), null, 200).path("rows").get(0);
        assertEquals("crmContractApproval", task.path("businessType").asText());
        assertEquals("todo", task.path("status").asText());
        call(outsider, post(base + "/" + id + "/approve"), Map.of("revision", 1, "decision", "approved"), 403);
        call(reviewer, post(base + "/" + id + "/approve"), Map.of("revision", 1, "decision", "invalid", "comment", ""), 400);
        JsonNode approved = call(reviewer, post(base + "/" + id + "/approve"), Map.of("revision", 1, "decision", "approved", "comment", "历史任务办结"), 200).path("data");
        assertEquals("approved", approved.path("status").asText());
        assertEquals("approved", jdbc.queryForObject("SELECT status FROM oa_crm_contract_version WHERE contract_id = ?", String.class, id));
        assertEquals("done", jdbc.queryForObject("SELECT status FROM oa_todo WHERE task_id = ?", String.class, taskId));
        call(reviewer, post(base + "/" + id + "/approve"), Map.of("revision", 1, "decision", "approved"), 409);
    }

    @Test
    void approvalSigningAndReceiptUpdateCustomerAndPreserveTaskBoundaries() throws Exception {
        long customerId = createCustomer("合同生命周期客户");
        JsonNode draft = createDraft(customerId);
        long id = draft.path("id").asLong();
        JsonNode pending = action(admin, id, "submit", Map.of("revision", 0, "approvalUserId", 901));
        assertEquals("pending", pending.path("status").asText());
        call(admin, put(base + "/" + id), draft, 409);
        call(outsider, post(base + "/" + id + "/approve"), Map.of("revision", 1, "decision", "approved"), 403);
        JsonNode tasks = call(reviewer, get("/project/activity/taskWaitList"), null, 200).path("rows");
        JsonNode task = null;
        for (JsonNode candidate : tasks) if ("workflowAction".equals(candidate.path("businessType").asText())
                && candidate.path("form").path("contractId").asLong() == id) task = candidate;
        assertNotNull(task);
        assertEquals(id, task.path("form").path("contractId").asLong());
        assertEquals(pending.path("workflow").path("taskId").asText(), task.path("taskId").asText());
        assertEquals(0, jdbc.queryForObject("SELECT COUNT(*) FROM oa_todo WHERE business_type = 'crmContractApproval' AND business_id = ?", Integer.class, id));
        JsonNode approved = completeContract(reviewer, id, Map.of("revision", 1, "decision", "approved", "comment", "收费与保证期已核对"));
        assertEquals("approved", approved.path("status").asText());
        call(admin, post(base + "/" + id + "/sign"), Map.of("revision", 2, "signedDate", today.plusDays(1).toString()), 400);
        assertEquals(0, jdbc.queryForObject("SELECT COUNT(*) FROM oa_delivery_project WHERE contract_id=?", Integer.class,id));
        JsonNode active = action(admin, id, "sign", Map.of("revision", 2, "signedDate", today.toString()));
        assertEquals(1, active.path("effectiveVersion").asInt());
        assertEquals(0, jdbc.queryForObject("SELECT COUNT(*) FROM oa_delivery_project WHERE contract_id=?", Integer.class,id));
        assertEquals(1,jdbc.queryForObject("SELECT COUNT(*) FROM oa_todo WHERE business_type='deliveryProjectSetup' AND business_id=?",Integer.class,id));
        assertEquals(new BigDecimal("1000.00"), jdbc.queryForObject("SELECT contract_amount FROM oa_merchant WHERE id = ?", BigDecimal.class, customerId));
        call(admin, post("/project/merchant/" + customerId + "/release"), null, 409);
        call(admin, put("/project/merchant"), Map.of("id", customerId, "publicPool", "1"), 409);
        call(admin, delete("/project/merchant/" + customerId), null, 409);
        call(admin, post(base + "/" + id + "/receipts"), Map.of("termKey", "first", "amount", 1001, "receiptDate", today.toString()), 409);
        confirmReceipt(id, 400);
        assertEquals(new BigDecimal("400.00"), jdbc.queryForObject("SELECT received_amount FROM oa_merchant WHERE id = ?", BigDecimal.class, customerId));
        assertEquals("合作中", jdbc.queryForObject("SELECT cooperation_status FROM oa_merchant WHERE id = ?", String.class, customerId));
        call(admin, post(base + "/" + id + "/finish"), Map.of("revision", active.path("revision").asInt()), 409);
    }

    @Test
    void draftAmendmentKeepsEffectiveAmountsAndImmutableSnapshotsUntilSigning() throws Exception {
        long customer = createCustomer("版本隔离客户");
        JsonNode active = activate(createDraft(customer));
        long id = active.path("id").asLong();
        confirmReceipt(id, 400);
        JsonNode draft = action(admin, id, "revision", Map.of("revision", active.path("revision").asInt()));
        Map<String, Object> changed = mapper.convertValue(draft, new com.fasterxml.jackson.core.type.TypeReference<LinkedHashMap<String, Object>>() {});
        changed.put("amount", 1500);
        changed.put("feeTerms", List.of(term(1500)));
        JsonNode updated = call(admin, put(base + "/" + id), changed, 200).path("data");
        assertEquals(1000, updated.path("effectiveAmount").asInt());
        assertEquals(600, updated.path("outstandingAmount").asInt());
        assertEquals(1000, updated.path("versions").get(0).path("snapshot").path("amount").asInt());
        Map<String, Object> invalid = new LinkedHashMap<>(changed);
        invalid.put("revision", updated.path("revision").asInt());
        invalid.put("feeTerms", List.of());
        call(admin, put(base + "/" + id), invalid, 409);
        JsonNode pending = action(admin, id, "submit", Map.of("revision", updated.path("revision").asInt(), "approvalUserId", 901));
        assertEquals(1000, pending.path("effectiveAmount").asInt());
        JsonNode approved = completeContract(reviewer, id, Map.of("revision", pending.path("revision").asInt(), "decision", "approved"));
        JsonNode signed = action(admin, id, "sign", Map.of("revision", approved.path("revision").asInt(), "signedDate", today.toString()));
        assertEquals(2, signed.path("effectiveVersion").asInt());
        assertEquals(1500, signed.path("effectiveAmount").asInt());
        assertEquals(1100, signed.path("outstandingAmount").asInt());
        assertEquals(2, signed.path("versions").size());
        assertEquals(0, jdbc.queryForObject("SELECT COUNT(*) FROM oa_delivery_project WHERE contract_id=?", Integer.class,id));
    }

    @Test
    void remindersDeduplicateAndCloseOnlyAfterSourceConditionResolves() throws Exception {
        long customer = createCustomer("风险闭环客户");
        JsonNode active = activate(createDraft(customer));
        long id = active.path("id").asLong();
        JsonNode receiptDraft = call(admin, post("/project/crm/finance/receipt"), Map.of("contractId", id, "termKey", "first", "amount", 100,
                "businessDate", today.toString(), "createToken", UUID.randomUUID().toString()), 200).path("data");
        JsonNode risks = call(admin, get("/project/crm/risk/list").param("customerId", String.valueOf(customer)), null, 200);
        assertEquals(2, risks.path("rows").size());
        JsonNode overdue = java.util.stream.StreamSupport.stream(risks.path("rows").spliterator(), false)
                .filter(row -> "payment_overdue".equals(row.path("riskType").asText())).findFirst().orElseThrow();
        assertEquals("high", overdue.path("level").asText());
        assertEquals("draft", overdue.path("pendingReceiptStatus").asText());
        assertEquals(1, overdue.path("pendingReceiptCount").asInt());
        call(admin, post("/project/crm/finance/receipt/" + receiptDraft.path("id").asLong() + "/void"),
                Map.of("revision", receiptDraft.path("revision").asInt(), "reason", "移除测试用回款草稿"), 200);
        call(admin, get("/project/crm/risk/list").param("customerId", String.valueOf(customer)), null, 200);
        assertEquals(2, jdbc.queryForObject("SELECT COUNT(*) FROM oa_todo WHERE business_type = 'crmRisk' AND business_id = ? AND status = 'todo'", Integer.class, customer));
        String reminderId = "crm-contract-" + id + "-fee-first";
        call(admin, post(base + "/" + id + "/reminder-log"), Map.of("taskId", reminderId, "content", "已联系客户财务确认付款计划"), 200);
        JsonNode detail = call(admin, get(base + "/" + id), null, 200).path("data");
        assertEquals(2, detail.path("reminders").size());
        assertEquals(1, detail.path("reminderLogs").size());
        assertEquals("已联系客户财务确认付款计划", detail.path("reminderLogs").get(0).path("content").asText());
        assertEquals(2, call(admin, get("/project/crm/risk/list").param("customerId", String.valueOf(customer)), null, 200).path("rows").size());
        confirmReceipt(id, 1000);
        assertEquals(1, call(admin, get("/project/crm/risk/list").param("customerId", String.valueOf(customer)), null, 200).path("rows").size());
        assertEquals(1, call(admin, get(base + "/" + id), null, 200).path("data").path("reminders").size());
        assertEquals("done", jdbc.queryForObject("SELECT status FROM oa_todo WHERE task_id = ?", String.class, reminderId));
        // An explicitly created, unfinished project still blocks contract closure.
        createLinkedProject(id);
        call(admin,post(base+"/"+id+"/finish"),Map.of("revision",active.path("revision").asInt()),409);
        cancelDeliveryProjects(id);
        action(admin, id, "finish", Map.of("revision", active.path("revision").asInt()));
        assertEquals(0, call(admin, get("/project/crm/risk/list").param("customerId", String.valueOf(customer)), null, 200).path("rows").size());
        assertEquals(0, jdbc.queryForObject("SELECT COUNT(*) FROM oa_todo WHERE business_type = 'crmRisk' AND business_id = ? AND status = 'todo'", Integer.class, customer));
    }

    private void confirmReceipt(long contractId, int amount) throws Exception {
        JsonNode row = call(admin, post(base + "/" + contractId + "/receipts"),
                Map.of("termKey", "first", "amount", amount, "receiptDate", today.toString()), 200).path("data");
        assertEquals("draft", row.path("status").asText());
        assertEquals(0, jdbc.queryForObject("SELECT COUNT(*) FROM oa_crm_contract_receipt WHERE contract_id=?", Integer.class, contractId));
        com.seal.oa.auth.AuthContext.set(new com.seal.oa.auth.AuthContext.CurrentUser(1L, "13610316814"));
        try {
            long recordId = row.path("id").asLong();
            Map<String, Object> body = new LinkedHashMap<>(finance.detail(recordId));
            body.put("attachment", mapper.writeValueAsString(List.of(Map.of("name", "到账凭证.pdf", "url", "/profile/finance/proof.pdf", "fileName", "/profile/finance/proof.pdf"))));
            Map<String, Object> saved = finance.save("receipt", recordId, body);
            finance.execute(new com.seal.oa.workflow.WorkflowActionContext(0, com.seal.oa.oa.CustomerFinanceService.MODULE,
                    "receipt_confirm", "crm.finance.receipt_confirm", Map.of(),
                    new LinkedHashMap<>(Map.of("recordId", recordId, "revision", saved.get("revision"))), 1L, "13610316814"));
        } finally {
            com.seal.oa.auth.AuthContext.clear();
        }
    }

    @Test
    void renewalClosesOldExpiryAndRiskOwnershipFollowsCustomer() throws Exception {
        long customer = createCustomer("续约交接客户");
        JsonNode active = activate(createDraft(customer));
        long id = active.path("id").asLong();
        call(admin, get("/project/crm/risk/list").param("customerId", String.valueOf(customer)), null, 200);
        call(admin, post("/project/merchant/" + customer + "/assign"), Map.of("ownerUserId", 901), 200);
        assertEquals(2, jdbc.queryForObject("SELECT COUNT(*) FROM oa_todo WHERE business_type = 'crmRisk' AND business_id = ? AND user_id = 901 AND status = 'todo'", Integer.class, customer));
        JsonNode risks = call(admin, get("/project/crm/risk/list").param("customerId", String.valueOf(customer)), null, 200).path("rows");
        for (JsonNode risk : risks) assertEquals(901, risk.path("ownerUserId").asLong());
        Map<String, Object> renewal = payload(customer);
        renewal.put("parentContractId", id);
        renewal.put("startDate", today.plusDays(16).toString());
        renewal.put("endDate", today.plusYears(1).toString());
        Map<String, Object> futureTerm = term(1000);
        futureTerm.put("dueDate", today.plusDays(60).toString());
        renewal.put("feeTerms", List.of(futureTerm));
        activate(call(admin, post(base), renewal, 200).path("data"));
        assertEquals("done", jdbc.queryForObject("SELECT status FROM oa_todo WHERE task_id = ?", String.class, "crm-contract-" + id + "-expiry"));
        risks = call(admin, get("/project/crm/risk/list").param("customerId", String.valueOf(customer)), null, 200).path("rows");
        assertEquals(1, risks.size());
        assertEquals("payment_overdue", risks.get(0).path("riskType").asText());
    }

    @Test
    void approvalOnlyAccessIsAssignedAndMutationRequiresActionPermission() throws Exception {
        long customer = createCustomer("合同权限客户");
        JsonNode draft = createDraft(customer);
        long id = draft.path("id").asLong();
        call(reviewer, get(base + "/" + id), null, 403);
        JsonNode pending = action(admin, id, "submit", Map.of("revision", 0, "approvalUserId", 901));
        assertEquals(id, call(reviewer, get(base + "/" + id), null, 200).path("data").path("id").asLong());
        assertEquals(0, call(outsider, get(base), null, 200).path("total").asInt());
        call(outsider, get(base + "/" + id), null, 403);
        jdbc.update("INSERT INTO sys_role_module (role_id, module_id) VALUES (991, 341203)");
        call(reviewer, post(base + "/" + id + "/receipts"), Map.of("termKey", "first", "amount", 10, "receiptDate", today.toString()), 403);
        completeContractTask(reviewer, pending, false, "", 200);
        JsonNode rejected = call(admin, get(base + "/" + id), null, 200).path("data");
        assertEquals("rejected", rejected.path("status").asText());
        call(admin, delete(base + "/" + id), null, 409);
    }

    @Test
    void submissionRejectsUnbalancedFeesAndStaleUpdates() throws Exception {
        long customer = createCustomer("条款校验客户");
        Map<String, Object> payload = payload(customer);
        payload.put("feeTerms", List.of(term(900)));
        JsonNode draft = call(admin, post(base), payload, 200).path("data");
        long id = draft.path("id").asLong();
        call(admin, post(base + "/" + id + "/submit"), Map.of("revision", 0, "approvalUserId", 901), 400);
        payload.put("revision", 20);
        call(admin, put(base + "/" + id), payload, 409);
        call(admin, delete(base + "/" + id), null, 200);
    }

    @Test
    void malformedContractIdsReturnValidationErrorsInsteadOfServerErrors() throws Exception {
        for (String id : List.of("NaN", "undefined", "Infinity", "1.5", "9223372036854775808")) {
            JsonNode result = call(admin, get(base + "/" + id), null, 400);
            assertTrue(result.path("msg").asText().contains("id"));
        }
        call(admin, get(base + "/9223372036854775807"), null, 404);
    }

    @Test
    void submitActionIsDiscoverableAndUsesDesignedApproverInsteadOfCallerInput() throws Exception {
        JsonNode actions = call(admin, get("/system/module/341201/actions").param("workflowOnly", "true"), null, 200).path("data");
        boolean found = false;
        for (JsonNode action : actions) if ("submit".equals(action.path("actionCode").asText())) {
            found = true;
            assertEquals("提交审批", action.path("actionName").asText());
            assertEquals("crm.contract.submit", action.path("handlerKey").asText());
            assertEquals(0, action.path("builtin").asInt());
        }
        assertTrue(found);
        JsonNode draft = createDraft(createCustomer("流程审批人客户"));
        JsonNode pending = action(admin, draft.path("id").asLong(), "submit", Map.of("revision", 0, "approvalUserId", 902));
        assertEquals(901, pending.path("approvalUserId").asLong());
        assertTrue(pending.path("workflow").path("instanceId").asText().startsWith("biz-"));
        assertTrue(pending.path("versions").get(0).path("snapshot").path("workflowRequestId").asLong() > 0);
        call(admin, post(base + "/" + draft.path("id").asLong() + "/submit"), Map.of("revision", 0), 409);
        assertEquals(1, call(admin, get(base + "/" + draft.path("id").asLong()), null, 200).path("data").path("versions").size());
    }

    @Test
    void closingContractDesignBlocksNewSubmissionsButKeepsRunningApproval() throws Exception {
        JsonNode pendingDraft = createDraft(createCustomer("关闭设计在途客户"));
        JsonNode pending = action(admin, pendingDraft.path("id").asLong(), "submit", Map.of("revision", 0));
        call(admin, put("/system/module/341201/actions/submit"), Map.of("flowDesignEnabled", false), 200);
        jdbc.update("""
                INSERT INTO oa_workflow_setting(tenant_id,flow_key,category,description,sort_order,start_enabled,show_center,scope_type,dept_ids,include_children,revision,update_time)
                VALUES(1,'button:1:341201:submit','合同管理','',1,0,1,'all','[]',1,1,CURRENT_TIMESTAMP)
                ON DUPLICATE KEY UPDATE start_enabled=0,revision=revision+1,update_time=CURRENT_TIMESTAMP
                """);
        JsonNode newDraft = createDraft(createCustomer("关闭设计新提交客户"));
        call(admin, post(base + "/" + newDraft.path("id").asLong() + "/submit"), Map.of("revision", 0), 403);
        JsonNode unchanged = call(admin, get(base + "/" + newDraft.path("id").asLong()), null, 200).path("data");
        assertEquals("draft", unchanged.path("status").asText());
        assertEquals(0, unchanged.path("revision").asInt());
        JsonNode approved = completeContract(reviewer, pending.path("id").asLong(),
                Map.of("revision", pending.path("revision").asInt(), "decision", "approved", "comment", "在途审批继续处理"));
        assertEquals("approved", approved.path("status").asText());
    }

    @Test
    void startEndContractIsRecordedAndApprovedBySystemWithoutSigning() throws Exception {
        var process = Map.of("nodes", List.of(Map.of("id","start","type","start"),Map.of("id","end","type","end")),
                "edges", List.of(Map.of("source","start","target","end")));
        call(admin,post("/activiti/mongo/setProcess"),Map.of("menuId",341201,"actionCode","submit",
                "approvalEnabled",false,"processData",process),200);
        var draft = createDraft(createCustomer("自动通过合同客户"));
        long id = draft.path("id").asLong();
        assertTrue(call(admin,get(base+"/"+id),null,200).path("data").path("submitAutoPass").asBoolean());
        var row = call(admin,get("/system/workflows").param("keyword","合同内容审批"),null,200).path("data").path("rows").path(0);
        assertEquals("待配置",row.path("stateLabel").asText());
        assertEquals("自动通过",row.path("mode").asText());
        assertTrue(row.path("canStart").asBoolean());
        var approved = call(admin, post(base + "/" + id + "/submit"), Map.of("revision",0),200).path("data");
        assertEquals("approved",approved.path("status").asText());
        assertEquals("系统自动通过",approved.path("approvalComment").asText());
        assertEquals(0,approved.path("effectiveVersion").asInt());
        assertEquals("approved",approved.path("versions").path(0).path("status").asText());
        assertEquals("approved",approved.path("workflow").path("status").asText());
        var instance = approved.path("workflow").path("instanceId").asText();
        assertTrue(instance.startsWith("auto-"));
        assertEquals(0,jdbc.queryForObject("SELECT COUNT(*) FROM oa_process_task WHERE instance_id=? AND status='todo'", Integer.class, instance));
    }

    @Test
    void missingOrDisabledContractFlowCannotSilentlyApproveOrFreezeDraft() throws Exception {
        JsonNode draft = createDraft(createCustomer("未配置流程客户"));
        long id = draft.path("id").asLong();
        jdbc.update("UPDATE oa_module_action_flow SET approval_enabled = 0 WHERE module_id = 341201 AND action_code = 'submit'");
        call(admin, post(base + "/" + id + "/submit"), Map.of("revision", 0), 403);
        call(admin, post("/workflow/action/execute"), Map.of("moduleId", 341201, "actionCode", "submit", "payload", Map.of("contractId", id, "revision", 0)), 403);
        jdbc.update("DELETE FROM oa_module_action_flow WHERE module_id = 341201 AND action_code = 'submit'");
        call(admin, post(base + "/" + id + "/submit"), Map.of("revision", 0), 400);
        JsonNode unchanged = call(admin, get(base + "/" + id), null, 200).path("data");
        assertEquals("draft", unchanged.path("status").asText());
        assertEquals(0, unchanged.path("versions").size());
    }

    @Test
    void contractCcReachesMembersAtTheNodeAndStaysInTheirPersonalInboxAfterReading() throws Exception {
        jdbc.update("INSERT INTO sys_role(role_id,tenant_id,role_name,role_key) VALUES (992,1,'合同抄送组','contract_cc')");
        jdbc.update("INSERT INTO sys_user_role(user_id,role_id) VALUES(901,992)");
        var recipients = Map.of("enabled", true, "roleIds", List.of(992), "userIds", List.of(901));
        var flow = Map.of("nodes", List.of(
                Map.of("id","start","type","start","name","发起人"),
                Map.of("id","review","type","approval","name","合同复核","approver","17690000901","completionNotice",recipients),
                Map.of("id","notice","type","notify","name","合同结果知会","notice",Map.of("roleIds",List.of(992))),
                Map.of("id","end","type","end","name","结束")),
                "edges", List.of(Map.of("source","start","target","review"),Map.of("source","review","target","notice"),
                        Map.of("source","notice","target","end")));
        var button = Map.of("menuId",341201,"tenantAppId",1,"actionCode","submit","menuName","合同列表","processData",flow);
        var draft = new LinkedHashMap<String,Object>(button);
        draft.put("draft",true);
        for (var design : List.of(draft, button)) {
            call(admin,post("/activiti/mongo/setProcess"),design,200);
            var nodes = call(admin,post("/activiti/mongo/detailProcess"),button,200).path("processData").path("nodes");
            assertEquals(992,nodes.get(1).at("/completionNotice/roleIds/0").asInt());
            assertEquals(992,nodes.get(2).at("/notice/roleIds/0").asInt());
        }
        String copies = "/project/activity/taskCopyList";
        long id = createDraft(createCustomer("合同抄送测试客户")).path("id").asLong();
        var pending = action(admin,id,"submit",Map.of("revision",0));
        assertEquals(0,call(reviewer,get(copies),null,200).path("total").asInt());
        jdbc.update("INSERT INTO sys_user_role(user_id,role_id) VALUES(902,992)");
        completeContractTask(reviewer,pending,true,"同意",200);
        jdbc.update("DELETE FROM sys_user_role WHERE user_id=902 AND role_id=992");
        for (String recipient : List.of(reviewer, outsider)) {
            var inbox = call(recipient,get(copies).param("pageSize","1"),null,200);
            assertEquals(2,inbox.path("total").asInt());
            assertEquals(1,inbox.path("rows").size());
            assertFalse(inbox.at("/rows/0/isRead").asBoolean(true));
            assertFalse(inbox.at("/rows/0/canApprove").asBoolean(true));
            assertFalse(inbox.at("/rows/0/canHandle").asBoolean(true));
            assertEquals(1,call(recipient,get(copies).param("queryAll","合同复核"),null,200).path("total").asInt());
            assertEquals(1,call(recipient,get(copies).param("queryAll","合同结果知会"),null,200).path("total").asInt());
        }
        assertEquals(0,call(admin,get(copies),null,200).path("total").asInt());
        var inbox = call(outsider,get("/activiti/mongoWorkflow/taskCopyList"),null,200);
        long todo = inbox.at("/rows/0/id").asLong();
        String read = "/workflow/business-notices/"+todo+"/read";
        call(reviewer,post(read),null,404);
        call(outsider,post(read),null,200);
        var after = call(outsider,get(copies),null,200);
        assertEquals(2,after.path("total").asInt());
        assertTrue(after.at("/rows/0/isRead").asBoolean());
        assertFalse(after.at("/rows/1/isRead").asBoolean(true));
        assertFalse(call(reviewer,get(copies),null,200).at("/rows/0/isRead").asBoolean(true));
        var mobile = call(outsider,get("/mobile/tasks/copy"),null,200);
        assertTrue(mobile.at("/rows/0/read").asBoolean());
        call(outsider,post("/mobile/tasks/copy/"+mobile.at("/rows/1/mobileKey").asText()+"/read"),null,200);
        assertTrue(call(outsider,get(copies),null,200).at("/rows/1/isRead").asBoolean());
        assertEquals(0,call(outsider,get("/project/activity/taskWaitList"),null,200).path("total").asInt());
    }

    @Test
    void twoStepApprovalSharesTasksAndFreezesProcessDesignUntilFinalApproval() throws Exception {
        publishContractFlow("17690000901", "17690000902");
        long id = createDraft(createCustomer("两级审批客户")).path("id").asLong();
        JsonNode pending = action(admin, id, "submit", Map.of("revision", 0));
        String instanceId = pending.path("workflow").path("instanceId").asText();
        publishContractFlow("17690000901");
        JsonNode middle = completeContract(reviewer, id, Map.of("revision", pending.path("revision").asInt(), "decision", "approved", "comment", "一级审核通过"));
        assertEquals("pending", middle.path("status").asText());
        assertEquals(902, middle.path("approvalUserId").asLong());
        assertEquals(2, middle.path("workflow").path("history").size());
        assertEquals("一级审核通过", middle.path("workflow").path("history").get(0).path("comment").asText());
        call(admin, post(base + "/" + id + "/sign"), Map.of("revision", middle.path("revision").asInt(), "signedDate", today.toString()), 409);
        call(reviewer, post("/activiti/process/complete"), Map.of("instanceId", instanceId, "taskId", middle.path("workflow").path("taskId").asText(), "variables", Map.of("pass", true)), 403);
        call(outsider, post("/activiti/process/complete"), Map.of("instanceId", instanceId, "taskId", middle.path("workflow").path("taskId").asText(), "variables", Map.of("pass", true, "comment", "最终审批通过")), 200);
        JsonNode approved = call(admin, get(base + "/" + id), null, 200).path("data");
        assertEquals("approved", approved.path("status").asText());
        assertEquals("最终审批通过", approved.path("approvalComment").asText());
        assertEquals(0, approved.path("effectiveVersion").asInt());
        assertEquals("approved", jdbc.queryForObject("SELECT status FROM oa_process_instance WHERE id = ?", String.class, instanceId));
        assertEquals(0, jdbc.queryForObject("SELECT COUNT(*) FROM oa_todo WHERE process_instance_id = ? AND status = 'todo'", Integer.class, instanceId));
        assertEquals(2, call(reviewer, get(base + "/" + id), null, 200).path("data").path("workflow").path("history").size());
    }

    @Test
    void genericActionAndGenericTodoRejectThenResubmitAsANewImmutableVersion() throws Exception {
        long id = createDraft(createCustomer("统一待办退回客户")).path("id").asLong();
        JsonNode request = call(admin, post("/workflow/action/execute"), Map.of("moduleId", 341201, "actionCode", "submit", "payload", Map.of("contractId", id, "revision", 0)), 200).path("data");
        assertEquals("pendingApproval", request.path("status").asText());
        Map<String, Object> task = Map.of("instanceId", request.path("instanceId").asText(), "taskId", request.path("taskId").asText(), "variables", Map.of("pass", false, "comment", ""));
        call(reviewer, post("/activiti/process/complete"), task, 200);
        JsonNode rejected = call(admin, get(base + "/" + id), null, 200).path("data");
        assertEquals("rejected", rejected.path("status").asText());
        assertEquals("", rejected.path("versions").get(0).path("approvalComment").asText());
        JsonNode originalSnapshot = rejected.path("versions").get(0).path("snapshot").deepCopy();
        JsonNode pending = action(admin, id, "submit", Map.of("revision", rejected.path("revision").asInt()));
        assertEquals(2, pending.path("versionNo").asInt());
        assertNotEquals(request.path("instanceId").asText(), pending.path("workflow").path("instanceId").asText());
        assertEquals(originalSnapshot, pending.path("versions").get(1).path("snapshot"));
        assertEquals("rejected", pending.path("versions").get(1).path("workflow").path("status").asText());
        JsonNode approved = completeContract(reviewer, id, Map.of("revision", pending.path("revision").asInt(), "decision", "approved"));
        assertEquals("approved", approved.path("status").asText());
    }

    @Test
    void designedSelfApprovalIsRejected() throws Exception {
        publishContractFlow("13610316814");
        long id = createDraft(createCustomer("禁止流程自审批客户")).path("id").asLong();
        JsonNode result = call(admin, post(base + "/" + id + "/submit"), Map.of("revision", 0), 400);
        assertTrue(result.path("msg").asText().contains("本人审批"));
    }

    @Test
    void unsupportedContractDelegationCannotCloseOrCompleteTheCurrentTask() throws Exception {
        long id = createDraft(createCustomer("审批转办保护客户")).path("id").asLong();
        JsonNode pending = action(admin, id, "submit", Map.of("revision", 0));
        String taskId = pending.path("workflow").path("taskId").asText();
        call(reviewer, post("/project/activity/delegate"), Map.of("taskId", taskId, "delegateToUser", "17690000902", "type", "workflowAction"), 409);
        call(reviewer, post("/project/activity/delegate"), Map.of("taskId", taskId, "instanceId", pending.path("workflow").path("instanceId").asText(), "delegateToUser", "17690000902"), 409);
        assertEquals("todo", jdbc.queryForObject("SELECT status FROM oa_process_task WHERE id = ?", String.class, taskId));
        assertEquals("pending", call(admin, get(base + "/" + id), null, 200).path("data").path("status").asText());
    }

    @Test
    void staleTaskCannotAdvanceAnotherNodeAssignedToTheSameReviewer() throws Exception {
        publishContractFlow("17690000901", "17690000901");
        long id = createDraft(createCustomer("同人连续节点客户")).path("id").asLong();
        JsonNode pending = action(admin, id, "submit", Map.of("revision", 0));
        long requestId = pending.path("workflow").path("requestId").asLong();
        String instanceId = pending.path("workflow").path("instanceId").asText();
        String oldTaskId = pending.path("workflow").path("taskId").asText();
        JsonNode middle = completeContract(reviewer, id, Map.of("revision", pending.path("revision").asInt(), "decision", "approved"));
        assertEquals("pending", middle.path("status").asText());
        assertEquals(901, middle.path("approvalUserId").asLong());
        ApiException exception = assertThrows(ApiException.class, () -> contracts.validateWorkflowDecision(
                requestId, Map.of("contractId", id, "versionNo", 1), instanceId, oldTaskId, 901L, true, "重复旧请求"));
        assertTrue(exception.getMessage().contains("节点已变更"));
        assertEquals(2, jdbc.queryForObject("SELECT COUNT(*) FROM oa_process_task WHERE instance_id = ?", Integer.class, instanceId));
        assertNotEquals(oldTaskId, middle.path("workflow").path("taskId").asText());
    }

    @Test
    void signingApprovalKeepsContractInactiveUntilAllNodesPassAndFreezesTheFlow() throws Exception {
        long customer = createCustomer("签署审批闭环客户");
        JsonNode approved = approveDraft(createDraft(customer));
        long id = approved.path("id").asLong();
        publishSignFlow("17690000901", "17690000902");
        JsonNode pending = action(admin, id, "sign", Map.of("revision", approved.path("revision").asInt(), "signedDate", today.toString()));
        assertEquals("approved", pending.path("status").asText());
        assertTrue(pending.path("signingPending").asBoolean());
        assertEquals(0, pending.path("effectiveVersion").asInt());
        assertEquals(0, pending.path("effectiveAmount").decimalValue().signum());
        assertEquals(0, jdbc.queryForObject("SELECT contract_amount FROM oa_merchant WHERE id = ?", BigDecimal.class, customer).signum());
        assertEquals("approved", pending.path("workflow").path("status").asText());
        JsonNode task = pending.path("signingWorkflow");
        JsonNode todos = call(reviewer, get("/project/activity/taskWaitList").param("businessCategory", "contract"), null, 200).path("rows");
        assertTrue(todos.toString().contains(task.path("taskId").asText()));
        JsonNode record = call(reviewer, get(base + "/" + id), null, 200).path("data");
        assertTrue(record.path("signingPending").asBoolean());
        completeSigning(reviewer, task, true, "第一节点通过", 200);
        JsonNode middle = call(admin, get(base + "/" + id), null, 200).path("data");
        assertTrue(middle.path("signingPending").asBoolean());
        assertEquals(0, middle.path("effectiveVersion").asInt());
        publishSignFlow("17690000901");
        call(admin, put("/system/module/341201/actions/sign"), Map.of("flowDesignEnabled", false), 200);
        completeSigning(outsider, middle.path("signingWorkflow"), true, "第二节点通过", 200);
        JsonNode active = call(admin, get(base + "/" + id), null, 200).path("data");
        assertEquals("active", active.path("status").asText());
        assertEquals(1, active.path("effectiveVersion").asInt());
        assertFalse(active.path("signingPending").asBoolean());
        assertEquals("approved", active.path("signingWorkflow").path("status").asText());
        assertEquals(2, active.path("signingWorkflow").path("history").size());
        assertEquals(today.toString(), active.path("versions").get(0).path("signedDate").asText().substring(0, 10));
        assertEquals(new BigDecimal("1000.00"), jdbc.queryForObject("SELECT contract_amount FROM oa_merchant WHERE id = ?", BigDecimal.class, customer));
        completeSigning(outsider, middle.path("signingWorkflow"), true, "重复完成", 200);
        assertEquals(active.path("revision"), call(admin, get(base + "/" + id), null, 200).path("data").path("revision"));
    }

    @Test
    void contractAndSigningApprovalsExposeTheirOwnInitiatorsAndCurrentApprovers() throws Exception {
        long customer = createCustomer("审批发起人分阶段展示客户");
        JsonNode approved = approveDraft(createDraft(customer));
        long id = approved.path("id").asLong();
        jdbc.update("UPDATE oa_merchant SET owner_user_id=902,owner_user_name='合同审批员902' WHERE id=?", customer);
        jdbc.update("INSERT INTO sys_role_module(role_id,module_id) VALUES (991,341201)");
        jdbc.update("INSERT INTO sys_role_module_action(role_id,module_id,action_code) VALUES (991,341201,'sign')");
        publishSignFlow("17690000901");

        JsonNode pending = action(outsider, id, "sign", Map.of("revision", approved.path("revision").asInt(), "signedDate", today.toString()));
        JsonNode contractApproval = pending.path("workflow");
        JsonNode signing = pending.path("signingWorkflow");
        assertEquals(1, contractApproval.path("submitUserId").asLong());
        assertEquals("13610316814", contractApproval.path("submitUserAccount").asText());
        assertEquals("approved", contractApproval.path("status").asText());
        assertEquals(902, signing.path("submitUserId").asLong());
        assertEquals("17690000902", signing.path("submitUserAccount").asText());
        assertEquals("合同审批员902", signing.path("submitUserName").asText());
        assertFalse(signing.path("submitTime").asText().isBlank());
        assertEquals("running", signing.path("status").asText());
        assertEquals(901, signing.path("approvalUserId").asLong());
        assertEquals("合同审批员901", signing.path("approvalUserName").asText());

        jdbc.update("UPDATE sys_user SET nick_name='改名后的902' WHERE user_id=902");
        completeSigning(reviewer, signing, true, "签署确认", 200);
        JsonNode active = call(admin, get(base + "/" + id), null, 200).path("data");
        assertEquals("active", active.path("status").asText());
        JsonNode history = active.path("versions").get(0).path("signingHistory").get(0);
        assertEquals("合同审批员902", history.path("submitUserName").asText());
        assertEquals(signing.path("submitTime"), history.path("submitTime"));
        assertEquals("approved", history.path("status").asText());
        assertEquals("合同审批员901", history.path("approvalUserName").asText());
    }

    @Test
    void approvalEntryReturnsTheCurrentTodoAndMovesToTheNextReviewer() throws Exception {
        long id = createDraft(createCustomer("合同就地审批入口客户")).path("id").asLong();
        JsonNode draft = call(admin, get(base + "/" + id), null, 200).path("data");
        assertFalse(draft.path("approvalTask").has("taskId"));
        JsonNode pending = action(admin, id, "submit", Map.of("revision", draft.path("revision").asInt()));
        assertFalse(pending.path("approvalTask").has("taskId"));
        JsonNode assigned = call(reviewer, get(base + "/" + id), null, 200).path("data");
        assertEquals(assigned.path("workflow").path("taskId"), assigned.path("approvalTask").path("taskId"));
        JsonNode entry = call(reviewer, get(base + "/" + id + "/approval-task"), null, 200).path("data");
        JsonNode todo = call(reviewer, get("/project/activity/taskWaitList").param("businessCategory", "contract"), null, 200)
                .path("rows").findValues("taskId").stream().filter(value -> value.equals(entry.path("taskId"))).findFirst().orElseThrow();
        assertEquals(todo, entry.path("taskId"));
        assertEquals("workflowAction", entry.path("businessType").asText());
        assertEquals("todo", entry.path("type").asText());
        assertEquals(id, entry.path("data").path("contractId").asLong());
        call(admin, get(base + "/" + id + "/approval-task"), null, 409);
        call(outsider, get(base + "/" + id + "/approval-task"), null, 403);

        completeContract(reviewer, id, Map.of("decision", "approved"));
        assertFalse(call(reviewer, get(base + "/" + id), null, 200).path("data").path("approvalTask").has("taskId"));
        call(reviewer, get(base + "/" + id + "/approval-task"), null, 409);
        JsonNode approved = call(admin, get(base + "/" + id), null, 200).path("data");
        publishSignFlow("17690000901", "17690000902");
        JsonNode signing = action(admin, id, "sign", Map.of("revision", approved.path("revision").asInt(), "signedDate", today.toString()));
        call(outsider, get(base + "/" + id + "/approval-task"), null, 403);
        JsonNode first = call(reviewer, get(base + "/" + id + "/approval-task"), null, 200).path("data");
        completeSigning(reviewer, signing.path("signingWorkflow"), true, "第一节点通过", 200);
        call(reviewer, get(base + "/" + id + "/approval-task"), null, 409);
        JsonNode second = call(outsider, get(base + "/" + id + "/approval-task"), null, 200).path("data");
        assertNotEquals(first.path("taskId"), second.path("taskId"));
        assertTrue(call(outsider, get(base), null, 200).path("rows").findValues("approvalTask").stream()
                .anyMatch(task -> second.path("taskId").equals(task.path("taskId"))));
        jdbc.update("DELETE FROM sys_role_module_action WHERE role_id=991 AND module_id=341202 AND action_code='approve'");
        assertFalse(call(outsider, get(base + "/" + id), null, 200).path("data").path("approvalTask").has("taskId"));
        call(outsider, get(base + "/" + id + "/approval-task"), null, 403);
    }

    @Test
    void inboxOnlyDelegateCanApproveContractAndSigningWithoutImpersonatingReviewer() throws Exception {
        long id = createDraft(createCustomer("全员代审批合同客户")).path("id").asLong();
        JsonNode pending = action(admin, id, "submit", Map.of("revision", 0));
        jdbc.update("INSERT INTO sys_role(role_id,role_name,role_key,data_scope) VALUES(992,'全员代审测试','inbox_delegate_test','5')");
        jdbc.update("DELETE FROM sys_user_role WHERE user_id=902");
        jdbc.update("INSERT INTO sys_user_role(user_id,role_id) VALUES(902,992)");
        jdbc.update("INSERT INTO sys_role_module(role_id,module_id) VALUES(992,341600)");
        jdbc.update("INSERT INTO sys_role_module_action(role_id,module_id,action_code) VALUES(992,341600,'approve')");
        JsonNode task = call(outsider, get("/project/approvals/detail").param("taskId", pending.path("workflow").path("taskId").asText()), null, 200).path("data");
        assertTrue(task.path("canApprove").asBoolean());
        call(outsider, post("/project/activity/complete"), Map.of("instanceId", task.path("instanceId").asText(), "taskId", task.path("taskId").asText(), "variables", Map.of("pass", true)), 403);
        call(outsider, post("/project/approvals/decision"), Map.of("taskId", task.path("taskId").asText(), "pass", true, "comment", "代审核对合同"), 200);
        JsonNode approved = call(admin, get(base + "/" + id), null, 200).path("data");
        assertEquals("approved", approved.path("status").asText());
        assertEquals(901, jdbc.queryForObject("SELECT assignee_id FROM oa_process_task WHERE id=?", Long.class, task.path("taskId").asText()));
        assertEquals(902, jdbc.queryForObject("SELECT operator_id FROM oa_approval_decision WHERE task_id=?", Long.class, task.path("taskId").asText()));
        publishSignFlow("17690000901");
        JsonNode signing = action(admin, id, "sign", Map.of("revision", approved.path("revision").asInt(), "signedDate", today.toString()));
        String signingTask = signing.path("signingWorkflow").path("taskId").asText();
        call(outsider, post("/project/approvals/decision"), Map.of("taskId", signingTask, "pass", true, "comment", "代审核对签署"), 200);
        assertEquals("active", call(admin, get(base + "/" + id), null, 200).path("data").path("status").asText());
        assertEquals(902, jdbc.queryForObject("SELECT operator_id FROM oa_approval_decision WHERE task_id=?", Long.class, signingTask));
        assertFalse(com.seal.oa.workflow.WorkflowApprovalContext.active(902L));
    }

    @Test
    void superAdminCanDelegateOwnContractSigningAndLifecycleApplications() throws Exception {
        long adminId = jdbc.queryForObject("SELECT user_id FROM sys_user WHERE user_name='13610316814'", Long.class);
        long id = createDraft(createCustomer("超管自发申请代审客户")).path("id").asLong();
        JsonNode pending = action(admin, id, "submit", Map.of("revision", 0));
        String taskId = pending.path("workflow").path("taskId").asText();
        call(admin, post("/project/approvals/decision"), Map.of("taskId", taskId, "pass", true, "comment", "超管代审合同"), 200);
        JsonNode approved = call(admin, get(base + "/" + id), null, 200).path("data");
        assertEquals("approved", approved.path("status").asText());
        assertEquals(adminId, jdbc.queryForObject("SELECT operator_id FROM oa_approval_decision WHERE task_id=?", Long.class, taskId));
        assertEquals(901L, jdbc.queryForObject("SELECT assignee_id FROM oa_approval_decision WHERE task_id=?", Long.class, taskId));
        publishSignFlow("17690000901");
        JsonNode signing = action(admin, id, "sign", Map.of("revision", approved.path("revision").asInt(), "signedDate", today.toString()));
        String signingTask = signing.path("signingWorkflow").path("taskId").asText();
        call(admin, post("/project/approvals/decision"), Map.of("taskId", signingTask, "pass", true, "comment", "超管代审签署"), 200);
        JsonNode active = call(admin, get(base + "/" + id), null, 200).path("data");
        assertEquals("active", active.path("status").asText());
        assertEquals(adminId, jdbc.queryForObject("SELECT operator_id FROM oa_approval_decision WHERE task_id=?", Long.class, signingTask));
        call(admin, put("/system/module/341201/actions/terminate"), Map.of("flowDesignEnabled", true), 200);
        publishContractButtonFlow("terminate", "17690000901");
        cancelDeliveryProjects(id);
        JsonNode termination = call(admin, post(base + "/" + id + "/terminate"), Map.of("revision", active.path("revision").asInt(), "reason", "测试终止流程"), 200).path("data");
        String terminationTask = termination.path("taskId").asText();
        call(admin, post("/project/approvals/decision"), Map.of("taskId", terminationTask, "pass", true, "comment", "超管代审终止"), 200);
        assertEquals("terminated", call(admin, get(base + "/" + id), null, 200).path("data").path("status").asText());
        assertEquals(adminId, jdbc.queryForObject("SELECT operator_id FROM oa_approval_decision WHERE task_id=?", Long.class, terminationTask));
        assertFalse(com.seal.oa.workflow.WorkflowApprovalContext.allowsSelfApproval(adminId));
    }

    @Test
    void signingCannotBypassApprovalOrChangeVersionWhilePending() throws Exception {
        JsonNode approved = approveDraft(createDraft(createCustomer("签署防绕过客户")));
        long id = approved.path("id").asLong();
        publishSignFlow("17690000901");
        JsonNode pending = action(admin, id, "sign", Map.of("revision", approved.path("revision").asInt(), "signedDate", today.toString()));
        Map<String, Object> data = Map.of("revision", pending.path("revision").asInt(), "signedDate", today.toString());
        call(admin, post(base + "/" + id + "/sign"), data, 409);
        call(admin, post(base + "/" + id + "/revision"), data, 409);
        call(admin, post("/workflow/action/execute"), Map.of("moduleId", 341201, "actionCode", "sign", "payload", Map.of("contractId", id, "revision", pending.path("revision").asInt(), "signedDate", today.toString())), 409);
        call(admin, put("/system/module/341201/actions/sign"), Map.of("flowDesignEnabled", false), 200);
        call(admin, post(base + "/" + id + "/sign"), data, 409);
        completeSigning(reviewer, pending.path("signingWorkflow"), true, "通过", 200);
        assertEquals("active", call(admin, get(base + "/" + id), null, 200).path("data").path("status").asText());
    }

    @Test
    void rejectedSigningCanBeResubmittedAndRetainsEveryAttempt() throws Exception {
        JsonNode approved = approveDraft(createDraft(createCustomer("签署退回重提客户")));
        long id = approved.path("id").asLong();
        publishSignFlow("17690000901");
        JsonNode pending = action(admin, id, "sign", Map.of("revision", approved.path("revision").asInt(), "signedDate", today.toString()));
        assertEquals(0, jdbc.queryForObject("SELECT COUNT(*) FROM oa_delivery_project WHERE contract_id=?", Integer.class,id));
        completeSigning(outsider, pending.path("signingWorkflow"), true, "无权处理", 403);
        completeSigning(reviewer, pending.path("signingWorkflow"), false, "", 200);
        JsonNode rejected = call(admin, get(base + "/" + id), null, 200).path("data");
        assertEquals("approved", rejected.path("status").asText());
        assertEquals(0, rejected.path("effectiveVersion").asInt());
        assertEquals("rejected", rejected.path("signingWorkflow").path("status").asText());
        assertEquals(0, jdbc.queryForObject("SELECT COUNT(*) FROM oa_delivery_project WHERE contract_id=?", Integer.class,id));
        JsonNode again = action(admin, id, "sign", Map.of("revision", rejected.path("revision").asInt(), "signedDate", today.toString()));
        assertNotEquals(pending.path("signingWorkflow").path("requestId"), again.path("signingWorkflow").path("requestId"));
        assertEquals(2, again.path("versions").get(0).path("signingHistory").size());
        completeSigning(reviewer, again.path("signingWorkflow"), true, "原件已核实", 200);
        JsonNode active = call(admin, get(base + "/" + id), null, 200).path("data");
        assertEquals("active", active.path("status").asText());
        assertEquals("rejected", active.path("versions").get(0).path("signingHistory").get(0).path("status").asText());
        assertEquals(0, jdbc.queryForObject("SELECT COUNT(*) FROM oa_delivery_project WHERE contract_id=?", Integer.class,id));
        assertEquals(1,jdbc.queryForObject("SELECT COUNT(*) FROM oa_todo WHERE business_type='deliveryProjectSetup' AND business_id=?",Integer.class,id));
    }

    @Test
    void signingRequiresValidIndependentReviewersWhenPublished() throws Exception {
        JsonNode approved = approveDraft(createDraft(createCustomer("签署配置校验客户")));
        long id = approved.path("id").asLong();
        Map<String, Object> data = Map.of("revision", approved.path("revision").asInt(), "signedDate", today.toString());
        call(admin, put("/system/module/341201/actions/sign"), Map.of("flowDesignEnabled", true), 200);
        publishSignFlow("13610316814");
        // MockMvc shares this test's outer transaction; emulate a failed HTTP request rollback.
        java.sql.Connection connection = org.springframework.jdbc.datasource.DataSourceUtils.getConnection(jdbc.getDataSource());
        java.sql.Savepoint requestSavepoint = connection.setSavepoint();
        call(admin, post(base + "/" + id + "/sign"), data, 400);
        connection.rollback(requestSavepoint);
        connection.releaseSavepoint(requestSavepoint);
        publishSignFlow("17690000901");
        jdbc.update("DELETE FROM sys_role_module_action WHERE role_id = 991 AND module_id = 341202 AND action_code = 'approve'");
        requestSavepoint = connection.setSavepoint();
        call(admin, post(base + "/" + id + "/sign"), data, 400);
        connection.rollback(requestSavepoint);
        connection.releaseSavepoint(requestSavepoint);
        assertEquals(0, jdbc.queryForObject("SELECT COUNT(*) FROM oa_crm_contract WHERE effective_version > 0", Integer.class));
        assertEquals(0, jdbc.queryForObject("SELECT COUNT(*) FROM oa_workflow_request WHERE action_code = 'sign'", Integer.class));
        assertEquals("approved", call(admin, get(base + "/" + id), null, 200).path("data").path("status").asText());
    }

    @Test
    void enabledDesignAndDraftAloneNeverStartSigningApproval() throws Exception {
        call(admin, put("/system/module/341201/actions/sign"), Map.of("flowDesignEnabled", true), 200);
        JsonNode first = approveDraft(createDraft(createCustomer("仅开启签署设计客户")));
        long firstId = first.path("id").asLong();
        assertFalse(first.path("signApprovalEnabled").asBoolean());
        JsonNode direct = action(admin, firstId, "sign", Map.of("revision", first.path("revision").asInt(), "signedDate", today.toString()));
        assertEquals("active", direct.path("status").asText());
        call(admin, post("/activiti/mongo/setProcess"), Map.of("menuId", 341201, "actionCode", "sign",
                "draft", true, "approvalEnabled", true, "processData", Map.of("nodes", List.of())), 200);
        JsonNode second = approveDraft(createDraft(createCustomer("签署草稿未发布客户")));
        assertFalse(second.path("signApprovalEnabled").asBoolean());
        JsonNode afterDraft = action(admin, second.path("id").asLong(), "sign", Map.of("revision", second.path("revision").asInt(), "signedDate", today.toString()));
        assertEquals("active", afterDraft.path("status").asText());
        assertEquals(0, jdbc.queryForObject("SELECT COUNT(*) FROM oa_workflow_request WHERE action_code = 'sign'", Integer.class));
    }

    @Test
    void unpublishedSigningUsesExistingBehaviorButClosedSigningBlocksNewRequests() throws Exception {
        publishSignFlow("17690000901");
        jdbc.update("UPDATE oa_process_design SET status = 'draft' WHERE id = (SELECT process_design_id FROM oa_module_action_flow WHERE module_id = 341201 AND action_code = 'sign')");
        JsonNode first = approveDraft(createDraft(createCustomer("未发布签署流程客户")));
        JsonNode active = action(admin, first.path("id").asLong(), "sign", Map.of("revision", first.path("revision").asInt(), "signedDate", today.toString()));
        assertEquals("active", active.path("status").asText());
        publishSignFlow("17690000901");
        jdbc.update("UPDATE oa_module_action_flow SET approval_enabled = 0 WHERE module_id = 341201 AND action_code = 'sign'");
        JsonNode second = approveDraft(createDraft(createCustomer("已关闭签署审批客户")));
        assertFalse(second.path("signApprovalEnabled").asBoolean());
        call(admin,post(base + "/" + second.path("id").asLong() + "/sign"),Map.of("revision",second.path("revision").asInt(),"signedDate",today.toString()),403);
    }

    @Test
    void signingExecutorMigrationPreservesEditableSettingsAndRunsOnlyOnce() {
        jdbc.update("UPDATE sys_module_action SET handler_key = NULL, action_name = '用印签署', permission_code = 'custom:sign', flow_design_enabled = 1, action_sort = 8 WHERE module_id = 341201 AND action_code = 'sign'");
        jdbc.update("DELETE FROM sys_permission_migration WHERE migration_key = 'contract_sign_workflow_v1'");
        moduleActions.bootstrap();
        Map<String, Object> row = moduleActions.action(341201, "sign");
        assertEquals("crm.contract.sign", row.get("handlerKey"));
        assertEquals("用印签署", row.get("actionName"));
        assertEquals("custom:sign", row.get("permissionCode"));
        assertTrue(ModuleActionService.enabled(row.get("flowDesignEnabled")));
        assertEquals(8, ((Number) row.get("actionSort")).intValue());
        assertEquals(Boolean.TRUE, row.get("handlerManaged"));
        jdbc.update("UPDATE sys_module_action SET flow_design_enabled = 0 WHERE module_id = 341201 AND action_code = 'sign'");
        moduleActions.bootstrap();
        assertFalse(ModuleActionService.enabled(moduleActions.action(341201, "sign").get("flowDesignEnabled")));
    }

    @Test
    void opportunityConversionUsesBusinessIdEvenWhenItCollidesWithAnotherStorageId() throws Exception {
        long customer = createCustomer("商机业务标识客户");
        long other = createCustomer("另一商机客户");
        insertOpportunity(8100001L, Map.of("id", 8200001L, "customerId", customer, "ownerUserId", 4));
        insertOpportunity(8200001L, Map.of("id", 8300001L, "customerId", other, "ownerUserId", 4));
        JsonNode opportunity = call(admin, get("/project/business/8200001"), null, 200).path("data");
        Map<String, Object> body = payload(customer);
        body.put("opportunityId", opportunity.path("id").asLong());
        JsonNode created = call(admin, post(base), body, 200).path("data");
        assertEquals(customer, created.path("customerId").asLong());
        assertEquals(8200001L, created.path("opportunityId").asLong());
        assertEquals("draft", created.path("status").asText());
        assertEquals(created.path("id"), call(admin, get(base + "/" + created.path("id").asLong()), null, 200).path("data").path("id"));
    }

    @Test
    void legacyOpportunityWithoutPayloadIdUsesTheSameFallbackAsBusinessDetails() throws Exception {
        long customer = createCustomer("历史商机标识客户");
        insertOpportunity(8100002L, Map.of("customerId", String.valueOf(customer), "ownerUserId", 4));
        Map<String, Object> body = payload(customer);
        body.put("opportunityId", 8100002L);
        call(admin, get("/project/business/8100002"), null, 200);
        JsonNode created = call(admin, post(base), body, 200).path("data");
        assertEquals(8100002L, created.path("opportunityId").asLong());
    }

    @Test
    void conversionReportsMissingCustomerMismatchedCustomerAndMissingOpportunitySeparately() throws Exception {
        long customer = createCustomer("商机归属校验客户");
        long other = createCustomer("商机错误归属客户");
        for (Object invalid : List.of("", "不是编号", 0, -1)) {
            insertOpportunity(8100003L, Map.of("id", 8200003L, "customerId", invalid, "ownerUserId", 4));
            Map<String, Object> body = payload(customer);
            body.put("opportunityId", 8200003L);
            JsonNode result = call(admin, post(base), body, 400);
            assertTrue(result.path("msg").asText().contains("商机未关联有效客户"));
            jdbc.update("DELETE FROM biz_record WHERE id = ?", 8100003L);
        }
        insertOpportunity(8100003L, Map.of("id", 8200003L, "ownerUserId", 4));
        Map<String, Object> body = payload(customer);
        body.put("opportunityId", 8200003L);
        assertTrue(call(admin, post(base), body, 400).path("msg").asText().contains("商机未关联有效客户"));
        insertOpportunity(8100004L, Map.of("id", 8200004L, "customerId", other, "ownerUserId", 4));
        body.put("opportunityId", 8200004L);
        assertTrue(call(admin, post(base), body, 400).path("msg").asText().contains("商机关联客户与合同客户不一致"));
        body.put("opportunityId", 8999999L);
        assertTrue(call(admin, post(base), body, 404).path("msg").asText().contains("关联商机不存在或已删除"));
        assertEquals(0, jdbc.queryForObject("SELECT COUNT(*) FROM oa_crm_contract WHERE customer_id = ?", Integer.class, customer));
    }

    @Test
    void conversionDoesNotFallBackToAStorageIdWhenABusinessIdExists() throws Exception {
        long customer = createCustomer("商机标识防误关联客户");
        insertOpportunity(8100005L, Map.of("id", 8200005L, "customerId", customer, "ownerUserId", 4));
        Map<String, Object> body = payload(customer);
        body.put("opportunityId", 8100005L);
        call(admin, post(base), body, 404);
        insertOpportunity(8100006L, Map.of("id", 8200005L, "customerId", customer, "ownerUserId", 4));
        body.put("opportunityId", 8200005L);
        assertTrue(call(admin, post(base), body, 409).path("msg").asText().contains("商机标识重复"));
    }

    @Test
    void conversionRequiresAccessToTheOpportunityAsWellAsTheCustomer() throws Exception {
        long customer = call(admin, post("/project/merchant"), Map.of("name", "商机权限隔离客户", "industry", "软件与信息服务", "ownerUserId", 902), 200).path("data").asLong();
        jdbc.update("INSERT INTO sys_role_module (role_id, module_id) VALUES (991, 341201)");
        jdbc.update("INSERT INTO sys_role_module_action (role_id, module_id, action_code) VALUES (991, 341201, 'add')");
        insertOpportunity(8100007L, Map.of("id", 8200007L, "customerId", customer, "ownerUserId", 901, "createBy", "17690000901"));
        Map<String, Object> body = payload(customer);
        body.put("opportunityId", 8200007L);
        assertTrue(call(outsider, post(base), body, 403).path("msg").asText().contains("无权访问关联商机"));
        assertEquals(0, jdbc.queryForObject("SELECT COUNT(*) FROM oa_crm_contract WHERE customer_id = ?", Integer.class, customer));
    }

    private void insertOpportunity(long storageId, Map<String, Object> opportunity) throws Exception {
        jdbc.update("INSERT INTO biz_record (id, tenant_id, module, business_key, payload_json, status, create_by) VALUES (?, 1, '/project/business/list', ?, ?, 'approved', ?)",
                storageId, "/project/business/list:" + opportunity.getOrDefault("id", storageId), mapper.writeValueAsString(opportunity), opportunity.getOrDefault("createBy", "13610316814"));
    }

    @Test
    void unsignedApprovedContractCanBeVoidedThenDeletedWithoutLosingHistory() throws Exception {
        JsonNode approved=approveDraft(createDraft(createCustomer("待签署作废客户")));
        long id=approved.path("id").asLong();
        call(admin,post(base+"/"+id+"/void"),Map.of("revision",approved.path("revision").asInt(),"reason","不再签约"),200);
        JsonNode result=call(admin,get(base+"/"+id),null,200).path("data");
        assertEquals("void",result.path("status").asText());assertTrue(result.path("canDelete").asBoolean());
        call(admin,delete(base+"/"+id),Map.of("revision",result.path("revision").asInt()),200);
        assertEquals(1,jdbc.queryForObject("SELECT deleted FROM oa_crm_contract WHERE id=?",Integer.class,id));
        assertEquals(1,jdbc.queryForObject("SELECT COUNT(*) FROM oa_crm_contract_version WHERE contract_id=?",Integer.class,id));
        assertEquals(0,call(admin,get(base).param("keyword",result.path("code").asText()),null,200).path("total").asInt());
        assertEquals(1,call(admin,get(base).param("keyword",result.path("code").asText()).param("includeDeleted","true"),null,200).path("total").asInt());
        assertFalse(call(admin,get(base+"/"+id),null,200).path("data").path("canEditCustomer").asBoolean());
        call(admin,post(base+"/"+id+"/sign"),Map.of("revision",result.path("revision").asInt(),"signedDate",today.toString()),409);
    }

    @Test
    void voidApprovalFreezesContractAndOnlyTakesEffectAfterApproval() throws Exception {
        JsonNode draft=createDraft(createCustomer("作废审批客户"));long id=draft.path("id").asLong();
        call(admin,put("/system/module/341201/actions/void"),Map.of("flowDesignEnabled",true),200);
        publishContractButtonFlow("void","17690000901");
        JsonNode pending=call(admin,post(base+"/"+id+"/void"),Map.of("revision",0,"reason","测试审批"),200).path("data");
        assertEquals("pendingApproval",pending.path("status").asText());
        JsonNode current=call(admin,get(base+"/"+id),null,200).path("data");
        assertEquals("draft",current.path("status").asText());assertTrue(current.path("lifecyclePending").asBoolean());
        call(admin,delete(base+"/"+id),null,409);
        Map<String,Object> changed=payload(draft.path("customerId").asLong());changed.put("revision",current.path("revision").asInt());
        call(admin,put(base+"/"+id),changed,409);
        completeSigning(reviewer,pending,true,"同意作废",200);
        assertEquals("void",call(admin,get(base+"/"+id),null,200).path("data").path("status").asText());
        assertEquals(1,call(reviewer,get(base+"/"+id),null,200).path("data").path("lifecycleHistory").size());
    }

    @Test
    void enabledButUnpublishedVoidRunsDirectlyAndApprovalRejectionLeavesContractUsable() throws Exception {
        call(admin,put("/system/module/341201/actions/void"),Map.of("flowDesignEnabled",true),200);
        long first=createDraft(createCustomer("未发布作废客户")).path("id").asLong();
        assertEquals("completed",call(admin,post(base+"/"+first+"/void"),Map.of("revision",0,"reason","未发布流程"),200).path("data").path("status").asText());
        publishContractButtonFlow("void","17690000901");
        long second=createDraft(createCustomer("退回作废客户")).path("id").asLong();
        JsonNode pending=call(admin,post(base+"/"+second+"/void"),Map.of("revision",0,"reason","申请作废"),200).path("data");
        completeSigning(reviewer,pending,false,"继续跟进",200);
        JsonNode current=call(admin,get(base+"/"+second),null,200).path("data");
        assertEquals("draft",current.path("status").asText());assertFalse(current.path("lifecyclePending").asBoolean());
        assertTrue(current.path("canVoid").asBoolean());
    }

    @Test
    void withdrawalStopsOldTasksAndAllowsANewSubmissionWithoutDeletingVersions() throws Exception {
        long id=createDraft(createCustomer("撤回合同客户")).path("id").asLong();
        JsonNode pending=action(admin,id,"submit",Map.of("revision",0));
        JsonNode draft=action(admin,id,"withdraw",Map.of("revision",pending.path("revision").asInt(),"reason","补充条款"));
        assertEquals("draft",draft.path("status").asText());
        assertEquals("withdrawn",draft.path("versions").get(0).path("status").asText());
        completeContractTask(reviewer,pending,true,"旧任务不能通过",409);
        assertEquals(0,jdbc.queryForObject("SELECT COUNT(*) FROM oa_todo WHERE process_instance_id=? AND status='todo'",Integer.class,pending.path("workflow").path("instanceId").asText()));
        JsonNode next=action(admin,id,"submit",Map.of("revision",draft.path("revision").asInt()));
        assertEquals(2,next.path("versions").size());
        completeContractTask(reviewer,next,true,"新流程正常通过",200);
        assertEquals("approved",call(admin,get(base+"/"+id),null,200).path("data").path("status").asText());
    }

    @Test
    void submitterCanWithdrawUnprocessedWorkflowAndAdminCanReviewTheOrder() throws Exception {
        long id=createDraft(createCustomer("提交人撤回审批客户")).path("id").asLong();
        JsonNode pending=action(admin,id,"submit",Map.of("revision",0));
        String instanceId=pending.path("workflow").path("instanceId").asText();
        JsonNode started=call(admin,get("/project/activity/started"),null,200).path("rows");
        JsonNode startedOrder=null;
        for(JsonNode item:started) if(instanceId.equals(item.path("instanceId").asText())) startedOrder=item;
        assertNotNull(startedOrder);
        assertTrue(startedOrder.path("canWithdraw").asBoolean());

        JsonNode orders=call(admin,get("/system/workflows/orders"),null,200).path("data");
        JsonNode order=null;
        for(JsonNode item:orders.path("rows")) if(instanceId.equals(item.path("instanceId").asText())) order=item;
        assertNotNull(order);
        assertTrue(order.path("canCancel").asBoolean());
        assertEquals("审批中",order.path("stateLabel").asText());

        call(outsider,post("/project/activity/withdraw"),Map.of("instanceId",instanceId),403);
        call(admin,post("/project/activity/withdraw"),Map.of("instanceId",instanceId),200);
        JsonNode detail=call(admin,get("/system/workflows/orders/detail").param("instanceId",instanceId),null,200).path("data");
        assertEquals("cancelled",detail.path("instanceStatus").asText());
        assertEquals("submitter",detail.path("cancellationOperatorType").asText());
        assertFalse(detail.path("canCancel").asBoolean());
        assertEquals("draft",call(admin,get(base+"/"+id),null,200).path("data").path("status").asText());
        assertEquals(0,jdbc.queryForObject("SELECT COUNT(*) FROM oa_todo WHERE process_instance_id=? AND status='todo'",Integer.class,instanceId));

        long adminCancelledId=createDraft(createCustomer("管理员撤销审批客户")).path("id").asLong();
        JsonNode adminPending=action(admin,adminCancelledId,"submit",Map.of("revision",0));
        String adminInstanceId=adminPending.path("workflow").path("instanceId").asText();
        call(admin,post("/system/workflows/orders/"+adminInstanceId+"/cancel"),Map.of("reason","测试管理员撤销"),200);
        JsonNode adminDetail=call(admin,get("/system/workflows/orders/detail").param("instanceId",adminInstanceId),null,200).path("data");
        assertEquals("admin",adminDetail.path("cancellationOperatorType").asText());
        assertEquals("测试管理员撤销",adminDetail.path("cancellationReason").asText());
    }

    @Test
    void submitterCannotWithdrawAfterAnyApprovalNodeHasProcessed() throws Exception {
        publishContractFlow("17690000901","17690000902");
        long id=createDraft(createCustomer("已处理节点不可撤回客户")).path("id").asLong();
        JsonNode pending=action(admin,id,"submit",Map.of("revision",0));
        completeContractTask(reviewer,pending,true,"第一节点同意",200);
        JsonNode latest=call(admin,get(base+"/"+id),null,200).path("data");
        String instanceId=latest.path("workflow").path("instanceId").asText();
        JsonNode started=call(admin,get("/project/activity/started"),null,200).path("rows");
        JsonNode startedOrder=null;
        for(JsonNode item:started) if(instanceId.equals(item.path("instanceId").asText())) startedOrder=item;
        assertNotNull(startedOrder);
        assertFalse(startedOrder.path("canWithdraw").asBoolean());
        call(admin,post("/project/activity/withdraw"),Map.of("instanceId",instanceId),409);
        assertEquals("running",jdbc.queryForObject("SELECT status FROM oa_process_instance WHERE id=?",String.class,instanceId));
    }

    @Test
    void signingAndLifecycleApprovalsCanBeWithdrawnWithoutExecutingTheOldRequest() throws Exception {
        JsonNode approved=approveDraft(createDraft(createCustomer("撤回签署客户")));long id=approved.path("id").asLong();
        publishSignFlow("17690000901");
        JsonNode signing=action(admin,id,"sign",Map.of("revision",approved.path("revision").asInt(),"signedDate",today.toString()));
        assertTrue(signing.path("signingPending").asBoolean());
        assertTrue(signing.path("canWithdraw").asBoolean());
        JsonNode withdrawn=action(admin,id,"withdraw",Map.of("revision",signing.path("revision").asInt(),"reason","签署日期需核实"));
        assertEquals("approved",withdrawn.path("status").asText());
        assertFalse(withdrawn.path("signingPending").asBoolean());
        assertFalse(withdrawn.path("canWithdraw").asBoolean());
        assertEquals("withdrawn",withdrawn.path("signingWorkflow").path("status").asText());
        assertEquals(0,withdrawn.path("effectiveVersion").asInt());
        completeSigning(reviewer,signing.path("signingWorkflow"),true,"过期签署",409);
        call(admin,put("/system/module/341201/actions/void"),Map.of("flowDesignEnabled",true),200);
        publishContractButtonFlow("void","17690000901");
        JsonNode pending=call(admin,post(base+"/"+id+"/void"),Map.of("revision",withdrawn.path("revision").asInt(),"reason","取消签约"),200).path("data");
        JsonNode now=call(admin,get(base+"/"+id),null,200).path("data");
        action(admin,id,"withdraw",Map.of("revision",now.path("revision").asInt(),"reason","恢复洽谈"));
        completeSigning(reviewer,pending,true,"旧作废",409);
        assertEquals("approved",call(admin,get(base+"/"+id),null,200).path("data").path("status").asText());
    }

    @Test
    void activeVersionCannotBeVoidedOrDeletedButCanTerminateAndSettle() throws Exception {
        JsonNode active=activate(createDraft(createCustomer("终止合同客户")));long id=active.path("id").asLong();
        JsonNode revised=action(admin,id,"revision",Map.of("revision",active.path("revision").asInt()));
        call(admin,post(base+"/"+id+"/void"),Map.of("revision",revised.path("revision").asInt(),"reason","不能作废生效版本"),409);
        call(admin,delete(base+"/"+id),null,409);
        cancelDeliveryProjects(id);
        call(admin,post(base+"/"+id+"/terminate"),Map.of("revision",revised.path("revision").asInt(),"reason","提前结束合作"),200);
        JsonNode terminated=call(admin,get(base+"/"+id),null,200).path("data");
        assertEquals("terminated",terminated.path("status").asText());
        call(admin,post(base+"/"+id+"/finish"),Map.of("revision",terminated.path("revision").asInt()),409);
        jdbc.update("INSERT INTO oa_crm_contract_receipt(contract_id,term_key,amount,receipt_date) VALUES(?,'first',1000,CURRENT_DATE)",id);
        JsonNode closed=action(admin,id,"finish",Map.of("revision",terminated.path("revision").asInt()));
        call(admin,delete(base+"/"+id),Map.of("revision",closed.path("revision").asInt()),200);
        JsonNode historical=call(admin,get(base+"/"+id),null,200).path("data");
        assertEquals(1000,historical.path("receivedAmount").asInt());assertEquals(1,historical.path("deleted").asInt());
        assertEquals(1000,jdbc.queryForObject("SELECT contract_amount FROM oa_merchant WHERE id=?",BigDecimal.class,active.path("customerId").asLong()).intValue());
        assertTrue(contracts.reminders(false).stream().noneMatch(r -> ((Number)r.get("contractId")).longValue()==id));
    }

    @Test
    void lifecyclePermissionsReasonsAndRevisionsAreEnforced() throws Exception {
        JsonNode draft=createDraft(createCustomer("作废权限客户"));long id=draft.path("id").asLong();
        call(outsider,post(base+"/"+id+"/void"),Map.of("revision",0,"reason","无权操作"),403);
        call(admin,post(base+"/"+id+"/void"),Map.of("revision",0,"reason","a".repeat(2001)),400);
        call(admin,post(base+"/"+id+"/void"),Map.of("revision",99,"reason","旧版本"),409);
        assertTrue(call(admin,delete(base+"/"+id),Map.of("revision",0),200).path("data").path("physical").asBoolean());
        assertEquals(0,jdbc.queryForObject("SELECT COUNT(*) FROM oa_crm_contract WHERE id=?",Integer.class,id));
        assertEquals(1,jdbc.queryForObject("SELECT COUNT(*) FROM oa_crm_contract_history WHERE contract_id=? AND action='delete'",Integer.class,id));
    }

    @Test
    void contractLifecycleReasonsAndReminderNotesAreOptional() throws Exception {
        long draft=createDraft(createCustomer("空原因作废客户")).path("id").asLong();
        JsonNode voided=call(admin,post(base+"/"+draft+"/void"),Map.of("revision",0),200).path("data");
        assertEquals("completed",voided.path("status").asText());
        assertEquals("void",call(admin,get(base+"/"+draft),null,200).path("data").path("status").asText());
        long id=createDraft(createCustomer("空原因撤回客户")).path("id").asLong();
        JsonNode pending=action(admin,id,"submit",Map.of("revision",0));
        JsonNode withdrawn=action(admin,id,"withdraw",Map.of("revision",pending.path("revision").asInt()));
        assertEquals("draft",withdrawn.path("status").asText());
        JsonNode active=activate(createDraft(createCustomer("空风险处理客户")));
        long activeId=active.path("id").asLong();
        jdbc.update("UPDATE oa_crm_contract SET end_date=? WHERE id=?",today.plusDays(1),activeId);
        var reminders=contracts.reminders(false).stream().filter(r->((Number)r.get("contractId")).longValue()==activeId).toList();
        assertFalse(reminders.isEmpty());
        call(admin,post(base+"/"+activeId+"/reminder-log"),Map.of("taskId",reminders.get(0).get("taskId")),200);
        assertEquals("",jdbc.queryForObject("SELECT content FROM oa_crm_contract_reminder_log WHERE contract_id=?",String.class,activeId));
    }

    @Test void settlementOptionsUsesSignedRulesAndAllowsOnlyTheGrantedPage() throws Exception {
        var body=payload(createCustomer("合同测算规则测试"));
        body.put("billingMode","monthly");body.put("serviceType","payroll_only");body.put("feeTerms",List.of());
        body.put("settlementTemplate","payroll_service_fee_percentage");
        body.put("serviceConfig",Map.of("serviceFeePercent",1,"billingBasis","实发工资，含税"));
        JsonNode active=activate(call(admin,post(base),body,200).path("data"));long id=active.path("id").asLong();
        jdbc.update("UPDATE oa_crm_contract SET service_config_json=?,settlement_template=? WHERE id=?","{\"serviceFeePercent\":99}","unit_price_quantity",id);
        JsonNode options=call(admin,get(base+"/settlement-options"),null,200).path("data");
        JsonNode found=null;for(JsonNode row:options)if(row.path("id").asLong()==id)found=row;
        assertNotNull(found);assertTrue(found.path("signed").asBoolean());
        assertEquals(1,found.path("serviceConfig").path("serviceFeePercent").asInt());
        assertTrue(found.path("remark").asText().contains("实发工资，含税"));
        assertFalse(found.path("serviceConfig").has("billingBasis"));
        assertEquals("payroll_service_fee_percentage",found.path("settlementTemplate").asText());
        call(reviewer,get(base+"/settlement-options"),null,403);
        jdbc.update("INSERT INTO sys_role_module(role_id,module_id) VALUES(991,341201)");
        JsonNode scoped=call(reviewer,get(base+"/settlement-options"),null,200).path("data");
        assertTrue(scoped.isArray());
    }

    @Test
    void contractNameCanChangeOnActiveContractsWithoutChangingIdentityAmountsOrSignedSnapshots() throws Exception {
        JsonNode active=activate(createDraft(createCustomer("合同改名关联测试")));long id=active.path("id").asLong();
        String snapshot=jdbc.queryForObject("SELECT snapshot_json FROM oa_crm_contract_version WHERE contract_id=? AND version_no=?",String.class,id,active.path("effectiveVersion").asInt());
        long project=createLinkedProject(id);
        String projectName=jdbc.queryForObject("SELECT name FROM oa_delivery_project WHERE id=?",String.class,project);
        jdbc.update("INSERT INTO oa_crm_contract_receipt(contract_id,term_key,amount,receipt_date) VALUES(?,'first',250,CURRENT_DATE)",id);
        JsonNode renamed=call(admin,put(base+"/"+id+"/name"),Map.of("name","  新合同展示名称  ","originalName",active.path("name").asText(),"revision",active.path("revision").asInt(),"code","试图更换编号","amount",9999),200).path("data");
        assertEquals("新合同展示名称",renamed.path("name").asText());assertEquals(id,renamed.path("id").asLong());assertEquals(active.path("code"),renamed.path("code"));assertEquals(active.path("versionNo"),renamed.path("versionNo"));assertEquals(active.path("effectiveVersion"),renamed.path("effectiveVersion"));assertEquals("active",renamed.path("status").asText());assertEquals(1000,renamed.path("amount").asInt());assertEquals(250,renamed.path("receivedAmount").asInt());
        assertEquals(snapshot,jdbc.queryForObject("SELECT snapshot_json FROM oa_crm_contract_version WHERE contract_id=? AND version_no=?",String.class,id,active.path("effectiveVersion").asInt()));
        assertEquals(projectName,jdbc.queryForObject("SELECT name FROM oa_delivery_project WHERE id=?",String.class,project));
        assertEquals("新合同展示名称",call(admin,get("/project/delivery/projects/"+project),null,200).path("data").path("contractName").asText());
        JsonNode ledger=call(admin,get("/project/crm/finance/ledger").param("contractId",String.valueOf(id)),null,200).path("data").path("rows");assertEquals("新合同展示名称",ledger.get(0).path("contractName").asText());
        assertEquals(1,jdbc.queryForObject("SELECT COUNT(*) FROM oa_crm_contract_history WHERE contract_id=? AND action='rename' AND reason LIKE '%新合同展示名称%'",Integer.class,id));
        assertEquals(1,call(admin,get(base).param("keyword","新合同展示名称"),null,200).path("total").asInt());
    }

    @Test
    void contractNameChangeDuringApprovalKeepsFrozenNamesAndApprovalsUsable() throws Exception {
        JsonNode draft=createDraft(createCustomer("合同审批期间改名"));long id=draft.path("id").asLong();JsonNode pending=action(admin,id,"submit",Map.of("revision",draft.path("revision").asInt()));
        JsonNode renamed=call(admin,put(base+"/"+id+"/name"),Map.of("name","审批期间的新名称","originalName",pending.path("name").asText(),"revision",pending.path("revision").asInt()),200).path("data");
        assertEquals(pending.path("revision"),renamed.path("revision"));assertEquals("pending",renamed.path("status").asText());
        assertEquals(pending.path("name").asText(),mapper.readTree(jdbc.queryForObject("SELECT snapshot_json FROM oa_crm_contract_version WHERE contract_id=? AND version_no=?",String.class,id,pending.path("versionNo").asInt())).path("name").asText());
        call(admin,put(base+"/"+id+"/name"),Map.of("name","旧页面覆盖","originalName",pending.path("name").asText(),"revision",pending.path("revision").asInt()),409);
        JsonNode approved=completeContract(reviewer,id,Map.of("decision","approved"));assertEquals("approved",approved.path("status").asText());assertEquals("审批期间的新名称",approved.path("name").asText());
    }

    @Test
    void contractNameChangeDoesNotInvalidateSigningOrTerminationApproval() throws Exception {
        JsonNode approved=approveDraft(createDraft(createCustomer("签署及终止期间改名")));long id=approved.path("id").asLong();publishSignFlow("17690000901");
        JsonNode signing=action(admin,id,"sign",Map.of("revision",approved.path("revision").asInt(),"signedDate",today.toString()));
        call(admin,put(base+"/"+id+"/name"),Map.of("name","签署中的展示名称","originalName",signing.path("name").asText(),"revision",signing.path("revision").asInt()),200);
        completeSigning(reviewer,signing.path("signingWorkflow"),true,"同意签署",200);
        JsonNode active=call(admin,get(base+"/"+id),null,200).path("data");assertEquals("active",active.path("status").asText());assertEquals("签署中的展示名称",active.path("name").asText());
        cancelDeliveryProjects(id);call(admin,put("/system/module/341201/actions/terminate"),Map.of("flowDesignEnabled",true),200);publishContractButtonFlow("terminate","17690000901");
        JsonNode termination=call(admin,post(base+"/"+id+"/terminate"),Map.of("revision",active.path("revision").asInt()),200).path("data");JsonNode current=call(admin,get(base+"/"+id),null,200).path("data");
        call(admin,put(base+"/"+id+"/name"),Map.of("name","终止期间的新名称","originalName",current.path("name").asText(),"revision",current.path("revision").asInt()),200);
        completeSigning(reviewer,termination,true,"同意终止",200);JsonNode ended=call(admin,get(base+"/"+id),null,200).path("data");assertEquals("terminated",ended.path("status").asText());assertEquals("终止期间的新名称",ended.path("name").asText());
    }

    @Test
    void contractNameRequiresEditPermissionValidNameAndCurrentRevisionButDoesNotRequireUniqueNames() throws Exception {
        JsonNode draft=createDraft(createCustomer("改名权限测试"));long id=draft.path("id").asLong();var request=new LinkedHashMap<String,Object>(Map.of("name","统一展示名称","originalName",draft.path("name").asText(),"revision",draft.path("revision").asInt()));
        call(reviewer,put(base+"/"+id+"/name"),request,403);request.put("name","   ");call(admin,put(base+"/"+id+"/name"),request,400);request.put("name","长".repeat(201));call(admin,put(base+"/"+id+"/name"),request,400);request.put("name","统一展示名称");
        JsonNode first=call(admin,put(base+"/"+id+"/name"),request,200).path("data");call(admin,put(base+"/"+id+"/name"),request,409);
        JsonNode second=createDraft(draft.path("customerId").asLong());JsonNode renamed=call(admin,put(base+"/"+second.path("id").asLong()+"/name"),Map.of("name","统一展示名称","originalName",second.path("name").asText(),"revision",second.path("revision").asInt()),200).path("data");assertNotEquals(first.path("id"),renamed.path("id"));assertNotEquals(first.path("code"),renamed.path("code"));
        jdbc.update("UPDATE oa_crm_contract SET deleted=1 WHERE id=?",id);call(admin,put(base+"/"+id+"/name"),Map.of("name","已删除不应改名","originalName",first.path("name").asText(),"revision",first.path("revision").asInt()),409);
    }

    @Test
    void contractServiceSummaryKeepsSignedContentDuringDraftRevisionAndUsesDictionaryNames() throws Exception {
        long customer=createCustomer("合同服务内容展示测试");var body=payload(customer);
        body.put("serviceConfig",Map.of("recruitmentRequired",false,"payrollService",true,"socialInsuranceService",false,"housingFundService",true,"commercialInsuranceService",true));
        JsonNode draft=call(admin,post(base),body,200).path("data");long id=draft.path("id").asLong();
        assertFalse(draft.path("serviceConfig").path("recruitmentRequired").asBoolean());assertTrue(draft.path("serviceConfig").path("payrollService").asBoolean());assertTrue(draft.path("serviceConfig").path("commercialInsuranceService").asBoolean());
        JsonNode active=activate(draft);jdbc.update("UPDATE sys_dict_data SET dict_label='自定义风险服务名称' WHERE dict_type='crm_contract_service_type' AND dict_value='full_risk_transfer'");
        JsonNode revision=action(admin,id,"revision",Map.of("revision",active.path("revision").asInt()));
        var edited=payload(customer);edited.put("revision",revision.path("revision").asInt());edited.put("serviceType","position_outsourcing");edited.put("serviceConfig",Map.of("recruitmentRequired",true,"payrollService",false,"socialInsuranceService",true,"housingFundService",false,"commercialInsuranceService",false));
        JsonNode detail=call(admin,put(base+"/"+id),edited,200).path("data");
        assertEquals("position_outsourcing",detail.path("serviceType").asText());assertEquals("full_risk_transfer",detail.path("effectiveServiceType").asText());assertEquals("自定义风险服务名称",detail.path("effectiveServiceTypeLabel").asText());
        assertTrue(detail.path("serviceConfig").path("recruitmentRequired").asBoolean());assertFalse(detail.path("effectiveServiceConfig").path("recruitmentRequired").asBoolean());assertTrue(detail.path("effectiveServiceConfig").path("payrollService").asBoolean());assertTrue(detail.path("effectiveServiceConfig").path("housingFundService").asBoolean());assertTrue(detail.path("effectiveServiceConfig").path("commercialInsuranceService").asBoolean());assertFalse(detail.path("effectiveServiceConfig").path("socialInsuranceService").asBoolean());
        JsonNode row=call(admin,get(base).param("customerId",String.valueOf(customer)),null,200).path("rows").get(0);assertEquals(detail.path("effectiveServiceTypeLabel"),row.path("effectiveServiceTypeLabel"));assertEquals(detail.path("effectiveServiceConfig"),row.path("effectiveServiceConfig"));
    }

    @Test
    void grantedCustomerAndContractPagesRespectAllDataScopeForNonAdministrators() throws Exception {
        long customer=createCustomer("跨部门范围回归客户");
        JsonNode draft=createDraft(customer);
        long contract=draft.path("id").asLong();
        jdbc.update("UPDATE sys_role SET data_scope='1' WHERE role_id=991");
        // All-data scope alone must not grant the page or any write button.
        call(outsider,get("/project/merchant/list"),null,403);
        jdbc.update("INSERT INTO sys_role_module(role_id,module_id) VALUES(991,340352),(991,341201)");
        JsonNode customers=call(outsider,get("/project/merchant/list").param("customerId",String.valueOf(customer)),null,200);
        assertEquals(1,customers.path("total").asInt());
        assertEquals(customer,customers.path("rows").get(0).path("id").asLong());
        call(outsider,get("/project/merchant/"+customer),null,200);
        JsonNode contractRows=call(outsider,get(base).param("customerId",String.valueOf(customer)),null,200);
        assertEquals(1,contractRows.path("total").asInt());
        call(outsider,get(base+"/"+contract),null,200);
        assertTrue(call(outsider,get(base+"/customers").param("name","跨部门范围回归客户"),null,200).path("data").size()>0);
        call(outsider,put(base+"/"+contract),payload(customer),403);
        jdbc.update("UPDATE sys_role SET data_scope='5' WHERE role_id=991");
        assertEquals(0,call(outsider,get("/project/merchant/list").param("customerId",String.valueOf(customer)),null,200).path("total").asInt());
        assertEquals(0,call(outsider,get(base).param("customerId",String.valueOf(customer)),null,200).path("total").asInt());
        call(outsider,get("/project/merchant/"+customer),null,403);
        call(outsider,get(base+"/"+contract),null,403);
    }

    @Test
    void customerOwnerScopeFollowsDepartmentChildrenAndTenantInsteadOfRoleNames() {
        jdbc.update("INSERT INTO sys_dept(dept_id,parent_id,ancestors,dept_name) VALUES(99891,325,'0,325','范围测试子部门')");
        jdbc.update("UPDATE sys_user SET dept_id=99891 WHERE user_id=902");
        jdbc.update("UPDATE sys_role SET data_scope='5' WHERE role_id=991");
        assertTrue(customerAccess.canAccessOwner(901L,"901"));
        assertFalse(customerAccess.canAccessOwner(901L,902L));
        jdbc.update("UPDATE sys_role SET data_scope='3' WHERE role_id=991");
        assertFalse(customerAccess.canAccessOwner(901L,902L));
        jdbc.update("UPDATE sys_role SET data_scope='4' WHERE role_id=991");
        assertTrue(customerAccess.canAccessOwner(901L,902L));
        jdbc.update("UPDATE sys_user SET tenant_id=2 WHERE user_id=902");
        jdbc.update("UPDATE sys_role SET data_scope='1' WHERE role_id=991");
        assertFalse(customerAccess.canAccessOwner(901L,902L));
        var rows=List.<Map<String,Object>>of(Map.of("tenantId",1L,"ownerUserId",999999L),Map.of("tenantId",2L,"ownerUserId",901L));
        assertEquals(List.of(rows.get(0)),customerAccess.filterRows(901L,rows,"ownerUserId"));
    }

    private long createLinkedProject(long contract) {
        jdbc.update("INSERT INTO oa_delivery_project(tenant_id,customer_id,contract_id,code,name,manager_user_id,target_date,status,create_by) SELECT tenant_id,customer_id,id,CONCAT('CONTRACT-TEST-',id),'显式创建的合同测试项目',4,end_date,'active',1 FROM oa_crm_contract WHERE id=?",contract);
        return jdbc.queryForObject("SELECT MAX(id) FROM oa_delivery_project WHERE contract_id=?",Long.class,contract);
    }

    private void cancelDeliveryProjects(long contract) throws Exception {
        for (var project : jdbc.queryForList("SELECT id,revision FROM oa_delivery_project WHERE contract_id=? AND status NOT IN ('completed','cancelled')",contract)) {
            call(admin,post("/workflow/action/execute"),Map.of("moduleId",341802,"actionCode","status","payload",
                    Map.of("projectId",project.get("id"),"revision",project.get("revision"),"status","cancelled","reason","合同终止或结案前结束交付")),200);
        }
    }

    private JsonNode approveDraft(JsonNode draft) throws Exception {
        long id = draft.path("id").asLong();
        JsonNode pending = action(admin, id, "submit", Map.of("revision", draft.path("revision").asInt()));
        return completeContract(reviewer, id, Map.of("revision", pending.path("revision").asInt(), "decision", "approved"));
    }

    private void completeSigning(String auth, JsonNode workflow, boolean pass, String comment, int expected) throws Exception {
        call(auth, post("/activiti/process/complete"), Map.of("instanceId", workflow.path("instanceId").asText(),
                "taskId", workflow.path("taskId").asText(), "variables", Map.of("pass", pass, "comment", comment)), expected);
    }

    private void publishContractFlow(String... approvers) throws Exception {
        publishContractButtonFlow("submit", approvers);
    }

    private void publishSignFlow(String... approvers) throws Exception {
        call(admin, put("/system/module/341201/actions/sign"), Map.of("flowDesignEnabled", true), 200);
        publishContractButtonFlow("sign", approvers);
    }

    private void publishContractButtonFlow(String actionCode, String... approvers) throws Exception {
        List<Map<String, Object>> nodes = new ArrayList<>();
        List<Map<String, Object>> edges = new ArrayList<>();
        nodes.add(Map.of("id", "start", "type", "start", "name", "发起人"));
        String previous = "start";
        for (int index = 0; index < approvers.length; index++) {
            String nodeId = "approval_" + index;
            nodes.add(Map.of("id", nodeId, "type", "approval", "name", "合同审批" + (index + 1), "approver", approvers[index]));
            edges.add(Map.of("source", previous, "target", nodeId));
            previous = nodeId;
        }
        nodes.add(Map.of("id", "end", "type", "end", "name", "流程结束"));
        edges.add(Map.of("source", previous, "target", "end"));
        call(admin, post("/activiti/mongo/setProcess"), Map.of("tenantAppId", 1, "menuId", 341201,
                "menuName", "合同列表", "actionCode", actionCode, "approvalEnabled", true,
                "processData", Map.of("nodes", nodes, "edges", edges)), 200);
    }

    private long createCustomer(String name) throws Exception {
        return call(admin, post("/project/merchant"), Map.of("name", name, "industry", "软件与信息服务", "ownerUserId", 4), 200).path("data").asLong();
    }
    private Map<String, Object> term(int amount) {
        return new LinkedHashMap<>(Map.of("key", "first", "title", "服务费", "chargeMode", "fixed", "amount", amount, "trigger", "候选人入职", "dueDate", today.minusDays(1).toString(), "guaranteeDays", 90));
    }
    private Map<String, Object> payload(long customer) {
        return new LinkedHashMap<>(Map.of("customerId", customer, "name", "年度招聘合同", "serviceType", "full_risk_transfer", "serviceConfig", Map.of("recruitmentRequired",true), "amount", 1000, "startDate", today.minusDays(30).toString(), "endDate", today.plusDays(15).toString(), "feeTerms", new ArrayList<>(List.of(term(1000)))));
    }
    private JsonNode createDraft(long customer) throws Exception { return call(admin, post(base), payload(customer), 200).path("data"); }
    private JsonNode activate(JsonNode draft) throws Exception {
        long id = draft.path("id").asLong();
        JsonNode pending = action(admin, id, "submit", Map.of("revision", draft.path("revision").asInt(), "approvalUserId", 901));
        JsonNode approved = completeContract(reviewer, id, Map.of("revision", pending.path("revision").asInt(), "decision", "approved"));
        return action(admin, id, "sign", Map.of("revision", approved.path("revision").asInt(), "signedDate", today.toString()));
    }
    private JsonNode completeContract(String auth, long id, Map<String, Object> decision) throws Exception {
        JsonNode contract = call(admin, get(base + "/" + id), null, 200).path("data");
        completeContractTask(auth, contract, "approved".equals(decision.get("decision")), String.valueOf(decision.getOrDefault("comment", "")), 200);
        return call(auth, get(base + "/" + id), null, 200).path("data");
    }
    private void completeContractTask(String auth, JsonNode contract, boolean pass, String comment, int expected) throws Exception {
        JsonNode workflow = contract.path("workflow");
        call(auth, post("/project/activity/complete"), Map.of("instanceId", workflow.path("instanceId").asText(),
                "taskId", workflow.path("taskId").asText(), "variables", Map.of("pass", pass, "comment", comment)), expected);
    }
    private JsonNode action(String auth, long id, String action, Object data) throws Exception { return call(auth, post(base + "/" + id + "/" + action), data, 200).path("data"); }
    private String login(String name) throws Exception { return "Bearer " + call(null, post("/login"), Map.of("username", name, "password", "admin123123"), 200).path("token").asText(); }
    private JsonNode call(String auth, MockHttpServletRequestBuilder request, Object body, int expected) throws Exception {
        if (auth != null) request.header("Authorization", auth);
        if (body != null) request.contentType(MediaType.APPLICATION_JSON).content(mapper.writeValueAsString(body));
        JsonNode result = mapper.readTree(mvc.perform(request).andExpect(status().isOk()).andReturn().getResponse().getContentAsString(StandardCharsets.UTF_8));
        assertEquals(expected, result.path("code").asInt(), result.toString());
        return result;
    }
    private JsonNode find(JsonNode nodes, long id) {
        for (JsonNode node : nodes) { if (node.path("moduleId").asLong() == id) return node; JsonNode nested = find(node.path("children"), id); if (nested != null) return nested; }
        return null;
    }
}
