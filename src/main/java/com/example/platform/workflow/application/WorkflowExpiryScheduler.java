package com.example.platform.workflow.application;

import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

@Component
public class WorkflowExpiryScheduler {

    private final WorkflowService workflows;

    public WorkflowExpiryScheduler(WorkflowService workflows) {
        this.workflows = workflows;
    }

    @Scheduled(fixedDelayString = "${workflow.expiry.poll-interval:60000}")
    public void expireDueRequests() {
        workflows.expireDueRequests();
    }
}
