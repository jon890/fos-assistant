package com.bifos.assistant.finishedwork.application.service;

import com.bifos.assistant.chat.conversation.application.AnswerTexts;
import com.bifos.assistant.chat.conversation.application.ConversationFacts;
import com.bifos.assistant.chat.conversation.application.dto.ConversationFact;
import com.bifos.assistant.chat.conversation.application.dto.TypedQuestion;
import com.bifos.assistant.finishedwork.application.dto.WriteTurn;
import com.bifos.assistant.finishedwork.domain.AskSummary;
import com.bifos.assistant.finishedwork.domain.FirstSentence;
import com.bifos.assistant.memory.userprofile.application.UserProfileService;
import com.bifos.assistant.memory.userprofile.domain.UserProfileField;
import com.bifos.assistant.usage.execution.application.ExecutionAgentQuery;
import com.bifos.assistant.usage.execution.application.ExecutionQuestions;
import com.bifos.assistant.usage.execution.application.dto.RootTurn;
import java.util.Collection;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.stream.Collectors;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

/**
 * 트리 루트 실행마다 그 답의 첫 문장과 부탁한 말을 읽는다. 그 사용자의 지우지 않은 대화에 있는 메시지만 읽어 푼다. 루트 수와 상관없이 실행, 대화, 답, 질문을 묶어 읽고, 질문 없이 이어 간 실행의 사슬도 한 층씩 읽는다
 * (todo-screen 설계 「비서가 한 일의 제목과 묶음」).
 */
@Component
@RequiredArgsConstructor
class WriteTurns {
    private final ExecutionAgentQuery executions;
    private final ExecutionQuestions questions;
    private final ConversationFacts conversations;
    private final AnswerTexts answers;
    private final UserProfileService profiles;


    /** 루트 실행 번호마다 그 답이다. 지운 대화와 남의 대화의 실행은 맵에 없다. */
    Map<Long, WriteTurn> of(Long userId, Collection<Long> rootIds) {
        Map<Long, RootTurn> roots = executions.rootTurns(rootIds);
        Set<Long> kept = conversations.of(userId, roots.values().stream().map(RootTurn::conversationId).toList()).values().stream()
            .filter(conversation -> !conversation.deleted())
            .map(ConversationFact::id)
            .collect(Collectors.toSet());
        roots.values().removeIf(root -> !kept.contains(root.conversationId()));
        if (roots.isEmpty()) {
            return Map.of();
        }
        List<Long> succeeded = roots.entrySet().stream().filter(root -> root.getValue().succeeded()).map(Map.Entry::getKey).toList();
        Map<Long, String> answerOf = answers.readableOfExecutions(kept, succeeded);
        Map<Long, List<String>> typedOf = answers.typedByUser(kept,
            roots.values().stream().map(RootTurn::questionMessageId).filter(Objects::nonNull).toList());
        Map<Long, Long> continued = questions.continuedQuestionIds(userId, roots.entrySet().stream()
            .filter(entry -> entry.getValue().questionMessageId() == null).map(Map.Entry::getKey).toList());
        Map<Long, TypedQuestion> original = answers.typedQuestions(userId, kept, continued.values());
        String name = callName(userId);
        Map<Long, WriteTurn> found = new HashMap<>();
        roots.forEach((id, root) -> {
            Long question = root.questionMessageId();
            List<String> words = question == null ? List.of() : typedOf.getOrDefault(question, List.of());
            if (question == null) {
                Long prior = continued.get(id);
                TypedQuestion asked = prior == null ? null : original.get(prior);
                if (asked != null && Objects.equals(root.conversationId(), asked.conversationId())) {
                    question = prior;
                    words = asked.words();
                }
            }
            found.put(id, new WriteTurn(FirstSentence.withoutCall(answerOf.get(id), name),
                question == null ? null : AskSummary.of(words), question, root.succeeded()));
        });
        return found;
    }


    /** 켜진 사용자 프로필의 「부를 이름」이다. 없으면 null 이다. */
    String callName(Long userId) {
        return profiles.activeQuietly(userId)
            .flatMap(snapshot -> snapshot.profile().value(UserProfileField.NAME, String.class)).orElse(null);
    }
}
