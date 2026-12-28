package com.seal.oa.system;

import java.util.Set;

/** Authorization grouping only; stable action IDs continue to identify published workflows. */
public final class ProjectSpacePermissions {
    public static final long MODULE = 341808L;
    public static final long ACTION_MODULE = 341802L;
    public static final Set<String> ACTIONS = Set.of(
            "view_space", "view_handover", "view_workforce", "view_payroll", "view_jobs", "view_pipeline",
            "view_monthly", "view_files", "view_members", "view_events", "space_events", "workforce_export",
            "launch_submit", "workforce", "payroll_source", "monthly_manage", "month_complete",
            "space_members", "space_files", "recruit_staff", "accept", "jobs", "unlink_job",
            "assign_job", "service_followup", "service_void", "handover_save", "handover_submit", "handover_confirm");

    private ProjectSpacePermissions() {}

    public static final java.util.Map<String, String> VIEWS = java.util.Map.of(
            "view_space", "进入与查看项目空间", "view_handover", "查看项目交接资料",
            "view_workforce", "查看项目员工名单", "view_payroll", "查看项目工资资料",
            "view_jobs", "查看项目岗位", "view_pipeline", "查看项目招聘进度",
            "view_monthly", "查看月度履约", "view_files", "查看项目文件", "view_members", "查看项目成员",
            "view_events", "查看项目事件节点");

    public static boolean contains(long module, String action) {
        return module == ACTION_MODULE && ACTIONS.contains(action);
    }

    public static long group(long module, String action) {
        return contains(module, action) ? MODULE : module;
    }
}
