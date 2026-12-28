package com.bifos.assistant.mcp.tool.file.application.dto;

import org.jspecify.annotations.Nullable;

/**
 * {@code file_space_send} 가 보낸 결과다.
 *
 * @param confirmed 보낸 것을 확인했는가. 거짓이면 보냈는지 모른다
 */
public record FileSpaceSent(boolean confirmed, SelfFileMailOutcome.Status status, @Nullable String name, @Nullable String address) {
}
