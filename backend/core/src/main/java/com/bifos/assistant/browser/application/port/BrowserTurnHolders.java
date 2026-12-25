package com.bifos.assistant.browser.application.port;

import com.bifos.assistant.browser.domain.BrowserKey;
import com.bifos.assistant.browser.lock.application.dto.HumanCharge;

/**
 * 자리를 쓰는 일이 아직 살아 있는지 묻는다. {@code browser} 는 실행과 하위 작업, 카드를 모르므로 위 층이 구현한다.
 */
public interface BrowserTurnHolders {

    /**
     * 그 일이 지금 어떤 상태인가. 원래 실행 트리와, 그 일의 브라우저를 이어 쓰는 실행까지 본다. 읽지 못하면 예외를 던지고 부르는 쪽은 자리를 놓지 않는다.
     *
     * @param charge 그 브라우저의 지금 사람 차지. 이번에 켠 시각으로 카드와 승인이 지금 화면의 것인지 정한다
     */
    HolderState state(BrowserKey browserKey, HumanCharge charge);


    /** 자리를 어떻게 다룰지 정하는 상태다. */
    enum HolderState {
        /** 실행 중이거나 곧 실행한다. 자리와 조작 차례를 지킨다 */
        ACTIVE,
        /** 카드, 승인이나 질문의 답을 기다린다. 자리는 지키고 조작만 놓는다 */
        WAITING,
        /** 끝났다. 자리를 비운다 */
        GONE
    }
}
