package com.bifos.assistant.browser.application.service;

import com.bifos.assistant.browser.application.UserBrowserService;
import com.bifos.assistant.browser.config.BrowserProperties;
import com.bifos.assistant.browser.config.BrowserSeatProperties;
import com.bifos.assistant.browser.domain.BrowserKey;
import com.bifos.assistant.browser.domain.UserBrowser;
import com.bifos.assistant.browser.domain.type.UserBrowserStatus;
import com.bifos.assistant.browser.infra.repository.UserBrowserRepository;
import com.bifos.assistant.shared.config.LiveProperties;
import java.time.Clock;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.stream.IntStream;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * 일에 브라우저 자리를 배정하고 돌려받는다(docs/features/browser/browser-per-subtask/design.md 의 「배정과 대기」). 한 사람은
 * {@link BrowserSeatProperties#maxPerUser}, 가족은 {@link BrowserProperties#maxRunning}, 평가 전용 사용자는 모두 합쳐
 * {@link #EVALUATION_MAX_RUNNING} 까지다.
 *
 * <p>배정한 자리는 켜기 전부터 센다. 세기와 배정 사이에 다른 배정이 끼지 않게 이 빈이 배정을 하나씩 처리한다. Control Plane 이 하나라 메모리 잠금으로 충분하다.
 */
@Component
@RequiredArgsConstructor
public class BrowserSeats {

    /** 평가 전용 사용자 전체가 함께 켤 수 있는 브라우저 수다(evaluation-user-access 스펙 DECISION13). 설정 값으로 두지 않는다. */
    public static final int EVALUATION_MAX_RUNNING = 1;

    private static final List<UserBrowserStatus> COUNTED = List.of(UserBrowserStatus.STARTING, UserBrowserStatus.RUNNING, UserBrowserStatus.STOPPING);

    private final UserBrowserRepository browsers;
    private final LiveProperties<BrowserSeatProperties> seats;
    private final LiveProperties<BrowserProperties> properties;
    private final TransactionTemplate transactions;
    private final Clock clock;


    /**
     * 그 일에 빈 자리를 배정한다. 이미 배정했으면 쓰던 자리 그대로다. 켜기나 끄기는 하지 않는다.
     *
     * @return 배정한 자리. 그 사람의 몫이나 전체 몫이 차서 배정하지 못했으면 비어 있다
     */
    public synchronized Optional<UserBrowser> assign(BrowserKey browserKey) {
        requireNoTransaction();
        return Optional.ofNullable(transactions.execute(status -> {
            List<UserBrowser> owned = browsers.findByUserIdOrderBySeatNoAsc(browserKey.userId());
            Optional<UserBrowser> held = owned.stream().filter(seat -> browserKey.work().equals(seat.workKey())).findFirst();
            return held.orElseGet(() -> take(browserKey, owned));
        }));
    }


    /** 그 일이 쓰던 자리를 돌려받는다. 배정한 자리가 없으면 아무것도 하지 않는다. 컨테이너를 끄는 일은 부르는 쪽이 먼저 한다. */
    public synchronized void release(BrowserKey browserKey) {
        requireNoTransaction();
        transactions.executeWithoutResult(status -> browsers.findByUserIdAndWorkKey(browserKey.userId(), browserKey.work())
            .ifPresent(seat -> seat.release(clock.instant())));
    }


    /** 그 일에 배정한 자리다. */
    public Optional<UserBrowser> of(BrowserKey browserKey) {
        return browsers.findByUserIdAndWorkKey(browserKey.userId(), browserKey.work());
    }


    /** 자리를 받은 일을 먼저 받은 순서로 돌려준다. 서버가 다시 뜰 때 읽는다. */
    public List<BrowserKey> assigned() {
        return browsers.findByWorkKeyIsNotNullOrderByAssignedAtAscIdAsc().stream().map(seat -> new BrowserKey(seat.userId(), seat.workKey())).toList();
    }


    private UserBrowser take(BrowserKey browserKey, List<UserBrowser> owned) {
        // 앞 일이 돌려준 뒤 아직 켜져 있는 자리는 이미 상한에 들어 있다. 그 자리를 이어 쓰면 수가 늘지 않는다
        Optional<UserBrowser> warm = owned.stream().filter(seat -> seat.free() && seat.occupied()).findFirst();
        if (warm.isPresent()) {
            return assign(warm.get(), browserKey);
        }
        if (owned.stream().filter(UserBrowser::occupied).count() >= seats.current().maxPerUser() || !hasRoom(browserKey.userId())) {
            return null;
        }
        return assign(
            owned.stream().filter(UserBrowser::free).findFirst().orElseGet(() -> seat(browserKey.userId(), nextNo(owned))), browserKey);
    }


    private UserBrowser assign(UserBrowser seat, BrowserKey browserKey) {
        seat.assign(browserKey.work(), clock.instant());
        return browsers.saveAndFlush(seat);
    }


    private UserBrowser seat(Long userId, int seatNo) {
        Instant now = clock.instant();
        return UserBrowser.seat(userId, seatNo, UserBrowserService.profileKey(userId, seatNo), now);
    }


    private boolean hasRoom(Long userId) {
        return browsers.ownerIsEvaluation(userId)
            ? browsers.countOccupiedOfEvaluation(COUNTED, UserBrowserStatus.FAILED) < EVALUATION_MAX_RUNNING
            : browsers.countOccupiedOfFamily(COUNTED, UserBrowserStatus.FAILED) < properties.current().maxRunning();
    }


    private static int nextNo(List<UserBrowser> owned) {
        return IntStream.iterate(1, no -> no + 1).filter(no -> owned.stream().noneMatch(seat -> seat.seatNo() == no)).findFirst().orElseThrow();
    }


    /** 열린 트랜잭션 안에서 부르면 배정 잠금과 DB 잠금의 순서가 뒤집혀 서로 기다릴 수 있다. */
    private static void requireNoTransaction() {
        if (TransactionSynchronizationManager.isActualTransactionActive()) {
            throw new IllegalStateException("browser seats must not be assigned inside a transaction");
        }
    }
}
