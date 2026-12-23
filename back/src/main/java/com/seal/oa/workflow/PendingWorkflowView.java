package com.seal.oa.workflow;

import java.lang.annotation.*;

/** Enrich only records already authorized by this business read endpoint.
 * Each entry is a registered entity kind, optionally followed by a colon and an explicit child path. */
@Target(ElementType.METHOD)
@Retention(RetentionPolicy.RUNTIME)
public @interface PendingWorkflowView {
    String[] value();
}
