package com.seal.oa.system;

import java.util.List;
import java.util.Map;
import java.util.Objects;

/** Business labels for generated names only. The module/action pair remains the workflow identity. */
final class WorkflowPresentation {
    private WorkflowPresentation() {}

    static final List<String> CATEGORIES = List.of("行政办公","人事管理","招聘管理","薪酬管理","客户管理","合同管理","项目管理","财务管理","自定义表单");

    static String category(Map<String,Object> row) {
        if ("form".equals(row.get("source"))) return "自定义表单";
        int module = ((Number) row.get("moduleId")).intValue();
        String action = Objects.toString(row.get("actionCode"),"");
        if (module == 341002 && "salary_submit".equals(action)) return "薪酬管理";
        return switch (module) {
            case 340782,341001,341002,341003,341004 -> "人事管理";
            case 341005,341006,341409,341410 -> "薪酬管理";
            case 340352,340590 -> "客户管理";
            case 341201,341202,341203,341204,341205,341206 -> "合同管理";
            case 341301,341302,341303,341304,341305,341306,341307 -> "招聘管理";
            case 341801,341802,341803,341804,341805,341806,341807,341808 -> "项目管理";
            case 341400,341401,341402,341403,341404,341405,341406,341407,341408 -> "财务管理";
            default -> {
                String path = Objects.toString(row.get("modulePath"),"");
                yield path.isBlank() ? "其他业务" : path.split(" / ",2)[0];
            }
        };
    }

    static String generatedName(long module, String action, String moduleName, String button) {
        String purpose = switch (module + ":" + action) {
            case "340352:track" -> "客户跟进登记";
            case "340590:add" -> "新建销售商机";
            case "340590:edit" -> "修改销售商机";
            case "341201:submit" -> "合同内容审批";
            case "341201:sign" -> "合同签署生效";
            case "341201:void" -> "合同作废申请";
            case "341201:terminate" -> "合同终止申请";
            case "341807:submit", "341802:handover_submit" -> "项目交接单审批";
            case "341807:assign" -> "项目交接分配与办理";
            case "341802:add" -> "项目立项申请";
            case "341802:edit" -> "项目资料变更";
            case "341802:launch_submit" -> "项目启动办理";
            case "341802:assign_manager" -> "项目负责人分配";
            case "341802:assign" -> "项目分配与移交";
            case "341802:accept", "341305:accept" -> "项目接单确认";
            case "341802:jobs", "341305:jobs" -> "项目关联招聘职位";
            case "341802:unlink_job", "341305:unlink_job" -> "解除项目职位关联";
            case "341802:assign_job", "341305:assign_job" -> "招聘职位负责人分配";
            case "341802:service_followup", "341802:followup" -> "项目跟进登记";
            case "341802:status" -> "项目暂停、恢复与结案";
            case "341802:recruit_staff" -> "项目增员与入职派驻";
            case "341802:workforce" -> "项目员工信息与派驻变更";
            case "341802:payroll_source" -> "项目月度工资资料移交";
            case "341802:monthly_manage" -> "项目月度履约办理";
            case "341802:month_complete" -> "项目月度履约完成确认";
            case "341802:space_files" -> "项目文件上传";
            case "341802:space_members" -> "项目协作成员调整";
            case "341001:invite" -> "员工邀请与批量导入";
            case "340782:invite" -> "组织架构成员邀请与导入";
            case "341001:transfer", "340782:transfer" -> "员工部门调整";
            case "341001:dismiss", "340782:dismiss" -> "员工离职办理";
            case "341002:salary_submit" -> "员工定薪与调薪审批";
            case "341003:submit" -> "员工人事异动审批";
            case "341005:submit" -> "月度工资审批";
            case "341410:submit" -> "提成核算审批";
            case "341301:demand" -> "招聘需求确认";
            case "341301:change" -> "招聘职位变更";
            case "341302:merge" -> "重复人才档案合并";
            case "341302:handover" -> "人才档案转交";
            case "341303:waiver" -> "客户提前验收与保证期豁免";
            case "341400:statement_confirm" -> "客户账单确认";
            case "341400:invoice_submit" -> "客户开票申请";
            case "341400:receipt_confirm" -> "客户回款确认";
            case "341400:refund_submit" -> "客户退款申请";
            case "341400:adjust_confirm" -> "账款核销与冲销";
            case "341400:cost_confirm" -> "项目成本确认";
            default -> "";
        };
        if (!purpose.isEmpty()) return purpose;
        return switch (button) {
            case "新增", "新建", "编辑", "修改", "删除" -> button + moduleName;
            case "提交", "提交审批", "审批", "确认", "办理" -> moduleName + button;
            default -> button.isBlank() ? moduleName : button;
        };
    }
}
