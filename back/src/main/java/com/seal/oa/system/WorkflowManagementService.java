package com.seal.oa.system;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.seal.oa.common.ApiException;
import com.seal.oa.common.JdbcMaps;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/** Maintains application settings independently from versioned workflow definitions. */
@Service
public class WorkflowManagementService {
    @org.springframework.beans.factory.annotation.Autowired private com.seal.oa.workflow.BusinessReminderService reminders;
    private final JdbcTemplate jdbc;
    private final ObjectMapper json;
    private final SystemService system;
    private final WorkflowStartSettings starts;

    public WorkflowManagementService(JdbcTemplate jdbc, ObjectMapper json, SystemService system, WorkflowStartSettings starts) {
        this.starts = starts;
        this.jdbc = jdbc;
        this.json = json;
        this.system = system;
    }

    public Map<String, Object> list(SystemService.UserAccount user, Map<String, String> query) {
        List<Map<String, Object>> configurations = configurations(user);
        List<Map<String, Object>> modules = configurations.stream()
                .map(row -> Map.<String, Object>of("value", row.get("moduleFilter"), "label", row.get("modulePath")))
                .distinct().toList();
        String keyword = text(query.get("keyword")).trim().toLowerCase(Locale.ROOT);
        List<Map<String, Object>> rows = configurations.stream()
                .filter(row -> matches(row, "source", query.get("source")))
                .filter(row -> matches(row, "state", query.get("state")))
                .filter(row -> matches(row, "hasDraft", query.get("hasDraft")))
                .filter(row -> matches(row, "category", query.get("category")))
                .filter(row -> matches(row, "startEnabled", query.get("startEnabled")))
                .filter(row -> matches(row, "showCenter", query.get("showCenter")))
                .filter(row -> matches(row, "mode", query.get("mode")))
                .filter(row -> query.getOrDefault("department","").isBlank() || visible(row, number(query.get("department"))))
                .filter(row -> matches(row, "moduleFilter", query.get("module")))
                .filter(row -> matches(row, "tenantAppId", query.get("tenantAppId")))
                .filter(row -> keyword.isEmpty() || List.of("modulePath","actionName","actionCode","flowName","entryLocation",
                        "originalName","category","description").stream().anyMatch(field -> text(row.get(field)).toLowerCase(Locale.ROOT).contains(keyword)))
                .map(this::summary).toList();
        return Map.of("rows", rows, "total", rows.size(), "modules", modules,
                "departments", starts.departments(user.tenantId()),
                "categories", configurations.stream().map(row -> text(row.get("category"))).distinct().sorted(Comparator
                        .comparingInt((String category) -> {
                            int position = WorkflowPresentation.CATEGORIES.indexOf(category);
                            return position < 0 ? Integer.MAX_VALUE : position;
                        }).thenComparing(Comparator.naturalOrder())).toList(),
                "canDesign", canDesign(user.userId()),
                "canManageOrders", system.isSuperAdminIdentity(user.userId()),
                "statistics", statistics(configurations));
    }

    private Map<String, Integer> statistics(List<Map<String, Object>> configurations) {
        Map<String, Integer> counts = new LinkedHashMap<>();
        counts.put("total", configurations.size());
        for (String key : List.of("pending", "active", "closed", "unbound", "integration", "unpublished", "disabled", "draft")) {
            counts.put(key, 0);
        }
        for (var row : configurations) {
            String state = text(row.get("state"));
            counts.merge("unconfigured".equals(state) ? "pending" : state, 1, Integer::sum);
            // A published workflow can also have unpublished edits.
            if (Boolean.TRUE.equals(row.get("hasDraft"))) counts.merge("draft", 1, Integer::sum);
        }
        return counts;
    }

    public Map<String, Object> detail(SystemService.UserAccount user, Map<String, String> query) {
        String key = text(query.get("key"));
        Map<String, Object> row = configurations(user).stream().filter(item -> key.equals(item.get("key")))
                .findFirst().orElseThrow(() -> new ApiException(404, "流程配置不存在或不属于当前企业"));
        Map<String, Object> result = new LinkedHashMap<>(row);
        result.put("publishedNodes", nodes(object(row.get("publishedProcess")), user.tenantId()));
        result.put("draftNodes", nodes(object(row.get("draftProcess")), user.tenantId()));
        result.remove("publishedProcess");
        result.remove("draftProcess");
        result.put("canDesign", canDesign(user.userId()));
        return result;
    }

    @org.springframework.transaction.annotation.Transactional
    public void rename(SystemService.UserAccount user, Map<String,Object> body) {
        changeSettings(user, body, false);
    }

    @org.springframework.transaction.annotation.Transactional
    public void saveSettings(SystemService.UserAccount user, Map<String,Object> body) {
        changeSettings(user, body, true);
    }

    private void changeSettings(SystemService.UserAccount user, Map<String,Object> body, boolean settings) {
        if(!canDesign(user.userId()))throw new ApiException(403,"没有流程设计权限");
        String name=text(body.get("flowName")).trim(),key=text(body.get("key"));
        if(name.isEmpty()||name.length()>120)throw new ApiException(400,"请填写120字以内的流程名称");
        // Serialize name changes within the company, including configurations not yet published.
        jdbc.queryForList("SELECT tenant_id FROM sys_tenant WHERE tenant_id=? FOR UPDATE",user.tenantId());
        var row=configurations(user).stream().filter(item->key.equals(item.get("key"))).findFirst()
                .orElseThrow(()->new ApiException(404,"流程配置不存在或不属于当前企业"));
        if(!body.containsKey("expectedName")||!text(row.get("flowName")).equals(text(body.get("expectedName"))))
            throw new ApiException(409,"流程名称已变化，请刷新后重试");
        if (settings) starts.save(user.tenantId(), row, body);
        if (ApplicationFlows.CONTRACT_ENTRY.equals(key)) {
            if (!settings) throw new ApiException(400,"请在基础设置中修改合同申请名称");
            return;
        }
        if (name.equals(row.get("flowName"))) return;
        switch(text(row.get("source"))) {
            case "catalog" -> {
                jdbc.update("UPDATE oa_workflow_catalog SET flow_name=?,revision=revision+1,update_time=CURRENT_TIMESTAMP WHERE id=? AND tenant_id=?",name,row.get("workflowId"),user.tenantId());
                jdbc.update("UPDATE oa_process_design SET menu_name=?,update_time=CURRENT_TIMESTAMP WHERE id=? AND tenant_id=?",name,row.get("workflowId"),user.tenantId());
            }
            case "button" -> jdbc.update("UPDATE sys_module_action SET workflow_name=?,update_time=CURRENT_TIMESTAMP WHERE module_id=? AND action_code=?",name,row.get("moduleId"),row.get("actionCode"));
            case "form" -> {
                var form=jdbc.queryForMap("SELECT basic_setting FROM oa_form_definition WHERE form_key=? AND tenant_id=? FOR UPDATE",row.get("formId"),user.tenantId());
                var basic=new LinkedHashMap<>(object(form.get("basic_setting")));basic.put("flowName",name);
                try {
                    jdbc.update("UPDATE oa_form_definition SET flow_name=?,basic_setting=?,update_time=CURRENT_TIMESTAMP WHERE form_key=? AND tenant_id=?",name,json.writeValueAsString(basic),row.get("formId"),user.tenantId());
                }catch(com.fasterxml.jackson.core.JsonProcessingException ex){throw new ApiException(400,"流程名称保存失败");}
            }
            default -> throw new ApiException(400,"该流程不支持修改名称");
        }
    }

    public Map<String, Object> todoMessages(SystemService.UserAccount user) {
        long tenant = user.tenantId();
        List<Map<String, Object>> modules = rows("SELECT module_id,module_name,parent_id FROM sys_module WHERE tenant_id=?", tenant);
        Map<Long, Map<String, Object>> moduleIndex = new LinkedHashMap<>();
        modules.forEach(module -> moduleIndex.put(number(module.get("moduleId")), module));
        Map<String, String> actionNames = new LinkedHashMap<>();
        rows("""
                SELECT a.module_id,a.action_code,a.action_name FROM sys_module_action a
                JOIN sys_module m ON m.module_id=a.module_id WHERE m.tenant_id=? AND a.status='0'
                """, tenant).forEach(action -> actionNames.put(
                action.get("moduleId") + ":" + action.get("actionCode"), text(action.get("actionName"))));

        List<Map<String, Object>> result = new ArrayList<>();
        for (Map<String, Object> flow : configurations(user)) {
            if (!Boolean.TRUE.equals(flow.get("startEnabled")) || Boolean.TRUE.equals(flow.get("entryOnly"))) continue;
            if (!Boolean.TRUE.equals(flow.get("published")) || !enabled(flow.get("approvalEnabled"))
                    || !Boolean.TRUE.equals(flow.get("moduleEnabled")) || !"0".equals(text(flow.get("actionStatus")))
                    || text(flow.get("handlerKey")).isBlank()
                    || ("catalog".equals(flow.get("source")) && !Boolean.TRUE.equals(flow.get("bound")))) continue;
            var processNodes=object(flow.get("publishedProcess")).get("nodes") instanceof List<?> rawNodes?rawNodes.stream().map(this::object).toList():List.<Map<String,Object>>of();
            if(processNodes.stream().anyMatch(n->Set.of("approval","handling").contains(text(n.get("type"))))){
            Map<String, Object> row = new LinkedHashMap<>();
            row.put("key", "approval:" + flow.get("key"));
            row.put("modulePath", flow.get("modulePath"));
            row.put("flowName", flow.get("flowName"));
            row.put("entryName", flow.get("actionName"));
            row.put("actionCode", flow.get("actionCode"));
            row.put("messageType", "审批待办");
            row.put("recipient", "流程节点配置的审批人");
            row.put("trigger", "执行该按钮并进入已发布、已启用的审批流程时，为当前审批节点生成待办");
            row.put("source", "审批流程");
            row.put("triggerMethod","流程节点");row.put("handlingMode","按节点审批／办理");
            result.add(row);
            }
            for(var node:processNodes){
                boolean notification="notify".equals(node.get("type"));
                var notice=notification?com.seal.oa.workflow.BusinessReminderService.notificationConfiguration(node):object(node.get("completionNotice"));
                if(!notification&&!enabled(notice.get("enabled")))continue;
                var row=new LinkedHashMap<String,Object>();
                row.put("key","notice:"+flow.get("key")+":"+node.get("id"));row.put("modulePath",flow.get("modulePath"));row.put("flowName",flow.get("flowName")+" · "+node.get("name"));
                row.put("entryName",flow.get("actionName"));row.put("actionCode",flow.get("actionCode"));row.put("messageType","业务提醒");
                row.put("recipient",reminders.labels(notice,tenant));row.put("triggerMethod",notification?"流程提醒节点":"节点完成提醒");row.put("handlingMode","仅知会，无需办理");
                row.put("trigger",notification?"到达该节点时自动提醒，发送后继续流转；接收人查看或标记已读即可。":"该审批／办理节点成功完成后提醒，接收人无需审批或办理。");
                for(String field:List.of("source","workflowId","moduleId","moduleName","tenantAppId","formId","moduleEnabled","flowDesignEnabled","actionStatus"))if(flow.containsKey(field))row.put(field,flow.get(field));
                row.put("nodeId",node.get("id"));row.put("configurationSource","workflow");result.add(row);
            }
        }

        addBusinessTodo(result, moduleIndex, actionNames, tenant, 340352L, "add", "客户首次跟进提醒", "业务提醒",
                "客户负责人", "新建客户档案后；客户保持启用、非公海且负责人为有效成员时创建，首次跟进后办结。",
                "客户档案创建、负责人变更、认领或跟进会重新核对该待办。");
        addBusinessTodo(result, moduleIndex, actionNames, tenant, 340590L, "add", "商机首次跟进提醒", "业务提醒",
                "商机负责人", "新增或更新仍在推进中的商机且尚未跟进时创建；阶段结束或首次跟进后关闭。",
                "商机新增、编辑或阶段变更会重新核对该待办。");
        addBusinessTodo(result, moduleIndex, actionNames, tenant, 340352L, "", "客户风险提醒", "风险提醒",
                "客户负责人", "风险扫描发现需处理的客户风险时创建；风险消除后办结。",
                "系统按客户风险扫描结果维护，不对应单个按钮。");
        addBusinessTodo(result, moduleIndex, actionNames, tenant, 341005L, "publish", "工资条发布提醒", "业务提醒",
                "对应员工", "工资批次审批通过并发布工资条后，为批次内员工生成待办。",
                "工资管理中的发布工资条操作。");
        addBusinessTodo(result, moduleIndex, actionNames, tenant, 341802L, "add", "项目负责人提交办理提醒", "业务提醒",
                "创建时选择的项目负责人", "项目创建成功后发送；草稿不发，开启新建审批时审批生效后发送，关闭新建审批时直接创建后发送。",
                "点击进入项目空间核对资料，提交项目办理后办结；退回或撤回后恢复提醒，查看不等于提交。");
        addBusinessTodo(result, moduleIndex, actionNames, tenant, 341802L, "assign", "项目交付接单提醒", "业务提醒",
                "项目交付主负责人", "项目分配或移交生效后创建；主负责人确认接单后自动办结，移交关闭旧负责人待接单消息。",
                "项目台账的分配与移交操作；如配置已发布审批流程，则审批通过后才分配并发送待办。");
        addBusinessTodo(result, moduleIndex, actionNames, tenant, 341003L, "handover", "离职交接提醒", "业务提醒",
                "部门负责人", "成员离职时存在待交接业务，系统为部门负责人生成交接待办。",
                "人事异动中的离职处理触发，不是单独的审批流程。");
        result.sort(Comparator.comparing(row -> text(row.get("modulePath")) + text(row.get("entryName")) + text(row.get("flowName"))));
        return Map.of("rows", result, "total", result.size());
    }

    private void addBusinessTodo(List<Map<String, Object>> rows, Map<Long, Map<String, Object>> modules,
                                 Map<String, String> actionNames, long tenant, long moduleId, String actionCode,
                                 String flowName, String type, String recipient, String trigger, String source) {
        Map<String, Object> module = modules.get(moduleId);
        if (module == null) return;
        String entryName = actionCode.isBlank() ? "系统自动提醒"
                : actionNames.getOrDefault(moduleId + ":" + actionCode, actionCode);
        if (moduleId == 340352L && "add".equals(actionCode)) entryName = "新建客户档案";
        Map<String, Object> row = new LinkedHashMap<>();
        row.put("key", "business:" + moduleId + ":" + (actionCode.isBlank() ? flowName : actionCode));
        row.put("modulePath", modulePath(moduleId, modules));
        row.put("flowName", flowName);
        row.put("entryName", entryName);
        row.put("actionCode", actionCode.isBlank() ? "—" : actionCode);
        row.put("messageType", type);
        row.put("recipient", recipient);
        row.put("trigger", trigger);
        row.put("source", source);
        row.put("triggerMethod","业务事件");row.put("handlingMode","工资条发布提醒".equals(flowName)?"仅知会，无需办理":"按业务事项处理");
        if("业务提醒".equals(type)){
            String event=switch((int)moduleId){case 340352->"crmCustomerFollowup";case 340590->"crmOpportunityFollowup";case 341005->"hrPayslip";case 341003->"hrHandover";case 341802->"add".equals(actionCode)?"deliveryProjectLaunch":"deliveryProject";default->"";};
            if(!event.isBlank()){var config=reminders.configuration(tenant,event);row.put("eventKey",event);row.put("reminderEnabled",config.get("enabled"));row.put("recipient",Boolean.TRUE.equals(config.get("enabled"))?config.get("recipientLabel"):"已关闭提醒");}
        }
        rows.add(row);
    }

    private String modulePath(long moduleId, Map<Long, Map<String, Object>> modules) {
        List<String> path = new ArrayList<>();
        Set<Long> visited = new LinkedHashSet<>();
        for (Map<String, Object> current = modules.get(moduleId); current != null && visited.add(number(current.get("moduleId")));
             current = modules.get(number(current.get("parentId")))) path.add(0, text(current.get("moduleName")));
        return String.join(" / ", path);
    }

    private List<Map<String, Object>> configurations(SystemService.UserAccount user) {
        long tenant = user.tenantId();
        Map<Long, Map<String, Object>> modules = new LinkedHashMap<>();
        for (Map<String, Object> module : rows("SELECT module_id,parent_id,module_name,status FROM sys_module WHERE tenant_id=?", tenant)) {
            modules.put(number(module.get("moduleId")), module);
        }
        Map<String, Map<String, Object>> actions = new LinkedHashMap<>();
        for (Map<String, Object> row : rows("""
                SELECT a.module_id,a.action_code,a.action_name,a.handler_key,a.flow_design_enabled,
                       a.status AS action_status,a.create_time,a.update_time AS action_update_time,
                       m.module_name,m.route_name,a.workflow_name
                FROM sys_module_action a JOIN sys_module m ON m.module_id=a.module_id
                WHERE m.tenant_id=? AND a.status<>'2'
                ORDER BY m.module_sort,m.module_id,a.action_sort,a.action_code
                """, tenant)) {
            if (ModuleActionService.isApprovalPermissionOnly(number(row.get("moduleId")), text(row.get("actionCode")))) continue;
            actions.put(row.get("moduleId") + ":" + row.get("actionCode"), row);
        }
        Map<String, Map<String, Object>> buttons = new LinkedHashMap<>();
        for (Map<String, Object> binding : rows("""
                SELECT b.tenant_app_id,b.module_id,b.action_code,b.process_design_id,b.approval_enabled,
                       b.update_time AS binding_update_time,d.status AS process_status,
                       d.process_data AS published_process,d.update_time AS design_update_time
                FROM oa_module_action_flow b JOIN sys_module m ON m.module_id=b.module_id
                LEFT JOIN oa_process_design d ON d.id=b.process_design_id AND d.tenant_id=m.tenant_id
                WHERE m.tenant_id=? AND b.tenant_id=? ORDER BY b.id
                """, tenant, tenant)) {
            Map<String, Object> action = actions.get(binding.get("moduleId") + ":" + binding.get("actionCode"));
            if (action == null) continue;
            Map<String, Object> row = button(action, number(binding.get("tenantAppId")), modules);
            row.putAll(binding);
            buttons.put(text(row.get("key")), row);
        }
        for (Map<String, Object> draft : rows("""
                SELECT business_key,payload_json,COALESCE(update_time,create_time) AS draft_update_time
                FROM biz_record WHERE tenant_id=? AND module='lowcode:button-flow-draft' ORDER BY id
                """, tenant)) {
            String[] parts = text(draft.get("businessKey")).split(":", 3);
            if (parts.length != 3 || number(parts[0]) <= 0) continue;
            Map<String, Object> action = actions.get(parts[1] + ":" + parts[2]);
            if (action == null) continue;
            Map<String, Object> seed = button(action, number(parts[0]), modules);
            Map<String, Object> row = buttons.computeIfAbsent(text(seed.get("key")), ignored -> seed);
            Map<String, Object> payload = object(draft.get("payloadJson"));
            row.put("hasDraft", true);
            row.put("draftProcess", payload.getOrDefault("processData", Map.of()));
            row.put("draftApprovalEnabled", enabled(payload.get("approvalEnabled")));
            row.put("draftUpdateTime", draft.get("draftUpdateTime"));
        }
        Set<String> configuredActions = new LinkedHashSet<>();
        buttons.values().forEach(row -> configuredActions.add(row.get("moduleId") + ":" + row.get("actionCode")));
        for (Map.Entry<String, Map<String, Object>> entry : actions.entrySet()) {
            if (enabled(entry.getValue().get("flowDesignEnabled")) && !configuredActions.contains(entry.getKey())) {
                Map<String, Object> row = button(entry.getValue(), 1L, modules);
                buttons.put(text(row.get("key")), row);
            }
        }
        List<Map<String, Object>> result = new ArrayList<>(buttons.values());
        for (Map<String, Object> row : result) finish(row);
        for (Map<String, Object> catalog : rows("""
                SELECT c.id AS workflow_id,c.module_id,c.flow_name,c.revision AS workflow_revision,
                       c.approval_enabled,c.draft_data,c.draft_approval_enabled,c.create_time,
                       c.update_time AS draft_update_time,d.process_data AS published_process,
                       d.status AS process_status,d.update_time AS design_update_time
                FROM oa_workflow_catalog c LEFT JOIN oa_process_design d ON d.id=c.id AND d.tenant_id=c.tenant_id
                WHERE c.tenant_id=? ORDER BY c.create_time,c.id
                """, tenant)) {
            String id = text(catalog.get("workflowId"));
            Map<String, Object> bound = result.stream().filter(row -> id.equals(text(row.get("processDesignId")))).findFirst().orElse(null);
            boolean attached = bound != null;
            Map<String, Object> seed = new LinkedHashMap<>();
            seed.put("moduleId", catalog.get("moduleId"));
            seed.put("moduleName", modules.getOrDefault(number(catalog.get("moduleId")), Map.of()).getOrDefault("moduleName", "所属模块已删除"));
            seed.put("actionCode", "—"); seed.put("actionName", "未关联按钮");
            seed.put("actionStatus", "0"); seed.put("flowDesignEnabled", true);
            seed.put("handlerKey", "catalog");
            Map<String, Object> row = attached ? new LinkedHashMap<>(bound) : button(seed, 1, modules);
            if (attached) result.remove(bound);
            row.putAll(catalog);
            row.put("key", "catalog:" + id);
            row.put("source", "catalog"); row.put("bound", attached);
            row.put("processDesignId", id);
            row.put("hasDraft", catalog.get("draftData") != null);
            row.put("draftProcess", catalog.get("draftData"));
            row.remove("draftData");
            finish(row);
            result.add(row);
        }
        Map<String, String> formNames = new LinkedHashMap<>();
        List<Map<String, Object>> forms = rows("""
                SELECT form_key,parent_key,form_type,flow_name,status,tenant_app_id,process_data,
                       create_time,update_time FROM oa_form_definition WHERE tenant_id=? ORDER BY id
                """, tenant);
        forms.forEach(form -> formNames.put(text(form.get("formKey")), text(form.get("flowName"))));
        for (Map<String, Object> form : forms) {
            if (!"flow".equals(form.get("formType"))) continue;
            Map<String, Object> row = new LinkedHashMap<>();
            row.put("key", "form:" + form.get("formKey"));
            row.put("source", "form");
            row.put("formId", form.get("formKey"));
            row.put("tenantAppId", form.get("tenantAppId"));
            row.put("moduleFilter", "form:" + text(form.get("parentKey")));
            row.put("modulePath", "低代码表单 / " + formNames.getOrDefault(text(form.get("parentKey")), "未分组"));
            row.put("moduleName", form.get("flowName"));
            row.put("actionName", form.get("flowName"));
            row.put("actionCode", "—");
            row.put("flowName", form.get("flowName"));
            row.put("flowDesignEnabled", true);
            row.put("moduleEnabled", !Set.of("disabled", "deleted", "1", "2").contains(text(form.get("status"))));
            row.put("actionStatus", "0");
            row.put("handlerKey", "lowcode.form");
            row.put("processStatus", form.get("status"));
            row.put("processDesignId", form.get("formKey"));
            row.put("approvalEnabled", true);
            boolean draft = "draft".equals(form.get("status"));
            row.put("hasDraft", draft);
            row.put(draft ? "draftProcess" : "publishedProcess", form.get("processData"));
            if (draft) row.put("draftApprovalEnabled", true);
            row.put("createTime", form.get("createTime"));
            row.put("designUpdateTime", form.get("updateTime"));
            finish(row);
            result.add(row);
        }
        // Contract applications are a shortcut to the existing signing action, never a second signing definition.
        var sign = actions.get("341201:sign");
        if (sign != null && tenant == 1) {
            var source = result.stream().filter(r -> number(r.get("moduleId")) == 341201 && "sign".equals(r.get("actionCode"))
                    && number(r.get("tenantAppId")) == 1).findFirst().orElse(null);
            var entry = source == null ? button(sign,1,modules) : new LinkedHashMap<>(source);
            entry.put("entryOnly",true);
            entry.put("key",ApplicationFlows.CONTRACT_ENTRY);
            entry.put("flowName",ApplicationFlows.SIGN.name());
            entry.put("originalName","合同申请");
            entry.put("entryLocation","待办 / 发起申请 → 合同签署申请 → 签署生效");
            if (source == null) finish(entry);
            else source.put("hasApplicationEntry",true);
            result.add(entry);
        }
        var departments = starts.departments(tenant);
        starts.decorate(tenant, result, departments);
        result.sort(com.seal.oa.common.ListOrder.newestFirst("updateTime", "createTime")
                .thenComparing(row -> text(row.get("key"))));
        return result;
    }

    private Map<String, Object> button(Map<String, Object> action, long app, Map<Long, Map<String, Object>> modules) {
        Map<String, Object> row = new LinkedHashMap<>(action);
        BusinessPermissionPolicy.describe(row);
        long moduleId = number(action.get("moduleId"));
        row.put("key", "button:" + app + ":" + moduleId + ":" + action.get("actionCode"));
        row.put("source", "button");
        row.put("tenantAppId", app);
        row.put("moduleFilter", "module:" + moduleId);
        row.put("originalName",action.get("moduleName") + " · " + action.get("actionName"));
        row.put("flowName", text(action.get("workflowName")).isBlank()
                ? WorkflowPresentation.generatedName(moduleId,text(action.get("actionCode")),text(action.get("moduleName")),text(action.get("actionName")))
                : action.get("workflowName"));
        if (moduleId == ApplicationFlows.MODULE) row.put("entryLocation","待办 / 发起申请 → " + row.get("flowName"));
        row.put("hasDraft", false);
        row.put("flowDesignEnabled", enabled(action.get("flowDesignEnabled")));
        boolean active = true;
        List<String> path = new ArrayList<>();
        Set<Long> visited = new LinkedHashSet<>();
        long displayModule=ProjectSpacePermissions.group(moduleId,text(action.get("actionCode")));
        if(!modules.containsKey(displayModule))displayModule=moduleId;
        if(displayModule!=moduleId)row.put("moduleName",modules.get(displayModule).get("moduleName"));
        for (Map<String, Object> current = modules.get(displayModule); current != null && visited.add(number(current.get("moduleId")));
             current = modules.get(number(current.get("parentId")))) {
            path.add(0, text(current.get("moduleName")));
            active &= "0".equals(text(current.get("status")));
        }
        row.put("modulePath", String.join(" / ", path));
        row.put("moduleEnabled", active);
        return row;
    }

    private void finish(Map<String, Object> row) {
        boolean published = "published".equals(row.get("processStatus"));
        row.put("published", published);
        var types = new LinkedHashSet<String>();
        if (object(row.get("publishedProcess")).get("nodes") instanceof List<?> nodes)
            for (var node : nodes) types.add(text(object(node).get("type")));
        String mode = !published || types.isEmpty() ? "未发布" :
                types.contains("handling") && types.contains("approval") ? "审批及办理" :
                types.contains("handling") ? "需要办理" : types.contains("approval") ? "需要审批" :
                types.contains("notify") ? "提醒后通过" : types.contains("start") && types.contains("end") ? "自动通过" : "待配置";
        row.put("mode", mode);
        row.put("approvalEnabled", enabled(row.get("approvalEnabled")));
        String state = "catalog".equals(row.get("source")) && !Boolean.TRUE.equals(row.get("bound")) ? published ? "unbound" : "unpublished"
                : !Boolean.TRUE.equals(row.get("moduleEnabled")) || !"0".equals(row.get("actionStatus")) || !enabled(row.get("flowDesignEnabled")) ? "closed"
                : text(row.get("handlerKey")).isBlank() ? "integration"
                : !published ? Boolean.TRUE.equals(row.get("hasDraft")) || !text(row.get("processDesignId")).isBlank() ? "unpublished" : "unconfigured"
                : !enabled(row.get("approvalEnabled")) ? "disabled" : "active";
        row.put("state", state);
        row.put("stateLabel", switch (state) {
            case "unbound" -> "待关联";
            case "closed" -> "已关闭";
            case "integration" -> "待接入";
            case "unpublished" -> "未发布";
            case "unconfigured" -> "待配置";
            case "disabled" -> "未启用";
            default -> "已生效";
        });
        Object latest = row.get("createTime");
        for (String field : List.of("actionUpdateTime", "bindingUpdateTime", "designUpdateTime", "draftUpdateTime")) {
            Object candidate = row.get(field);
            if (candidate != null && (latest == null || text(candidate).compareTo(text(latest)) > 0)) latest = candidate;
        }
        row.put("updateTime", latest);
    }

    private Map<String, Object> summary(Map<String, Object> row) {
        Map<String, Object> result = new LinkedHashMap<>(row);
        result.remove("publishedProcess");
        result.remove("draftProcess");
        result.remove("visibleDepartments");
        return result;
    }

    private boolean visible(Map<String,Object> row, long deptId) {
        return "all".equals(row.get("scopeType")) ||
                (row.get("visibleDepartments") instanceof List<?> list && list.contains(deptId));
    }

    public Map<String,Object> center(SystemService.UserAccount user) {
        var favorites = new LinkedHashSet<>(jdbc.queryForList(
                "SELECT flow_key FROM oa_workflow_favorite WHERE tenant_id=? AND user_id=?", String.class,user.tenantId(),user.userId()));
        var entries = new ArrayList<Map<String,Object>>();
        var flows = configurations(user);
        boolean canSign = flows.stream().anyMatch(r -> Boolean.TRUE.equals(r.get("hasApplicationEntry"))
                && "active".equals(r.get("state")) && visible(r,number(user.deptId())));
        for (var row : flows) {
            if (Boolean.TRUE.equals(row.get("hasApplicationEntry")) || Boolean.TRUE.equals(row.get("entryOnly")) && !canSign) continue;
            if (!Boolean.TRUE.equals(row.get("showCenter")) || !"active".equals(row.get("state"))
                    || !visible(row,number(user.deptId()))) continue;
            long module = number(row.get("moduleId"));
            String code = text(row.get("actionCode"));
            String kind;
            if ("form".equals(row.get("source"))) kind = "form";
            else if (module == ApplicationFlows.MODULE && ApplicationFlows.CODES.contains(code)
                    && ApplicationFlows.HANDLER.equals(row.get("handlerKey"))) kind = "application";
            else {
                if (!system.hasModuleAction(user.userId(), module, code) || !system.hasModuleAccess(user.userId(),module)) continue;
                kind = module == 341201 && "sign".equals(code) ? "contract" : "module";
                if ("module".equals(kind) && text(row.get("routeName")).isBlank()) continue;
            }
            var entry = new LinkedHashMap<String,Object>();
            for (String field : List.of("key","flowName","category","description","sortOrder","mode","moduleId","actionCode",
                    "actionName","formId","tenantAppId","routeName"))
                if (row.get(field) != null) entry.put(field,row.get(field));
            entry.put("kind",kind);
            entry.put("favorite", favorites.contains(row.get("key")));
            entries.add(entry);
        }
        entries.sort(Comparator.<Map<String,Object>>comparingLong(r -> number(r.get("sortOrder"))).thenComparing(r -> text(r.get("key"))));
        var department = jdbc.queryForList("SELECT dept_name FROM sys_dept WHERE tenant_id=? AND dept_id=? AND del_flag='0'",
                String.class,user.tenantId(),user.deptId());
        return Map.of("rows",entries,"applicant",text(user.nickname()).isBlank() ? user.username() : user.nickname(),
                "department",department.isEmpty() ? "公司直属成员" : department.get(0));
    }

    @org.springframework.transaction.annotation.Transactional
    public void favorite(SystemService.UserAccount user, String key, boolean selected) {
        jdbc.queryForList("SELECT user_id FROM sys_user WHERE user_id=? FOR UPDATE",user.userId());
        if (selected && (!(center(user).get("rows") instanceof List<?> entries)
                || entries.stream().noneMatch(e -> key.equals(object(e).get("key")))))
            throw new ApiException(403,"此申请当前不可用");
        jdbc.update("DELETE FROM oa_workflow_favorite WHERE tenant_id=? AND user_id=? AND flow_key=?",user.tenantId(),user.userId(),key);
        if (selected) jdbc.update("INSERT INTO oa_workflow_favorite(tenant_id,user_id,flow_key) VALUES(?,?,?)",user.tenantId(),user.userId(),key);
    }

    private List<Map<String, Object>> nodes(Map<String, Object> process, Long tenant) {
        if (!(process.get("nodes") instanceof List<?> raw)) return List.of();
        List<Map<String, Object>> result = new ArrayList<>();
        for (Object item : raw) {
            Map<String, Object> node = object(item);
            if (node.isEmpty()) continue;
            Map<String, Object> displayed = new LinkedHashMap<>();
            for (String field : List.of("id", "name", "type", "approver", "approvalMode", "condition", "editableFields", "assigneeSource", "assigneeField", "businessPage", "handlingAction", "recipientFields", "rejectTo", "completionNotice")) displayed.put(field, node.get(field));
            if("notify".equals(node.get("type"))){displayed.put("notice",com.seal.oa.workflow.BusinessReminderService.notificationConfiguration(node));displayed.put("noticeRecipientLabel",reminders.labels(com.seal.oa.workflow.BusinessReminderService.notificationConfiguration(node),tenant));}
            else if(node.get("completionNotice") instanceof Map<?,?>)displayed.put("noticeRecipientLabel",reminders.labels(object(node.get("completionNotice")),tenant));
            displayed.put("approverLabel", approver(text(node.get("approver")), tenant));
            result.add(displayed);
        }
        return result;
    }

    private String approver(String rule, Long tenant) {
        if (rule.isBlank()) return "未设置审批人";
        String key = rule.startsWith("role:") ? rule.substring(5) : rule;
        List<String> roles = jdbc.queryForList("SELECT role_name FROM sys_role WHERE tenant_id=? AND (role_key=? OR role_name=?) AND del_flag='0'", String.class, tenant, key, key);
        if (!roles.isEmpty()) return "角色：" + String.join("、", roles);
        if (rule.startsWith("role:")) return "角色：" + key + "（未找到）";
        List<String> users = jdbc.queryForList("SELECT nick_name FROM sys_user WHERE tenant_id=? AND del_flag='0' AND (user_name=? OR phonenumber=? OR nick_name=?)",
                String.class, tenant, rule, rule, rule);
        if (!users.isEmpty()) return "指定成员：" + String.join("、", users);
        return rule;
    }

    private boolean canDesign(Long userId) {
        return system.hasModuleAction(userId, 340773L, "design")
                || system.hasModuleAction(userId, 340772L, "manage")
                || system.hasModuleAction(userId, 340772L, "workflow")
                || system.hasModuleAction(userId, 340771L, "manage");
    }

    private List<Map<String, Object>> rows(String sql, Object... args) { return JdbcMaps.camelCase(jdbc.queryForList(sql, args)); }
    private boolean matches(Map<String, Object> row, String field, String value) { return value == null || value.isBlank() || value.equals(text(row.get(field))); }
    private boolean enabled(Object value) { return Boolean.TRUE.equals(value) || "1".equals(text(value)) || "true".equalsIgnoreCase(text(value)); }
    private long number(Object value) { try { return Long.parseLong(text(value)); } catch (NumberFormatException ignored) { return 0; } }
    private String text(Object value) { return value == null ? "" : String.valueOf(value); }
    private Map<String, Object> object(Object value) {
        if (value instanceof Map<?, ?> raw) {
            Map<String, Object> result = new LinkedHashMap<>();
            raw.forEach((key, item) -> result.put(String.valueOf(key), item));
            return result;
        }
        try {
            Map<String, Object> result = json.readValue(text(value), new TypeReference<LinkedHashMap<String, Object>>() {});
            return result == null ? Map.of() : result;
        }
        catch (Exception ignored) { return Map.of(); }
    }
}
