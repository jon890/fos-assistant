package com.bifos.assistant.chat;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.tuple;

import com.bifos.assistant.chat.conversation.domain.type.MessageRole;
import com.bifos.assistant.chat.reply.domain.AnswerBlocks;
import com.bifos.assistant.chat.reply.domain.AnswerBlocks.Block;
import com.bifos.assistant.chat.reply.domain.AnswerBlocks.Kind;
import com.bifos.assistant.chat.reply.domain.AnswerBlocks.ResultBlock;
import com.bifos.assistant.chat.reply.domain.AskAnswers;
import com.bifos.assistant.chat.reply.domain.AskAnswers.AskState;
import com.bifos.assistant.chat.reply.domain.AskAnswers.Bubble;
import com.bifos.assistant.chat.reply.domain.AskAnswers.Line;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;
import java.util.stream.IntStream;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

class AnswerBlocksTest {
    private static final JsonMapper JSON = JsonMapper.builder().build();
    private static final String SEPARATOR = "\n\n";


    @Test
    @DisplayName("선택 카드의 답함은 웹과 함께 읽는 사례 표를 모두 맞힌다")
    void matchesSharedAskCases() throws Exception {
        JsonNode cases = JSON.readTree(Files.readString(Path.of("../test/fixtures/ask-answered.json"))).get("cases");
        assertThat(cases).isNotEmpty();
        for (JsonNode row : cases) {
            List<Line> lines = new ArrayList<>();
            Set<Long> answers = new HashSet<>();
            for (JsonNode message : row.get("messages")) {
                lines.add(line(message));
                answers.add(message.get("id").asLong());
            }
            Map<String, List<Boolean>> actual = new LinkedHashMap<>();
            for (AskState state : AskAnswers.states(lines, answers)) {
                actual.put(String.valueOf(state.messageId()), state.answered());
            }
            Map<String, List<Boolean>> expected = new LinkedHashMap<>();
            row.get("answered").properties().forEach(entry -> expected.put(entry.getKey(),
                entry.getValue().valueStream().map(JsonNode::asBoolean).toList()));
            assertThat(actual).as(row.get("name").asString()).isEqualTo(expected);
        }
    }


    @Test
    @DisplayName("결과 블록 해석은 웹과 함께 읽는 사례 표를 모두 맞힌다")
    void matchesSharedResultCases() throws Exception {
        JsonNode cases = JSON.readTree(Files.readString(Path.of("../test/fixtures/result-block.json"))).get("cases");
        assertThat(cases).isNotEmpty();
        for (JsonNode row : cases) {
            Map<String, Object> actual = AnswerBlocks.parseResult(row.get("raw").asString())
                .map(AnswerBlocksTest::shape)
                .orElse(null);
            Object expected = JSON.convertValue(row.get("expected"), Object.class);
            assertThat(actual).as(row.get("name").asString()).isEqualTo(expected);
        }
    }


    @Test
    @DisplayName("바로 다음 내 글의 번호를 알려 주고 그 글이 steer 면 비워 둔다")
    void reportsNextQuestion() {
        String store = "<ask>\n<question header=\"가게\">어디서?</question>\n<option>마트</option>\n</ask>";
        List<Line> lines = List.of(
            new Line(1L, MessageRole.ASSISTANT, () -> store, false, null, List.of()),
            new Line(2L, MessageRole.SYSTEM, () -> "알림", false, null, List.of()),
            new Line(3L, MessageRole.USER, () -> "다른 말", false, null, List.of()),
            new Line(4L, MessageRole.ASSISTANT, () -> store, false, null, List.of()),
            new Line(5L, MessageRole.USER, () -> "가게: 마트", true, null, List.of()));

        List<AskState> states = AskAnswers.states(lines, Set.of(1L, 4L));

        assertThat(states).extracting(AskState::messageId, AskState::nextQuestionId, AskState::allAnswered)
            .containsExactly(
                tuple(1L, 3L, false),
                tuple(4L, null, false));
    }


    @Test
    @DisplayName("카드에 답한 내 글의 번호만 알려 준다. 답 꼴인 다음 글과 카드를 가리킨 답장은 들고, 관계없는 다음 글은 들지 않는다")
    void reportsReplies() {
        String store = "<ask>\n<question header=\"가게\">어디서?</question>\n<option>마트</option>\n</ask>";
        List<Line> lines = List.of(
            new Line(1L, MessageRole.ASSISTANT, () -> store, false, null, List.of()),
            new Line(2L, MessageRole.USER, () -> "가게: 마트", false, null, List.of()),
            new Line(3L, MessageRole.ASSISTANT, () -> store, false, null, List.of()),
            new Line(4L, MessageRole.USER, () -> "다른 말", false, null, List.of()),
            new Line(5L, MessageRole.USER, () -> "아무 데나", false, 3L, List.of()));

        List<AskState> states = AskAnswers.states(lines, Set.of(1L, 3L));

        assertThat(states).extracting(AskState::messageId, AskState::allAnswered, AskState::replyMessageIds)
            .containsExactly(
                tuple(1L, true, List.of(2L)),
                tuple(3L, false, List.of(5L)));
    }


    @Test
    @DisplayName("결과 블록은 코드 블록 밖에서 닫힌 것만 줄 번호와 함께 읽는다")
    void readsResultBlocksOutsideCode() {
        String answer = String.join("\n",
            "오늘 할 일이에요.",
            "<result title=\"오늘 &amp; 내일\">",
            "<item emoji=\"⏸\" note=\"로그인에서 멈췄어요\" resume=\"r1\">장보기</item>",
            "</result>",
            "```",
            "<result title=\"예시\">",
            "<item>예시</item>",
            "</result>",
            "```",
            "    <result title=\"들여쓴 예시\">",
            "    <item>예시</item>",
            "    </result>");

        List<Block> blocks = AnswerBlocks.blocks(answer);

        assertThat(blocks).hasSize(1);
        Block block = blocks.getFirst();
        assertThat(block.kind()).isEqualTo(Kind.RESULT);
        assertThat(block.openLine()).isEqualTo(1);
        assertThat(block.closeLine()).isEqualTo(3);
        assertThat(block.result().title()).isEqualTo("오늘 & 내일");
        assertThat(block.result().lines()).isTrue();
        assertThat(block.result().items().getFirst().note()).isEqualTo("로그인에서 멈췄어요");
        assertThat(block.result().items().getFirst().emoji()).isEqualTo("⏸");
        assertThat(block.result().items().getFirst().attributes()).containsEntry("resume", "r1");
    }


    @Test
    @DisplayName("항목이 없거나 50개를 넘거나 숫자 칸이 40자를 넘으면 결과 블록이 아니다")
    void rejectsInvalidResultBlocks() {
        assertThat(AnswerBlocks.parseResult("<result title=\"빈\">\n</result>")).isEmpty();
        assertThat(AnswerBlocks.parseResult(result(51, ""))).isEmpty();
        assertThat(AnswerBlocks.parseResult(result(50, ""))).isPresent();
        assertThat(AnswerBlocks.parseResult(result(1, " value=\"" + "1".repeat(41) + "\""))).isEmpty();
        assertThat(AnswerBlocks.parseResult(result(1, " value=\"" + "1".repeat(40) + "\""))).isPresent();
        assertThat(AnswerBlocks.parseResult("<result>\n<item>제목 없음</item>\n</result>")).isEmpty();
        assertThat(AnswerBlocks.parseResult("<result title=\"한 줄\"></result>")).isEmpty();
    }


    @Test
    @DisplayName("항목 이름의 긴 마크다운 링크는 보이는 글만 자르고 주소는 그대로 둔다")
    void keepsLongMarkdownLinkOutsideTheLabelLimit() {
        String url = "https://example.com/" + "a".repeat(150);
        ResultBlock block = AnswerBlocks.parseResult(String.join("\n",
            "<result title=\"아침 브리핑\">",
            "<item emoji=\"🪙\" note=\"이번 주 소식\">[주간 분배금 공시](" + url + ")</item>",
            "</result>")).orElseThrow();

        assertThat(block.items().getFirst().label()).isEqualTo("주간 분배금 공시");
        assertThat(block.items().getFirst().href()).isEqualTo(url);
        assertThat(block.items().getFirst().note()).isEqualTo("이번 주 소식");
    }


    @Test
    @DisplayName("이름 안의 마크다운 글이 120자를 넘으면 글만 자르고 주소는 남긴다")
    void cutsVisibleTextInsideAMarkdownLink() {
        String url = "https://example.com/article";
        ResultBlock block = AnswerBlocks.parseResult(String.join("\n",
            "<result title=\"아침 브리핑\">",
            "<item>[" + "가".repeat(121) + "](" + url + ")</item>",
            "</result>")).orElseThrow();

        assertThat(block.items().getFirst().label()).isEqualTo("가".repeat(120) + "…");
        assertThat(block.items().getFirst().href()).isEqualTo(url);
    }


    @Test
    @DisplayName("주소 안의 U+0085 도 웹과 같이 링크 주소로 남긴다")
    void keepsNextLineCharacterInsideTheHref() {
        String url = "https://example.com/\u0085a";
        ResultBlock block = AnswerBlocks.parseResult(String.join("\n",
            "<result title=\"아침 브리핑\">",
            "<item>[글](" + url + ")</item>",
            "</result>")).orElseThrow();

        assertThat(block.items().getFirst().label()).isEqualTo("글");
        assertThat(block.items().getFirst().href()).isEqualTo(url);
    }


    @Test
    @DisplayName("href 속성이 있으면 그 주소를 쓰고 이름에 같이 있는 마크다운은 글만 남긴다")
    void prefersHrefAttributeOverMarkdownInTheLabel() {
        ResultBlock block = AnswerBlocks.parseResult(String.join("\n",
            "<result title=\"아침 브리핑\">",
            "<item href=\"https://example.com/from-attr\">[보이는 이름](https://example.com/from-markdown)</item>",
            "<item href=\"https://example.com/a?x=1&amp;y=2\">속성 주소</item>",
            "</result>")).orElseThrow();

        assertThat(block.items().get(0).label()).isEqualTo("보이는 이름");
        assertThat(block.items().get(0).href()).isEqualTo("https://example.com/from-attr");
        assertThat(block.items().get(1).href()).isEqualTo("https://example.com/a?x=1&y=2");
    }


    @Test
    @DisplayName("http 와 https 가 아니거나 2000자를 넘는 주소는 링크 없이 글만 남긴다")
    void dropsHrefThatIsNotHttpOrExceedsTheLimit() {
        String tooLong = "https://example.com/" + "a".repeat(2000);
        String exact = "https://example.com/" + "b".repeat(2000 - "https://example.com/".length());
        ResultBlock block = AnswerBlocks.parseResult(String.join("\n",
            "<result title=\"아침 브리핑\">",
            "<item href=\"javascript:alert(1)\">스크립트</item>",
            "<item href=\"ftp://example.com/a\">파일 주소</item>",
            "<item href=\"" + tooLong + "\">너무 긴 주소</item>",
            "<item href=\"" + exact + "\">딱 2000자</item>",
            "<item href=\"javascript:alert(1)\">[보이는 이름](https://example.com/from-markdown)</item>",
            "<item note=\"[설명](https://example.com/note)\">설명은 링크가 아니다</item>",
            "</result>")).orElseThrow();

        assertThat(block.items().get(0).href()).isNull();
        assertThat(block.items().get(0).label()).isEqualTo("스크립트");
        assertThat(block.items().get(1).href()).isNull();
        assertThat(block.items().get(2).href()).isNull();
        assertThat(block.items().get(2).label()).isEqualTo("너무 긴 주소");
        assertThat(block.items().get(3).href()).isEqualTo(exact);
        assertThat(exact.codePointCount(0, exact.length())).isEqualTo(2000);
        assertThat(block.items().get(4).label()).isEqualTo("보이는 이름");
        assertThat(block.items().get(4).href()).isNull();
        assertThat(block.items().get(5).note()).isEqualTo("[설명](https://example.com/note)");
        assertThat(block.items().get(5).href()).isNull();
    }


    @Test
    @DisplayName("값 칸이 있는 항목이 있으면 줄 목록 모양이 아니고 긴 이름은 120자에서 자른다")
    void cutsLongLabelsAndKnowsLayout() {
        String longLabel = "가".repeat(121);
        ResultBlock block = AnswerBlocks.parseResult(String.join("\n",
            "<result title=\"영수증\" total=\"3,000원\">",
            "<item value=\"1,000원\">" + longLabel + "</item>",
            "</result>")).orElseThrow();

        assertThat(block.lines()).isFalse();
        assertThat(block.items().getFirst().label()).isEqualTo("가".repeat(120) + "…");
    }


    @Test
    @DisplayName("속성이 수십만 개 붙은 줄도 스택을 넘기지 않고 끝난다")
    void survivesHugeAttributeLines() {
        String attributes = " a=\"\"".repeat(200_000);
        String answer = "<result" + attributes + ">\n<item" + attributes + ">하나</item>\n</result>\n<ask>\n<question"
            + attributes + ">질문</question>\n<option" + attributes + ">하나</option>\n</ask>";

        List<Block> blocks = AnswerBlocks.blocks(answer);

        assertThat(blocks).extracting(Block::kind).containsExactly(Kind.ASK);
        assertThat(AnswerBlocks.parseResult("<result title=\"a\"" + attributes + ">\n<item>하나</item>\n</result>"))
            .isPresent();
    }


    @Test
    @DisplayName("이스케이프한 값을 풀면 원래 글이다")
    void escapeRoundTrips() {
        String raw = "A & B \"따옴표\" <태그> &amp;";

        assertThat(AnswerBlocks.unescape(AnswerBlocks.escape(raw))).isEqualTo(raw);
        assertThat(AnswerBlocks.escape("&lt;")).isEqualTo("&amp;lt;");
    }


    /** 사례 표와 같은 꼴로 바꾼다. 이모지와 그 밖 속성은 화면이 다르게 다뤄 비교하지 않는다. 주소는 비교한다. */
    private static Map<String, Object> shape(ResultBlock block) {
        Map<String, Object> shape = new LinkedHashMap<>();
        shape.put("title", block.title());
        shape.put("total", block.total());
        shape.put("delta", block.delta());
        shape.put("since", block.since());
        List<Map<String, Object>> items = new ArrayList<>();
        for (var item : block.items()) {
            Map<String, Object> row = new LinkedHashMap<>();
            row.put("label", item.label());
            row.put("note", item.note());
            row.put("value", item.value());
            row.put("href", item.href());
            items.add(row);
        }
        shape.put("items", items);
        return shape;
    }


    private static String result(int count, String itemAttributes) {
        String items = IntStream.rangeClosed(1, count)
            .mapToObj(index -> "<item" + itemAttributes + ">항목 " + index + "</item>")
            .collect(Collectors.joining("\n"));
        return "<result title=\"목록\">\n" + items + "\n</result>";
    }


    private static Line line(JsonNode message) {
        String content = message.get("content").asString();
        Long reply = message.has("replyMessageId") ? message.get("replyMessageId").asLong() : null;
        boolean steer = message.has("steer") && message.get("steer").asBoolean();
        return new Line(message.get("id").asLong(), MessageRole.valueOf(message.get("role").asString()), () -> content,
            steer, reply, bubbles(content, message.get("parts")));
    }


    /** 화면 {@code sentBubbles} 처럼 경계 길이로 본문을 나눈다. 사례 표의 경계는 본문과 맞는다. */
    private static List<Bubble> bubbles(String content, JsonNode parts) {
        List<Bubble> bubbles = new ArrayList<>();
        if (parts == null) {
            return bubbles;
        }
        int offset = 0;
        for (JsonNode part : parts) {
            if (offset > 0) {
                offset += SEPARATOR.length();
            }
            int length = part.get("length").asInt();
            Long reply = part.has("replyMessageId") ? part.get("replyMessageId").asLong() : null;
            bubbles.add(new Bubble(content.substring(offset, offset + length), reply));
            offset += length;
        }
        return bubbles;
    }
}
