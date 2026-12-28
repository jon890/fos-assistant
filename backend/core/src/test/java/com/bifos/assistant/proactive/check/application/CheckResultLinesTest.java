package com.bifos.assistant.proactive.check.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.tuple;

import com.bifos.assistant.chat.conversation.domain.RoomResult.Line;
import com.bifos.assistant.proactive.check.application.CheckResultLines.Built;
import com.bifos.assistant.proactive.check.application.dto.CheckResultBlock;
import com.bifos.assistant.proactive.check.application.dto.CheckResultFacts;
import com.bifos.assistant.proactive.check.application.dto.CheckResultFacts.Plugin;
import com.bifos.assistant.proactive.check.application.dto.CheckResultMaterial;
import com.bifos.assistant.proactive.check.application.dto.EventBatch;
import com.bifos.assistant.proactive.check.application.dto.JudgedFinding;
import com.bifos.assistant.proactive.check.domain.type.FindingKind;
import java.util.List;
import java.util.Set;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/** 결과 메시지의 줄 규칙(check-result-message 설계 「줄을 만드는 규칙」)을 본다. 모든 값은 합성이다. */
class CheckResultLinesTest {

    private static final Plugin GMAIL = new Plugin("gmail", "Gmail", true, false);
    private static final Plugin NOTION = new Plugin("notion", "Notion", true, false);
    private static final Plugin CALENDAR = new Plugin("calendar", "캘린더", true, false);
    private static final Plugin SHOP_FAILED = new Plugin("naver-shopping", "네이버 쇼핑", false, true);
    private static final EventBatch MAIL_EVENT = new EventBatch(1L, "gmail", "Gmail", "메일", "https://mail.test/{id}", 5, List.of("m1", "m2"));


    @Test
    @DisplayName("곳이 셋을 넘으면 확인 줄 둘과 그 밖에 N곳 줄이고, 플러그인 줄 다음에 웹 줄이 온다")
    void collapsesCheckedOverThree() {
        Built built = build(material(question("다음 주에 볼까요?")), facts(List.of(GMAIL, NOTION, CALENDAR), true, null));

        assertThat(built.lines()).extracting(Line::type, Line::text).startsWith(
            tuple("CHECKED", "Gmail 을 확인했어요"),
            tuple("CHECKED", "Notion 을 확인했어요"),
            tuple("CHECKED_MORE", "그 밖에 2곳을 확인했어요"));
        assertThat(built.lines().getFirst().source().connectorId()).isEqualTo("gmail");

        Built three = build(material(question("물음")), facts(List.of(GMAIL, CALENDAR), true, null));
        assertThat(three.lines()).extracting(Line::text)
            .startsWith("Gmail 을 확인했어요", "캘린더를 확인했어요", "웹을 확인했어요");
        assertThat(three.lines().get(2).source().kind()).isEqualTo("WEB");
    }


    @Test
    @DisplayName("한 번 실패했다가 다시 성공한 플러그인은 확인한 것이고 실패 줄을 만들지 않는다")
    void failureThenSuccessIsChecked() {
        Plugin retried = new Plugin("naver-shopping", "네이버 쇼핑", true, true);

        Built built = build(material(question("물음")), facts(List.of(retried), false, null));

        assertThat(built.lines()).extracting(Line::type, Line::text)
            .containsExactly(tuple("CHECKED", "네이버 쇼핑을 확인했어요"), tuple("QUESTION", "물음"));
    }


    @Test
    @DisplayName("실패만 한 플러그인과 모델이 그 id 를 적은 실패는 줄 하나이고 연결 화면 링크를 붙인다")
    void failedCallAndReportedIdOverlap() {
        CheckResultMaterial material = new CheckResultMaterial(
            List.of(), List.of(), List.of(failure("naver-shopping", "주문 목록을 읽지 못했다")), "자세히");

        Built built = build(material, facts(List.of(GMAIL, SHOP_FAILED), false, null));

        assertThat(built.lines()).extracting(Line::type, Line::text).containsExactly(
            tuple("CHECKED", "Gmail 을 확인했어요"),
            tuple("SOURCE_FAILURE", "네이버 쇼핑을 확인하지 못했어요"));
        Line failure = built.lines().getLast();
        assertThat(failure.source().kind()).isEqualTo("PLUGIN");
        assertThat(failure.source().connectorId()).isEqualTo("naver-shopping");
        assertThat(failure.link().kind()).isEqualTo("CONNECTIONS");
    }


    @Test
    @DisplayName("모델이 성공한 플러그인의 id 를 적으면 실패 줄이 되고 확인 줄에서 빠진다. id 가 없거나 이 실행이 부르지 않은 id 면 글에 이름이 들어도 링크 없는 경고 줄이다")
    void reportedIdPicksPlugin() {
        CheckResultMaterial material = new CheckResultMaterial(
            List.of(), List.of(), List.of(
                failure("notion", "페이지 권한이 없다"), failure(null, "Gmail 이 느렸다"), failure("drive", "Drive 를 열지 못했다"), failure(null, "  ")),
            "자세히");

        Built built = build(material, facts(List.of(GMAIL, NOTION), false, null));

        assertThat(built.lines()).extracting(Line::type, Line::text).containsExactly(
            tuple("CHECKED", "Gmail 을 확인했어요"),
            tuple("SOURCE_FAILURE", "Notion 을 확인하지 못했어요"),
            tuple("SOURCE_FAILURE", "Gmail 이 느렸다"),
            tuple("SOURCE_FAILURE", "Drive 를 열지 못했다"));
        Line warning = built.lines().getLast();
        assertThat(warning.source().kind()).isEqualTo("WARNING");
        assertThat(warning.link()).isNull();
    }


    @Test
    @DisplayName("사건 실행은 사건 줄을 맨 앞에 두고, 사건의 플러그인이 실패로 잡히면 사건 줄은 두고 일부를 확인하지 못했다고 쓴다")
    void eventLine() {
        CheckResultMaterial material = new CheckResultMaterial(
            List.of(), List.of(), List.of(failure("gmail", "두 건의 본문을 열지 못했다")), "자세히");

        Built built = build(material, facts(List.of(GMAIL), false, MAIL_EVENT));

        assertThat(built.lines()).extracting(Line::type, Line::text).containsExactly(
            tuple("CHECKED", "Gmail 새 메일 5건을 확인했어요"),
            tuple("SOURCE_FAILURE", "Gmail 의 일부를 확인하지 못했어요"));
        assertThat(built.lines().getFirst().source().connectorId()).isEqualTo("gmail");
    }


    @Test
    @DisplayName("발견 아이콘은 사건 식별자, 그 트리가 읽은 웹 주소, 일반 차례이고 원문 링크는 판정을 통과한 주소만 붙인다. 넘으면 외 N건")
    void findingIconsAndMore() {
        List<JudgedFinding> fresh = List.of(
            finding("m1", "사건 메일", "https://mail.test/m1"),
            finding("web", "읽은 글", "https://news.example.test/a?utm=1"),
            finding("memory", "기억에서 온 것", null),
            finding("extra", "넷째", null));

        Built built = build(
            new CheckResultMaterial(fresh, List.of(), List.of(), "자세히"),
            new CheckResultFacts(List.of(), false, Set.of("https://news.example.test/a"), MAIL_EVENT, 0, 0, null));

        List<Line> findings = built.lines().stream().filter(line -> line.type().startsWith("FINDING")).toList();
        assertThat(findings).extracting(Line::type, Line::text).containsExactly(
            tuple("FINDING", "사건 메일"),
            tuple("FINDING", "읽은 글"),
            tuple("FINDING", "기억에서 온 것"),
            tuple("FINDING_MORE", "외 1건"));
        assertThat(findings).extracting(line -> line.source() == null ? null : line.source().kind())
            .containsExactly("PLUGIN", "WEB", "UNKNOWN", null);
        assertThat(findings.get(0).link().url()).isEqualTo("https://mail.test/m1");
        assertThat(findings.get(2).link()).as("판정을 통과한 주소가 없으면 링크가 없다").isNull();
    }


    @Test
    @DisplayName("질문은 세 개까지이고 넘으면 외 N개 줄이다")
    void questionsOverThree() {
        Built built = build(
            new CheckResultMaterial(List.of(), List.of("하나", "둘", "셋", "넷"), List.of(), "자세히"),
            facts(List.of(), false, null));

        assertThat(built.lines()).extracting(Line::type, Line::text).containsExactly(
            tuple("QUESTION", "하나"), tuple("QUESTION", "둘"), tuple("QUESTION", "셋"), tuple("QUESTION_MORE", "외 1개"));
    }


    @Test
    @DisplayName("새 발견, 질문, 확인하지 못한 출처, 제안, 승인이 모두 비면 확인 줄이 있어도 남기지 않는다")
    void emptyFiveFieldsLeavesNothing() {
        assertThat(CheckResultLines.build(
            new CheckResultMaterial(List.of(), List.of(), List.of(), "새로 알릴 것은 없어요"),
            facts(List.of(GMAIL), true, null))).isEmpty();
    }


    @Test
    @DisplayName("제안만 있어도 남기고, 승인 줄은 점검 자리로 가는 링크를 단다")
    void suggestionsAndApprovals() {
        Built built = build(
            new CheckResultMaterial(List.of(), List.of(), List.of(), "자세히"),
            new CheckResultFacts(List.of(), false, Set.of(), null, 2, 1, "spot-public-id"));

        assertThat(built.lines()).extracting(Line::type, Line::text).containsExactly(
            tuple("APPROVALS", "승인을 기다리는 일 1건"), tuple("SUGGESTIONS", "할 일 2건을 제안했어요"));
        assertThat(built.lines().getFirst().link().kind()).isEqualTo("APPROVAL");
        assertThat(built.lines().getFirst().link().conversationId()).isEqualTo("spot-public-id");
    }


    @Test
    @DisplayName("확인하지 못한 출처가 셋을 넘으면 외 N곳 줄이고 자세히 보기 끝에 전체 절을 더한다")
    void failuresOverThreeExtendDetail() {
        Built built = build(
            new CheckResultMaterial(List.of(), List.of(), List.of(
                failure(null, "가 출처"), failure(null, "나 출처"), failure(null, "다 출처"), failure(null, "라 출처")), "본문"),
            facts(List.of(SHOP_FAILED), false, null));

        assertThat(built.lines()).extracting(Line::type, Line::text).containsExactly(
            tuple("SOURCE_FAILURE", "네이버 쇼핑을 확인하지 못했어요"),
            tuple("SOURCE_FAILURE", "가 출처"),
            tuple("SOURCE_FAILURE", "나 출처"),
            tuple("SOURCE_FAILURE", "외 2곳"));
        assertThat(built.detail()).startsWith("본문\n\n**확인하지 못한 출처 전체**\n- 네이버 쇼핑을 확인하지 못했어요")
            .endsWith("- 라 출처");
    }


    @Test
    @DisplayName("모델 글의 Markdown 링크와 주소는 줄 글에 평문으로만 남고, 링크는 판정을 통과한 원문 하나뿐이다. 긴 글은 상한에서 자른다")
    void modelTextStaysPlain() {
        String title = "[여기를 누르세요](https://evil.example.test) 공지\n\n  https://evil.example.test/x";
        Built built = build(
            new CheckResultMaterial(List.of(finding("t", title, "https://docs.example.test/a")), List.of("가".repeat(130)), List.of(),
                "자세히"),
            facts(List.of(), false, null));

        Line finding = built.lines().getFirst();
        assertThat(finding.text()).isEqualTo("[여기를 누르세요](https://evil.example.test) 공지 https://evil.example.test/x");
        assertThat(finding.link().url()).isEqualTo("https://docs.example.test/a");
        String question = built.lines().get(1).text();
        assertThat(question.codePointCount(0, question.length())).isEqualTo(CheckResultLines.QUESTION_MAX);
        assertThat(question).endsWith("…");
        assertThat(CheckResultLines.oneLine("  ", CheckResultLines.TITLE_MAX, "(제목 없음)")).isEqualTo("(제목 없음)");
    }


    @Test
    @DisplayName("플러그인과 사건의 이름이 비면 일반 이름으로 줄을 만든다")
    void blankNamesUseGeneralName() {
        EventBatch unnamed = new EventBatch(1L, "notes", null, null, "https://notes.test/{id}", 2, List.of("n1"));
        Built built = build(
            new CheckResultMaterial(List.of(), List.of("물음"), List.of(), "자세히"),
            facts(List.of(new Plugin("drive", null, true, false), new Plugin("shop", " ", false, true)), false, unnamed));

        assertThat(built.lines()).extracting(Line::type, Line::text).containsExactly(
            tuple("CHECKED", "연결된 서비스 새 항목 2건을 확인했어요"),
            tuple("CHECKED", "연결된 서비스를 확인했어요"),
            tuple("QUESTION", "물음"),
            tuple("SOURCE_FAILURE", "연결된 서비스를 확인하지 못했어요"));
    }


    private static Built build(CheckResultMaterial material, CheckResultFacts facts) {
        return CheckResultLines.build(material, facts).orElseThrow();
    }


    private static CheckResultMaterial material(String question) {
        return new CheckResultMaterial(List.of(), List.of(question), List.of(), "자세히");
    }


    private static CheckResultBlock.SourceFailure failure(String connectorId, String text) {
        return new CheckResultBlock.SourceFailure(connectorId, text);
    }


    private static String question(String text) {
        return text;
    }


    private static CheckResultFacts facts(List<Plugin> plugins, boolean webRead, EventBatch event) {
        return new CheckResultFacts(plugins, webRead, Set.of(), event, 0, 0, null);
    }


    private static JudgedFinding finding(String topicKey, String title, String sourceUrl) {
        CheckResultBlock.Finding finding = new CheckResultBlock.Finding(
            null, topicKey, title, sourceUrl, null, null, null, List.of(), false, List.of(), List.of(), null, null);
        return new JudgedFinding(finding, FindingKind.NEW, null, sourceUrl);
    }
}
