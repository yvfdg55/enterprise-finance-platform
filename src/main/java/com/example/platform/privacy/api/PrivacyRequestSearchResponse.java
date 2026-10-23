package com.example.platform.privacy.api;

import java.util.List;

public record PrivacyRequestSearchResponse(List<PrivacyRequestResponse> requests, long total, int page, int size) {
}
