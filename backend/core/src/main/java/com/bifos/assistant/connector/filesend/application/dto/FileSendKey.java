package com.bifos.assistant.connector.filesend.application.dto;

/**
 * 같은 보내기인지 가리는 열쇠다. 열쇠가 같은 요청은 한 번만 보낸다.
 *
 * @param attempt 단추를 누른 한 번이나 비서가 일하는 한 번을 가리키는 값
 */
public record FileSendKey(long userId, String attempt, String connectorId, long fileId) {
}
