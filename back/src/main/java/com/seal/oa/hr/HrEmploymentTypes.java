package com.seal.oa.hr;

import com.seal.oa.common.ApiException;
import com.seal.oa.system.BusinessDictionary;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;

import java.util.List;
import java.util.Map;

@Service
public class HrEmploymentTypes {
    private final JdbcTemplate jdbc;

    public HrEmploymentTypes(JdbcTemplate jdbc) { this.jdbc = jdbc; }

    public List<Map<String, String>> options() {
        return jdbc.query("SELECT dict_value,dict_label FROM sys_dict_data WHERE dict_type=? AND status='0' ORDER BY dict_sort,dict_code",
                (rs, row) -> Map.of("value", rs.getString("dict_value"), "label", rs.getString("dict_label")),
                BusinessDictionary.HR_EMPLOYMENT);
    }

    public String normalize(Object value, Object previous) {
        String text = HrData.text(value);
        if (text.isEmpty()) return "";
        var rows = jdbc.queryForList("SELECT dict_value FROM sys_dict_data WHERE dict_type=? AND status='0' AND (dict_value=? OR dict_label=?) ORDER BY CASE WHEN dict_value=? THEN 0 ELSE 1 END LIMIT 1",
                BusinessDictionary.HR_EMPLOYMENT, text, text, text);
        if (!rows.isEmpty()) return String.valueOf(rows.get(0).get("dict_value"));
        if (text.equals(HrData.text(previous))) return text;
        throw new ApiException(400, "用工类型无效，请选择系统字典中启用的用工类型；历史值需核对后重新选择");
    }

    public String label(Object value) {
        String text = HrData.text(value);
        if (text.isEmpty()) return text;
        var rows = jdbc.queryForList("SELECT dict_label FROM sys_dict_data WHERE dict_type=? AND dict_value=? LIMIT 1",
                BusinessDictionary.HR_EMPLOYMENT, text);
        return rows.isEmpty() ? text : String.valueOf(rows.get(0).get("dict_label"));
    }

    public boolean legacy(Object value) {
        String text = HrData.text(value);
        return !text.isEmpty() && jdbc.queryForObject("SELECT COUNT(*) FROM sys_dict_data WHERE dict_type=? AND dict_value=?",
                Integer.class, BusinessDictionary.HR_EMPLOYMENT, text) == 0;
    }

    public void describe(Map<String, Object> employee) {
        Object value = employee.get("employmentType");
        employee.put("employmentTypeName", label(value));
        employee.put("employmentTypeLegacy", legacy(value));
    }
}
