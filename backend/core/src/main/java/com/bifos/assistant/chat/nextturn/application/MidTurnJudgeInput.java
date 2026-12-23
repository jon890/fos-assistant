package com.bifos.assistant.chat.nextturn.application;

import com.bifos.assistant.chat.conversation.domain.ChatMessage;
import com.bifos.assistant.chat.conversation.domain.PendingMessage;
import com.bifos.assistant.chat.conversation.domain.PendingMessages;
import com.bifos.assistant.chat.conversation.domain.SentParts;
import com.bifos.assistant.chat.conversation.domain.type.SteerState;
import com.bifos.assistant.chat.conversation.infra.ChatMessageRepository;
import com.bifos.assistant.chat.turn.application.TurnCancellation;
import com.bifos.assistant.chat.turn.application.TurnHandle;
import com.bifos.assistant.chat.turn.application.dto.OpenWork;
import com.bifos.assistant.chat.turn.application.dto.TurnIntent;
import com.bifos.assistant.shared.util.ExternalData;
import com.bifos.assistant.usage.execution.application.ExecutionQuestions;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

/**
 * 답 중 글 판단 실행에 넣을 입력을 만든다(docs/features/chat/mid-turn-message/design.md 의 「판단 입력」).
 *
 * <p>도는 답의 요청, 이 turn 에 이미 넣은 글과 그 한 줄, 대기 줄의 앞 글과 그 판단 상태, 이 대화의 끝나지 않은 맡긴 일 목록, 새 글이다. 맡긴 일의 제목처럼
 * 모델이 쓴 글과 입력창 글이 아닌 조각은 {@link ExternalData#wrap} 으로 감싼다. 항목마다 길이 상한을 둔다. 새 글은 대기 글 상한을 그대로 따른다.
 */
@Component
@RequiredArgsConstructor
class MidTurnJudgeInput {

    static final int REQUEST_LIMIT = 1000;
    static final int ITEM_LIMIT = 500;
    static final int WORKS_LIMIT = 3000;

    private final TurnCancellation turns;
    private final ChatMessageRepository messages;
    private final ExecutionQuestions questions;


    String build(Long rootExecutionId, PendingMessages queue, PendingMessage item, List<OpenWork> works) {
        StringBuilder input = new StringBuilder();
        input.append("## 도는 답의 요청\n").append(request(rootExecutionId)).append("\n\n");
        List<ChatMessage> steered = steeredInto(rootExecutionId);
        if (!steered.isEmpty()) {
            input.append("## 이 답에 이미 넣은 글\n");
            steered.forEach(message -> input.append("- ").append(clip(message.content(), ITEM_LIMIT))
                .append(" (").append(message.steerState().name()).append(")\n"));
            input.append('\n');
        }
        List<PendingMessage> before = queue.items().stream().takeWhile(other -> !other.id().equals(item.id())).toList();
        if (!before.isEmpty()) {
            input.append("## 대기 글(아직 보내지 않은 앞 글)\n");
            before.forEach(other -> input.append("- ").append(pendingLine(other)).append('\n'));
            input.append('\n');
        }
        if (!works.isEmpty()) {
            input.append("## 맡긴 일\n").append(ExternalData.wrap(clip(worksText(works), WORKS_LIMIT))).append("\n\n");
        }
        input.append("## 새 글\n").append(item.content());
        return input.toString();
    }


    /** 카드에서 만든 글과 여러 출처가 섞일 수 있는 대기 묶음은 사용자가 직접 쓴 질문으로 보지 않는다. */
    boolean directQuestion(Long rootExecutionId) {
        TurnIntent intent = turns.find(rootExecutionId).map(TurnHandle::getIntent).orElse(null);
        return intent instanceof TurnIntent.Fresh fresh && fresh.savedQuestionId() == null && fresh.pendingIds().isEmpty();
    }


    /** 도는 답이 무엇을 하는 중인지다. 사람이 보낸 질문과 다시 시도는 그 질문 글이다. */
    private String request(Long rootExecutionId) {
        TurnIntent intent = turns.find(rootExecutionId).map(TurnHandle::getIntent).orElse(null);
        if (intent instanceof TurnIntent.DelegationResults) {
            return "맡긴 일의 결과를 전하는 중";
        }
        if (intent instanceof TurnIntent.LoginContinuation) {
            return "로그인을 마치고 이어 가는 중";
        }
        return questions.messageIdOf(rootExecutionId)
            .flatMap(messages::findById)
            .map(MidTurnJudgeInput::questionText)
            .orElse("(질문을 읽지 못했다)");
    }


    /**
     * 질문 글이다. 대기 글로 연 차례면 글마다 나눠, 입력창 글이 아닌 조각(가리킨 메시지가 있는 질문 카드 답, [이어 하기] 글)을 감싼다. 경계가 맞지
     * 않으면 그런 조각이 하나라도 있을 때 통째로 감싼다. 조각 정보가 없어도 질문이 다른 메시지를 가리키면(답이 끝난 뒤 고른 질문 카드 선택지는 대기 줄을
     * 거치지 않아 메시지 단위의 가리킨 번호만 있다) 통째로 감싼다.
     */
    static String questionText(ChatMessage question) {
        SentParts sent = question.sentParts();
        String content = question.content();
        if (sent == null || sent.parts().stream().noneMatch(MidTurnJudgeInput::foreign)) {
            String text = clip(content, REQUEST_LIMIT);
            return question.reply() != null ? ExternalData.wrap(text) : text;
        }
        List<SentParts.PartReply> bubbles = sent.bubbles(content);
        if (bubbles.size() != sent.parts().size()) {
            return ExternalData.wrap(clip(content, REQUEST_LIMIT));
        }
        StringBuilder text = new StringBuilder();
        int left = REQUEST_LIMIT;
        for (int index = 0; index < bubbles.size() && left > 0; index++) {
            String piece = clip(bubbles.get(index).text(), left);
            left -= bubbles.get(index).text().length();
            text.append(index > 0 ? PendingMessages.SEPARATOR : "").append(foreign(sent.parts().get(index)) ? ExternalData.wrap(piece) : piece);
        }
        return text.toString();
    }


    private static boolean foreign(SentParts.Part part) {
        return part.replyMessageId() != null || part.resume() != null;
    }


    /** 이 turn 에 넣었거나 남긴 답 중 글이다. 행 번호 순서다. */
    private List<ChatMessage> steeredInto(Long rootExecutionId) {
        List<ChatMessage> rows = new ArrayList<>();
        for (SteerState state : SteerState.values()) {
            rows.addAll(messages.findBySteerExecutionIdAndSteerStateOrderByIdAsc(rootExecutionId, state));
        }
        rows.sort(Comparator.comparing(ChatMessage::id));
        return rows;
    }


    /** 대기 글 한 줄이다. 가리킨 메시지가 있는 글과 [이어 하기] 글은 입력창 글이 아니라 감싼다. */
    private static String pendingLine(PendingMessage other) {
        String text = clip(other.content(), ITEM_LIMIT);
        String body = other.replyMessageId() != null || other.resume() != null ? ExternalData.wrap(text) : text;
        String state = other.judgment() == null ? "판단하지 않음" : other.judgment().name();
        return body + " (" + state + ")";
    }


    private static String worksText(List<OpenWork> works) {
        StringBuilder text = new StringBuilder();
        for (OpenWork work : works) {
            text.append("- 카드 ").append(work.key()).append(" / ").append(work.title() == null ? "제목 없음" : work.title())
                .append(" / ").append(work.state()).append('\n');
            work.lines().forEach(line -> text.append("  - ").append(line.name()).append(" / ").append(line.state()).append('\n'));
        }
        return text.toString().stripTrailing();
    }


    static String clip(String text, int limit) {
        if (text == null) {
            return "";
        }
        return text.length() <= limit ? text : text.substring(0, limit) + "…(잘림)";
    }
}
