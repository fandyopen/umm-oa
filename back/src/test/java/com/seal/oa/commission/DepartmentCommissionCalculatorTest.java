package com.seal.oa.commission;
import org.junit.jupiter.api.Test;
import java.math.*;
import java.util.*;
import static org.junit.jupiter.api.Assertions.*;
import static com.seal.oa.commission.CommissionService.*;
class DepartmentCommissionCalculatorTest {
    Map<String,Object> options(){return Map.of("cooperationStart","2026-01","pmCoefficient",45);}
    Map<String,Object> calculate(String template,Map<String,Object> costs,String month){return DepartmentCommissionCalculator.calculate(new BigDecimal("10000"),costs,DepartmentCommissionCalculator.defaults(template),options(),month);}
    @Test void transferHeadcountBoundariesAndReserveDoNotRedistributeLiabilities(){
        var config=DepartmentCommissionCalculator.defaults("transfer");
        var a=calculate("transfer",Map.of("operationRate",0,"headcount",99,"taxRebateEligible",true,"formalHandover",true),"2026-01");
        assertEquals(new BigDecimal("210.00"),money(((Map<?,?>)a.get("due")).get("commercial")));
        var b=calculate("transfer",Map.of("operationRate",0,"headcount",100,"taxRebateEligible",true,"formalHandover",true),"2026-01");
        assertEquals(new BigDecimal("350.00"),money(((Map<?,?>)b.get("due")).get("commercial")));assertEquals(new BigDecimal("66.50"),money(((Map<?,?>)b.get("due")).get("backoffice")));assertEquals(new BigDecimal("6583.50"),b.get("residual"));
    }
    @Test void renewalUsesCooperationAnniversariesAndSixtyPercentFloor(){
        assertEquals(new BigDecimal("3000.00"),money(((Map<?,?>)calculate("transfer",Map.of("operationRate",0),"2026-12").get("due")).get("development")));
        assertEquals(new BigDecimal("2400.00"),money(((Map<?,?>)calculate("transfer",Map.of("operationRate",0),"2027-01").get("due")).get("development")));
        assertEquals(new BigDecimal("1800.00"),money(((Map<?,?>)calculate("transfer",Map.of("operationRate",0),"2030-01").get("due")).get("development")));
    }
    @Test void lossesRemainNegativeWhileDepartmentBudgetsAreZero(){var r=calculate("position",Map.of("wages",11000,"operationRate",25),"2026-01");assertEquals(new BigDecimal("-1000.00"),r.get("grossMargin"));assertEquals(false,r.get("qualified"));}
    @Test void companyCostIsDeductedOnceAndRebateRequiresAnExplicitInput(){var r=calculate("transfer",Map.of("wages",8000,"tax",100,"insurance",100,"rebate",200),"2026-01");assertEquals(new BigDecimal("1600.00"),r.get("grossMargin"));assertEquals(new BigDecimal("400.00"),r.get("operationCost"));}
    @Test void progressiveHasContinuousCentBoundariesAndNoWholeBaseJump(){
        var tiers=(List<Map<String,Object>>)DepartmentCommissionCalculator.defaults("transfer").get("supervisorTiers");
        assertEquals(new BigDecimal("0.00"),DepartmentCommissionCalculator.progressive(new BigDecimal("1000"),tiers));
        assertEquals(new BigDecimal("3700.00"),DepartmentCommissionCalculator.progressive(new BigDecimal("50000"),tiers));
        var before=DepartmentCommissionCalculator.progressive(new BigDecimal("44999.99"),tiers);var after=DepartmentCommissionCalculator.progressive(new BigDecimal("45000.01"),tiers);assertTrue(after.subtract(before).compareTo(new BigDecimal("0.01"))<=0);
    }
    @Test void invalidRatesAndOverlappingTiersAreRejected(){var config=DepartmentCommissionCalculator.defaults("transfer");config.put("salesRate",101);assertThrows(com.seal.oa.common.ApiException.class,()->DepartmentCommissionCalculator.normalize(config));config.put("salesRate",30);config.put("supervisorTiers",List.of(Map.of("from",1000,"rate",5),Map.of("from",1000,"rate",10)));assertThrows(com.seal.oa.common.ApiException.class,()->DepartmentCommissionCalculator.normalize(config));}
}
