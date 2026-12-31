package com.seal.oa.oa;

import com.seal.oa.auth.AuthContext;
import com.seal.oa.common.ApiException;
import com.seal.oa.common.ApiResult;
import com.seal.oa.common.JdbcMaps;
import com.seal.oa.recruitment.RecruitmentService;
import com.seal.oa.system.SystemService;
import com.seal.oa.web.RequiresModuleAction;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.math.BigDecimal;
import java.sql.Date;
import java.sql.Timestamp;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

@RestController
public class MerchantController {
    @org.springframework.beans.factory.annotation.Autowired private PersonalWorkspaceService personalWorkspace;

    @org.springframework.beans.factory.annotation.Autowired private CustomerPipelineService pipeline;
    @org.springframework.beans.factory.annotation.Autowired private CustomerOpportunityStore opportunities;
    @org.springframework.beans.factory.annotation.Autowired private org.springframework.beans.factory.ObjectProvider<BusinessQueryController> business;
    @org.springframework.beans.factory.annotation.Autowired private org.springframework.transaction.PlatformTransactionManager transactions;

    @org.springframework.beans.factory.annotation.Autowired private OpportunityProfile profile;
    private static final long CUSTOMER_MODULE_ID = 340352L;

    private final JdbcTemplate jdbc;
    private final CustomerAccessService customerAccess;
    private final CustomerFollowupReminderService followupReminders;
    private final CrmContractService contracts;
    private final RecruitmentService recruitment;
    private final CustomerSerialGenerator customerSerials;
    private final SystemService systemService;

    public MerchantController(JdbcTemplate jdbc, CustomerAccessService customerAccess,
                              CustomerFollowupReminderService followupReminders, CrmContractService contracts,
                              RecruitmentService recruitment, CustomerSerialGenerator customerSerials,
                              SystemService systemService) {
        this.jdbc = jdbc;
        this.customerAccess = customerAccess;
        this.followupReminders = followupReminders;
        this.contracts = contracts;
        this.recruitment = recruitment;
        this.customerSerials = customerSerials;
        this.systemService = systemService;
    }

    @GetMapping("/project/merchant/list")
    @RequiresModuleAction(moduleId = CUSTOMER_MODULE_ID, action = "access")
    @com.seal.oa.workflow.PendingWorkflowView({"customer"}) public Map<String, Object> list(@RequestParam Map<String, String> query) {
        Map<String,Object> totals = new LinkedHashMap<>();
        List<Map<String, Object>> rows = CustomerPipelineService.filter(filteredCustomers(query),query,totals);
        int pageSize = Math.min(Math.max(integer(query.get("pageSize"), 10), 1), 200);
        int pageNum = Math.max(integer(query.get("pageNum"), 1), 1);
        int from = Math.min((pageNum - 1) * pageSize, rows.size());
        int to = Math.min(from + pageSize, rows.size());
        var pageRows=rows.subList(from,to);
        pipeline.guideContracts(pageRows);
        var page=ApiResult.page(pageRows,rows.size());
        page.put("pipelineTotals",totals);
        return page;
    }

    @GetMapping("/project/merchant/export")
    @RequiresModuleAction(moduleId = CUSTOMER_MODULE_ID, action = "export")
    public Map<String, Object> export(@RequestParam Map<String, String> query) {
        var rows=CustomerPipelineService.filter(filteredCustomers(query),query,new LinkedHashMap<>());
        for(int i=0;i<rows.size();i+=100)pipeline.guideContracts(rows.subList(i,Math.min(rows.size(),i+100)));
        return ApiResult.ok(rows);
    }

    @PostMapping("/project/merchant/import")
    @RequiresModuleAction(moduleId = CUSTOMER_MODULE_ID, action = "add")
    public Map<String, Object> importCustomers(@RequestBody Map<String, Object> body) {
        if (!(body.get("rows") instanceof List<?> rows) || rows.isEmpty()) {
            throw new ApiException(400, "导入文件没有可用数据");
        }
        if (rows.size() > 500) {
            throw new ApiException(400, "单次最多导入 500 条客户档案");
        }

        var transaction = new org.springframework.transaction.support.TransactionTemplate(transactions);
        transaction.setIsolationLevel(org.springframework.transaction.TransactionDefinition.ISOLATION_READ_COMMITTED);
        int pending=0;
        int imported = 0;
        int updated = 0;
        List<Map<String, Object>> errors = new ArrayList<>();
        Set<String> seenTaxNumbers = new HashSet<>();
        for (int index = 0; index < rows.size(); index++) {
            Object raw = rows.get(index);
            Map<String, Object> row = new LinkedHashMap<>();
            if (raw instanceof Map<?, ?> values) {
                values.forEach((key, value) -> {
                    if (key instanceof String name) row.put(name, value);
                });
            }
            String name = value(row.get("name"), "").trim();

            String taxNumber = value(row.get("taxNumber"), "").trim();
            if (!text(row.get("region")) && text(row.get("regionCode")))row.remove("regionCode");
            String reason = name.isBlank() ? "企业全称不能为空"
                    : !row.containsKey("opportunityTypes")&&!text(row.get("industry")) ? "旧版模板请填写行业" : "";
            if (!reason.isBlank()) {
                errors.add(importError(index + 2, name, reason));
                continue;
            }
            try {
                // System-owned columns in exported files cannot drive business actions.
                for(String key:List.of("sales","lastFollowupTime","attachment","contractDrafts","customerFiles","publicPool",
                        "contractAmount","receivedAmount","contractExpireDate","lastPaymentDate","cooperationPositions","referralCount","hireCount",
                        "sealMerchantUsers","sealMerchantAccounts","collaboratorIds"))row.remove(key);
                if(text(value(row.get("ownerUserName"),"")) && number(row.get("ownerUserId"),0)==0){
                    String owner=value(row.get("ownerUserName"),"").trim();
                    var ids=jdbc.queryForList("SELECT user_id FROM sys_user WHERE tenant_id=? AND del_flag='0' AND status='0' AND (nick_name=? OR user_name=?)",
                            Long.class,systemService.requireCurrentUser().tenantId(),owner,owner);
                    if(ids.size()!=1)throw new ApiException(400,"业务负责人未找到或存在重名，请填写唯一账号");
                    row.put("ownerUserId",ids.get(0));
                }
                if (!taxNumber.isBlank() && !seenTaxNumbers.add(taxNumber)) {
                    throw new ApiException(409, "同一个税号在导入文件中重复出现");
                }
                List<Long> matches = taxNumber.isBlank() ? List.of() : jdbc.queryForList(
                        "SELECT id FROM oa_merchant WHERE tenant_id = ? AND tax_number = ? ORDER BY id",
                        Long.class, systemService.requireCurrentUser().tenantId(),taxNumber);
                if (matches.size() > 1) {
                    throw new ApiException(409, "系统中存在多个相同税号的客户，请先处理重复档案");
                }
                if (matches.size() == 1) {
                    long id = matches.get(0);
                    if (!systemService.hasModuleAction(AuthContext.userId(), CUSTOMER_MODULE_ID, "edit")) {
                        throw new ApiException(403, "更新已有客户需要客户编辑权限");
                    }
                    var sales=pipeline.importFields(row);
                    String status=transaction.execute(tx -> {
                        updateImportedCustomer(id,row);
                        pipeline.syncOwner(id);
                        return sales.isEmpty()?"":pipeline.submit(id,sales,true,false);
                    });
                    if ("pendingApproval".equals(status)) pending++;
                    updated++;
                } else {
                    var sales=pipeline.importFields(row);
                    if(row.containsKey("opportunityTypes")&&OpportunityProfile.list(row.get("opportunityTypes")).isEmpty()
                            &&systemService.hasModuleAction(AuthContext.userId(),340590L,"add"))throw new ApiException(400,"新建客户商机请填写商机类型编码");
                    if(text(value(row.get("primaryContactName"),"")))row.put("sealMerchantUsers",List.of(importedContact(row)));
                    if (!sales.isEmpty() || systemService.hasModuleAction(AuthContext.userId(),340590L,"add"))
                        row.put("sales",sales);
                    var result=transaction.execute(tx -> create(row));
                    if ("pendingApproval".equals(result.get("salesStatus"))) pending++;
                    imported++;
                }
            } catch (ApiException exception) {
                errors.add(importError(index + 2, name, exception.getMessage()));
            }
        }
        return ApiResult.ok(Map.of(
                "pending", pending,
                "imported", imported,
                "updated", updated,
                "skipped", errors.size(),
                "errors", errors
        ));
    }

    private void updateImportedCustomer(long id, Map<String, Object> row) {
        Map<String, Object> existing = requireAccessibleMerchant(id);
        validateDuplicate(row, id);
        row = normalizeCustomerDictionaries(row, existing);
        profile.customerFields(row,existing,true);
        saveSource(id,row);
        if(number(row.get("ownerUserId"),0)>0 && number(row.get("ownerUserId"),0)!=number(existing.get("ownerUserId"),0))
            throw new ApiException(400,"已有客户变更负责人请使用客户分配");
        if(text(value(row.get("primaryContactName"),""))){
            var contact=importedContact(row);
            var contacts=jdbc.queryForList("SELECT id FROM oa_merchant_contact WHERE merchant_id=? AND name=? ORDER BY id",Long.class,id,contact.get("name"));
            if(contacts.size()>1)throw new ApiException(400,"客户对接人重名，请手动核对");
            jdbc.update("UPDATE oa_merchant_contact SET primary_contact='0' WHERE merchant_id=?",id);
            if(contacts.isEmpty())saveChildren(id,Map.of("sealMerchantUsers",List.of(contact)));
            else jdbc.update("UPDATE oa_merchant_contact SET primary_contact='1',position=COALESCE(NULLIF(?,''),position),phone=COALESCE(NULLIF(?,''),phone) WHERE id=?",contact.get("position"),contact.get("phone"),contacts.get(0));
        }
        Map<String, String> columns = new LinkedHashMap<>();
        columns.put("name", "name");
        columns.put("type", "type");
        columns.put("address", "address");
        columns.put("taxpayerType", "taxpayer_type");
        columns.put("industry", "industry");
        columns.put("companyScale", "company_scale");
        columns.put("region", "region");
        columns.put("enterpriseNature", "enterprise_nature");
        columns.put("customerSource", "customer_source");
        columns.put("remark", "remark");
        columns.put("attachment", "attachment");
        StringBuilder sql = new StringBuilder("UPDATE oa_merchant SET ");
        List<Object> args = new ArrayList<>();
        for (Map.Entry<String, String> field : columns.entrySet()) {
            String value = value(row.get(field.getKey()), "").trim();
            if (value.isBlank()) continue;
            if (!args.isEmpty()) sql.append(", ");
            sql.append(field.getValue()).append(" = ?");
            args.add(value);
        }
        if (args.isEmpty()) return;
        sql.append(", update_time = ? WHERE id = ?");
        args.add(Timestamp.valueOf(LocalDateTime.now()));
        args.add(id);
        jdbc.update(sql.toString(), args.toArray());
    }

    private Map<String,String> importedContact(Map<String,Object> row) {
        return Map.of("name",value(row.get("primaryContactName"),"").trim(),"phone",value(row.get("primaryContactPhone"),""),
                "position",value(row.get("primaryContactPosition"),""),"primaryContact","1");
    }

    private void saveSource(long id, Map<String,Object> row) {
        jdbc.update("UPDATE oa_merchant SET source_detail=?,source_note=?,region_code=? WHERE id=? AND tenant_id=?",
                row.get("sourceDetail"),row.get("sourceNote"),row.get("regionCode"),id,systemService.requireCurrentUser().tenantId());
    }

    private Map<String, Object> importError(int row, String name, String reason) {
        Map<String, Object> error = new LinkedHashMap<>();
        error.put("row", row);
        error.put("name", name);
        error.put("reason", reason);
        return error;
    }

    private List<Map<String, Object>> filteredCustomers(Map<String, String> query) {
        StringBuilder where = new StringBuilder("WHERE m.status = '0' AND m.tenant_id = ?");
        List<Object> args = new ArrayList<>();
        args.add(systemService.requireCurrentUser().tenantId());
        appendContains(where, args, query, "name", "m.name LIKE ?");
        appendEquals(where, args, query, "industry", "m.industry = ?");
        appendEquals(where, args, query, "companyScale", "m.company_scale = ?");
        if(text(query.get("regionCode"))&&query.get("regionCode").matches("[0-9]{6}")){
            String code=query.get("regionCode");
            where.append(" AND (m.region_code LIKE ? OR m.region LIKE ?)");
            args.add(code.substring(0,code.endsWith("0000")?2:code.endsWith("00")?4:6)+"%");
            args.add(query.getOrDefault("region",code)+"%");
        } else appendEquals(where, args, query, "region", "m.region = ?");
        appendEquals(where,args,query,"sourceDetail","m.source_detail = ?");
        appendEquals(where, args, query, "enterpriseNature", "m.enterprise_nature = ?");
        appendEquals(where, args, query, "customerSource", "m.customer_source = ?");
        appendEquals(where, args, query, "cooperationStatus", "m.cooperation_status = ?");
        if(!"portfolio".equals(query.get("customerRelation")))appendEquals(where, args, query, "ownerUserId", "m.owner_user_id = ?");
        where.append(" AND m.public_pool = ?");
        args.add("1".equals(query.get("publicPool")) ? "1" : "0");
        appendEquals(where, args, query, "customerId", "m.id = ?");

        List<Map<String, Object>> rows = JdbcMaps.camelCase(jdbc.queryForList("""
                SELECT m.*, d.dept_name AS owner_dept_name, u.dept_id AS owner_dept_id,
                       (SELECT COUNT(*) FROM oa_merchant_contact c WHERE c.merchant_id = m.id) AS contact_count,
                       (SELECT COUNT(*) FROM oa_recruit_job j WHERE j.customer_id=m.id) AS job_count,
                       (SELECT COUNT(*) FROM oa_crm_contract c WHERE c.customer_id=m.id AND c.effective_version>0) AS signed_count,
                       (SELECT c.name FROM oa_merchant_contact c WHERE c.merchant_id=m.id
                        ORDER BY c.primary_contact DESC,c.id LIMIT 1) AS primary_contact_name,
                       (SELECT c.position FROM oa_merchant_contact c WHERE c.merchant_id=m.id ORDER BY c.primary_contact DESC,c.id LIMIT 1) AS primary_contact_position,
                       (SELECT c.phone FROM oa_merchant_contact c WHERE c.merchant_id=m.id ORDER BY c.primary_contact DESC,c.id LIMIT 1) AS primary_contact_phone,
                       (SELECT f.content FROM oa_customer_followup f WHERE f.merchant_id=m.id AND f.tenant_id=m.tenant_id ORDER BY f.followup_time DESC,f.id DESC LIMIT 1) AS last_followup_result,
                       (SELECT COUNT(*) FROM oa_merchant_collaborator co WHERE co.merchant_id = m.id) AS collaborator_count,
                       (SELECT f.next_plan FROM oa_customer_followup f
                        WHERE f.merchant_id = m.id AND f.tenant_id = m.tenant_id
                        ORDER BY f.followup_time DESC, f.id DESC LIMIT 1) AS next_followup_plan,
                       (SELECT f.next_followup_time FROM oa_customer_followup f
                        WHERE f.merchant_id = m.id AND f.tenant_id = m.tenant_id
                        ORDER BY f.followup_time DESC, f.id DESC LIMIT 1) AS next_followup_time
                FROM oa_merchant m
                LEFT JOIN sys_user u ON u.user_id = m.owner_user_id
                LEFT JOIN sys_dept d ON d.dept_id = u.dept_id
                %s
                ORDER BY m.create_time DESC, m.id DESC
                """.formatted(where), args.toArray()));
        if (!"1".equals(query.get("publicPool"))) {
            rows = customerAccess.filterRows(AuthContext.userId(), rows, "ownerUserId");
        }
        if("portfolio".equals(query.get("customerRelation"))){
            if(number(query.get("ownerUserId"),0L)!=AuthContext.userId())throw new ApiException(403,"我的看板仅支持本人关联客户范围");
            var filters=new LinkedHashMap<String,String>();for(String key:List.of("keyword","customerId","contractId","role","recruitmentRequired")){String value=query.get("portfolio"+Character.toUpperCase(key.charAt(0))+key.substring(1));if(value!=null)filters.put(key,value);}
            var ids=personalWorkspace.customerScope(query.getOrDefault("portfolioPerspective","customer"),filters);
            rows=rows.stream().filter(row->ids.contains(number(row.get("id"),0L))).toList();
        }
        decorateCustomerLabels(rows);
        rows.forEach(this::decorateCustomer);
        pipeline.enrich(rows);
        return rows;
    }

    @GetMapping("/project/merchant/options")
    @RequiresModuleAction(moduleId = CUSTOMER_MODULE_ID, action = "access")
    public Map<String, Object> options(@RequestParam Map<String, String> query) {
        StringBuilder where = new StringBuilder("WHERE m.status = '0' AND m.public_pool = '0'");
        List<Object> args = new ArrayList<>();
        appendContains(where, args, query, "name", "m.name LIKE ?");
        List<Map<String, Object>> rows = JdbcMaps.camelCase(jdbc.queryForList("""
                SELECT m.id, m.tenant_id, m.name, m.serial, m.industry, m.cooperation_status,
                       m.owner_user_id, m.owner_user_name, m.create_by,
                       u.dept_id AS owner_dept_id
                FROM oa_merchant m
                LEFT JOIN sys_user u ON u.user_id = m.owner_user_id
                %s ORDER BY m.name
                """.formatted(where), args.toArray()));
        return ApiResult.ok(customerAccess.filterRows(AuthContext.userId(), rows, "ownerUserId"));
    }

    @GetMapping("/project/merchant/owner/options")
    @RequiresModuleAction(moduleId = CUSTOMER_MODULE_ID, action = "access")
    public Map<String, Object> ownerOptions(@RequestParam Map<String, String> query) {
        String purpose = query.getOrDefault("purpose", "owner");
        if (java.util.Set.of("collaborator", "previousOwner").contains(purpose)) {
            long actor = AuthContext.userId();
            if (!systemService.hasModuleAction(actor, CUSTOMER_MODULE_ID, "edit"))
                throw new ApiException(403, "无权分配客户");
            return ApiResult.ok(customerAccess.assignmentOptions(actor, "previousOwner".equals(purpose)));
        }
        return ApiResult.ok(customerAccess.ownerOptions(AuthContext.userId(), query.get("keyword")));
    }

    @GetMapping("/project/merchant/{id:\\d+}")
    @RequiresModuleAction(moduleId = CUSTOMER_MODULE_ID, action = "access")
    @com.seal.oa.workflow.PendingWorkflowView({"customer"}) public Map<String, Object> detail(@PathVariable Long id) {
        Map<String, Object> merchant = requireAccessibleMerchant(id);
        decorateCustomerLabels(List.of(merchant));
        decorateCustomer(merchant);
        merchant.put("sealMerchantAccounts", JdbcMaps.camelCase(jdbc.queryForList(
                "SELECT * FROM oa_merchant_account WHERE merchant_id = ? ORDER BY id", id)));
        merchant.put("sealMerchantUsers", JdbcMaps.camelCase(jdbc.queryForList("""
                SELECT id, merchant_id, name, phone, wechat, email, position,
                       decision_role, primary_contact, remark
                FROM oa_merchant_contact WHERE merchant_id = ? ORDER BY primary_contact DESC, id
                """, id)));
        merchant.put("collaborators", JdbcMaps.camelCase(jdbc.queryForList("""
                SELECT c.user_id, c.user_name, u.nick_name
                FROM oa_merchant_collaborator c
                LEFT JOIN sys_user u ON u.user_id = c.user_id
                WHERE c.merchant_id = ? ORDER BY c.id
                """, id)));
        merchant.put("followups", followups(id));
        pipeline.enrich(List.of(merchant));
        pipeline.guideContracts(List.of(merchant));
        return ApiResult.ok(merchant);
    }

    @PostMapping("/project/merchant")
    @Transactional(isolation=org.springframework.transaction.annotation.Isolation.READ_COMMITTED)
    @RequiresModuleAction(moduleId = CUSTOMER_MODULE_ID, action = "add")
    public Map<String, Object> create(@RequestBody Map<String, Object> body) {
        if (value(body.get("name"),"").isBlank()) throw new ApiException(400,"请填写公司名称");
        if (body.containsKey("sales")) jdbc.queryForList("SELECT module_id FROM sys_module WHERE module_id=? FOR UPDATE",CUSTOMER_MODULE_ID);
        validateDuplicate(body, 0L);
        body = normalizeCustomerDictionaries(body, null);
        String serial = customerSerials.next();
        long ownerUserId = ownerId(body);
        requireOwnerAccess(ownerUserId);
        jdbc.update("""
                INSERT INTO oa_merchant (
                    tenant_id, serial, name, type, address, tax_number, taxpayer_type,
                    industry, company_scale, region, enterprise_nature, customer_source,
                    cooperation_status, owner_user_id, owner_user_name, public_pool, assigned_at,
                    last_followup_time, contract_expire_date, last_payment_date,
                    cooperation_positions, referral_count, hire_count, contract_amount,
                    received_amount, remark, attachment, create_by
                ) VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)
                """,
                systemService.requireCurrentUser().tenantId(),
                serial,
                value(body.get("name"), "未命名客户"),
                value(body.get("type"), "客户"),
                value(body.get("address"), ""),
                value(body.get("taxNumber"), ""),
                value(body.get("taxpayerType"), ""),
                value(body.get("industry"), ""),
                value(body.get("companyScale"), ""),
                value(body.get("region"), ""),
                value(body.get("enterpriseNature"), ""),
                value(body.get("customerSource"), ""),
                defaultString(body.get("cooperationStatus"), "潜在客户"),
                ownerUserId,
                nickName(ownerUserId),
                defaultString(body.get("publicPool"), "0"),
                Timestamp.valueOf(LocalDateTime.now()),
                dateTime(body.get("lastFollowupTime")),
                sqlDate(body.get("contractExpireDate")),
                sqlDate(body.get("lastPaymentDate")),
                number(body.get("cooperationPositions"), 0L),
                number(body.get("referralCount"), 0L),
                number(body.get("hireCount"), 0L),
                decimal(body.get("contractAmount")),
                decimal(body.get("receivedAmount")),
                value(body.get("remark"), ""),
                value(body.get("attachment"), ""),
                AuthContext.username());
        Long id = jdbc.queryForObject("SELECT id FROM oa_merchant WHERE tenant_id=? AND serial=?", Long.class,
                systemService.requireCurrentUser().tenantId(),serial);
        profile.customerFields(body,Map.of(),false);
        saveSource(id,body);
        saveChildren(id, body);
        saveCollaborators(id, body);
        followupReminders.synchronizeCustomer(id);
        var response=ApiResult.ok(id);
        if (body.get("sales") instanceof Map<?,?> sales)
            response.put("salesStatus",pipeline.submit(id,sales,false,false));
        return response;
    }

    @PutMapping("/project/merchant")
    @Transactional(isolation=org.springframework.transaction.annotation.Isolation.READ_COMMITTED)
    @RequiresModuleAction(moduleId = CUSTOMER_MODULE_ID, action = "edit")
    public Map<String, Object> update(@RequestBody Map<String, Object> body) {
        long id = number(body.get("id"), 0L);
        Map<String, Object> customer = requireAccessibleMerchant(id);
        if ("1".equals(String.valueOf(body.get("publicPool")))) contracts.requireReleasable(id);
        validateDuplicate(body, id);
        body = normalizeCustomerDictionaries(body, customer);
        long ownerUserId = body.containsKey("ownerUserId") ? ownerId(body) : number(customer.get("ownerUserId"), 0L);
        requireOwnerAccess(ownerUserId);
        jdbc.update("""
                UPDATE oa_merchant SET name = ?, type = ?, address = ?, tax_number = ?,
                    taxpayer_type = ?, industry = ?, company_scale = ?, region = ?,
                    enterprise_nature = ?, customer_source = ?, cooperation_status = ?,
                    owner_user_id = ?, owner_user_name = ?, public_pool = ?,
                    last_followup_time = COALESCE(
                        (SELECT MAX(followup_time) FROM oa_customer_followup WHERE merchant_id = ?),
                        ?, last_followup_time), contract_expire_date = ?, last_payment_date = ?,
                    cooperation_positions = ?, referral_count = ?, hire_count = ?,
                    contract_amount = ?, received_amount = ?, remark = ?, attachment = ?,
                    update_time = ? WHERE id = ?
                """,
                value(body.get("name"), ""),
                value(body.get("type"), "客户"),
                value(body.get("address"), ""),
                value(body.get("taxNumber"), ""),
                value(body.get("taxpayerType"), ""),
                value(body.get("industry"), ""),
                value(body.get("companyScale"), ""),
                value(body.get("region"), ""),
                value(body.get("enterpriseNature"), ""),
                value(body.get("customerSource"), ""),
                defaultString(body.get("cooperationStatus"), "潜在客户"),
                ownerUserId,
                nickName(ownerUserId),
                defaultString(body.get("publicPool"), "0"),
                id,
                dateTime(body.get("lastFollowupTime")),
                sqlDate(body.get("contractExpireDate")),
                sqlDate(body.get("lastPaymentDate")),
                number(body.get("cooperationPositions"), 0L),
                number(body.get("referralCount"), 0L),
                number(body.get("hireCount"), 0L),
                decimal(body.get("contractAmount")),
                decimal(body.get("receivedAmount")),
                value(body.get("remark"), ""),
                value(body.get("attachment"), ""),
                Timestamp.valueOf(LocalDateTime.now()),
                id);
        jdbc.update("DELETE FROM oa_merchant_account WHERE merchant_id = ?", id);
        jdbc.update("DELETE FROM oa_merchant_contact WHERE merchant_id = ?", id);
        jdbc.update("DELETE FROM oa_merchant_collaborator WHERE merchant_id = ?", id);
        profile.customerFields(body,customer,false);
        saveSource(id,body);
        saveChildren(id, body);
        saveCollaborators(id, body);
        contracts.syncCustomer(id);
        contracts.syncOwnership(id);
        pipeline.syncOwner(id);
        if (recruitment.managedCustomer(id)) recruitment.syncCustomer(id);
        followupReminders.synchronizeCustomer(id);
        var response=ApiResult.ok(id);
        if (body.get("sales") instanceof Map<?,?> sales)
            response.put("salesStatus",pipeline.submit(id,sales,false,false));
        return response;
    }

    @PostMapping("/project/merchant/{id}/opportunity")
    @Transactional(isolation=org.springframework.transaction.annotation.Isolation.READ_COMMITTED)
    @RequiresModuleAction(moduleId = CUSTOMER_MODULE_ID, action = "access")
    public Map<String,Object> startOpportunity(@PathVariable Long id,@RequestBody Map<String,Object> body) {
        requireAccessibleMerchant(id);
        return ApiResult.ok(Map.of("status",pipeline.submit(id,body,false,Boolean.TRUE.equals(body.get("reactivate")))));
    }

    @DeleteMapping("/project/merchant/{id:\\d+}")
    @Transactional
    @RequiresModuleAction(moduleId = CUSTOMER_MODULE_ID, action = "remove")
    public Map<String, Object> delete(@PathVariable Long id) {
        Map<String, Object> customer = requireAccessibleMerchant(id);
        if (recruitment.managedCustomer(id)) throw new ApiException(409, "客户已有合作职位，请保留客户及招聘历史");
        if (jdbc.queryForObject("SELECT COUNT(*) FROM oa_crm_contract WHERE customer_id = ?", Long.class, id) > 0) {
            throw new ApiException(409, "客户已关联合同，请保留客户档案和合同历史");
        }
        Long followupCount = jdbc.queryForObject(
                "SELECT COUNT(*) FROM oa_customer_followup WHERE merchant_id = ?",
                Long.class,
                id);
        boolean hasOpportunity = CustomerOpportunityStore.current(opportunities.all()).containsKey(id);
        boolean draft = Set.of("草稿", "潜在客户")
                .contains(String.valueOf(customer.get("cooperationStatus")));
        if (!draft || (followupCount != null && followupCount > 0L)
                || hasOpportunity) {
            jdbc.update("UPDATE oa_merchant SET status = '1', update_time = CURRENT_TIMESTAMP WHERE id = ?", id);
            followupReminders.synchronizeCustomer(id);
            return ApiResult.ok(Map.of("deleted", false, "disabled", true));
        }
        jdbc.update("DELETE FROM oa_merchant_account WHERE merchant_id = ?", id);
        jdbc.update("DELETE FROM oa_merchant_contact WHERE merchant_id = ?", id);
        jdbc.update("DELETE FROM oa_merchant_collaborator WHERE merchant_id = ?", id);
        jdbc.update("DELETE FROM oa_merchant WHERE id = ?", id);
        followupReminders.synchronizeCustomer(id);
        return ApiResult.ok(Map.of("deleted", true, "disabled", false));
    }

    @GetMapping("/project/merchant/{id:\\d+}/followups")
    @RequiresModuleAction(moduleId = CUSTOMER_MODULE_ID, action = "access")
    public Map<String, Object> followupList(@PathVariable Long id) {
        requireAccessibleMerchant(id);
        return ApiResult.ok(followups(id));
    }

    @PostMapping("/project/merchant/{id:\\d+}/followups")
    @Transactional
    @RequiresModuleAction(moduleId = CUSTOMER_MODULE_ID, action = "track")
    @com.seal.oa.workflow.WorkflowEndpoint(name = "保存客户跟进", validator = "validateFollowup")
    public Map<String, Object> addFollowup(@PathVariable Long id, @RequestBody Map<String, Object> body) {
        validateFollowup(id, body);
        String content = value(body.get("content"), "").trim();
        Timestamp followupTime = dateTime(body.get("followupTime"));
        if (followupTime == null) {
            followupTime = Timestamp.valueOf(LocalDateTime.now());
        }
        if (body.containsKey("advanceTo")) {
            var target=String.valueOf(body.get("advanceTo"));
            if (!Set.of("需求确认","方案报价","商务谈判").contains(target))
                throw new ApiException(400,"请选择下一阶段，赢单或输单请单独确认");
            business.getObject().addStage(Map.of("businessId",body.get("opportunityId"),"state",target,
                    "remark",content,"recordTime",followupTime.toLocalDateTime().format(DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss"))));
        }
        jdbc.update("""
                INSERT INTO oa_customer_followup (
                    tenant_id, merchant_id, followup_time, method, content, next_plan,
                    next_followup_time, owner_user_id, owner_user_name, create_by
                ) VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?)
                """,
                systemService.requireCurrentUser().tenantId(),
                id,
                followupTime,
                value(body.get("method"), "电话"),
                content,
                value(body.get("nextPlan"), ""),
                dateTime(body.get("nextFollowupTime")),
                AuthContext.userId(),
                nickName(AuthContext.userId()),
                AuthContext.username());
        refreshLastFollowup(id);
        followupReminders.synchronizeCustomer(id);
        return ApiResult.ok();
    }

    public void validateFollowup(Long id, Map<String, Object> body) {
        requireAccessibleMerchant(id);
        if (body.containsKey("advanceTo")) {
            if (!systemService.hasModuleAction(AuthContext.userId(),340590L,"track"))
                throw new ApiException(403,"没有推进商机的权限");
            var sale=CustomerOpportunityStore.current(opportunities.all()).get(id);
            if (sale==null || number(body.get("opportunityId"),0)!=number(sale.get("id"),0))
                throw new ApiException(409,"当前商机已变化，请刷新后重试");
        }
        dateTime(body.get("followupTime"));
        dateTime(body.get("nextFollowupTime"));
    }

    @DeleteMapping("/project/merchant/followup/{id}")
    @Transactional
    @RequiresModuleAction(moduleId = CUSTOMER_MODULE_ID, action = "track")
    public Map<String, Object> deleteFollowup(@PathVariable Long id) {
        List<Long> merchantIds = jdbc.queryForList("""
                SELECT merchant_id FROM oa_customer_followup WHERE id = ?
                """, Long.class, id);
        if (merchantIds.isEmpty()) {
            throw new ApiException(404, "跟进记录不存在");
        }
        requireAccessibleMerchant(merchantIds.get(0));
        jdbc.update("DELETE FROM oa_customer_followup WHERE id = ?", id);
        refreshLastFollowup(merchantIds.get(0));
        followupReminders.synchronizeCustomer(merchantIds.get(0));
        return ApiResult.ok();
    }

    @PostMapping("/project/merchant/{id:\\d+}/assign")
    @Transactional
    @RequiresModuleAction(moduleId = CUSTOMER_MODULE_ID, action = "edit")
    public Map<String, Object> assign(@PathVariable Long id, @RequestBody Map<String, Object> body) {
        requireAccessibleMerchant(id);
        long ownerUserId = ownerId(body);
        requireOwnerAccess(ownerUserId);
        jdbc.update("""
                UPDATE oa_merchant SET owner_user_id = ?, owner_user_name = ?,
                    public_pool = '0', assigned_at = CURRENT_TIMESTAMP, update_time = CURRENT_TIMESTAMP
                WHERE id = ?
                """, ownerUserId, nickName(ownerUserId), id);
        jdbc.update("DELETE FROM oa_merchant_collaborator WHERE merchant_id = ?", id);
        saveCollaborators(id, body);
        contracts.syncOwnership(id);
        pipeline.syncOwner(id);
        followupReminders.synchronizeCustomer(id);
        return ApiResult.ok();
    }

    @PostMapping("/project/merchant/{id:\\d+}/release")
    @Transactional
    @RequiresModuleAction(moduleId = CUSTOMER_MODULE_ID, action = "edit")
    public Map<String, Object> release(@PathVariable Long id) {
        requireAccessibleMerchant(id);
        contracts.requireReleasable(id);
        jdbc.update("""
                UPDATE oa_merchant SET owner_user_id = NULL, owner_user_name = '',
                    public_pool = '1', assigned_at = CURRENT_TIMESTAMP, update_time = CURRENT_TIMESTAMP
                WHERE id = ?
                """, id);
        pipeline.syncOwner(id);
        followupReminders.synchronizeCustomer(id);
        return ApiResult.ok();
    }

    @PostMapping("/project/merchant/{id:\\d+}/claim")
    @Transactional
    @RequiresModuleAction(moduleId = CUSTOMER_MODULE_ID, action = "access")
    public Map<String, Object> claim(@PathVariable Long id) {
        opportunities.customer(id);
        Map<String, Object> customer = requireAccessibleMerchant(id);
        if (!"1".equals(String.valueOf(customer.get("publicPool")))) {
            throw new ApiException(400, "该客户不在公海");
        }
        jdbc.update("""
                UPDATE oa_merchant SET owner_user_id = ?, owner_user_name = ?,
                    public_pool = '0', assigned_at = CURRENT_TIMESTAMP, update_time = CURRENT_TIMESTAMP
                WHERE id = ?
                """, AuthContext.userId(), nickName(AuthContext.userId()), id);
        pipeline.syncOwner(id);
        followupReminders.synchronizeCustomer(id);
        return ApiResult.ok();
    }

    @PostMapping("/project/merchant/handover")
    @Transactional
    @RequiresModuleAction(moduleId = CUSTOMER_MODULE_ID, action = "edit")
    public Map<String, Object> handover(@RequestBody Map<String, Object> body) {
        long fromUserId = number(body.get("fromUserId"), 0L);
        long toUserId = number(body.get("toUserId"), 0L);
        if (fromUserId <= 0L || toUserId <= 0L || fromUserId == toUserId) {
            throw new ApiException(400, "请选择不同的原负责人和新负责人");
        }
        requireOwnerAccess(fromUserId);
        requireOwnerAccess(toUserId);
        List<Long> affectedCustomers = jdbc.queryForList("SELECT id FROM oa_merchant WHERE owner_user_id = ?", Long.class, fromUserId);
        int count = jdbc.update("""
                UPDATE oa_merchant SET owner_user_id = ?, owner_user_name = ?,
                    assigned_at = CURRENT_TIMESTAMP, update_time = CURRENT_TIMESTAMP
                WHERE owner_user_id = ?
                """, toUserId, nickName(toUserId), fromUserId);
        affectedCustomers.forEach(contracts::syncOwnership);
        affectedCustomers.forEach(pipeline::syncOwner);
        affectedCustomers.forEach(followupReminders::synchronizeCustomer);
        return ApiResult.ok(count);
    }

    @DeleteMapping("/project/merchant/user/{id}")
    @RequiresModuleAction(moduleId = CUSTOMER_MODULE_ID, action = "edit")
    public Map<String, Object> deleteContact(@PathVariable Long id) {
        List<Long> merchantIds = jdbc.queryForList("""
                SELECT merchant_id FROM oa_merchant_contact WHERE id = ?
                """, Long.class, id);
        if (merchantIds.isEmpty()) {
            throw new ApiException(404, "联系人不存在");
        }
        requireAccessibleMerchant(merchantIds.get(0));
        jdbc.update("DELETE FROM oa_merchant_contact WHERE id = ?", id);
        return ApiResult.ok();
    }

    @DeleteMapping("/project/merchant/account/{id}")
    @RequiresModuleAction(moduleId = CUSTOMER_MODULE_ID, action = "edit")
    public Map<String, Object> deleteAccount(@PathVariable Long id) {
        List<Long> merchantIds = jdbc.queryForList("""
                SELECT merchant_id FROM oa_merchant_account WHERE id = ?
                """, Long.class, id);
        if (merchantIds.isEmpty()) {
            throw new ApiException(404, "银行账户不存在");
        }
        requireAccessibleMerchant(merchantIds.get(0));
        jdbc.update("DELETE FROM oa_merchant_account WHERE id = ?", id);
        return ApiResult.ok();
    }

    @GetMapping("/project/merchant/account/query")
    @RequiresModuleAction(moduleId = CUSTOMER_MODULE_ID, action = "access")
    public Map<String, Object> account(@RequestParam Map<String, String> query) {
        StringBuilder where = new StringBuilder();
        List<Object> args = new ArrayList<>();
        appendContains(where, args, query, "account", "account LIKE ?");
        appendEquals(where, args, query, "merchantId", "merchant_id = ?");
        List<Map<String, Object>> rows = JdbcMaps.camelCase(jdbc.queryForList("""
                SELECT a.*, m.owner_user_id, m.owner_user_name, m.create_by,
                       u.dept_id AS owner_dept_id
                FROM oa_merchant_account a
                JOIN oa_merchant m ON m.id = a.merchant_id
                LEFT JOIN sys_user u ON u.user_id = m.owner_user_id
                WHERE m.status = '0' AND m.public_pool = '0'
                %s ORDER BY a.id DESC
                """.formatted(where), args.toArray()));
        rows = customerAccess.filterRows(AuthContext.userId(), rows, "ownerUserId");
        return ApiResult.ok(rows.isEmpty() ? null : rows.get(0));
    }

    private List<Map<String, Object>> followups(Long merchantId) {
        List<Map<String, Object>> rows = JdbcMaps.camelCase(jdbc.queryForList("""
                SELECT * FROM oa_customer_followup
                WHERE merchant_id = ? ORDER BY followup_time DESC, id DESC
                """, merchantId));
        rows.forEach(row -> {
            row.put("followupTime", formatted(row.get("followupTime")));
            row.put("nextFollowupTime", formatted(row.get("nextFollowupTime")));
            row.put("createTime", formatted(row.get("createTime")));
        });
        return rows;
    }

    private void refreshLastFollowup(long customerId) {
        jdbc.update("""
                UPDATE oa_merchant SET last_followup_time =
                    (SELECT MAX(followup_time) FROM oa_customer_followup WHERE merchant_id = ?)
                WHERE id = ?
                """, customerId, customerId);
    }

    private void saveChildren(Long merchantId, Map<String, Object> body) {
        if (body.get("sealMerchantUsers") instanceof List<?> contacts) {
            for (Object raw : contacts) {
                if (!(raw instanceof Map<?, ?> contact)) {
                    continue;
                }
                jdbc.update("""
                        INSERT INTO oa_merchant_contact (
                            merchant_id, name, phone, wechat, email, position,
                            decision_role, primary_contact, remark
                        ) VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?)
                        """,
                        merchantId,
                        value(contact.get("name"), ""),
                        value(contact.get("phone"), ""),
                        value(contact.get("wechat"), ""),
                        value(contact.get("email"), ""),
                        value(contact.get("position"), ""),
                        value(contact.get("decisionRole"), ""),
                        defaultString(contact.get("primaryContact"), "0"),
                        value(contact.get("remark"), ""));
            }
        }
        if (body.get("sealMerchantAccounts") instanceof List<?> accounts) {
            for (Object raw : accounts) {
                if (!(raw instanceof Map<?, ?> account)) {
                    continue;
                }
                jdbc.update("""
                        INSERT INTO oa_merchant_account (
                            merchant_id, account, account_name, bank, remark
                        ) VALUES (?, ?, ?, ?, ?)
                        """,
                        merchantId,
                        value(account.get("account"), ""),
                        value(account.get("accountName"), ""),
                        value(account.get("bank"), ""),
                        value(account.get("remark"), ""));
            }
        }
    }

    private void saveCollaborators(Long merchantId, Map<String, Object> body) {
        if (!(body.get("collaboratorIds") instanceof List<?> values)) {
            return;
        }
        for (Object raw : values) {
            long userId = number(raw, 0L);
            if (userId > 0L) {
                jdbc.update("""
                        INSERT INTO oa_merchant_collaborator (merchant_id, user_id, user_name)
                        VALUES (?, ?, ?)
                        """, merchantId, userId, nickName(userId));
            }
        }
    }

    private void validateDuplicate(Map<String, Object> body, long currentId) {
        String name = value(body.get("name"), "").trim();
        String taxNumber = value(body.get("taxNumber"), "").trim();
        List<Object> args = new ArrayList<>();
        args.add(systemService.requireCurrentUser().tenantId());
        args.add(currentId);
        args.add(name);
        StringBuilder where = new StringBuilder(
                "WHERE tenant_id=? AND id <> ? AND (LOWER(TRIM(name)) = LOWER(?)");
        if (text(taxNumber)) {
            where.append(" OR (tax_number IS NOT NULL AND tax_number <> '' AND tax_number = ?)");
            args.add(taxNumber);
        }
        where.append(")");
        Long count = jdbc.queryForObject(
                "SELECT COUNT(*) FROM oa_merchant " + where,
                Long.class,
                args.toArray()
        );
        if (count != null && count > 0L) {
            throw new ApiException(409, "客户名称或税号已存在，请勿重复建档");
        }
    }

    private void decorateCustomer(Map<String, Object> row) {
        row.put("recruitmentManaged", row.containsKey("jobCount") ? number(row.remove("jobCount"),0L)>0
                : recruitment.managedCustomer(number(row.get("id"), 0L)));
        row.put("contractManaged", row.containsKey("signedCount") ? number(row.remove("signedCount"),0L)>0
                : contracts.managedCustomer(number(row.get("id"), 0L)));
        row.put("publicPool", "1".equals(String.valueOf(row.get("publicPool"))) ? "1" : "0");
        row.put("createTime", formatted(row.get("createTime")));
        row.put("assignedAt", formatted(row.get("assignedAt")));
        row.put("lastFollowupTime", formatted(row.get("lastFollowupTime")));
        row.put("contractExpireDate", dateString(row.get("contractExpireDate")));
        row.put("lastPaymentDate", dateString(row.get("lastPaymentDate")));
        row.put("tenantId_", row.get("tenantId"));
        Map<String, Object> dept = new LinkedHashMap<>();
        dept.put("deptId", row.get("ownerDeptId"));
        dept.put("deptName", row.get("ownerDeptName"));
        row.put("ownerDept", dept);
        row.put("contactCount", number(row.get("contactCount"), 0L));
        row.put("collaboratorCount", number(row.get("collaboratorCount"), 0L));
    }

    private void decorateCustomerLabels(List<Map<String, Object>> rows) {
        if (rows.isEmpty()) return;
        Map<String, Map<String, String>> labels = new LinkedHashMap<>();
        for (Map<String, Object> dictionary : jdbc.queryForList("SELECT dict_type,dict_value,dict_label FROM sys_dict_data WHERE dict_type IN (?,?,?,?,?)",
                com.seal.oa.system.BusinessDictionary.CUSTOMER_INDUSTRY,
                com.seal.oa.system.BusinessDictionary.CUSTOMER_SCALE,
                com.seal.oa.system.BusinessDictionary.CUSTOMER_NATURE,
                com.seal.oa.system.BusinessDictionary.CUSTOMER_SOURCE,
                com.seal.oa.system.BusinessDictionary.CUSTOMER_TAXPAYER)) {
            labels.computeIfAbsent(String.valueOf(dictionary.get("dict_type")), ignored -> new LinkedHashMap<>())
                    .put(String.valueOf(dictionary.get("dict_value")), String.valueOf(dictionary.get("dict_label")));
        }
        Map<String, String[]> fields = Map.of(
                "industry", new String[]{com.seal.oa.system.BusinessDictionary.CUSTOMER_INDUSTRY, "industryLabel"},
                "companyScale", new String[]{com.seal.oa.system.BusinessDictionary.CUSTOMER_SCALE, "companyScaleLabel"},
                "enterpriseNature", new String[]{com.seal.oa.system.BusinessDictionary.CUSTOMER_NATURE, "enterpriseNatureLabel"},
                "customerSource", new String[]{com.seal.oa.system.BusinessDictionary.CUSTOMER_SOURCE, "customerSourceLabel"},
                "taxpayerType", new String[]{com.seal.oa.system.BusinessDictionary.CUSTOMER_TAXPAYER, "taxpayerTypeLabel"});
        for (Map<String, Object> row : rows) for (var entry : fields.entrySet()) {
            Object value = row.get(entry.getKey());
            if (value == null) continue;
            String label = labels.getOrDefault(entry.getValue()[0], Map.of()).get(String.valueOf(value));
            if (label != null) row.put(entry.getValue()[1], label);
        }
    }

    private Map<String, Object> normalizeCustomerDictionaries(Map<String, Object> input, Map<String, Object> existing) {
        Map<String, Object> body = new LinkedHashMap<>(input);
        Map<String, String[]> fields = Map.of(
                "industry", new String[]{com.seal.oa.system.BusinessDictionary.CUSTOMER_INDUSTRY, "industry"},
                "companyScale", new String[]{com.seal.oa.system.BusinessDictionary.CUSTOMER_SCALE, "companyScale"},
                "enterpriseNature", new String[]{com.seal.oa.system.BusinessDictionary.CUSTOMER_NATURE, "enterpriseNature"},
                "customerSource", new String[]{com.seal.oa.system.BusinessDictionary.CUSTOMER_SOURCE, "customerSource"},
                "taxpayerType", new String[]{com.seal.oa.system.BusinessDictionary.CUSTOMER_TAXPAYER, "taxpayerType"});
        for (var entry : fields.entrySet()) {
            String field = entry.getKey();
            String selected = value(body.get(field), "").trim();
            if (selected.isEmpty()) continue;
            if (existing != null && selected.equals(value(existing.get(entry.getValue()[1]), ""))) continue;
            List<Map<String, Object>> matches = jdbc.queryForList("SELECT dict_value FROM sys_dict_data WHERE dict_type=? AND status='0' AND (dict_value=? OR dict_label=?) ORDER BY CASE WHEN dict_value=? THEN 0 ELSE 1 END LIMIT 1",
                    entry.getValue()[0], selected, selected, selected);
            if (matches.isEmpty()) throw new ApiException(400, "客户“" + field + "”必须选择系统启用的字典选项");
            body.put(field, matches.get(0).get("dict_value"));
        }
        return body;
    }

    private Map<String, Object> requireMerchant(Long id) {
        List<Map<String, Object>> rows = JdbcMaps.camelCase(jdbc.queryForList("""
                SELECT m.*, d.dept_name AS owner_dept_name, u.dept_id AS owner_dept_id
                FROM oa_merchant m
                LEFT JOIN sys_user u ON u.user_id = m.owner_user_id
                LEFT JOIN sys_dept d ON d.dept_id = u.dept_id
                WHERE m.id = ?
                """, id));
        if (rows.isEmpty()) {
            throw new ApiException(404, "客户不存在");
        }
        return rows.get(0);
    }

    private Map<String, Object> requireAccessibleMerchant(Long id) {
        Map<String, Object> merchant = requireMerchant(id);
        if (!("1".equals(String.valueOf(merchant.get("publicPool")))
                ? sameTenantPublicMerchant(merchant)
                : customerAccess.canAccessRow(AuthContext.userId(), merchant, "ownerUserId"))) {
            throw new ApiException(403, "无权访问该客户");
        }
        return merchant;
    }

    private boolean sameTenantPublicMerchant(Map<String,Object> merchant) {
        Long tenant=jdbc.queryForObject("SELECT tenant_id FROM sys_user WHERE user_id=?",Long.class,AuthContext.userId());
        return java.util.Objects.equals(String.valueOf(tenant),String.valueOf(merchant.get("tenantId")));
    }

    private void requireOwnerAccess(Long userId) {
        List<Map<String, Object>> rows = JdbcMaps.camelCase(jdbc.queryForList("""
                SELECT user_id, user_name, nick_name, dept_id
                FROM sys_user u
                WHERE user_id = ? AND del_flag = '0' AND status = '0' AND %s
                """.formatted(com.seal.oa.system.MemberIdentity.internalCondition("u")), userId));
        if (rows.isEmpty()) {
            throw new ApiException(400, "客户负责人不存在或已停用");
        }
        Map<String, Object> owner = rows.get(0);
        if (!customerAccess.canAccessOwner(AuthContext.userId(), owner.get("userId"))) {
            throw new ApiException(403, "无权将客户分配给该负责人");
        }
    }

    private long ownerId(Map<String, Object> body) {
        long ownerId = number(body.get("ownerUserId"), 0L);
        return ownerId > 0L ? ownerId : AuthContext.userId();
    }

    private String nickName(Long userId) {
        if (userId == null || userId <= 0L) {
            return "";
        }
        List<String> names = jdbc.queryForList(
                "SELECT nick_name FROM sys_user WHERE user_id = ?",
                String.class,
                userId
        );
        return names.isEmpty() ? "" : names.get(0);
    }

    private void appendContains(
            StringBuilder where,
            List<Object> args,
            Map<String, String> query,
            String key,
            String condition
    ) {
        if (text(query.get(key))) {
            where.append(" AND ").append(condition);
            args.add("%" + query.get(key) + "%");
        }
    }

    private void appendEquals(
            StringBuilder where,
            List<Object> args,
            Map<String, String> query,
            String key,
            String condition
    ) {
        if (text(query.get(key))) {
            where.append(" AND ").append(condition);
            args.add(query.get(key));
        }
    }

    private long number(Object value, long defaultValue) {
        try {
            if (value instanceof Number number) {
                return number.longValue();
            }
            String text = value == null ? "" : String.valueOf(value).trim();
            return text.isEmpty() ? defaultValue : Long.parseLong(text);
        } catch (Exception ignored) {
            return defaultValue;
        }
    }

    private BigDecimal decimal(Object value) {
        try {
            String text = value == null ? "" : String.valueOf(value).trim();
            return text.isEmpty() ? BigDecimal.ZERO : new BigDecimal(text);
        } catch (Exception ignored) {
            return BigDecimal.ZERO;
        }
    }

    private Timestamp dateTime(Object value) {
        if (value == null || !text(value)) {
            return null;
        }
        if (value instanceof Timestamp timestamp) {
            return timestamp;
        }
        String text = String.valueOf(value).replace('T', ' ');
        try {
            return Timestamp.valueOf(text.length() > 19 ? text.substring(0, 19) : text);
        } catch (Exception ignored) {
            try {
                return Timestamp.valueOf(LocalDate.parse(text.substring(0, 10)).atStartOfDay());
            } catch (Exception ignoredAgain) {
                return null;
            }
        }
    }

    private Date sqlDate(Object value) {
        if (value == null || !text(value)) {
            return null;
        }
        try {
            return Date.valueOf(String.valueOf(value).substring(0, 10));
        } catch (Exception ignored) {
            return null;
        }
    }

    private String formatted(Object value) {
        if (value instanceof Timestamp timestamp) {
            return timestamp.toLocalDateTime()
                    .format(DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss"));
        }
        return value == null ? "" : String.valueOf(value);
    }

    private String dateString(Object value) {
        return value == null ? "" : String.valueOf(value);
    }

    private boolean text(Object value) {
        return value != null && !String.valueOf(value).isBlank();
    }

    private String value(Object value, String defaultValue) {
        return value == null ? defaultValue : String.valueOf(value);
    }

    private String defaultString(Object value, String defaultValue) {
        return text(value) ? String.valueOf(value) : defaultValue;
    }

    private int integer(String value, int defaultValue) {
        try {
            return Integer.parseInt(value);
        } catch (Exception ignored) {
            return defaultValue;
        }
    }
}
