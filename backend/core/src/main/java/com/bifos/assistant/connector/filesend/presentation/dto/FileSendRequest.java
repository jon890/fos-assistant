package com.bifos.assistant.connector.filesend.presentation.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import java.util.UUID;

/**
 * @param fileId 내 파일의 번호. 남의 번호는 없는 번호와 같은 응답이다
 * @param requestId 단추를 누를 때마다 새로 만드는 번호. 같은 번호가 다시 오면 보내지 않고 앞선 결과를 준다
 */
public record FileSendRequest(@NotBlank String connectorId, @NotNull Long fileId, @NotNull UUID requestId) {
}
