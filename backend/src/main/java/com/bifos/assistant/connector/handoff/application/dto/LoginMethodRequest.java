package com.bifos.assistant.connector.handoff.application.dto;

import java.util.regex.Pattern;

/**
 * 로그인 카드에서 고른 간편 로그인 요청의 본문이다. {@code id} 는 카드 응답이 준 선택지 번호이고 서버가 그 번호의 단추를 다시 찾아 누른다(in-chat-login 설계
 * 「PR8 단계와 카드」).
 */
public record LoginMethodRequest(String id) {

    private static final Pattern ID = Pattern.compile("[0-9a-f]{8,64}");


    /** 정해진 모양의 번호인가. */
    public boolean valid() {
        return id != null && ID.matcher(id).matches();
    }
}
