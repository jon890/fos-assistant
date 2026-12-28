package com.bifos.assistant.mcp.tool.file.application.dto;

import org.jspecify.annotations.Nullable;

/**
 * {@code file_space_send} 가 보낸 결과다.
 *
 * @param confirmed 보낸 것을 확인했는가. 거짓이면 보냈는지 모른다
 * @param already 앞선 호출의 결과이고 이번에 새로 보내지 않았는가
 */
public record FileSpaceSent(boolean confirmed, boolean already, SelfFileMailOutcome.Status status, @Nullable String name, @Nullable String address) {
}
