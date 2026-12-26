package com.seal.oa.system;

/** Company-direct membership is represented by a null department, never a synthetic department row. */
public final class CompanyDirectMembership {
    public static final String LABEL = "公司直属";
    private CompanyDirectMembership() {}
    public static boolean isLabel(Object value) {
        return java.util.Set.of(LABEL,"公司直属成员","公司直属人员","公司直属员工","无部门").contains(text(value));
    }
    public static boolean requested(Object value) {
        return Boolean.TRUE.equals(value)||"true".equalsIgnoreCase(text(value));
    }
    private static String text(Object value) { return value==null?"":String.valueOf(value).trim(); }
}
