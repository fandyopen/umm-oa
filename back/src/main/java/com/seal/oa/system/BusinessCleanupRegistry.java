package com.seal.oa.system;

import java.util.*;

/** Explicit business lists. A report is a source navigator, never a separate deletable result. */
final class BusinessCleanupRegistry {
    record Page(String key,String group,String title,String table,String component,List<DataPageRegistry.Filter> filters,boolean summary){}
    static final Map<String,Page> PAGES=new LinkedHashMap<>();
    static final Set<String> GROUPS=Set.of("客户与合同管理","项目管理","人事管理","招聘管理","财务与回款管理");
    static {
        Set<String> summaries=Set.of("delivery-people","finance-ledger","finance-reconcile","personal-dashboard-crm","personal-dashboard-delivery","personal-dashboard-recruitment");
        for(var p:DataPageRegistry.PAGES.values()){
            String[] title=p.title().split(" / ");String group=title[0];
            if(!GROUPS.contains(group)||Set.of("payroll-rules","members").contains(p.key()))continue;
            PAGES.put(p.key(),new Page(p.key(),group,p.title().substring(group.length()+3),p.table(),p.component(),p.filters(),summaries.contains(p.key())));
        }
        add("customer-followups","客户与合同管理","客户跟进","oa_customer_followup","eos/crm/followup/index");
        add("project-handovers","项目管理","项目交接 / 项目变更","oa_project_handover","eos/delivery/projects/index");
        add("project-payroll-sources","项目管理","项目月度工资资料","oa_project_payroll_source","eos/delivery/projects/index");
        add("project-recruit-entries","项目管理","项目实际入职台账","oa_project_recruit_entry","eos/delivery/projects/index");
        add("project-files","项目管理","项目文件","oa_project_space_file","eos/delivery/projects/index");
        add("attendance-batches","人事管理","考勤批次","oa_hr_attendance_batch","enterprise/hr/attendance");
        add("payroll-batches","人事管理","工资批次","oa_hr_payroll","enterprise/hr/payroll");
        add("payroll-payments","财务与回款管理","工资发放记录","oa_hr_payment","eos/crm/finance/payroll");
        add("recruit-interviews","招聘管理","面试安排 / 面试结果","oa_recruit_interview","eos/recruitment/pipeline/index");
        add("recruit-followups","招聘管理","招聘跟进 / 异常事项","oa_recruit_exception","eos/recruitment/pipeline/index");
        add("recruit-tasks","招聘管理","人才跟进任务","oa_recruit_task","eos/recruitment/talents/index");
        add("recruit-resumes","招聘管理","候选人简历版本","oa_recruit_resume","eos/recruitment/talents/index");
        add("recruit-guarantees","招聘管理","保证期处理记录","oa_recruit_guarantee_handling","eos/recruitment/pipeline/index");
        add("commission-lines","财务与回款管理","个人提成明细","oa_commission_line","eos/crm/finance/commission");
        add("commission-attributions","财务与回款管理","提成业绩归属 / 验收","oa_commission_attribution","eos/crm/finance/commission");
        add("commission-allocations","财务与回款管理","提成回款分配","oa_commission_allocation","eos/crm/finance/commission");
    }
    private static void add(String key,String group,String title,String table,String component){PAGES.put(key,new Page(key,group,title,table,component,List.of(),false));}
    static Page page(String key){var p=PAGES.get(key);if(p==null)throw new com.seal.oa.common.ApiException(400,"请选择已登记的业务列表");return p;}
}
