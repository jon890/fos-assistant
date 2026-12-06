package com.bifos.assistant.browser.application.port;

/**
 * 브라우저 차례 줄의 열쇠가 가리키는 일이 아직 브라우저를 쓰는지 묻는다. {@code browser} 는 실행과 하위 작업, 넘기기를 모르므로 위 층이 구현한다.
 */
public interface BrowserTurnHolders {

    /** 그 열쇠의 일이 지금 어떤 상태인가. 읽지 못하면 {@link HolderState#ACTIVE} 로 보고 차례를 놓지 않는다. */
    HolderState state(Long userId, String key);


    /** 차례 줄이 열쇠를 다루는 방법을 정하는 상태다. */
    enum HolderState {
        /** 실행 중이거나 곧 실행한다. 쥔 차례와 줄의 자리를 지킨다 */
        ACTIVE,
        /** 실행은 멈췄지만 로그인 넘기기가 열려 있다. 쥔 차례는 로그인 시간만큼 지킨다(스펙 DECISION8, DECISION22) */
        LOGIN,
        /** 끝났거나 사람의 다른 손(질문, 승인)을 기다린다. 차례를 놓고 줄에서 뺀다 */
        GONE
    }
}
