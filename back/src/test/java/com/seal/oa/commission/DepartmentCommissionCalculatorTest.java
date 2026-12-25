package com.seal.oa.commission;
import org.junit.jupiter.api.Test;
import java.math.*;
import java.util.*;
import static org.junit.jupiter.api.Assertions.*;
import static com.seal.oa.commission.CommissionService.*;
class DepartmentCommissionCalculatorTest {
    @Test void netProfitUsesTheExactDepartmentSetForEachStableFormula(){
        var due=Map.<String,Object>of("development",3000,"commercial",500,"pm",1500,"backoffice",100);
        assertEquals(new BigDecimal("6400.00"),ProjectNetProfitFormula.calculate("transfer",10000,due).get("projectNetProfit"));
        assertEquals(new BigDecimal("5400.00"),ProjectNetProfitFormula.calculate("position",10000,due).get("projectNetProfit"));
        assertEquals(new BigDecimal("5500.00"),ProjectNetProfitFormula.calculate("recruitment",10000,due).get("projectNetProfit"));
        assertEquals(new BigDecimal("-100.00"),ProjectNetProfitFormula.calculate("transfer",-100,Map.of()).get("projectNetProfit"));
        assertEquals("transfer",ProjectNetProfitFormula.type(Map.of("code","transfer_monthly","name","任意改名","config",Map.of())));
        assertEquals("recruitment",ProjectNetProfitFormula.type(Map.of("code","transfer_monthly","config",Map.of("netProfitType","recruitment"))));
        assertThrows(com.seal.oa.common.ApiException.class,()->DepartmentCommissionCalculator.validateFourRates(Map.of("netProfitType","recruitment","commercialRate",5)));
        assertThrows(com.seal.oa.common.ApiException.class,()->DepartmentCommissionCalculator.validateFourRates(Map.of("netProfitType","unsupported")));
    }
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
    @Test void simpleRatesShareOneProfitBaseAndIgnoreAllHistoricalMultipliers(){
        var config=new LinkedHashMap<String,Object>(DepartmentCommissionCalculator.fourRates(Map.of("salesRate",30,"pmRate",15,"commercialRate",5,"backofficeRate",1)));
        config.put("operationRate",99);config.put("riskRate",90);config.put("renewalReduction",99);config.put("quarterEnabled",true);
        var r=DepartmentCommissionCalculator.calculate(new BigDecimal("10000"),Map.of("wages",2000,"tax",500,"operationRate",90,"rebate",10000,"headcount",0,"formalHandover",false,"taxRebateEligible",true),config,Map.of("cooperationStart","2000-01","pmCoefficient",1),"2026-12");
        assertEquals(new BigDecimal("7500.00"),r.get("grossMargin"));var due=(Map<?,?>)r.get("due");
        assertEquals(new BigDecimal("2250.00"),due.get("development"));assertEquals(new BigDecimal("1125.00"),due.get("pm"));assertEquals(new BigDecimal("375.00"),due.get("commercial"));assertEquals(new BigDecimal("75.00"),due.get("backoffice"));assertEquals(0,r.get("riskRate"));
    }
    @Test void simpleRatesValidateCombinedBudgetAndNeverRoundBeyondProfit(){
        assertThrows(com.seal.oa.common.ApiException.class,()->DepartmentCommissionCalculator.validateFourRates(Map.of("salesRate",80,"pmRate",30)));
        var c=DepartmentCommissionCalculator.fourRates(Map.of("salesRate",25,"pmRate",25,"commercialRate",25,"backofficeRate",25));
        var r=DepartmentCommissionCalculator.calculate(new BigDecimal("0.02"),Map.of(),c,Map.of(),"2026-12");
        var due=(Map<String,Object>)r.get("due");assertTrue(due.values().stream().map(CommissionService::decimal).reduce(BigDecimal.ZERO,BigDecimal::add).compareTo(new BigDecimal("0.02"))<=0);
        var loss=DepartmentCommissionCalculator.calculate(new BigDecimal("10"),Map.of("wages",11),c,Map.of(),"2026-12");assertEquals(false,loss.get("qualified"));assertEquals(new BigDecimal("0.00"),money(((Map<?,?>)loss.get("due")).get("development")));
    }
}
