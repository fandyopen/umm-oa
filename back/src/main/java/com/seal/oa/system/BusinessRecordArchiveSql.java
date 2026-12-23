package com.seal.oa.system;

import java.util.*;

/** Hide archived document roots while retaining referenced parents in historical joins. */
public final class BusinessRecordArchiveSql {
    private static final Set<String> RESERVED=Set.of("where","left","right","inner","outer","cross","full","join","on","group","order","having","limit","offset","union","for","set","using","when","then","else","end","fetch","returning","and","or","not","use","force","ignore");
    private static String predicate(String table,String alias){return "NOT EXISTS (SELECT 1 FROM sys_business_record_archive business_archive WHERE business_archive.table_name='"+table+"' AND "+BusinessCleanupSql.idEquals("business_archive.record_id",alias+".`id`")+")";}
    public static String rewrite(String sql){
        var tokens=BusinessCleanupSql.tokens(sql);if(tokens.isEmpty())return sql;String first=tokens.get(0).word();
        if(!Set.of("select","update","delete","insert","with").contains(first))return sql;
        var edits=new ArrayList<BusinessCleanupSql.Edit>();
        for(int i=0;i<tokens.size()-1;i++){
            var from=tokens.get(i);var table=tokens.get(i+1);
            if(!from.word().equals("from")||!BusinessRecordRegistry.TABLES.contains(table.word())||first.equals("delete"))continue;
            int ai=i+2;boolean alias=ai<tokens.size()&&tokens.get(ai).depth()==from.depth()&&(tokens.get(ai).word().equals("as")||tokens.get(ai).word().matches("[a-z_][a-z0-9_]*")&&!RESERVED.contains(tokens.get(ai).word()));
            String source="archive_source";
            edits.add(new BusinessCleanupSql.Edit(table.start(),table.end(),"(SELECT "+source+".* FROM `"+table.word()+"` "+source+" WHERE "+predicate(table.word(),source)+")"+(alias?"":" "+sql.substring(table.start(),table.end()))));
        }
        if(first.equals("update")||first.equals("delete")){
            int ti=first.equals("update")?1:tokens.size()>1&&tokens.get(1).word().equals("from")?2:-1;
            if(ti>=0&&ti<tokens.size()&&BusinessRecordRegistry.TABLES.contains(tokens.get(ti).word())){
                var table=tokens.get(ti);String alias=sql.substring(table.start(),table.end());int ai=ti+1;
                if(ai<tokens.size()&&tokens.get(ai).word().equals("as"))ai++;
                if(ai<tokens.size()&&tokens.get(ai).word().matches("[a-z_][a-z0-9_]*")&&!RESERVED.contains(tokens.get(ai).word()))alias=sql.substring(tokens.get(ai).start(),tokens.get(ai).end());
                BusinessCleanupSql.Token where=null;int boundary=sql.length();
                for(var token:tokens)if(token.depth()==0){if(token.word().equals("where"))where=token;if(Set.of("order","limit","returning",";").contains(token.word())&&token.start()>table.end())boundary=Math.min(boundary,token.start());}
                if(where==null)edits.add(new BusinessCleanupSql.Edit(boundary,boundary," WHERE "+predicate(table.word(),alias)+" "));
                else{edits.add(new BusinessCleanupSql.Edit(where.end(),where.end()," ("));edits.add(new BusinessCleanupSql.Edit(boundary,boundary,") AND "+predicate(table.word(),alias)+" "));}
            }
        }
        edits.sort(Comparator.comparingInt(BusinessCleanupSql.Edit::start).reversed());var result=new StringBuilder(sql);for(var edit:edits)result.replace(edit.start(),edit.end(),edit.value());return result.toString();
    }
    private BusinessRecordArchiveSql(){}
}
