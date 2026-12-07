package com.bifos.assistant.chat.turn.application.port;

/**
 * 기능 설정을 끈 채 뜬 테스트 서버에서 그 사용자에게만 답 중 글 판단을 켠 목록이다(docs/features/chat/mid-turn-message/design.md 의 「검증 전략」).
 *
 * <p>테스트 지원 경로({@code assistant.test-support.enabled})가 켜졌을 때만 {@code testFixtures} 의 구현이 빈으로 뜬다. 운영에는 구현이 없어 목록은 늘
 * 비어 있다.
 */
public interface MidTurnTestUsers {

    boolean contains(Long userId);
}
