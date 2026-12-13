package com.bifos.assistant.connector.workloop.application.dto;

import java.util.UUID;

public record SiteChangeAnswer(String choice, UUID replacementId) {
}
