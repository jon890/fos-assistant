package com.bifos.assistant.chat.artifact.application.dto;

import java.util.List;

/** 지운 번호와 지우지 못한 번호, 지우기를 마친 뒤의 용량이다. */
public record ArtifactVaultDeletionResult(List<Long> deleted, List<Long> failed, ArtifactVaultUsage usage) {
}
