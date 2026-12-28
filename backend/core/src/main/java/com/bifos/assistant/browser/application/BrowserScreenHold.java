package com.bifos.assistant.browser.application;

import com.bifos.assistant.browser.domain.BrowserSeat;
import com.bifos.assistant.browser.lock.application.BrowserOwnership;
import com.bifos.assistant.browser.lock.application.dto.BrowserOwner;
import com.bifos.assistant.browser.lock.application.dto.BrowserOwnerView;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import lombok.AccessLevel;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;

/**
 * 화면 하나가 보는 브라우저의 주인이다. 사람 입력을 막을지와 {@code owner} 사건을 주인으로 정한다(docs/features/browser/browser-lock/design.md 의 「원격 화면의 입력」 과 「PR2 화면과 API」). 사건은 바뀌었을 때만 보낸다.
 *
 * <p>{@code owner} 사건의 일 이름은 DB 를 읽으므로 주인, 쥔 열쇠, 사람 차지의 종류가 바뀔 때만 다시 읽는다. 부탁받은 차례는 카드를 마치면 다음 카드로
 * 바뀌므로 탭 확인마다 다시 읽는다.
 */
@Slf4j
@RequiredArgsConstructor(access = AccessLevel.PACKAGE)
final class BrowserScreenHold {

    private final BrowserOwnership owners;
    private final BrowserSeat seat;
    /** 화면을 넘긴 카드의 공개 번호다. */
    private final UUID card;
    /** 마지막으로 보낸 {@code owner} 사건과 그때 쥔 열쇠다. */
    private BrowserOwnerView lastOwner;
    private String lastHolder;
    /** 마지막으로 보낸 {@code card} 사건의 값이다. 보낸 적이 없으면 null 이다. */
    private Boolean lastPassed;


    /** 사람 입력을 막는 주인인가. 사람만 입력하므로 비서나 승인한 실행이 쓰는 동안과 아무도 쓰지 않는 동안 모두 막는다. */
    boolean blocksInput() {
        return owners.owner(seat).blocksHuman();
    }


    boolean rejectInput() {
        return owners.rejectInput(seat.userId());
    }


    void finishInput() {
        owners.finishInput(seat.userId());
    }


    /** 사람 차지 동안 들어간 입력을 알린다. 로그인 카드의 10분을 이어 센다. */
    void humanInput() {
        owners.humanInput(seat);
    }


    /** 주인을 다시 읽고 앞서 보낸 것과 다르면 {@code owner} 사건을 전송 대기열에 넣는다. */
    synchronized void send(BrowserScreenOutput output, boolean answering) {
        BrowserOwner owner;
        try {
            owner = owners.refreshed(seat);
        } catch (RuntimeException ex) {
            // 주인을 읽지 못해도 화면은 잇는다. 다음 탭 확인에서 다시 본다
            log.debug("browser screen owner read failed error={}", ex.getClass().getSimpleName());
            return;
        }
        // 웹은 보기 전용일 때 확인 창도 숨긴다. 앞 입력을 마칠 때까지 이 화면에만 답할 차례를 표시한다.
        boolean finishing = answering && owner.blocksHuman();
        if (finishing) {
            owner = BrowserOwner.HUMAN;
        }
        if (owner.blocksHuman()) {
            sendPassed(output);
        }
        sendOwner(output, owner, finishing);
    }


    /** 넘긴 화면이 이미 없는 카드면 웹이 다시 열라고 안내하지 않게 한다. 웹이 주인과 함께 그리도록 {@code owner} 보다 먼저 보낸다. */
    private void sendPassed(BrowserScreenOutput output) {
        boolean passed = owners.screenPassed(seat, card);
        if (lastPassed == null || lastPassed != passed) {
            lastPassed = passed;
            output.offer("card", Map.of("passed", passed));
        }
    }


    private void sendOwner(BrowserScreenOutput output, BrowserOwner owner, boolean finishing) {
        String holder = owner.agentUses() ? owners.holder(seat).orElse(null) : null;
        // 이름은 DB 를 읽는다. 주인이나 쥔 열쇠가 그대로면 다시 읽지 않는다. 사람 차지는 부탁 카드가 바뀌므로 다시 본다
        if (lastOwner != null && lastOwner.owner() == owner && Objects.equals(holder, lastHolder) && owner != BrowserOwner.HUMAN) {
            return;
        }
        BrowserOwnerView next = finishing ? new BrowserOwnerView(BrowserOwner.HUMAN, BrowserOwnerView.HANDED, null, 0) : owners.view(seat);
        lastHolder = holder;
        if (next.equals(lastOwner)) {
            return;
        }
        lastOwner = next;
        output.offer("owner", next);
    }
}
