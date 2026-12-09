package com.bifos.assistant.browser.application.port;

import com.bifos.assistant.browser.lock.application.dto.HumanCharge;

/**
 * 브라우저 차례 줄의 열쇠가 가리키는 일이 아직 브라우저를 쓰는지 묻는다. {@code browser} 는 실행과 하위 작업, 넘기기를 모르므로 위 층이 구현한다.
 * 상태의 뜻은 {@code docs/features/browser/browser-lock/design.md} 의 「차례 줄의 바뀜」 이 갖는다.
 */
public interface BrowserTurnHolders {

    /**
     * 그 열쇠의 일이 지금 어떤 상태인가. 읽지 못하면 {@link HolderState#ACTIVE} 로 보고 차례를 놓지 않는다.
     *
     * @param charge 그 사용자의 지금 사람 차지. 이번 켜기와 가져온 시각으로 그 일의 카드가 사람 차지를 만드는지 정한다
     */
    HolderState state(Long userId, String key, HumanCharge charge);


    /** 차례 줄이 열쇠를 다루는 방법을 정하는 상태다. */
    enum HolderState {
        /** 실행 중이거나 곧 실행한다. 쥔 차례와 줄의 자리를 지킨다 */
        ACTIVE,
        /** 그 일이 띄운 카드가 지금 사람 차지를 만든다. 쥔 쪽이면 맡아 둔 자리로 옮기고, 맡아 둔 자리를 지킨다 */
        HANDED,
        /** 그 일이 띄운 카드가 열려 있지만 사람 차지를 만들지 않는다. 차례 후보로 올리지 않고 맡아 둔 자리에서 뺀다. 탭은 닫지 않는다 */
        PARKED,
        /** 하위 작업이 질문이나 승인을 기다리며 멈췄다. 쥔 쪽이면 놓는다. 탭은 닫지 않는다 */
        IDLE,
        /** 끝났다. 놓고 줄에서 뺀다 */
        GONE
    }
}
