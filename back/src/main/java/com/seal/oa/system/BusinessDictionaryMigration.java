package com.seal.oa.system;

import com.seal.oa.hr.HrEmploymentType;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.core.annotation.Order;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;

/** Seeds managed classification dictionaries without replacing existing administrator edits. */
@Component
@Order(3)
public class BusinessDictionaryMigration implements ApplicationRunner {
    private record Option(String value, String label) {}
    private record Definition(String type, String name, String remark, List<Option> options) {}

    private final JdbcTemplate jdbc;

    public BusinessDictionaryMigration(JdbcTemplate jdbc) { this.jdbc = jdbc; }

    @Override
    @Transactional
    public void run(ApplicationArguments args) {
        List<Definition> definitions = List.of(
                new Definition(BusinessDictionary.CUSTOMER_INDUSTRY, "客户行业", "客户档案分类。编码固定，标签可修改；有档案引用时不能删除选项。", options(
                        "互联网", "软件与信息服务", "人工智能", "电子商务", "通信与电子", "制造业", "汽车与零部件", "建筑工程", "房地产", "金融", "保险", "专业服务", "企业服务", "批发零售", "物流运输", "能源化工", "农业", "教育", "医疗健康", "文化传媒", "旅游与酒店", "政府及公共事业", "其他")),
                new Definition(BusinessDictionary.CUSTOMER_SCALE, "客户规模", "客户档案分类。编码固定，标签可修改；有档案引用时不能删除选项。", options(
                        "1-50人", "51-100人", "101-500人", "501-1000人", "1000人以上")),
                new Definition(BusinessDictionary.CUSTOMER_NATURE, "企业性质", "客户档案分类。编码固定，标签可修改；有档案引用时不能删除选项。", options(
                        "民营企业", "国有企业", "外资企业", "合资企业", "事业单位", "政府机构", "其他")),
                new Definition(BusinessDictionary.CUSTOMER_SOURCE, "客户来源", "客户档案分类。编码固定，标签可修改；有档案引用时不能删除选项。", options(
                        "官网咨询", "客户转介绍", "展会活动", "销售拓展", "渠道合作", "广告投放", "公开信息", "组织分配", "其他")),
                new Definition(BusinessDictionary.CUSTOMER_TAXPAYER, "纳税人类型", "客户档案分类。编码固定，标签可修改；有档案引用时不能删除选项。", options(
                        "一般纳税人", "小规模纳税人")),
                new Definition(BusinessDictionary.HR_EMPLOYMENT, "员工用工类型", "员工用工关系分类。编码固定，标签可修改；有员工档案引用时不能删除选项。", HrEmploymentType.options().stream()
                        .map(row -> new Option(row.get("value"), row.get("label"))).toList())
        );
        for (Definition definition : definitions) ensure(definition);
    }

    private void ensure(Definition definition) {
        if (jdbc.queryForObject("SELECT COUNT(*) FROM sys_dict_type WHERE dict_type=?", Integer.class, definition.type()) == 0) {
            jdbc.update("INSERT INTO sys_dict_type(dict_name,dict_type,status,remark) VALUES(?,?,'0',?)",
                    definition.name(), definition.type(), definition.remark());
        }
        int sort = 0;
        for (Option option : definition.options()) {
            sort++;
            if (jdbc.queryForObject("SELECT COUNT(*) FROM sys_dict_data WHERE dict_type=? AND dict_value=?",
                    Integer.class, definition.type(), option.value()) == 0) {
                jdbc.update("INSERT INTO sys_dict_data(dict_sort,dict_label,dict_value,dict_type,css_class,list_class,is_default,status) VALUES(?,?,?,?,?,'default','N','0')",
                        sort, option.label(), option.value(), definition.type(), "");
            }
        }
    }

    private static List<Option> options(String... labels) {
        return java.util.Arrays.stream(labels).map(label -> new Option(label, label)).toList();
    }
}
