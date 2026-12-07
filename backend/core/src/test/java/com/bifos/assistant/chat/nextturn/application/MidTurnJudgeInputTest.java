package com.bifos.assistant.chat.nextturn.application;

import static org.assertj.core.api.Assertions.assertThat;

import com.bifos.assistant.chat.conversation.domain.ChatMessage;
import com.bifos.assistant.chat.conversation.domain.ReplyRef;
import com.bifos.assistant.chat.conversation.domain.ResumeRef;
import com.bifos.assistant.chat.conversation.domain.SentParts;
import com.bifos.assistant.shared.util.ExternalData;
import java.time.Instant;
import java.util.List;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/** 판단 입력의 질문 글에서 입력창 글이 아닌 조각만 감싸는지 본다(mid-turn-message 설계 「판단 입력」). */
class MidTurnJudgeInputTest {

    private static final Instant NOW = Instant.parse("2026-12-08T00:00:00Z");


    @Test
    @DisplayName("입력창 글로만 연 질문은 감싸지 않고 그대로 넣는다")
    void typedQuestionStaysPlain() {
        ChatMessage question = ChatMessage.fromUser(1L, 2L, "노트북 찾아 줘", NOW);

        assertThat(MidTurnJudgeInput.questionText(question)).isEqualTo("노트북 찾아 줘");
    }


    @Test
    @DisplayName("답이 끝난 뒤 고른 질문 카드 선택지처럼 조각 정보 없이 다른 메시지를 가리킨 질문은 통째로 감싼다")
    void replyWithoutPartsIsWrapped() {
        ChatMessage question = ChatMessage.fromUser(1L, 2L, "선택지 글", NOW).replyTo(new ReplyRef(9L, null, null));

        assertThat(MidTurnJudgeInput.questionText(question)).isEqualTo(ExternalData.wrap("선택지 글"));
    }


    @Test
    @DisplayName("대기 글로 연 질문에 질문 카드 답과 이어 하기 조각이 있으면 그 조각만 감싸고 입력창 글은 그대로 둔다")
    void foreignPartsAreWrapped() {
        ChatMessage question = ChatMessage.fromUser(1L, 2L, "직접 쓴 글\n\n카드 답\n\n이어 하기", NOW).withSentParts(new SentParts(List.of(
            new SentParts.Part(1L, "직접 쓴 글".length(), NOW, null),
            new SentParts.Part(2L, "카드 답".length(), NOW, 9L),
            new SentParts.Part(3L, "이어 하기".length(), NOW, null, new ResumeRef(8L, "item-1")))));

        assertThat(MidTurnJudgeInput.questionText(question))
            .isEqualTo("직접 쓴 글\n\n" + ExternalData.wrap("카드 답") + "\n\n" + ExternalData.wrap("이어 하기"));
    }


    @Test
    @DisplayName("조각 경계가 본문과 맞지 않으면 입력창 글이 아닌 조각이 하나라도 있을 때 질문 글을 통째로 감싼다")
    void misalignedPartsWrapWhole() {
        ChatMessage question = ChatMessage.fromUser(1L, 2L, "경계가 어긋난 글", NOW).withSentParts(new SentParts(List.of(
            new SentParts.Part(1L, 2, NOW, null),
            new SentParts.Part(2L, 100, NOW, 9L))));

        assertThat(MidTurnJudgeInput.questionText(question)).isEqualTo(ExternalData.wrap("경계가 어긋난 글"));
    }
}
