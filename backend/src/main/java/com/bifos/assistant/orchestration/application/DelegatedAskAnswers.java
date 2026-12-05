package com.bifos.assistant.orchestration.application;

import com.bifos.assistant.orchestration.application.dto.AskState;
import com.bifos.assistant.orchestration.application.dto.DelegatedAskView;
import com.bifos.assistant.orchestration.domain.AskContent;
import com.bifos.assistant.orchestration.domain.DelegatedSubtask;
import com.bifos.assistant.orchestration.infra.DelegatedSubtaskRepository;
import com.bifos.assistant.shared.error.ApiException;
import com.bifos.assistant.shared.error.ErrorCode;
import com.bifos.assistant.usage.execution.infra.DelegatedAskRow;
import java.util.List;
import java.util.Objects;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;

/**
 * 사람이 질문 카드에서 고른 답을 받아 물은 실행으로 보낸다(docs/features/agent/delegated-ask/design.md 의 「답하기」). 답을 저장하고 알림을 읽음으로 바꾼 뒤,
 * 커밋하고 나서 멈춘 하위 작업의 다시 실행을 청한다. 다시 실행의 입력은 {@link SubtaskRunner} 가 답을 적은 글로 만들고 대화에 메시지를 남기지 않는다.
 *
 * <p>그만두기와 같은 사용자 잠금에서 하위 작업 상태를 보고 답을 적으므로, 그만둔 뒤에는 답이 적히지 않는다. 두 창에서 함께 답해도 조건부 갱신으로 하나만 적힌다
 * (rule-68). 답을 바꾸는 길은 두지 않는다(스펙 DECISION10).
 */
@Service
@RequiredArgsConstructor
public class DelegatedAskAnswers {

    private final DelegatedSubtaskRepository subtasks;
    private final DelegatedAsks asks;
    private final Subtasks store;
    private final SubtaskScheduler scheduler;


    /**
     * 질문에 답한다.
     *
     * @param askId 물은 실행 번호
     * @param chosen 질문마다 고른 값
     * @return 답한 질문
     * @throws ApiException 요청자의 그 대화의 일의 하위 작업 실행이 올린 질문이 아니면 {@code CONVERSATION_NOT_FOUND}(rule-49), 답의 모양이 틀리면
     * {@code VALIDATION_FAILED}, 그 하위 작업이 끝났으면 {@code ASK_CLOSED}, 이미 답했으면 {@code ASK_ALREADY_ANSWERED}
     */
    public DelegatedAskView answer(Long userId, Long conversationId, Long workId, Long askId, List<List<String>> chosen) {
        List<DelegatedSubtask> rows = subtasks.findByWorkIdOrderBySeqAsc(workId);
        if (rows.isEmpty() || rows.stream().anyMatch(row -> !Objects.equals(row.userId(), userId)
            || !Objects.equals(row.conversationId(), conversationId))) {
            throw notFound();
        }
        DelegatedAskRow ask = rows.stream()
            .flatMap(row -> asks.find(row.id(), askId).stream())
            .filter(row -> Objects.equals(row.getUserId(), userId))
            .findFirst()
            .orElseThrow(DelegatedAskAnswers::notFound);
        AskContent content = asks.content(ask).orElseThrow(DelegatedAskAnswers::notFound);
        String problem = content.answerProblem(chosen);
        if (problem != null) {
            throw new ApiException(ErrorCode.VALIDATION_FAILED, problem);
        }
        store.locked(userId, now -> {
            DelegatedSubtask subtask = subtasks.findById(ask.getSubtaskId()).orElseThrow(DelegatedAskAnswers::notFound);
            if (subtask.status().terminal() || DelegatedAsks.stale(ask, subtask.queuedAt())) {
                throw new ApiException(ErrorCode.ASK_CLOSED, "the work of this question has ended");
            }
            if (!asks.answer(ask, content.answered(chosen))) {
                throw new ApiException(ErrorCode.ASK_ALREADY_ANSWERED, "this question is already answered");
            }
            return null;
        });
        scheduler.requestResume(userId, ask.getSubtaskId());
        return new DelegatedAskView(ask.getExecutionId(), ask.getSubtaskId(), ask.getAgentId(), content.questions(), AskState.ANSWERED,
            null, chosen, ask.getAskedAt());
    }


    private static ApiException notFound() {
        return new ApiException(ErrorCode.CONVERSATION_NOT_FOUND, "this conversation does not exist");
    }
}
