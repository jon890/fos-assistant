package com.bifos.assistant.browser.application.service;

import com.bifos.assistant.browser.domain.BrowserSeat;
import com.bifos.assistant.browser.config.BrowserProperties;
import com.bifos.assistant.browser.config.BrowserSeatProperties;
import com.bifos.assistant.browser.domain.type.UserBrowserStatus;
import com.bifos.assistant.browser.infra.repository.UserBrowserRepository;
import com.bifos.assistant.shared.config.LiveProperties;
import com.bifos.assistant.shared.error.ApiException;
import com.bifos.assistant.shared.error.ErrorCode;
import java.util.LinkedHashMap;
import java.util.Map;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.stream.IntStream;
import lombok.RequiredArgsConstructor;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.stereotype.Component;

/**
 * 브라우저 자리를 센다(docs/features/browser/browser-per-subtask/design.md 의 「배정과 대기」). 자리의 수를 정하는 곳은 여기 하나다. 한 사람은
 * {@link BrowserSeatProperties#maxPerUser}, 가족은 {@link BrowserProperties#maxRunning}, 평가 전용 사용자는 모두 합쳐
 * {@link #EVALUATION_MAX_RUNNING} 까지다. 어느 일이 어느 자리를 쓰는지는 차례 줄이 정한다.
 *
 * <p>세는 브라우저는 {@code STARTING}, {@code RUNNING} 과 끄다 실패해 컨테이너가 남은 {@code FAILED} 이고, 그 주인 쪽 몫에 센다.
 */
@Component
@RequiredArgsConstructor
public class BrowserSeats {

    /** 평가 전용 사용자 전체가 함께 켤 수 있는 브라우저 수다(evaluation-user-access 스펙 DECISION13). 설정 값으로 두지 않는다. */
    public static final int EVALUATION_MAX_RUNNING = 1;

    private static final List<UserBrowserStatus> COUNTED = List.of(UserBrowserStatus.STARTING, UserBrowserStatus.RUNNING);

    private final UserBrowserRepository browsers;
    private final LiveProperties<BrowserSeatProperties> seats;
    private final LiveProperties<BrowserProperties> properties;
    private final TransactionTemplate transactions;


    /**
     * 그 사람에게 자리를 하나 더 줄 수 있으면 그 번호다. 켤 자리를 맡아 두지는 않는다. 켤 때 {@link #requireRoom} 이 다시 센다.
     *
     * @param opened 이미 준 자리의 번호
     */
    public Optional<Integer> next(Long userId, Set<Integer> opened) {
        // 상한이 하나인 동안은 DB 를 읽지 않는다
        if (opened.size() >= limit() || !hasRoom(userId)) {
            return Optional.empty();
        }
        return IntStream.iterate(1, no -> no + 1).filter(no -> !opened.contains(no)).boxed().findFirst();
    }


    /** 한 사람이 함께 쓰는 자리의 상한이다. */
    public int limit() {
        return seats.current().maxPerUser();
    }


    /** 자리를 받은 일을 적는다. 서버가 다시 뜬 뒤 그 일의 카드와 이어 갈 실행이 같은 브라우저로 돌아가게 한다. */
    public void received(BrowserSeat seat, String work, Instant at) {
        transactions.executeWithoutResult(status -> {
            browsers.clearOtherSeats(seat.userId(), seat.no(), work);
            browsers.assignSeat(seat.userId(), seat.no(), work, at);
        });
    }


    /** 자리마다 마지막으로 받은 일이다. 먼저 받은 순서다. */
    public Map<BrowserSeat, String> lastReceived() {
        Map<BrowserSeat, String> works = new LinkedHashMap<>();
        browsers.findByWorkKeyIsNotNullOrderByAssignedAtAscIdAsc().forEach(browser -> works.put(browser.seat(), browser.workKey()));
        return works;
    }


    /** 켜는 사용자 쪽 몫이 찼으면 {@code BROWSER_CAPACITY} 를 던진다. 세고 켜기 시작을 적는 사이에 다른 켜기가 끼지 않게 부르는 쪽이 켜기 잠금 안에서 부른다. */
    public void requireRoom(Long userId) {
        if (!hasRoom(userId)) {
            throw new ApiException(ErrorCode.BROWSER_CAPACITY, "too many browsers are running");
        }
    }


    private boolean hasRoom(Long userId) {
        return browsers.ownerIsEvaluation(userId)
            ? browsers.countRunningOfEvaluation(COUNTED, UserBrowserStatus.FAILED) < EVALUATION_MAX_RUNNING
            : browsers.countRunningOfFamily(COUNTED, UserBrowserStatus.FAILED) < properties.current().maxRunning();
    }
}
