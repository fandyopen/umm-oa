package com.seal.oa;
import com.seal.oa.oa.*;
import com.seal.oa.common.ApiException;
import org.junit.jupiter.api.Test;
import java.math.BigDecimal;
import java.util.*;
import static org.junit.jupiter.api.Assertions.*;
class EmployeeCostCalculatorTest {
    @Test void companyAssumedTaxNeverReducesEmployeeNetAndNeverIncreasesCustomerCharge(){
        var detail=new LinkedHashMap<String,Object>(Map.of("employeeCostVersion",2,"billQuoteVersion",2,"financePayrollVersion",1,"lines",List.of(Map.of("lineId","A","quantity",1,"unitPrice",167)),"payrollRows",List.of(Map.of("phone","13800000001","billingLineId","A","grossPay",5000,"incomeTax",100))));
        var config=Map.<String,Object>of("serviceFeeRule","Fee1","managementFeeUnit","m","payrollService",true);
        var employee=MonthlySettlementCalculator.calculate("unit_price_quantity",detail,config);assertEquals(new BigDecimal("4900.00"),employee.get("wageCostAmount"));assertEquals(new BigDecimal("5000.00"),employee.get("directCostAmount"));
        detail.put("companyBearsIncomeTax",true);var company=MonthlySettlementCalculator.calculate("unit_price_quantity",detail,config);
        assertEquals(new BigDecimal("5000.00"),company.get("wageCostAmount"));assertEquals(new BigDecimal("5100.00"),company.get("directCostAmount"));assertEquals(new BigDecimal("0.00"),company.get("employeeIncomeTaxAmount"));assertEquals(new BigDecimal("100.00"),company.get("companyIncomeTaxAmount"));assertEquals(new BigDecimal("67.00"),company.get("grossMargin"));assertEquals(employee.get("amount"),company.get("amount"));
        var row=EmployeeCostCalculator.records(EmployeeCostCalculator.normalize(detail,config).get("payrollRows")).get(0);assertEquals(true,row.get("companyBearsIncomeTax"));assertEquals(new BigDecimal("5100.00"),row.get("laborCost"));
        detail.put("companyBearsIncomeTax",false);assertEquals(employee,MonthlySettlementCalculator.calculate("unit_price_quantity",detail,config));
    }
    @Test void wageBillingAddsGrossWagesOnceAndPersonalTaxNeverChangesCustomerTotal(){
        var d=new LinkedHashMap<>(details());d.put("billQuoteVersion",2);d.put("payrollBillingMode","separate");
        d.put("lines",List.of(Map.of("lineId","A","quantity",1,"unitPrice",167,"otherFees",20)));
        var person=EmployeeCostCalculator.projectInput(wage());d.put("payrollRows",List.of(person));
        assertEquals(100,((Number)person.get("incomeTax")).intValue());assertEquals(0,((Number)person.get("employeeSocial")).intValue());
        var result=MonthlySettlementCalculator.calculate("unit_price_quantity",d,config("separate"));
        assertEquals(new BigDecimal("6187.00"),result.get("amount"));assertEquals(new BigDecimal("167.00"),result.get("commissionableAmount"));
        person.put("incomeTax",250);assertEquals(result.get("amount"),MonthlySettlementCalculator.calculateBill("unit_price_quantity",d,config("separate")).get("amount"));
        person.remove("incomeTax");assertEquals(0,((BigDecimal)EmployeeCostCalculator.employee(person).get("incomeTax")).signum());
        var disabled=new LinkedHashMap<>(config("separate"));disabled.put("payrollService",false);d.put("payrollRows",List.of());assertEquals(new BigDecimal("187.00"),MonthlySettlementCalculator.calculateBill("unit_price_quantity",d,disabled).get("amount"));
    }
    Map<String,Object> wage(){return new LinkedHashMap<>(Map.of("phone","13800000001","billingLineId","A","grossPay",6000,"employeeSocial",600,"employeeFund",300,"incomeTax",100,"employerSocial",1200,"employerFund",300,"commercialInsurance",50));}
    Map<String,Object> config(String mode){return Map.of("serviceFeeRule","Fee1","managementFeeUnit","h","pricingMode",mode,"payrollService",true,"socialInsuranceService",true,"housingFundService",true,"commercialInsuranceService",true);}
    Map<String,Object> details(){return Map.of("employeeCostVersion",2,"lines",List.of(Map.of("lineId","A","name","跟车员","quantity",1583,"unitPrice",35,"payrollAmount",999999)),"payrollRows",List.of(wage()),"taxAmount",6);}
    @Test void personalDeductionsAreIncludedInGrossAndNeverAddedToCostAgain(){var row=EmployeeCostCalculator.employee(wage());assertEquals(new BigDecimal("5000.00"),row.get("payrollAmount"));assertEquals(new BigDecimal("7550.00"),row.get("laborCost"));}
    @Test void bundledPriceDoesNotAddWagesAndInsuranceAgain(){var result=MonthlySettlementCalculator.calculate("unit_price_quantity",details(),config("bundled"));assertEquals(new BigDecimal("55405.00"),result.get("amount"));assertEquals(new BigDecimal("7550.00"),result.get("directCostAmount"));assertEquals(new BigDecimal("47849.00"),result.get("grossMargin"));}
    @Test void managementAndActualPassThroughRemainSeparateAndIgnoreForgedTotals(){var result=MonthlySettlementCalculator.calculate("unit_price_quantity",details(),config("separate"));assertEquals(new BigDecimal("62955.00"),result.get("amount"));assertEquals(new BigDecimal("7550.00"),result.get("directCostAmount"));}
    @Test void missingPositionDuplicatePhonesAndExcessDeductionsAreRejected(){var d=new LinkedHashMap<>(details());var w=wage();w.put("billingLineId","missing");d.put("payrollRows",List.of(w));assertThrows(ApiException.class,()->EmployeeCostCalculator.normalize(d,config("bundled")));d.put("payrollRows",List.of(wage(),wage()));assertThrows(ApiException.class,()->EmployeeCostCalculator.normalize(d,config("bundled")));w=wage();w.put("incomeTax",7000);var invalid=w;assertThrows(ApiException.class,()->EmployeeCostCalculator.employee(invalid));}
    @Test void uncheckedServicesDoNotContributeAmountsToTheBillOrDownstreamEstimates(){var c=new LinkedHashMap<>(config("separate"));c.put("socialInsuranceService",false);var result=MonthlySettlementCalculator.calculate("unit_price_quantity",details(),c);assertEquals(new BigDecimal("61755.00"),result.get("amount"));assertEquals(new BigDecimal("6350.00"),result.get("directCostAmount"));}
    @Test void manuallyConfirmedServiceFeeOverridesAutomaticMultiplicationWithoutChangingQuantityOrPrice(){var d=new LinkedHashMap<>(details());var line=new LinkedHashMap<String,Object>(Map.of("lineId","A","name","跟车员","quantity",1583,"unitPrice",35,"serviceFeeTotal",55000));d.put("lines",List.of(line));assertEquals(new BigDecimal("55000.00"),MonthlySettlementCalculator.calculateBill("unit_price_quantity",d,config("bundled")).get("amount"));line.put("serviceFeeTotal",null);assertEquals(new BigDecimal("55405.00"),MonthlySettlementCalculator.calculateBill("unit_price_quantity",d,config("bundled")).get("amount"));line.put("serviceFeeTotal",-1);assertThrows(ApiException.class,()->MonthlySettlementCalculator.calculateBill("unit_price_quantity",d,config("bundled")));}
    @Test void aBundledProjectMayLoseMoneyWithoutChangingItsContractPrice(){var d=new LinkedHashMap<>(details());d.put("lines",List.of(Map.of("lineId","A","quantity",1,"unitPrice",35)));var result=MonthlySettlementCalculator.calculate("unit_price_quantity",d,config("bundled"));assertEquals(new BigDecimal("35.00"),result.get("amount"));assertEquals(new BigDecimal("0.00"),result.get("commissionableAmount"));assertEquals(new BigDecimal("-7521.00"),result.get("grossMargin"));}
    @Test void unifiedBillAddsPayrollAndExplicitExtrasAndHonorsFeeTotals(){
        var d=new LinkedHashMap<>(details());d.put("billQuoteVersion",2);
        var line=new LinkedHashMap<String,Object>(Map.of("lineId","A","quantity",1583,"unitPrice",35,"otherFees",100));d.put("lines",List.of(line));
        for(String mode:List.of("bundled","separate"))assertEquals(new BigDecimal("61505.00"),MonthlySettlementCalculator.calculateBill("unit_price_quantity",d,config(mode)).get("amount"));
        line.put("serviceFeeTotal",55000);assertEquals(new BigDecimal("61000.00"),MonthlySettlementCalculator.calculateBill("unit_price_quantity",d,config("separate")).get("amount"));
        line.put("serviceFeeTotal",null);assertEquals(new BigDecimal("61505.00"),MonthlySettlementCalculator.calculateBill("unit_price_quantity",d,config("separate")).get("amount"));
        line.put("otherFees",-1);assertThrows(ApiException.class,()->MonthlySettlementCalculator.calculateBill("unit_price_quantity",d,config("separate")));
    }
    @Test void unifiedBillAllowsAnEmployeePositionWithoutCreatingACustomerFeeLine(){
        var d=new LinkedHashMap<>(details());d.put("billQuoteVersion",2);var person=wage();person.remove("billingLineId");person.put("positionName","临时服务岗位");d.put("payrollRows",List.of(person));
        var result=MonthlySettlementCalculator.calculate("unit_price_quantity",d,config("separate"));assertEquals(new BigDecimal("61405.00"),result.get("amount"));assertEquals(new BigDecimal("7550.00"),result.get("directCostAmount"));
        person.put("billingLineId","deleted");assertThrows(ApiException.class,()->MonthlySettlementCalculator.calculateBill("unit_price_quantity",d,config("separate")));
    }
}
