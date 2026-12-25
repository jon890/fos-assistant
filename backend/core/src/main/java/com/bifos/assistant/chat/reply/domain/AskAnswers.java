package com.bifos.assistant.chat.reply.domain;

import com.bifos.assistant.chat.conversation.domain.type.MessageRole;
import com.bifos.assistant.chat.reply.domain.AnswerBlocks.Ask;
import com.bifos.assistant.chat.reply.domain.AnswerBlocks.Block;
import com.bifos.assistant.chat.reply.domain.AnswerBlocks.Kind;
import lombok.AccessLevel;
import lombok.NoArgsConstructor;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Supplier;

/**
 * 답 글의 선택 카드마다 답했는지 정한다. 웹 {@code web/src/components/chat/ask-replies.ts} 의 글 고르기와
 * {@code web/src/lib/ask-state.ts} 의 {@code answeredFrom} 과 같은 규칙이다(open-ask-cards 스펙 DECISION8, DECISION14).
 *
 * <p>답함은 그 답을 가리킨 내 글(행의 답장, 합친 행의 나눈 말풍선)과 알림 줄을 건너뛴 바로 다음 내 글 가운데 카드의 답 꼴이 있는지로
 * 정한다. 바로 다음 글이 steer 이거나 다른 답을 가리키면 쓰지 않는다. 화면만 아는 대기 말풍선은 저장 전이라 보지 않는다. 사례 표는
 * {@code test/fixtures/ask-answered.json} 이 갖고 두 쪽 테스트가 함께 읽는다.
 */
@NoArgsConstructor(access = AccessLevel.PRIVATE)
public final class AskAnswers {

    /**
     * 대화의 줄 하나다. 본문은 판정에 필요할 때만 푼다.
     *
     * @param steer 도는 실행에 끼워 넣은 내 글이면 참이다
     * @param replyMessageId 행 전체가 가리킨 메시지 번호다
     * @param bubbles 합쳐 저장한 행의 나눈 말풍선이다. 비면 본문 하나다
     */
    public record Line(Long id, MessageRole role, Supplier<String> content, boolean steer, Long replyMessageId,
        List<Bubble> bubbles) {

        public Line {
            bubbles = List.copyOf(bubbles);
        }
    }

    /** @param replyMessageId 그 말풍선이 가리킨 메시지 번호다. 없으면 null 이다 */
    public record Bubble(String text, Long replyMessageId) {
    }

    /**
     * 선택 카드가 든 답 하나의 판정이다.
     *
     * @param answered 카드마다 답했는지다. {@code asks} 와 순서가 같다
     * @param nextQuestionId 알림 줄을 건너뛴 바로 다음 내 글의 번호다. 그 글이 steer 이거나 다른 답을 가리키면 null 이다
     * @param replyMessageIds 이 카드에 답한 내 글의 번호다. 그 답을 가리켜 답장했거나 카드의 답 꼴인 글이다. 답장은 고른 답이 아니라 자기 말로 써도 든다
     */
    public record AskState(Long messageId, List<Ask> asks, List<Boolean> answered, Long nextQuestionId, List<Long> replyMessageIds) {

        public AskState {
            asks = List.copyOf(asks);
            answered = List.copyOf(answered);
            replyMessageIds = List.copyOf(replyMessageIds);
        }


        public boolean allAnswered() {
            return !answered.contains(false);
        }
    }


    /**
     * {@code visible} 은 대화의 줄을 번호 순으로 담는다. {@code answerIds} 에 든 답 가운데 선택 카드가 있는 것만 돌려준다.
     */
    public static List<AskState> states(List<Line> visible, Set<Long> answerIds) {
        Map<Long, List<Reply>> texts = new HashMap<>();
        Map<Long, Long> nextQuestions = new HashMap<>();
        for (int index = 0; index < visible.size(); index++) {
            Line line = visible.get(index);
            if (line.role() == MessageRole.USER && !line.steer()) {
                if (line.replyMessageId() != null) {
                    add(texts, line.replyMessageId(), new Reply(line.id(), line.content().get(), true));
                }
                for (Bubble bubble : line.bubbles()) {
                    if (bubble.replyMessageId() != null) {
                        add(texts, bubble.replyMessageId(), new Reply(line.id(), bubble.text(), true));
                    }
                }
                continue;
            }
            if (line.role() != MessageRole.ASSISTANT) {
                continue;
            }
            // 카드와 내 답 사이에 알림 줄(맡긴 결과 도착 같은 것)이 끼어도 답을 되찾게 알림 줄은 건너뛴다.
            Line next = nextNonSystem(visible, index);
            if (next == null || next.role() != MessageRole.USER || next.steer() || next.replyMessageId() != null) {
                continue;
            }
            nextQuestions.put(line.id(), next.id());
            for (Bubble bubble : bubblesOf(next)) {
                if (bubble.replyMessageId() == null) {
                    add(texts, line.id(), new Reply(next.id(), bubble.text(), false));
                }
            }
        }

        List<AskState> states = new ArrayList<>();
        for (Line line : visible) {
            if (line.role() != MessageRole.ASSISTANT || !answerIds.contains(line.id())) {
                continue;
            }
            List<Ask> asks = AnswerBlocks.blocks(line.content().get()).stream()
                .filter(block -> block.kind() == Kind.ASK)
                .map(Block::ask)
                .toList();
            if (asks.isEmpty()) {
                continue;
            }
            List<Reply> replies = texts.getOrDefault(line.id(), List.of());
            List<Boolean> answered = asks.stream()
                .map(ask -> replies.stream().anyMatch(reply -> AnswerBlocks.answers(ask, reply.text()).isPresent()))
                .toList();
            List<Long> replyIds = replies.stream()
                .filter(reply -> reply.pointed() || asks.stream().anyMatch(ask -> AnswerBlocks.answers(ask, reply.text()).isPresent()))
                .map(Reply::messageId)
                .distinct()
                .toList();
            states.add(new AskState(line.id(), asks, answered, nextQuestions.get(line.id()), replyIds));
        }
        return states;
    }


    private static Line nextNonSystem(List<Line> visible, int index) {
        for (int next = index + 1; next < visible.size(); next++) {
            if (visible.get(next).role() != MessageRole.SYSTEM) {
                return visible.get(next);
            }
        }
        return null;
    }


    private static List<Bubble> bubblesOf(Line line) {
        return line.bubbles().isEmpty() ? List.of(new Bubble(line.content().get(), null)) : line.bubbles();
    }


    private static void add(Map<Long, List<Reply>> texts, Long id, Reply reply) {
        texts.computeIfAbsent(id, key -> new ArrayList<>()).add(reply);
    }


    /** 답 하나에 이어진 내 글이다. {@code pointed} 는 그 답을 가리켜 답장했으면 참이고, 바로 다음 글이라서 이어졌으면 거짓이다. */
    private record Reply(Long messageId, String text, boolean pointed) {
    }
}
