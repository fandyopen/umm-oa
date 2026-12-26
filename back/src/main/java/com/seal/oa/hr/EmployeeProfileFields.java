package com.seal.oa.hr;

import java.util.*;

/** Shared protection for employee forms, imports and roster exports. */
public final class EmployeeProfileFields {
    private EmployeeProfileFields() {}
    public static final String MASK = "***";
    public static final List<String> SALARY = List.of("accountName", "bankName", "bankAccount",
            "socialInsurance", "housingFund", "contractStart", "contractEnd", "baseAmount",
            "allowance", "salaryDescription");

    public static Map<String, Object> withoutMasks(Map<?, ?> input) {
        var result = new LinkedHashMap<String, Object>();
        input.forEach((key, value) -> {
            String name = String.valueOf(key);
            if (!SALARY.contains(name) || !MASK.equals(String.valueOf(value).trim())) result.put(name, value);
        });
        return result;
    }

    public static void mask(Map<String, Object> row) {
        SALARY.forEach(key -> row.put(key, MASK));
        row.remove("importedBaseAmount");
        row.remove("importedAllowance");
    }
}
