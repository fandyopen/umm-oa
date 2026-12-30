package com.seal.oa.system;

import org.springframework.jdbc.core.JdbcTemplate;
import java.util.*;

/** Adds paths to the caller's authorized member list without granting directory access. */
public final class DepartmentMemberOptions {
    private DepartmentMemberOptions() {}
    private static long id(Object value) {return value instanceof Number n ? n.longValue() : 0;}

    public static List<Map<String,Object>> paths(JdbcTemplate jdbc,long tenant,List<Map<String,Object>> people) {
        return paths(jdbc,tenant,people,null);
    }
    public static List<Map<String,Object>> paths(JdbcTemplate jdbc,long tenant,List<Map<String,Object>> people,Set<Long> scope) {
        if(people.isEmpty())return people;
        var departments=new HashMap<Long,Map<String,Object>>();
        for(var d:jdbc.queryForList("""
                SELECT dept_id,parent_id,dept_name,order_num FROM sys_dept
                WHERE tenant_id=? AND status='0' AND del_flag='0'
                """,tenant)){
            long dept=id(d.get("dept_id"));
            if(scope==null || scope.contains(dept))departments.put(dept,d);
        }
        return paths(people,departments,scope);
    }

    static List<Map<String,Object>> paths(List<Map<String,Object>> people,Map<Long,Map<String,Object>> departments,Set<Long> scope) {
        var paths=new HashMap<Long,List<Map<String,Object>>>();
        for(var person:people) {
            long dept=id(person.get("deptId"));
            var path=paths.computeIfAbsent(dept,key->{
                var parts=new ArrayList<Map<String,Object>>();
                var seen=new HashSet<Long>();
                long cursor=key;
                while(departments.containsKey(cursor) && (scope==null || scope.contains(cursor)) && seen.add(cursor)) {
                    var d=departments.get(cursor);
                    parts.add(Map.of("id",cursor,"name",Objects.toString(d.get("dept_name"),""),"order",id(d.get("order_num"))));
                    cursor=id(d.get("parent_id"));
                }
                Collections.reverse(parts);
                return parts;
            });
            person.put("deptPath",path);
        }
        return people;
    }

    public static Set<Long> projectDepartments(JdbcTemplate jdbc,long tenant) {
        return new BusinessDepartments(jdbc,tenant).ids(BusinessDepartments.Area.DELIVERY);
    }
}
