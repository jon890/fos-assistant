package com.bifos.assistant.chat.purge.application.service;

import com.bifos.assistant.chat.conversation.domain.type.ConversationPurpose;
import com.bifos.assistant.chat.conversation.infra.ConversationRepository;
import com.bifos.assistant.chat.purge.application.port.CheckRunHolds;
import com.bifos.assistant.chat.turn.application.TurnCancellation;
import java.time.Clock;
import java.time.Duration;
import java.util.List;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.data.domain.PageRequest;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * 다 쓴 점검 자리를 지운 것으로 적는 정리기다(ADR-20261203 / check-run-spot). 규칙은 {@code docs/features/chat/history-removal/design.md}
 * 의 「살펴보기가 도는 자리(PR1)」 가 갖는다.
 *
 * <p>도는 turn, 도는 실행, 열린 승인, 다음 turn 으로 아직 전하지 않은 승인, 닫지 않은 넘기기가 모두 없는 자리만 지운다. 대화 잠금을 잡은 채
 * 판정하고 써서, 그 사이에 승인 결과를 전하는 turn 이 열리지 못한다. 지운 자리의 본문은 정리 작업({@link ConversationPurger})이 지금처럼
 * 지운다. 판단 피드백 사건과 살펴보기 줄은 지우지 않는다. 사용자가 지운 대화가 아니기 때문이다.
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class CheckRunSpots {

    private final ConversationRepository conversations;
    private final CheckRunHolds holds;
    private final TurnCancellation turns;
    private final TransactionTemplate transactions;
    private final Clock clock;

    /**
     * 정리기가 훑을 때 건너뛰는 갓 만든 자리의 나이다. 살펴보기는 자리를 저장한 뒤 turn 잠금을 잡는데, 그 사이에는 잠금도 도는 실행도 없어 정리기가
     * 먼저 지울 수 있다(rule-68). 갓 만든 자리는 그 살펴보기가 끝날 때 부르는 {@link #tryClose} 가 지운다.
     */
    static final Duration SCAN_GRACE = Duration.ofMinutes(10);

    /** 정리기가 한 차례에 보는 자리 수의 상한이다. 남은 자리는 다음 차례에 본다. */
    static final int SCAN_LIMIT = 200;


    /** 매분 지우지 않은 점검 자리를 본다. 한 자리가 실패해도 다음 자리로 넘어가고 다음 차례에 다시 본다. */
    @Scheduled(cron = "${assistant.chat.purge-cron}")
    public void runScheduled() {
        List<Long> open = conversations.findOpenIdsOfPurpose(
            ConversationPurpose.CHECK_RUN, clock.instant().minus(SCAN_GRACE), PageRequest.of(0, SCAN_LIMIT));
        open.forEach(this::tryClose);
    }


    /**
     * 그 자리를 지울 수 있으면 지운다. 살펴보기가 끝나 잠금을 푼 뒤에도 부른다.
     *
     * @return 지웠다
     */
    public boolean tryClose(Long conversationId) {
        try {
            boolean[] closed = {false};
            turns.runIfIdle(conversationId, () -> closed[0] = closeIfReleased(conversationId));
            return closed[0];
        } catch (RuntimeException ex) {
            log.warn("점검 자리를 지우지 못했다 conversationId={}", conversationId, ex);
            return false;
        }
    }


    /** 붙잡는 승인과 넘기기가 없으면 한 트랜잭션에서 지운다. */
    private boolean closeIfReleased(Long conversationId) {
        Boolean closed = transactions.execute(
            status -> !holds.holds(conversationId) && conversations.closeCheckRun(conversationId, clock.instant()) == 1);
        return Boolean.TRUE.equals(closed);
    }


    /** 매일 깨우기를 건너뛰어 실행 없이 끝난 자리를 바로 지운다. 지우지 못하면 정리기가 다음 차례에 지운다. */
    public void closeUnused(Long conversationId) {
        try {
            transactions.executeWithoutResult(status -> conversations.closeCheckRun(conversationId, clock.instant()));
        } catch (RuntimeException ex) {
            log.warn("쓰지 않은 점검 자리를 지우지 못했다 conversationId={}", conversationId, ex);
        }
    }
}
