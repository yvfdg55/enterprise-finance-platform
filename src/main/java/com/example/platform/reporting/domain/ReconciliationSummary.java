package com.example.platform.reporting.domain;

import java.util.List;

public record ReconciliationSummary(boolean cleanForEnabledRules, int enabledRuleCount,
        int findingCount, List<String> blockedRuleIds) {
    public ReconciliationSummary { blockedRuleIds = List.copyOf(blockedRuleIds); }
}
