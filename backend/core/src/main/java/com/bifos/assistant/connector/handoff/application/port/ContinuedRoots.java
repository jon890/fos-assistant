package com.bifos.assistant.connector.handoff.application.port;

/**
 * 로그인 카드를 마치고 이어 가는 turn 의 새 루트 실행을 알린다(docs/features/proactive/briefing-personalization/design.md 의 「로그인 줄과 이어 하기(PR3)」).
 *
 * <p>아침 브리핑의 로그인 줄에서 [이어 하기] 로 연 읽기 turn 은 브라우저 범위가 그 웹 서비스 하나다. 그 turn 이 띄운 로그인 카드를 마치면 새 turn 과 새 루트
 * 실행이 열리는데, 이 새 루트도 같은 범위여야 한다. {@code connector} 는 브리핑을 모르므로 포트로 두고 {@code task} 가 구현한다.
 */
public interface ContinuedRoots {

    /**
     * 카드를 띄운 실행의 루트가 웹 항목의 읽기 turn 이면 새 루트도 그 항목에 더한다. 새 turn 을 Hermes 로 보내기 전에 부르고, 돌아오기 전에 커밋한다. 아니면
     * 아무것도 하지 않는다. 던지지 않는다.
     *
     * @param previousRootId 카드를 띄운 실행의 루트 실행
     * @param rootId 이어 가는 turn 의 루트 실행
     */
    void continued(Long userId, Long previousRootId, Long rootId);


    /**
     * 이어 가는 turn 의 앞 실행을 확인하지 못했다. 앞 실행이 읽기 turn 이었을 수 있으므로 새 루트의 브라우저 도구를 막는다. 던지지 않는다.
     *
     * @param rootId 이어 가는 turn 의 루트 실행. 모르면 그 turn 의 실행 번호
     */
    void unknown(Long rootId);
}
