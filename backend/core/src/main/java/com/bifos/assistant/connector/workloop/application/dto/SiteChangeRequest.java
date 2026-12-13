package com.bifos.assistant.connector.workloop.application.dto;

import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;

public record SiteChangeRequest(@NotNull @Pattern(regexp = "SWITCH|KEEP") String choice) {
}
