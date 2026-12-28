package com.bifos.assistant.connector.filesend.application.dto;

/**
 * 파일을 보낸 결과다.
 *
 * @param confirmed 보낸 것을 확인했는가. 거짓이면 보냈는지 모른다
 * @param address 보내기 직전에 연결한 계정에서 읽은 주소
 */
public record FileSent(boolean confirmed, String address, String fileName) {
}
