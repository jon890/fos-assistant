package com.bifos.assistant.browser.application;

import com.bifos.assistant.browser.application.port.BrowserScreenSink;
import com.bifos.assistant.browser.domain.CdpTarget;
import com.bifos.assistant.browser.lock.application.BrowserOwnership;
import com.bifos.assistant.browser.lock.application.dto.BrowserOwner;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.stream.Collectors;
import lombok.AccessLevel;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;

/**
 * 화면 하나가 보는 브라우저의 주인이다. 사람 입력을 막을지와 {@code hold} 사건, {@code tabs} 사건의 {@code agent} 를 주인으로 정한다
 * (docs/features/browser/browser-lock/design.md 의 「원격 화면의 입력」 과 「PR1 의 화면 호환」). {@code hold} 사건은 바뀌었을 때만 보낸다.
 */
@Slf4j
@RequiredArgsConstructor(access = AccessLevel.PACKAGE)
final class BrowserScreenHold {

    private final BrowserOwnership owners;
    private final Long userId;
    private Map<String, Object> last;
    /** 마지막으로 보낸 {@code tabs} 사건이 막힌 주인으로 그렸는가. */
    private boolean shownBlocked;


    /** 사람 입력을 막는 주인인가. 비서나 승인한 실행이 쓰는 동안은 도구 호출 사이에도 막는다. */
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
     * 주인을 다시 읽고 앞서 보낸 것과 다르면 {@code hold} 사건으로 보낸다.
     *
     * @return 받는 쪽이 끊겼으면 거짓. 보낼 것이 없었으면 참이다
     */
    synchronized boolean send(BrowserScreenSink sink) {
        Map<String, Object> view;
        try {
            view = BrowserOwnership.view(owners.refreshed(userId));
        } catch (RuntimeException ex) {
            // 주인을 읽지 못해도 화면은 잇는다. 다음 탭 확인에서 다시 본다
            log.debug("browser screen owner read failed error={}", ex.getClass().getSimpleName());
            return true;
        }
        if (Objects.equals(view, last)) {
            return true;
        }
        last = view;
        return sink.send("hold", view);
    }


    /** {@code tabs} 사건 본문이다. 주인이 비서나 승인한 실행이면 모든 탭의 {@code agent} 가 참이다(설계 DECISION16). */
    synchronized List<Map<String, Object>> tabViews(List<CdpTarget> tabs, String targetId) {
        shownBlocked = blocksInput();
        Set<String> agent = shownBlocked ? tabs.stream().map(CdpTarget::id).collect(Collectors.toSet()) : Set.of();
        return BrowserScreenTabs.views(tabs, targetId, agent);
    }


    /** 마지막 {@code tabs} 사건 뒤에 주인이 막는 쪽과 아닌 쪽 사이를 옮겼는가. */
    synchronized boolean ownerMoved() {
        return blocksInput() != shownBlocked;
    }
}
