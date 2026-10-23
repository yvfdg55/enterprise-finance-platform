package com.example.platform.workflow.api;

import java.util.List;

public record WorkflowRequestSearchResponse(List<WorkflowRequestResponse> requests, long total, int page, int size) {
    public WorkflowRequestSearchResponse {
        requests = List.copyOf(requests);
    }
}
