package com.bifos.assistant.browser.application.port;

import com.bifos.assistant.browser.lock.application.dto.HumanCharge;
import java.time.Instant;
import java.util.Optional;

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


    /** 차례를 주어도 브라우저를 쓰지 않고 끝날 일인가. 대화를 지운 하위 작업이다. 서버가 대신 브라우저를 켜기 직전에 묻는다. */
    default boolean endsWithoutBrowser(Long userId, String key) {
        return false;
    }


    /** 승인 카드를 띄운 실행의 차례 열쇠다. 해당하는 카드가 없으면 비어 있다. */
    default Optional<String> approvalOrigin(Long userId, String key) {
        return Optional.empty();
    }


    /** 서버 재시작 뒤에도 열린 넘기기 카드에서 자리와 그 시작 시각을 되찾는다. */
    default Optional<HandoffSeat> handoffSeat(Long userId, HumanCharge charge) {
        return Optional.empty();
    }


    record HandoffSeat(String key, Long conversationId, Instant at) {
    }

    /** 차례 줄이 열쇠를 다루는 방법을 정하는 상태다. */
    enum HolderState {
        /** 실행 중이거나 곧 실행한다. 쥔 차례와 줄의 자리를 지킨다 */
        ACTIVE,
        /** 그 일이 띄운 카드가 지금 사람 차지를 만든다. 쥔 쪽이면 맡아 둔 자리로 옮기고, 맡아 둔 자리를 지킨다 */
        HANDED,
        /** 그 일이 띄운 카드가 열려 있지만 사람 차지를 만들지 않는다. 차례 후보로 올리지 않고 맡아 둔 자리에서 뺀다. 탭은 닫지 않는다 */
        PARKED,
        /** 브라우저를 썼던 일이 승인이나 질문의 답을 기다린다 */
        HOLDING,
        /** 하위 작업이 질문이나 승인을 기다리며 멈췄다. 쥔 쪽이면 놓는다. 탭은 닫지 않는다 */
        IDLE,
        /** 끝났다. 놓고 줄에서 뺀다 */
        GONE
    }
}
