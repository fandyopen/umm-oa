package com.seal.oa.hr;

import static com.seal.oa.hr.HrData.*;

import com.seal.oa.auth.AuthContext;
import com.seal.oa.common.ApiException;
import com.seal.oa.workflow.WorkflowActionContext;
import com.seal.oa.oa.EmployeeCostCalculator;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.LocalDate;
import java.util.*;

@Service
public class HrPayrollService {
    private final HrData d;
    private final HrAttendanceService attendance;
    private final HrEmployeeService employees;
    private final HrPayrollRuleService ruleService;
    private final ProjectPayrollCostService projectCosts;
    private static final List<String> ADJUSTABLE =
            List.of("bonus", "commission", "adjustment", "deduction", "tax", "contribution");
    private static final List<String> ACCOUNT_FIELDS = List.of("accountName", "bankName", "bankAccount");

    List<Map<String, Object>> accountChanges(long payroll) {
        var changes = new ArrayList<Map<String, Object>>();
        for (var item : d.rows("SELECT id,user_id,snapshot_json FROM oa_hr_payroll_item WHERE payroll_id=? ORDER BY id", payroll)) {
            var employee = d.employee(id(item.get("userId")));
            var snapshot = d.object(item.get("snapshotJson"));
            var before = new LinkedHashMap<String, Object>();
            var after = new LinkedHashMap<String, Object>();
            for (String field : ACCOUNT_FIELDS) {
                before.put(field, text(snapshot.get(field)));
                after.put(field, text(employee.get(field)));
            }
            if (before.equals(after)) continue;
            var change = new LinkedHashMap<String, Object>();
            change.put("itemId", item.get("id"));
            change.put("userId", item.get("userId"));
            change.put("employeeNo", employee.get("employeeNo"));
            change.put("employeeName", employee.get("nickName"));
            change.put("employeeRevision", employee.get("revision"));
            change.put("before", before);
            change.put("after", after);
            changes.add(change);
        }
        return changes;
    }

    String accountChangesToken(List<Map<String, Object>> changes) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256")
                    .digest(d.json(changes).getBytes(StandardCharsets.UTF_8)));
        } catch (NoSuchAlgorithmException ex) {
            throw new IllegalStateException(ex);
        }
    }

    @Transactional
    public Map<String, Object> refreshAccounts(long payroll, Map<String, Object> body) {
        d.require(PAYROLL, "edit");
        var b = batch(payroll, true);
        d.revision(b, body);
        d.expect(b, "draft", "rejected");
        access(payroll);
        // Keep the confirmed preview stable while employee account updates are committed.
        d.jdbc.queryForList("SELECT e.user_id FROM oa_hr_employee e JOIN oa_hr_payroll_item i"
                + " ON i.user_id=e.user_id WHERE i.payroll_id=? ORDER BY e.user_id FOR UPDATE", Long.class, payroll);
        var changes = accountChanges(payroll);
        if (changes.isEmpty()) return Map.of("updatedCount", 0);
        if (!accountChangesToken(changes).equals(text(body.get("changesToken"))))
            throw new ApiException(409, "收款账户预览缺失或已变化，请重新打开同步窗口确认");
        for (var change : changes) {
            var item = d.one("SELECT snapshot_json FROM oa_hr_payroll_item WHERE id=?", change.get("itemId"));
            var snapshot = d.object(item.get("snapshotJson"));
            snapshot.putAll(d.object(change.get("after")));
            d.jdbc.update(
                    "UPDATE oa_hr_payroll_item SET snapshot_json=?,verified=0 WHERE id=?",
                    d.json(snapshot),
                    change.get("itemId"));
        }
        d.jdbc.update("UPDATE oa_hr_payroll SET revision=revision+1 WHERE id=?", payroll);
        d.history("payroll", payroll, null, "同步最新收款账户", Map.of("changes", changes));
        return Map.of("updatedCount", changes.size());
    }

    public HrPayrollService(HrData d, HrAttendanceService attendance, HrEmployeeService employees, HrPayrollRuleService ruleService,ProjectPayrollCostService projectCosts) {
        this.d = d;
        this.attendance = attendance;
        this.employees = employees;
        this.ruleService = ruleService;
        this.projectCosts=projectCosts;
    }

    @Transactional
    public Map<String, Object> mergeCommissionBatch(String selectedPeriod, long commissionBatch,
                                                     Map<Long, BigDecimal> amounts, long legacyPayroll) {
        d.require(PAYROLL, "generate");
        String month = period(selectedPeriod);
        var regular = d.rows("SELECT * FROM oa_hr_payroll WHERE regular_key=? FOR UPDATE", month);
        if (regular.isEmpty()) throw new ApiException(409, "请先生成本月常规工资草稿，再纳入提成");
        var batch = regular.get(0);
        d.expect(batch, "draft", "rejected");
        if (optionalId(batch.get("published")) != 0) throw new ApiException(409, "工资条已发布，不能再合入提成");
        long payrollId = id(batch.get("id"));
        access(payrollId);

        if (legacyPayroll > 0) {
            var old = d.one("SELECT * FROM oa_hr_payroll WHERE id=? FOR UPDATE", legacyPayroll);
            if (!"commission".equals(text(old.get("batchType")))
                    || !Set.of("draft", "rejected").contains(text(old.get("status")))
                    || optionalId(old.get("published")) != 0
                    || d.jdbc.queryForObject("SELECT COUNT(*) FROM oa_hr_payment p JOIN oa_hr_payroll_item i ON i.id=p.item_id WHERE i.payroll_id=? AND p.status='paid'", Long.class, legacyPayroll) > 0)
                throw new ApiException(409, "旧提成工资批次已审批、发布或发生付款，不能并入常规工资");
            access(legacyPayroll);
        }

        int updated = 0;
        for (var entry : amounts.entrySet()) {
            long user = entry.getKey();
            BigDecimal amount = money(entry.getValue());
            var employee = d.employee(user);
            var matches = d.rows("SELECT * FROM oa_hr_payroll_item WHERE payroll_id=? AND user_id=? FOR UPDATE", payrollId, user);
            Map<String, Object> item;
            if (matches.isEmpty()) {
                var snapshot = new LinkedHashMap<String, Object>();
                for (String field : List.of("employeeNo", "nickName", "deptId", "deptName", "entryDate", "exitDate", "accountName", "bankName", "bankAccount"))
                    snapshot.put(field, employee.get(field));
                snapshot.put("salaryVersions", d.effectiveSalaries(user));
                snapshot.put("salaryBasis", "monthly_latest_v1");
                snapshot.put("segments", List.of());
                snapshot.put("sourceSignature", sourceSignature(user, month));
                snapshot.put("employmentPeriods", employmentPeriods(user, month));
                item = new LinkedHashMap<>();
                item.put("baseAmount", BigDecimal.ZERO);
                item.put("allowance", BigDecimal.ZERO);
                item.put("overtime", BigDecimal.ZERO);
                item.put("bonus", BigDecimal.ZERO);
                item.put("commission", amount.max(BigDecimal.ZERO));
                item.put("adjustment", amount.min(BigDecimal.ZERO));
                item.put("deduction", BigDecimal.ZERO);
                item.put("tax", BigDecimal.ZERO);
                item.put("contribution", BigDecimal.ZERO);
                item.put("snapshotJson", d.json(snapshot));
                item.put("reason", "纳入提成核算 #" + commissionBatch);
                item.put("taxEntered", 0);
                item.put("id", d.insert("""
                        INSERT INTO oa_hr_payroll_item(payroll_id,user_id,snapshot_json,base_amount,allowance,overtime,bonus,commission,adjustment,deduction,tax,tax_entered,contribution,gross_amount,net_amount,reason,verified)
                        VALUES(?,?,?,0,0,0,0,?,?,0,0,0,0,?,?,?,0)
                        """, payrollId, user, d.json(snapshot), amount.max(BigDecimal.ZERO), amount.min(BigDecimal.ZERO), amount, amount, item.get("reason")));
            } else {
                item = matches.get(0);
            }
            long itemId = id(item.get("id"));
            var linkedSources = d.rows("""
                    SELECT l.batch_id,l.amount FROM oa_commission_line l
                    JOIN oa_commission_batch cb ON cb.id=l.batch_id
                    JOIN oa_hr_payroll_item i ON i.id=l.payroll_item_id
                    WHERE i.payroll_id=? AND i.user_id=? AND cb.status='linked'
                    """, payrollId, user);
            BigDecimal previousNegative = linkedSources.stream().map(r -> optionalMoney(r.get("amount")))
                    .filter(v -> v.signum() < 0).reduce(BigDecimal.ZERO, BigDecimal::add);
            BigDecimal otherPositive = linkedSources.stream()
                    .filter(r -> id(r.get("batchId")) != commissionBatch)
                    .map(r -> optionalMoney(r.get("amount")).max(BigDecimal.ZERO))
                    .reduce(BigDecimal.ZERO, BigDecimal::add);
            BigDecimal otherNegative = linkedSources.stream()
                    .filter(r -> id(r.get("batchId")) != commissionBatch)
                    .map(r -> optionalMoney(r.get("amount")).min(BigDecimal.ZERO))
                    .reduce(BigDecimal.ZERO, BigDecimal::add);
            BigDecimal targetCommission = otherPositive.add(amount.max(BigDecimal.ZERO))
                    .add(optionalMoney(item.get("commissionManualDelta")));
            BigDecimal targetAdjustment = optionalMoney(item.get("adjustment")).subtract(previousNegative)
                    .add(otherNegative).add(amount.min(BigDecimal.ZERO));
            item.put("commission", money(targetCommission));
            item.put("adjustment", money(targetAdjustment));
            String sourceLabel = "提成核算 #" + commissionBatch;
            if (!text(item.get("reason")).contains(sourceLabel))
                item.put("reason", (text(item.get("reason")).isBlank() ? "" : text(item.get("reason")) + "；") + "纳入" + sourceLabel);
            totals(item);
            if (optionalMoney(item.get("netAmount")).signum() < 0)
                throw new ApiException(409, "提成扣回会导致员工本月实发为负，请改用工资补发 / 扣回批次处理");
            d.jdbc.update("UPDATE oa_hr_payroll_item SET commission=?,adjustment=?,gross_amount=?,net_amount=?,reason=?,verified=0 WHERE id=?",
                    item.get("commission"), item.get("adjustment"), item.get("grossAmount"), item.get("netAmount"), item.get("reason"), itemId);
            updated++;
        }
        d.jdbc.update("UPDATE oa_hr_payroll SET status='draft',workflow_request_id=NULL,revision=revision+1 WHERE id=?", payrollId);
        d.history("payroll", payrollId, null, "合入提成核算", Map.of("commissionBatchId", commissionBatch, "employeeCount", updated, "legacyPayrollId", legacyPayroll));
        if (legacyPayroll > 0) {
            d.jdbc.update("UPDATE oa_hr_payroll SET status='superseded',merged_into_payroll_id=?,revision=revision+1 WHERE id=?", payrollId, legacyPayroll);
            d.history("payroll", legacyPayroll, null, "并入常规工资", Map.of("payrollId", payrollId, "commissionBatchId", commissionBatch));
        }
        return Map.of("payrollId", payrollId, "period", month, "updatedCount", updated);
    }

    Map<String, Object> batch(long id, boolean lock) {
        return d.one("SELECT * FROM oa_hr_payroll WHERE id=?" + (lock ? " FOR UPDATE" : ""), id);
    }

    List<Map<String,Object>> pendingCommissions(String month) {
        var visible=new ArrayList<Map<String,Object>>();
        for(var row:d.rows("SELECT b.id,b.period,COUNT(l.id) AS line_count,COALESCE(SUM(l.amount),0) AS amount FROM oa_commission_batch b JOIN oa_commission_line l ON l.batch_id=b.id WHERE b.tenant_id=? AND b.period=? AND b.status='approved' AND b.payroll_id IS NULL GROUP BY b.id,b.period ORDER BY b.id",d.system.requireCurrentUser().tenantId(),month)) {
            boolean allowed=true;
            for(long user:d.jdbc.queryForList("SELECT DISTINCT user_id FROM oa_commission_line WHERE batch_id=?",Long.class,row.get("id"))) {
                try { d.employee(user); }
                catch(ApiException e) { if(e.code()==403||e.code()==400){allowed=false;break;}throw e; }
            }
            if(allowed)visible.add(row);
        }
        return visible;
    }

    void commissionMutex() {
        d.jdbc.queryForObject("SELECT tenant_id FROM sys_tenant WHERE tenant_id=? FOR UPDATE",Long.class,d.system.requireCurrentUser().tenantId());
    }

    void consumeCommissions(long payrollId,boolean automatic) {
        var payrollBatch=batch(payrollId,true);
        if(!"regular".equals(payrollBatch.get("batchType")))throw new ApiException(400,"提成只能同步到内部常规工资");
        d.expect(payrollBatch,"draft","rejected");
        if(optionalId(payrollBatch.get("published"))!=0||paidForBatch(payrollId).signum()>0)throw new ApiException(409,"工资已发布或发生付款，不能同步提成");
        access(payrollId);
        for(var source:pendingCommissions(text(payrollBatch.get("period")))) {
            long sourceId=id(source.get("id"));
            var locked=d.one("SELECT * FROM oa_commission_batch WHERE id=? AND tenant_id=? FOR UPDATE",sourceId,d.system.requireCurrentUser().tenantId());
            if(!"approved".equals(locked.get("status"))||optionalId(locked.get("payrollId"))>0)continue;
            var totals=new TreeMap<Long,BigDecimal>();
            for(var line:d.rows("SELECT user_id,SUM(amount) AS amount FROM oa_commission_line WHERE batch_id=? GROUP BY user_id",sourceId))totals.put(id(line.get("userId")),optionalMoney(line.get("amount")));
            boolean negative=false;
            for(var entry:totals.entrySet()) {
                var target=d.rows("SELECT net_amount FROM oa_hr_payroll_item WHERE payroll_id=? AND user_id=?",payrollId,entry.getKey());
                BigDecimal current=target.isEmpty()?BigDecimal.ZERO:optionalMoney(target.get(0).get("netAmount"));
                if(current.add(entry.getValue()).signum()<0)negative=true;
            }
            if(negative) {
                if(automatic)continue;
                throw new ApiException(409,"提成核算 #"+sourceId+" 含超出本月可扣工资的扣回，请使用补发／扣回处理");
            }
            mergeCommissionBatch(text(payrollBatch.get("period")),sourceId,totals,0);
            d.jdbc.update("UPDATE oa_commission_line SET payroll_item_id=(SELECT i.id FROM oa_hr_payroll_item i WHERE i.payroll_id=? AND i.user_id=oa_commission_line.user_id) WHERE batch_id=?",payrollId,sourceId);
            d.jdbc.update("UPDATE oa_commission_batch SET status='linked',payroll_id=?,revision=revision+1 WHERE id=?",payrollId,sourceId);
            d.jdbc.update("INSERT INTO oa_commission_history(tenant_id,entity_type,entity_id,action,detail_json,operator_id) VALUES(?,'batch',?,'人事读取已批准提成',?,?)",d.system.requireCurrentUser().tenantId(),sourceId,d.json(Map.of("payrollId",payrollId,"automatic",automatic)),AuthContext.userId());
        }
    }

    @Transactional public Map<String,Object> syncCommissions(long payrollId,Map<String,Object> body) {
        d.require(PAYROLL,"generate");commissionMutex();
        d.revision(batch(payrollId,true),body);
        consumeCommissions(payrollId,false);
        return detail(payrollId,false);
    }

    void access(long id) {
        var b=batch(id,false);
        if ("project".equals(b.get("batchType"))) {
            var rules=d.object(b.get("rulesJson"));
            var projects=d.rows("SELECT p.manager_user_id,u.dept_id FROM oa_delivery_project p LEFT JOIN sys_user u ON u.user_id=p.manager_user_id WHERE p.id=? AND p.tenant_id=?",
                    rules.get("projectId"),d.system.requireCurrentUser().tenantId());
            boolean can=projects.isEmpty()?d.scope.resolve(AuthContext.userId()).all():d.scope.canAccess(AuthContext.userId(),projects.get(0).get("deptId"),projects.get(0).get("managerUserId"));
            if(!com.seal.oa.workflow.WorkflowApprovalContext.active(AuthContext.userId()) && !can)
                throw new ApiException(403,"该项目工资不在数据范围内");
        } else if(!d.scope.resolve(AuthContext.userId()).all() && !com.seal.oa.workflow.WorkflowApprovalContext.active(AuthContext.userId())
                && d.jdbc.queryForList("SELECT user_id FROM oa_hr_payroll_item WHERE payroll_id=?",Long.class,id).stream().anyMatch(d.system::isOutsourced)) {
            throw new ApiException(403,"项目员工的非项目差额工资仅允许有全局人事数据权限的核算人员管理");
        }
        d.jdbc.queryForList(
                        "SELECT user_id FROM oa_hr_payroll_item WHERE payroll_id=?", Long.class, id)
                .forEach(d::employee);
    }

    void readAccess(boolean finance) {
        d.require(finance ? FINANCE : PAYROLL, "access");
    }

    public List<Map<String, Object>> attendanceOptions(String period) {
        d.require(PAYROLL, "generate");
        return d
                .rows(
                        "SELECT id,period,status,revision FROM oa_hr_attendance_batch WHERE period=? AND"
                                + " kind='monthly' AND status='confirmed' AND tenant_id=? AND archive_active_slot=1",
                        period(period),d.system.requireCurrentUser().tenantId())
                .stream()
                .filter(
                        row -> {
                            try {
                                var members = attendance.memberUserIds(id(row.get("id")));
                                if (members.isEmpty()) return false;
                                members.forEach(d::employee);
                                return true;
                            } catch (ApiException error) {
                                return false;
                            }
                        })
                .toList();
    }

    public List<Map<String, Object>> list(Map<String, String> q, boolean finance) {
        readAccess(finance);
        var result = new ArrayList<Map<String, Object>>();
        StringBuilder sql = new StringBuilder("""
                SELECT p.*, CASE WHEN p.attendance_id IS NOT NULL AND (a.id IS NULL OR a.status<>'confirmed'
                                    OR a.archive_active_slot IS NULL OR p.attendance_revision IS NULL OR a.revision<>p.attendance_revision)
                                 THEN 1 ELSE 0 END AS attendance_changed
                FROM oa_hr_payroll p LEFT JOIN oa_hr_attendance_batch a ON a.id=p.attendance_id
                WHERE p.status<>'void' AND (p.status<>'superseded' OR p.merged_into_payroll_id IS NOT NULL)
                """);
        var params = new ArrayList<Object>();
        if (!text(q.get("period")).isEmpty()) {
            sql.append(" AND p.period=?");
            params.add(q.get("period"));
        }
        if (!text(q.get("batchType")).isEmpty()) {
            sql.append(" AND p.batch_type=?");
            params.add(q.get("batchType"));
        }
        if (finance) sql.append(" AND p.status IN ('approved','approving')");
        sql.append(" ORDER BY p.create_time DESC,p.id DESC");
        for (var b : d.rows(sql.toString(), params.toArray())) {
            if("project".equals(b.get("batchType"))) {
                var source=d.object(b.get("rulesJson"));
                for(String field:List.of("projectId","projectName","customerName","serviceFormId")) b.put(field,source.get(field));
            }
            try {
                access(id(b.get("id")));
            } catch (ApiException ex) {
                continue;
            }
            b.remove("rulesJson");
            b.put("attendanceChanged", optionalId(b.get("attendanceChanged")) != 0);
            b.putAll(progressTotals(id(b.get("id"))));
            if (optionalId(b.get("mergedIntoPayrollId")) > 0)
                b.put("mergedIntoPayroll", d.rows("SELECT id,period FROM oa_hr_payroll WHERE id=?", b.get("mergedIntoPayrollId")).stream().findFirst().orElse(null));
            var linkedCommission = d.rows("SELECT id,revision FROM oa_commission_batch WHERE payroll_id=? AND status='linked' ORDER BY id", id(b.get("id")));
            b.put("linkedCommissionBatchCount", linkedCommission.size());
            if (linkedCommission.size() == 1) {
                b.put("linkedCommissionBatchId", linkedCommission.get(0).get("id"));
                b.put("linkedCommissionBatchRevision", linkedCommission.get(0).get("revision"));
            }
            result.add(b);
        }
        return result;
    }

    // Match pay()'s per-employee settlement check, including partial payments and negative recoveries.
    private Map<String, Object> progressTotals(long batch) {
        return d.one("""
                SELECT COUNT(*) AS employee_count, COUNT(CASE WHEN verified=1 THEN 1 END) AS verified_count,
                       COALESCE(SUM(net_amount),0) AS net_amount, COALESCE(SUM(paid_amount),0) AS paid_amount,
                       COUNT(CASE WHEN net_amount<>0 THEN 1 END) AS payment_required_count,
                       COUNT(CASE WHEN net_amount<>paid_amount THEN 1 END) AS unsettled_count,
                       COUNT(CASE WHEN paid_amount<>0 THEN 1 END) AS paid_item_count
                FROM (
                    SELECT i.id, i.verified, i.net_amount, COALESCE(SUM(pay.amount),0) AS paid_amount
                    FROM oa_hr_payroll_item i LEFT JOIN oa_hr_payment pay ON pay.item_id=i.id AND pay.status='paid'
                    WHERE i.payroll_id=? GROUP BY i.id, i.verified, i.net_amount
                ) wages
                """, batch);
    }

    public Map<String, Object> detail(long id, boolean finance) {
        if(!finance&&!d.allowed(PAYROLL,"access")&&d.allowed(FINANCE,"access"))finance=true;
        readAccess(finance);
        access(id);
        var b = new LinkedHashMap<>(batch(id, false));
        if (finance && !Set.of("approved","approving").contains(text(b.get("status"))))
            throw new ApiException(403, "财务可复核审批中的工资，批准后才允许发放");
        var items = items(id);
        b.put("rows", items);
        if(!finance&&"regular".equals(b.get("batchType"))&&d.allowed(PAYROLL,"generate"))b.put("pendingCommissions",pendingCommissions(text(b.get("period"))));
        if (!finance && Set.of("draft", "rejected").contains(text(b.get("status"))) && d.allowed(PAYROLL, "edit")) {
            var changes = accountChanges(id);
            b.put("accountChanges", changes);
            b.put("accountChangesToken", accountChangesToken(changes));
        }
        b.put("rules", d.object(b.remove("rulesJson")));
        b.put("rulesChanged", "regular".equals(b.get("batchType")) && ruleService.changed(text(b.get("period")), d.object(b.get("rules"))));
        // Keep full pre-recalculation snapshots in the audit table, not in every payroll response.
        b.put(
                "history",
                d.rows("""
                        SELECT action,operator_id,create_time,
                               CASE WHEN action='重算前工资快照' THEN '{}' ELSE detail_json END AS detail_json
                        FROM oa_hr_history WHERE entity_type='payroll' AND entity_id=? ORDER BY id DESC
                        """,
                        id).stream().map(h -> {
                            h.put("detail", d.object(h.remove("detailJson")));
                            return h;
                        }).toList());
        b.put("attendanceChanged", attendanceChanged(b));
        b.put("sourcesChanged", sourcesChanged(b, items));
        b.put(
                "netAmount",
                items.stream()
                        .map(r -> number(r.get("netAmount"), "实发"))
                        .reduce(BigDecimal.ZERO, BigDecimal::add));
        b.put("paidAmount", paidForBatch(id));
        return b;
    }

    List<Map<String, Object>> items(long batch) {
        return d
                .rows("SELECT * FROM oa_hr_payroll_item WHERE payroll_id=? ORDER BY id", batch)
                .stream()
                .map(
                        r -> {
                            r.put("snapshot", d.object(r.remove("snapshotJson")));
                            var payrollSnapshot=d.object(r.get("snapshot"));if(payrollSnapshot.get("projectWage") instanceof Map<?,?> wage){boolean companyTax=Boolean.TRUE.equals(wage.get("companyBearsIncomeTax"));r.put("taxBearer",companyTax?"本公司承担，不扣员工工资":"员工承担，从工资扣除");r.put("companyBearsIncomeTax",companyTax);r.put("employeeIncomeTax",companyTax?BigDecimal.ZERO:r.get("tax"));r.put("companyIncomeTax",companyTax?r.get("tax"):BigDecimal.ZERO);}
                            r.put("paidAmount", paid(id(r.get("id"))));
                            r.put("commissionSources", commissionSources(id(r.get("id"))));
                            BigDecimal sourceNegative = ((List<Map<String, Object>>) r.get("commissionSources")).stream()
                                    .map(source -> optionalMoney(source.get("amount"))).filter(amount -> amount.signum() < 0)
                                    .reduce(BigDecimal.ZERO, BigDecimal::add);
                            r.put("commissionSourceAdjustment", money(sourceNegative));
                            r.put("manualAdjustment", money(optionalMoney(r.get("adjustment")).subtract(sourceNegative)));
                            r.put(
                                    "payments",
                                    d.rows(
                                            "SELECT"
                                                + " id,amount,payment_date,status,reference_no,attachment_id,reason,operator_id,create_time"
                                                + " FROM oa_hr_payment WHERE item_id=? ORDER BY id",
                                            r.get("id")));
                            return r;
                        })
                .toList();
    }

    BigDecimal paid(long item) {
        return d.jdbc.queryForObject(
                "SELECT COALESCE(SUM(amount),0) FROM oa_hr_payment WHERE item_id=? AND"
                        + " status='paid'",
                BigDecimal.class,
                item);
    }

    BigDecimal paidForBatch(long batch) {
        return d.jdbc.queryForObject(
                "SELECT COALESCE(SUM(p.amount),0) FROM oa_hr_payment p JOIN oa_hr_payroll_item i ON"
                        + " i.id=p.item_id WHERE i.payroll_id=? AND p.status='paid'",
                BigDecimal.class,
                batch);
    }

    boolean attendanceChanged(Map<String, Object> batch) {
        return optionalId(batch.get("attendanceId")) > 0
                && d.rows("SELECT id FROM oa_hr_attendance_batch WHERE id=? AND status='confirmed'"
                        + " AND archive_active_slot=1 AND revision=?",
                        batch.get("attendanceId"),batch.get("attendanceRevision")).isEmpty();
    }

    private Map<String,Object> confirmedMonth(String period, Map<String,Object> request) {
        var months = d.rows("SELECT id,revision FROM oa_hr_attendance_batch WHERE period=? AND kind='monthly'"
                + " AND tenant_id=? AND archive_active_slot=1 AND status='confirmed' FOR UPDATE",
                period,d.system.requireCurrentUser().tenantId());
        if (months.isEmpty()) throw new ApiException(409, "请先在人事考勤中确认本月的月度汇总");
        var month = months.get(0);
        if ((request.get("attendanceId") != null && id(request.get("attendanceId")) != id(month.get("id")))
                || (request.get("attendanceRevision") != null
                    && id(request.get("attendanceRevision")) != id(month.get("revision"))))
            throw new ApiException(409, "本月考勤已变化，请刷新后再核算");
        return month;
    }

    String sourceSignature(long user, String period) {
        return d.json(
                Map.of(
                        "salaryBasis", "monthly_latest_v1",
                        "salary",
                                d.effectiveSalaries(user).stream()
                                        .filter(s -> !date(s.get("effectiveDate")).isAfter(
                                                java.time.YearMonth.parse(period).atEndOfMonth()))
                                        .map(s -> Map.of("id", id(s.get("id")), "revision", id(s.get("revision"))))
                                        .toList(),
                        "employment", employmentPeriods(user, period)));
    }

    List<Map<String, Object>> employmentPeriods(long user, String period) {
        var month = java.time.YearMonth.parse(period);
        return d.rows(
                "SELECT entry_date,exit_date FROM oa_hr_employment_period WHERE user_id=? AND"
                    + " entry_date<=? AND (exit_date IS NULL OR exit_date>=?) ORDER BY entry_date",
                user,
                month.atEndOfMonth(),
                month.atDay(1));
    }

    boolean sourcesChanged(Map<String, Object> batch, List<Map<String, Object>> rows) {
        if (!"regular".equals(batch.get("batchType"))) return false;
        return rows.stream()
                .anyMatch(
                        row ->
                                !sourceSignature(id(row.get("userId")), text(batch.get("period")))
                                        .equals(
                                                text(
                                                        d.object(row.get("snapshot"))
                                                                .get("sourceSignature"))));
    }

    @Transactional
    public Map<String, Object> generate(Map<String, Object> b) {
        d.require(PAYROLL, "generate");
        commissionMutex();
        String period = period(b.get("period"));
        var a = confirmedMonth(period, b);
        long source = id(a.get("id"));
        var rules = ruleService.resolve(period, b);
        var rows = attendance.visibleRows(source, false);
        if (rows.size() != attendance.memberUserIds(source).size()) throw new ApiException(403, "工资批次包含超出权限的员工");
        rows = rows.stream().filter(r -> !d.system.isOutsourced(id(r.get("userId")))).toList();
        if (rows.isEmpty()) throw new ApiException(400, "当前考勤没有可核算的内部员工；外包员工请从项目服务表单生成工资");
        if (d.jdbc.queryForObject("SELECT COUNT(*) FROM oa_hr_payroll WHERE regular_key=?", Long.class, period) > 0)
            throw new ApiException(409, "本月已有常规工资表，请重算原草稿或创建补发批次");
        if (com.seal.oa.system.BusinessCleanupScope.raw(() -> d.jdbc.queryForObject(
                "SELECT COUNT(*) FROM oa_hr_payroll WHERE regular_key=?", Long.class, period)) > 0)
            throw new ApiException(409, "本月已有受保护的历史工资，请联系管理员在业务数据清理记录中核对工资、发放及关联提成，不能重复生成");
        var calculated = calculateRows(period, rows, rules);
        long batch;
        try {
            batch = d.insert(
                    "INSERT INTO oa_hr_payroll(period,batch_type,regular_key,attendance_id,attendance_revision,rules_json,create_by)"
                            + " VALUES(?,'regular',?,?,?,?,?)",
                    period, period, source, a.get("revision"), d.json(rules), AuthContext.userId());
        } catch (org.springframework.dao.DuplicateKeyException conflict) {
            throw new ApiException(409, "本月工资表已生成或恢复，请刷新工资列表后查看");
        }
        saveRows(batch, calculated);
        consumeCommissions(batch,true);
        d.history("payroll", batch, null, "生成工资草稿", Map.of("attendanceId", source, "rules", rules));
        return detail(batch, false);
    }

    @Transactional
    public void voidDraft(long payroll, Map<String, Object> body) {
        d.require(PAYROLL, "generate");
        var batch = batch(payroll, true);
        d.revision(batch, body);
        d.expect(batch, "draft", "rejected");
        access(payroll);
        if (!"regular".equals(text(batch.get("batchType"))))
            throw new ApiException(409, "仅常规工资草稿可作废；提成批次请并入常规工资");
        if (optionalId(batch.get("published")) != 0 || paidForBatch(payroll).signum() > 0)
            throw new ApiException(409, "已发布或发生付款的工资不能作废");
        if ("draft".equals(text(batch.get("status"))) && optionalId(batch.get("workflowRequestId")) > 0)
            throw new ApiException(409, "工资已有审批记录，不能作废");
        if (d.jdbc.queryForObject("SELECT COUNT(*) FROM oa_commission_batch WHERE payroll_id=? AND status='linked'", Long.class, payroll) > 0
                || d.jdbc.queryForObject("SELECT COUNT(*) FROM oa_commission_line l JOIN oa_hr_payroll_item i ON i.id=l.payroll_item_id WHERE i.payroll_id=?", Long.class, payroll) > 0)
            throw new ApiException(409, "提成已并入此工资草稿，不能作废；请先完成审批或按更正 / 补发处理");
        String reason = required(body.get("reason"), "作废原因", 1000);
        d.jdbc.update("UPDATE oa_hr_payroll SET status='void',regular_key=NULL,revision=revision+1 WHERE id=?", payroll);
        d.history("payroll", payroll, null, "作废工资草稿", Map.of("reason", reason));
    }

    static final class PayrollInputException extends ApiException {
        final List<Map<String, String>> issues;

        PayrollInputException(int code, List<Map<String, String>> issues) {
            super(code, issues.size() + " 名员工的核算资料需要处理，本次未生成或更改工资。"
                    + issues.get(0).get("employeeName") + "：" + issues.get(0).get("reason"));
            this.issues = List.copyOf(issues);
        }
    }

    private record CalculatedRow(long user, String snapshot, Map<String, Object> amounts,
                                 BigDecimal gross, BigDecimal net) {}

    private List<CalculatedRow> calculateRows(
            String period, List<Map<String, Object>> rows, Map<String, Object> rules) {
        var calculated = new ArrayList<CalculatedRow>();
        var issues = new ArrayList<Map<String, String>>();
        int firstCode = 409;
        for (var a : rows) {
            long user = id(a.get("userId"));
            var e = d.employee(user);
            e.put("employmentPeriods", employmentPeriods(user, period));
            var salaries = d.effectiveSalaries(user);
            Map<String, Object> amounts;
            BigDecimal gross, net;
            try {
                amounts = PayrollCalculator.calculate(period, e, a, salaries, rules);
                gross = number(amounts.get("baseAmount"), "基本工资")
                        .add(number(amounts.get("allowance"), "补贴"))
                        .add(number(amounts.get("overtime"), "加班工资"));
                net = gross.subtract(number(amounts.get("deduction"), "扣款"));
                if (net.signum() < 0) throw new ApiException(409, "核算实发为负数，请核对计薪规则");
            } catch (ApiException ex) {
                if (ex.code() != 400 && ex.code() != 409) throw ex;
                if (issues.isEmpty()) firstCode = ex.code();
                issues.add(Map.of("employeeNo", text(e.get("employeeNo")),
                        "employeeName", text(e.get("nickName")), "reason", ex.getMessage()));
                continue;
            }
            var snapshot = new LinkedHashMap<String, Object>();
            for (String key :
                    List.of(
                            "employeeNo",
                            "nickName",
                            "deptId",
                            "deptName",
                            "entryDate",
                            "exitDate",
                            "accountName",
                            "bankName",
                            "bankAccount")) snapshot.put(key, e.get(key));
            snapshot.put("attendance", a);
            snapshot.put("salaryVersions", salaries);
            snapshot.put("salaryBasis", "monthly_latest_v1");
            snapshot.put("segments", amounts.get("segments"));
            snapshot.put("sourceSignature", sourceSignature(user, period));
            snapshot.put("employmentPeriods", e.get("employmentPeriods"));
            calculated.add(new CalculatedRow(user, d.json(snapshot), amounts, money(gross), money(net)));
        }
        if (!issues.isEmpty()) throw new PayrollInputException(firstCode, issues);
        return calculated;
    }

    private void saveRows(long batch, List<CalculatedRow> rows) {
        for (var row : rows) {
            var amounts = row.amounts();
            d.insert(
                    "INSERT INTO"
                        + " oa_hr_payroll_item(payroll_id,user_id,snapshot_json,base_amount,allowance,overtime,deduction,gross_amount,net_amount)"
                        + " VALUES(?,?,?,?,?,?,?,?,?)",
                    batch, row.user(), row.snapshot(),
                    amounts.get("baseAmount"), amounts.get("allowance"),
                    amounts.get("overtime"), amounts.get("deduction"), row.gross(), row.net());
        }
    }

    @Transactional
    public Map<String, Object> recalculate(long batch, Map<String, Object> body) {
        d.require(PAYROLL, "generate");
        var b = batch(batch, true);
        d.revision(b, body);
        d.expect(b, "draft", "rejected");
        access(batch);
        if (!"regular".equals(b.get("batchType"))) throw new ApiException(409, "补发批次使用调整项维护");
        var previousItems = items(batch);
        if (previousItems.stream()
                        .anyMatch(
                                i ->
                                        !text(i.get("reason")).isEmpty()
                                                || optionalId(i.get("taxEntered")) != 0
                                                || optionalId(i.get("verified")) != 0
                                                || ADJUSTABLE.stream()
                                                        .anyMatch(
                                                                k ->
                                                                        optionalMoney(i.get(k))
                                                                                        .signum()
                                                                                != 0))
                && !Boolean.TRUE.equals(body.get("discardAdjustments")))
            throw new ApiException(409, "工资已有核对或调整，请导出留存并明确确认后重算");
        String recalcReason = required(body.get("reason"), "重算原因", 1000);
        var a = confirmedMonth(text(b.get("period")), body);
        long source = id(a.get("id"));
        var rows = attendance.visibleRows(source, false);
        if (rows.size() != attendance.memberUserIds(source).size()) throw new ApiException(403, "考勤包含越权员工");
        rows = rows.stream().filter(r -> !d.system.isOutsourced(id(r.get("userId")))).toList();
        if (rows.isEmpty()) throw new ApiException(400, "当前考勤没有可核算的内部员工；外包员工请从项目服务表单生成工资");
        var rules = ruleService.forRecalculation(text(b.get("period")), body, d.object(b.get("rulesJson")));
        var calculated = calculateRows(text(b.get("period")), rows, rules);
        var commissionReasons = new HashMap<Long, String>();
        for (var item : previousItems)
            if (optionalMoney(item.get("commissionManualDelta")).signum() != 0)
                commissionReasons.put(id(item.get("userId")), text(item.get("commissionManualReason")));
        d.history(
                "payroll",
                batch,
                null,
                "重算前工资快照",
                Map.of(
                        "revision",
                        b.get("revision"),
                        "rows",
                        previousItems,
                        "rules",
                        d.object(b.get("rulesJson")),
                        "reason",
                        recalcReason));
        d.jdbc.update("UPDATE oa_commission_line SET payroll_item_id=NULL WHERE payroll_item_id IN (SELECT id FROM oa_hr_payroll_item WHERE payroll_id=?)", batch);
        d.jdbc.update("DELETE FROM oa_hr_payroll_item WHERE payroll_id=?", batch);
        saveRows(batch, calculated);
        relinkCommissionSources(batch, commissionReasons);
        d.jdbc.update(
                "UPDATE oa_hr_payroll SET"
                    + " attendance_id=?,attendance_revision=?,rules_json=?,status='draft',revision=revision+1 WHERE id=?",
                source,
                a.get("revision"),
                d.json(rules),
                batch);
        d.history("payroll", batch, null, "重新核算工资", body);
        return detail(batch, false);
    }

    void relinkCommissionSources(long payroll, Map<Long, String> commissionReasons) {
        var sources = d.rows("""
                SELECT l.id,l.user_id,l.amount FROM oa_commission_line l
                JOIN oa_commission_batch b ON b.id=l.batch_id
                WHERE b.payroll_id=? AND b.status='linked' ORDER BY l.id
                """, payroll);
        var grouped = new TreeMap<Long, List<Map<String, Object>>>();
        for (var source : sources) grouped.computeIfAbsent(id(source.get("userId")), ignored -> new ArrayList<>()).add(source);
        for (var entry : grouped.entrySet()) {
            long user = entry.getKey();
            var matches = d.rows("SELECT * FROM oa_hr_payroll_item WHERE payroll_id=? AND user_id=? FOR UPDATE", payroll, user);
            Map<String, Object> item;
            if (matches.isEmpty()) {
                var employee = d.employee(user);
                var snapshot = new LinkedHashMap<String, Object>();
                for (String field : List.of("employeeNo", "nickName", "deptId", "deptName", "entryDate", "exitDate", "accountName", "bankName", "bankAccount"))
                    snapshot.put(field, employee.get(field));
                snapshot.put("salaryVersions", d.effectiveSalaries(user));
                snapshot.put("salaryBasis", "monthly_latest_v1");
                snapshot.put("segments", List.of());
                snapshot.put("sourceSignature", sourceSignature(user, text(batch(payroll, false).get("period"))));
                snapshot.put("employmentPeriods", employmentPeriods(user, text(batch(payroll, false).get("period"))));
                long itemId = d.insert("""
                        INSERT INTO oa_hr_payroll_item(payroll_id,user_id,snapshot_json,base_amount,allowance,overtime,bonus,commission,adjustment,deduction,tax,tax_entered,contribution,gross_amount,net_amount,reason)
                        VALUES(?,?,?,0,0,0,0,0,0,0,0,0,0,0,0,?)
                        """, payroll, user, d.json(snapshot), "提成核算并入常规工资");
                item = d.one("SELECT * FROM oa_hr_payroll_item WHERE id=?", itemId);
            } else item = matches.get(0);

            BigDecimal positive = BigDecimal.ZERO, negative = BigDecimal.ZERO;
            for (var source : entry.getValue()) {
                BigDecimal amount = optionalMoney(source.get("amount"));
                if (amount.signum() > 0) positive = positive.add(amount);
                if (amount.signum() < 0) negative = negative.add(amount);
                d.jdbc.update("UPDATE oa_commission_line SET payroll_item_id=? WHERE id=?", item.get("id"), source.get("id"));
            }
            BigDecimal delta = commissionReasons.containsKey(user) ? BigDecimal.ZERO : optionalMoney(item.get("commissionManualDelta"));
            item.put("commission", money(positive.add(delta)));
            item.put("adjustment", money(negative));
            totals(item);
            if (optionalMoney(item.get("netAmount")).signum() < 0)
                throw new ApiException(409, "提成扣回导致员工本月实发为负，请核对后改用补发 / 扣回批次处理");
            d.jdbc.update("""
                    UPDATE oa_hr_payroll_item SET commission=?,commission_manual_delta=?,commission_manual_reason=?,
                    adjustment=?,gross_amount=?,net_amount=?,verified=0 WHERE id=?
                    """, item.get("commission"), delta, delta.signum() == 0 ? null : commissionReasons.getOrDefault(user, text(item.get("commissionManualReason"))),
                    item.get("adjustment"), item.get("grossAmount"), item.get("netAmount"), item.get("id"));
        }
    }

    @Transactional
    public Map<String, Object> supplement(Map<String, Object> b) {
        d.require(PAYROLL, "generate");
        String period = period(b.get("period")),
                reason = required(b.get("reason"), "补发或扣回原因", 1000);
        long batch =
                d.insert(
                        "INSERT INTO oa_hr_payroll(period,batch_type,rules_json,reason,create_by)"
                                + " VALUES(?,'supplement','{}',?,?)",
                        period,
                        reason,
                        AuthContext.userId());
        Set<Long> seen = new HashSet<>();
        for (var r : d.records(b.get("rows"))) {
            long user = employees.match(r);
            if (!seen.add(user)) throw new ApiException(400, "补发员工重复");
            var e = d.employee(user);
            var amount = currency(r.get("adjustment"), "补发或扣回金额");
            if (amount.signum() == 0) throw new ApiException(400, "差额不能为0");
            var snapshot = new LinkedHashMap<String, Object>();
            for (String key :
                    List.of(
                            "employeeNo",
                            "nickName",
                            "deptName",
                            "accountName",
                            "bankName",
                            "bankAccount")) snapshot.put(key, e.get(key));
            d.insert(
                    "INSERT INTO"
                        + " oa_hr_payroll_item(payroll_id,user_id,snapshot_json,base_amount,allowance,adjustment,gross_amount,net_amount,reason)"
                        + " VALUES(?,?,?,0,0,?,?,?,?)",
                    batch,
                    user,
                    d.json(snapshot),
                    money(amount),
                    money(amount),
                    money(amount),
                    reason);
        }
        d.history("payroll", batch, null, "创建差额批次", Map.of("reason", reason));
        return detail(batch, false);
    }

    public Map<String, Object> previewImport(long batch, Map<String, Object> body) {
        if ("project".equals(batch(batch,false).get("batchType"))) throw new ApiException(409,"项目工资按实发金额导入，不重复调整税费扣款；请使用差额批次更正");
        d.require(PAYROLL, "edit");
        var b = batch(batch, false);
        d.revision(b, body);
        d.expect(b, "draft", "rejected");
        access(batch);
        Set<Long> seen = new HashSet<>();
        List<Map<String, Object>> changes = new ArrayList<>();
        for (var input : d.records(body.get("rows"))) {
            if (id(input.get("batchId")) != batch
                    || !text(input.get("period")).equals(text(b.get("period")))
                    || id(input.get("revision")) != id(b.get("revision")))
                throw new ApiException(409, "文件批次、月份或版本不一致，请重新导出");
            long user = employees.match(input);
            if (!seen.add(user)) throw new ApiException(400, "文件包含重复员工");
            var old =
                    d.one(
                            "SELECT * FROM oa_hr_payroll_item WHERE payroll_id=? AND user_id=?",
                            batch,
                            user);
            var row = new LinkedHashMap<>(old);
            for (String key : ADJUSTABLE) row.put(key, currency(
                    "tax".equals(key) && text(input.get(key)).isEmpty() ? 0 : input.get(key), key));
            boolean commissionPayroll = "commission".equals(b.get("batchType"));
            if (commissionPayroll)
                for (String key : List.of("commission", "adjustment", "bonus"))
                    if (number(row.get(key), key).compareTo(number(old.get(key), key)) != 0)
                        throw new ApiException(409, "提成来源批次请在并入后的常规工资中调整");
            for (String key : List.of("bonus", "commission", "deduction", "tax", "contribution"))
                if (number(row.get(key), key).signum() < 0)
                    throw new ApiException(400, "奖金、提成及扣款项目须非负，扣回使用差额批次");
            for (String key : List.of("baseAmount", "allowance", "overtime"))
                if (input.containsKey(key)
                        && number(input.get(key), key).compareTo(number(old.get(key), key)) != 0)
                    throw new ApiException(400, "基础核算项不能回传覆盖，请通过本期调整或重新核算处理");
            String reason = required(input.get("reason"), "本期核对或调整说明", 1000);
            row.put("reason", reason);
            var sources = d.rows("SELECT amount FROM oa_commission_line WHERE payroll_item_id=?", old.get("id"));
            BigDecimal sourceCommission = sources.stream().map(r -> optionalMoney(r.get("amount")))
                    .filter(amount -> amount.signum() > 0).reduce(BigDecimal.ZERO, BigDecimal::add);
            BigDecimal commissionDelta = number(row.get("commission"), "提成").subtract(sourceCommission);
            row.put("commissionManualDelta", money(commissionDelta));
            row.put("commissionManualReason", commissionDelta.signum() == 0 ? null : reason);
            row.put("taxEntered", 1);
            totals(row);
            if (number(row.get("netAmount"), "实发").signum() < 0
                    && ("regular".equals(b.get("batchType")) || number(row.get("tax"), "个税").signum() != 0))
                throw new ApiException(400, "个税不能导致实发金额为负，扣回批次仅可填写0元个税");
            var diff = new LinkedHashMap<String, Object>();
            for (String key : ADJUSTABLE)
                if (number(old.get(key), key).compareTo(number(row.get(key), key)) != 0)
                    diff.put(key, Map.of("before", old.get(key), "after", row.get(key)));
            row.put("changes", diff);
            row.put("employeeNo", input.get("employeeNo"));
            row.put("employeeName", input.get("employeeName"));
            changes.add(row);
        }
        return Map.of("rows", changes, "revision", b.get("revision"));
    }

    @Transactional
    public void importRows(long batch, Map<String, Object> body) {
        var b = batch(batch, true);
        d.revision(b, body);
        var preview = previewImport(batch, body);
        for (var r : (List<Map<String, Object>>) preview.get("rows"))
            d.jdbc.update(
                    "UPDATE oa_hr_payroll_item SET"
                        + " bonus=?,commission=?,commission_manual_delta=?,commission_manual_reason=?,adjustment=?,deduction=?,tax=?,contribution=?,gross_amount=?,net_amount=?,reason=?,verified=1,tax_entered=1,tax_reason=?,tax_operator_id=?,tax_update_time=CURRENT_TIMESTAMP"
                        + " WHERE id=?",
                    r.get("bonus"),
                    r.get("commission"),
                    r.get("commissionManualDelta"),
                    r.get("commissionManualReason"),
                    r.get("adjustment"),
                    r.get("deduction"),
                    r.get("tax"),
                    r.get("contribution"),
                    r.get("grossAmount"),
                    r.get("netAmount"),
                    r.get("reason"),
                    r.get("reason"),
                    AuthContext.userId(),
                    r.get("id"));
        d.jdbc.update("UPDATE oa_hr_payroll SET revision=revision+1 WHERE id=?", batch);
        d.history("payroll", batch, null, "回传工资调整", preview);
    }

    void totals(Map<String, Object> row) {
        BigDecimal gross = BigDecimal.ZERO;
        for (String key :
                List.of("baseAmount", "allowance", "overtime", "bonus", "commission", "adjustment"))
            gross = gross.add(optionalMoney(row.get(key)));
        BigDecimal net = gross;
        for (String key : List.of("deduction", "tax", "contribution"))
            net = net.subtract(optionalMoney(row.get(key)));
        row.put("grossAmount", money(gross));
        row.put("netAmount", money(net));
    }

    @Transactional
    public Map<String, Object> saveTax(long payroll, long item, Map<String, Object> body) {
        d.require(PAYROLL, "edit");
        var b = batch(payroll, true);
        if ("project".equals(b.get("batchType"))) return adjustProject(payroll, item, body, true, b);
        d.revision(b, body);
        d.expect(b, "draft", "rejected");
        access(payroll);
        var row = d.one("SELECT * FROM oa_hr_payroll_item WHERE payroll_id=? AND id=? FOR UPDATE", payroll, item);
        BigDecimal tax = currency(text(body.get("tax")).isEmpty() ? 0 : body.get("tax"), "个税");
        if (tax.signum() < 0) throw new ApiException(400, "个税不能为负数");
        String reason = limited(body.get("reason"), 1000);
        var before = new LinkedHashMap<>(row);
        row.put("tax", tax);
        totals(row);
        BigDecimal net = number(row.get("netAmount"), "实发");
        if (net.signum() < 0 && ("regular".equals(b.get("batchType")) || tax.signum() != 0))
            throw new ApiException(400, "个税不能导致实发金额为负，扣回批次仅可填写0元个税");
        d.jdbc.update("""
                UPDATE oa_hr_payroll_item SET tax=?,tax_entered=1,tax_reason=?,tax_operator_id=?,
                tax_update_time=CURRENT_TIMESTAMP,net_amount=?,verified=0 WHERE id=?
                """, tax, reason, AuthContext.userId(), row.get("netAmount"), item);
        d.jdbc.update("UPDATE oa_hr_payroll SET revision=revision+1 WHERE id=?", payroll);
        d.history("payroll", payroll, id(row.get("userId")), "填写或修改个税",
                Map.of("itemId", item, "beforeTax", before.get("tax"),
                        "beforeEntered", before.get("taxEntered"), "tax", tax,
                        "beforeNetAmount", before.get("netAmount"), "netAmount", row.get("netAmount"), "reason", reason));
        return detail(payroll, false);
    }

    @Transactional
    public Map<String, Object> saveItemAdjustment(long payroll, long item, Map<String, Object> body) {
        d.require(PAYROLL, "edit");
        var batch = batch(payroll, true);
        if ("project".equals(batch.get("batchType"))) return adjustProject(payroll, item, body, false, batch);
        d.revision(batch, body);
        d.expect(batch, "draft", "rejected");
        if (!Set.of("regular", "supplement").contains(text(batch.get("batchType"))))
            throw new ApiException(409, "提成来源批次请在已并入的常规工资中调整");
        access(payroll);
        var row = d.one("SELECT * FROM oa_hr_payroll_item WHERE payroll_id=? AND id=? FOR UPDATE", payroll, item);
        BigDecimal bonus = currency(body.get("bonus"), "奖金");
        BigDecimal commission = currency(body.get("commission"), "提成");
        BigDecimal manualAdjustment = currency(body.get("adjustment"), "本期调整");
        BigDecimal deduction = currency(body.get("deduction"), "其他扣款");
        BigDecimal tax = currency(body.get("tax"), "个税");
        BigDecimal contribution = currency(body.get("contribution"), "个人承担");
        for (var entry : Map.of("奖金", bonus, "提成", commission, "其他扣款", deduction, "个税", tax, "个人承担", contribution).entrySet())
            if (entry.getValue().signum() < 0) throw new ApiException(400, entry.getKey() + "不能为负数");
        String reason = required(body.get("reason"), "本期调整原因", 1000);

        var sources = d.rows("SELECT amount FROM oa_commission_line WHERE payroll_item_id=?", item);
        BigDecimal sourceCommission = sources.stream().map(r -> optionalMoney(r.get("amount")))
                .filter(amount -> amount.signum() > 0).reduce(BigDecimal.ZERO, BigDecimal::add);
        BigDecimal sourceAdjustment = sources.stream().map(r -> optionalMoney(r.get("amount")))
                .filter(amount -> amount.signum() < 0).reduce(BigDecimal.ZERO, BigDecimal::add);
        BigDecimal adjustment = manualAdjustment.add(sourceAdjustment);
        BigDecimal commissionDelta = commission.subtract(sourceCommission);
        var next = new LinkedHashMap<String, Object>(row);
        next.put("bonus", bonus);
        next.put("commission", commission);
        next.put("adjustment", adjustment);
        next.put("deduction", deduction);
        next.put("tax", tax);
        next.put("contribution", contribution);
        totals(next);
        if (number(next.get("netAmount"), "实发").signum() < 0
                && ("regular".equals(batch.get("batchType")) || tax.signum() != 0))
            throw new ApiException(400, "本期调整不能导致常规工资实发金额为负");
        boolean taxChanged = optionalMoney(row.get("tax")).compareTo(tax) != 0;
        d.jdbc.update("""
                UPDATE oa_hr_payroll_item SET bonus=?,commission=?,commission_manual_delta=?,commission_manual_reason=?,
                adjustment=?,deduction=?,tax=?,tax_entered=?,tax_reason=?,tax_operator_id=?,tax_update_time=?,
                contribution=?,gross_amount=?,net_amount=?,reason=?,verified=0 WHERE id=?
                """, bonus, commission, commissionDelta, commissionDelta.signum() == 0 ? null : reason,
                adjustment, deduction, tax, taxChanged ? 1 : row.get("taxEntered"),
                taxChanged ? reason : row.get("taxReason"), taxChanged ? AuthContext.userId() : row.get("taxOperatorId"),
                taxChanged ? java.time.LocalDateTime.now() : row.get("taxUpdateTime"), contribution,
                next.get("grossAmount"), next.get("netAmount"), reason, item);
        d.jdbc.update("UPDATE oa_hr_payroll SET revision=revision+1 WHERE id=?", payroll);
        var before = new LinkedHashMap<String, Object>();
        for (String key : List.of("bonus", "commission", "adjustment", "deduction", "tax", "contribution", "grossAmount", "netAmount")) before.put(key, row.get(key));
        var after = new LinkedHashMap<String, Object>();
        for (String key : List.of("bonus", "commission", "adjustment", "deduction", "tax", "contribution", "grossAmount", "netAmount")) after.put(key, next.get(key));
        d.history("payroll", payroll, id(row.get("userId")), "单条调整工资", Map.of("itemId", item, "before", before, "after", after, "commissionSourceAmount", sourceCommission, "commissionManualDelta", commissionDelta, "reason", reason));
        return detail(payroll, false);
    }

    private Map<String,Object> adjustProject(long payroll,long item,Map<String,Object> body,boolean taxOnly,Map<String,Object> b) {
        d.revision(b,body);d.expect(b,"draft","rejected");access(payroll);
        var row=d.one("SELECT * FROM oa_hr_payroll_item WHERE payroll_id=? AND id=? FOR UPDATE",payroll,item);var snapshot=d.object(row.get("snapshotJson"));
        String reason=limited(body.get("reason"),1000);var before=new LinkedHashMap<>(row);BigDecimal net,gross,tax,adjustment,contribution,deduction,base;
        if("2".equals(String.valueOf(snapshot.get("employeeCostVersion")))) {
            var wage=d.object(snapshot.get("projectWage"));
            if(taxOnly)wage.put("incomeTax",body.getOrDefault("tax",0));
            else {
                for(String field:EmployeeCostCalculator.FIELDS)if(body.containsKey(field))wage.put(field,body.get(field));
                if(body.containsKey("adjustment"))wage.put("wageAdjustment",body.get("adjustment"));
                if(body.containsKey("tax"))wage.put("incomeTax",body.get("tax"));
                if(body.containsKey("deduction"))wage.put("otherDeduction",body.get("deduction"));
                if(body.containsKey("allocationConfirmed"))wage.put("allocationConfirmed",Boolean.TRUE.equals(body.get("allocationConfirmed")));
            }
            wage=EmployeeCostCalculator.employee(wage);projectCosts.checkAllocation(id(row.get("userId")),text(b.get("period")),payroll,wage);
            snapshot.put("projectWage",wage);base=EmployeeCostCalculator.n(wage,"grossPay");gross=EmployeeCostCalculator.n(wage,"grossAmount");net=EmployeeCostCalculator.n(wage,"payrollAmount");
            tax=EmployeeCostCalculator.n(wage,"incomeTax");adjustment=EmployeeCostCalculator.n(wage,"wageAdjustment");contribution=EmployeeCostCalculator.n(wage,"employeeSocial").add(EmployeeCostCalculator.n(wage,"employeeFund"));deduction=EmployeeCostCalculator.n(wage,"otherDeduction");
        } else {
            // Historic net-only wages remain net-only; recording withholding never deducts it twice.
            BigDecimal original=optionalMoney(snapshot.get("importedNetAmount"));
            BigDecimal delta=taxOnly?optionalMoney(snapshot.get("projectManualAdjustment")):currency(body.getOrDefault("adjustment",snapshot.getOrDefault("projectManualAdjustment",0)),"本期调整");
            tax=currency(body.getOrDefault("tax",row.get("tax")),"已扣个税");if(tax.signum()<0)throw new ApiException(400,"个税不能为负数");
            net=original.add(delta);if(net.signum()<0)throw new ApiException(400,"调整后实发不能为负数");
            snapshot.put("projectManualAdjustment",delta);snapshot.put("recordedTax",tax);base=BigDecimal.ZERO;gross=net;adjustment=net;contribution=BigDecimal.ZERO;deduction=BigDecimal.ZERO;
        }
        projectCosts.requireReviewedWage(payroll,id(row.get("userId")),Map.of("grossAmount",gross,"payrollAmount",net,"incomeTax",tax,"companyBearsIncomeTax",Boolean.TRUE.equals(d.object(snapshot.getOrDefault("projectWage",Map.of())).get("companyBearsIncomeTax"))));
        d.jdbc.update("UPDATE oa_hr_payroll_item SET snapshot_json=?,base_amount=?,gross_amount=?,net_amount=?,adjustment=?,tax=?,contribution=?,deduction=?,verified=0,tax_entered=1,tax_reason=?,tax_operator_id=?,tax_update_time=CURRENT_TIMESTAMP,reason=? WHERE id=?",d.json(snapshot),base,gross,net,adjustment,tax,contribution,deduction,reason,AuthContext.userId(),reason,item);
        d.jdbc.update("UPDATE oa_hr_payroll SET revision=revision+1 WHERE id=?",payroll);
        d.history("payroll",payroll,id(row.get("userId")),taxOnly?"核对项目工资个税":"调整项目工资及缴费",Map.of("itemId",item,"before",before,"after",d.one("SELECT * FROM oa_hr_payroll_item WHERE id=?",item),"reason",reason));
        return detail(payroll,false);
    }
    @Transactional
    public void returnProjectSource(long payroll,Map<String,Object> body) {
        d.require(PAYROLL,"edit");var b=batch(payroll,true);d.revision(b,body);d.expect(b,"draft","rejected");access(payroll);
        if(!"project".equals(b.get("batchType")))throw new ApiException(400,"只有项目工资可以退回项目经办");
        projectCosts.requireMutable(payroll);var rules=d.object(b.get("rulesJson"));
        if(optionalId(rules.get("projectPayrollSourceId"))>0){
            var source=d.one("SELECT * FROM oa_project_payroll_source WHERE id=? AND payroll_id=? FOR UPDATE",rules.get("projectPayrollSourceId"),payroll);
            d.jdbc.update("UPDATE oa_hr_payroll SET status='void',revision=revision+1 WHERE id=?",payroll);
            d.jdbc.update("UPDATE oa_project_payroll_source SET status='rejected',payroll_id=NULL,revision=revision+1 WHERE id=?",source.get("id"));
            var project=d.one("SELECT manager_user_id,name FROM oa_delivery_project WHERE id=?",source.get("projectId"));long manager=optionalId(project.get("managerUserId"));
            if(manager>0)d.todo(manager,"项目工资资料已退回，请在人员台账调整："+project.get("name"),"deliveryProjectFollowup",id(source.get("projectId")),"space-payroll-return-"+source.get("id"));
            d.closeTodos("hr-payroll-"+payroll);d.history("payroll",payroll,null,"退回项目空间调整工资资料",Map.of("projectPayrollSourceId",source.get("id"),"reason",limited(body.get("reason"),1000)));return;
        }
        var f=d.one("SELECT * FROM oa_project_service_form WHERE id=? AND payroll_id=? FOR UPDATE",rules.get("serviceFormId"),payroll);
        var project=d.one("SELECT manager_user_id,name FROM oa_delivery_project WHERE id=?",rules.get("projectId"));
        d.jdbc.update("UPDATE oa_hr_payroll SET status='void',revision=revision+1 WHERE id=?",payroll);
        d.jdbc.update("UPDATE oa_project_service_form SET status='rejected',payroll_id=NULL,workflow_request_id=NULL,handler_user_id=NULL,revision=revision+1 WHERE id=?",f.get("id"));
        d.closeTodos("project-form-"+f.get("id"));
        long manager=optionalId(project.get("managerUserId"));
        if(manager>0)d.todo(manager,"项目工资资料退回，请修改服务表单："+project.get("name"),"deliveryProjectFollowup",id(rules.get("projectId")),"project-form-return-"+f.get("id"));
        d.closeTodos("hr-payroll-"+payroll);
        d.history("payroll",payroll,null,"退回项目经办补正资料",Map.of("serviceFormId",f.get("id"),"reason",limited(body.get("reason"),1000)));
    }

    @Transactional
    public void verify(long batch, Map<String, Object> b) {
        if (!d.allowed(PAYROLL, "edit") && !d.allowed(PAYROLL, "submit"))
            throw new ApiException(403, "没有工资核对或提交权限");
        var row = batch(batch, true);
        d.revision(row, b);
        d.expect(row, "draft", "rejected");
        access(batch);
        String reason = required(b.get("reason"), "个税、个人扣款与调整项目核对说明", 1000);
        d.jdbc.update("UPDATE oa_hr_payroll_item SET verified=1 WHERE payroll_id=?", batch);
        d.jdbc.update("UPDATE oa_hr_payroll SET revision=revision+1 WHERE id=?", batch);
        d.history("payroll", batch, null, "完成逐项核对", Map.of("reason", reason));
    }

    @Transactional
    public Map<String, Object> verifyItems(long payroll, Map<String, Object> body) {
        if (!d.allowed(PAYROLL, "edit") && !d.allowed(PAYROLL, "submit"))
            throw new ApiException(403, "没有工资核对或提交权限");
        var batch = batch(payroll, true);
        d.revision(batch, body);
        d.expect(batch, "draft", "rejected");
        access(payroll);
        if (!(body.get("itemIds") instanceof Collection<?> requested) || requested.isEmpty())
            throw new ApiException(400, "请选择待核对员工");
        var ids = new LinkedHashSet<Long>();
        for (Object value : requested) {
            long item = id(value);
            if (!ids.add(item)) throw new ApiException(400, "核对员工不能重复");
            var row = d.one("SELECT verified FROM oa_hr_payroll_item WHERE payroll_id=? AND id=? FOR UPDATE", payroll, item);
            if (optionalId(row.get("verified")) != 0) throw new ApiException(409, "所选员工中包含已核对记录，请刷新后重试");
        }
        String placeholders = String.join(",", Collections.nCopies(ids.size(), "?"));
        var args = new ArrayList<Object>();
        args.add(payroll);
        args.addAll(ids);
        d.jdbc.update("UPDATE oa_hr_payroll_item SET verified=1 WHERE payroll_id=? AND id IN (" + placeholders + ")", args.toArray());
        d.jdbc.update("UPDATE oa_hr_payroll SET revision=revision+1 WHERE id=?", payroll);
        d.history("payroll", payroll, null, ids.size() == 1 ? "核对单条工资" : "批量核对工资", Map.of("itemIds", ids, "count", ids.size()));
        return detail(payroll, false);
    }

    // Re-read under locks as an edit may have committed after the workflow transaction started.
    private boolean currentAttendanceForSubmission(Map<String, Object> payroll) {
        if (optionalId(payroll.get("attendanceId")) == 0) return true;
        return com.seal.oa.system.BusinessCleanupScope.raw(() -> !d.rows("""
                SELECT p.id FROM oa_hr_payroll p JOIN oa_hr_attendance_batch a ON a.id=p.attendance_id
                WHERE p.id=? AND p.revision=? AND a.status='confirmed' AND a.archive_active_slot=1
                  AND a.revision=p.attendance_revision FOR UPDATE
                """, payroll.get("id"), payroll.get("revision")).isEmpty());
    }

    public void validateWorkflow(WorkflowActionContext ctx) {
        if (ctx.moduleId() != PAYROLL || !"submit".equals(ctx.actionCode()))
            throw new ApiException(400, "工资审批动作无效");
        long batch = id(ctx.payload().get("payrollId"));
        var b = batch(batch, false);
        access(batch);
        if (ctx.requestId() == 0) {
            d.revision(b, ctx.payload());
            d.expect(b, "draft", "rejected");
            if (!accountChanges(batch).isEmpty())
                throw new ApiException(409, "员工收款账户已变更，请先同步最新收款账户并重新核对");
        } else if (optionalId(b.get("workflowRequestId")) != ctx.requestId()
                || !"approving".equals(b.get("status"))) throw new ApiException(409, "工资审批版本已变化");
        if (attendanceChanged(b) || !currentAttendanceForSubmission(b))
            throw new ApiException(409, "月度考勤已变化，请确认考勤并重新核算工资后提交");
        if (sourcesChanged(b, items(batch)))
            throw new ApiException(409, "薪资标准或任职日期已有变化，请重新核算工资");
        if (d.jdbc.queryForObject(
                        "SELECT COUNT(*) FROM oa_hr_payroll_item WHERE payroll_id=? AND verified=0",
                        Long.class,
                        batch)
                > 0) throw new ApiException(409, "请先核对个税、个人扣款和本期调整项目");
        for (var item : items(batch)) {
            var s = (Map<String, Object>) item.get("snapshot");
            if("project".equals(b.get("batchType")))projectCosts.requireReviewedWage(batch,id(item.get("userId")),Map.of("grossAmount",item.get("grossAmount"),"payrollAmount",item.get("netAmount"),"incomeTax",item.get("tax"),"companyBearsIncomeTax",Boolean.TRUE.equals(d.object(s.getOrDefault("projectWage",Map.of())).get("companyBearsIncomeTax"))));
            if (text(s.get("accountName")).isEmpty()
                    || text(s.get("bankName")).isEmpty()
                    || text(s.get("bankAccount")).isEmpty())
                throw new ApiException(409, "员工发薪账户不完整，请完善档案并更新工资快照");
        }
    }

    @Transactional
    public void submitted(WorkflowActionContext ctx) {
        validateWorkflow(
                new WorkflowActionContext(
                        0,
                        ctx.moduleId(),
                        ctx.actionCode(),
                        ctx.handlerKey(),
                        ctx.config(),
                        ctx.payload(),
                        ctx.operatorId(),
                        ctx.operatorName()));
        d.jdbc.update(
                "UPDATE oa_hr_payroll SET"
                    + " status='approving',workflow_request_id=?,revision=revision+1 WHERE id=?",
                ctx.requestId(),
                ctx.payload().get("payrollId"));
    }

    @Transactional
    public Object approved(WorkflowActionContext ctx) {
        validateWorkflow(ctx);
        long batch = id(ctx.payload().get("payrollId"));
        d.jdbc.update(
                "UPDATE oa_hr_payroll SET status='approved',revision=revision+1 WHERE id=?", batch);
        d.history("payroll", batch, null, "工资审批通过", Map.of("requestId", ctx.requestId()));
        var payers =
                d.jdbc.queryForList(
                        "SELECT DISTINCT u.user_id FROM sys_user u WHERE u.del_flag='0' AND"
                                + " u.status='0'",
                        Long.class);
        if (items(batch).stream()
                .allMatch(item -> number(item.get("netAmount"), "实发").signum() == 0))
            return Map.of("payrollId", batch, "status", "approved");
        for (Long user : payers)
            if (d.system.hasModuleAction(user, FINANCE, "pay")
                    || d.system.hasModuleAction(user, PAYROLL, "pay"))
                d.todo(
                        user,
                        "工资待发放：" + batch(batch, false).get("period"),
                        "hrPayroll",
                        batch,
                        "hr-payroll-" + batch);
        return Map.of("payrollId", batch, "status", "approved");
    }

    @Transactional
    public void rejected(WorkflowActionContext ctx, String state) {
        if (!Set.of("审批未通过", "rejected", "cancelled", "canceled", "withdrawn").contains(state))
            return;
        var b = batch(id(ctx.payload().get("payrollId")), true);
        if (optionalId(b.get("workflowRequestId")) != ctx.requestId()) return;
        d.jdbc.update(
                "UPDATE oa_hr_payroll SET status='rejected',revision=revision+1 WHERE id=?",
                b.get("id"));
        d.history("payroll", id(b.get("id")), null, "工资审批退回", Map.of("status", state));
    }

    @Transactional
    public void reopen(long batch, Map<String, Object> body) {
        d.require(PAYROLL, "edit");
        var b = batch(batch, true);
        d.revision(b, body);
        d.expect(b, "approved");
        if("project".equals(b.get("batchType")))projectCosts.requireMutable(batch);
        access(batch);
        if (d.jdbc.queryForObject(
                        "SELECT COUNT(*) FROM oa_hr_payment p JOIN oa_hr_payroll_item i ON"
                                + " i.id=p.item_id WHERE i.payroll_id=? AND p.status='paid'",
                        Long.class,
                        batch)
                > 0) throw new ApiException(409, "已有发放结果，请使用差额批次更正");
        d.jdbc.update(
                "UPDATE oa_hr_payroll SET"
                        + " status='draft',workflow_request_id=NULL,published=0,revision=revision+1"
                        + " WHERE id=?",
                batch);
        d.jdbc.update("UPDATE oa_hr_payroll_item SET verified=0 WHERE payroll_id=?", batch);
        d.closeTodos("hr-payroll-" + batch);
        d.history(
                "payroll",
                batch,
                null,
                "撤销批准并重新核对",
                Map.of("reason", required(body.get("reason"), "更正原因", 1000)));
    }

    @Transactional
    public void publish(long batch, Map<String, Object> body) {
        d.require(PAYROLL, "publish");
        var b = batch(batch, true);
        d.expect(b, "approved");
        access(batch);
        if (optionalId(b.get("published")) == 1) return;
        d.revision(b, body);
        d.jdbc.update("UPDATE oa_hr_payroll SET published=1,revision=revision+1 WHERE id=?", batch);
        d.history("payroll", batch, null, "发布工资条", Map.of());
        for (var item : items(batch))
            d.todo(
                    id(item.get("userId")),
                    "工资条已发布：" + b.get("period"),
                    "hrPayslip",
                    id(item.get("id")),
                    "hr-payslip-" + item.get("id"));
    }

    @Transactional
    public Map<String, Object> pay(long item, Map<String, Object> body) {
        return recordPayment(item, body, null);
    }

    @Transactional
    public Map<String, Object> payBatch(long payroll, Map<String, Object> body) {
        requirePaymentPermission();
        var batch = batch(payroll, true);
        d.expect(batch, "approved");
        d.revision(batch, body);
        access(payroll);
        var rows = d.records(body.get("rows"));
        if (rows.isEmpty() || rows.size() > 500) throw new ApiException(400, "每次请选择1至500名员工登记发放");
        Set<Long> seen = new HashSet<>();
        Set<String> tokens = new HashSet<>();
        // Validate membership before recording any payment, including idempotent retries.
        for (var row : rows) {
            long item = id(row.get("itemId"));
            if (!seen.add(item)) throw new ApiException(400, "同一员工工资明细不能重复选择");
            if (!tokens.add(required(row.get("requestToken"), "付款幂等标识", 64)))
                throw new ApiException(400, "每条发放记录必须使用不同的付款幂等标识");
            if (id(d.one("SELECT payroll_id FROM oa_hr_payroll_item WHERE id=?", item).get("payrollId")) != payroll)
                throw new ApiException(400, "所选员工不属于当前工资批次");
        }
        Long[] sharedAttachment = new Long[1];
        List<Map<String, Object>> payments = new ArrayList<>();
        for (var row : rows) {
            var payment = new LinkedHashMap<String, Object>(body);
            payment.remove("rows");
            payment.putAll(row);
            payments.add(recordPayment(id(row.get("itemId")), payment, sharedAttachment));
        }
        return Map.of("count", payments.size(), "payments", payments);
    }

    private void requirePaymentPermission() {
        if (!d.allowed(FINANCE, "pay") && !d.allowed(PAYROLL, "pay"))
            throw new ApiException(403, "没有工资发放权限");
    }

    private Map<String, Object> recordPayment(long item, Map<String, Object> body, Long[] sharedAttachment) {
        requirePaymentPermission();
        var initial = d.one("SELECT payroll_id FROM oa_hr_payroll_item WHERE id=?", item);
        long payroll = id(initial.get("payrollId"));
        var b = batch(payroll, true);
        d.expect(b, "approved");
        access(payroll);
        var row = d.one("SELECT * FROM oa_hr_payroll_item WHERE id=? FOR UPDATE", item);
        String token = required(body.get("requestToken"), "付款幂等标识", 64);
        var duplicated = d.rows("SELECT * FROM oa_hr_payment WHERE request_token=?", token);
        if (!duplicated.isEmpty()) {
            var existing = duplicated.get(0);
            if (id(existing.get("itemId")) != item
                    || number(existing.get("amount"), "金额")
                                    .compareTo(number(body.get("amount"), "金额"))
                            != 0
                    || !text(existing.get("status")).equals(text(body.get("status"))))
                throw new ApiException(409, "付款标识已用于其他结果");
            return existing;
        }
        BigDecimal amount = currency(body.get("amount"), "付款或扣回金额"),
                remaining = number(row.get("netAmount"), "实发").subtract(paid(item));
        if (amount.signum() == 0
                || amount.signum() != remaining.signum()
                || amount.abs().compareTo(remaining.abs()) > 0)
            throw new ApiException(409, "金额超过剩余应付或扣回金额");
        String status = required(body.get("status"), "付款结果", 16);
        if (!Set.of("paid", "failed").contains(status)) throw new ApiException(400, "付款结果无效");
        var day = date(body.get("paymentDate"));
        if (day.isAfter(LocalDate.now())) throw new ApiException(400, "实际付款日期不能是未来");
        String reference = required(body.get("referenceNo"), "银行流水号或失败单号", 128);
        if (d.jdbc.queryForObject(
                        "SELECT COUNT(*) FROM oa_hr_payment WHERE reference_no=? AND status='paid'",
                        Long.class,
                        reference)
                > 0) throw new ApiException(409, "该付款流水已登记，不能重复发放");
        Long file = null;
        if ("paid".equals(status)) {
            if (sharedAttachment == null) file = attendance.saveFile(null, payroll, body);
            else {
                if (sharedAttachment[0] == null) sharedAttachment[0] = attendance.saveFile(null, payroll, body);
                file = sharedAttachment[0];
            }
        }
        else required(body.get("reason"), "失败原因", 1000);
        long payment =
                d.insert(
                        "INSERT INTO"
                            + " oa_hr_payment(item_id,request_token,amount,payment_date,status,reference_no,success_reference,attachment_id,reason,operator_id)"
                            + " VALUES(?,?,?,?,?,?,?,?,?,?)",
                        item,
                        token,
                        money(amount),
                        day,
                        status,
                        reference,
                        "paid".equals(status) ? reference : null,
                        file,
                        limited(body.get("reason"), 1000),
                        AuthContext.userId());
        d.history(
                "payroll",
                payroll,
                id(row.get("userId")),
                "paid".equals(status) ? "登记实际发放" : "登记发放失败",
                Map.of("paymentId", payment, "amount", amount, "referenceNo", reference));
        if (items(payroll).stream()
                .allMatch(
                        i ->
                                number(i.get("netAmount"), "实发")
                                                .compareTo(number(i.get("paidAmount"), "已付"))
                                        == 0)) d.closeTodos("hr-payroll-" + payroll);
        return d.one("SELECT id,item_id,amount,status FROM oa_hr_payment WHERE id=?", payment);
    }

    public List<Map<String, Object>> self() {
        d.require(SELF, "access");
        if (AuthContext.userId() == 1L || d.system.isSuperAdminIdentity(AuthContext.userId())) return List.of();
        return d
                .rows(
                        "SELECT i.*,p.period,p.batch_type,p.published FROM oa_hr_payroll_item i"
                                + " JOIN oa_hr_payroll p ON p.id=i.payroll_id WHERE i.user_id=? AND"
                                + " p.published=1 AND p.status='approved' ORDER BY p.period DESC,p.create_time DESC,p.id DESC",
                        AuthContext.userId())
                .stream()
                .map(
                        r -> {
                            var snapshot = d.object(r.remove("snapshotJson"));
                            r.put("employeeNo", snapshot.get("employeeNo"));
                            r.put("employeeName", snapshot.get("nickName"));
                            r.put("deptName", snapshot.get("deptName"));
                            for(String field:List.of("projectName","customerName","netOnly","importedNetAmount","employeeCostVersion")) r.put(field,snapshot.get(field));
                            if(snapshot.get("projectWage") instanceof Map<?,?> wage){for(String field:List.of("employeeSocial","employeeFund","socialBase","fundBase"))r.put(field,wage.get(field));boolean companyTax=Boolean.TRUE.equals(wage.get("companyBearsIncomeTax"));r.put("companyBearsIncomeTax",companyTax);r.put("taxBearer",companyTax?"本公司承担，不扣员工工资":"员工承担，从工资扣除");r.put("employeeIncomeTax",companyTax?BigDecimal.ZERO:r.get("tax"));r.put("companyIncomeTax",companyTax?r.get("tax"):BigDecimal.ZERO);}
                            // An imported net wage has no inferred gross salary/tax breakdown.
                            if(Boolean.TRUE.equals(snapshot.get("netOnly"))) {
                                for(String field:List.of("baseAmount","allowance","overtime","bonus","commission","adjustment","deduction","contribution","grossAmount")) r.remove(field);
                            }
                            r.putAll(payslipReadState(id(r.get("id")), AuthContext.userId()));
                            r.put("paidAmount", paid(id(r.get("id"))));
                            r.put("commissionSources", commissionSources(id(r.get("id"))));
                            return r;
                        })
                .toList();
    }

    @Transactional
    public Map<String, Object> acknowledge(long item) {
        d.require(SELF, "access");
        var row =
                d.one(
                        "SELECT i.id,i.payroll_id FROM oa_hr_payroll_item i JOIN oa_hr_payroll p ON"
                            + " p.id=i.payroll_id WHERE i.id=? AND i.user_id=? AND p.published=1 AND p.status='approved' FOR UPDATE",
                        item,
                        AuthContext.userId());
        var state = payslipReadState(item, AuthContext.userId());
        if (optionalId(state.get("viewed")) == 0) {
            d.history("payslip", item, AuthContext.userId(), "查看工资条", Map.of("payrollId", row.get("payrollId")));
        }
        d.jdbc.update("UPDATE oa_todo SET status='done' WHERE task_id=? AND user_id=? AND business_type='hrPayslip' AND business_id=? AND status='todo'",
                "hr-payslip-" + item, AuthContext.userId(), item);
        return payslipReadState(item, AuthContext.userId());
    }

    private Map<String, Object> payslipReadState(long item, long user) {
        var state = d.one("SELECT MIN(create_time) AS viewed_at FROM oa_hr_history WHERE entity_type='payslip' AND entity_id=? AND user_id=? AND action='查看工资条'", item, user);
        // Older versions only closed the employee's payslip notice; retain that state without inventing a timestamp.
        boolean legacyRead = state.get("viewedAt") == null && d.jdbc.queryForObject(
                "SELECT COUNT(*) FROM oa_todo WHERE task_id=? AND business_type='hrPayslip' AND business_id=? AND user_id=? AND status='done'",
                Long.class, "hr-payslip-" + item, item, user) > 0;
        state.put("id", item);
        state.put("viewed", state.get("viewedAt") != null || legacyRead ? 1 : 0);
        return state;
    }

    List<Map<String, Object>> commissionSources(long item) {
        return d.rows("""
                SELECT l.id,l.batch_id,l.amount,l.side,l.snapshot_json,b.period
                FROM oa_commission_line l JOIN oa_commission_batch b ON b.id=l.batch_id
                WHERE l.payroll_item_id=? ORDER BY l.id
                """, item).stream().map(r -> {
                    var snapshot=d.object(r.remove("snapshotJson"));
                    for (String field : List.of("customerName","jobTitle","talentName","holdReason","applicationId"))
                        r.put(field,snapshot.get(field));
                    return r;
                }).toList();
    }
}
