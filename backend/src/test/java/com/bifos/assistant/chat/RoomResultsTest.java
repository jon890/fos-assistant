package com.bifos.assistant.chat;

import static org.assertj.core.api.Assertions.assertThat;

import com.bifos.assistant.chat.conversation.application.RoomResults;
import com.bifos.assistant.chat.conversation.application.dto.RoomResult;
import com.bifos.assistant.chat.conversation.domain.ChatMessage;
import com.bifos.assistant.chat.conversation.domain.RoomLines;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.util.List;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/** 결과 메시지 본문을 쓰고 읽고, 사람이 읽는 글로 바꾸는 규칙을 본다(check-result-message 설계 「결과 메시지의 저장 모양」). */
class RoomResultsTest {

    /** 화면 쪽 {@code test/repo/room-notice.test.ts} 와 같은 표본이다. 두 쪽의 읽을 수 있는 글이 같은지 대조한다. */
    private static final Path FIXTURES = Path.of("..", "test", "repo", "fixtures");


    @Test
    @DisplayName("쓴 본문은 머리와 JSON 이고 다시 읽으면 같은 값이다")
    void writesHeadAndJsonAndReadsBack() {
        RoomResult result = new RoomResult(
            RoomResult.VERSION,
            RoomResult.CHECK,
            new RoomResult.Agent("career", "커리어 담당", null, "GREEN"),
            List.of(new RoomResult.Line("QUESTION", "면접 날짜를 알려 주세요", null, null)),
            7L,
            "**물어보고 싶은 것**");

        String content = RoomResults.content(result);

        assertThat(content).startsWith("[결과 메시지] {").doesNotContain("\"link\":null");
        assertThat(RoomResults.read(content)).contains(result);
        assertThat(RoomResults.readable(content)).isEqualTo("커리어 담당의 결과\n면접 날짜를 알려 주세요\n\n**물어보고 싶은 것**");
    }


    @Test
    @DisplayName("표본 JSON 의 읽을 수 있는 글은 화면 쪽과 함께 쓰는 기대 글과 같다")
    void readableTextMatchesSharedFixture() throws IOException {
        String json = Files.readString(FIXTURES.resolve("room-result.json"), StandardCharsets.UTF_8).strip();
        String expected = Files.readString(FIXTURES.resolve("room-result.txt"), StandardCharsets.UTF_8).stripTrailing();

        assertThat(RoomResults.readable(RoomLines.RESULT_HEAD + json)).isEqualTo(expected);
    }


    @Test
    @DisplayName("모르는 버전과 읽지 못한 JSON 은 결과를 보이지 못했다는 글이고, 결과 메시지가 아니면 원문 그대로다")
    void unreadableAndPlainContent() {
        assertThat(RoomResults.readable("[결과 메시지] {\"v\":2,\"lines\":[]}")).isEqualTo("결과를 보이지 못했어요");
        assertThat(RoomResults.readable("[결과 메시지] {깨진")).isEqualTo("결과를 보이지 못했어요");
        assertThat(RoomResults.read("[결과 메시지] {\"v\":2}")).isEmpty();
        assertThat(RoomResults.readable("살펴봤지만 새로 알릴 것이 없어요")).isEqualTo("살펴봤지만 새로 알릴 것이 없어요");
    }


    @Test
    @DisplayName("결과 메시지는 옮긴 줄이자 끼어든 줄이고, 같은 머리의 사용자 글은 아니다")
    void resultLinesAreTransfers() {
        ChatMessage line = ChatMessage.fromSystem(1L, "[결과 메시지] {\"v\":1}", Instant.now());

        assertThat(RoomLines.isResult(line)).isTrue();
        assertThat(RoomLines.isTransfer(line)).isTrue();
        assertThat(RoomLines.interjected(line)).isTrue();
        assertThat(RoomLines.isTransfer(ChatMessage.fromSystem(1L, "먼저 살펴보기를 시작했어요", Instant.now()))).isFalse();
    }
}
