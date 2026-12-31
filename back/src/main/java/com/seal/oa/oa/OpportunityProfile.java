package com.seal.oa.oa;

import com.seal.oa.auth.AuthContext;
import com.seal.oa.common.ApiException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.*;
import java.util.stream.Collectors;

/** Typed fields in a sales round. Signed amounts, status and history are never taken from the edit form. */
@Service
public class OpportunityProfile {
    static final List<String> FIELDS=List.of("opportunityTypes","invoiceTypes","frequency","monthlyProfit","positions",
            "businessRisk","socialInsurance","customerFiles","contractDrafts","estimatedCost");
    static final Map<String,String> UNITS=Map.of("m","元/人/月","t","元/人/天","h","元/人/小时","c","元/人/次","percent","固定百分比");
    private final JdbcTemplate jdbc;
    OpportunityProfile(JdbcTemplate jdbc){ this.jdbc=jdbc; }

    static String str(Object value){return Objects.toString(value,"").trim();}
    static String limited(Object value,int max){
        String text=str(value);
        if(text.length()>max)throw new ApiException(400,"内容过长，请控制在"+max+"字内");
        return text;
    }
    static BigDecimal money(Object raw,boolean negative){
        try {
            String normalized=str(raw).replace(",","");
            if(!normalized.matches("-?[0-9]{1,12}([.][0-9]{1,2})?"))throw new NumberFormatException();
            var amount=new BigDecimal(normalized);
            if(!negative && amount.signum()<0)throw new NumberFormatException();
            return amount.stripTrailingZeros().scale()<0 ? amount.setScale(0) : amount.stripTrailingZeros();
        }catch(NumberFormatException e){throw new ApiException(400,"请检查报价、成本或毛利，最多两位小数，仅毛利允许为负");}
    }
    private String option(String type,String raw,String prefix,boolean historical){
        if(raw.isEmpty())return "";
        var values=jdbc.queryForList("SELECT dict_value FROM sys_dict_data WHERE dict_type=? AND (dict_value=? OR dict_label=?) AND (status='0' OR ?=1) ORDER BY CASE WHEN dict_value=? THEN 0 ELSE 1 END",
                String.class,type,raw,raw,historical?1:0,raw).stream().filter(x->x.startsWith(prefix)).toList();
        if(values.isEmpty() || values.size()>1&&!values.get(0).equals(raw))
            throw new ApiException(400,"选项无效或重名，请核对字典编码及所属分类："+raw);
        return values.get(0);
    }
    void customerFields(Map<String,Object> input,Map<String,Object> previous,boolean importing){
        var source=str(input.get("customerSource"));
        if(source.isEmpty() && importing)source=str(previous.get("customerSource"));
        boolean changed=!source.equals(str(previous.get("customerSource")));
        String detail=str(input.get("sourceDetail"));
        if(detail.isBlank()&&(!input.containsKey("sourceDetail")||importing)&&!changed)detail=str(previous.get("sourceDetail"));
        if(!detail.isBlank()&&source.isEmpty())throw new ApiException(400,"填写来源明细时请选择商机来源");
        input.put("sourceDetail",option("OpportunitySourceDetails",detail,source+"_",!changed&&detail.equals(previous.get("sourceDetail"))));
        String note=limited(input.get("sourceNote"),500);
        input.put("sourceNote",!changed&&note.isEmpty()&&(importing||!input.containsKey("sourceNote"))?str(previous.get("sourceNote")):note);
        String code=str(input.get("regionCode"));
        if(!code.isEmpty()&&!code.matches("[0-9]{6}"))throw new ApiException(400,"地区编码应为六位行政区划代码");
        if(code.isBlank()&&(str(input.get("region")).equals(previous.get("region"))||importing&&str(input.get("region")).isEmpty()))code=str(previous.get("regionCode"));
        input.put("regionCode",code);
    }
    static List<?> list(Object value){
        if(value instanceof List<?> items)return items;
        return str(value).isBlank()?List.of():Arrays.asList(str(value).split("[,，;；、\\n]"));
    }
    Map<String,Object> normalize(Map<?,?> data,Map<String,Object> previous,boolean importing){
        var result=new LinkedHashMap<String,Object>();
        for(String key:FIELDS){
            if(!data.containsKey(key))continue;
            var raw=data.get(key);
            if(importing&&(str(raw).isEmpty()||key.endsWith("Files")||key.equals("contractDrafts")))continue;
            switch(key){
                case "opportunityTypes","invoiceTypes" -> {
                    String type=key.equals("opportunityTypes")?"OpportunityTypes":"OpportunityInvoiceTypes";
                    var codes=new LinkedHashSet<String>();
                    for(var item:list(raw)) {
                        String code=str(item);
                        if(!code.isEmpty())codes.add(option(type,code,"",list(previous.get(key)).contains(code)));
                    }
                    if(key.equals("opportunityTypes")&&codes.isEmpty()&&(previous.isEmpty()||!list(previous.get(key)).isEmpty()))
                        throw new ApiException(400,"请至少选择一种商机类型");
                    result.put(key,new ArrayList<>(codes));
                }
                case "frequency" -> result.put(key,option("OpportunityFollowupFrequency",str(raw),"",Objects.equals(raw,previous.get(key))));
                case "monthlyProfit","estimatedCost" -> result.put(key,str(raw).isEmpty()?"":money(raw,key.equals("monthlyProfit")));
                case "positions" -> result.put(key,positions(raw));
                case "customerFiles","contractDrafts" -> result.put(key,files(raw));
                default -> result.put(key,limited(raw,4000));
            }
        }
        return result;
    }

    private List<Map<String,Object>> positions(Object raw){
        var result=new ArrayList<Map<String,Object>>();
        if(!(raw instanceof List<?> rows)||rows.size()>200)throw new ApiException(400,"岗位明细限200行");
        for(var item:rows){
            if(!(item instanceof Map<?,?> row))throw new ApiException(400,"请检查岗位明细");
            var p=new LinkedHashMap<String,Object>();
            p.put("name",limited(row.get("name"),200));
            String count=str(row.get("count"));
            if(!count.isEmpty()&&(!count.matches("[0-9]{1,6}")||Integer.parseInt(count)>100000))
                throw new ApiException(400,"需求人数应为0至100000的整数");
            p.put("count",count.isEmpty()?null:Integer.valueOf(count));
            String unit=str(row.get("unit"));
            if(!UNITS.containsKey(unit))throw new ApiException(400,"请选择有效的报价单位");
            p.put("unit",unit);
            for(String field:List.of("price","quantity")){
                if(str(row.get(field)).isEmpty()){p.put(field,null);continue;}
                var amount=money(row.get(field),false);
                if(field.equals("price")&&unit.equals("percent")&&amount.compareTo(BigDecimal.valueOf(100))>0)
                    throw new ApiException(400,"服务费比例不能超过100%");
                p.put(field,amount);
            }
            if(str(p.get("name")).isEmpty()&&p.get("count")==null&&p.get("price")==null&&p.get("quantity")==null)continue;
            result.add(p);
        }
        return result;
    }
    public static List<Map<String,String>> files(Object raw){
        if(!(raw instanceof List<?> rows)||rows.size()>30)throw new ApiException(400,"每类最多上传30份附件");
        var result=new ArrayList<Map<String,String>>();
        for(var item:rows){
            if(!(item instanceof Map<?,?> file))throw new ApiException(400,"附件无效");
            String url=limited(file.get("url"),500);
            if(!url.startsWith("/profile/")||url.contains("..")||url.contains("\\"))throw new ApiException(400,"请重新上传附件");
            result.add(Map.of("name",limited(file.get("name"),200),"url",url,"category",limited(file.get("category"),30)));
        }
        return result;
    }
    void recordQuote(Map<String,Object> incoming,Map<String,Object> previous){
        incoming.remove("quoteHistory");
        if(!incoming.containsKey("positions"))return;
        var positions=positions(incoming.get("positions"));
        incoming.put("positions",positions);
        if(positions.equals(positions(previous.getOrDefault("positions",List.of()))))return;
        var history=new ArrayList<Object>(list(previous.get("quoteHistory")));
        history.add(Map.of("time",LocalDateTime.now().withNano(0).toString(),"by",AuthContext.username(),"positions",positions));
        incoming.put("quoteHistory",history);
    }
    Map<String,String> labels(){
        var labels=new HashMap<String,String>();
        for(var row:jdbc.queryForList("SELECT dict_type,dict_value,dict_label FROM sys_dict_data WHERE dict_type IN ('OpportunityTypes','OpportunityInvoiceTypes','OpportunityFollowupFrequency','OpportunitySourceDetails','ServiceFeeRules','crm_customer_industry')"))
            labels.put(row.get("dict_type")+":"+row.get("dict_value"),str(row.get("dict_label")));
        return labels;
    }
    static String joined(Map<String,String> labels,String type,Object values){
        return list(values).stream().map(v->labels.getOrDefault(type+":"+v,str(v))).collect(Collectors.joining("、"));
    }
    static void describe(Map<String,Object> row,Map<String,String> labels){
        row.put("sourceDetailLabel",joined(labels,"OpportunitySourceDetails",row.get("sourceDetail")));
        if(!row.containsKey("opportunityId"))return;
        row.put("opportunityTypeNames",joined(labels,"OpportunityTypes",row.get("opportunityTypes")));
        row.put("invoiceTypesLabel",joined(labels,"OpportunityInvoiceTypes",row.get("invoiceTypes")));
        row.put("frequencyLabel",joined(labels,"OpportunityFollowupFrequency",row.get("frequency")));
        long total=0;
        var quotes=new ArrayList<String>();
        for(var item:list(row.get("positions")))if(item instanceof Map<?,?> p){
            total+=CustomerOpportunityStore.id(p.get("count"));
            if(!str(p.get("price")).isEmpty())quotes.add(str(p.get("name"))+" "+p.get("price")+("percent".equals(p.get("unit"))?"%":UNITS.get(str(p.get("unit")))));
        }
        if(!list(row.get("positions")).isEmpty())row.put("demandCount",total);
        row.put("latestQuote",String.join("、",quotes));
    }
}
