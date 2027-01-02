package com.bifos.assistant.connector.handoff.application;

import com.bifos.assistant.usage.tree.application.dto.RunOrigin;
import com.bifos.assistant.chat.conversation.domain.type.MessageRole;
import com.bifos.assistant.chat.conversation.infra.ChatMessageRepository;
import com.bifos.assistant.mcp.tool.delegate.application.port.WaitingAskReplies;
import com.bifos.assistant.orchestration.subtask.application.DelegatedAskReplies;
import com.bifos.assistant.orchestration.subtask.application.DelegatedAsks;
import com.bifos.assistant.orchestration.subtask.application.SubtaskScheduler;
import com.bifos.assistant.orchestration.subtask.application.dto.AskState;
import com.bifos.assistant.orchestration.subtask.application.dto.DelegatedAskView;
import com.bifos.assistant.orchestration.subtask.domain.AskContent;
import com.bifos.assistant.orchestration.subtask.domain.DelegatedSubtask;
import com.bifos.assistant.orchestration.subtask.infra.repository.DelegatedSubtaskRepository;
import com.bifos.assistant.shared.error.ApiException;
import com.bifos.assistant.shared.error.ErrorCode;
import com.bifos.assistant.usage.execution.infra.projection.DelegatedAskRow;
import java.time.Instant;
import java.util.List;
import java.util.Objects;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;

/**
 * 사람이 질문 카드에서 고르거나 대화에 쓴 답을 받아 물은 실행으로 보낸다(docs/features/agent/delegated-ask/design.md 의 「답하기」). 답을 저장하고 알림을 읽음으로 바꾼 뒤,
 * 커밋하고 나서 멈춘 하위 작업의 다시 실행을 청한다. 다시 실행의 입력은 {@code SubtaskRunner} 가 답을 적은 글로 만들고 대화에 메시지를 남기지 않는다.
 *
 * <p>일 그만두기와 같은 자리에 두어 일 카드의 사람 동작을 한곳에서 받는다. 잠금과 조건부 갱신은 {@link DelegatedAskReplies#answer} 가 한다. 답을 바꾸는 길은
 * 두지 않는다(스펙 DECISION10).
 */
@Service
@RequiredArgsConstructor
public class DelegatedAskAnswers implements WaitingAskReplies {

    private final DelegatedSubtaskRepository subtasks;
    private final DelegatedAsks asks;
    private final DelegatedAskReplies replies;
    private final SubtaskScheduler scheduler;
    private final ChatMessageRepository messages;


    /**
     * 사용자가 카드에서 고른 답을 받는다. 저장 선택지를 골랐으면 카드에 보인 내용이 기억에 남는다.
     *
     * @param askId 물은 실행 번호
     * @param chosen 질문마다 고른 값
     * @return 답한 질문
     * @throws ApiException 요청자의 그 대화의 일의 하위 작업 실행이 올린 질문이 아니면 {@code CONVERSATION_NOT_FOUND}(rule-47), 답의 모양이 틀리면
     * {@code VALIDATION_FAILED}, 그 하위 작업이 끝났으면 {@code ASK_CLOSED}, 이미 답했으면 {@code ASK_ALREADY_ANSWERED}
     */
    public DelegatedAskView answer(Long userId, Long conversationId, Long workId, Long askId, List<List<String>> chosen) {
        return answer(userId, conversationId, workId, askId, chosen, List.of());
    }


    /** 카드에서 실제로 선택한 번호를 질문 순서로 받는다. 직접 입력에는 번호가 없다. */
    public DelegatedAskView answer(Long userId, Long conversationId, Long workId, Long askId, List<List<String>> chosen, List<List<Integer>> selectedOptionIndexes) {
        return writeAnswer(userId, conversationId, workId, askId, chosen,
            (user, ask, answered) -> replies.answerOnCard(user, ask, answered, selectedOptionIndexes));
    }


    private DelegatedAskView writeAnswer(
        Long userId, Long conversationId, Long workId, Long askId, List<List<String>> chosen, AnswerWriter writer) {
        DelegatedAskRow ask = find(userId, conversationId, workId, askId);
        AskContent content = asks.content(ask).orElseThrow(DelegatedAskAnswers::notFound);
        String problem = content.answerProblem(chosen);
        if (problem != null) {
            throw new ApiException(ErrorCode.VALIDATION_FAILED, problem);
        }
        writer.write(userId, ask, content.answered(chosen));
        scheduler.requestResume(userId, ask.getSubtaskId());
        return new DelegatedAskView(ask.getExecutionId(), ask.getSubtaskId(), ask.getAgentId(), content.questions(), AskState.ANSWERED,
            null, chosen, ask.getAskedAt());
    }


    @Override
    public boolean reply(Long userId, Long conversationId, Long questionMessageId, RunOrigin replier, Long workId, Long askId, List<List<String>> answers) {
        Instant askedAt = find(userId, conversationId, workId, askId).getAskedAt();
        boolean saidAfterAsk = messages.findById(questionMessageId)
            .filter(message -> message.role() == MessageRole.USER && Objects.equals(message.senderUserId(), userId)
                && Objects.equals(message.conversationId(), conversationId) && message.createdAt().isAfter(askedAt)
                && message.saidByUser().isPresent())
            .isPresent();
        if (!saidAfterAsk) {
            return false;
        }
        writeAnswer(userId, conversationId, workId, askId, answers, (user, ask, answered) -> replies.answer(user, ask, answered, replier));
        return true;
    }


    /** 요청자의 그 대화의 그 일에 올라온 질문이다. 아니면 없는 질문과 같게 거절한다. */
    private DelegatedAskRow find(Long userId, Long conversationId, Long workId, Long askId) {
        List<DelegatedSubtask> rows = subtasks.findByWorkIdOrderBySeqAsc(workId);
        if (rows.isEmpty() || rows.stream().anyMatch(row -> !Objects.equals(row.userId(), userId)
            || !Objects.equals(row.conversationId(), conversationId))) {
            throw notFound();
        }
        return rows.stream()
            .flatMap(row -> asks.find(row.id(), askId).stream())
            .filter(row -> Objects.equals(row.getUserId(), userId))
            .findFirst()
            .orElseThrow(DelegatedAskAnswers::notFound);
    }


    private static ApiException notFound() {
        return new ApiException(ErrorCode.CONVERSATION_NOT_FOUND, "this conversation does not exist");
    }


    /** 답을 적는 길이다. 카드에서 직접 고른 답과 비서가 넘긴 답이 다르다. */
    @FunctionalInterface
    private interface AnswerWriter {
        void write(Long userId, DelegatedAskRow ask, AskContent answered);
    }
}
