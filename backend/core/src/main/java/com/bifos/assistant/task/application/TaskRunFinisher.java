package com.bifos.assistant.task.application;

import com.bifos.assistant.chat.conversation.domain.ChatMessage;
import com.bifos.assistant.chat.turn.application.ConversationNotices;
import com.bifos.assistant.chat.conversation.domain.type.MessageRole;
import com.bifos.assistant.chat.conversation.infra.ChatMessageRepository;
import com.bifos.assistant.connector.action.application.RunWrites;
import com.bifos.assistant.task.domain.Task;
import com.bifos.assistant.task.domain.TaskRun;
import com.bifos.assistant.task.domain.type.TaskRunReason;
import com.bifos.assistant.task.domain.type.TaskRunStatus;
import com.bifos.assistant.task.infra.repository.TaskRepository;
import com.bifos.assistant.task.infra.repository.TaskRunRepository;
import com.bifos.assistant.user.infra.AppUserRepository;
import java.time.Clock;
import java.time.Instant;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.data.domain.PageRequest;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * 예약 작업 발화의 결과를 적고 알린다. {@link TaskRunStarter} 가 연 turn 이 끝나거나 실패한 때 부른다. 규칙은
 * {@code docs/features/proactive/schedule/flow.md} 의 「시작」 이 갖는다.
 */
@Slf4j
@Component
@RequiredArgsConstructor
class TaskRunFinisher {
    private final TaskRunRepository runs;
    private final TaskRepository tasks;
    private final ChatMessageRepository messages;
    private final TaskNotices notices;
    private final ConversationNotices conversationNotices;
    private final TransactionTemplate transactions;
    private final Clock clock;
    private final RunWrites runWrites;
    private final AppUserRepository users;


    /**
     * 도는 줄의 결과를 적고 알린다. 적지 못해도 예외를 올리지 않는다. 그 줄은 {@code RUNNING} 으로 남아 다음 기동의 정리가
     * 닫는다.
     *
     * <p>답 전체가 {@link TaskRunStarter#NOTHING_TO_REPORT} 면 「보고할 것 없음」 으로 닫는다. 기본 대화는 숨기지 않는다. 화면이 그 묶음을 한 줄로
     * 접는다. 바깥 서비스에 쓴 것이 있으면 그 답이어도 보통 완료로 닫는다. 한 일을 사용자에게 보여야 한다
     * (docs/features/proactive/scheduled-write-permission/design.md 의 「한 일 목록과 되돌리기」).
     *
     * @param answer turn 의 마지막 답 글. 실패했거나 답이 없으면 null
     */
    void finishSafely(Long runId, Long executionId, String answer, boolean cancelled, boolean failed) {
        finishSafely(runId, executionId, answer, null, cancelled, failed, false);
    }


    /**
     * 도는 줄의 결과를 적고 알린다. 완료 알림의 본문으로 쓸 요약 한 줄을 함께 받는다.
     *
     * @param summary 답 끝에서 뗀 알림용 요약 한 줄. 완료 알림의 본문이 된다. 없으면 null 이다
     * @param asked 맡긴 일이 질문을 남기고 멈췄다
     */
    void finishSafely(Long runId, Long executionId, String answer, String summary, boolean cancelled, boolean failed, boolean asked) {
        try {
            ChatMessage line = transactions.execute(status -> {
                TaskRun run = runs.findByIdForUpdate(runId).orElse(null);
                if (run == null || run.status() != TaskRunStatus.RUNNING) {
                    return null;
                }
                Instant now = clock.instant();
                if (asked) {
                    run.succeed(executionId, now);
                    return conversationNotices.save(run.conversationId(), "맡긴 일이 질문을 남겼어요").orElse(null);
                }
                Task task = tasks.findById(run.taskId()).orElseThrow();
                boolean silent = answer != null && TaskRunStarter.NOTHING_TO_REPORT.equals(answer.strip())
                    && !runWrites.any(run.ownerUserId(), executionId);
                if (failed) {
                    run.fail(TaskRunReason.FAILED, executionId, now);
                } else if (cancelled) {
                    run.cancel(executionId, now);
                } else if (silent) {
                    run.succeedQuietly(executionId, now);
                } else {
                    run.succeed(executionId, now);
                }
                notices.announce(task, run, summary);
                return null;
            });
            if (line != null) {
                conversationNotices.publish(line.conversationId(), line);
            }
        } catch (RuntimeException ex) {
            log.warn("예약 작업의 발화 결과를 적지 못했다 taskRunId={}", runId, ex);
        }
    }


    /**
     * 주인의 하루 한도가 다해 무엇도 남기기 전에 멈춘 줄을 건너뜀으로 닫는다. 한도가 다시 채워져도 다시 열지 않는다.
     *
     * @param resetsAt 멈추게 한 판정이 본 한도가 다시 채워지는 때. 알림의 하루를 이 값으로 센다
     */
    void finishQuotaSkipped(Long runId, Instant resetsAt) {
        try {
            transactions.executeWithoutResult(status -> runs.findByIdForUpdate(runId)
                .filter(run -> run.status() == TaskRunStatus.RUNNING)
                .ifPresent(run -> {
                    // 함께 건너뛴 발화가 하루 하나인 알림을 둘 만들지 않게, 알림을 읽기 전에 주인을 잠근다
                    users.findByIdForUpdate(run.ownerUserId());
                    run.forgetConversation();
                    run.skip(TaskRunReason.SHARED_QUOTA_EXHAUSTED, clock.instant());
                    notices.announceQuotaSkip(tasks.findById(run.taskId()).orElseThrow(), resetsAt);
                }));
        } catch (RuntimeException ex) {
            log.warn("한도로 건너뛴 예약 작업의 발화를 적지 못했다 taskRunId={}", runId, ex);
        }
    }


    /** 그 대화의 가장 최근 알림 줄 번호다. 없으면 0 이다. */
    Long latestSystemId(Long conversationId) {
        return messages.findByConversationIdAndRoleOrderByIdDesc(conversationId, MessageRole.SYSTEM, PageRequest.of(0, 1)).stream()
            .map(ChatMessage::id).findFirst().orElse(0L);
    }


    /** {@code afterId} 뒤에 그 시작 알림 줄이 저장됐는가. 알림 줄 몇 개가 끼어들 수 있어 최근 몇 줄을 본다. */
    boolean noticeSaved(Long conversationId, Long afterId, String notice) {
        return messages.findByConversationIdAndRoleOrderByIdDesc(conversationId, MessageRole.SYSTEM, PageRequest.of(0, 10)).stream()
            .anyMatch(message -> message.id() > afterId && notice.equals(message.content()));
    }


    /**
     * turn 이 실패한 줄을 닫는다. 기본 대화에 시작 알림 줄을 남기기 전에 실패했으면 대화를 지워 실패 알림이 작업을 가리키게 한다
     * (single-chat-ui 설계 DECISION28).
     */
    void finishFailed(Long runId, boolean noticed, Long executionId) {
        if (!noticed) {
            try {
                transactions.executeWithoutResult(status -> runs.findByIdForUpdate(runId)
                    .filter(run -> run.status() == TaskRunStatus.RUNNING)
                    .ifPresent(TaskRun::forgetConversation));
            } catch (RuntimeException ex) {
                log.warn("실패한 예약 발화의 대화를 지우지 못했다 taskRunId={}", runId, ex);
            }
        }
        finishSafely(runId, executionId, null, false, true);
    }
}
