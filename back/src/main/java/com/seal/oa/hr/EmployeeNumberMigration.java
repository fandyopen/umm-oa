package com.seal.oa.hr;

import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.core.annotation.Order;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

@Component
@Order(2)
public class EmployeeNumberMigration implements ApplicationRunner {
    private final JdbcTemplate jdbc;
    private final EmployeeNumberGenerator numbers;

    public EmployeeNumberMigration(JdbcTemplate jdbc, EmployeeNumberGenerator numbers) {
        this.jdbc = jdbc;
        this.numbers = numbers;
    }

    @Override
    @Transactional
    public void run(ApplicationArguments args) {
        var employees = jdbc.query("SELECT user_id,employee_no FROM oa_hr_employee ORDER BY user_id",
                (rs, rowNum) -> new EmployeeIdentity(rs.getLong("user_id"), rs.getString("employee_no")));
        for (var employee : employees) {
            String current = employee.employeeNo();
            if (numbers.valid(current)) continue;
            jdbc.update("UPDATE oa_hr_employee SET employee_no=?,revision=revision+1,update_time=CURRENT_TIMESTAMP WHERE user_id=?",
                    numbers.next(), employee.userId());
        }
    }

    private record EmployeeIdentity(long userId, String employeeNo) {}
}
