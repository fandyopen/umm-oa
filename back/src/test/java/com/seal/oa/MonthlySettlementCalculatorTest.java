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

    @Test void serviceBreakdownExcludesPassThroughFundsFromTheAutomaticCommissionBasis() {
        var config=Map.<String,Object>of("payrollService",true,"socialInsuranceService",true,"housingFundService",true,"commercialInsuranceService",true);
        var result=MonthlySettlementCalculator.calculate("unit_price_quantity",Map.of("lines",List.of(Map.of("quantity",100,"unitPrice",20,"payrollAmount",1000,"socialInsuranceAmount",100,"housingFundAmount",50,"commercialInsuranceAmount",20,"directCostAmount",100)),"taxAmount",20),config);
        assertEquals(new BigDecimal("2000.00"),result.get("amount"));
        assertEquals(new BigDecimal("830.00"),result.get("commissionableAmount"));
        assertEquals(new BigDecimal("1270.00"),result.get("directCostAmount"));
        assertEquals(new BigDecimal("710.00"),result.get("grossMargin"));
    }

    @Test void disabledServicesAndUnsplitLegacyAmountsCannotBypassSignedServiceScope() {
        var config=Map.<String,Object>of("payrollService",false,"socialInsuranceService",true,"housingFundService",false,"commercialInsuranceService",false);
        for(String field:List.of("payrollAmount","housingFundAmount","commercialInsuranceAmount","passThroughAmount")) {
            var line=new java.util.LinkedHashMap<String,Object>(Map.of("quantity",45,"unitPrice",10));line.put(field,100);
            assertThrows(ApiException.class,()->MonthlySettlementCalculator.calculate("unit_price_quantity",Map.of("lines",List.of(line)),config));
        }
        var allowed=MonthlySettlementCalculator.calculate("unit_price_quantity",Map.of("lines",List.of(Map.of("quantity",45,"unitPrice",10,"socialInsuranceAmount",100))),config);
        assertEquals(new BigDecimal("350.00"),allowed.get("commissionableAmount"));
    }

    @Test void payrollTemplateAddsAllowedPassThroughFeesAndStillUsesTheAgreedPercentage() {
        var result=MonthlySettlementCalculator.calculate("payroll_service_fee_percentage",Map.of("lines",List.of(Map.of("baseAmount",10000,"payrollAmount",8000,"socialInsuranceAmount",1000))),Map.of("payrollService",true,"socialInsuranceService",true,"serviceFeePercent",1));
        assertEquals(new BigDecimal("9100.00"),result.get("amount"));
        assertEquals(new BigDecimal("100.00"),result.get("commissionableAmount"));
    }

    @Test void invalidPassThroughIsRejectedWhileAnActualLossRemainsVisible() {
        var config=Map.<String,Object>of("payrollService",true);
        assertThrows(ApiException.class,()->MonthlySettlementCalculator.calculate("unit_price_quantity",Map.of("lines",List.of(Map.of("quantity",45,"unitPrice",10,"payrollAmount",1000))),config));
        var loss=MonthlySettlementCalculator.calculate("unit_price_quantity",Map.of("lines",List.of(Map.of("quantity",45,"unitPrice",10,"directCostAmount",1000))),config);
        assertEquals(new BigDecimal("450.00"),loss.get("commissionableAmount"));
        assertEquals(new BigDecimal("-550.00"),loss.get("grossMargin"));
    }

    @Test void dictionaryRulesCalculateManagementPercentageAndCombinedFeesAcrossTemplates() {
        var details=Map.<String,Object>of("lines",List.of(Map.of("name","服务员","quantity",45,"unitPrice",10,"baseAmount",1000,"payrollAmount",1000)),"additionalAmount",20);
        for(String template:MonthlySettlementCalculator.TEMPLATES) {
            var combined=MonthlySettlementCalculator.calculate(template,details,Map.of("serviceFeeRule","Fee6","managementFeeUnit","h","serviceFeePercent",2,"payrollService",true));
            assertEquals(new BigDecimal("470.00"),combined.get("serviceFeeAmount"));
            assertEquals(new BigDecimal("1490.00"),combined.get("amount"));
            assertEquals(new BigDecimal("470.00"),combined.get("commissionableAmount"));
        }
        for(String unit:List.of("m","t","h","c")) {
            var management=MonthlySettlementCalculator.calculate("payroll_service_fee_percentage",Map.of("lines",List.of(Map.of("quantity",45,"unitPrice",10,"payrollAmount",1000))),Map.of("serviceFeeRule","Fee1","managementFeeUnit",unit,"payrollService",true));
            assertEquals(new BigDecimal("1450.00"),management.get("amount"));
        }
        var percentage=MonthlySettlementCalculator.calculate("unit_price_quantity",Map.of("lines",List.of(Map.of("baseAmount",1000,"payrollAmount",1000))),Map.of("serviceFeeRule","Fee5","serviceFeePercent",2,"payrollService",true));
        assertEquals(new BigDecimal("1020.00"),percentage.get("amount"));
        assertEquals(new BigDecimal("20.00"),percentage.get("commissionableAmount"));
        assertThrows(ApiException.class,()->MonthlySettlementCalculator.calculate("unit_price_quantity",details,Map.of("serviceFeeRule","Fee6","serviceFeePercent",2,"payrollService",true)));
    }

    @Test void fixedServiceFeeKeepsPassThroughSeparateAndSupportsHistoricalAcceptanceAmounts() {
        var config=Map.<String,Object>of("serviceFeeRule","Fee7","payrollService",true);
        var current=MonthlySettlementCalculator.calculate("person_acceptance_amount",Map.of("lines",List.of(Map.of("fixedFeeAmount",125,"payrollAmount",600))),config);
        var historical=MonthlySettlementCalculator.calculate("person_acceptance_amount",Map.of("lines",List.of(Map.of("amount",725,"payrollAmount",600))),config);
        assertEquals(new BigDecimal("725.00"),current.get("amount"));
        assertEquals(current,historical);
        assertEquals(new BigDecimal("125.00"),current.get("commissionableAmount"));
    }
}
