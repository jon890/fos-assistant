package com.bifos.assistant.browser.lock.application;

import com.bifos.assistant.browser.lock.application.dto.BrowserOwner;
import com.bifos.assistant.browser.lock.application.dto.BrowserOwnerChanged;
import com.bifos.assistant.browser.lock.application.dto.BrowserOwnerView;
import com.bifos.assistant.browser.lock.application.dto.HumanCharge;
import com.bifos.assistant.browser.lock.application.port.BrowserOwnerLabels;
import com.bifos.assistant.browser.login.application.ReloginGate;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Optional;
import java.util.function.Supplier;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Component;

/**
 * 사용자마다 브라우저의 주인(비서, 승인한 실행, 사람, 없음)을 답한다(docs/features/browser/browser-lock/design.md 의 「주인 판정」,
 * ADR-20261208 / browser-owner).
 *
 * <p>사람 차지가 가장 앞이고, 그다음 가져오기를 막는 승인한 실행, 그다음 차례 줄의 쥔 쪽이다. 사람 차지와 승인 실행은 {@link BrowserHumanCharge} 의
 * 마지막 판정을, 비서는 차례 줄의 메모리를 읽어 원격 화면의 입력마다 바로 답한다.
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class BrowserOwnership {

    private final ReloginGate gate;
    private final BrowserHumanCharge charge;


    public boolean rejectInput(Long userId) {
        return !gate.reserveInput(userId);
    }


    public void finishInput(Long userId) {
        gate.leaveCard(userId);
    }


    private final BrowserTurns turns;
    /** 띠의 일 이름이다. {@code connector} 가 구현하고 그 빈이 이 판정에 기대므로 늦게 받는다. */
    private final ObjectProvider<BrowserOwnerLabels> labels;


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
     * 화면 사건 {@code owner} 와 {@code GET /api/v1/browser} 의 {@code owner} 다(설계 「PR2 화면과 API」). 마지막 판정을 쓴다. 이름은 DB 를 읽으므로
     * 부르는 쪽이 주인이 바뀌었을 때만 부른다. 이름을 읽지 못하면 이름 없이 주인만 보낸다.
     */
    public BrowserOwnerView view(Long userId) {
        BrowserOwner owner = owner(userId);
        return switch (owner) {
            case NONE -> BrowserOwnerView.NOBODY;
            case HUMAN -> humanView(userId);
            case AGENT, APPROVED -> new BrowserOwnerView(owner, null, turns.holder(userId).flatMap(key -> named(() -> labels().work(userId, key)))
                .orElse(null), 0);
        };
    }


    /** 쥔 열쇠다. 화면이 이름을 다시 읽을지 정한다. */
    public Optional<String> holder(Long userId) {
        return turns.holder(userId);
    }


    private BrowserOwnerView humanView(Long userId) {
        HumanCharge known = charge.cached(userId);
        if (known.taken() || known.startedAt() == null) {
            return new BrowserOwnerView(BrowserOwner.HUMAN, BrowserOwnerView.TAKEN, null, 0);
        }
        return named(() -> labels().handed(userId, known.startedAt(), known.activeAt()))
            .map(handed -> new BrowserOwnerView(BrowserOwner.HUMAN, BrowserOwnerView.HANDED, handed.work(), handed.more()))
            .orElseGet(() -> new BrowserOwnerView(BrowserOwner.HUMAN, BrowserOwnerView.HANDED, null, 0));
    }


    private BrowserOwnerLabels labels() {
        return labels.getObject();
    }


    private static <T> Optional<T> named(Supplier<Optional<T>> read) {
        try {
            return read.get();
        } catch (RuntimeException ex) {
            log.debug("browser owner label read failed kind={}", ex.getClass().getSimpleName());
            return Optional.empty();
        }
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
        if (owner(userId) == BrowserOwner.HUMAN) {
            charge.humanInput(userId);
        }
        turns.humanInput(userId);
    }


    @EventListener
    public void onOwnerChanged(BrowserOwnerChanged event) {
        charge.refresh(event.userId());
    }
}
