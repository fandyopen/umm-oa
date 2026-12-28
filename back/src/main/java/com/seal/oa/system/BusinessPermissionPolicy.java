package com.seal.oa.system;

import java.util.Map;
import java.util.Set;

/** Presentation categories also define which grants may be included in a read-only preset. */
public final class BusinessPermissionPolicy {
    private BusinessPermissionPolicy() {}

    private static final Set<String> SENSITIVE = Set.of("view_business", "view_profit", "view_commission",
            "salary_view", "view_payroll", "contact", "preview");
    private static final Set<String> READ = Set.of("access", "view_projects", "view_department", "reconcile",
            "view_space", "view_handover", "view_workforce", "view_jobs", "view_pipeline", "view_monthly",
            "view_files", "view_members", "view_events");

    public static String category(long module, String action) {
        if (Set.of("export", "salary_export", "download", "workforce_export").contains(action)) return "export";
        if (SENSITIVE.contains(action)) return "sensitive";
        if (READ.contains(action)) return "view";
        if (ModuleActionService.isApprovalPermissionOnly(module, action)) return "approval";
        return "operation";
    }

    public static String label(String category) {
        return switch (category) {
            case "view" -> "普通查看";
            case "sensitive" -> "敏感数据查看";
            case "export" -> "导出与下载";
            case "approval" -> "审批与办理";
            default -> "业务操作";
        };
    }

    public static void describe(Map<String, Object> row) {
        long module = Long.parseLong(String.valueOf(row.get("moduleId")));
        String action = String.valueOf(row.get("actionCode"));
        String category = category(module, action);
        row.put("permissionCategory", category);
        row.put("permissionCategoryLabel", label(category));
        row.put("readOnlySelectable", "view".equals(category));
        if (Set.of(340782L,341001L).contains(module) && "edit".equals(action))
            row.put("entryNote", "编辑姓名、手机号、邮箱、性别、备注和部门身份。账号登录开关单独授权。");
        if (module == 340782 && "assign_roles".equals(action))
            row.put("entryNote", "可在成员列表和角色页分配或移除下方指定的角色，支持单条及批量操作。");
        if (module == 341002 && Set.of("salary_view", "salary_export").contains(action))
            row.put("entryNote", "开户人、开户银行、银行卡号、社保（五险）、公积金、合同开始/结束日期、工资标准、月固定补贴、薪资说明。查看与导出分别勾选，未授权显示***，普通编辑或管理权限不包含此授权。");
        if (module == 341802) {
            String location = switch (action) {
                case "recruit_staff" -> "项目空间 → 人员台账 → 录入 / 导入项目员工 → 确定；招聘项目的办理外包入职、派驻已有外包员工 → 确定";
                case "workforce" -> "项目空间 → 人员台账 → 维护项目员工、结束项目关联／结束派驻";
                case "payroll_source" -> "项目空间 → 月度履约确认完成后自动移交工资资料；人员台账 → 月度工资资料 → 补正后提交人事核对";
                case "monthly_manage" -> "项目空间 → 月度履约 → 月度履约办理 → 保存办理情况";
                case "month_complete" -> "项目空间 → 月度履约 → 确认本月完成";
                case "space_files" -> "项目空间 → 文件 → 上传项目文件";
                case "space_events" -> "项目空间 → 事件节点 → 新增、编辑、调整层级或删除节点";
                case "space_members" -> "项目空间 → 成员 → 补充其他协作成员 → 保存补充成员";
                case "launch_submit" -> "项目空间 → 提交项目办理 → 核对项目资料并提交办理";
                default -> "";
            };
            row.put("entryLocation", location);
            if ("workforce".equals(action)) row.put("entryNote", "人员维护权限；新增员工的提醒优先使用“确认项目增员 recruit_staff”的流程配置，不是一个名为 workforce 的页面按钮。");
        }
    }
}
