package com.seal.oa.system;

import java.util.*;

/** Tokenized table references only. Literals, comments and placeholders are never rewritten. */
public final class BusinessCleanupSql {
    private BusinessCleanupSql() {}
    public static final Set<String> TABLES=Set.of(
        "oa_project_event_node",
        "biz_record","oa_merchant","oa_merchant_contact","oa_merchant_account","oa_merchant_collaborator","oa_customer_followup",
        "oa_crm_contract","oa_crm_contract_version","oa_crm_contract_receipt","oa_crm_contract_monthly_settlement","oa_crm_contract_reminder_log","oa_crm_contract_history",
        "oa_delivery_project","oa_delivery_project_member","oa_delivery_project_job","oa_delivery_project_event","oa_project_employee","oa_project_handover","oa_project_handover_link","oa_project_space_file","oa_project_payroll_source","oa_project_monthly_fulfillment","oa_project_service_form","oa_project_form_employee","oa_project_recruit_entry","oa_project_cost_estimate",
        "oa_recruit_job","oa_recruit_talent","oa_recruit_resume","oa_recruit_version","oa_recruit_application","oa_recruit_interview","oa_recruit_exception","oa_recruit_dispute","oa_recruit_replacement","oa_recruit_guarantee_handling","oa_recruit_attachment","oa_recruit_task","oa_recruit_approval","oa_recruit_event",
        "oa_hr_employee","oa_hr_salary","oa_hr_salary_effective","oa_hr_employment_period","oa_hr_event","oa_hr_attendance_batch","oa_hr_attendance_row","oa_hr_payroll","oa_hr_payroll_item","oa_hr_payment","oa_hr_handover","oa_hr_attachment","oa_hr_history",
        "oa_finance_receivable","oa_finance_record","oa_finance_collection","oa_finance_history",
        "oa_commission_batch","oa_commission_line","oa_commission_attribution","oa_commission_allocation","oa_commission_history",
        "oa_workflow_request","oa_process_instance","oa_process_task","oa_todo");
    private static final Set<String> RESERVED=Set.of("where","left","right","inner","outer","cross","full","join","on","group","order","having","limit","offset","union","for","set","using","when","then","else","end","fetch","returning","as","and","or","not","use","force","ignore");
    record Token(String word,int start,int end,int depth){}
    record Edit(int start,int end,String value){}
    public static String key(String table){return switch(table){case "oa_hr_employee"->"user_id";case "oa_hr_salary_effective"->"salary_id";default->"id";};}
    // These tables participate only in project deletion. Keep generic cleanup traversal unchanged.
    private static final Set<String> PROJECT_ONLY = Set.of("oa_project_commission_selection",
        "oa_commission_plan","oa_commission_review","oa_commission_statement_basis","oa_commission_adjustment",
        "oa_business_notice","oa_business_notice_issue","oa_approval_decision","oa_workflow_cancellation",
        "oa_workflow_action_submission","oa_form_submission","oa_mobile_message_read");
    static boolean visibleTable(String table) { return TABLES.contains(table) || PROJECT_ONLY.contains(table); }
    static List<String> recordKeys(String table) {
        return switch(table) {
            case "oa_project_commission_selection" -> List.of("project_id");
            case "oa_commission_statement_basis" -> List.of("statement_id");
            case "oa_approval_decision" -> List.of("task_id");
            case "oa_workflow_cancellation" -> List.of("instance_id");
            case "oa_workflow_action_submission" -> List.of("user_id","submission_key");
            case "oa_commission_adjustment" -> List.of("batch_id","user_id");
            case "oa_mobile_message_read" -> List.of("tenant_id","user_id","message_key");
            default -> List.of(key(table));
        };
    }
    private static String keyExpression(String table, String alias) {
        var fields=recordKeys(table).stream().map(field->alias+".`"+field+"`").toList();
        return fields.size()==1 ? fields.get(0) : "CONCAT("+String.join(",':',",fields)+")";
    }
    private static String predicate(String table,String alias){return "NOT EXISTS (SELECT 1 FROM sys_business_deleted_record cleanup_deleted WHERE cleanup_deleted.table_name='"+table+"' AND "+idEquals("cleanup_deleted.record_id",keyExpression(table,alias))+")";}
    static String idEquals(String left,String right){return "CAST(CAST("+left+" AS CHAR(128)) AS BINARY(128))=CAST(CAST("+right+" AS CHAR(128)) AS BINARY(128))";}
    public static String rewrite(String sql){
        var tokens=tokens(sql);if(tokens.isEmpty())return sql;String first=tokens.get(0).word;
        if(!Set.of("select","update","delete","insert","with").contains(first))return sql;
        var edits=new ArrayList<Edit>();
        for(int i=0;i<tokens.size()-1;i++){
            var token=tokens.get(i);if(!Set.of("from","join").contains(token.word))continue;
            var table=tokens.get(i+1);if(!visibleTable(table.word))continue;
            // DELETE's target must remain a real writable table.
            if(first.equals("delete")&&token.depth==0)continue;
            String alias=sql.substring(table.start,table.end);int after=i+2;
            boolean hasAlias=after<tokens.size()&&tokens.get(after).depth==table.depth&&(tokens.get(after).word.equals("as")||identifier(tokens.get(after).word)&&!RESERVED.contains(tokens.get(after).word));
            String source="cleanup_source";
            String replacement="(SELECT "+source+".* FROM `"+table.word+"` "+source+" WHERE "+predicate(table.word,source)+")"+(hasAlias?"":" "+alias);
            edits.add(new Edit(table.start,table.end,replacement));
        }
        if(first.equals("update")||first.equals("delete")){
            int ti=first.equals("update")?1:tokens.size()>1&&tokens.get(1).word.equals("from")?2:-1;
            if(ti>=0&&ti<tokens.size()&&visibleTable(tokens.get(ti).word)){
                var table=tokens.get(ti);String alias=sql.substring(table.start,table.end);int ai=ti+1;
                if(ai<tokens.size()&&tokens.get(ai).word.equals("as"))ai++;
                if(ai<tokens.size()&&identifier(tokens.get(ai).word)&&!RESERVED.contains(tokens.get(ai).word))alias=sql.substring(tokens.get(ai).start,tokens.get(ai).end);
                Token where=null;int boundary=sql.length();
                for(var t:tokens)if(t.depth==0){if(t.word.equals("where"))where=t;if(Set.of("order","limit","returning",";").contains(t.word)&&t.start>table.end)boundary=Math.min(boundary,t.start);}
                if(where==null)edits.add(new Edit(boundary,boundary," WHERE "+predicate(table.word,alias)+" "));
                else {edits.add(new Edit(where.end,where.end," ("));edits.add(new Edit(boundary,boundary,") AND "+predicate(table.word,alias)+" "));}
            }
        }
        edits.sort(Comparator.comparingInt(Edit::start).reversed());var out=new StringBuilder(sql);for(var edit:edits)out.replace(edit.start,edit.end,edit.value);return out.toString();
    }
    private static boolean identifier(String value){return value.matches("[a-z_][a-z0-9_]*");}
    static List<Token> tokens(String sql){
        var out=new ArrayList<Token>();int depth=0;
        for(int i=0;i<sql.length();){char c=sql.charAt(i);if(Character.isWhitespace(c)){i++;continue;}
            if(c=='\''||c=='"'){char quote=c;int start=i++;while(i<sql.length()){char v=sql.charAt(i++);if(v=='\\'&&i<sql.length()){i++;continue;}if(v==quote){if(i<sql.length()&&sql.charAt(i)==quote){i++;continue;}break;}}out.add(new Token("<literal>",start,i,depth));continue;}
            if(c=='/'&&i+1<sql.length()&&sql.charAt(i+1)=='*'){int end=sql.indexOf("*/",i+2);i=end<0?sql.length():end+2;continue;}
            if(c=='#'||c=='-'&&i+1<sql.length()&&sql.charAt(i+1)=='-'){int end=sql.indexOf('\n',i);i=end<0?sql.length():end+1;continue;}
            if(c=='`'){int start=i++;while(i<sql.length()&&sql.charAt(i)!='`')i++;if(i<sql.length())i++;out.add(new Token(sql.substring(start+1,i-1).toLowerCase(Locale.ROOT),start,i,depth));continue;}
            if(c=='('){out.add(new Token("(",i,i+1,depth));depth++;i++;continue;}if(c==')'){depth--;out.add(new Token(")",i,i+1,depth));i++;continue;}
            int start=i++;if(Character.isLetter(c)||c=='_'){while(i<sql.length()&&(Character.isLetterOrDigit(sql.charAt(i))||sql.charAt(i)=='_'))i++;}
            out.add(new Token(sql.substring(start,i).toLowerCase(Locale.ROOT),start,i,depth));
        }return out;
    }
}
