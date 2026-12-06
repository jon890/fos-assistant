package com.bifos.assistant.connector.handoff.application.dto;

/**
 * 로그인 카드에서 고른 간편 로그인 요청의 본문이다. {@code label} 은 카드 응답이 준 단추 글이고 서버가 같은 글의 단추를 다시 찾아 누른다.
 * {@code name} 은 그 단추에서 뗀 이름이다(in-chat-login 설계 「PR7 고른 단추와 새 탭, 팝업」).
 */
public record LoginMethodRequest(String name, String label) {

    /** 글 하나의 상한이다. 카드 응답의 단추 글 상한과 같다. */
    public static final int MAX_LENGTH = 40;


    /** 정해진 길이 안의 글이고 제어 문자가 없는가. */
    public boolean valid() {
        return text(name) && text(label) && label.contains(name);
    }


    private static boolean text(String value) {
        return value != null && !value.isBlank() && value.length() <= MAX_LENGTH && value.chars().noneMatch(Character::isISOControl);
    }
}
