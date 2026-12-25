package com.bifos.assistant.mcp.tool.conversation.application.dto;

/**
 * {@code conversation_read} 의 인자다.
 *
 * @param message {@code conversation_search} 가 준 번호
 */
public record ConversationReadArguments(long message) {
}
