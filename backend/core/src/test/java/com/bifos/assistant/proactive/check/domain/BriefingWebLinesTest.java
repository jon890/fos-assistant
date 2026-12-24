package com.bifos.assistant.proactive.check.domain;

import static org.assertj.core.api.Assertions.assertThat;
import com.bifos.assistant.proactive.check.domain.BriefingWebLines.Applied;
import com.bifos.assistant.proactive.check.domain.BriefingWebLines.End;
import com.bifos.assistant.proactive.check.domain.BriefingWebLines.Login;
import com.bifos.assistant.proactive.check.domain.BriefingWebLines.Service;
import com.bifos.assistant.chat.reply.domain.AnswerBlocks;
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
    @DisplayName("블록이 상한까지 차 있으면 기존 줄을 지우지 않고 로그인 줄을 답 뒤의 새 블록에 둔다")
    void fullBlockSendsWebLinesToNewBlock() {
        String answer = "<result title=\"오늘\">\n"
            + IntStream.rangeClosed(1, AnswerBlocks.MAX_ITEMS).mapToObj(number -> "<item>소식 " + number + "</item>").collect(Collectors.joining("\n"))
            + "\n</result>\n끝 인사";

        Applied applied = BriefingWebLines.apply(answer, List.of(CALENDAR_LOGIN), List.of("r1"), "");

        assertThat(applied.logins()).containsExactly(new Login("r2", "w1"));
        assertThat(applied.answer()).isEqualTo(answer + "\n\n<result title=\"웹 서비스\">\n" + LOGIN_LINE.formatted("r2") + "\n</result>");
    }


    @Test
    @DisplayName("모델이 login 속성으로 쓴 안내는 쓴 자리와 설명을 지키고, 이름은 등록한 이름으로, 번호는 멈춘 일 다음부터 붙인다")
    void loginLineKeepsModelPlace() {
        String answer = """
            <result title="오늘">
            <item emoji="☀️">맑음</item>
            <item emoji="📅" note="다시 로그인해 주세요" login="w1" web="w1" value="1"></item>
            <item emoji="⏸" resume="r1" login="w1">어제 예약하던 일</item>
            </result>""";

        Applied applied = BriefingWebLines.apply(answer, List.of(CALENDAR_LOGIN), List.of("r1"), "");

        assertThat(applied.added()).isTrue();
        assertThat(applied.logins()).containsExactly(new Login("r2", "w1"));
        assertThat(applied.answer().lines().toList()).containsExactly(
            "<result title=\"오늘\">",
            "<item emoji=\"☀️\">맑음</item>",
            "<item emoji=\"📅\" note=\"다시 로그인해 주세요\" resume=\"r2\">달력</item>",
            "<item emoji=\"⏸\" resume=\"r1\">어제 예약하던 일</item>",
            "</result>");
    }


    @Test
    @DisplayName("빠뜨린 로그인 안내는 마지막 줄 목록의 끝에 보태고, web 속성으로 쓴 소식은 그대로 둔다")
    void missingLoginLineGoesLast() {
        String answer = """
            <result title="오늘">
            <item emoji="📅" web="w1">10시 회의</item>
            <item emoji="☀️">맑음</item>
            </result>""";

        Applied applied = BriefingWebLines.apply(answer, List.of(CALENDAR_LOGIN), List.of(), "");

        assertThat(applied.answer().lines().toList()).containsExactly(
            "<result title=\"오늘\">", "<item emoji=\"📅\">10시 회의</item>", "<item emoji=\"☀️\">맑음</item>", LOGIN_LINE.formatted("r1"), "</result>");
    }


    @Test
    @DisplayName("로그인이 필요하다고 확인하지 못한 서비스와 모르는 서비스의 로그인 안내, 같은 서비스의 둘째 안내는 지운다")
    void unconfirmedAndDuplicateLoginLinesAreRemoved() {
        String answer = """
            <result title="오늘">
            <item login="w3">가게 로그인</item>
            <item login="w9">모르는 곳 로그인</item>
            <item note="먼저 쓴 안내" login="w1">달력</item>
            <item note="나중에 쓴 안내" login="w1">달력</item>
            <item>맑음</item>
            </result>""";

        Applied applied = BriefingWebLines.apply(answer, List.of(CALENDAR_LOGIN, SHOP_READ), List.of(), "");

        assertThat(applied.answer().lines().toList()).containsExactly(
            "<result title=\"오늘\">", "<item note=\"먼저 쓴 안내\" resume=\"r1\">달력</item>", "<item>맑음</item>", "</result>");
    }


    @Test
    @DisplayName("영수증 모양 블록에 쓴 로그인 안내는 빼고 답 뒤의 새 블록에 보탠다")
    void loginLineLeavesReceipt() {
        String answer = """
            <result title="지출">
            <item value="3,000원">교통</item>
            <item login="w1">달력</item>
            </result>""";

        Applied applied = BriefingWebLines.apply(answer, List.of(CALENDAR_LOGIN), List.of(), "");

        assertThat(applied.answer().lines().toList()).containsExactly(
            "<result title=\"지출\">", "<item value=\"3,000원\">교통</item>", "</result>", "",
            "<result title=\"웹 서비스\">", LOGIN_LINE.formatted("r1"), "</result>");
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
    @DisplayName("줄 목록 블록이 없는 답이면 답 뒤에 「웹 서비스」 블록을 새로 만든다")
    void newBlockWhenAnswerHasNone() {
        Applied applied = BriefingWebLines.apply("좋은 아침이에요.\n오늘은 조용해요.", List.of(CALENDAR_LOGIN, NEWS_FAILED), List.of(), "");

        assertThat(applied.answer().lines().toList()).containsExactly(
            "좋은 아침이에요.", "오늘은 조용해요.", "", "<result title=\"웹 서비스\">", LOGIN_LINE.formatted("r1"), FAILED_LINE, "</result>");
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
            "<result title=\"오늘\">", "<item emoji=\"📰\">지어낸 줄</item>", LOGIN_LINE.formatted("r1"), "</result>");
    }


    @Test
    @DisplayName("지울 로그인 안내만 있던 블록은 통째로 지우고 새 블록에 로그인 줄을 둔다")
    void emptiedBlockIsReplaced() {
        String answer = """
            좋은 아침이에요.
            <result title="달력">
            <item login="w9">로그인이 필요해요</item>
            </result>""";

        Applied applied = BriefingWebLines.apply(answer, List.of(CALENDAR_LOGIN), List.of(), "");

        assertThat(applied.answer().lines().toList()).containsExactly(
            "좋은 아침이에요.", "", "<result title=\"웹 서비스\">", LOGIN_LINE.formatted("r1"), "</result>");
    }
}
