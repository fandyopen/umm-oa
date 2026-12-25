package com.seal.oa.oa;

import com.seal.oa.common.ApiException;
import org.springframework.jdbc.core.JdbcTemplate;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Set;

/** Finance-confirmed bill accounting is independent of invoice and receipt progress. */
public final class StatementAccounting {
    private StatementAccounting() {}

    public static BigDecimal money(Object value) {
        return (value == null ? BigDecimal.ZERO : new BigDecimal(value.toString())).setScale(2, RoundingMode.HALF_UP);
    }

    public static boolean automatic(Map<String,Object> details) {
        return Set.of("2","3").contains(String.valueOf(details.get("accountingVersion")));
    }

    public static BigDecimal invoiced(JdbcTemplate jdbc, Object contract, String term) {
        return money(jdbc.queryForObject("SELECT COALESCE(SUM(amount),0) FROM oa_finance_record WHERE contract_id=? AND term_key=? AND record_type='invoice' AND status='confirmed'", BigDecimal.class, contract, term)).max(BigDecimal.ZERO);
    }

    public static boolean confirmed(Map<String,Object> details, BigDecimal invoiced) {
        return confirmed(details,invoiced,null);
    }
    public static boolean confirmed(Map<String,Object> details, BigDecimal invoiced,BigDecimal bill) {
        if (!Boolean.TRUE.equals(details.get("accountingConfirmed"))) return false;
        if (!automatic(details)) return true;
        if(Set.of("statement","estimate").contains(String.valueOf(details.get("accountingBasisSource"))))return bill!=null&&details.get("accountingBasisAmount")!=null&&money(details.get("accountingBasisAmount")).compareTo(bill)==0;
        return "invoice".equals(details.get("accountingBasisSource")) && invoiced.signum()>0
                && money(details.get("accountingBasisAmount")).compareTo(invoiced)==0;
    }
    public static BigDecimal commissionBase(Map<String,Object> row,Map<String,Object> details){return money(details.containsKey("estimatedCommissionableAmount")?details.get("estimatedCommissionableAmount"):row.get("commissionableAmount"));}

    public static Map<String,Object> calculate(BigDecimal bill, BigDecimal invoiced, Map<String,Object> input) {
        String basis=String.valueOf(input.getOrDefault("commissionBasis","gross_margin"));
        if (!Set.of("gross_margin","service_fee").contains(basis)) throw new ApiException(400,"请选择毛利或服务费作为提成基数");
        if (input.get("directCostAmount")==null) throw new ApiException(400,"请填写公司直接成本");
        boolean feeProvided=input.get("serviceFeeAmount")!=null&&!input.get("serviceFeeAmount").toString().isBlank();
        if ("service_fee".equals(basis)&&!feeProvided) throw new ApiException(400,"按服务费提成时，请填写服务费／差价");
        BigDecimal cost=money(MonthlySettlementCalculator.nonnegative(input.get("directCostAmount"),"公司直接成本"));
        BigDecimal tax=money(MonthlySettlementCalculator.nonnegative(input.get("accountingTaxAmount"),"项目税费"));
        BigDecimal fee=feeProvided?money(MonthlySettlementCalculator.nonnegative(input.get("serviceFeeAmount"),"服务费／差价")):money(0);
        BigDecimal amount=bill;
        if (fee.compareTo(amount)>0) throw new ApiException(400,"服务费／差价不能超过本次核算基数");
        BigDecimal profit=amount.subtract(cost).subtract(tax);
        BigDecimal commission=("service_fee".equals(basis)?fee:profit).max(BigDecimal.ZERO);
        Map<String,Object> result=new LinkedHashMap<>();
        result.put("accountingVersion",3);
        result.put("accountingBasisAmount",amount);
        result.put("accountingBasisSource","statement");
        result.put("accountingTaxAmount",tax);
        result.put("commissionBasis",basis);
        result.put("serviceFeeProvided",feeProvided);
        result.put("serviceFeeAmount",fee);
        result.put("directCostAmount",cost);
        result.put("grossMargin",profit);
        result.put("estimatedCommissionableAmount",commission);
        result.put("commissionableAmount",commission);
        return result;
    }

    public static void decorate(Map<String,Object> row, Map<String,Object> details) {
        BigDecimal invoice=money(row.get("invoicedAmount"));
        boolean automatic=automatic(details), saved=Boolean.TRUE.equals(details.get("accountingConfirmed"));
        boolean confirmed=confirmed(details,invoice,money(row.get("amount")));
        boolean estimated=false;
        boolean stale=automatic&&saved&&!confirmed;
        row.put("accountingSaved",saved);
        row.put("savedAccountingBasisAmount",saved?money(details.getOrDefault("accountingBasisAmount",row.get("amount"))):null);
        row.put("savedGrossMargin",saved?row.get("grossMargin"):null);
        row.put("savedCommissionableAmount",saved?money(details.getOrDefault("estimatedCommissionableAmount",row.get("commissionableAmount"))):null);
        row.put("accountingVersion",automatic?details.get("accountingVersion"):1);
        row.put("accountingConfirmed",confirmed);
        row.put("accountingEstimated",estimated);
        row.put("accountingNeedsReview",stale);
        row.put("accountingBasisAmount",money(row.get("amount")));
        row.put("accountingBasisSource","statement");
        row.put("accountingTaxAmount",money(details.get("accountingTaxAmount")));
        row.put("commissionBasis",details.getOrDefault("commissionBasis","gross_margin"));
        row.put("serviceFeeProvided",!automatic||Boolean.TRUE.equals(details.get("serviceFeeProvided")));
        row.put("accountingStatus",confirmed?"已核定":stale?"核定资料待复核":"待核定");
        row.put("estimatedGrossMargin",saved?row.get("grossMargin"):null);
        row.put("estimatedCommissionableAmount",details.get("estimatedCommissionableAmount"));
        row.put("commissionableAmount",confirmed?commissionBase(row,details):money(0));
        if (!saved||stale) {
            row.put("grossMargin",null);
            if (!saved) {row.put("directCostAmount",null);row.put("serviceFeeAmount",null);}
        }
    }
}
