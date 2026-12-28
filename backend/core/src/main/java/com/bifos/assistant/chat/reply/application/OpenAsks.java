package com.bifos.assistant.chat.reply.application;

import com.bifos.assistant.chat.conversation.domain.ChatMessage;
import com.bifos.assistant.chat.conversation.domain.SentParts;
import com.bifos.assistant.chat.conversation.domain.type.MessageRole;
import com.bifos.assistant.chat.conversation.infra.ChatMessageRepository;
import com.bifos.assistant.chat.reply.application.dto.OpenAsk;
import com.bifos.assistant.chat.reply.application.dto.UnansweredAsks;
import com.bifos.assistant.chat.reply.domain.AnswerBlocks.Ask;
import com.bifos.assistant.chat.reply.domain.AnswerBlocks.Question;
import com.bifos.assistant.chat.reply.domain.AskAnswers;
import com.bifos.assistant.chat.reply.domain.AskAnswers.AskState;
import com.bifos.assistant.chat.reply.domain.AskAnswers.Bubble;
import com.bifos.assistant.chat.reply.domain.AskAnswers.Line;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.stream.Collectors;
import java.util.stream.IntStream;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * 대화에서 답하지 않은 선택 카드가 든 답을 읽는다(resume-yesterday 설계 "선택 카드의 답함").
 *
 * <p>판정은 화면과 같은 {@link AskAnswers} 가 한다. 화면처럼 다시 만든 답의 옛 버전은 보지 않는다. 본문은 판정에 필요한 답과 그 뒤
 * 글만 푼다.
 */
@Service
@RequiredArgsConstructor
public class OpenAsks {

    private static final int PLACE_LIMIT = 20;
    /** 번호 하한을 정할 때 그 시각보다 앞으로 더 보는 폭이다. */
    static final Duration FLOOR_MARGIN = Duration.ofMinutes(5);
    private static final List<MessageRole> OPENERS = List.of(MessageRole.USER, MessageRole.SYSTEM);

    private final ChatMessageRepository messages;


    /** 그 실행들이 남긴 답 가운데 카드를 하나라도 답하지 않은 것이다. 답 번호 순이다. */
    @Transactional(readOnly = true)
    public List<OpenAsk> of(Long conversationId, Collection<Long> executionIds) {
        if (executionIds.isEmpty()) {
            return List.of();
        }
        return open(conversationId,
            messages.findByConversationIdAndExecutionIdInAndRoleOrderByIdAsc(conversationId, executionIds, MessageRole.ASSISTANT));
    }


    /** 그 실행들이 남긴 답의 선택 카드에 답한 내 글의 번호다. 카드와 관계없는 글은 들지 않는다. */
    @Transactional(readOnly = true)
    public Set<Long> repliesTo(Long conversationId, Collection<Long> executionIds) {
        return repliesByExecution(conversationId, executionIds).values().stream().flatMap(Set::stream).collect(Collectors.toSet());
    }


    /** {@link #repliesTo} 를 답을 남긴 실행마다 나눈 것이다. 답한 글이 없는 실행은 들지 않는다. */
    @Transactional(readOnly = true)
    public Map<Long, Set<Long>> repliesByExecution(Long conversationId, Collection<Long> executionIds) {
        if (executionIds.isEmpty()) {
            return Map.of();
        }
        List<ChatMessage> answers = messages.findByConversationIdAndExecutionIdInAndRoleOrderByIdAsc(conversationId, executionIds,
            MessageRole.ASSISTANT);
        Map<Long, Long> executions = answers.stream().collect(Collectors.toMap(ChatMessage::id, ChatMessage::executionId));
        Map<Long, Set<Long>> replies = new HashMap<>();
        states(answers, answers.isEmpty() ? List.of() : visibleFrom(conversationId, answers.getFirst().id())).stream()
            .filter(state -> !state.replyMessageIds().isEmpty())
            .forEach(state -> replies.computeIfAbsent(executions.get(state.messageId()), ignored -> new HashSet<>()).addAll(state.replyMessageIds()));
        return replies;
    }


    /**
     * 그 답에서 아직 답하지 않은 카드다. 이 대화의 답이 아니거나 {@code since} 보다 먼저 저장됐거나 답하지 않은 카드가 없으면 비어 있다. 다시 만든 답의 옛
     * 버전도 비어 있다.
     */
    @Transactional(readOnly = true)
    public Optional<UnansweredAsks> unanswered(Long conversationId, Long messageId, Instant since) {
        Optional<ChatMessage> answer = messages.findById(messageId)
            .filter(found -> found.conversationId().equals(conversationId) && found.role() == MessageRole.ASSISTANT)
            .filter(found -> found.executionId() != null && found.createdAt().isAfter(since));
        if (answer.isEmpty()) {
            return Optional.empty();
        }
        List<ChatMessage> visible = visibleFrom(conversationId, messageId);
        boolean nextIsOpen = visible.stream().noneMatch(line -> line.id() > messageId && line.role() != MessageRole.SYSTEM);
        return states(List.of(answer.get()), visible).stream()
            .filter(state -> !state.allAnswered())
            .findFirst()
            .map(state -> new UnansweredAsks(answer.get().executionId(), IntStream.range(0, state.asks().size())
                .filter(index -> !state.answered().get(index))
                .mapToObj(state.asks()::get)
                .toList(), nextIsOpen));
    }


    /** 그 답들 가운데 카드를 하나라도 답하지 않은 것이다. 답은 번호 순이다. */
    private List<OpenAsk> open(Long conversationId, List<ChatMessage> answers) {
        if (answers.isEmpty()) {
            return List.of();
        }
        List<ChatMessage> visible = visibleFrom(conversationId, answers.getFirst().id());
        Map<Long, ChatMessage> byId = new HashMap<>();
        visible.forEach(message -> byId.put(message.id(), message));

        List<OpenAsk> open = new ArrayList<>();
        for (AskState state : states(answers, visible)) {
            if (state.allAnswered()) {
                continue;
            }
            ChatMessage answer = byId.get(state.messageId());
            open.add(new OpenAsk(answer.id(), answer.executionId(), answer.createdAt(), place(state),
                firstOpen(state), state.nextQuestionId(), openQuestions(state)));
        }
        return open;
    }


    private static List<AskState> states(List<ChatMessage> answers, List<ChatMessage> visible) {
        return AskAnswers.states(visible.stream().map(OpenAsks::line).toList(),
            answers.stream().map(ChatMessage::id).collect(Collectors.toSet()));
    }


    /** 그 답을 연 글부터 화면에 보이는 줄이다. */
    private List<ChatMessage> visibleFrom(Long conversationId, Long from) {
        Long start = messages
            .findFirstByConversationIdAndIdLessThanAndRoleInAndSteerStateIsNullOrderByIdDesc(conversationId, from, OPENERS)
            .map(ChatMessage::id)
            .orElse(from);
        return visible(messages.findByConversationIdAndIdGreaterThanEqualOrderByIdAsc(conversationId, start));
    }


    /**
     * 그 대화에서 그 시각 이후에 저장된 답 가운데 카드를 하나라도 답하지 않은 것이다. 작업 보드의 대기 열이 기본 대화의 최근 24시간 답을 읽는다
     * (docs/features/agent/work-tree/design.md 의 「답의 선택 카드」). 답 번호 순이다.
     *
     * <p>비서의 매 turn 이 부르므로 대화 전체를 훑지 않게 먼저 번호 하한을 정한다. 하한은 그 시각보다 {@link #FLOOR_MARGIN} 앞에 저장된 마지막 줄이다. 같은
     * 때 저장된 줄의 번호와 시각 순서가 조금 어긋나도 빠지지 않게 여유를 둔다.
     */
    @Transactional(readOnly = true)
    public List<OpenAsk> since(Long conversationId, Instant since) {
        Long floor = messages.findFirstByConversationIdAndCreatedAtLessThanOrderByIdDesc(conversationId, since.minus(FLOOR_MARGIN))
            .map(ChatMessage::id)
            .orElse(0L);
        // 실행 번호로 다시 읽지 않는다. 실행 번호에는 색인이 없어 대화 전체를 훑는다
        List<ChatMessage> answers = messages.findByConversationIdAndIdGreaterThanAndRoleAndCreatedAtGreaterThanEqualOrderByIdAsc(conversationId,
            floor, MessageRole.ASSISTANT, since).stream()
            .filter(answer -> answer.executionId() != null)
            .toList();
        return open(conversationId, answers);
    }


    /** 화면에 보이는 줄만 남긴다. 다른 줄이 바꾼 버전(다시 만든 답의 옛 버전)을 뺀다. 내 글은 버전이 없다. */
    private static List<ChatMessage> visible(List<ChatMessage> rows) {
        Set<Long> replaced = new HashSet<>();
        rows.forEach(row -> {
            if (row.replacesMessageId() != null) {
                replaced.add(row.replacesMessageId());
            }
        });
        return rows.stream().filter(row -> !replaced.contains(row.id())).toList();
    }


    private static Line line(ChatMessage message) {
        SentParts parts = message.sentParts();
        List<Bubble> bubbles = parts == null
            ? List.of()
            : parts.bubbles(message.content()).stream()
                .map(part -> new Bubble(part.text(), part.replyMessageId()))
                .toList();
        return new Line(message.id(), message.role(), message::content, message.steerState() != null,
            message.reply() == null ? null : message.reply().messageId(), bubbles);
    }


    /** 답하지 않은 카드의 질문이다. */
    private static List<Question> openQuestions(AskState state) {
        List<Question> found = new ArrayList<>();
        for (int index = 0; index < state.asks().size(); index++) {
            if (!state.answered().get(index)) {
                found.addAll(state.asks().get(index).questions());
            }
        }
        return found;
    }


    /** 답하지 않은 첫 카드의 순번이다. */
    private static int firstOpen(AskState state) {
        return Math.max(0, state.answered().indexOf(false));
    }


    /** 답하지 않은 첫 카드의 첫 질문 이름표, 없으면 묻는 문장 앞 20자다. */
    private static String place(AskState state) {
        for (int index = 0; index < state.asks().size(); index++) {
            if (state.answered().get(index)) {
                continue;
            }
            Ask ask = state.asks().get(index);
            Question question = ask.questions().getFirst();
            if (question.header() != null) {
                return question.header();
            }
            String text = question.text();
            return text.codePointCount(0, text.length()) <= PLACE_LIMIT
                ? text
                : text.substring(0, text.offsetByCodePoints(0, PLACE_LIMIT));
        }
        return "";
    }
}
