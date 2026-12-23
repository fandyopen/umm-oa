package com.seal.oa.oa;

import org.springframework.stereotype.Service;
import java.util.Map;

/** Compatibility adapter for the original CRM workspace. */
@Service
public class CrmPersonalWorkspaceService {
    private final PersonalWorkspaceService workspace;
    public CrmPersonalWorkspaceService(PersonalWorkspaceService workspace){this.workspace=workspace;}
    public Map<String,Object> view(Map<String,String> query){return workspace.view("customer",query);}
    public Map<String,Object> detail(long project,Map<String,String> query){return workspace.detail("customer",project,query);}
}
