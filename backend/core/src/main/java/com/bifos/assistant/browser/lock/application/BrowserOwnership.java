package com.bifos.assistant.browser.lock.application;

import com.bifos.assistant.browser.domain.BrowserSeat;
import com.bifos.assistant.browser.domain.BrowserKey;
import com.bifos.assistant.browser.lock.application.dto.BrowserBusyWork;
import com.bifos.assistant.browser.lock.application.dto.BrowserOwner;
import com.bifos.assistant.browser.lock.application.dto.BrowserOwnerChanged;
import com.bifos.assistant.browser.lock.application.dto.BrowserOwnerView;
import com.bifos.assistant.browser.lock.application.dto.HumanCharge;
import com.bifos.assistant.browser.lock.application.port.BrowserOwnerLabels;
import com.bifos.assistant.browser.login.application.ReloginGate;
import java.time.Instant;
import java.util.Optional;
import java.util.UUID;
import java.util.function.Supplier;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Component;

/**
 * 자리마다 브라우저의 주인(비서, 승인한 실행, 사람, 없음)을 답한다(docs/features/browser/browser-lock/design.md 의 「주인 판정」,
 * ADR-20261208 / browser-owner).
 *
 * <p>사람 차지가 가장 앞이고, 그다음 승인한 실행, 그다음 차례 줄의 쥔 쪽이다. 사람 차지와 승인 실행은 {@link BrowserHumanCharge} 의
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


    /** 그 자리의 지금 주인이다. 사람 차지와 승인 실행은 마지막 판정을 쓴다. */
    public BrowserOwner owner(BrowserSeat seat) {
        HumanCharge known = cached(seat);
        if (known.human()) {
            return BrowserOwner.HUMAN;
        }
        if (known.approved()) {
            return BrowserOwner.APPROVED;
        }
        return turns.holder(seat).isPresent() ? BrowserOwner.AGENT : BrowserOwner.NONE;
    }


    /** 사람 차지와 승인 실행을 다시 읽은 뒤의 주인이다. 열린 화면의 탭 확인이 부른다. */
    public BrowserOwner refreshed(BrowserSeat seat) {
        charge.refresh(seat.userId());
        return owner(seat);
    }


    /** 지금 사람이 그 일의 브라우저를 쥐었는가. 같은 사람의 다른 브라우저를 쥔 것은 세지 않는다. DB 를 읽는다. */
    public boolean human(BrowserKey browserKey) {
        return turns.assignedSeat(browserKey).map(seat -> charge.read(seat.userId()).seat(seat.no()).human()).orElse(true);
    }


    /** 지금 사람이 브라우저를 쥐었는가. DB 를 읽는다. 중계와 Control Plane 브라우저 도구의 거절이 쓴다. */
    public boolean human(Long userId) {
        return charge.human(userId);
    }


    /**
     * 화면 사건 {@code owner} 와 {@code GET /api/v1/browser} 의 {@code owner} 다(설계 「PR2 화면과 API」). 마지막 판정을 쓴다. 이름은 DB 를 읽으므로
     * 부르는 쪽이 주인이 바뀌었을 때만 부른다. 이름을 읽지 못하면 이름 없이 주인만 보낸다.
     */
    public BrowserOwnerView view(BrowserSeat seat) {
        BrowserOwner owner = owner(seat);
        return switch (owner) {
            case NONE -> BrowserOwnerView.NOBODY;
            case HUMAN -> humanView(seat);
            case AGENT, APPROVED -> new BrowserOwnerView(owner, null, turns.holder(seat).flatMap(key -> named(() -> labels().work(seat.userId(), key)))
                .orElse(null), 0);
        };
    }


    /**
     * 그 열쇠가 브라우저를 쓰지 못하게 막은 일이다. 사람이 카드로 쓰는 중이면 그 카드이고, 아니면 그 일이 선 자리의 차례를 쥐었거나 자리를 맡아 둔 일이다. 그 사용자의 줄과 행만 읽으므로 다른
     * 사용자의 일은 나오지 않는다. 막은 일이 없으면 비어 있고, 이름을 찾지 못하면 이름 없이 상태만 준다. DB 를 읽고 카드의 사이트 이름 때문에 브라우저도 부를 수 있어, 시간 제한이 짧은
     * 도구 판정에서는 부르지 않는다.
     */
    public Optional<BrowserBusyWork> busy(Long userId, String key) {
        BrowserSeat seat = turns.seat(new BrowserKey(userId, key));
        HumanCharge known = cached(seat);
        if (known.human()) {
            BrowserOwnerView view = humanView(seat);
            return Optional.of(new BrowserBusyWork(null, view.work(), true, view.more()));
        }
        return turns.blocking(userId, key).filter(held -> !held.equals(key)).map(held -> new BrowserBusyWork(held, named(() -> labels().work(userId, held)).orElse(null),
            turns.awaitsUser(userId, held, known), 0));
    }


    /**
     * 카드가 넘긴 화면이 이미 없는가. 카드가 뜬 뒤 다른 일이 브라우저를 새로 받았거나 브라우저를 다시 켰으면 참이다. 그 카드는 화면을 다시 열어도 사람 차지가 되지 않아 입력을 받지 못한다. 마지막 판정을 쓰고, 카드를 읽지 못하면 거짓이다.
     */
    public boolean screenPassed(BrowserSeat seat, UUID card) {
        Instant since = cached(seat).startedAt();
        return since != null && named(() -> labels().handedAt(seat.userId(), card)).filter(at -> at.isBefore(since)).isPresent();
    }


    /** 쥔 열쇠다. 화면이 이름을 다시 읽을지 정한다. */
    public Optional<String> holder(BrowserSeat seat) {
        return turns.holder(seat);
    }


    private HumanCharge cached(BrowserSeat seat) {
        return charge.cached(seat.userId()).seat(seat.no());
    }


    private BrowserOwnerView humanView(BrowserSeat seat) {
        HumanCharge known = cached(seat);
        if (known.startedAt() == null) {
            return new BrowserOwnerView(BrowserOwner.HUMAN, BrowserOwnerView.HANDED, null, 0);
        }
        return named(() -> labels().handed(seat.userId(), known.cards(), known.startedAt(), known.activeAt()))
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


    /** 사람 차지 동안 원격 화면에 입력했다. 로그인 카드의 10분을 이어 센다. */
    public void humanInput(BrowserSeat seat) {
        if (owner(seat) == BrowserOwner.HUMAN) {
            charge.humanInput(seat);
        }
        turns.humanInput(seat);
    }


    /** 사람이 카드에서 원격 화면을 열었다. 카드 종류와 상관없이 이때부터 10분을 다시 세고 주인을 다시 읽어, 뜬 지 오래된 카드의 화면에도 입력이 들어가게 한다. 승인한 실행이 도는 동안은 보기 전용으로 연다. */
    public void screenOpened(BrowserKey browserKey) {
        turns.assignedSeat(browserKey).ifPresent(charge::screenOpened);
    }


    /** 사람이 카드에서 원격 화면을 연 횟수다. 앞서 읽은 값과 다르면 그사이 사람이 화면을 열었다. 승인한 실행이 도는 동안 보기 전용으로 연 것은 세지 않는다. */
    public long screenOpens(BrowserKey browserKey) {
        return turns.assignedSeat(browserKey).map(charge::screenOpens).orElse(0L);
    }


    /**
     * 사람이 원격 화면에 마지막으로 입력한 시각이다. 어느 화면으로 넣었든 세고, 카드가 닫혀도 지우지 않는다. 서버가 켜진 뒤 입력이 없었으면 빈 값이다.
     */
    public Optional<Instant> lastHumanInput(BrowserKey browserKey) {
        return turns.assignedSeat(browserKey).flatMap(turns::lastHumanInput);
    }


    @EventListener
    public void onOwnerChanged(BrowserOwnerChanged event) {
        charge.refresh(event.userId());
    }
}
