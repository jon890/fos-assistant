package com.bifos.assistant.connector.filesend.application.dto;

/**
 * 파일을 보낸 결과다.
 *
 * @param confirmed 보낸 것을 확인했는가. 거짓이면 보냈는지 모른다
 * @param repeated 되풀이한 요청이라 이번에 새로 보내지 않고 앞선 결과를 주었는가
 * @param address 보내기 직전에 연결한 계정에서 읽은 주소
 */
public record FileSent(boolean confirmed, boolean repeated, String address, String fileName) {

    /** 되풀이한 요청에 줄 결과다. */
    public FileSent again() {
        return new FileSent(confirmed, true, address, fileName);
    }
}
