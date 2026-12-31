package com.seal.oa.system;

import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.core.annotation.Order;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

import java.util.*;

/** Existing customers keep their original classifications. Never overwrite administrator edits on restart. */
@Component
@Order(7)
public class OpportunityDictionaryMigration implements ApplicationRunner {
    public static final Set<String> TYPES = Set.of("OpportunityTypes", "OpportunityInvoiceTypes",
            "OpportunityFollowupFrequency", "OpportunitySourceDetails");
    private final JdbcTemplate jdbc;
    public OpportunityDictionaryMigration(JdbcTemplate jdbc) { this.jdbc = jdbc; }

    @Override @Transactional
    public void run(ApplicationArguments args) throws Exception {
        try (var connection=jdbc.getDataSource().getConnection()) {
            String schema=connection.getMetaData().getDatabaseProductName().equals("MySQL")?connection.getCatalog():connection.getSchema();
            for (String column : List.of("source_detail","source_note","region_code")) {
                if (jdbc.queryForObject("SELECT COUNT(*) FROM information_schema.columns WHERE LOWER(table_schema)=LOWER(?) AND LOWER(table_name)='oa_merchant' AND LOWER(column_name)=?",Integer.class,schema,column)==0)
                    jdbc.execute("ALTER TABLE oa_merchant ADD COLUMN "+column+" VARCHAR("+(column.equals("source_note")?500:100)+")");
            }
        }
        String version="crm_opportunity_profile_v1";
        if (jdbc.queryForObject("SELECT COUNT(*) FROM sys_permission_migration WHERE migration_key=?",Integer.class,version)>0) return;
        dictionary("OpportunityTypes","商机类型","编码首字母 A、B、C、D 决定分组。已用编码请保留，仅修改名称或停用。");
        group("OpportunityTypes","A","半风险外包|全风险外包|代发薪资|代缴社保|代发代缴|事务性外包|其他",0);
        group("OpportunityTypes","B","岗位外包|劳务派遣|业务外包|其他",20);
        group("OpportunityTypes","C","招投标-半风险转移|招投标-全风险转移|招投标-岗位外包|招投标-劳务派遣|招投标-业务外包",40);
        group("OpportunityTypes","D","代理招聘|灵活用工|其他",60);
        dictionary("OpportunityInvoiceTypes","商机开票需求","销售预选，可多选。正式开票按项目确认。");
        add("OpportunityInvoiceTypes","special","增值税专用发票",1);
        add("OpportunityInvoiceTypes","difference","增值税差额发票",2);
        add("OpportunityInvoiceTypes","ordinary","小规模普通发票",3);
        dictionary("OpportunityFollowupFrequency","商机跟进节奏","排序值为建议间隔天数（1 至 365 天），可在跟进时调整下次时间。");
        add("OpportunityFollowupFrequency","priority","重点跟进",3);
        add("OpportunityFollowupFrequency","normal","正常跟进",7);
        add("OpportunityFollowupFrequency","low","低频跟进",15);
        dictionary("OpportunitySourceDetails","商机来源明细","明细编码为一级来源编码、下划线和序号，例如 online_1。");
        String[] sources={"referral","tender","online","visit","phone"};
        String[] labels={"转介绍","招投标","网销","外出","电销"};
        String[] details={"老客户介绍|渠道介绍|朋友介绍|其他","政府采购|公共资源交易平台|企业招标|受邀投标|其他",
                "抖音|小红书|公众号|企业官网|BOSS直聘|工商信息|其他","陌生拜访|展会|园区拜访|协会拜访|同行拜访|其他","公域线索池|私域线索池|其他"};
        for(int i=0;i<sources.length;i++){
            add(BusinessDictionary.CUSTOMER_SOURCE,sources[i],labels[i],i+1);
            group("OpportunitySourceDetails",sources[i]+"_",details[i],i*20);
        }
        String industries="制造业|信息技术/互联网|批发/零售|建筑/房地产|物流/仓储/运输|住宿/餐饮|租赁和商务服务|居民服务/家政|教育培训|文化/体育/娱乐|金融/保险|科学研究/技术服务|农林牧渔|采矿/能源|电力/热力/燃气/水|医疗卫生/社会工作|交通运输/邮政|水利/环境/公共设施|纺织/服装|汽车/机械|电子/半导体|食品/饮料|医药/生物|化工/材料|政府机构/事业单位|其他";
        int order=0;
        for(String label:industries.split("[|]")) add(BusinessDictionary.CUSTOMER_INDUSTRY,label,label,++order);
        group(BusinessDictionary.CUSTOMER_SCALE,"scale_","0–49人|50–99人|100–299人|300–499人|500–999人|1000人以上",0);
        // Retain old codes for historic filters and re-import, but hide them when entering new data.
        legacy(BusinessDictionary.CUSTOMER_INDUSTRY,"互联网|软件与信息服务|人工智能|电子商务|通信与电子|汽车与零部件|建筑工程|房地产|金融|保险|专业服务|企业服务|批发零售|物流运输|能源化工|农业|教育|医疗健康|文化传媒|旅游与酒店|政府及公共事业");
        legacy(BusinessDictionary.CUSTOMER_SCALE,"1-50人|51-100人|101-500人|501-1000人|1000人以上");
        legacy(BusinessDictionary.CUSTOMER_SOURCE,"官网咨询|客户转介绍|展会活动|销售拓展|渠道合作|广告投放|公开信息|组织分配|其他");
        jdbc.update("INSERT INTO sys_permission_migration(migration_key) VALUES(?)",version);
    }
    private void legacy(String type,String options){
        for(String value:options.split("[|]"))jdbc.update("UPDATE sys_dict_data SET css_class='crm-legacy' WHERE dict_type=? AND dict_value=? AND dict_label=? AND COALESCE(css_class,'')=''",type,value,value);
    }
    private void dictionary(String type,String label,String remark){
        if(jdbc.queryForObject("SELECT COUNT(*) FROM sys_dict_type WHERE dict_type=?",Integer.class,type)==0)
            jdbc.update("INSERT INTO sys_dict_type(dict_type,dict_name,status,remark) VALUES(?,?,'0',?)",type,label,remark);
    }
    private void group(String type,String prefix,String values,int sort){
        int i=0;
        for(String name:values.split("[|]")) add(type,prefix+(++i),name,sort+i);
    }
    private void add(String type,String code,String name,int sort){
        if(jdbc.queryForObject("SELECT COUNT(*) FROM sys_dict_data WHERE dict_type=? AND dict_value=?",Integer.class,type,code)==0)
            jdbc.update("INSERT INTO sys_dict_data(dict_type,dict_value,dict_label,dict_sort,status,css_class,list_class) VALUES(?,?,?,?,'0','','default')",type,code,name,sort);
    }
}
