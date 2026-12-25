package com.bifos.assistant.proactive.check.briefing.application;

import static org.assertj.core.api.Assertions.assertThat;
import com.bifos.assistant.proactive.check.briefing.application.BriefingAnswerLines.Applied;
import com.bifos.assistant.proactive.check.application.dto.BriefingContext.Stop;
import com.bifos.assistant.proactive.check.domain.BriefingWebLines.End;
import com.bifos.assistant.proactive.check.domain.BriefingWebLines.Login;
import com.bifos.assistant.proactive.check.domain.BriefingWebLines.Service;
import com.bifos.assistant.chat.reply.domain.AnswerBlocks;
import com.bifos.assistant.chat.reply.domain.AnswerBlocks.Block;
import com.bifos.assistant.chat.reply.domain.AnswerBlocks.Kind;
import java.util.stream.Collectors;
import java.util.stream.IntStream;
import java.util.List;
import java.time.Instant;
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

        Applied applied = apply(answer, List.of(SHOP_READ), List.of(), "");

        assertThat(applied.logins()).isEmpty();
        assertThat(applied.answer()).contains("<item emoji=\"🛒\">가게 배송 출발</item>").doesNotContain("web=");
    }


    @Test
    @DisplayName("읽은 서비스의 소식에 login 을 잘못 붙이면 소식은 남기고 속성만 지우며, 소식이 아닌 줄의 확인되지 않은 login 은 줄까지 지운다")
    void readServiceKeepsNewsDespiteWrongLogin() {
        String answer = """
            <result title="오늘">
            <item emoji="🛒" web="w3" login="w3" note="배송 출발">가게</item>
            <item login="w3" note="로그인이 필요해요">가게</item>
            <item emoji="☀️">맑음</item>
            </result>""";

        Applied applied = apply(answer, List.of(SHOP_READ), List.of(), "");

        assertThat(applied.logins()).isEmpty();
        assertThat(applied.answer().lines().toList()).containsExactly(
            "<result title=\"오늘\">", "<item emoji=\"🛒\" note=\"배송 출발\">가게</item>", "<item emoji=\"☀️\">맑음</item>", "</result>");
    }


    @Test
    @DisplayName("멈춘 일 줄만으로 블록이 상한까지 차 있으면 로그인 줄을 그 블록에 더하지 않고 바로 뒤의 새 블록에 둬, 두 블록 모두 항목 상한 안이다")
    void fullStopBlockSendsWebLinesToNewBlock() {
        List<String> stopIds = IntStream.rangeClosed(1, AnswerBlocks.MAX_ITEMS).mapToObj(number -> "r" + number).toList();
        String answer = "좋은 아침이에요.\n<result title=\"오늘\">\n"
            + stopIds.stream().map(id -> "<item emoji=\"⏸\" resume=\"" + id + "\">멈춘 일 " + id + "</item>").collect(Collectors.joining("\n"))
            + "\n</result>\n끝 인사";

        Applied applied = apply(answer, List.of(CALENDAR_LOGIN), stopIds, "");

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
    @DisplayName("로그인 안내의 위치와 설명이 남고 이어 하기 번호는 멈춘 일 다음부터다")
    void loginLineKeepsPlaceAndIsNumberedAfterStops() {
        String answer = """
            좋은 아침이에요.
            <result title="오늘">
            <item emoji="⏸" resume="r1">어제 예약하던 일</item>
            <item login="w1" note="달력을 읽으려면 로그인해 주세요">달력을 읽지 못했어요</item>
            <item emoji="☀️">맑음</item>
            </result>""";

        Applied applied = apply(answer, List.of(CALENDAR_LOGIN), List.of("r1"), "");

        assertThat(applied.logins()).containsExactly(new Login("r2", "w1"));
        assertThat(applied.answer().lines().toList()).containsExactly(
            "좋은 아침이에요.",
            "<result title=\"오늘\">",
            "<item emoji=\"⏸\" resume=\"r1\">어제 예약하던 일</item>",
            LOGIN_LINE.formatted("r2").replace("로그인이 풀려 읽지 못했어요", "달력을 읽으려면 로그인해 주세요"),
            "<item emoji=\"☀️\">맑음</item>",
            "</result>");
    }


    @Test
    @DisplayName("web 속성만 달린 로그인 서비스 소식은 읽은 것으로 표시하지 않고 끝에 로그인 안내를 채운다")
    void fillsLoginLineAtEndWhenModelWroteOnlyWebAttribute() {
        String answer = """
            <result title="오늘">
            <item emoji="☀️">맑음</item>
            <item emoji="📅" web="w1">달력 로그인 필요</item>
            </result>""";

        Applied applied = apply(answer, List.of(CALENDAR_LOGIN), List.of(), "");

        assertThat(applied.answer().lines().toList()).containsExactly(
            "<result title=\"오늘\">", "<item emoji=\"☀️\">맑음</item>", LOGIN_LINE.formatted("r1"), "</result>");
    }


    @Test
    @DisplayName("읽지 못한 서비스에 모델 줄이 없으면 정해 둔 줄을 같은 블록 맨 뒤에 두고, 모델 줄이 있으면 더하지 않는다")
    void failedLineGoesLastUnlessModelWroteOne() {
        String answer = """
            <result title="오늘">
            <item emoji="☀️">맑음</item>
            </result>""";

        Applied added = apply(answer, List.of(NEWS_FAILED), List.of(), "");
        Applied written = apply(answer.replace("<item emoji=\"☀️\">맑음</item>",
            "<item emoji=\"☀️\">맑음</item>\n<item emoji=\"📰\" web=\"w2\">뉴스는 열리지 않았어요</item>"), List.of(NEWS_FAILED), List.of(), "");

        assertThat(added.answer().lines().toList()).containsExactly(
            "<result title=\"오늘\">", "<item emoji=\"☀️\">맑음</item>", FAILED_LINE, "</result>");
        assertThat(written.answer()).contains("<item emoji=\"📰\">뉴스는 열리지 않았어요</item>").doesNotContain("⚠️");
    }


    @Test
    @DisplayName("브라우저 스위치가 꺼져 읽지 못한 서비스는 그 까닭 글로 줄을 둔다")
    void switchedOffServiceCarriesItsReason() {
        Service off = new Service("w2", "뉴스", End.FAILED, "에이전트의 브라우저 사용이 꺼져 있어 읽지 못했어요");

        Applied applied = apply("<result title=\"오늘\">\n<item>맑음</item>\n</result>", List.of(off), List.of(), "");

        assertThat(applied.answer()).contains("<item emoji=\"⚠️\" note=\"에이전트의 브라우저 사용이 꺼져 있어 읽지 못했어요\">뉴스</item>");
    }


    @Test
    @DisplayName("줄 목록 블록이 없는 답이면 글의 끝에 「웹 서비스」 블록을 만들고 로그인 안내를 읽지 못한 줄보다 먼저 채운다")
    void newBlockWhenAnswerHasNone() {
        Applied applied = apply("좋은 아침이에요.\n오늘은 조용해요.", List.of(CALENDAR_LOGIN, NEWS_FAILED), List.of(), "");

        assertThat(applied.answer().lines().toList()).containsExactly(
            "좋은 아침이에요.", "오늘은 조용해요.", "", "<result title=\"웹 서비스\">", LOGIN_LINE.formatted("r1"), FAILED_LINE, "</result>");
    }


    @Test
    @DisplayName("닫히지 않은 펜스 앞에 새 목록을 만들면 그 목록 안에 멈춘 일, 로그인 안내, 읽지 못한 줄이 차례로 보인다")
    void missingWebLinesJoinNewStopList() {
        Applied applied = apply("안녕하세요.\n```\n예시", List.of(CALENDAR_LOGIN, NEWS_FAILED), List.of("r1"), "");

        List<Block> blocks = AnswerBlocks.blocks(applied.answer());
        assertThat(blocks).hasSize(1);
        assertThat(blocks.getFirst().result().items()).extracting(AnswerBlocks.ResultItem::label)
            .containsExactly("멈춘 일 r1", "달력", "뉴스");
        assertThat(applied.answer()).endsWith("```\n예시");
    }


    @Test
    @DisplayName("영수증에서는 로그인 안내를 빼고 다른 목록에 제대로 나온 안내는 첫 위치와 설명을 유지한다")
    void keepsFirstVisibleLoginOutsideReceipt() {
        String answer = """
            <result title="영수증">
            <item value="100">합계</item>
            <item login="w1">달력</item>
            </result>
            <result title="오늘">
            <item>일정</item>
            <item login="w1" note="다시 로그인해 주세요">달력</item>
            <item login="w1">중복</item>
            <item login="w3">읽은 사이트에 붙인 로그인</item>
            <item>배송</item>
            </result>""";

        Applied applied = apply(answer, List.of(CALENDAR_LOGIN, SHOP_READ), List.of(), "");
        List<Block> blocks = AnswerBlocks.blocks(applied.answer());

        assertThat(blocks.getFirst().result().items()).extracting(AnswerBlocks.ResultItem::label).containsExactly("합계");
        assertThat(blocks.getLast().result().items()).extracting(AnswerBlocks.ResultItem::label).containsExactly("일정", "달력", "배송");
        assertThat(blocks.getLast().result().items().get(1).note()).isEqualTo("다시 로그인해 주세요");
        assertThat(applied.logins()).containsExactly(new Login("r1", "w1"));
    }


    @Test
    @DisplayName("멈춘 일과 로그인 표시가 겹치면 멈춘 일로 쓰고 확인된 로그인 안내는 따로 보완한다")
    void stopTakesPriorityOverLoginAndWeb() {
        String answer = """
            <result title="오늘">
            <item>일정</item>
            <item resume="r1" login="w1" web="w2"></item>
            </result>""";

        Applied applied = apply(answer, List.of(CALENDAR_LOGIN, NEWS_FAILED), List.of("r1"), "");

        assertThat(AnswerBlocks.blocks(applied.answer())).singleElement().satisfies(block -> {
            assertThat(block.result().items()).extracting(AnswerBlocks.ResultItem::label).containsExactly("일정", "멈춘 일 r1", "달력", "뉴스");
            assertThat(block.result().items()).extracting(item -> item.attributes().get("resume")).containsExactly(null, "r1", "r2", null);
        });
    }


    @Test
    @DisplayName("멈춘 일과 이름이 빈 로그인 안내가 한 목록에 있어도 서비스 이름을 채우고 멈춘 일은 한 번만 남긴다")
    void unnamedLoginKeepsStopOnce() {
        String answer = """
            <result title="오늘">
            <item resume="r1" note="날짜를 기다려요">여행 날짜 정하기</item>
            <item login="w1"></item>
            </result>""";

        Applied applied = apply(answer, List.of(CALENDAR_LOGIN), List.of("r1"), "");

        assertThat(AnswerBlocks.blocks(applied.answer())).singleElement().satisfies(block -> {
            assertThat(block.result().items()).extracting(AnswerBlocks.ResultItem::label).containsExactly("여행 날짜 정하기", "달력");
            assertThat(block.result().items()).extracting(item -> item.attributes().get("resume")).containsExactly("r1", "r2");
        });
    }


    @Test
    @DisplayName("이름이 빈 다른 줄 때문에 목록을 읽지 못해도 멈춘 일과 로그인 안내는 새 목록에 한 번씩만 남긴다")
    void brokenBlockKeepsStopOnce() {
        String answer = """
            <result title="오늘">
            <item resume="r1" note="날짜를 기다려요">여행 날짜 정하기</item>
            <item login="w1"></item>
            <item note="이름 없는 줄"></item>
            </result>""";

        Applied applied = apply(answer, List.of(CALENDAR_LOGIN), List.of("r1"), "");

        assertThat(applied.answer()).containsOnlyOnce("resume=\"r1\"").containsOnlyOnce("resume=\"r2\"");
    }


    @Test
    @DisplayName("답이 비었거나 [SILENT] 여도 로그인 줄이나 읽지 못한 줄이 있으면 정해 둔 첫 줄과 블록으로 답을 만든다")
    void silentAnswerStillCarriesLines() {
        Applied applied = apply("[SILENT]", List.of(NEWS_FAILED), List.of(), "날씨: 맑음");

        assertThat(applied.answer()).isEqualTo("오늘 확인할 것이 있어요.\n\n<result title=\"웹 서비스\">\n" + FAILED_LINE + "\n</result>\n\n날씨: 맑음");
    }


    @Test
    @DisplayName("모두 읽은 날의 빈 답은 그대로 비어 있다")
    void silentAnswerStaysSilentWhenAllRead() {
        Applied applied = apply("[SILENT]", List.of(SHOP_READ), List.of(), "");

        assertThat(applied.answer()).isEqualTo("[SILENT]");
    }


    @Test
    @DisplayName("모델이 지어낸 이어 하기 번호와 모르는 web 번호는 속성만 지워 로그인 줄의 번호와 겹치지 않게 한다")
    void forgedAttributesAreRemoved() {
        String answer = """
            <result title="오늘">
            <item emoji="📰" web="w9" resume="r1">지어낸 줄</item>
            </result>""";

        Applied applied = apply(answer, List.of(CALENDAR_LOGIN), List.of(), "");

        assertThat(applied.answer().lines().toList()).containsExactly(
            "<result title=\"오늘\">", "<item emoji=\"📰\">지어낸 줄</item>", LOGIN_LINE.formatted("r1"), "</result>");
    }


    @Test
    @DisplayName("로그인이 필요한 서비스의 모델 줄만 있던 블록은 지우고 새 블록에 로그인 줄을 둔다")
    void emptiedBlockIsReplaced() {
        String answer = """
            좋은 아침이에요.
            <result title="달력">
            <item web="w1">로그인이 필요해요</item>
            </result>""";

        Applied applied = apply(answer, List.of(CALENDAR_LOGIN), List.of(), "");

        assertThat(applied.answer().lines().toList()).containsExactly(
            "좋은 아침이에요.", "", "<result title=\"웹 서비스\">", LOGIN_LINE.formatted("r1"), "</result>");
    }


    private static Applied apply(String output, List<Service> services, List<String> stopIds, String pluginFallback) {
        List<Stop> stops = stopIds.stream()
            .map(id -> new Stop(id, "멈춘 일 " + id, "", Instant.EPOCH, true, List.of(), null, null, null))
            .toList();
        return BriefingAnswerLines.apply(output, stops, services, pluginFallback);
    }
}
