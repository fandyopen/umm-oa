package com.seal.oa.delivery;

import com.seal.oa.oa.ContractServiceType;
import java.time.LocalDate;
import java.time.YearMonth;
import java.util.Map;

import static com.seal.oa.recruitment.RecruitmentService.*;

/** Common display rules for authorized project rows. No role or financial data is copied between views. */
public final class ProjectListFacts {
    private ProjectListFacts() {}

    public static final String HIRED = """
        a.actual_entry_date IS NOT NULL AND (a.stage IN ('entered','guarantee','completed')
            OR (a.stage='exited' AND a.guarantee_status='completed'))
        """;
    public static final String READY_JOB = """
        j.demand_status='approved' AND j.status='recruiting'
            AND NOT EXISTS(SELECT 1 FROM oa_recruit_approval a WHERE a.entity_type='job'
                AND (a.entity_id=j.id OR a.related_id=j.id) AND a.status='pending')
        """;

    public static void applyService(Map<String,Object> project,Map<String,Object> snapshot,Map<String,Object> config) {
        boolean recruiting=ContractServiceType.requiresRecruitment(config);
        boolean inherited=num(project.get("serviceSettingsVersion"))==0 && recruiting;
        String type=text(project.get(inherited?"contractServiceType":"serviceType"));
        project.put("serviceType",type.isBlank()?text(project.get("contractServiceType")):type);
        project.put("recruitmentRequired",recruiting);
        project.put("billingMode",snapshot.getOrDefault("billingMode",project.get("billingMode")));
        project.put("projectStartDate",text(snapshot.get("startDate")).isBlank()?project.get("contractStartDate"):snapshot.get("startDate"));
        project.put("projectEndDate",text(snapshot.get("endDate")).isBlank()?project.get("contractEndDate"):snapshot.get("endDate"));
    }

    public static boolean overdue(Map<String,Object> project) {
        return "active".equals(ProjectStatus.lifecycle(project)) && !"guarantee".equals(project.get("status"))
                && project.get("targetDate")!=null && today().isAfter(LocalDate.parse(text(project.get("targetDate"))));
    }

    public static String currentMonth() { return YearMonth.from(today()).toString(); }

    public static Map<String,Object> monthlyProgress(String month,Object value) {
        String status=text(value).isBlank()?"missing":text(value);
        String label=switch(status) {
            case "completed" -> "本月已完成";
            case "approving" -> "本月确认中";
            case "missing" -> "本月待登记";
            default -> "本月待办理";
        };
        return Map.of("month",month,"status",status,"label",label);
    }
}
