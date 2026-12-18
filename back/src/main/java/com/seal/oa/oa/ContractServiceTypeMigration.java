package com.seal.oa.oa;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.core.annotation.Order;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

import java.util.Map;

@Component
@Order(2)
public class ContractServiceTypeMigration implements ApplicationRunner {
    private final JdbcTemplate jdbc;
    private final ObjectMapper mapper;

    public ContractServiceTypeMigration(JdbcTemplate jdbc, ObjectMapper mapper) {
        this.jdbc = jdbc;
        this.mapper = mapper;
    }

    @Override
    @Transactional
    public void run(ApplicationArguments args) {
        if (jdbc.queryForObject("SELECT COUNT(*) FROM sys_dict_type WHERE dict_type=?", Integer.class,
                ContractServiceType.DICT_TYPE) == 0) {
            jdbc.update("INSERT INTO sys_dict_type(dict_name,dict_type,status,remark) VALUES(?,?,'0',?)",
                    "合同服务类型", ContractServiceType.DICT_TYPE, "合同数据按稳定编码保存，标签可调整");
        }
        ContractServiceType.defaults().forEach(this::ensureOption);
        ContractServiceType.defaults().forEach((code, label) -> {
            jdbc.update("UPDATE oa_crm_contract SET service_type=? WHERE service_type=?", code, label);
            migrateSnapshots(label, code);
        });
    }

    private void ensureOption(String code, String label) {
        if (jdbc.queryForObject("SELECT COUNT(*) FROM sys_dict_data WHERE dict_type=? AND dict_value=?",
                Integer.class, ContractServiceType.DICT_TYPE, code) == 0) {
            jdbc.update("INSERT INTO sys_dict_data(dict_sort,dict_label,dict_value,dict_type,css_class,list_class,is_default,status) VALUES(?,?,?,?,?,'default','N','0')",
                    sort(code), label, code, ContractServiceType.DICT_TYPE, "");
        }
    }

    private int sort(String code) {
        return switch (code) {
            case ContractServiceType.FULL_RISK_TRANSFER -> 1;
            case ContractServiceType.PARTIAL_RISK_TRANSFER -> 2;
            case ContractServiceType.PARTIAL_RISK_DISPATCH -> 3;
            case ContractServiceType.FULL_RISK_DISPATCH -> 4;
            case ContractServiceType.PAYROLL_ONLY -> 5;
            case ContractServiceType.SOCIAL_INSURANCE_ONLY -> 6;
            case ContractServiceType.PAYROLL_AND_SOCIAL -> 7;
            case ContractServiceType.LABOR_OUTSOURCING -> 8;
            case ContractServiceType.POSITION_OUTSOURCING -> 9;
            case ContractServiceType.BUSINESS_OUTSOURCING -> 10;
            case ContractServiceType.LABOR_DISPATCH -> 11;
            case ContractServiceType.FLEXIBLE_EMPLOYMENT -> 12;
            case ContractServiceType.RECRUITMENT_OUTSOURCING -> 13;
            default -> 14;
        };
    }

    private void migrateSnapshots(String label, String code) {
        for (var row : jdbc.queryForList("SELECT id,snapshot_json FROM oa_crm_contract_version")) {
            String source = String.valueOf(row.get("snapshot_json"));
            try {
                Map<String, Object> snapshot = mapper.readValue(source, new TypeReference<>() {});
                if (!label.equals(snapshot.get("serviceType"))) continue;
                snapshot.put("serviceType", code);
                jdbc.update("UPDATE oa_crm_contract_version SET snapshot_json=? WHERE id=?", mapper.writeValueAsString(snapshot), row.get("id"));
            } catch (Exception ex) {
                throw new IllegalStateException("合同版本服务类型迁移失败，版本记录ID=" + row.get("id"), ex);
            }
        }
    }
}
