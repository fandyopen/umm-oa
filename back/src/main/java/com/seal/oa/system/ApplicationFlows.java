package com.seal.oa.system;

import java.util.List;
import java.util.Set;
import java.util.stream.Collectors;
import org.springframework.jdbc.core.JdbcTemplate;

/** Stable action codes keep the application templates editable without matching their names. */
public final class ApplicationFlows {
    public static final long MODULE = 341901L;
    public static final String HANDLER = "application.submit";
    public record Template(String code, String name, String category, String description, int sort) {}
    public static final List<Template> TEMPLATES = List.of(
            new Template("seal", "用章用印申请", "行政办公", "申请使用公章、盖章或其他印章", 10),
            new Template("purchase", "采购申请", "行政办公", "申请采购办公、活动用品等物资", 20),
            new Template("offer_salary", "Offer 薪酬申请", "招聘管理", "确认拟录用人员的薪酬方案", 30),
            new Template("offer_issue", "Offer 发放申请", "招聘管理", "申请发放录用通知，可关联已通过的薪酬申请", 40),
            new Template("regular", "转正申请", "人事管理", "试用期员工申请转正，获批后由人事办理异动", 50),
            new Template("training", "培训申请", "人事管理", "申请参加内部或外部培训", 60),
            new Template("expense", "费用报销", "财务管理", "申请报销差旅、团建等费用", 70),
            new Template("advance", "备用金申请", "财务管理", "申请预支备用金或借款", 80));
    public static final Template SIGN = new Template("sign", "合同签署申请", "合同管理", "选择已审批通过的合同，登记实际签署日期并申请生效", 90);
    public static final String CONTRACT_ENTRY = "entry:contract";
    public static final Set<String> CODES = TEMPLATES.stream().map(Template::code).collect(Collectors.toUnmodifiableSet());
    private ApplicationFlows() {}

    public static Template template(long module, String code) {
        if (module != MODULE) return null;
        return TEMPLATES.stream().filter(t -> t.code().equals(code)).findFirst().orElse(null);
    }

    public static void initialize(JdbcTemplate jdbc) {
        if (jdbc.queryForObject("SELECT COUNT(*) FROM sys_permission_migration WHERE migration_key='application_center_v1'", Long.class) != 0) return;
        jdbc.execute("""
                CREATE TABLE IF NOT EXISTS oa_workflow_setting (
                    tenant_id BIGINT NOT NULL, flow_key VARCHAR(200) NOT NULL,
                    category VARCHAR(50) NOT NULL, description VARCHAR(500) NOT NULL,
                    sort_order INT NOT NULL, start_enabled INT NOT NULL, show_center INT NOT NULL,
                    scope_type VARCHAR(20) NOT NULL, dept_ids TEXT NOT NULL, include_children INT NOT NULL,
                    entry_name VARCHAR(120), ever_started INT NOT NULL DEFAULT 0,
                    revision BIGINT NOT NULL, update_time DATETIME NOT NULL,
                    PRIMARY KEY(tenant_id,flow_key))
                """);
        jdbc.execute("""
                CREATE TABLE IF NOT EXISTS oa_workflow_favorite (
                    tenant_id BIGINT NOT NULL, user_id BIGINT NOT NULL, flow_key VARCHAR(200) NOT NULL,
                    PRIMARY KEY(tenant_id,user_id,flow_key))
                """);
        jdbc.update("""
                INSERT INTO sys_module(module_id,tenant_id,parent_id,module_name,route_name,path,component,
                    icon,module_sort,hidden,perms,has_flow,flow_conditions,no_cache,is_app,is_frame,query,redirect,status)
                VALUES(341901,1,340340,'发起申请','ApplicationCenter','apply','eos/todoItem/apply/index',
                    'iconfont-tijiao',0,0,'',1,'',1,'','','','','0')
                """);
        for (Template template : TEMPLATES) {
            jdbc.update("""
                    INSERT INTO sys_module_action(module_id,action_code,action_name,workflow_name,handler_key,
                        permission_code,config_json,builtin,status,flow_design_enabled,action_sort)
                    VALUES(341901,?,?,?,?,?,'{}',1,'0',1,?)
                    """, template.code(), template.name(), template.name(), HANDLER, "module:341901:" + template.code(), template.sort());
            publish(jdbc, MODULE, template);
            pending(jdbc,"button:1:" + MODULE + ":" + template.code(),template);
        }
        pending(jdbc,CONTRACT_ENTRY,SIGN);
        jdbc.update("INSERT INTO sys_permission_migration(migration_key) VALUES('application_center_v1')");
    }

    private static void pending(JdbcTemplate jdbc, String key, Template template) {
        jdbc.update("""
                INSERT INTO oa_workflow_setting(tenant_id,flow_key,category,description,sort_order,start_enabled,
                    show_center,scope_type,dept_ids,include_children,revision,update_time,entry_name)
                VALUES(1,?,?,?,?,0,1,'all','[]',1,1,CURRENT_TIMESTAMP,?)
                """,key,template.category(),template.description(),template.sort(),template.name());
    }

    /** Only called when an administrator explicitly opens the application entry. */
    static void enableSignIfMissing(JdbcTemplate jdbc) {
        if (jdbc.queryForObject("SELECT COUNT(*) FROM oa_module_action_flow WHERE module_id=341201 AND action_code='sign'", Long.class) != 0) return;
        if (jdbc.queryForObject("SELECT COUNT(*) FROM biz_record WHERE module='lowcode:button-flow-draft' AND business_key='1:341201:sign'", Long.class) != 0)
            throw new com.seal.oa.common.ApiException(409,"签署生效已有流程草稿，请先核对并发布");
        jdbc.update("UPDATE sys_module_action SET flow_design_enabled=1 WHERE module_id=341201 AND action_code='sign' AND status='0'");
        publish(jdbc,341201,SIGN);
    }

    private static void publish(JdbcTemplate jdbc, long module, Template template) {
        String id = "application-" + module + "-" + template.code();
        String process = """
                {"nodes":[{"id":"start","type":"start","name":"发起人"},{"id":"end","type":"end","name":"流程结束"}],
                 "edges":[{"source":"start","target":"end"}]}
                """;
        jdbc.update("""
                INSERT INTO oa_process_design(id,tenant_id,tenant_app_id,menu_id,menu_name,process_data,status,create_by)
                VALUES(?,1,1,?,?,?,'published','system')
                """, id, module, template.name(), process);
        jdbc.update("""
                INSERT INTO oa_module_action_flow(tenant_id,tenant_app_id,module_id,action_code,process_design_id,approval_enabled,create_by)
                VALUES(1,1,?,?,?,?,'system')
                """, module, template.code(), id, module == MODULE ? 0 : 1);
    }
}
