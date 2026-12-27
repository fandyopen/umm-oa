package com.seal.oa.system;

import com.seal.oa.common.ApiResult;
import com.seal.oa.common.JdbcMaps;
import com.seal.oa.web.RequiresModuleAction;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.util.StringUtils;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;
import java.util.Map;

@RestController
public class MetadataController {

    private final JdbcTemplate jdbc;
    private final ContractServiceDictionaryService contractDictionary;
    private final com.seal.oa.commission.CommissionDictionary commissionDictionary;

    public MetadataController(JdbcTemplate jdbc,ContractServiceDictionaryService contractDictionary,com.seal.oa.commission.CommissionDictionary commissionDictionary) {
        this.jdbc = jdbc;
        this.contractDictionary=contractDictionary;this.commissionDictionary=commissionDictionary;
    }

    @GetMapping("/system/dict/data/type/{dictType}")
    public Map<String, Object> dictionaryValues(@PathVariable String dictType) {
        List<Map<String, Object>> rows = JdbcMaps.camelCase(jdbc.queryForList("""
                SELECT dict_code, dict_sort, dict_label, dict_value, dict_type,
                       css_class, list_class, is_default, status
                FROM sys_dict_data
                WHERE dict_type = ? AND status = '0'
                ORDER BY dict_sort
                """, dictType));
        return ApiResult.ok(rows);
    }

    @GetMapping("/system/dict/data/list")
    @RequiresModuleAction(moduleId = 340314L)
    public Map<String, Object> dictionaryData(@RequestParam Map<String, String> query) {
        String where = "WHERE 1 = 1";
        List<Object> args = new java.util.ArrayList<>();
        if (StringUtils.hasText(query.get("dictType"))) {
            where += " AND dict_type = ?";
            args.add(query.get("dictType"));
        }
        if (StringUtils.hasText(query.get("dictLabel"))) {
            where += " AND dict_label LIKE ?";
            args.add("%" + query.get("dictLabel") + "%");
        }
        if (StringUtils.hasText(query.get("status"))) {
            where += " AND status = ?";
            args.add(query.get("status"));
        }
        Long total = jdbc.queryForObject(
                "SELECT COUNT(*) FROM sys_dict_data " + where,
                Long.class,
                args.toArray()
        );
        int pageNum = (int) Math.max(number(query.get("pageNum"), 1L), 1L);
        int pageSize = (int) Math.min(Math.max(number(query.get("pageSize"), 10L), 1L), 1000L);
        List<Object> pageArgs = new java.util.ArrayList<>(args);
        pageArgs.add(pageSize);
        pageArgs.add((pageNum - 1L) * pageSize);
        List<Map<String, Object>> rows = JdbcMaps.camelCase(jdbc.queryForList(
                "SELECT * FROM sys_dict_data " + where +
                        " ORDER BY dict_type, dict_sort LIMIT ? OFFSET ?",
                pageArgs.toArray()
        ));
        return ApiResult.page(rows, total == null ? 0 : total);
    }

    @GetMapping("/system/dict/data/{dictCode}")
    @RequiresModuleAction(moduleId = 340314L)
    public Map<String, Object> dictionaryDatum(@PathVariable Long dictCode) {
        List<Map<String, Object>> rows = JdbcMaps.camelCase(jdbc.queryForList(
                "SELECT * FROM sys_dict_data WHERE dict_code = ?", dictCode));
        if(!rows.isEmpty())commissionDictionary.decorate(rows.get(0));
        return ApiResult.ok(rows.isEmpty() ? null : rows.get(0));
    }

    @PostMapping("/system/dict/data")
    @RequiresModuleAction(moduleId = 340314L)
    @org.springframework.transaction.annotation.Transactional
    public Map<String, Object> addDictionaryData(@RequestBody Map<String, Object> body) {
        String type = string(body.get("dictType"));
        commissionDictionary.validate(body,false);
        contractDictionary.validateNew(body);
        jdbc.update("""
                INSERT INTO sys_dict_data (
                    dict_sort, dict_label, dict_value, dict_type, css_class,
                    list_class, is_default, status
                ) VALUES (?, ?, ?, ?, ?, ?, ?, ?)
                """,
                number(body.get("dictSort"), 0L),
                string(body.get("dictLabel")),
                string(body.get("dictValue")),
                string(body.get("dictType")),
                string(body.get("cssClass")),
                string(body.get("listClass")),
                string(body.get("isDefault")),
                string(body.get("status"))
        );
        commissionDictionary.saved(body);
        return ApiResult.ok();
    }

    @PutMapping("/system/dict/data")
    @RequiresModuleAction(moduleId = 340314L)
    @org.springframework.transaction.annotation.Transactional
    public Map<String, Object> updateDictionaryData(@RequestBody Map<String, Object> body) {
        long code = number(body.get("dictCode"), 0L);
        var current = jdbc.queryForList("SELECT dict_type,dict_value FROM sys_dict_data WHERE dict_code=?", code);
        if (current.isEmpty()) throw new com.seal.oa.common.ApiException(404,"字典选项不存在，请刷新");
        if (BusinessDictionary.CONTRACT_SERVICE.equals(string(body.get("dictType"))) && !BusinessDictionary.CONTRACT_SERVICE.equals(string(current.get(0).get("dict_type"))))
            throw new com.seal.oa.common.ApiException(400,"请在合同服务类型字典中新建分类，不能移动其他字典选项");
        if (!current.isEmpty() && BusinessDictionary.managed(string(current.get(0).get("dict_type")))
                && (!string(body.get("dictValue")).equals(string(current.get(0).get("dict_value")))
                || !string(current.get(0).get("dict_type")).equals(string(body.get("dictType"))))) {
            throw new com.seal.oa.common.ApiException(400, "业务字典编码固定，只能修改显示名称、顺序或启停状态");
        }
        if(com.seal.oa.commission.CommissionDictionary.TYPE.equals(body.get("dictType"))&&!com.seal.oa.commission.CommissionDictionary.TYPE.equals(current.get(0).get("dict_type")))throw new com.seal.oa.common.ApiException(400,"请在提成规则字典中新建规则");
        commissionDictionary.validate(body,true);
        jdbc.update("""
                UPDATE sys_dict_data SET dict_sort = ?, dict_label = ?, dict_value = ?,
                    dict_type = ?, css_class = ?, list_class = ?, is_default = ?, status = ?
                WHERE dict_code = ?
                """,
                number(body.get("dictSort"), 0L),
                string(body.get("dictLabel")),
                string(body.get("dictValue")),
                string(body.get("dictType")),
                string(body.get("cssClass")),
                string(body.get("listClass")),
                string(body.get("isDefault")),
                string(body.get("status")),
                number(body.get("dictCode"), 0L)
        );
        commissionDictionary.saved(body);
        return ApiResult.ok();
    }

    @DeleteMapping("/system/dict/data/{dictCodes}")
    @RequiresModuleAction(moduleId = 340314L)
    public Map<String, Object> deleteDictionaryData(@PathVariable String dictCodes) {
        contractDictionary.delete(dictCodes);
        return ApiResult.ok();
    }

    @GetMapping("/system/dict/data/{dictCode}/usage") @RequiresModuleAction(moduleId=340314,action="access")
    public Map<String,Object> dictionaryUsage(@PathVariable long dictCode){return ApiResult.ok(contractDictionary.usage(dictCode));}
    @PostMapping("/system/dict/data/{dictCode}/replace") @RequiresModuleAction(moduleId=340314,action="remove")
    public Map<String,Object> replaceDictionary(@PathVariable long dictCode,@RequestBody Map<String,Object> body){return ApiResult.ok(contractDictionary.replaceAndDelete(dictCode,string(body.get("replacementValue"))));}

    @GetMapping("/system/dict/type/list")
    @RequiresModuleAction(moduleId = 340314L)
    public Map<String, Object> dictionaryTypes(@RequestParam Map<String, String> query) {
        String where = "WHERE 1 = 1";
        List<Object> args = new java.util.ArrayList<>();
        if (StringUtils.hasText(query.get("dictName"))) {
            where += " AND dict_name LIKE ?";
            args.add("%" + query.get("dictName") + "%");
        }
        if (StringUtils.hasText(query.get("dictType"))) {
            where += " AND dict_type LIKE ?";
            args.add("%" + query.get("dictType") + "%");
        }
        if (StringUtils.hasText(query.get("status"))) {
            where += " AND status = ?";
            args.add(query.get("status"));
        }
        Long total = jdbc.queryForObject(
                "SELECT COUNT(*) FROM sys_dict_type " + where,
                Long.class,
                args.toArray()
        );
        int pageNum = (int) Math.max(number(query.get("pageNum"), 1L), 1L);
        int pageSize = (int) Math.min(Math.max(number(query.get("pageSize"), 10L), 1L), 500L);
        List<Object> pageArgs = new java.util.ArrayList<>(args);
        pageArgs.add(pageSize);
        pageArgs.add((pageNum - 1L) * pageSize);
        List<Map<String, Object>> rows = JdbcMaps.camelCase(jdbc.queryForList(
                "SELECT dict_id, dict_name, dict_type, status, create_time, remark " +
                        "FROM sys_dict_type " + where + " ORDER BY create_time DESC,dict_id DESC LIMIT ? OFFSET ?",
                pageArgs.toArray()
        ));
        return ApiResult.page(rows, total == null ? 0 : total);
    }

    @GetMapping("/system/dict/type/optionselect")
    public Map<String, Object> dictionaryTypeOptions() {
        return ApiResult.ok(jdbc.queryForList("SELECT dict_id AS id, dict_name AS name, dict_type FROM sys_dict_type"));
    }

    @GetMapping("/system/dict/type/{dictId}")
    @RequiresModuleAction(moduleId = 340314L)
    public Map<String, Object> dictionaryType(@PathVariable Long dictId) {
        List<Map<String, Object>> rows = JdbcMaps.camelCase(jdbc.queryForList(
                "SELECT * FROM sys_dict_type WHERE dict_id = ?", dictId));
        return ApiResult.ok(rows.isEmpty() ? null : rows.get(0));
    }

    @PostMapping("/system/dict/type")
    @RequiresModuleAction(moduleId = 340314L)
    public Map<String, Object> addDictionaryType(@RequestBody Map<String, Object> body) {
        jdbc.update("INSERT INTO sys_dict_type (dict_name, dict_type, status, remark) VALUES (?, ?, ?, ?)",
                string(body.get("dictName")), string(body.get("dictType")),
                string(body.get("status")), string(body.get("remark")));
        return ApiResult.ok();
    }

    @PutMapping("/system/dict/type")
    @RequiresModuleAction(moduleId = 340314L)
    public Map<String, Object> updateDictionaryType(@RequestBody Map<String, Object> body) {
        long id = number(body.get("dictId"), 0L);
        var current = jdbc.queryForList("SELECT dict_type FROM sys_dict_type WHERE dict_id=?", id);
        if (!current.isEmpty() && BusinessDictionary.managed(string(current.get(0).get("dict_type")))
                && !string(current.get(0).get("dict_type")).equals(string(body.get("dictType"))))
            throw new com.seal.oa.common.ApiException(400, "业务字典编码固定，只能修改字典名称或备注");
        jdbc.update("UPDATE sys_dict_type SET dict_name = ?, dict_type = ?, status = ?, remark = ? WHERE dict_id = ?",
                string(body.get("dictName")), string(body.get("dictType")), string(body.get("status")),
                string(body.get("remark")),
                id);
        return ApiResult.ok();
    }

    @DeleteMapping("/system/dict/type/{dictId}")
    @RequiresModuleAction(moduleId = 340314L)
    public Map<String, Object> deleteDictionaryType(@PathVariable Long dictId) {
        var current = jdbc.queryForList("SELECT dict_type FROM sys_dict_type WHERE dict_id=?", dictId);
        if (!current.isEmpty() && BusinessDictionary.managed(string(current.get(0).get("dict_type"))))
            throw new com.seal.oa.common.ApiException(409, "业务字典为系统维护类型，不能删除");
        jdbc.update("DELETE FROM sys_dict_type WHERE dict_id = ?", dictId);
        return ApiResult.ok();
    }

    @GetMapping("/system/config/list")
    @RequiresModuleAction(moduleId = 340315L)
    public Map<String, Object> configs(@RequestParam Map<String, String> query) {
        String where = "WHERE 1 = 1";
        List<Object> args = new java.util.ArrayList<>();
        if (StringUtils.hasText(query.get("configName"))) {
            where += " AND config_name LIKE ?";
            args.add("%" + query.get("configName") + "%");
        }
        if (StringUtils.hasText(query.get("configKey"))) {
            where += " AND config_key LIKE ?";
            args.add("%" + query.get("configKey") + "%");
        }
        if (StringUtils.hasText(query.get("configType"))) {
            where += " AND config_type = ?";
            args.add(query.get("configType"));
        }
        Long total = jdbc.queryForObject(
                "SELECT COUNT(*) FROM sys_config " + where,
                Long.class,
                args.toArray()
        );
        int pageNum = (int) Math.max(number(query.get("pageNum"), 1L), 1L);
        int pageSize = (int) Math.min(Math.max(number(query.get("pageSize"), 10L), 1L), 500L);
        List<Object> pageArgs = new java.util.ArrayList<>(args);
        pageArgs.add(pageSize);
        pageArgs.add((pageNum - 1L) * pageSize);
        List<Map<String, Object>> rows = JdbcMaps.camelCase(jdbc.queryForList(
                "SELECT config_id, config_name, config_key, config_value, config_type, " +
                        "create_time, remark FROM sys_config " + where +
                        " ORDER BY create_time DESC,config_id DESC LIMIT ? OFFSET ?",
                pageArgs.toArray()
        ));
        rows.forEach(this::protectSetting);
        return ApiResult.page(rows, total == null ? 0 : total);
    }

    @GetMapping("/system/config/configKey/{configKey}")
    public Map<String, Object> configByKey(@PathVariable String configKey) {
        if(SystemSettingsService.secretKey(configKey))throw new com.seal.oa.common.ApiException(403,"密码配置不允许读取");
        List<String> rows = jdbc.queryForList(
                "SELECT config_value FROM sys_config WHERE config_key = ?", String.class, configKey);
        return ApiResult.ok(rows.isEmpty() ? "" : rows.get(0));
    }

    @GetMapping("/system/config/{configId}")
    @RequiresModuleAction(moduleId = 340315L)
    public Map<String, Object> config(@PathVariable Long configId) {
        List<Map<String, Object>> rows = JdbcMaps.camelCase(jdbc.queryForList(
                "SELECT * FROM sys_config WHERE config_id = ?", configId));
        rows.forEach(this::protectSetting);
        return ApiResult.ok(rows.isEmpty() ? null : rows.get(0));
    }

    @PostMapping("/system/config")
    @RequiresModuleAction(moduleId = 340315L)
    public Map<String, Object> addConfig(@RequestBody Map<String, Object> body) {
        SystemSettingsService.requireGenericWritable(string(body.get("configKey")));
        jdbc.update("""
                INSERT INTO sys_config (config_name, config_key, config_value, config_type, remark)
                VALUES (?, ?, ?, ?, ?)
                """,
                string(body.get("configName")), string(body.get("configKey")),
                string(body.get("configValue")), string(body.get("configType")),
                string(body.get("remark")));
        return ApiResult.ok();
    }

    @PutMapping("/system/config")
    @RequiresModuleAction(moduleId = 340315L)
    public Map<String, Object> updateConfig(@RequestBody Map<String, Object> body) {
        SystemSettingsService.requireGenericWritable(string(body.get("configKey")));
        jdbc.queryForList("SELECT config_key FROM sys_config WHERE config_id=?",String.class,number(body.get("configId"),0L)).forEach(SystemSettingsService::requireGenericWritable);
        jdbc.update("""
                UPDATE sys_config SET config_name = ?, config_key = ?, config_value = ?,
                    config_type = ?, remark = ? WHERE config_id = ?
                """,
                string(body.get("configName")), string(body.get("configKey")),
                string(body.get("configValue")), string(body.get("configType")),
                string(body.get("remark")), number(body.get("configId"), 0L));
        return ApiResult.ok();
    }

    @DeleteMapping("/system/config/{configId}")
    @RequiresModuleAction(moduleId = 340315L)
    public Map<String, Object> deleteConfig(@PathVariable Long configId) {
        jdbc.queryForList("SELECT config_key FROM sys_config WHERE config_id=?",String.class,configId).forEach(SystemSettingsService::requireGenericWritable);
        jdbc.update("DELETE FROM sys_config WHERE config_id = ?", configId);
        return ApiResult.ok();
    }

    private void protectSetting(Map<String,Object> row) {
        String key=string(row.get("configKey"));
        row.put("settingsManaged",SystemSettingsService.managedKey(key));
        if(SystemSettingsService.secretKey(key))row.put("configValue","***");
    }

    @GetMapping("/system/post/list/all")
    public Map<String, Object> postsAll() {
        List<Map<String, Object>> rows = JdbcMaps.camelCase(jdbc.queryForList("""
                SELECT post_id, post_code, post_name, post_sort, status
                FROM sys_post WHERE status = '0' ORDER BY post_sort
                """));
        return ApiResult.ok(rows);
    }


    @GetMapping("/monitor/logininfor/list")
    @RequiresModuleAction(moduleId = 340319L)
    public Map<String, Object> loginLogs(@RequestParam Map<String, String> query) {
        StringBuilder where = new StringBuilder(" WHERE 1 = 1");
        List<Object> args = new java.util.ArrayList<>();
        String username = StringUtils.hasText(query.get("userName")) ? query.get("userName") : query.get("loginName");
        if (StringUtils.hasText(username)) {
            where.append(" AND LOWER(user_name) LIKE LOWER(?)");
            args.add("%" + username.trim() + "%");
        }
        if (StringUtils.hasText(query.get("ipaddr"))) {
            where.append(" AND ipaddr LIKE ?");
            args.add("%" + query.get("ipaddr").trim() + "%");
        }
        if (StringUtils.hasText(query.get("status"))) {
            where.append(" AND status = ?");
            args.add(query.get("status"));
        }
        java.time.LocalDate begin = loginLogDate(query, "beginTime");
        java.time.LocalDate end = loginLogDate(query, "endTime");
        if (begin != null && end != null && begin.isAfter(end)) {
            throw new com.seal.oa.common.ApiException(400, "开始日期不能晚于结束日期");
        }
        if (begin != null) {
            where.append(" AND login_time >= ?");
            args.add(java.sql.Timestamp.valueOf(begin.atStartOfDay()));
        }
        if (end != null) {
            where.append(" AND login_time < ?");
            args.add(java.sql.Timestamp.valueOf(end.plusDays(1).atStartOfDay()));
        }
        Long total = jdbc.queryForObject("SELECT COUNT(*) FROM sys_logininfor" + where, Long.class, args.toArray());
        long page = Math.min(Integer.MAX_VALUE, Math.max(1L, number(query.get("pageNum"), 1L)));
        int size = (int) Math.min(1000L, Math.max(1L, number(query.get("pageSize"), 10L)));
        args.add(size);
        args.add((page - 1L) * size);
        List<Map<String, Object>> rows = JdbcMaps.camelCase(jdbc.queryForList(
                "SELECT info_id, user_name, ipaddr, browser, os, status, msg, login_time FROM sys_logininfor"
                        + where + " ORDER BY login_time DESC,info_id DESC LIMIT ? OFFSET ?", args.toArray()));
        rows.forEach(row -> row.put("loginLocation", loginLocation(string(row.get("ipaddr")))));
        return ApiResult.page(rows, total == null ? 0 : total);
    }

    private java.time.LocalDate loginLogDate(Map<String, String> query, String key) {
        String value = query.get(key);
        if (!StringUtils.hasText(value)) value = query.get("params[" + key + "]");
        if (!StringUtils.hasText(value)) value = query.get("params." + key);
        if (!StringUtils.hasText(value)) return null;
        try {
            return java.time.LocalDate.parse(value.trim());
        } catch (java.time.format.DateTimeParseException exception) {
            throw new com.seal.oa.common.ApiException(400, "登录日期格式应为 YYYY-MM-DD");
        }
    }

    private String loginLocation(String ip) {
        if (List.of("127.0.0.1", "::1", "0:0:0:0:0:0:0:1").contains(ip)) return "本机地址";
        String[] parts = ip.split("[.]");
        long second = ip.startsWith("172.") && parts.length > 1 ? number(parts[1], 0L) : 0L;
        if (ip.startsWith("10.") || ip.startsWith("192.168.") || (second >= 16L && second <= 31L)
                || ip.startsWith("fc") || ip.startsWith("fd") || ip.startsWith("fe80:")) return "内网地址";
        return "未解析";
    }

    @DeleteMapping({"/monitor/logininfor/{infoId}", "/monitor/logininfor/clean"})
    @RequiresModuleAction(moduleId = 340319L)
    public Map<String, Object> deleteLoginLogs(@PathVariable(required = false) Long infoId) {
        if (infoId == null) {
            jdbc.update("DELETE FROM sys_logininfor");
        } else {
            jdbc.update("DELETE FROM sys_logininfor WHERE info_id = ?", infoId);
        }
        return ApiResult.ok();
    }

    @GetMapping("/monitor/operlog/list")
    @RequiresModuleAction(moduleId = 340318L)
    public Map<String, Object> operationLogs() {
        List<Map<String, Object>> rows = JdbcMaps.camelCase(jdbc.queryForList("""
                SELECT oper_id, title, business_type, method, request_method, oper_name,
                       oper_url, oper_ip, status, error_msg, oper_time
                FROM sys_oper_log ORDER BY oper_time DESC,oper_id DESC
                """));
        return ApiResult.page(rows, rows.size());
    }

    @DeleteMapping({"/monitor/operlog/{operId}", "/monitor/operlog/clean"})
    @RequiresModuleAction(moduleId = 340318L)
    public Map<String, Object> deleteOperationLogs(@PathVariable(required = false) Long operId) {
        if (operId == null) {
            jdbc.update("DELETE FROM sys_oper_log");
        } else {
            jdbc.update("DELETE FROM sys_oper_log WHERE oper_id = ?", operId);
        }
        return ApiResult.ok();
    }

    private long number(Object value, long defaultValue) {
        try {
            return value instanceof Number number ? number.longValue() : Long.parseLong(String.valueOf(value));
        } catch (Exception ignored) {
            return defaultValue;
        }
    }

    private String string(Object value) {
        return value == null ? "" : String.valueOf(value);
    }
}
