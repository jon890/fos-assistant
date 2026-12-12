package com.bifos.assistant.proactive.check.domain;

import static org.assertj.core.api.Assertions.assertThat;
import com.bifos.assistant.proactive.check.domain.BriefingWebLines.Applied;
import com.bifos.assistant.proactive.check.domain.BriefingWebLines.End;
import com.bifos.assistant.proactive.check.domain.BriefingWebLines.Login;
import com.bifos.assistant.proactive.check.domain.BriefingWebLines.Service;
import com.bifos.assistant.chat.reply.domain.AnswerBlocks;
import com.bifos.assistant.chat.reply.domain.AnswerBlocks.Block;
import com.bifos.assistant.chat.reply.domain.AnswerBlocks.Kind;
import java.util.stream.Collectors;
import java.util.stream.IntStream;
import java.util.List;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * 브리핑 답에 웹 서비스의 로그인 줄과 읽지 못한 줄을 두는 규칙을 본다(docs/features/proactive/briefing-personalization/design.md 의 「답 고치기(PR3)」). 이름과
 * 주소는 지어낸 값이다.
 */
class BriefingWebLinesTest {

    private static final Service CALENDAR_LOGIN = new Service("w1", "달력", End.LOGIN, null);
    private static final Service NEWS_FAILED = new Service("w2", "뉴스", End.FAILED, null);
    private static final Service SHOP_READ = new Service("w3", "가게", End.READ, null);
    private static final String LOGIN_LINE = "<item emoji=\"🔑\" note=\"로그인이 풀려 읽지 못했어요\" resume=\"%s\">달력</item>";
    private static final String FAILED_LINE = "<item emoji=\"⚠️\" note=\"읽지 못했어요\">뉴스</item>";


    @Test
    @DisplayName("읽은 서비스만 있으면 모델이 쓴 줄을 그대로 두고 web 속성만 지운다")
    void readServiceKeepsModelLine() {
        String answer = """
            좋은 아침이에요.
            <result title="오늘">
            <item emoji="🛒" web="w3">가게 배송 출발</item>
            </result>""";

        Applied applied = BriefingWebLines.apply(answer, List.of(SHOP_READ), List.of(), "");

        assertThat(applied.added()).isFalse();
        assertThat(applied.logins()).isEmpty();
        assertThat(applied.answer()).contains("<item emoji=\"🛒\">가게 배송 출발</item>").doesNotContain("web=");
    }


    @Test
    @DisplayName("멈춘 일 줄만으로 블록이 상한까지 차 있으면 로그인 줄을 그 블록에 더하지 않고 바로 뒤의 새 블록에 둬, 두 블록 모두 항목 상한 안이다")
    void fullStopBlockSendsWebLinesToNewBlock() {
        List<String> stopIds = IntStream.rangeClosed(1, AnswerBlocks.MAX_ITEMS).mapToObj(number -> "r" + number).toList();
        String answer = "좋은 아침이에요.\n<result title=\"오늘\">\n"
            + stopIds.stream().map(id -> "<item emoji=\"⏸\" resume=\"" + id + "\">멈춘 일 " + id + "</item>").collect(Collectors.joining("\n"))
            + "\n</result>\n끝 인사";

        Applied applied = BriefingWebLines.apply(answer, List.of(CALENDAR_LOGIN), stopIds, "");

        assertThat(applied.logins()).containsExactly(new Login("r51", "w1"));
        List<Block> blocks = AnswerBlocks.blocks(applied.answer()).stream().filter(block -> block.kind() == Kind.RESULT).toList();
        assertThat(blocks).hasSize(2);
        List<String> lines = applied.answer().lines().toList();
        assertThat(blocks).allSatisfy(block -> assertThat(AnswerBlocks.parseResult(
            String.join("\n", lines.subList(block.openLine(), block.closeLine() + 1)))).as("블록이 상한 안이라 읽힌다").isPresent());
        assertThat(lines.subList(blocks.get(0).openLine(), blocks.get(0).closeLine())).as("멈춘 일 줄은 그대로다").hasSize(AnswerBlocks.MAX_ITEMS + 1);
        assertThat(lines.subList(blocks.get(1).openLine(), blocks.get(1).closeLine() + 1)).contains(LOGIN_LINE.formatted("r51"));
        assertThat(lines.getLast()).isEqualTo("끝 인사");
    }


    @Test
    @DisplayName("로그인이 필요한 서비스는 모델 줄을 빼고 정해 둔 로그인 줄을 멈춘 일 줄 바로 뒤에 두며 번호는 멈춘 일 다음부터다")
    void loginLineFollowsStopLines() {
        String answer = """
            좋은 아침이에요.
            <result title="오늘">
            <item emoji="⏸" resume="r1">어제 예약하던 일</item>
            <item emoji="📅" web="w1">달력을 읽지 못했어요</item>
            <item emoji="☀️">맑음</item>
            </result>""";

        Applied applied = BriefingWebLines.apply(answer, List.of(CALENDAR_LOGIN), List.of("r1"), "");

        assertThat(applied.logins()).containsExactly(new Login("r2", "w1"));
        assertThat(applied.answer().lines().toList()).containsExactly(
            "좋은 아침이에요.",
            "<result title=\"오늘\">",
            "<item emoji=\"⏸\" resume=\"r1\">어제 예약하던 일</item>",
            LOGIN_LINE.formatted("r2"),
            "<item emoji=\"☀️\">맑음</item>",
            "</result>");
    }


    @Test
    @DisplayName("멈춘 일이 없으면 로그인 줄이 블록 맨 앞이고, 사용자 지침으로 웹을 맨 끝에 쓴 답이어도 같다")
    void loginLineLeadsBlockWithoutStops() {
        String answer = """
            <result title="오늘">
            <item emoji="☀️">맑음</item>
            <item emoji="📅" web="w1">달력 로그인 필요</item>
            </result>""";

        Applied applied = BriefingWebLines.apply(answer, List.of(CALENDAR_LOGIN), List.of(), "");

        assertThat(applied.answer().lines().toList()).containsExactly(
            "<result title=\"오늘\">", LOGIN_LINE.formatted("r1"), "<item emoji=\"☀️\">맑음</item>", "</result>");
    }


    @Test
    @DisplayName("읽지 못한 서비스에 모델 줄이 없으면 정해 둔 줄을 같은 블록 맨 뒤에 두고, 모델 줄이 있으면 더하지 않는다")
    void failedLineGoesLastUnlessModelWroteOne() {
        String answer = """
            <result title="오늘">
            <item emoji="☀️">맑음</item>
            </result>""";

        Applied added = BriefingWebLines.apply(answer, List.of(NEWS_FAILED), List.of(), "");
        Applied written = BriefingWebLines.apply(answer.replace("<item emoji=\"☀️\">맑음</item>",
            "<item emoji=\"☀️\">맑음</item>\n<item emoji=\"📰\" web=\"w2\">뉴스는 열리지 않았어요</item>"), List.of(NEWS_FAILED), List.of(), "");

        assertThat(added.added()).isTrue();
        assertThat(added.answer().lines().toList()).containsExactly(
            "<result title=\"오늘\">", "<item emoji=\"☀️\">맑음</item>", FAILED_LINE, "</result>");
        assertThat(written.added()).isFalse();
        assertThat(written.answer()).contains("<item emoji=\"📰\">뉴스는 열리지 않았어요</item>").doesNotContain("⚠️");
    }


    @Test
    @DisplayName("브라우저 스위치가 꺼져 읽지 못한 서비스는 그 까닭 글로 줄을 둔다")
    void switchedOffServiceCarriesItsReason() {
        Service off = new Service("w2", "뉴스", End.FAILED, "에이전트의 브라우저 사용이 꺼져 있어 읽지 못했어요");

        Applied applied = BriefingWebLines.apply("<result title=\"오늘\">\n<item>맑음</item>\n</result>", List.of(off), List.of(), "");

        assertThat(applied.answer()).contains("<item emoji=\"⚠️\" note=\"에이전트의 브라우저 사용이 꺼져 있어 읽지 못했어요\">뉴스</item>");
    }


    @Test
    @DisplayName("줄 목록 블록이 없는 답이면 인사 뒤에 「웹 서비스」 블록을 새로 만든다")
    void newBlockWhenAnswerHasNone() {
        Applied applied = BriefingWebLines.apply("좋은 아침이에요.\n오늘은 조용해요.", List.of(CALENDAR_LOGIN, NEWS_FAILED), List.of(), "");

        assertThat(applied.answer().lines().toList()).containsExactly(
            "좋은 아침이에요.", "", "<result title=\"웹 서비스\">", LOGIN_LINE.formatted("r1"), FAILED_LINE, "</result>", "오늘은 조용해요.");
    }


    @Test
    @DisplayName("답이 비었거나 [SILENT] 여도 로그인 줄이나 읽지 못한 줄이 있으면 정해 둔 첫 줄과 블록으로 답을 만든다")
    void silentAnswerStillCarriesLines() {
        Applied applied = BriefingWebLines.apply("[SILENT]", List.of(NEWS_FAILED), List.of(), "날씨: 맑음");

        assertThat(applied.added()).isTrue();
        assertThat(applied.answer()).isEqualTo("오늘 확인할 것이 있어요.\n\n<result title=\"웹 서비스\">\n" + FAILED_LINE + "\n</result>\n\n날씨: 맑음");
    }


    @Test
    @DisplayName("모두 읽은 날의 빈 답은 그대로 비어 있다")
    void silentAnswerStaysSilentWhenAllRead() {
        Applied applied = BriefingWebLines.apply("[SILENT]", List.of(SHOP_READ), List.of(), "");

        assertThat(applied.added()).isFalse();
        assertThat(applied.answer()).isEqualTo("[SILENT]");
    }


    @Test
    @DisplayName("모델이 지어낸 이어 하기 번호와 모르는 web 번호는 속성만 지워 로그인 줄의 번호와 겹치지 않게 한다")
    void forgedAttributesAreRemoved() {
        String answer = """
            <result title="오늘">
            <item emoji="📰" web="w9" resume="r1">지어낸 줄</item>
            </result>""";

        Applied applied = BriefingWebLines.apply(answer, List.of(CALENDAR_LOGIN), List.of(), "");

        assertThat(applied.answer().lines().toList()).containsExactly(
            "<result title=\"오늘\">", LOGIN_LINE.formatted("r1"), "<item emoji=\"📰\">지어낸 줄</item>", "</result>");
    }


    @Test
    @DisplayName("로그인이 필요한 서비스의 모델 줄만 있던 블록은 지우고 새 블록에 로그인 줄을 둔다")
    void emptiedBlockIsReplaced() {
        String answer = """
            좋은 아침이에요.
            <result title="달력">
            <item web="w1">로그인이 필요해요</item>
            </result>""";

        Applied applied = BriefingWebLines.apply(answer, List.of(CALENDAR_LOGIN), List.of(), "");

        assertThat(applied.answer().lines().toList()).containsExactly(
            "좋은 아침이에요.", "", "<result title=\"웹 서비스\">", LOGIN_LINE.formatted("r1"), "</result>");
    }
}
