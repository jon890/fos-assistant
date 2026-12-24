package com.bifos.assistant.connector.handoff.application;

import com.bifos.assistant.connector.action.domain.LoginCardDispatch;
import com.bifos.assistant.browser.login.application.LoginWaits;
import com.bifos.assistant.connector.action.application.dto.ConnectorActionChanged;
import com.bifos.assistant.connector.action.domain.ConnectorAction;
import com.bifos.assistant.connector.action.domain.type.HandoffNeed;
import com.bifos.assistant.connector.action.domain.type.HandoffOutcome;
import com.bifos.assistant.connector.action.infra.ConnectorActionRepository;
import com.bifos.assistant.connector.handoff.infra.ConnectorHandoffRepository;
import com.bifos.assistant.connector.offer.application.SubtaskOfferWaits;
import com.bifos.assistant.connector.offer.infra.ProductOfferRepository;
import com.bifos.assistant.orchestration.application.SubtaskScheduler;
import com.bifos.assistant.shared.concurrent.BackgroundTasks;
import com.bifos.assistant.usage.execution.infra.SubtaskExecutionRepository;
import java.util.EnumSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Component;

/**
 * 넘기기가 닫히거나 승인 줄이 바뀌면, 그 줄이 하위 작업 실행의 것일 때 그 하위 작업의 다시 실행을 청한다(docs/features/agent/multi-task-card/design.md
 * 의 「멈춤과 조용한 이어 가기」 의 부르는 곳 표).
 *
 * <p>「다 했어요」, 대화 안 로그인, 저장한 로그인으로 다시 로그인, 승인 끝, 주인의 {@code UNKNOWN} 확인이 모두 커밋 뒤 {@link ConnectorActionChanged}
 * 를 내므로 여기 한 곳에서 받는다. 상품 고르기 카드가 바뀌어도 카드 번호로 같은 사건을 낸다. 멈춘 줄이 아니면 {@link SubtaskScheduler#requestResume} 이
 * 버린다.
 *
 * <p>닫힌 줄이 로그인 카드이고 그 카드를 따라가던 로그인 넘기기가 있으면 그 넘기기도 여기서 정리한다(docs/features/browser/in-chat-login/design.md 의
 * 「같은 로그인을 기다리는 다른 하위 작업」). 앞 카드가 「다 했어요」 로 닫혔으면 따라가던 넘기기도 같은 끝으로 닫고, 그 닫기가 낸 사건이 다시 여기로 와 기다리던
 * 하위 작업을 다시 실행한다. 앞 카드를 그만뒀거나 다른 까닭으로 닫혔으면 따라가기만 푼다. 그 넘기기는 보통 로그인 카드가 된다.
 */
@Slf4j
@Component
@RequiredArgsConstructor
class ConnectorSubtaskResumeListener {

    /**
     * 다시 찾기의 새 검색이 대신하는 화면 확인이다. 로그인 카드는 진행 중인 로그인을 지키는 만료 경로({@code connector.workloop} 의
     * {@code RetriedLoginCards})가 닫는다. 결제, 마지막 단추, 예상 밖 화면은 사람이 이미 주문했을 수 있어 닫지 않는다.
     */
    private static final Set<HandoffNeed> RETRY_REPLACES = EnumSet.of(HandoffNeed.CAPTCHA, HandoffNeed.DEVICE_CHECK, HandoffNeed.BOT_CHECK);

    private final ConnectorHandoffRepository actions;
    private final ProductOfferRepository offers;
    private final SubtaskExecutionRepository subtaskExecutions;
    private final SubtaskScheduler scheduler;
    private final BackgroundTasks tasks;
    private final SubtaskOfferWaits offerWaits;
    private final ConnectorActionRepository actionRows;
    private final ConnectorHandoffs handoffs;
    private final LoginWaits loginWaits;


    private void request(Long userId, Long originExecutionId, Runnable before) {
        Long subtaskId = subtaskExecutions.findSubtaskId(originExecutionId);
        if (subtaskId != null) {
            // 사건은 다른 트랜잭션이 커밋한 직후의 콜백에서도 온다. 그 자리의 끝난 트랜잭션에 참여하면 전이가 저장되지 않으므로 새 스레드에서 한다.
            tasks.start("subtask-resume-" + subtaskId, () -> {
                before.run();
                scheduler.requestResume(userId, subtaskId);
            });
        }
    }


    /**
     * 다시 찾기를 누른 카드의 하위 작업이 남긴 열린 넘기기를 닫는다. 열린 채면 하위 작업이 사람 손으로 멈춰 다시 실행되지 않는다. 새 검색이 그 넘기기를 대신하므로
     * {@code SUPERSEDED} 로 닫아 넘길 글을 만들지 않고, 이어 갈 실행이 없으니 남긴 탭도 놓는다(docs/features/connectors/purchase-flow/design.md 의
     * 「다시 찾기」).
     */
    private void closeRetriedHandoffs(Long userId, Long originExecutionId, UUID offerId) {
        offerWaits.retriedHandoff(userId, offerId).flatMap(actionRows::findById)
            .filter(action -> action.handoff() != null && action.handoff().need() != null && action.handoff().closedAt() == null)
            .ifPresent(action -> handoffs.close(action, true, HandoffOutcome.SUPERSEDED));
        // 마지막 선택 카드는 준비 기록이 없어 누르기 전에 이 하위 작업이 띄운 넘기기를 본다. 누른 뒤 새 실행이 띄운 넘기기는 사용자가 지금 할 일이라 둔다
        Long subtaskId = subtaskExecutions.findSubtaskId(originExecutionId);
        actions.findOpenOfSubtask(subtaskId).stream()
            .filter(action -> action.status() == null && action.paymentRootId() == null && RETRY_REPLACES.contains(action.handoff().need())
                && offerWaits.retriedSince(subtaskId, action.handoff().at()))
            .forEach(action -> handoffs.close(action, true, HandoffOutcome.SUPERSEDED));
    }


    /** 닫힌 로그인 카드를 따라가던 넘기기를 정리한다. 던지지 않는다. */
    private void settleFollowers(UUID leaderId) {
        try {
            if (!loginWaits.leads(leaderId)) {
                return;
            }
            ConnectorAction leader = actions.findByPublicId(leaderId).orElse(null);
            if (leader == null || leader.handoff() == null || leader.handoff().closedAt() == null) {
                return;
            }
            List<UUID> followers = loginWaits.release(leaderId);
            HandoffOutcome outcome = leader.handoff().outcome();
            if (!HandoffOutcome.continues(outcome) || followers.isEmpty()) {
                return;
            }
            boolean siteBlocked = LoginCardDispatch.BLOCKED.equals(leader.loginDispatch());
            // 사건은 앞 카드를 닫은 트랜잭션의 커밋 콜백에서 온다. 그 자리의 끝난 트랜잭션에 참여하면 닫기가 저장되지 않으므로 새 스레드에서 한다
            tasks.start("login-follower-close", () -> followers.forEach(follower -> closeFollower(follower, outcome, siteBlocked)));
        } catch (RuntimeException ex) {
            log.warn("따라가던 로그인 넘기기를 정리하지 못했다 actionId={}", leaderId, ex);
        }
    }


    /** 앞 카드와 같은 까닭으로 닫는다. 앞 카드의 로그인을 확인하지 못했으면 이 넘기기도 로그인된 것으로 남기지 않고, 사이트가 막았으면 막힘도 남긴다. */
    private void closeFollower(UUID follower, HandoffOutcome outcome, boolean siteBlocked) {
        try {
            actions.findByPublicId(follower)
                .filter(action -> action.handoff() != null && action.handoff().need() == HandoffNeed.LOGIN && action.handoff().closedAt() == null)
                .ifPresent(action -> {
                    if (siteBlocked) {
                        handoffs.closeBlockedFollower(action, outcome);
                    } else {
                        handoffs.close(action, false, outcome);
                    }
                });
        } catch (RuntimeException ex) {
            log.warn("따라가던 로그인 넘기기를 닫지 못했다 actionId={}", follower, ex);
        }
    }


    @EventListener
    public void onChanged(ConnectorActionChanged event) {
        settleFollowers(event.actionId());
        try {
            var action = actions.findByPublicId(event.actionId());
            if (action.isPresent()) {
                var row = action.get();
                if ("site_change".equals(row.toolName()) && row.status() == null
                    || row.handoff() != null && (row.handoff().outcome() == HandoffOutcome.LOGIN_EXPIRED
                        || row.handoff().outcome() == HandoffOutcome.INVALID || row.loginReplacementId() != null)) {
                    return;
                }
                request(action.get().userId(), action.get().originExecutionId(), () -> {
                });
                return;
            }
            // 상품 고르기 카드도 바뀔 때 같은 사건을 낸다(카드 번호). 사람이 고르거나 다시 찾기를 누르면 그 하위 작업이 이어 간다
            // (docs/features/connectors/purchase-flow/design.md 의 「사람이 고를 때」)
            offers.findOwnerAndOriginByPublicId(event.actionId()).ifPresent(found -> request(found.getUserId(), found.getOriginExecutionId(),
                () -> closeRetriedHandoffs(found.getUserId(), found.getOriginExecutionId(), event.actionId())));
        } catch (RuntimeException ex) {
            log.warn("바뀐 줄의 하위 작업을 다시 실행하도록 청하지 못했다 actionId={}", event.actionId(), ex);
        }
    }
}
