package com.bifos.assistant.browser.lock.application;

import com.bifos.assistant.browser.domain.BrowserKey;
import com.bifos.assistant.browser.lock.application.dto.BrowserOwner;
import com.bifos.assistant.browser.lock.application.dto.BrowserOwnerChanged;
import com.bifos.assistant.browser.lock.application.dto.BrowserOwnerView;
import com.bifos.assistant.browser.lock.application.dto.HumanCharge;
import com.bifos.assistant.browser.lock.application.port.BrowserOwnerLabels;
import com.bifos.assistant.browser.login.application.ReloginGate;
import java.time.Instant;
import java.util.Optional;
import java.util.function.Supplier;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Component;

/**
 * 브라우저마다 지금 주인(비서, 승인한 실행, 사람, 없음)을 답한다(docs/features/browser/browser-lock/design.md 의 「주인 판정」,
 * ADR-20261208 / browser-owner).
 *
 * <p>사람 차지가 가장 앞이고, 그다음 차례 줄에서 지금 조작하는 쪽이다. 사람 차지는 {@link BrowserHumanCharge} 의
 * 마지막 판정을, 조작하는 쪽은 차례 줄의 메모리를 읽어 원격 화면의 입력마다 바로 답한다.
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class BrowserOwnership {

    private final ReloginGate gate;
    private final BrowserHumanCharge charge;


    public boolean rejectInput(BrowserKey browserKey) {
        return !gate.reserveInput(browserKey);
    }


    public void finishInput(BrowserKey browserKey) {
        gate.leaveCard(browserKey);
    }


    private final BrowserTurns turns;
    /** 띠의 일 이름이다. {@code connector} 가 구현하고 그 빈이 이 판정에 기대므로 늦게 받는다. */
    private final ObjectProvider<BrowserOwnerLabels> labels;


    /** 지금 주인이다. 사람 차지는 마지막 판정을 쓴다. */
    public BrowserOwner owner(BrowserKey browserKey) {
        if (charge.cached(browserKey).human()) {
            return BrowserOwner.HUMAN;
        }
        return turns.actor(browserKey).map(key -> key.equals(browserKey.work()) ? BrowserOwner.AGENT : BrowserOwner.APPROVED).orElse(BrowserOwner.NONE);
    }


    /** 사람 차지를 다시 읽은 뒤의 주인이다. 열린 화면의 탭 확인이 부른다. */
    public BrowserOwner refreshed(BrowserKey browserKey) {
        charge.refresh(browserKey);
        return owner(browserKey);
    }


    /** 지금 사람이 브라우저를 쥐었는가. DB 를 읽는다. 중계와 Control Plane 브라우저 도구의 거절이 쓴다. */
    public boolean human(BrowserKey browserKey) {
        return charge.human(browserKey);
    }


    /**
     * 화면 사건 {@code owner}다(설계 「PR2 화면과 API」). 마지막 판정을 쓴다. 이름은 DB 를 읽으므로
     * 부르는 쪽이 주인이 바뀌었을 때만 부른다. 이름을 읽지 못하면 이름 없이 주인만 보낸다.
     */
    public BrowserOwnerView view(BrowserKey browserKey) {
        BrowserOwner owner = owner(browserKey);
        return switch (owner) {
            case NONE -> BrowserOwnerView.NOBODY;
            case HUMAN -> humanView(browserKey);
            case AGENT, APPROVED -> new BrowserOwnerView(owner, turns.actor(browserKey).flatMap(key -> named(() -> labels().work(browserKey, key)))
                .orElse(null), 0);
        };
    }


    /** 쥔 열쇠다. 화면이 이름을 다시 읽을지 정한다. */
    public Optional<String> actor(BrowserKey browserKey) {
        return turns.actor(browserKey);
    }


    private BrowserOwnerView humanView(BrowserKey browserKey) {
        HumanCharge known = charge.cached(browserKey);
        if (known.startedAt() == null) {
            return new BrowserOwnerView(BrowserOwner.HUMAN, null, 0);
        }
        return named(() -> labels().handed(browserKey, known.startedAt(), known.activeAt()))
            .map(handed -> new BrowserOwnerView(BrowserOwner.HUMAN, handed.work(), handed.more()))
            .orElseGet(() -> new BrowserOwnerView(BrowserOwner.HUMAN, null, 0));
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


    /** 사람 차지 동안 원격 화면에 입력했다. 로그인 카드의 10분을 이어 센다. */
    public void humanInput(BrowserKey browserKey) {
        if (owner(browserKey) == BrowserOwner.HUMAN) {
            charge.humanInput(browserKey);
        }
        turns.humanInput(browserKey);
    }


    /**
     * 사람이 카드에서 원격 화면을 열었다. 이때부터 로그인 카드의 10분을 다시 세고 주인을 다시 읽어, 뜬 지 오래된 카드의 화면에도 입력이 들어가게 한다. 승인한 실행이
     * 도는 동안은 시각을 남기지 않고 보기 전용으로 연다.
     */
    public void screenOpened(BrowserKey browserKey) {
        if (owner(browserKey) != BrowserOwner.APPROVED) {
            charge.humanInput(browserKey);
        }
        charge.refresh(browserKey);
    }


    /** 사람이 원격 화면에 마지막으로 입력한 시각이다. 카드가 닫혀도 지우지 않는다. 자리를 받은 뒤 입력이 없었으면 빈 값이다. */
    public Optional<Instant> lastHumanInput(BrowserKey browserKey) {
        return turns.lastHumanInput(browserKey);
    }


    @EventListener
    public void onOwnerChanged(BrowserOwnerChanged event) {
        charge.refresh(event.browserKey());
    }
}
