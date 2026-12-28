package com.bifos.assistant.chat.turn.application.dto;

import com.bifos.assistant.chat.conversation.domain.PendingMessage;
import com.bifos.assistant.chat.conversation.domain.PendingMessages;
import com.bifos.assistant.chat.conversation.domain.SentParts;
import com.bifos.assistant.chat.conversation.domain.type.TextSource;
import java.util.ArrayList;
import java.util.List;

/**
 * turn 의 글 가운데 스킬 커맨드를 찾을 자리다. 사람이 쓴 글에서만 찾고, 서버가 만든 글과 바깥에서 온 글에서는 찾지 않는다. 질문 카드의 답은 맨 앞만
 * 본다(ADR-035).
 */
public sealed interface SkillScope {

    /** 사람이 쓴 글이 없다. 스킬 목록도 읽지 않는다. */
    record None() implements SkillScope {
    }

    /** 예약 작업의 지시다. 맨 앞의 {@code /이름} 만 보고, 켜진 스킬이 아니면 거절한다. */
    record ScheduledInstruction() implements SkillScope {
    }

    /**
     * 사람이 쓴 글이 있는 자리다. 여러 글을 합친 본문이면 단추가 넣은 글의 자리는 없다. 질문 카드의 답은 본문의 맨 앞만 든다.
     *
     * @param spans 본문에서 {@code /} 를 찾을 자리. 앞에서부터의 순서다
     */
    record Typed(List<Span> spans) implements SkillScope {

        public Typed {
            spans = List.copyOf(spans);
        }


        boolean contains(int offset) {
            return spans.stream().anyMatch(span -> span.start() <= offset && offset < span.end());
        }
    }

    /** 본문의 한 자리다. {@code end} 는 들지 않는다. */
    record Span(int start, int end) {
    }


    static SkillScope none() {
        return new None();
    }


    /** 사람이 그대로 쓴 글 하나다. */
    static SkillScope typed(String text) {
        return new Typed(List.of(new Span(0, text.length())));
    }


    /**
     * 대기 줄을 거치지 않고 바로 보낸 글이다.
     *
     * @param cardAnswer 질문 카드의 답인가. 모델이 쓴 질문과 선택지가 섞여 있어 맨 앞만 본다
     */
    static SkillScope ofSent(TextSource source, boolean cardAnswer, String text) {
        return ofJoined(List.of(text.length()), List.of(searchedLength(source == TextSource.PERSON, cardAnswer, 0, text.length())));
    }


    /** {@link PendingMessages#merged()} 로 합쳐 보낼 대기 글이다. [이어 하기] 처럼 단추가 넣은 글의 자리는 뺀다. */
    static SkillScope ofQueue(PendingMessages queue) {
        List<PendingMessage> items = queue.nextBatch();
        List<Integer> lengths = items.stream().map(item -> item.content().length()).toList();
        List<Integer> searched = new ArrayList<>();
        for (int index = 0; index < items.size(); index++) {
            PendingMessage item = items.get(index);
            searched.add(searchedLength(
                item.source() == TextSource.PERSON && item.resume() == null, item.followed().cardAnswer(), index, lengths.get(index)));
        }
        return ofJoined(lengths, searched);
    }


    /**
     * 다시 시도할 저장된 질문이다. 예약 작업의 지시면 발화 때와 같게 판별한다. 단추가 넣은 글이나 카드의 답이 섞였는데 본문과 경계가 맞지 않으면 어느 글이 사람이 쓴 것인지 알 수 없어 찾지
     * 않는다.
     *
     * @param sent 저장한 글의 경계. 입력창에서 바로 보낸 글이면 null 이다
     */
    static SkillScope ofQuestion(String content, SentParts sent) {
        if (sent == null) {
            return typed(content);
        }
        if (sent.scheduled()) {
            return new ScheduledInstruction();
        }
        if (sent.byServer()) {
            return none();
        }
        List<SentParts.Part> parts = sent.parts();
        if (parts.stream().noneMatch(part -> part.pressed() || Boolean.TRUE.equals(part.cardAnswer()))) {
            return typed(content);
        }
        if (sent.bubbles(content).isEmpty()) {
            return none();
        }
        List<Integer> searched = new ArrayList<>();
        for (int index = 0; index < parts.size(); index++) {
            SentParts.Part part = parts.get(index);
            searched.add(searchedLength(!part.pressed(), Boolean.TRUE.equals(part.cardAnswer()), index, part.length()));
        }
        return ofJoined(parts.stream().map(SentParts.Part::length).toList(), searched);
    }


    /** 글 하나에서 앞에서부터 찾아볼 길이다. 카드의 답은 그 글이 본문의 맨 앞일 때 첫 글자의 {@code /} 만 본다. */
    private static int searchedLength(boolean person, boolean cardAnswer, int index, int length) {
        if (!person || cardAnswer && index > 0) {
            return 0;
        }
        return cardAnswer ? Math.min(1, length) : length;
    }


    private static SkillScope ofJoined(List<Integer> lengths, List<Integer> searched) {
        List<Span> spans = new ArrayList<>();
        int start = 0;
        for (int index = 0; index < lengths.size(); index++) {
            if (searched.get(index) > 0) {
                spans.add(new Span(start, start + searched.get(index)));
            }
            start += lengths.get(index) + PendingMessages.SEPARATOR.length();
        }
        return spans.isEmpty() ? none() : new Typed(spans);
    }
}
