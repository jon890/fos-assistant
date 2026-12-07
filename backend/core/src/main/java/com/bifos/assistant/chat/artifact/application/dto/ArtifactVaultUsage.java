package com.bifos.assistant.chat.artifact.application.dto;

/** 보관 용량이다. 남은 용량이 파일 하나 상한보다 작으면 가득 찬 것으로 본다. */
public record ArtifactVaultUsage(long usedBytes, long quotaBytes, boolean full) {
}
