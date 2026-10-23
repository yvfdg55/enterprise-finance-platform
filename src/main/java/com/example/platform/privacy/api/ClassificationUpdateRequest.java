package com.example.platform.privacy.api;

import com.example.platform.privacy.domain.DataClassification;
import jakarta.validation.constraints.NotNull;

public record ClassificationUpdateRequest(@NotNull DataClassification classification) {
}
