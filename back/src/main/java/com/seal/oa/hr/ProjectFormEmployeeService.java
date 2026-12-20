package com.seal.oa.hr;

import static com.seal.oa.hr.HrData.*;
import com.seal.oa.auth.AuthContext;
import com.seal.oa.common.ApiException;
import com.seal.oa.system.HrMemberService;
import com.seal.oa.system.ProjectEmployeeRoleService;
import com.seal.oa.oa.EmployeeCostCalculator;
import org.springframework.stereotype.Service;
import java.time.LocalDate;
import java.time.YearMonth;
import java.util.*;

/** Phone-based onboarding shared by draft checks, approval and historic-form completion. */
@Service
public class ProjectFormEmployeeService {
    public static final List<String> PROFILE_FIELDS=List.of("positionName","startDate","contractStart","contractEnd","accountName","bankName","bankAccount");
    private final HrData d;
    private final HrMemberService members;
    private final ProjectEmployeeRoleService roles;
    public ProjectFormEmployeeService(HrData d,HrMemberService members,ProjectEmployeeRoleService roles) {this.d=d;this.members=members;this.roles=roles;}
    private long tenant() {return d.system.requireCurrentUser().tenantId();}
    public Map<String,Object> defaultDepartment() {
        var config=d.rows("SELECT config_value FROM sys_config WHERE config_key=?","project.workforce.defaultDeptId."+tenant());
        if(config.isEmpty()) return Map.of();
        long id;try{id=Long.parseLong(text(config.get(0).get("configValue")));}catch(Exception e){return Map.of();}
        var rows=d.rows("SELECT dept_id AS id,dept_name AS name FROM sys_dept WHERE dept_id=? AND tenant_id=? AND dept_type='outsourced' AND status='0' AND del_flag='0'",id,tenant());
        return rows.isEmpty()?Map.of():rows.get(0);
    }
    public List<Map<String,Object>> wages(Map<String,Object> details) {
        if(!EmployeeCostCalculator.detailed(details)&&!Boolean.TRUE.equals(d.object(details.get("serviceConfig")).get("payrollService"))) return List.of();
        Object value=details.get("payrollRows");
        if(EmployeeCostCalculator.detailed(details)&&(!(value instanceof List<?> list)||list.isEmpty()))return List.of();
        if(!(value instanceof List<?> list) || list.isEmpty()) value=details.get("lines");
        if(!(value instanceof List<?> list) || list.isEmpty()) return List.of();
        return d.records(value).stream().filter(r->{
            var amount=optionalMoney(r.get("payrollAmount"));
            if(amount.signum()<0) throw new ApiException(400,"员工实发工资不能为负数");
            return amount.signum()>0 || EmployeeCostCalculator.detailed(details);
        }).toList();
    }
    public List<Map<String,Object>> formRows(Map<String,Object> form) {
        var supplemental=new HashMap<String,Map<String,Object>>();
        for(var row:d.rows("SELECT phone,profile_json FROM oa_project_form_employee WHERE form_id=?",form.get("id"))) supplemental.put(text(row.get("phone")),d.object(row.get("profileJson")));
        return wages(d.object(form.get("detailsJson"))).stream().map(row->{
            var copy=new LinkedHashMap<String,Object>(row);
            var extra=supplemental.get(text(row.get("phone")));
            if(extra!=null) for(String field:PROFILE_FIELDS) if(text(copy.get(field)).isEmpty()) copy.put(field,extra.getOrDefault(field,""));
            return (Map<String,Object>)copy;
        }).toList();
    }
    public Map<String,Object> preview(long project,String month,List<Map<String,Object>> rows,Map<String,Object> config) {
        if(rows.size()>500) throw new ApiException(400,"每次最多填写500名员工");
        period(month);var result=new ArrayList<Map<String,Object>>();var seen=new HashSet<String>();
        for(var row:rows) {
            try {
                String phone=required(row.get("phone"),"手机号",32);
                if(!seen.add(phone)) throw new ApiException(400,"员工工资明细手机号重复，请合并为一行："+phone);
                result.add(match(project,month,row,false,Boolean.TRUE.equals(config.get("payrollService"))));
            } catch(ApiException e) {
                var conflict=new LinkedHashMap<String,Object>(Map.of("phone",text(row.get("phone")),"status","conflict","message",e.getMessage(),"missing",List.of(),"profile",Map.of(),"ready",false));
                var existing=d.rows("SELECT u.user_id FROM sys_user u JOIN sys_dept dept ON dept.dept_id=u.dept_id WHERE u.phonenumber=? AND u.tenant_id=? AND dept.dept_type='outsourced' AND u.del_flag='0'",text(row.get("phone")),tenant());
                if(existing.size()==1&&d.externalEmployeeAccess(optionalId(existing.get(0).get("userId")))&&d.allowed(EMPLOYEES,"access"))conflict.put("employeePath","/hr/employees?userId="+existing.get(0).get("userId"));
                result.add(conflict);
            }
        }
        return Map.of("rows",result,"ready",result.stream().allMatch(r->Boolean.TRUE.equals(r.get("ready"))),"defaultDepartment",defaultDepartment());
    }
    public void validate(long project,String month,List<Map<String,Object>> rows,Map<String,Object> config) {
        var check=preview(project,month,rows,config);
        for(var row:(List<Map<String,Object>>)check.get("rows")) if(!Boolean.TRUE.equals(row.get("ready"))) throw new ApiException(409,text(row.get("phone"))+"："+row.get("message"));
    }
    private Map<String,Object> match(long project,String month,Map<String,Object> input,boolean lock,boolean payroll) {
        String phone=required(input.get("phone"),"手机号",32),name=required(input.get("name"),"员工真实姓名",100);
        if(!phone.matches("1\\d{10}")) throw new ApiException(400,"手机号须为11位");
        var first=YearMonth.parse(month).atDay(1);var last=YearMonth.parse(month).atEndOfMonth();
        var found=d.rows("SELECT u.*,dept.dept_type,dept.tenant_id AS dept_tenant,e.entry_date,e.employment_status,e.account_name,e.bank_name,e.bank_account,e.contract_start,e.contract_end FROM sys_user u LEFT JOIN sys_dept dept ON dept.dept_id=u.dept_id LEFT JOIN oa_hr_employee e ON e.user_id=u.user_id WHERE (u.phonenumber=? OR u.user_name=?)"+(lock?" FOR UPDATE":""),phone,phone);
        if(found.size()>1) throw new ApiException(409,"手机号匹配多个账号，请联系管理员核实");
        Map<String,Object> user=found.isEmpty()?Map.of():found.get(0);long uid=optionalId(user.get("userId"));
        if(uid>0) {
            if(optionalId(user.get("tenantId"))!=tenant()||optionalId(user.get("deptTenant"))!=tenant()||!"outsourced".equals(user.get("deptType"))||!"0".equals(user.get("delFlag"))||!"0".equals(user.get("status"))||!"active".equals(user.get("employmentStatus"))||uid==1||d.system.isSuperAdminIdentity(uid)) throw new ApiException(409,"手机号属于内部员工、离职、停用或其他身份，不能自动转换");
            if(!name.equals(text(user.get("nickName")))) throw new ApiException(409,d.externalEmployeeAccess(uid)?"本次姓名为“"+name+"”，员工档案登记为“"+text(user.get("nickName"))+"”；请先在组织架构更正成员姓名，再重新提交":"姓名与手机号对应的员工不一致，请核实员工档案");
            if(!phone.equals(text(user.get("phonenumber")))) throw new ApiException(409,"手机号与账号当前登记不一致，请联系管理员核实");
            for(String field:List.of("accountName","bankName","bankAccount","contractStart","contractEnd")) {
                if(!payroll&&Set.of("accountName","bankName","bankAccount").contains(field))continue;
                if(!text(input.get(field)).isEmpty()&&!text(user.get(field)).isEmpty()&&!text(input.get(field)).equals(text(user.get(field)))) {
                    String detail=field.startsWith("contract")&&d.externalEmployeeAccess(uid)?"（本次“"+text(input.get(field))+"”，档案“"+text(user.get(field))+"”）":"";
                    throw new ApiException(409,"填写的"+label(field)+"与员工档案不一致"+detail+"，请在人事档案核实后修改");
                }
            }
        }
        var profile=new LinkedHashMap<String,Object>();
        for(String field:PROFILE_FIELDS) profile.put(field,!payroll&&Set.of("accountName","bankName","bankAccount").contains(field)?"":limited(input.get(field),field.equals("positionName")||field.equals("bankName")?200:100));
        var assignments=uid==0?List.<Map<String,Object>>of():d.rows("SELECT * FROM oa_project_employee WHERE project_id=? AND user_id=? AND start_date<=? AND (end_date IS NULL OR end_date>=?) ORDER BY start_date DESC,id DESC",project,uid,last,first);
        var assignment=assignments.isEmpty()?Map.<String,Object>of():assignments.get(0);
        // Only disclose existing profile values to people who already have employee data scope.
        boolean disclose=uid>0&&d.externalEmployeeAccess(uid);
        var effective=new LinkedHashMap<String,Object>(profile);
        for(String field:List.of("accountName","bankName","bankAccount","contractStart","contractEnd")) if(text(effective.get(field)).isEmpty()&&!text(user.get(field)).isEmpty()) {
            if(!payroll&&Set.of("accountName","bankName","bankAccount").contains(field))continue;
            effective.put(field,text(user.get(field)));if(disclose) profile.put(field,text(user.get(field)));
        }
        for(String field:List.of("positionName","startDate")) if(text(effective.get(field)).isEmpty()&&!assignment.isEmpty()) {effective.put(field,text(assignment.get(field)));profile.put(field,text(assignment.get(field)));}
        if(text(effective.get("startDate")).isEmpty()){
            var contract=d.one("SELECT c.start_date,v.snapshot_json FROM oa_delivery_project p JOIN oa_crm_contract c ON c.id=p.contract_id JOIN oa_crm_contract_version v ON v.contract_id=c.id AND v.version_no=c.effective_version WHERE p.id=? AND p.tenant_id=?",project,tenant());
            Object signedStart=d.object(contract.get("snapshotJson")).get("startDate");LocalDate start=first;
            LocalDate serviceStart=date(signedStart==null?contract.get("startDate"):signedStart);if(serviceStart.isAfter(start))start=serviceStart;
            LocalDate entry=nullableDate(user.get("entryDate"));if(entry!=null&&entry.isAfter(start))start=entry;
            effective.put("startDate",start.toString());profile.put("startDate",start.toString());
        }
        if(!assignment.isEmpty()&&!text(profile.get("positionName")).equals(text(assignment.get("positionName")))) throw new ApiException(409,"服务岗位与现有项目关联不一致；请在项目员工中办理岗位变更");
        if(!assignment.isEmpty()&&!text(effective.get("startDate")).equals(text(assignment.get("startDate")))) throw new ApiException(409,"项目开始日期与现有项目关联不一致");
        if(assignment.isEmpty()&&uid>0&&d.jdbc.queryForObject("SELECT COUNT(*) FROM oa_project_employee WHERE active_key=?",Long.class,project+":"+uid)>0) throw new ApiException(409,"已有在岗关联未覆盖服务月份，请在项目员工中核实服务期间");
        var missing=new ArrayList<String>();
        for(String field:payroll?List.of("positionName","startDate","accountName","bankName","bankAccount"):List.of("positionName","startDate")) if(text(effective.get(field)).isEmpty()) missing.add(label(field));
        if(!text(effective.get("startDate")).isEmpty()&&date(effective.get("startDate")).isAfter(last)) throw new ApiException(400,"项目开始日期不能晚于服务月份");
        LocalDate cs=nullableDate(effective.get("contractStart")),ce=nullableDate(effective.get("contractEnd"));
        if(cs!=null&&ce!=null&&ce.isBefore(cs)) throw new ApiException(400,"劳动合同截止日不能早于开始日");
        if(uid==0&&defaultDepartment().isEmpty()) missing.add("默认外包部门（请管理员在参数设置配置 project.workforce.defaultDeptId."+tenant()+"）");
        String status=uid==0?"new":assignment.isEmpty()?"associate":"linked";
        var result=new LinkedHashMap<String,Object>();result.put("phone",phone);result.put("status",status);result.put("ready",missing.isEmpty());result.put("missing",missing);result.put("profile",profile);
        result.put("message",missing.isEmpty()?Map.of("new","资料完整，生效后自动建档并关联","associate","已匹配外包员工，生效后关联本项目","linked","已关联本项目，复用现有资料").get(status):"请补齐："+String.join("、",missing));
        if(lock) {result.put("user",user);result.put("effective",effective);result.put("assignment",assignment);}
        return result;
    }
    public Map<String,Object> apply(long project,String month,List<Map<String,Object>> rows,long creator,Map<String,Object> config) {
        // Serialize same-tenant onboarding; the unique username and active_key remain final guards.
        d.one("SELECT tenant_id FROM sys_tenant WHERE tenant_id=? FOR UPDATE",tenant());
        validate(project,month,rows,config);int created=0,associated=0;
        for(var row:rows) {
            var match=match(project,month,row,true,Boolean.TRUE.equals(config.get("payrollService")));var user=d.object(match.get("user"));var p=d.object(match.get("effective"));
            if(!Boolean.TRUE.equals(match.get("ready"))) throw new ApiException(409,text(row.get("phone"))+"："+match.get("message"));
            long uid=optionalId(user.get("userId"));String name=text(row.get("name")),phone=text(row.get("phone"));
            if(uid==0) {
                // No common default or plaintext password is stored in forms, snapshots or logs.
                uid=members.invite(Map.of("tenantId_",tenant(),"deptId",defaultDepartment().get("id"),"nickName",name,"phonenumber",phone,"password",UUID.randomUUID().toString()+UUID.randomUUID()),"service-form:"+creator);
                d.jdbc.update("UPDATE oa_hr_employee SET entry_date=?,revision=revision+1 WHERE user_id=?",date(p.get("startDate")),uid);
                d.insert("INSERT INTO oa_hr_employment_period(user_id,entry_date) VALUES(?,?)",uid,date(p.get("startDate")));created++;
            } else roles.grantIfUnassigned(uid);
            for(String field:List.of("accountName","bankName","bankAccount","contractStart","contractEnd")) if(text(user.get(field)).isEmpty()&&!text(p.get(field)).isEmpty()) {
                String column=Map.of("accountName","account_name","bankName","bank_name","bankAccount","bank_account","contractStart","contract_start","contractEnd","contract_end").get(field);
                d.jdbc.update("UPDATE oa_hr_employee SET "+column+"=?,revision=revision+1 WHERE user_id=?",field.startsWith("contract")?date(p.get(field)):p.get(field),uid);
            }
            if(d.object(match.get("assignment")).isEmpty()) {
                d.insert("INSERT INTO oa_project_employee(project_id,user_id,position_name,start_date,active_key,create_by) VALUES(?,?,?,?,?,?)",project,uid,p.get("positionName"),date(p.get("startDate")),project+":"+uid,creator);associated++;
                d.history("projectEmployee",project,uid,"服务表单自动关联员工",Map.of("positionName",p.get("positionName"),"startDate",p.get("startDate"),"submitterId",creator));
            }
        }
        return Map.of("createdCount",created,"associatedCount",associated);
    }
    private String label(String field) {return Map.of("positionName","服务岗位","startDate","项目开始日期","accountName","收款户名","bankName","银行名称","bankAccount","银行账号","contractStart","劳动合同开始日期","contractEnd","劳动合同截止日期").get(field);}
}
