package com.bifos.assistant.mcp.tool.file.application.dto;

import com.bifos.assistant.chat.artifact.application.dto.VaultListKind;
import java.time.LocalDate;

/**
 * {@code file_space_search} 의 찾을 조건이다. 인자 모양은 {@code McpFileSpaceCalls} 가 이미 봤다.
 *
 * @param query 찾을 낱말. 없으면 null
 * @param kind 종류. 없으면 null
 * @param from 넣은 날의 시작(포함). 없으면 null
 * @param to 넣은 날의 끝(포함). 없으면 null
 */
public record FileSpaceSearchQuery(String query, VaultListKind kind, LocalDate from, LocalDate to) {
}
