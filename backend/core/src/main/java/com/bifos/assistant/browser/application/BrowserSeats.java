package com.bifos.assistant.browser.application;

import com.bifos.assistant.browser.config.BrowserProperties;
import com.bifos.assistant.browser.domain.BrowserKey;
import com.bifos.assistant.browser.domain.UserBrowser;
import com.bifos.assistant.browser.domain.type.UserBrowserStatus;
import com.bifos.assistant.browser.infra.UserBrowserRepository;
import com.bifos.assistant.shared.config.LiveProperties;
import java.time.Clock;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.stream.IntStream;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * 일에 브라우저 자리를 배정하고 비운다(docs/features/browser/browser-per-subtask/design.md 의 「자리와 배정」). 사용자마다 {@link #PER_USER} 개, 가족은 설정한
 * 상한, 평가 전용 사용자는 모두 합쳐 {@link #EVALUATION_MAX_RUNNING} 개까지다.
 *
 * <p>배정한 자리는 컨테이너를 켜기 전부터 센다. 끄다 실패해 컨테이너가 남은 자리도 실물이 사라질 때까지 센다. 차례 줄({@code BrowserTurns})이 배정 잠금 안에서만
 * 부르므로 세기와 배정 사이에 다른 배정이 끼지 않는다.
 */
@Component
@RequiredArgsConstructor
public class BrowserSeats {

    /** 한 사용자가 함께 쓰는 브라우저 수다(browser-per-subtask 스펙 REQ3). */
    public static final int PER_USER = 4;
    /** 평가 전용 사용자 전체가 함께 켤 수 있는 브라우저 수다(evaluation-user-access 스펙 DECISION13). 설정 값으로 두지 않는다. */
    static final int EVALUATION_MAX_RUNNING = 1;
    private static final List<UserBrowserStatus> COUNTED = List.of(UserBrowserStatus.STARTING, UserBrowserStatus.RUNNING, UserBrowserStatus.STOPPING);
    private final UserBrowserRepository browsers;
    private final LiveProperties<BrowserProperties> properties;
    private final TransactionTemplate transactions;
    private final Clock clock;


    /**
     * 그 일에 빈 자리를 배정한다. 이미 배정했으면 그대로 참이다.
     *
     * @return 사용자 몫이나 전체 몫이 차서 배정하지 못했으면 거짓
     */
    public boolean assign(BrowserKey browserKey) {
        return Boolean.TRUE.equals(transactions.execute(status -> {
            List<UserBrowser> seats = browsers.findByUserIdOrderBySeatNoAsc(browserKey.userId());
            if (seats.stream().anyMatch(seat -> browserKey.work().equals(seat.workKey()))) {
                return true;
            }
            if (seats.stream().filter(BrowserSeats::occupied).count() >= PER_USER || !hasRoom(browserKey.userId())) {
                return false;
            }
            Instant now = clock.instant();
            UserBrowser free = seats.stream().filter(seat -> seat.seatNo() > 0 && !occupied(seat) && seat.status() == UserBrowserStatus.STOPPED)
                .findFirst().orElseGet(() -> UserBrowser.seat(browserKey.userId(), nextNo(seats), UserBrowserService.newProfileKey(), now));
            free.assign(browserKey.work(), UserBrowserService.newProfileKey(), now);
            browsers.saveAndFlush(free);
            return true;
        }));
    }


    /** 배정한 일을 먼저 배정한 순서로 돌려준다. 서버가 다시 뜰 때 읽는다. */
    public List<BrowserKey> assigned() {
        return browsers.findByWorkKeyIsNotNullOrderByAssignedAtAsc().stream().map(UserBrowser::key).flatMap(Optional::stream).toList();
    }


    /** 그 일에 배정한 자리가 있는가. */
    public boolean holds(BrowserKey browserKey) {
        return browsers.find(browserKey).isPresent();
    }


    private boolean hasRoom(Long userId) {
        return browsers.ownerIsEvaluation(userId)
            ? browsers.countRunningOfEvaluation(COUNTED, UserBrowserStatus.FAILED) < EVALUATION_MAX_RUNNING
            : browsers.countRunningOfFamily(COUNTED, UserBrowserStatus.FAILED) < properties.current().maxRunning();
    }


    private static boolean occupied(UserBrowser seat) {
        return seat.workKey() != null || COUNTED.contains(seat.status()) || (seat.status() == UserBrowserStatus.FAILED && seat.containerId() != null);
    }


    private static int nextNo(List<UserBrowser> seats) {
        return IntStream.iterate(1, no -> no + 1).filter(no -> seats.stream().noneMatch(seat -> seat.seatNo() == no)).findFirst().orElseThrow();
    }
}
