package com.bifos.assistant.chat.turn.presentation;

import static org.assertj.core.api.Assertions.assertThat;

import com.bifos.assistant.chat.conversation.domain.ChatMessage;
import com.bifos.assistant.chat.conversation.domain.ReplyRef;
import java.time.Instant;
import java.util.Map;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.springframework.test.util.ReflectionTestUtils;

/** 답장 상자 글이 답 안의 블록 원문을 보이지 않는지 본다(warm-companion 설계 「답장 인용과 복사」). 웹의 {@code excerptOf} 와 같은 규칙이다. */
class ReplyViewsTest {

    @Test
    @DisplayName("결과 메시지를 집은 답장 상자는 JSON 이 아니라 읽을 수 있는 글의 앞 두 줄이다")
    void resultMessageExcerptIsReadableText() {
        ChatMessage result = ChatMessage.fromSystem(1L,
            "[결과 메시지] {\"v\":1,\"kind\":\"CHECK\",\"agent\":{\"name\":\"커리어 담당\"},"
                + "\"lines\":[{\"type\":\"QUESTION\",\"text\":\"면접 날짜를 알려 주세요\"}],\"detail\":\"자세히\"}",
            Instant.now());
        ReflectionTestUtils.setField(result, "id", 10L);
        ChatMessage reply = ChatMessage.fromUser(1L, 2L, "다음 주예요", Instant.now()).replyTo(new ReplyRef(10L, null, null));

        ChatDtos.ReplyView view = ReplyViews.of(reply, Map.of(10L, result), Map.of(), Map.of());

        assertThat(view.excerpt()).isEqualTo("커리어 담당의 결과\n면접 날짜를 알려 주세요");
    }


    @Test
    @DisplayName("비서의 제안으로 시작한 글을 집은 답장 상자는 머리와 근거를 떼고 목표 글부터 보인다")
    void suggestionStartExcerptBeginsWithGoal() {
        String suggested = "비서의 제안\n교환 기한이 금요일이에요\n\n교환 방법을 확인해 줘\n\n이렇게 해 줘\n1) 조건 보기";

        assertThat(excerptOfReplyTo(ChatMessage.fromUser(1L, 2L, suggested, Instant.now()))).isEqualTo("교환 방법을 확인해 줘\n이렇게 해 줘");
        assertThat(excerptOfReplyTo(ChatMessage.fromUser(1L, 2L, "비서의 제안\n근거\n\n목표 첫 줄\n목표 둘째 줄", Instant.now())))
            .isEqualTo("목표 첫 줄\n목표 둘째 줄");
    }


    @ParameterizedTest
    @CsvSource(
        delimiter = '|',
        value = {
            "교환 방법을 확인해 줘//이렇게 해 줘/1) 조건 보기|교환 방법을 확인해 줘/이렇게 해 줘",
            "내일 날씨 알려 줘|내일 날씨 알려 줘",
            "비서의 제안|비서의 제안",
            "비서의 제안/그게 뭐야?/알려 줘|비서의 제안/그게 뭐야?"})
    @DisplayName("근거 없는 옛 제안, 보통 글, 사용자가 직접 비서의 제안이라고 쓴 글은 앞 두 줄을 그대로 보인다")
    void keepsOtherUserTexts(String content, String expected) {
        ChatMessage original = ChatMessage.fromUser(1L, 2L, content.replace('/', '\n'), Instant.now());

        assertThat(excerptOfReplyTo(original)).isEqualTo(expected.replace('/', '\n'));
    }


    private static String excerptOfReplyTo(ChatMessage original) {
        ReflectionTestUtils.setField(original, "id", 10L);
        ChatMessage reply = ChatMessage.fromUser(1L, 2L, "언제까지야?", Instant.now()).replyTo(new ReplyRef(10L, null, null));
        return ReplyViews.of(reply, Map.of(10L, original), Map.of(), Map.of()).excerpt();
    }


    @Test
    @DisplayName("결과 블록은 제목 한 줄로 바꾸고 선택 카드 블록은 뺀다")
    void replacesResultWithTitleAndDropsAsk() {
        String answer = String.join("\n",
            "이번 달 47,800원 썼어요.",
            "<result title=\"11월 &quot;올리브영&quot; 결제\" total=\"47,800원\">",
            "<item value=\"47,800원\">올리브영 강남점</item>",
            "</result>",
            "<ask>",
            "<question header=\"다음\">무엇을 볼까?</question>",
            "<option>지난달</option>",
            "</ask>");

        assertThat(ReplyViews.excerpt(answer)).isEqualTo("이번 달 47,800원 썼어요.\n11월 \"올리브영\" 결제");
    }


    @Test
    @DisplayName("선택 카드 블록뿐인 답은 첫 질문의 이름표를, 이름표가 없으면 묻는 문장을 쓴다")
    void usesFirstQuestionWhenOnlyAsk() {
        assertThat(ReplyViews.excerpt("<ask>\n<question header=\"점심\">무엇을 먹을까?</question>\n<option>국밥</option>\n</ask>"))
            .isEqualTo("점심");
        assertThat(ReplyViews.excerpt("<ask>\n<question>무엇을 먹을까?</question>\n</ask>")).isEqualTo("무엇을 먹을까?");
    }


    @Test
    @DisplayName("블록이 없는 글은 빈 줄을 뺀 앞 두 줄이고 줄마다 200자에서 자른다")
    void keepsPlainExcerpt() {
        assertThat(ReplyViews.excerpt("\n첫 줄\n\n둘째 줄\n셋째 줄")).isEqualTo("첫 줄\n둘째 줄");
        assertThat(ReplyViews.excerpt("가".repeat(201))).isEqualTo("가".repeat(200) + "…");
    }


    @Test
    @DisplayName("결과 블록이 어긋나도 제목 속성을 자르지 않고 쓰며, 빈 제목은 줄을 남기지 않는다")
    void usesRawTitleEvenWhenBlockIsBroken() {
        String broken = "결론.\n<result title=\"" + "가".repeat(61) + "\">\n<p>낯선 줄</p>\n</result>";
        assertThat(ReplyViews.excerpt(broken)).isEqualTo("결론.\n" + "가".repeat(61));
        assertThat(ReplyViews.excerpt("결론.\n<result title=\" \">\n<item>항목</item>\n</result>\n뒤 글")).isEqualTo("결론.\n뒤 글");
    }


    @Test
    @DisplayName("같은 이름의 속성이 두 번이면 웹과 같이 마지막 값을 제목으로 쓴다")
    void usesLastDuplicateAttribute() {
        assertThat(ReplyViews.excerpt("<result title=\"앞\" title=\"뒤\">\n<item>항목</item>\n</result>")).isEqualTo("뒤");
    }


    @Test
    @DisplayName("선택지를 question 안에 넣은 블록과 남는 닫는 줄이 있는 블록도 질문 한 줄로 줄인다")
    void readsNestedAndStrayCloseAsk() {
        assertThat(ReplyViews.excerpt("<ask>\n<question header=\"점심\">무엇을 먹을까?\n<option>국밥</option>\n</question>\n</ask>"))
            .isEqualTo("점심");
        assertThat(ReplyViews.excerpt("<ask>\n<question>무엇을 먹을까?\n<option>국밥</option>\n</question>\n</ask>"))
            .isEqualTo("무엇을 먹을까?");
        assertThat(ReplyViews.excerpt("<ask>\n<question header=\"점심\">무엇을 먹을까?</question>\n<option>국밥</option>\n</question>\n</ask>"))
            .isEqualTo("점심");
    }
}
