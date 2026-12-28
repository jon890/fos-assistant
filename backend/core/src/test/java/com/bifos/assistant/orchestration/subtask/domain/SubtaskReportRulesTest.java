package com.bifos.assistant.orchestration.subtask.domain;

import static org.assertj.core.api.Assertions.assertThat;

import com.bifos.assistant.orchestration.subtask.domain.SubtaskReport.Field;
import com.bifos.assistant.orchestration.subtask.domain.SubtaskReport.Link;
import java.time.Instant;
import java.util.Collections;
import java.util.List;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.json.JsonMapper;

class SubtaskReportRulesTest {

    private static final SubtaskReportRules RULES = new SubtaskReportRules(200, 120, 200, 40, 300, 20, 30, 2048, 12);


    @Test
    @DisplayName("결과 한 줄이 없거나 칸이 12개를 넘거나 모르는 state 면 고칠 방법과 함께 거절한다")
    void rejectsMissingSummaryTooManyFieldsAndUnknownState() {
        assertThat(RULES.problem(report(" ", List.of()))).hasValueSatisfying(text -> assertThat(text).contains("summary"));
        assertThat(RULES.problem(report("끝", Collections.nCopies(13, field("칸", "a", "b", "applied", false)))))
            .hasValueSatisfying(text -> assertThat(text).contains("12개"));
        assertThat(RULES.problem(report("끝", List.of(field("칸", "a", "b", "done", false)))))
            .hasValueSatisfying(text -> assertThat(text).contains("applied, waiting, not_yet"));
        assertThat(RULES.problem(report("끝", List.of(field(" ", "a", "b", "applied", false))))).isPresent();
        assertThat(RULES.problem(report("끝", Collections.nCopies(12, field("칸", "a", "b", "waiting", false))))).isEmpty();
    }


    @Test
    @DisplayName("sensitive 칸과 개인 식별 값이나 비밀값이 든 칸은 전후를 버리고 금액과 날짜는 남긴다")
    void dropsSensitiveValuesAndKeepsAmountsAndDates() {
        SubtaskReport cleaned = RULES.clean(report("dad.kim@example.com 로 보냈어요", List.of(
            field("이메일", "old@example.com", "new@example.com", "applied", false),
            field("전화", "", "010-1234-5678", "applied", false),
            field("카드", null, "4111-1111-1111-1111", "applied", false),
            field("계좌", null, "110-123-456789", "applied", false),
            field("주민번호", null, "900101-1234567", "applied", false),
            field("토큰", null, "token=abc123", "applied", false),
            field("주소", "서울시 A", "서울시 B", "applied", true),
            field("금액", "10,000원", "12,800원", "applied", false),
            field("날짜", "2026-12-04", "2026-12-05", "waiting", false))));

        assertThat(cleaned.summary()).isEqualTo("[가림] 로 보냈어요");
        assertThat(cleaned.fields().subList(0, 7)).allSatisfy(field -> {
            assertThat(field.sensitive()).isTrue();
            assertThat(field.before()).isNull();
            assertThat(field.after()).isNull();
        });
        assertThat(cleaned.fields().get(7)).isEqualTo(field("금액", "10,000원", "12,800원", "applied", false));
        assertThat(cleaned.fields().get(8).after()).isEqualTo("2026-12-05");
    }


    @Test
    @DisplayName("모르는 kind 는 비우고 https 가 아니거나 비밀 이름 값이 붙은 주소의 단추는 버리고 문서 주소의 긴 id 는 남긴다")
    void cleansKindAndLinks() {
        String notion = "https://www.notion.so/page-0123456789abcdef0123456789abcdef";
        String uuid = "https://example.com/docs/12345678-1234-5678-9012-123456789abc";

        SubtaskReport known = RULES.clean(new SubtaskReport(" Profile ", null, "끝", List.of(),
            new Link("저장하러 가기", notion), new Link("보기", uuid), null, null));
        SubtaskReport unknown = RULES.clean(new SubtaskReport("travel", null, "끝", List.of(),
            new Link("가기", "http://example.com"), new Link("보기", "https://example.com/a?token=abc"), null, null));

        assertThat(known.kind()).isEqualTo("profile");
        assertThat(known.nextAction()).isEqualTo(new Link("저장하러 가기", notion));
        assertThat(known.view()).isEqualTo(new Link("보기", uuid));
        assertThat(unknown.kind()).isNull();
        assertThat(unknown.nextAction()).isNull();
        assertThat(unknown.view()).isNull();
    }


    @Test
    @DisplayName("퍼센트 인코딩한 이메일이나 풀 수 없는 인코딩이 든 주소의 단추는 버린다")
    void dropsLinksWithEncodedPersonalData() {
        SubtaskReport cleaned = RULES.clean(new SubtaskReport(null, null, "끝", List.of(),
            new Link("가기", "https://example.com/profile?email=person%40example.org"), new Link("보기", "https://example.com/a?q=%zz"), null, null));

        assertThat(cleaned.nextAction()).isNull();
        assertThat(cleaned.view()).isNull();
    }


    @Test
    @DisplayName("상한을 넘는 글은 가린 뒤 잘라 말줄임표를 붙인다")
    void clipsLongTextAfterMasking() {
        SubtaskReport cleaned = RULES.clean(report("가".repeat(250), List.of()));

        assertThat(cleaned.summary()).hasSize(200).endsWith("…");
    }


    @Test
    @DisplayName("목표를 이루지 못한 보고의 결과 한 줄은 600자까지 남기고 맨 앞의 물을 것을 지킨다")
    void keepsLongerSummaryWhenUnachieved() {
        String question = "11시로 옮길지 사용자가 정해야 한다. ";
        SubtaskReport raw = new SubtaskReport(null, null, question + "가".repeat(700), List.of(), null, null, null, null, false, false);

        assertThat(RULES.clean(raw).summary()).hasSize(600).startsWith(question).endsWith("…");
    }


    @Test
    @DisplayName("이름에 계좌나 카드가 든 칸은 붙여 쓴 번호여도 전후를 버린다")
    void dropsValuesOfAccountAndCardNamedFields() {
        SubtaskReport cleaned = RULES.clean(report("끝", List.of(
            field("환불 계좌", null, "110123456789", "applied", false),
            field("결제 카드", null, "끝자리 1234", "applied", false))));

        assertThat(cleaned.fields()).allSatisfy(field -> {
            assertThat(field.sensitive()).isTrue();
            assertThat(field.after()).isNull();
        });
    }


    @Test
    @DisplayName("상한이 1 이어도 자르기가 실패하지 않는다")
    void clipsWithTinyLimit() {
        SubtaskReportRules tiny = new SubtaskReportRules(1, 1, 1, 1, 1, 1, 1, 2048, 12);

        assertThat(tiny.clean(report("가나다", List.of())).summary()).isEqualTo("…");
    }


    @Test
    @DisplayName("단계 보고는 steps 를 지키고 칸의 아는 단계 종류만 남기며 모르는 종류는 비운다")
    void keepsStepsAndKnownStages() {
        SubtaskReport cleaned = RULES.clean(new SubtaskReport(null, null, "주문서까지", List.of(
            new Field("상품 찾기", null, "가게A", "applied", null, false, " FIND "),
            new Field("고르기", null, null, "not_yet", null, false, "pick"),
            new Field("다른 일", null, null, "not_yet", null, false, "travel")), null, null, null, null, true, null));

        assertThat(cleaned.steps()).isTrue();
        assertThat(cleaned.fields()).extracting(Field::stage).containsExactly("find", "pick", null);
        assertThat(cleaned.recorded(7L, Instant.EPOCH).steps()).as("저장할 때도 단계 보고를 지킨다").isTrue();
        assertThat(RULES.clean(report("끝", List.of())).steps()).as("옛 보고와 단계가 아닌 보고는 거짓이다").isFalse();
    }


    @Test
    @DisplayName("사이트가 막아 멈췄다는 보고는 이루지 못한 것이고, 목표를 이뤘다는 보고면 막힘 칸을 지운다")
    void keepsSiteBlockedOnlyWhenNotAchieved() {
        SubtaskReport blocked = RULES.clean(new SubtaskReport(null, null, "막힘", List.of(), null, null, null, null, false, null, true));
        SubtaskReport achieved = RULES.clean(new SubtaskReport(null, null, "다른 곳에서 찾음", List.of(), null, null, null, null, false, true, true));

        assertThat(blocked.siteBlocked()).isTrue();
        assertThat(blocked.achieved()).as("achieved 를 빠뜨려도 끝남으로 세지 않는다").isFalse();
        assertThat(blocked.recorded(7L, Instant.EPOCH).siteBlocked()).as("저장할 때도 막힘을 지킨다").isTrue();
        assertThat(achieved.siteBlocked()).isFalse();
        assertThat(achieved.achieved()).isTrue();
    }


    @Test
    @DisplayName("막힘 칸이 없던 때 저장한 보고도 읽고 막히지 않은 것으로 본다")
    void readsReportStoredBeforeSiteBlocked() {
        SubtaskReport stored = JsonMapper.builder().build()
            .readValue("{\"summary\":\"못 했다\",\"fields\":[],\"steps\":false,\"achieved\":false}", SubtaskReport.class);

        assertThat(stored.siteBlocked()).isFalse();
        assertThat(stored.achieved()).isFalse();
    }


    @Test
    @DisplayName("확인 여부는 받은 그대로 두고 본 근거는 개인 식별 값을 가리고 자른 뒤 저장할 때도 지킨다")
    void keepsVerifiedAndMasksEvidence() {
        SubtaskReport cleaned = RULES.clean(verified(null, false, "dad.kim@example.com 내역이 열리지 않음 " + "가".repeat(250)));

        assertThat(cleaned.verified()).isFalse();
        assertThat(cleaned.evidence()).startsWith("[가림] 내역이 열리지 않음").hasSize(200).endsWith("…");
        assertThat(cleaned.recorded(7L, Instant.EPOCH)).extracting(SubtaskReport::verified, SubtaskReport::evidence)
            .containsExactly(false, cleaned.evidence());
        assertThat(RULES.clean(report("끝", List.of()))).extracting(SubtaskReport::verified, SubtaskReport::evidence).containsExactly(null, null);
    }


    @Test
    @DisplayName("확인하지 못한 제출은 이루지 못했다고 함께 보고해도 다시 할 일이 아니고 일부 끝남이다")
    void unverifiedSubmissionIsPendingNotUndone() {
        assertThat(verified(false, false, null)).extracting(SubtaskReport::undone, SubtaskReport::pending).containsExactly(false, true);
        assertThat(verified(null, false, null)).extracting(SubtaskReport::undone, SubtaskReport::pending).containsExactly(false, true);
        assertThat(verified(false, null, null)).extracting(SubtaskReport::undone, SubtaskReport::pending).containsExactly(true, false);
        assertThat(verified(true, true, null)).extracting(SubtaskReport::undone, SubtaskReport::pending).containsExactly(false, false);
    }


    @Test
    @DisplayName("반영하지 않은 칸이 있으면 pending 이다")
    void pendingWhenAnyFieldIsNotApplied() {
        assertThat(report("끝", List.of(field("a", null, null, "applied", false))).pending()).isFalse();
        assertThat(report("끝", List.of(field("a", null, null, "waiting", false))).pending()).isTrue();
        assertThat(report("끝", List.of()).pending()).isFalse();
    }


    private static SubtaskReport report(String summary, List<Field> fields) {
        return new SubtaskReport(null, null, summary, fields, null, null, null, null);
    }


    private static Field field(String name, String before, String after, String state, boolean sensitive) {
        return new Field(name, before, after, state, null, sensitive);
    }


    private static SubtaskReport verified(Boolean achieved, Boolean verified, String evidence) {
        return new SubtaskReport(null, null, "응모했다", List.of(), null, null, null, null, false, achieved, false, verified, evidence);
    }
}
