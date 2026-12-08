package com.bifos.assistant.browser.application;

import com.bifos.assistant.browser.application.port.BrowserScreenSink;
import com.bifos.assistant.browser.domain.CdpTarget;
import com.bifos.assistant.browser.lock.application.BrowserOwnership;
import com.bifos.assistant.browser.lock.application.dto.BrowserOwner;
import com.bifos.assistant.browser.lock.application.dto.BrowserOwnerView;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.stream.Collectors;
import lombok.AccessLevel;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;

/**
 * 화면 하나가 보는 브라우저의 주인이다. 사람 입력을 막을지와 {@code owner} 사건, 옛 웹을 위한 {@code hold} 사건과 {@code tabs} 사건의 {@code agent}
 * 를 주인으로 정한다(docs/features/browser/browser-lock/design.md 의 「원격 화면의 입력」 과 「PR2 화면과 API」). 사건은 바뀌었을 때만 보낸다.
 *
 * <p>{@code owner} 사건의 일 이름은 DB 를 읽으므로 주인, 쥔 열쇠, 사람 차지의 종류가 바뀔 때만 다시 읽는다. 부탁받은 차례는 카드를 마치면 다음 카드로
 * 바뀌므로 탭 확인마다 다시 읽는다.
 */
@Slf4j
@RequiredArgsConstructor(access = AccessLevel.PACKAGE)
final class BrowserScreenHold {

    private final BrowserOwnership owners;
    private final Long userId;
    private Map<String, Object> last;
    /** 마지막으로 보낸 {@code owner} 사건과 그때 쥔 열쇠다. */
    private BrowserOwnerView lastOwner;
    private String lastHolder;
    /** 마지막으로 보낸 {@code tabs} 사건이 비서가 쓰는 주인으로 그렸는가. */
    private boolean shownBlocked;


    /** 사람 입력을 막는 주인인가. 사람만 입력하므로 비서나 승인한 실행이 쓰는 동안과 아무도 쓰지 않는 동안 모두 막는다. */
    boolean blocksInput() {
        return owners.owner(userId).blocksHuman();
    }


    /** 사람 차지 동안 들어간 입력을 알린다. 로그인 카드의 10분을 이어 센다. */
    void humanInput() {
        if (owners.owner(userId) == BrowserOwner.HUMAN) {
            owners.humanInput(userId);
        }
    }


    /**
     * 주인을 다시 읽고 앞서 보낸 것과 다르면 {@code hold} 와 {@code owner} 사건으로 보낸다.
     *
     * @return 받는 쪽이 끊겼으면 거짓. 보낼 것이 없었으면 참이다
     */
    synchronized boolean send(BrowserScreenSink sink) {
        BrowserOwner owner;
        try {
            owner = owners.refreshed(userId);
        } catch (RuntimeException ex) {
            // 주인을 읽지 못해도 화면은 잇는다. 다음 탭 확인에서 다시 본다
            log.debug("browser screen owner read failed error={}", ex.getClass().getSimpleName());
            return true;
        }
        Map<String, Object> view = BrowserOwnership.view(owner);
        if (!Objects.equals(view, last)) {
            last = view;
            if (!sink.send("hold", view)) {
                return false;
            }
        }
        return sendOwner(sink, owner);
    }


    private boolean sendOwner(BrowserScreenSink sink, BrowserOwner owner) {
        String holder = owner.agentUses() ? owners.holder(userId).orElse(null) : null;
        // 이름은 DB 를 읽는다. 주인이나 쥔 열쇠가 그대로면 다시 읽지 않는다. 사람 차지는 부탁 카드가 바뀌므로 다시 본다
        if (lastOwner != null && lastOwner.owner() == owner && Objects.equals(holder, lastHolder) && owner != BrowserOwner.HUMAN) {
            return true;
        }
        BrowserOwnerView next = owners.view(userId);
        lastHolder = holder;
        if (next.equals(lastOwner)) {
            return true;
        }
        lastOwner = next;
        return sink.send("owner", next);
    }


    /** {@code tabs} 사건 본문이다. 주인이 비서나 승인한 실행이면 모든 탭의 {@code agent} 가 참이다(설계 DECISION16). 옛 웹이 이 표시로 띠를 그린다. */
    synchronized List<Map<String, Object>> tabViews(List<CdpTarget> tabs, String targetId) {
        shownBlocked = owners.owner(userId).agentUses();
        Set<String> agent = shownBlocked ? tabs.stream().map(CdpTarget::id).collect(Collectors.toSet()) : Set.of();
        return BrowserScreenTabs.views(tabs, targetId, agent);
    }


    /** 마지막 {@code tabs} 사건 뒤에 주인이 비서가 쓰는 쪽과 아닌 쪽 사이를 옮겼는가. */
    synchronized boolean ownerMoved() {
        return owners.owner(userId).agentUses() != shownBlocked;
    }
}
