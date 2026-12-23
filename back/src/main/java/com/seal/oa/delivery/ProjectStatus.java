package com.seal.oa.delivery;

import java.util.*;
import static com.seal.oa.recruitment.RecruitmentService.*;

/** Project lifetime is independent of recruitment steps and workflow task completion. */
public final class ProjectStatus {
    private ProjectStatus() {}
    public static String lifecycle(Map<String,Object> p) {
        String state=text(p.get("status"));
        return Set.of("draft","paused","completed","cancelled").contains(state)?state:"active";
    }
    public static String recruitment(Map<String,Object> p) {
        if(!Boolean.TRUE.equals(p.get("recruitmentRequired")))return "";
        if(num(p.get("managerUserId"))==0)return "manager_unassigned";
        String state=text(p.get("status"));
        if("paused".equals(state))state=text(p.get("previousStatus"));
        return Set.of("unassigned","pending","active","guarantee").contains(state)?state:"";
    }
    public static String handover(String state) {
        if(Set.of("approved","confirmed").contains(state))return "effective";
        if(Set.of("submitted","approving","handling","backoffice").contains(state))return "processing";
        if("assign_rejected".equals(state))return "rejected";
        if("assignment_withdrawn".equals(state))return "withdrawn";
        return state;
    }
}
