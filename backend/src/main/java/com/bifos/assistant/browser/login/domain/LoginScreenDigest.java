package com.bifos.assistant.browser.login.domain;

import java.util.List;

/**
 * 로그인 판단에 보이는 화면 요약이다(docs/features/browser/in-chat-login/design.md 의 「PR8 화면 요약」). 입력 칸의 값은 없다. 판단 답의 번호는 이
 * 요약의 글 덩어리와 요소 번호만 가리킨다. {@link #toString()} 은 화면 글을 내지 않는다.
 *
 * @param texts 보이는 글 덩어리
 * @param elements 보이는 누를 수 있는 요소와 입력 칸
 */
public record LoginScreenDigest(List<Text> texts, List<Element> elements) {

    public LoginScreenDigest {
        texts = List.copyOf(texts);
        elements = List.copyOf(elements);
    }


    /** 글 덩어리 하나다. */
    public record Text(int n, String text) {
    }

    /**
     * 요소 하나다. {@code tag} 는 소문자 태그, {@code type} 은 입력 칸과 단추의 소문자 {@code type} 이고 없으면 빈 글이다. {@code role} 은
     * {@code role} 속성이고 없으면 빈 글이다.
     */
    public record Element(int n, String tag, String type, String role, String label) {
    }


    @Override
    public String toString() {
        return "LoginScreenDigest[texts=" + texts.size() + ", elements=" + elements.size() + "]";
    }
}
