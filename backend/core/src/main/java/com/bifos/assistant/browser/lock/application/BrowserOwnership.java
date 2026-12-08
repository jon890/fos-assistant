package com.bifos.assistant.browser.lock.application;

import com.bifos.assistant.browser.lock.application.dto.BrowserOwner;
import com.bifos.assistant.browser.lock.application.dto.BrowserOwnerChanged;
import com.bifos.assistant.browser.lock.application.dto.HumanCharge;
import java.util.LinkedHashMap;
import java.util.Map;
import lombok.RequiredArgsConstructor;
import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Component;

/**
 * 사용자마다 브라우저의 주인(비서, 승인한 실행, 사람, 없음)을 답한다(docs/features/browser/browser-lock/design.md 의 「주인 판정」,
 * ADR-20261208 / browser-owner).
 *
 * <p>사람 차지가 가장 앞이고, 그다음 가져오기를 막는 승인한 실행, 그다음 차례 줄의 쥔 쪽이다. 사람 차지와 승인 실행은 {@link BrowserHumanCharge} 의
 * 마지막 판정을, 비서는 차례 줄의 메모리를 읽어 원격 화면의 입력마다 바로 답한다.
 */
@Component
@RequiredArgsConstructor
public class BrowserOwnership {

    private final BrowserHumanCharge charge;
    private final BrowserTurns turns;


    /** 지금 주인이다. 사람 차지와 승인 실행은 마지막 판정을 쓴다. */
    public BrowserOwner owner(Long userId) {
        HumanCharge known = charge.cached(userId);
        if (known.human()) {
            return BrowserOwner.HUMAN;
        }
        if (known.approved()) {
            return BrowserOwner.APPROVED;
        }
        return turns.holder(userId).isPresent() ? BrowserOwner.AGENT : BrowserOwner.NONE;
    }


    /** 사람 차지와 승인 실행을 다시 읽은 뒤의 주인이다. 열린 화면의 탭 확인이 부른다. */
    public BrowserOwner refreshed(Long userId) {
        charge.refresh(userId);
        return owner(userId);
    }


    /** 지금 사람이 브라우저를 쥐었는가. DB 를 읽는다. 중계와 Control Plane 브라우저 도구의 거절이 쓴다. */
    public boolean human(Long userId) {
        return charge.human(userId);
    }


    /** 사람이 "직접 할게요" 로 가져갔는가. DB 를 읽는다. 넘기기 카드의 사람 차지는 들지 않는다. 그 카드를 닫으며 이어 가는 길이 쓴다. */
    public boolean taken(Long userId) {
        return charge.read(userId).taken();
    }


    /**
     * 화면의 {@code hold} 사건 본문이다. {@code human} 은 주인이 사람(가져오기와 넘기기 카드 모두), {@code approved} 는 주인이 가져오기를 막는 승인한
     * 실행이다(설계 DECISION16).
     */
    public static Map<String, Object> view(BrowserOwner owner) {
        Map<String, Object> view = new LinkedHashMap<>();
        view.put("human", owner == BrowserOwner.HUMAN);
        view.put("approved", owner == BrowserOwner.APPROVED);
        return view;
    }


    /** 사람 차지 동안 원격 화면에 입력했다. 로그인 카드의 10분을 이어 센다. */
    public void humanInput(Long userId) {
        charge.humanInput(userId);
    }


    @EventListener
    public void onOwnerChanged(BrowserOwnerChanged event) {
        charge.refresh(event.userId());
    }
}
