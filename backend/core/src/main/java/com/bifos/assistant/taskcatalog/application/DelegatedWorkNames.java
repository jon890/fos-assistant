package com.bifos.assistant.taskcatalog.application;

import com.bifos.assistant.chat.conversation.application.ConversationFacts;
import com.bifos.assistant.chat.conversation.application.dto.ConversationFact;
import com.bifos.assistant.chat.conversation.domain.ChatMessage;
import com.bifos.assistant.chat.conversation.domain.SuggestionStartText;
import com.bifos.assistant.chat.conversation.infra.ChatMessageRepository;
import com.bifos.assistant.orchestration.subtask.domain.DelegatedSubtask;
import com.bifos.assistant.orchestration.subtask.infra.repository.DelegatedSubtaskRepository;
import com.bifos.assistant.orchestration.subtask.infra.SubtaskTexts;
import com.bifos.assistant.usage.execution.application.ExecutionProgress;
import com.bifos.assistant.usage.execution.domain.AgentExecution;
import com.bifos.assistant.usage.execution.infra.AgentExecutionRepository;
import java.util.List;
import java.util.Optional;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

/**
 * 맡긴 일 카드의 열쇠({@code task:<실행 번호>}, {@code work:<일 번호>})로 그 일이 무엇인지 알 수 있는 이름을 찾는다. 맡길 때 적은 일 이름, 첫 단계의 이름, 그 일을 연
 * 사용자 질문의 첫 줄 순서로 쓴다(docs/features/proactive/custom-suggestion/design.md 의 「입력」).
 */
@Component
@RequiredArgsConstructor
class DelegatedWorkNames {

    private static final String TASK = "task:";
    private static final String WORK = "work:";

    private final AgentExecutionRepository executions;
    private final ExecutionProgress progress;
    private final DelegatedSubtaskRepository subtasks;
    private final SubtaskTexts subtaskTexts;
    private final ChatMessageRepository messages;
    private final ConversationFacts conversations;


    /** 그 사용자의 맡긴 일의 이름이다. 맡긴 일의 열쇠가 아니거나, 지운 대화의 일이거나, 이름도 질문도 없으면 비어 있다. */
    Optional<String> of(Long userId, String key) {
        if (key.startsWith(TASK)) {
            return executions.findById(Long.valueOf(key.substring(TASK.length())))
                .filter(execution -> userId.equals(execution.userId()) && kept(userId, execution.conversationId()))
                .flatMap(execution -> Optional.ofNullable(progress.titles(List.of(execution)).get(execution.id()))
                    .or(() -> question(userId, execution)));
        }
        if (key.startsWith(WORK)) {
            return subtasks.findByWorkIdOrderBySeqAsc(Long.valueOf(key.substring(WORK.length()))).stream()
                .findFirst()
                .filter(subtask -> userId.equals(subtask.userId()) && kept(userId, subtask.conversationId()))
                .flatMap(subtask -> title(subtask).or(() -> stepName(subtask)).or(() -> question(userId, subtask)));
        }
        return Optional.empty();
    }


    /** 그 실행을 연 사용자 질문의 첫 줄이다. 남의 실행이거나, 지운 대화의 실행이거나, 질문이 없으면 비어 있다. */
    Optional<String> question(Long userId, Long executionId) {
        return executions.findById(executionId)
            .filter(execution -> userId.equals(execution.userId()) && kept(userId, execution.conversationId()))
            .flatMap(execution -> question(userId, execution));
    }


    /** 지우지 않은 대화인가. 지운 대화의 글은 지난 부탁에서도 빠지므로 일의 이름으로도 내보내지 않는다. */
    private boolean kept(Long userId, Long conversationId) {
        ConversationFact conversation = conversationId == null ? null : conversations.of(userId, List.of(conversationId)).get(conversationId);
        return conversation != null && !conversation.deleted();
    }


    private Optional<String> title(DelegatedSubtask subtask) {
        return Optional.ofNullable(subtaskTexts.title(subtask)).filter(title -> !title.isBlank());
    }


    /** 단계의 이름이다. 풀지 못했을 때의 대체 글은 무슨 일인지 알려 주지 않아 쓰지 않는다. */
    private Optional<String> stepName(DelegatedSubtask subtask) {
        return Optional.ofNullable(subtaskTexts.name(subtask)).filter(name -> !name.isBlank() && !SubtaskTexts.UNREADABLE.equals(name));
    }


    private Optional<String> question(Long userId, DelegatedSubtask subtask) {
        if (subtask.questionMessageId() != null) {
            return firstLine(userId, subtask.questionMessageId());
        }
        return Optional.ofNullable(subtask.originExecutionId())
            .flatMap(executions::findById)
            .flatMap(origin -> question(userId, origin));
    }


    private Optional<String> question(Long userId, AgentExecution execution) {
        return executions.findById(execution.treeRootId())
            .map(AgentExecution::questionMessageId)
            .flatMap(messageId -> firstLine(userId, messageId));
    }


    private Optional<String> firstLine(Long userId, Long messageId) {
        return messages.findById(messageId)
            .filter(message -> userId.equals(message.senderUserId()) && !ChatMessage.UNREADABLE_CONTENT.equals(message.content()))
            .flatMap(message -> SuggestionStartText.withoutHead(message.content()).lines().filter(line -> !line.isBlank()).findFirst())
            .map(RepeatAskFacts::brief);
    }
}
