package com.seal.oa.workflow;

import java.util.Set;

public interface WorkflowActionHandler {

    Set<String> handlerKeys();

    default boolean supports(String handlerKey) {
        return handlerKey != null && handlerKeys().contains(handlerKey);
    }

    default boolean supportsAction(long moduleId, String actionCode) {
        return true;
    }

    default void validateConfiguration(long moduleId, String actionCode, java.util.Map<String, Object> config) {
    }

    default void validate(WorkflowActionContext context) {
    }

    default void submitted(WorkflowActionContext context) {
    }

    default void workflowStateChanged(WorkflowActionContext context, String instanceId,
                                      String businessStatus, String taskId, String taskName) {
    }

    default void withdrawn(WorkflowActionContext context, String instanceId, String taskId, String reason) {
    }

    default void validateCompletion(WorkflowActionContext context, String instanceId,
                                    String taskId, boolean pass, String comment, Long operatorId) {
    }

    default void validateApprovalFields(WorkflowActionContext context, java.util.Map<String, Object> fields,
                                        Long operatorId) {
        if (!fields.isEmpty()) throw new com.seal.oa.common.ApiException(403, "此业务不允许审批人修改申请字段");
    }

    Object execute(WorkflowActionContext context);
}
