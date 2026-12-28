package com.bifos.assistant.proactive.check.application;

import com.bifos.assistant.chat.purge.application.service.CheckRunSpots;
import com.bifos.assistant.chat.turn.application.ChatService;
import com.bifos.assistant.chat.turn.application.ConversationEventHub;
import com.bifos.assistant.chat.turn.application.ConversationNotices;
import com.bifos.assistant.chat.turn.application.TurnCancellation;
import com.bifos.assistant.chat.turn.application.TurnHandle;
import com.bifos.assistant.chat.turn.application.dto.ChatEvent;
import com.bifos.assistant.proactive.check.application.dto.ProactiveCheckEnded;
import com.bifos.assistant.shared.auth.CurrentUser;
import com.bifos.assistant.shared.error.ApiException;
import com.bifos.assistant.shared.error.ErrorCode;
import com.bifos.assistant.usage.execution.infra.AgentExecutionRepository;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.stereotype.Component;

/**
 * 시작한 살펴보기의 turn 을 돌리고 끝을 정리한다. {@link ProactiveCheckService} 가 잠금을 잡고 줄을 저장한 뒤 가상 스레드에서 부른다.
 */
@Slf4j
@Component
@RequiredArgsConstructor
class ProactiveCheckRunner {

    private final ChatService chat;
    private final ConversationEventHub hub;
    private final ConversationNotices notices;
    private final TurnCancellation turns;
    private final CheckRunSpots spots;
    private final CheckResultMessages resultMessages;
    private final AgentExecutionRepository executions;
    private final CheckFeedback feedback;
    private final ApplicationEventPublisher events;


    /**
     * turn 을 돌리고, 어떻게 끝나든 잠금을 풀기 전에 끝을 정리한다. 정리는 {@link #finish} 가 한다. 정리가 실패해도 잠금은 푼다.
     */
    void run(CurrentUser owner, Long conversationId, TurnHandle handle, ProactiveCheckRun run) {
        boolean returned = false;
        RuntimeException failure = null;
        try {
            chat.runProactiveCheck(owner, conversationId, handle, run, event -> hub.publish(conversationId, event));
            returned = true;
        } catch (RuntimeException ex) {
            failure = ex;
        } finally {
            try {
                finish(conversationId, handle, run, returned, failure);
            } finally {
                turns.close(handle);
                if (returned) {
                    // 잠금을 푼 뒤, 자리 정리 전에 적는다. 정리 뒤면 실행 사건의 detail 이 비워진다(check-result-message 설계 DECISION13)
                    recordQuietly(() -> resultMessages.write(run, conversationId), conversationId);
                }
                if (!run.rollsRoom()) {
                    // 잠금을 푼 뒤에 본다. 승인을 기다리거나 결과를 전하는 turn 이 열렸으면 정리기가 나중에 지운다
                    spots.tryClose(conversationId);
                }
            }
        }
    }


    /**
     * 끝난 살펴보기를 문서의 「끝날 때」 순서로 정리한다. 잠금을 풀기 전에 부른다. 잠금을 풀면 닫기 리스너가 곧바로 다음 turn 을 정하므로,
     * 그 전에 위임 결과를 전했다고 적어 두어야 점검 대화에 자동 turn 이 열리지 않는다.
     *
     * <p>시간 상한 스레드를 끝내고, 돌아온 turn 이면 제안을 저장하고, 위임 수와 함께 줄을 적고, 그 트리의 위임 결과를 전했다고 적고,
     * 끝났다는 사건을 낸다. 각 단계가 실패해도 다음 단계로 넘어간다.
     *
     * <p>예외로 끝났어도 상한에 닿았거나 사용자의 중지가 확정됐으면 멈춘 것으로 적고 실패 알림 줄을 남기지 않는다. 실행 줄이 이미
     * {@code FAILED} 로 적혀 멈춤 알림 줄이 저장되지 않았으면 여기서 남긴다. 알림 줄은 한 살펴보기에 하나다.
     *
     * @param returned turn 이 예외 없이 돌아왔다
     * @param failure turn 이 던진 예외. 돌아왔거나 {@link Error} 로 끝났으면 null 이다
     */
    private void finish(
        Long conversationId, TurnHandle handle, ProactiveCheckRun run, boolean returned, RuntimeException failure) {
        recordQuietly(run::close, conversationId);
        Long rootId = run.rootExecutionId();
        int delegations = rootId == null ? 0 : countDelegations(rootId, conversationId);
        if (returned) {
            // 돌아왔으면 답 메시지는 저장됐다. 답을 저장하지 못한 turn 은 예외로 끝나 제안과 보고를 남기지 않는다.
            recordQuietly(run::answerSaved, conversationId);
            recordQuietly(() -> run.record(delegations), conversationId);
            recordQuietly(run::ended, conversationId);
        } else if (run.limitStopped() || turns.isStopConfirmed(handle)) {
            log.info("멈춘 살펴보기가 예외로 끝났다 conversationId={}", conversationId, failure);
            String stoppedNotice = run.stoppedNoticeSaved() ? null : run.stoppedNotice();
            if (stoppedNotice != null) {
                recordQuietly(() -> notices.post(conversationId, stoppedNotice), conversationId);
            }
            recordQuietly(() -> run.record(delegations), conversationId);
            recordQuietly(
                () -> notices.publicIdOf(conversationId)
                    .ifPresent(
                        publicId -> hub.publish(conversationId, ChatEvent.stopped(publicId, null, rootId))),
                conversationId);
        } else {
            String code = failure instanceof ApiException api ? api.code().name() : ErrorCode.INTERNAL_ERROR.name();
            log.warn("살펴보기가 실패했다 conversationId={} code={}", conversationId, code, failure);
            recordQuietly(() -> run.recordFailure(code, delegations), conversationId);
            // 기억 작업과 비서 제안은 사람이 부르지 않은 일이라 점검 대화에 실패 줄을 남기지 않는다. 실행기나 다음 준비 요청이 다시 연다
            String failed = run.failedNotice();
            if (failed != null) {
                recordQuietly(() -> notices.post(conversationId, failed), conversationId);
            }
            String message = failure instanceof ApiException ? failure.getMessage() : "internal error";
            recordQuietly(() -> hub.publish(conversationId, ChatEvent.error(code, message)), conversationId);
        }
        recordQuietly(() -> feedback.ended(run.check()), conversationId);
        if (rootId != null) {
            recordQuietly(() -> events.publishEvent(new ProactiveCheckEnded(rootId)), conversationId);
        }
    }


    /** 그 트리에서 맡긴 위임 자식 수. 세지 못하면 0 으로 적는다. */
    private int countDelegations(Long rootId, Long conversationId) {
        try {
            return Math.toIntExact(executions.countByRootExecutionIdAndDelegationKeyIsNotNull(rootId));
        } catch (RuntimeException ex) {
            log.warn("살펴보기 트리의 위임 수를 세지 못했다 conversationId={} rootExecutionId={}", conversationId, rootId, ex);
            return 0;
        }
    }


    /** 끝난 뒤의 기록이 실패해도 잠금 풀기와 다음 기록으로 넘어간다. */
    private static void recordQuietly(Runnable work, Long conversationId) {
        try {
            work.run();
        } catch (RuntimeException ex) {
            log.warn("살펴보기의 끝을 기록하지 못했다 conversationId={}", conversationId, ex);
        }
    }
}
