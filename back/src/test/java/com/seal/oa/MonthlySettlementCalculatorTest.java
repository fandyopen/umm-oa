package com.seal.oa;

import com.seal.oa.oa.MonthlySettlementCalculator;
import com.seal.oa.common.ApiException;
import org.junit.jupiter.api.Test;
import java.math.BigDecimal;
import java.util.List;
import java.util.Map;
import static org.junit.jupiter.api.Assertions.*;

class MonthlySettlementCalculatorTest {
    @Test void wageAgencyBillUsesTheAgreedBaseAndRoundsTheTotalFeeOnce() {
        var result=MonthlySettlementCalculator.calculate("payroll_service_fee_percentage",Map.of("lines",List.of(Map.of("name","代发工资","baseAmount","66978.33","payableAmount","66978.33"))),Map.of("serviceFeePercent",1));
        assertEquals(new BigDecimal("669.78"),result.get("serviceFeeAmount"));
        assertEquals(new BigDecimal("67648.11"),result.get("amount"));
        assertEquals(new BigDecimal("66978.33"),result.get("directCostAmount"));
        assertEquals(new BigDecimal("669.78"),result.get("grossMargin"));
    }
    @Test void aggregatedHoursAreNotMultipliedByHeadcountAgain() {
        var result=MonthlySettlementCalculator.calculate("unit_price_quantity",Map.of("lines",List.of(Map.of("quantity",742,"unitPrice",35,"headcount",10),Map.of("quantity",673,"unitPrice",35),Map.of("quantity",168,"unitPrice",35))),Map.of());
        assertEquals(new BigDecimal("55405.00"),result.get("amount"));
    }
    @Test void explicitAdditionalChargeIsNotInferredToBeATaxRateAndTaxExpenseReducesMargin() {
        var result=MonthlySettlementCalculator.calculate("person_acceptance_amount",Map.of("lines",List.of(Map.of("name","验收人员","amount",2000,"passThroughAmount",1800,"directCostAmount",50)),"additionalAmount",60,"taxAmount",40),Map.of());
        assertEquals(new BigDecimal("2060.00"),result.get("amount"));
        assertEquals(new BigDecimal("260.00"),result.get("serviceFeeAmount"));
        assertEquals(new BigDecimal("170.00"),result.get("grossMargin"));
    }
    @Test void payrollFeeBaseCanDifferFromTheActualPassThroughAmount() {
        var result=MonthlySettlementCalculator.calculate("payroll_service_fee_percentage",Map.of("lines",List.of(Map.of("baseAmount",10000,"payableAmount",8000)),"additionalAmount",20),Map.of("serviceFeePercent",1));
        assertEquals(new BigDecimal("8120.00"),result.get("amount"));
        assertEquals(new BigDecimal("120.00"),result.get("grossMargin"));
    }
    @Test void malformedNegativeAndOverPrecisionInputsAreRejected() {
        for(Object quantity:List.of(-1,"1.001","not-a-number")) assertThrows(ApiException.class,()->MonthlySettlementCalculator.calculate("unit_price_quantity",Map.of("lines",List.of(Map.of("quantity",quantity,"unitPrice",35))),Map.of()));
        assertThrows(ApiException.class,()->MonthlySettlementCalculator.calculate("unit_price_quantity",Map.of("lines",List.of()),Map.of()));
        assertThrows(ApiException.class,()->MonthlySettlementCalculator.calculate("unknown",Map.of("lines",List.of(Map.of())),Map.of()));
    }
}
