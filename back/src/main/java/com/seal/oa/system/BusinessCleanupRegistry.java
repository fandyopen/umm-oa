package com.seal.oa.system;

import java.util.*;

/** Explicit business lists. A report is a source navigator, never a separate deletable result. */
final class BusinessCleanupRegistry {
    record Page(String key,String group,String title,String table,String component,List<DataPageRegistry.Filter> filters,boolean summary){}
    static final Map<String,Page> PAGES=new LinkedHashMap<>();
    static final Set<String> GROUPS=Set.of("客户与合同管理","项目管理","人事管理","招聘管理","财务与回款管理");
    static {
        Set<String> summaries=Set.of("delivery-people","finance-ledger","finance-reconcile","personal-dashboard-crm","personal-dashboard-delivery","personal-dashboard-recruitment","customer-my-projects","recruit-my-projects","delivery-my-projects");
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
        add("finance-manual-receivables","财务与回款管理","应收台账 / 手工应收","oa_finance_receivable","eos/crm/finance/ledger");
        add("contract-versions","客户与合同管理","合同版本","oa_crm_contract_version","eos/crm/contract/versions");
        summary("contract-approvals","客户与合同管理","合同审批","oa_crm_contract","eos/crm/contract/approvals");
        summary("contract-terms","客户与合同管理","收费条款（生效版本内）","oa_crm_contract","eos/crm/contract/fees");
        summary("contract-reminders","客户与合同管理","合同提醒","oa_crm_contract","eos/crm/contract/reminders");
        summary("customer-analysis","客户与合同管理","客户分析","oa_merchant","eos/crm/analysis/index");
        summary("customer-risk","客户与合同管理","风险提醒","oa_crm_contract","eos/crm/risk/index");
        summary("customer-department","客户与合同管理","部门看板","oa_merchant","eos/crm/salesPerformance/index");
        summary("hr-members","人事管理","成员管理（员工档案来源）","oa_hr_employee","enterprise/hr/index");
        summary("hr-self","人事管理","我的考勤与工资","oa_hr_payroll_item","enterprise/hr/self");
        summary("recruit-my-projects","招聘管理","我的看板 / 我的项目","oa_delivery_project","eos/recruitment/myDashboard/index");
        summary("recruit-department","招聘管理","部门看板","oa_delivery_project","eos/recruitment/monitor/index");
        summary("project-department","项目管理","项目总览 / 人员统计","oa_delivery_project","eos/delivery/projects/index");
        PAGES.put("recruit-offers",new Page("recruit-offers","招聘管理","Offer / 待入职（所属招聘流程）","oa_recruit_application","eos/recruitment/pipeline/index",List.of(new DataPageRegistry.Filter("stage","in",List.of("offer","entry"))),false));
    }
    private static void add(String key,String group,String title,String table,String component){PAGES.put(key,new Page(key,group,title,table,component,List.of(),false));}
    private static void summary(String key,String group,String title,String table,String component){PAGES.put(key,new Page(key,group,title,table,component,List.of(),true));}
    static Page page(String key){var p=PAGES.get(key);if(p==null)throw new com.seal.oa.common.ApiException(400,"请选择已登记的业务列表");return p;}
}
