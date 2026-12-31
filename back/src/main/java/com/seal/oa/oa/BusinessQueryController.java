package com.seal.oa.oa;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.seal.oa.auth.AuthContext;
import com.seal.oa.common.ApiException;
import com.seal.oa.common.ApiResult;
import com.seal.oa.system.DataScopeService;
import com.seal.oa.system.BusinessDepartments;
import com.seal.oa.system.SystemService;
import com.seal.oa.web.RequiresModuleAction;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

@RestController
@RequestMapping("/project/business")
@RequiresModuleAction(moduleId = 340590L)
public class BusinessQueryController {

    private static final String MODULE = "/project/business/list";
    private static final List<String> ACTIVE_STAGES = List.of("初步接洽", "需求确认", "方案报价", "商务谈判");
    private static final TypeReference<Map<String, Object>> MAP_TYPE = new TypeReference<>() {
    };

    @org.springframework.beans.factory.annotation.Autowired private OpportunityProfile profile;
    @org.springframework.beans.factory.annotation.Autowired private CustomerFollowupReminderService customerReminders;
    private final SystemService system;
    private final CustomerOpportunityStore store;
    private final DataScopeService dataScopeService;
    private final JdbcTemplate jdbc;
    private final ObjectMapper objectMapper;
    private final BusinessFollowupReminderService followupReminders;

    public BusinessQueryController(
            SystemService system,
            CustomerOpportunityStore store,
            DataScopeService dataScopeService,
            JdbcTemplate jdbc,
            ObjectMapper objectMapper,
            BusinessFollowupReminderService followupReminders
    ) {
        this.system = system;
        this.store = store;
        this.dataScopeService = dataScopeService;
        this.jdbc = jdbc;
        this.objectMapper = objectMapper;
        this.followupReminders = followupReminders;
    }

    @GetMapping("/list")
    @RequiresModuleAction(moduleId = 340590L, action = "access")
    @com.seal.oa.workflow.PendingWorkflowView({"opportunity"}) public Map<String, Object> list(@RequestParam Map<String, String> query) {
        List<Map<String, Object>> rows = store.all().stream()
                .filter(row -> contains(row, "name", query.get("name")))
                .filter(row -> contains(row, "code", query.get("code")))
                .filter(row -> query.getOrDefault("customerId","").isBlank()
                        || query.get("customerId").equals(value(row.get("customerId"),"")))
                .filter(row -> contains(row, "customerName", query.get("customerName")))
                .filter(row -> contains(row, "stage", query.get("stage")))
                .filter(row -> contains(row, "ownerUserName", query.get("ownerUserName")))
                .filter(row -> searchAll(row, query.get("queryAll")))
                .sorted(com.seal.oa.common.ListOrder.newestFirst("expectedCloseDate", "createTime"))
                .toList();
        applyOwnerDepartments(rows);
        rows = dataScopeService.filterRows(
                AuthContext.userId(),
                rows,
                List.of("deptId", "dept_id"),
                List.of("createBy", "create_by", "ownerUserName", "ownerUserId")
        );
        int pageSize = Math.min(Math.max(integer(query.get("pageSize"), 10), 1), 200);
        int pageNum = Math.max(integer(query.get("pageNum"), 1), 1);
        int from = Math.min((pageNum - 1) * pageSize, rows.size());
        int to = Math.min(from + pageSize, rows.size());
        return ApiResult.page(rows.subList(from, to), rows.size());
    }

    @GetMapping("/owner/options")
    @RequiresModuleAction(moduleId = 340590L, action = "access")
    public Map<String, Object> ownerOptions(@RequestParam Map<String, String> query) {
        return ApiResult.ok(salesOwners(query.get("keyword")));
    }

    private List<Map<String,Object>> salesOwners(String keyword) {
        long actor = AuthContext.userId();
        return new BusinessDepartments(jdbc, system.requireCurrentUser().tenantId())
                .owners(actor, dataScopeService.resolve(actor), keyword);
    }

    @GetMapping("/{id}")
    @RequiresModuleAction(moduleId = 340590L, action = "access")
    @com.seal.oa.workflow.PendingWorkflowView({"opportunity"}) public Map<String, Object> detail(@PathVariable String id) {
        return ApiResult.ok(requireAccessibleOpportunity(id));
    }

    @PostMapping
    @Transactional(isolation = Isolation.READ_COMMITTED)
    @RequiresModuleAction(moduleId = 340590L, action = "add")
    @com.seal.oa.workflow.WorkflowEndpoint(name = "新增商机", validator = "validateCreate")
    public Map<String, Object> create(@RequestBody Map<String, Object> body) {
        long customerId=number(body.get("customerId"),0);
        Map<String,Object> customer=customerId>0 ? requireCustomer(customerId) : null;
        // 商机使用兼容业务编号；串行分配，防止并发新建共用编号并串发负责人待办。
        jdbc.queryForList("SELECT module_id FROM sys_module WHERE module_id = ? FOR UPDATE", 340590L);
        var all=store.all();
        if (customer!=null) {
            var current=CustomerOpportunityStore.current(all).get(customerId);
            if (current!=null && (!CustomerOpportunityStore.ended(current) || !Boolean.TRUE.equals(body.get("reactivated"))
                    || number(body.get("previousOpportunityId"),0)!=number(current.get("id"),0))) {
                throw new ApiException(409,"该客户已有商机，请刷新后继续推进或从已结束的商机重新激活");
            }
        }
        long lastRecordId = all.stream()
                .map(row -> number(row.get("id"), 0L))
                .max(Long::compareTo)
                .orElse(0L);
        Long lastReminderId = jdbc.queryForObject("SELECT MAX(business_id) FROM oa_todo WHERE business_type = ?",
                Long.class, BusinessFollowupReminderService.BUSINESS_TYPE);
        // 删除后的商机编号仍被待办历史引用，不能复用给另一条商机。
        Long lastContractId = jdbc.queryForObject("SELECT MAX(opportunity_id) FROM oa_crm_contract", Long.class);
        long id = Math.max(Math.max(lastRecordId, number(lastReminderId,0)),number(lastContractId,0)) + 1L;
        Map<String, Object> payload = new LinkedHashMap<>(body);
        payload.put("id", id);
        if (value(payload.get("code"),"").isBlank()) payload.put("code","SJ-" + LocalDateTime.now()
                .format(DateTimeFormatter.ofPattern("yyyyMMddHHmmss")) + "-" + id);
        payload.put("stage", ACTIVE_STAGES.get(0));
        payload.put("businessState", ACTIVE_STAGES.get(0));
        if (customer!=null) {
            CustomerOpportunityStore.align(payload,customer);
            payload.put("statusLabel","推进中");
        } else assignSalesOwner(payload);
        payload.put("createBy", AuthContext.username());
        payload.put("createTime", LocalDateTime.now().toString());
        payload.put("sealBusinessStages", List.of(Map.of(
                "state", ACTIVE_STAGES.get(0),
                "recordTime", payload.get("createTime"),
                "remark", value(body.get("remark"), ""),
                "attachment", ""
        )));
        if (customer!=null) {
            payload.putAll(profile.normalize(body,Map.of(),false));
            profile.recordQuote(payload,Map.of());
        }
        insertRecord(payload);
        followupReminders.synchronize(payload);
        return ApiResult.ok(id);
    }

    @PutMapping
    @RequiresModuleAction(moduleId = 340590L, action = "edit")
    @Transactional(isolation = Isolation.READ_COMMITTED)
    @com.seal.oa.workflow.WorkflowEndpoint(name = "修改商机", validator = "validateUpdate")
    public Map<String, Object> update(@RequestBody Map<String, Object> body) {
        long id = number(body.get("id"), 0L);
        Map<String, Object> existing = lockOpportunity(id);
        String current = currentStage(existing);
        for (String key : List.of("stage", "businessState")) {
            if (body.containsKey(key) && !current.equals(body.get(key))) {
                throw new ApiException(400, "商机阶段只能通过阶段推进按顺序更新，请刷新后重试");
            }
        }
        Map<String, Object> changes = new LinkedHashMap<>(body);
        // Ordinary editing must never replace the stage history loaded before another progression.
        for (String key : List.of("stage", "businessState", "sealBusinessStages")) {
            changes.remove(key);
        }
        long customerId = number(existing.get("customerId"),0);
        if (changes.containsKey("customerId") && customerId!=number(changes.get("customerId"),0))
            throw new ApiException(409,"不能变更商机关联的客户");
        if (customerId>0) {
            var latest=CustomerOpportunityStore.current(store.all()).get(customerId);
            if (latest==null || number(latest.get("id"),0)!=id) throw new ApiException(409,"历史商机只读，请刷新后编辑当前商机");
            for (var field : List.of("reactivated","previousOpportunityId","statusLabel","createBy","createTime")) changes.remove(field);
            CustomerOpportunityStore.align(changes,requireCustomer(customerId));
            changes.putAll(profile.normalize(body,existing,false));
            profile.recordQuote(changes,existing);
        }
        existing.putAll(changes);
        if (customerId==0) assignSalesOwner(existing);
        existing.put("id", id);
        replaceRecord(id, existing);
        followupReminders.synchronize(existing);
        return ApiResult.ok(id);
    }

    public void validateCreate(Map<String, Object> body) {
        if (value(body.get("name"), "").isBlank()) throw new ApiException(400, "请输入商机名称");
        long customerId=number(body.get("customerId"),0);
        if (customerId>0) requireCustomer(customerId);
        else assignSalesOwner(new LinkedHashMap<>(body));
    }

    private Map<String,Object> requireCustomer(long id) {
        var customer=store.customer(id);
        if (!"0".equals(customer.get("status")) || "1".equals(customer.get("publicPool")))
            throw new ApiException(409,"请先领取有效客户再操作商机");
        if (!dataScopeService.canAccess(AuthContext.userId(),customer.get("deptId"),customer.get("ownerUserId")))
            throw new ApiException(403,"无权操作关联客户");
        return customer;
    }

    public void validateUpdate(Map<String, Object> body) {
        Map<String, Object> existing = requireAccessibleOpportunity(String.valueOf(body.getOrDefault("id", "")));
        String stage = currentStage(existing);
        for (String key : List.of("stage", "businessState")) {
            if (body.containsKey(key) && !stage.equals(body.get(key))) throw new ApiException(400, "商机阶段已变化，请刷新后重新提交");
        }
        Map<String, Object> merged = new LinkedHashMap<>(existing);
        merged.putAll(body);
        validateCreate(merged);
    }

    @DeleteMapping("/{id}")
    @Transactional(isolation = Isolation.READ_COMMITTED)
    @RequiresModuleAction(moduleId = 340590L, action = "remove")
    public Map<String, Object> delete(@PathVariable String id) {
        var row=lockOpportunity(number(id, 0L));
        if (number(row.get("customerId"),0)>0) throw new ApiException(409,"请在客户商机中管理关联客户，保留商机历史");
        store.delete(number(id,0L));
        followupReminders.cancel(number(id, 0L));
        return ApiResult.ok();
    }

    @PostMapping("/stage/insert")
    @RequiresModuleAction(moduleId = 340590L, action = "track")
    @Transactional(isolation = Isolation.READ_COMMITTED)
    public Map<String, Object> addStage(@RequestBody Map<String, Object> body) {
        long businessId = number(body.get("businessId"), 0L);
        Map<String, Object> opportunity;
        if (businessId > 0L) {
            opportunity = lockOpportunity(businessId);
        } else {
            String code = value(body.get("businessCode"), "");
            List<Map<String, Object>> matches = store.all().stream()
                    .filter(this::canAccess)
                    .filter(row -> code.equals(value(row.get("code"), "")))
                    .toList();
            if (matches.isEmpty()) throw new ApiException(404, "商机不存在");
            if (matches.size() > 1) throw new ApiException(400, "商机编码重复，请刷新页面后重试");
            opportunity = lockOpportunity(number(matches.get(0).get("id"), 0L));
        }
        long linkedCustomer=number(opportunity.get("customerId"),0);
        if (linkedCustomer>0) {
            var latest=CustomerOpportunityStore.current(store.all()).get(linkedCustomer);
            if (latest==null || number(latest.get("id"),0)!=number(opportunity.get("id"),0))
                throw new ApiException(409,"历史商机只读，请从客户商机进入当前商机");
            requireCustomer(linkedCustomer);
        }
        String current = currentStage(opportunity);
        String target = value(body.get("state"), "");
        int currentIndex = ACTIVE_STAGES.indexOf(current);
        boolean allowed = currentIndex >= 0 && (currentIndex < ACTIVE_STAGES.size() - 1
                ? ACTIVE_STAGES.get(currentIndex + 1).equals(target)
                : List.of("赢单", "输单").contains(target));
        if (!allowed) {
            throw new ApiException(400, "商机只能按顺序推进到下一阶段，不允许跳级、回退或再次推进已结束的商机");
        }
        if (value(body.get("recordTime"), "").isBlank()) {
            throw new ApiException(400, "请选择活动时间");
        }
        @SuppressWarnings("unchecked")
        List<Map<String, Object>> stages = opportunity.get("sealBusinessStages")
                instanceof List<?> values
                ? new ArrayList<>((List<Map<String, Object>>) values)
                : new ArrayList<>();
        stages.add(new LinkedHashMap<>(body));
        opportunity.put("sealBusinessStages", stages);
        opportunity.put("stage", target);
        opportunity.put("businessState", target);
        opportunity.put("statusLabel",List.of("赢单","输单").contains(target)?"已"+target:"推进中");
        replaceRecord(number(opportunity.get("id"), 0L), opportunity);
        followupReminders.synchronize(opportunity);
        if(linkedCustomer>0&&List.of("赢单","输单").contains(target)) customerReminders.synchronizeCustomer(linkedCustomer);
        return ApiResult.ok();
    }

    @DeleteMapping("/stage/{stageId}")
    @RequiresModuleAction(moduleId = 340590L, action = "edit")
    public Map<String, Object> deleteStage(@PathVariable Long stageId) {
        for (Map<String, Object> opportunity : store.all()) {
            if (!canAccess(opportunity)) {
                continue;
            }
            if (!(opportunity.get("sealBusinessStages") instanceof List<?> values)) {
                continue;
            }
            List<Map<String, Object>> stages = new ArrayList<>();
            for (Object raw : values) {
                if (raw instanceof Map<?, ?> stage
                        && number(stage.get("id"), 0L) != stageId) {
                    @SuppressWarnings("unchecked")
                    Map<String, Object> copy = new LinkedHashMap<>((Map<String, Object>) stage);
                    stages.add(copy);
                }
            }
            if (stages.size() != values.size()) {
                opportunity.put("sealBusinessStages", stages);
                replaceRecord(number(opportunity.get("id"), 0L), opportunity);
                return ApiResult.ok();
            }
        }
        return ApiResult.ok();
    }

    private String currentStage(Map<String, Object> opportunity) {
        for (String key : List.of("stage", "businessState")) {
            String stage = value(opportunity.get(key), "");
            if (!stage.isBlank()) return stage;
        }
        if (opportunity.get("sealBusinessStages") instanceof List<?> stages && !stages.isEmpty()
                && stages.get(stages.size() - 1) instanceof Map<?, ?> last) {
            return value(last.get("state"), ACTIVE_STAGES.get(0));
        }
        return ACTIVE_STAGES.get(0);
    }

    private Map<String, Object> lockOpportunity(long id) {
        // 客户、商机统一按客户在先的顺序加锁，避免与移交或同步资料互相等待。
        var before=requireAccessibleOpportunity(String.valueOf(id));
        long customerId=number(before.get("customerId"),0);
        if (customerId>0) requireCustomer(customerId);
        var row=store.locked(id);
        if (!canAccess(row)) throw new ApiException(403,"无权访问该商机");
        return row;
    }

    private Map<String, Object> requireOpportunity(String id) {
        return store.all().stream()
                .filter(row -> id.equals(String.valueOf(row.get("id"))))
                .findFirst()
                .orElseThrow(() -> new ApiException(404, "商机不存在"));
    }

    private Map<String, Object> requireAccessibleOpportunity(String id) {
        Map<String, Object> opportunity = requireOpportunity(id);
        if (!canAccess(opportunity)) {
            throw new ApiException(403, "无权访问该商机");
        }
        return opportunity;
    }

    private boolean canAccess(Map<String, Object> opportunity) {
        applyOwnerDepartment(opportunity);
        Object deptId = opportunity.containsKey("deptId")
                ? opportunity.get("deptId")
                : opportunity.get("dept_id");
        return dataScopeService.canAccess(
                AuthContext.userId(),
                deptId,
                opportunity.get("ownerUserId"),
                opportunity.get("ownerUserName"),
                opportunity.get("createBy")
        );
    }

    private void applyOwnerDepartments(List<Map<String, Object>> opportunities) {
        List<Long> ownerIds = opportunities.stream()
                .map(row -> number(row.get("ownerUserId"), 0L))
                .filter(id -> id > 0L)
                .distinct()
                .toList();
        if (ownerIds.isEmpty()) return;
        List<Object> args = new ArrayList<>(ownerIds);
        Map<Long, Long> ownerDepartments = new LinkedHashMap<>();
        jdbc.queryForList("SELECT user_id, dept_id FROM sys_user WHERE user_id IN ("
                        + String.join(",", java.util.Collections.nCopies(ownerIds.size(), "?")) + ")",
                args.toArray()).forEach(row -> ownerDepartments.put(
                number(row.get("user_id"), 0L), number(row.get("dept_id"), 0L)));
        opportunities.forEach(row -> {
            Long ownerDepartment = ownerDepartments.get(number(row.get("ownerUserId"), 0L));
            if (ownerDepartment != null && ownerDepartment > 0L) row.put("deptId", ownerDepartment);
        });
    }

    private void applyOwnerDepartment(Map<String, Object> opportunity) {
        long ownerId = number(opportunity.get("ownerUserId"), 0L);
        if (ownerId <= 0L) return;
        List<Long> departmentIds = jdbc.queryForList(
                "SELECT dept_id FROM sys_user WHERE user_id = ?", Long.class, ownerId);
        if (!departmentIds.isEmpty() && departmentIds.get(0) != null) {
            opportunity.put("deptId", departmentIds.get(0));
        }
    }

    private void assignSalesOwner(Map<String, Object> payload) {
        long requestedOwnerId = number(payload.get("ownerUserId"), 0L);
        var owners = salesOwners(null);
        long selected = requestedOwnerId > 0 ? requestedOwnerId : AuthContext.userId();
        var owner = owners.stream().filter(row -> number(row.get("userId"), 0L) == selected).findFirst()
                .orElseThrow(() -> new ApiException(400, "请选择有权查看的客户与合同管理业务部门在职成员作为商机负责人"));
        payload.put("ownerUserId", owner.get("userId"));
        payload.put("ownerUserName", owner.get("nickName"));
        payload.put("deptId", owner.get("deptId"));
    }

    private void insertRecord(Map<String, Object> payload) {
        try {
            jdbc.update("""
                    INSERT INTO biz_record (
                        tenant_id, module, business_key, payload_json, status, create_by, create_time
                    ) VALUES (?, ?, ?, ?, 'approved', ?, CURRENT_TIMESTAMP)
                    """,
                    system.requireCurrentUser().tenantId(),
                    MODULE,
                    MODULE + ":" + payload.get("id"),
                    objectMapper.writeValueAsString(payload),
                    AuthContext.username());
        } catch (Exception exception) {
            throw new ApiException(400, "商机数据保存失败");
        }
    }

    private void replaceRecord(long payloadId, Map<String, Object> payload) {
        if (payloadId!=number(payload.get("id"),0)) throw new ApiException(409,"商机编号不匹配");
        store.save(payload);
    }

    private boolean contains(Map<String, Object> row, String key, String query) {
        return query == null
                || query.isBlank()
                || value(row.get(key), "").toLowerCase().contains(query.toLowerCase());
    }

    private boolean searchAll(Map<String, Object> row, String query) {
        if (query == null || query.isBlank()) {
            return true;
        }
        return row.values().stream()
                .map(item -> item == null ? "" : String.valueOf(item))
                .anyMatch(item -> item.toLowerCase().contains(query.toLowerCase()));
    }

    private int integer(String value, int defaultValue) {
        try {
            return Integer.parseInt(value);
        } catch (Exception ignored) {
            return defaultValue;
        }
    }

    private long number(Object value, long defaultValue) {
        try {
            if (value instanceof Number number) {
                return number.longValue();
            }
            String text = value == null ? "" : String.valueOf(value);
            return text.isBlank() ? defaultValue : Long.parseLong(text);
        } catch (Exception ignored) {
            return defaultValue;
        }
    }

    private String value(Object value, String defaultValue) {
        return value == null ? defaultValue : String.valueOf(value);
    }
}
