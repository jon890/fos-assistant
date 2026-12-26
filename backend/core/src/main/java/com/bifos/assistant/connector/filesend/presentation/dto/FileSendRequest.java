package com.bifos.assistant.connector.filesend.presentation.dto;

import jakarta.validation.constraints.NotNull;
import java.util.UUID;

/** @param ticket 확인 창을 열 때 받은 표 */
public record FileSendRequest(@NotNull UUID ticket) {
}
