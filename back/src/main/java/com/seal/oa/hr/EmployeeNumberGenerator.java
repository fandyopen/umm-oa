package com.seal.oa.hr;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

import java.security.SecureRandom;
import java.util.Locale;

@Component
public class EmployeeNumberGenerator {
    private static final SecureRandom RANDOM = new SecureRandom();
    private final JdbcTemplate jdbc;

    public EmployeeNumberGenerator(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    public synchronized String next() {
        for (int attempt = 0; attempt < 100; attempt++) {
            String candidate = String.format(Locale.ROOT, "UMM%06d", RANDOM.nextInt(1_000_000));
            Long count = jdbc.queryForObject(
                    "SELECT COUNT(*) FROM oa_hr_employee WHERE employee_no=?",
                    Long.class,
                    candidate);
            if (count != null && count == 0L) return candidate;
        }
        throw new IllegalStateException("无法生成唯一员工编号，请重试");
    }

    public boolean valid(String value) {
        return value != null && value.matches("UMM[0-9]{6}");
    }
}
