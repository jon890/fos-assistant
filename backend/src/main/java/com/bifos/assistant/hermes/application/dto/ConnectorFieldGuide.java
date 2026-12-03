package com.bifos.assistant.hermes.application.dto;

/**
 * 입력 칸 값을 사람이 서비스에서 만드는 방법이다. 대화의 연결 카드가 「만드는 방법」 으로 보인다
 * ({@code docs/features/browser/in-chat-login/design.md} 의 「PR5 연결 칸을 대화에서 받기」).
 *
 * @param url 값을 만드는 서비스 화면의 {@code https://} 주소
 * @param text 그 화면에서 고를 권한과 범위의 짧은 글
 */
public record ConnectorFieldGuide(String url, String text) {
}
