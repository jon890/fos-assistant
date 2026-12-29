package com.bifos.assistant.orchestration.subtask.application;

import com.bifos.assistant.usage.tree.application.dto.RunOrigin;
import com.bifos.assistant.memory.application.CardMemories;
import com.bifos.assistant.memory.application.dto.CardMemory;
import com.bifos.assistant.orchestration.subtask.domain.AskContent;
import com.bifos.assistant.orchestration.subtask.domain.AskSave;
import com.bifos.assistant.orchestration.subtask.domain.DelegatedSubtask;
import com.bifos.assistant.orchestration.subtask.domain.SubtaskOrder;
import com.bifos.assistant.orchestration.subtask.domain.type.AskSaveResult;
import com.bifos.assistant.orchestration.subtask.infra.repository.DelegatedSubtaskRepository;
import com.bifos.assistant.shared.error.ApiException;
import com.bifos.assistant.shared.error.ErrorCode;
import com.bifos.assistant.usage.execution.application.UserExecutionLimiter;
import com.bifos.assistant.usage.execution.infra.repository.DelegatedAskRepository;
import com.bifos.assistant.usage.execution.infra.projection.DelegatedAskRow;
import java.time.Clock;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.Objects;
import java.util.Set;
import java.util.function.Function;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;

/** 사람이 카드에서 고르거나 비서가 넘긴 답을 사용자 잠금 안에서 적는다. 저장 선택지를 골랐으면 같은 트랜잭션에서 기억에 남긴다. */
@Service
@RequiredArgsConstructor
public class DelegatedAskReplies {

    private final DelegatedAskRepository asks;
    private final DelegatedAsks stored;
    private final DelegatedSubtaskRepository subtasks;
    private final UserExecutionLimiter limiter;
    private final TransactionTemplate transactions;
    private final Clock clock;
    private final DeferredAskNotices deferredNotices;
    private final CardMemories cardMemories;


    /** 사용자가 카드에서 직접 고른 답이다. 저장 선택지를 골랐으면 카드에 보인 내용을 답과 한 트랜잭션에서 기억에 남긴다. 그 밖은 {@link #answer} 와 같다. */
    public void answerOnCard(Long userId, DelegatedAskRow row, AskContent answered, List<List<Integer>> selectedOptionIndexes) {
        answer(userId, row, answered.pickedOnCard(selectedOptionIndexes), RunOrigin.INHERITED, () -> cardMemories.lockWrites(userId), save -> saveShown(row, save));
    }


    /**
     * 답을 적고 알림을 읽음으로 바꾼다. 카드에서 직접 고른 답이 아니므로 저장 선택지의 이름이 와도 기억에 남기지 않는다. 그만두기와 같은 사용자 잠금의 트랜잭션에서 하위 작업 상태를 본 뒤 적으므로, 그만둔 뒤에는 답이 적히지 않는다. 두 창에서
     * 함께 답해도 조건부 갱신으로 하나만 적힌다(rule-68). 잠금을 놓기 전에 커밋한다.
     *
     * @param replier 답을 넘긴 실행의 출처. 참인 값을 이어 갈 하위 작업 줄과 그 뒤에 이어지는 줄에 함께 적는다. 사람이 카드에서 답하면 둘 다 거짓이다
     * @throws ApiException 그 하위 작업이 끝났거나 고쳐 다시 줄 섰으면 {@code ASK_CLOSED}, 이미 답했으면 {@code ASK_ALREADY_ANSWERED}
     */
    public void answer(Long userId, DelegatedAskRow row, AskContent answered, RunOrigin replier) {
        answer(userId, row, answered, replier, () -> {
        }, save -> AskSaveResult.NOT_ON_CARD);
    }


    private void answer(
        Long userId, DelegatedAskRow row, AskContent answered, RunOrigin replier, Runnable lockFirst, Function<AskSave, AskSaveResult> settle) {
        limiter.underUserLock(userId, () -> transactions.execute(status -> {
            lockFirst.run();
            // 호출자가 질문을 읽고 잠금을 얻는 사이에 실패하거나 이미 답했을 수 있다.
            DelegatedAskRow current = stored.find(row.getSubtaskId(), row.getExecutionId())
                .filter(question -> Objects.equals(question.getUserId(), userId))
                .orElseThrow(() -> new ApiException(ErrorCode.ASK_CLOSED, "this question has ended"));
            DelegatedSubtask subtask = subtasks.findById(current.getSubtaskId()).orElse(null);
            if (subtask == null || subtask.status().terminal() || DelegatedAsks.closedQuestion(current, subtask.queuedAt())
                || DelegatedAsks.replaced(current, asks.findBySubtask(subtask.id()))) {
                throw new ApiException(ErrorCode.ASK_CLOSED, "the work of this question has ended");
            }
            if (current.getAnsweredAt() != null) {
                throw new ApiException(ErrorCode.ASK_ALREADY_ANSWERED, "this question is already answered");
            }
            if (!stored.writeAnswer(userId, current.getExecutionId(), answered.settling(settle), now())) {
                throw new ApiException(ErrorCode.ASK_CLOSED, "this question has ended");
            }
            deferredNotices.resolve(userId, current);
            if (replier.fromUnattendedWork() || replier.viewOnly()) {
                // 뒤 줄은 이 답으로 만든 결과를 받아 돌므로 다시 하기와 같이 함께 적는다
                Set<Long> followers = Set.copyOf(SubtaskOrder.withDependents(subtasks.findByWorkIdOrderBySeqAsc(subtask.workId()), subtask.id()));
                if (replier.fromUnattendedWork()) {
                    subtasks.markUnattendedEdit(followers);
                }
                if (replier.viewOnly()) {
                    subtasks.markViewOnlyEdit(followers);
                }
            }
            return null;
        }));
    }


    /** 답을 적는 트랜잭션에서 부른다. 답이 적히지 않으면 저장도 되돌아간다. */
    private AskSaveResult saveShown(DelegatedAskRow row, AskSave save) {
        return cardMemories.save(new CardMemory(row.getUserId(), row.getAgentId(), row.getConversationId(), row.getExecutionId(),
            save.title(), save.content(), save.collection(), save.external(), save.replacesId(), save.replacesRevision()))
            .map(outcome -> switch (outcome) {
                case REMEMBERED -> AskSaveResult.SAVED;
                case UPDATED -> AskSaveResult.UPDATED;
                case ALREADY_KNOWN -> AskSaveResult.ALREADY_KNOWN;
                case SECRET_REFUSED -> AskSaveResult.SECRET_REFUSED;
                default -> AskSaveResult.NOT_SAVED;
            }).orElse(AskSaveResult.CHANGED);
    }


    private Instant now() {
        return clock.instant().truncatedTo(ChronoUnit.MICROS);
    }
}
