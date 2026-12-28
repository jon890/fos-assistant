package com.bifos.assistant.chat;

import static org.assertj.core.api.Assertions.assertThat;

import com.bifos.assistant.chat.conversation.domain.PendingMessages;
import com.bifos.assistant.chat.conversation.domain.ChatMessage;
import com.bifos.assistant.chat.conversation.domain.ResumeRef;
import com.bifos.assistant.chat.conversation.domain.SentParts;
import com.bifos.assistant.chat.conversation.domain.StoppedQuestionRef;
import com.bifos.assistant.chat.conversation.domain.type.SteerState;
import com.bifos.assistant.chat.conversation.domain.type.TextSource;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.json.JsonMapper;

/** 사용자 메시지의 글마다 경계 칸({@code chat_message.sent_parts})을 본다(instant-bubble 설계). */
class SentPartsTest {

    @Test
    @DisplayName("경계는 저장한 JSON 에서 같은 값으로 읽힌다")
    void roundTrips() {
        SentParts parts = new SentParts(List.of(
            new SentParts.Part(1733193600123456L, 3, Instant.parse("2026-12-03T01:02:03.123456Z")),
            new SentParts.Part(1733193600123457L, 2, Instant.parse("2026-12-03T01:02:04Z"))));

        assertThat(parts.encode()).startsWith("{\"version\":1,");
        assertThat(SentParts.decode(parts.encode())).isEqualTo(parts);
    }


    @Test
    @DisplayName("단추가 바로 보낸 글의 표시는 저장했다 읽어도 남고, 사람이 보낸 글에는 칸을 쓰지 않는다")
    void roundTripsPressedMark() {
        Instant at = Instant.parse("2026-12-03T01:02:03Z");
        SentParts card = SentParts.of(TextSource.CARD, "로그인을 마쳤어요.", at);
        SentParts button = SentParts.of(TextSource.BUTTON, "비교해 줘", at);
        SentParts typed = new SentParts(List.of(new SentParts.Part(1L, 3, Instant.parse("2026-12-03T01:02:03Z"))));

        assertThat(SentParts.decode(card.encode()).parts()).singleElement()
            .satisfies(part -> assertThat(part.card()).isTrue());
        assertThat(SentParts.decode(button.encode()).parts()).singleElement()
            .satisfies(part -> assertThat(part.button()).isTrue());
        assertThat(button.encode()).doesNotContain("card");
        SentParts continued = new SentParts(List.of(new SentParts.Part(0L, 10, at, null, null, null, true, null, 7L, null)));
        assertThat(SentParts.decode(continued.encode())).isEqualTo(continued);
        assertThat(JsonMapper.builder().build().writeValueAsString(continued.parts())).as("화면에는 실행 번호를 보내지 않는다")
            .contains("card").doesNotContain("originExecutionId");
        assertThat(typed.encode()).doesNotContain("card", "button");
        assertThat(SentParts.of(TextSource.PERSON, "직접 쓴 글", at)).isNull();
    }


    @Test
    @DisplayName("비었거나 깨졌거나 모르는 버전인 값은 칸이 없는 것으로 읽는다")
    void unreadableValueIsAbsent() {
        assertThat(SentParts.decode(null)).isNull();
        assertThat(SentParts.decode(" ")).isNull();
        assertThat(SentParts.decode("{깨진")).isNull();
        assertThat(SentParts.decode("{\"version\":2,\"parts\":[{\"pendingId\":1,\"length\":1,\"sentAt\":\"2026-12-03T00:00:00Z\"}]}"))
            .isNull();
        assertThat(SentParts.decode("{\"version\":1,\"parts\":[]}")).isNull();
        assertThat(SentParts.decode("{\"version\":1,\"parts\":[{\"pendingId\":1,\"sentAt\":\"2026-12-03T00:00:00Z\"}]}"))
            .isNull();
        assertThat(SentParts.decode("{\"version\":1,\"parts\":[{\"pendingId\":1,\"length\":1,\"sentAt\":\"어제\"}]}"))
            .isNull();
    }


    @Test
    @DisplayName("글이 가리킨 메시지 번호는 저장했다 같은 값으로 읽히고, 없는 글은 칸을 쓰지 않는다")
    void roundTripsReplyMessageId() {
        SentParts parts = new SentParts(List.of(
            new SentParts.Part(1L, 6, Instant.parse("2026-12-03T01:02:03Z"), 42L),
            new SentParts.Part(2L, 2, Instant.parse("2026-12-03T01:02:04Z"))));

        assertThat(parts.encode()).contains("\"replyMessageId\":42").containsOnlyOnce("replyMessageId");
        assertThat(SentParts.decode(parts.encode())).isEqualTo(parts);
    }


    @Test
    @DisplayName("멈춘 앞 질문의 번호는 저장했다 같은 값으로 읽히고, 없으면 칸을 쓰지 않으며 깨진 값은 없는 것으로 읽는다")
    void roundTripsStoppedQuestion() {
        SentParts plain = new SentParts(List.of(new SentParts.Part(1L, 6, Instant.parse("2026-12-03T01:02:03Z"))));
        SentParts following = plain.withStoppedQuestion(new StoppedQuestionRef(42L, true));

        assertThat(SentParts.decode(following.encode())).isEqualTo(following);
        assertThat(plain.encode()).doesNotContain("stoppedQuestion");
        assertThat(SentParts.decode(following.encode().replace("\"executionId\":42", "\"executionId\":null"))).isEqualTo(plain);
    }


    @Test
    @DisplayName("이어 하기로 보낸 글의 브리핑 답과 항목은 저장했다 같은 값으로 읽히고, 칸이 없거나 깨진 옛 값은 빈 목록이다")
    void roundTripsResume() {
        ResumeRef resume = new ResumeRef(88L, "r2");
        SentParts parts = new SentParts(List.of(
            new SentParts.Part(1L, 6, Instant.parse("2026-12-03T01:02:03Z"), null, resume),
            new SentParts.Part(2L, 2, Instant.parse("2026-12-03T01:02:04Z"))));

        assertThat(parts.encode()).containsOnlyOnce("\"resume\":{\"messageId\":88,\"itemId\":\"r2\"}");
        assertThat(SentParts.decode(parts.encode())).isEqualTo(parts);
        assertThat(SentParts.decode(parts.encode()).resumes()).containsExactly(resume);
        assertThat(SentParts.decode(
            "{\"version\":1,\"parts\":[{\"pendingId\":1,\"length\":1,\"sentAt\":\"2026-12-03T00:00:00Z\"}]}").resumes()).isEmpty();
        assertThat(SentParts.decode("{\"version\":1,\"parts\":[{\"pendingId\":1,\"length\":1,"
            + "\"sentAt\":\"2026-12-03T00:00:00Z\",\"resume\":{\"messageId\":88}}]}").resumes()).isEmpty();
    }


    @Test
    @DisplayName("할 일의 「지금 하기」 로 보낸 글의 참조는 할 일 번호만 저장했다 같은 값으로 읽히고, 브리핑 참조가 아니며, 종류가 둘인 참조는 없는 것으로 읽는다")
    void roundTripsFollowUpStart() {
        UUID id = UUID.fromString("0190a000-0000-7000-8000-000000000001");
        ResumeRef resume = ResumeRef.followUp(id);
        SentParts parts = new SentParts(List.of(new SentParts.Part(1L, 6, Instant.parse("2026-12-03T01:02:03Z"), null, resume)));

        assertThat(parts.encode()).containsOnlyOnce("\"resume\":{\"followUp\":\"" + id + "\"}");
        assertThat(SentParts.decode(parts.encode()).resumes()).containsExactly(resume);
        assertThat(resume.briefing()).isFalse();
        assertThat(resume.startedFrom(id)).isTrue();
        assertThat(resume.startedFrom(UUID.randomUUID())).isFalse();
        assertThat(SentParts.decode("{\"version\":1,\"parts\":[{\"pendingId\":1,\"length\":1,"
            + "\"sentAt\":\"2026-12-03T00:00:00Z\",\"resume\":{\"messageId\":88,\"itemId\":\"r1\",\"followUp\":\"" + id + "\"}}]}")
            .resumes()).isEmpty();
    }


    @Test
    @DisplayName("할 일 보드 대기 카드에서 보낸 글의 참조는 열쇠만 저장했다 같은 값으로 읽히고, 멈춤 열쇠가 빈 카드 참조는 없는 것으로 읽는다")
    void roundTripsCatalogResume() {
        ResumeRef resume = ResumeRef.catalog("action:a", List.of("action:a", "ask:7"));
        SentParts parts = new SentParts(List.of(new SentParts.Part(1L, 6, Instant.parse("2026-12-03T01:02:03Z"), null, resume)));

        assertThat(parts.encode()).containsOnlyOnce("\"resume\":{\"catalog\":{\"lead\":\"action:a\",\"stops\":[\"action:a\",\"ask:7\"]}}");
        assertThat(SentParts.decode(parts.encode()).resumes()).containsExactly(resume);
        assertThat(SentParts.decode(parts.encode()).resumes().getFirst().briefing()).isFalse();
        assertThat(SentParts.decode("{\"version\":1,\"parts\":[{\"pendingId\":1,\"length\":1,"
            + "\"sentAt\":\"2026-12-03T00:00:00Z\",\"resume\":{\"catalog\":{\"lead\":\"action:a\",\"stops\":[]}}}]}").resumes()).isEmpty();
    }


    @Test
    @DisplayName("모르는 칸이 있어도 읽는다. 앞 이미지가 새 칸을 버리고 읽는 것과 같은 해석이다")
    void ignoresUnknownField() {
        assertThat(SentParts.decode(
            "{\"version\":1,\"parts\":[{\"pendingId\":1,\"length\":1,\"sentAt\":\"2026-12-03T00:00:00Z\",\"later\":7}]}"))
                .isEqualTo(new SentParts(List.of(new SentParts.Part(1L, 1, Instant.parse("2026-12-03T00:00:00Z")))));
    }


    @Test
    @DisplayName("가리킨 번호가 있는 글만 본문을 경계 길이로 잘라 그 글과 함께 낸다")
    void repliesSliceContent() {
        SentParts parts = new SentParts(List.of(
            new SentParts.Part(1L, 6, Instant.parse("2026-12-03T01:02:03Z"), 42L),
            new SentParts.Part(2L, 2, Instant.parse("2026-12-03T01:02:04Z")),
            new SentParts.Part(3L, 3, Instant.parse("2026-12-03T01:02:05Z"), 43L)));

        assertThat(parts.replies("가게: 마트\n\n우산\n\n날짜!")).containsExactly(
            new SentParts.PartReply(42L, "가게: 마트"), new SentParts.PartReply(43L, "날짜!"));
    }


    @Test
    @DisplayName("말풍선은 모든 글을 가리킨 번호와 함께 내고 본문과 경계가 어긋나면 비운다")
    void bubblesFollowBoundaries() {
        Instant at = Instant.parse("2026-12-03T01:02:03Z");
        SentParts parts = new SentParts(List.of(new SentParts.Part(1L, 2, at, 42L), new SentParts.Part(2L, 3, at)));

        assertThat(parts.bubbles("안녕\n\n가게요")).containsExactly(
            new SentParts.PartReply(42L, "안녕"), new SentParts.PartReply(null, "가게요"));
        assertThat(parts.bubbles("안녕 가게요!")).as("구분자가 없다").isEmpty();
        assertThat(parts.bubbles("안녕\n\n가게요 더")).as("길이가 남는다").isEmpty();
    }


    @Test
    @DisplayName("판단을 거친 글의 한 줄은 버전 그대로 조각에 쓰고, 모르는 값은 없는 것으로 읽는다")
    void lineRoundTripsAndUnknownIsDropped() {
        SentParts parts = new SentParts(List.of(
            new SentParts.Part(1L, 3, Instant.parse("2026-12-07T00:00:00Z"), null, null, SteerState.CARRIED_OVER),
            new SentParts.Part(2L, 2, Instant.parse("2026-12-07T00:00:01Z"))));

        String encoded = parts.encode();

        assertThat(encoded).startsWith("{\"version\":1,").contains("\"line\":\"CARRIED_OVER\"");
        assertThat(SentParts.decode(encoded)).isEqualTo(parts);
        assertThat(SentParts.decode(encoded.replace("CARRIED_OVER", "NEW_LINE")).parts().getFirst().line()).isNull();
    }


    @Test
    @DisplayName("바로 보낸 카드의 답은 어느 카드의 답인지를 저장해도 남기고, 가리킨 글로 남길 때만 가리킨 번호가 있다")
    void keepsAnsweredCard() {
        Instant at = Instant.parse("2026-12-03T01:02:03Z");
        SentParts plain = SentParts.ofCardAnswer(42L, false, "가게: 시장", at);
        SentParts pointed = SentParts.ofCardAnswer(42L, true, "가게: 시장", at);

        assertThat(SentParts.decode(plain.encode())).isEqualTo(plain);
        assertThat(plain.parts().getFirst().askMessageId()).isEqualTo(42L);
        assertThat(plain.replies("가게: 시장")).isEmpty();
        assertThat(plain.typed("가게: 시장")).containsExactly("가게: 시장");
        assertThat(pointed.replies("가게: 시장")).containsExactly(new SentParts.PartReply(42L, "가게: 시장"));
    }


    @Test
    @DisplayName("서버가 대신 남긴 글이라는 표시는 저장해도 남고, 그 글은 사용자가 직접 쓴 글이 아니다")
    void keepsServerMark() {
        Instant at = Instant.parse("2026-12-03T01:02:03Z");
        SentParts parts = SentParts.decode(SentParts.ofServer("예약한 지시", at).encode());

        assertThat(parts.byServer()).isTrue();
        assertThat(parts.scheduled()).as("예약 지시가 아닌 서버 글").isFalse();
        assertThat(SentParts.decode(SentParts.ofSchedule("예약한 지시", at).encode())).isEqualTo(SentParts.ofSchedule("예약한 지시", at));
        assertThat(ChatMessage.fromUser(1L, 2L, "예약한 지시", at).withSentParts(parts).typed()).isEmpty();
    }


    @Test
    @DisplayName("사용자의 말에는 비서가 쓴 제안의 글만 빠지고 사용자가 정해 둔 시작 글은 남으며, 경계가 어긋나면 비어 있다")
    void dropsAssistantTextFromUserWords() {
        Instant at = Instant.parse("2026-12-03T01:02:03Z");
        UUID id = UUID.randomUUID();
        SentParts mixed = SentParts.decode(new SentParts(List.of(new SentParts.Part(1L, 4, at), new SentParts.Part(2L, 4, at, null, ResumeRef.proposal(id)),
            new SentParts.Part(3L, 4, at, null, ResumeRef.followUp(id)))).encode());

        assertThat(ChatMessage.fromUser(1L, 2L, "직접 씀\n\n비서 글\n\n정한 글", at).withSentParts(mixed).saidByUser()).contains("직접 씀\n\n정한 글");
        assertThat(ChatMessage.fromUser(1L, 2L, "경계가 어긋난 글", at).withSentParts(mixed).saidByUser()).isEmpty();
        assertThat(ChatMessage.fromUser(1L, 2L, "경계 없는 글", at).saidByUser()).contains("경계 없는 글");
    }


    @Test
    @DisplayName("직접 쓴 글에는 단추가 넣은 조각이 빠지고, 단추 조각이 있는데 경계가 어긋나면 비어 있다")
    void keepsOnlyTypedParts() {
        Instant at = Instant.parse("2026-12-03T01:02:03Z");
        SentParts mixed = new SentParts(List.of(new SentParts.Part(1L, 4, at), new SentParts.Part(2L, 4, at, null, new ResumeRef(1L, "r1"))));

        assertThat(ChatMessage.fromUser(1L, 2L, "직접 씀\n\n이어 해", at).withSentParts(mixed).typed()).containsExactly("직접 씀");
        assertThat(ChatMessage.fromUser(1L, 2L, "경계가 어긋난 글", at).withSentParts(mixed).typed()).isEmpty();
        assertThat(ChatMessage.fromUser(1L, 2L, "비교해 줘", at).withSentParts(SentParts.of(TextSource.BUTTON, "비교해 줘", at)).typed()).isEmpty();
        assertThat(ChatMessage.fromUser(1L, 2L, "경계 없는 글", at).typed()).containsExactly("경계 없는 글");
    }


    @Test
    @DisplayName("단추가 넣은 조각이 하나라도 섞이거나 서버가 남긴 글이면 사용자가 직접 쓴 글로만 된 메시지가 아니다")
    void mixedMessageIsNotTypedOnly() {
        Instant at = Instant.parse("2026-12-03T01:02:03Z");
        SentParts.Part typed = new SentParts.Part(1L, 4, at);
        ChatMessage message = ChatMessage.fromUser(1L, 2L, "직접 씀", at);
        assertThat(message.typedOnly()).isTrue();
        assertThat(message.withSentParts(new SentParts(List.of(typed, typed))).typedOnly()).isTrue();

        for (SentParts mixed : List.of(
            SentParts.of(TextSource.BUTTON, "직접 씀", at), SentParts.of(TextSource.CARD, "직접 씀", at), SentParts.ofServer("직접 씀", at),
            new SentParts(List.of(typed, SentParts.of(TextSource.BUTTON, "비서 글", at).parts().getFirst())),
            new SentParts(List.of(typed, new SentParts.Part(2L, 4, at, null, ResumeRef.proposal(UUID.randomUUID())))))) {
            ChatMessage sent = ChatMessage.fromUser(1L, 2L, "직접 씀", at).withSentParts(SentParts.decode(mixed.encode()));
            assertThat(sent.typedOnly()).as(mixed.encode()).isFalse();
        }
    }


    @Test
    @DisplayName("지켜보기의 이어서 하기 조각만 처음 부탁으로 바꾸고 함께 보낸 사용자의 글은 남긴다. 경계가 맞지 않으면 바꿀 글만 준다")
    void replacesOnlyWatchPart() {
        Instant now = Instant.parse("2026-11-02T00:00:00Z");
        String pressed = "「가상극장 표」 이어서 해 줘";
        String typed = "창가로 부탁해";
        SentParts parts = new SentParts(List.of(new SentParts.Part(1L, pressed.length(), now, null, ResumeRef.watch(7L)), new SentParts.Part(2L, typed.length(), now)));

        assertThat(parts.replacingModelText(pressed + PendingMessages.SEPARATOR + typed, (ref, text) -> "처음 부탁 " + ref.messageId()))
            .isEqualTo("처음 부탁 7" + PendingMessages.SEPARATOR + typed);
        assertThat(parts.replacingModelText("맞지 않는 본문", (ref, text) -> "처음 부탁")).isEqualTo("처음 부탁");
        assertThat(new SentParts(List.of(new SentParts.Part(2L, typed.length(), now))).replacingModelText(typed, (ref, text) -> "처음 부탁")).isEqualTo(typed);
    }


    @Test
    @DisplayName("다르게 하기로 보낸 글에서는 사용자가 적은 조각만 직접 쓴 글로 세고, 할 일의 글이 섞였으면 직접 쓴 글로만 된 메시지가 아니다")
    void countsDirectionAsTyped() {
        Instant at = Instant.parse("2026-12-03T00:00:00Z");
        UUID id = UUID.randomUUID();
        SentParts parts = SentParts.decode(new SentParts(List.of(new SentParts.Part(1L, 3, at, null, ResumeRef.proposal(id)),
            new SentParts.Part(2L, 5, at, null, ResumeRef.direction(id)))).encode());
        ChatMessage message = ChatMessage.fromUser(1L, 2L, "할 일\n\n미뤄 줘요", at).withSentParts(parts);

        assertThat(parts.resumes()).allMatch(ref -> ref.startedFrom(id));
        assertThat(message.typed()).containsExactly("미뤄 줘요");
        assertThat(message.saidByUser()).contains("미뤄 줘요");
        assertThat(message.typedOnly()).isFalse();
    }
}
