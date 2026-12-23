package com.seal.oa.system;

import java.util.*;

/** Public business identities, never client-supplied table names or SQL. */
public final class BusinessRecordRegistry {
    public record Kind(String key,String label,String table,String state,String creator,boolean username,List<Long> modules,String discriminator,String value){}
    public static final Map<String,Kind> KINDS;
    public static final Set<String> TABLES;
    static {
        var kinds=new LinkedHashMap<String,Kind>();
        add(kinds,"contract","合同","oa_crm_contract","status","create_by",true,341201);
        add(kinds,"job","职位","oa_recruit_job","status","create_by",false,341301);
        add(kinds,"talent","候选人档案","oa_recruit_talent","status","create_by",false,341302);
        add(kinds,"application","招聘流程","oa_recruit_application","stage","",false,341303);
        add(kinds,"interview","面试安排","oa_recruit_interview","status","",false,341303);
        add(kinds,"salary","薪资标准","oa_hr_salary","status","operator_id",false,341002);
        add(kinds,"hr-change","人事异动","oa_hr_event","status","operator_id",false,341003);
        add(kinds,"attendance","考勤批次","oa_hr_attendance_batch","status","create_by",false,341004);
        var payroll=new Kind("payroll","工资批次","oa_hr_payroll","status","create_by",false,List.of(341005L,341409L),"","");kinds.put(payroll.key(),payroll);
        add(kinds,"commission","提成核算批次","oa_commission_batch","status","create_by",false,341410);
        for(String type:List.of("invoice","receipt","refund","cost","writeoff","reversal")){
            String key="finance-"+type;kinds.put(key,new Kind(key,"财务单据","oa_finance_record","status","create_by",true,List.of(341400L),"record_type",type));
        }
        add(kinds,"statement","客户账单","oa_crm_contract_monthly_settlement","status","create_by",true,341400);
        add(kinds,"receivable","手工应收","oa_finance_receivable","status","create_by",true,341400);
        add(kinds,"collection","催收记录","oa_finance_collection","status","create_by",true,341400);
        add(kinds,"project-payroll","项目月度工资资料","oa_project_payroll_source","status","create_by",false,341802);
        add(kinds,"service-form","历史服务表单","oa_project_service_form","status","create_by",false,341802);
        add(kinds,"project","项目","oa_delivery_project","status","create_by",false,341802);
        add(kinds,"project-handover","交接单","oa_project_handover","status","create_by",false,341807);
        KINDS=Collections.unmodifiableMap(kinds);TABLES=Set.copyOf(kinds.values().stream().map(Kind::table).toList());
    }
    private static void add(Map<String,Kind> kinds,String key,String label,String table,String state,String creator,boolean username,long module){kinds.put(key,new Kind(key,label,table,state,creator,username,List.of(module),"",""));}
    public static Kind kind(String key){var kind=KINDS.get(key);if(kind==null)throw new com.seal.oa.common.ApiException(400,"不支持该业务列表的删除操作");return kind;}
    private BusinessRecordRegistry(){}
}
