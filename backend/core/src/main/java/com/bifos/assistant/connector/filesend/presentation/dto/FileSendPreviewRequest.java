package com.bifos.assistant.connector.filesend.presentation.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;

/** @param fileId 내 파일의 번호. 남의 번호는 없는 번호와 같은 응답이다 */
public record FileSendPreviewRequest(@NotBlank String connectorId, @NotNull Long fileId) {
}
