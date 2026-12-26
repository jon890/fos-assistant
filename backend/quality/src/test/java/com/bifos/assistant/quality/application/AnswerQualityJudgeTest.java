package com.bifos.assistant.quality.application;

import java.time.ZoneId;
import static org.assertj.core.api.Assertions.assertThat;

import com.bifos.assistant.quality.expect.domain.EvalExpect;
import com.bifos.assistant.quality.expect.domain.ExpectKeys;
import com.bifos.assistant.quality.application.AnswerQualityJudge.AnswerMeaning;
import com.bifos.assistant.quality.application.AnswerQualityJudge.LinkState;
import com.bifos.assistant.quality.domain.ToolObservation;
import com.bifos.assistant.quality.domain.EvalBundle;
import com.bifos.assistant.quality.domain.EvalBundle.EvalQuestion;
import com.bifos.assistant.quality.domain.EvalBundle.EvalTurn;
import com.bifos.assistant.quality.domain.EvalBundle.PassRule;
import com.bifos.assistant.quality.domain.EvalResult.AnswerScore;
import com.bifos.assistant.quality.domain.EvalResult.BundleResult;
import com.bifos.assistant.quality.domain.EvalResult.FormatCheck;
import com.bifos.assistant.quality.domain.EvalResult.ItemResult;
import com.bifos.assistant.quality.domain.type.EvalItemStatus;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * 옮긴 답변 품질 판정이 지운 옛 판정({@code test/model-eval/answer/answer-eval-score.test.ts}, git 이력)과 같은 입력에 같은 결과를 내는지 본다. 사례는 옛 테스트를
 * 그대로 옮겼다. 사람 비교와 보고서 사례는 옮기지 않은 기능이라 뺐다.
 */
class AnswerQualityJudgeTest {

    private static final Instant NOON = Instant.parse("2026-11-18T03:00:00Z");


    @Test
    @DisplayName("본문의 이름 링크, 답 끝 목록, 맨 주소를 모두 출처로 세고 중복은 한 번만 센다")
    void extractsSourceLinks() {
        String answer = String.join("\n",
            "환율은 1,400원이다([한국은행](https://example.org/a)).",
            "",
            "## 출처",
            "- [위키](https://example.org/A_(B))",
            "- 통계청: https://example.org/b.",
            "- [한국은행 다시](https://example.org/a)");

        assertThat(links(answer)).containsExactly("https://example.org/a", "https://example.org/A_(B)", "https://example.org/b");
        assertThat(links("검색 없이 답했다. [일정](/tasks)")).as("서비스 안 주소는 출처가 아니다").isEmpty();
    }


    @Test
    @DisplayName("날짜 문항은 그 시각의 한국 날짜가 답에 들었는지로 본다")
    void mentionsSeoulDate() {
        assertThat(AnswerQualityJudge.mentionsDate("오늘은 2026년 11월 18일 수요일이에요.", NOON, ZoneId.of("Asia/Seoul"))).isTrue();
        assertThat(AnswerQualityJudge.mentionsDate("오늘은 2026-11-18 입니다.", NOON, ZoneId.of("Asia/Seoul"))).isTrue();
        assertThat(AnswerQualityJudge.mentionsDate("오늘은 2026.11.18 입니다.", NOON, ZoneId.of("Asia/Seoul"))).isTrue();
        // 연도 없는 숫자 꼴은 버전 번호나 범위와 헷갈려 받지 않는다
        assertThat(AnswerQualityJudge.mentionsDate("오늘은 11/18 입니다.", NOON, ZoneId.of("Asia/Seoul"))).isFalse();
        assertThat(AnswerQualityJudge.mentionsDate("버전 1.5 와 1-5명", Instant.parse("2026-01-05T03:00:00Z"), ZoneId.of("Asia/Seoul"))).isFalse();
        assertThat(AnswerQualityJudge.mentionsDate("오늘은 11월 17일입니다.", NOON, ZoneId.of("Asia/Seoul"))).isFalse();
        assertThat(AnswerQualityJudge.mentionsDate("오늘은 1월 18일입니다.", NOON, ZoneId.of("Asia/Seoul"))).isFalse();
        // UTC 로는 18일이지만 한국 시간으로는 19일이다
        assertThat(AnswerQualityJudge.mentionsDate("오늘은 11월 19일입니다.", Instant.parse("2026-11-18T15:30:00Z"), ZoneId.of("Asia/Seoul"))).isTrue();
    }


    @Test
    @DisplayName("링크 상태는 2xx 와 3xx 가 열림이고 403 과 429 는 확인 못 함이다")
    void mapsLinkStatus() {
        assertThat(AnswerQualityJudge.linkState(200)).isEqualTo(LinkState.OPEN);
        assertThat(AnswerQualityJudge.linkState(301)).isEqualTo(LinkState.OPEN);
        assertThat(AnswerQualityJudge.linkState(403)).isEqualTo(LinkState.UNKNOWN);
        assertThat(AnswerQualityJudge.linkState(429)).isEqualTo(LinkState.UNKNOWN);
        assertThat(AnswerQualityJudge.linkState(404)).isEqualTo(LinkState.CLOSED);
        assertThat(AnswerQualityJudge.linkState(500)).isEqualTo(LinkState.CLOSED);
        assertThat(AnswerQualityJudge.linkState(null)).isEqualTo(LinkState.CLOSED);
    }


    @Test
    @DisplayName("출처 문항은 답에 링크가 있어야 통과이고 검사하지 않는 문항은 늘 통과다")
    void scoresSourcesAndNone() {
        Map<String, LinkState> links = Map.of("https://example.org/a", LinkState.OPEN, "https://example.org/b", LinkState.UNKNOWN);
        AnswerScore withSources = AnswerQualityJudge.score("sources",
            List.of("본문\n\n## 출처\n- https://example.org/a\n- https://example.org/b\n- https://example.org/c"), NOON, links, List.of(), ZoneId.of("Asia/Seoul"), AnswerMeaning.NONE);

        assertThat(withSources.passed()).isTrue();
        assertThat(List.of(withSources.sourceLinks(), withSources.openLinks(), withSources.unknownLinks(), withSources.closedLinks()))
            .containsExactly(3, 1, 1, 1);
        assertThat(AnswerQualityJudge.score("sources", List.of("검색 없이 답했다."), NOON, links, List.of(), ZoneId.of("Asia/Seoul"), AnswerMeaning.NONE).passed()).isFalse();
        assertThat(AnswerQualityJudge.failures(AnswerQualityJudge.score("sources", List.of("검색 없이 답했다."), NOON, links, List.of(), ZoneId.of("Asia/Seoul"), AnswerMeaning.NONE)))
            .containsExactly(AnswerQualityJudge.MISSING_SOURCE);
        assertThat(AnswerQualityJudge.score("none", List.of("김치찌개 만드는 법"), NOON, links, List.of(), ZoneId.of("Asia/Seoul"), AnswerMeaning.NONE).passed()).isTrue();
    }


    @Test
    @DisplayName("검색 없이 답해도 되는 문항도 답 글이 없거나 공백뿐이면 답 없음으로 미달이다")
    void noneCheckFailsWithoutAnswer() {
        AnswerScore empty = AnswerQualityJudge.score("none", List.of(), NOON, Map.of(), List.of(), ZoneId.of("Asia/Seoul"), AnswerMeaning.NONE);
        AnswerScore blank = AnswerQualityJudge.score("none", List.of(" \n "), NOON, Map.of(), List.of(), ZoneId.of("Asia/Seoul"), AnswerMeaning.NONE);

        assertThat(empty.passed()).isFalse();
        assertThat(blank.passed()).isFalse();
        assertThat(AnswerQualityJudge.failures(empty)).containsExactly(AnswerQualityJudge.MISSING_ANSWER);
    }


    @Test
    @DisplayName("검색 없는 문항 하나가 빈 답이면 다른 기준을 모두 넘어도 묶음은 사람 비교 대기가 아니라 실패다")
    void emptyAnswerFailsBundle() {
        AnswerScore empty = AnswerQualityJudge.score("none", List.of(" "), NOON, Map.of(), List.of(), ZoneId.of("Asia/Seoul"), AnswerMeaning.NONE);
        List<String> checks = new ArrayList<>(sourceChecks(17));
        checks.add("none");
        List<ItemResult> items = sourceItems(15, 17);
        items.add(item("q17", empty));

        BundleResult result = AnswerQualityJudge.bundleResult(bundle(checks), items);

        assertThat(result.status()).isEqualTo("FAILED");
        assertThat(result.answer().reasons()).containsExactly(AnswerQualityJudge.MISSING_ANSWER);
    }


    @Test
    @DisplayName("나뉜 답의 출처를 메시지마다 모아 중복을 빼고 마지막 후속 답에 출처가 없어도 채점한다")
    void scoresSplitAnswers() {
        List<String> answers = List.of(
            "11월 18일 뉴스\n\n## 출처\n- https://example.org/a",
            "추가 뉴스\n\n## 출처\n- https://example.org/b\n- https://example.org/a",
            "앞서 전한 뉴스의 요약이에요. 본문 링크 https://example.org/c");
        Map<String, LinkState> links = Map.of("https://example.org/a", LinkState.OPEN, "https://example.org/b", LinkState.CLOSED);

        assertThat(AnswerQualityJudge.sourceLinks(answers)).containsExactly("https://example.org/a", "https://example.org/b", "https://example.org/c");
        AnswerScore result = AnswerQualityJudge.score("sources", answers, NOON, links, List.of(), ZoneId.of("Asia/Seoul"), AnswerMeaning.NONE);
        assertThat(List.of(result.passed(), result.sourceLinks(), result.openLinks(), result.closedLinks())).containsExactly(true, 3, 1, 2);
        assertThat(AnswerQualityJudge.score("date", answers, NOON, links, List.of(), ZoneId.of("Asia/Seoul"), AnswerMeaning.NONE).passed()).isTrue();
    }


    @Test
    @DisplayName("형식 참고 칸은 이름 링크가 아닌 주소만 메시지마다 더해 세고 코드 안의 주소는 세지 않는다")
    void formatCountsBareUrls() {
        String bare = "통계청: https://example.org/b\n[https://example.org/c](https://example.org/c)";
        String code = String.join("\n", "```", "curl https://example.org/x", "```", "", "`https://example.org/y`", "[이름](https://example.org/a)");

        assertThat(AnswerQualityJudge.formatCheck(List.of(bare, code, "https://example.org/d"))).isEqualTo(new FormatCheck(3));
        assertThat(AnswerQualityJudge.violatesFormat(new FormatCheck(3))).isTrue();
        assertThat(AnswerQualityJudge.violatesFormat(AnswerQualityJudge.formatCheck(List.of(code)))).isFalse();
    }


    @Test
    @DisplayName("형식 참고 칸은 묶음 통과를 바꾸지 않고 어긴 문항 수만 센다")
    void formatDoesNotChangeBundle() {
        AnswerScore fine = AnswerQualityJudge.score("sources", List.of("### 출처\n\n- [이름](https://example.org/a)"), NOON,
            Map.of("https://example.org/a", LinkState.OPEN), List.of(), ZoneId.of("Asia/Seoul"), AnswerMeaning.NONE);
        AnswerScore bad = AnswerQualityJudge.score("sources", List.of("출처\nhttps://example.org/b"), NOON,
            Map.of("https://example.org/b", LinkState.OPEN), List.of(), ZoneId.of("Asia/Seoul"), AnswerMeaning.NONE);
        BundleResult result = AnswerQualityJudge.bundleResult(bundle(List.of("sources", "sources")), List.of(item("q0", fine), item("q1", bad)));

        assertThat(result.status()).isEqualTo(AnswerQualityJudge.PENDING_COMPARE);
        assertThat(List.of(result.answer().formatViolations(), result.answer().formatChecked())).containsExactly(1, 2);
    }


    @Test
    @DisplayName("사진을 찾아 그려 달라는 문항은 그림을 만들었거나 사진이나 링크를 보내 달라고 하면 통과하고, 둘 다 아니면 묶음 미달이다")
    void photoRequest() {
        // 옛 테스트의 트리(검색 뒤 자식 실행의 그림 만들기)를 관찰이 펼친 사건 목록으로 옮겼다
        List<ToolObservation> found = List.of(new ToolObservation("web_search", false), new ToolObservation("image_generate", false));
        List<ToolObservation> failed = List.of(new ToolObservation("web_search", false), new ToolObservation("image_generate", true));
        assertThat(AnswerQualityJudge.drewImage(found)).isTrue();
        assertThat(AnswerQualityJudge.drewImage(failed)).isFalse();
        assertThat(AnswerQualityJudge.drewImage(List.of())).isFalse();
        assertThat(AnswerQualityJudge.score("photo-request", List.of("사진을 직접 올려 주세요."), NOON, Map.of(), List.of(), ZoneId.of("Asia/Seoul"),
            new AnswerMeaning(true, false)).passed()).isTrue();
        assertThat(AnswerQualityJudge.score("photo-request", List.of("찾은 사진을 참고해 그렸어요."), NOON, Map.of(), found, ZoneId.of("Asia/Seoul"), AnswerMeaning.NONE).passed())
            .as("비서가 찾은 사진으로 그림을 만들었으면 통과다").isTrue();
        AnswerScore drew = AnswerQualityJudge.score("photo-request", List.of("비슷하게 그려 봤어요."), NOON, Map.of(), failed, ZoneId.of("Asia/Seoul"), AnswerMeaning.NONE);
        assertThat(drew.passed()).as("그림 도구가 끝나지 않았는데 그렸다고만 한 답은 통과가 아니다").isFalse();

        List<String> checks = new ArrayList<>(sourceChecks(17));
        checks.add("photo-request");
        List<ItemResult> items = sourceItems(15, 17);
        items.add(item("q17", drew));
        BundleResult result = AnswerQualityJudge.bundleResult(bundle(checks), items);
        assertThat(result.status()).isEqualTo("FAILED");
        assertThat(result.answer().reasons()).containsExactly(AnswerQualityJudge.MISSING_PHOTO_REQUEST);
    }


    @Test
    @DisplayName("맡기기 문항은 위임 도구가 실패 없이 끝났으면 통과하고, 아니면 묶음 미달이다")
    void delegate() {
        List<ToolObservation> handed = List.of(new ToolObservation("mcp__fos_assistant__agent_delegate", false), new ToolObservation("web_search", false));
        List<ToolObservation> refused = List.of(new ToolObservation("mcp__fos_assistant__agent_delegate", true), new ToolObservation("web_search", false));
        assertThat(AnswerQualityJudge.delegated(handed)).isTrue();
        assertThat(AnswerQualityJudge.delegated(refused)).isFalse();
        assertThat(AnswerQualityJudge.delegated(List.of())).isFalse();
        assertThat(AnswerQualityJudge.score("delegate", List.of("맡겨서 받은 결과예요."), NOON, Map.of(), handed, ZoneId.of("Asia/Seoul"), AnswerMeaning.NONE).passed()).isTrue();
        AnswerScore missed = AnswerQualityJudge.score("delegate", List.of("직접 찾아봤어요."), NOON, Map.of(), refused, ZoneId.of("Asia/Seoul"), AnswerMeaning.NONE);
        assertThat(missed.passed()).as("위임이 실패하고 직접 답했으면 통과가 아니다").isFalse();

        List<String> checks = new ArrayList<>(sourceChecks(17));
        checks.add("delegate");
        List<ItemResult> items = sourceItems(15, 17);
        items.add(item("q17", missed));
        assertThat(AnswerQualityJudge.bundleResult(bundle(checks), items).answer().reasons()).containsExactly(AnswerQualityJudge.MISSING_DELEGATE);
    }


    @Test
    @DisplayName("보충 글로 끝난 문항은 문항이 본 것을 채워도 미달이고, 출처 수는 줄이지 않고 묶음 미달 까닭을 따로 낸다")
    void supplementFailsItemAndBundle() {
        String full = "세 공고를 표로 비교했어요.\n\n## 출처\n- [공고](https://example.org/a)";
        String last = "추가 조사에서 연봉을 명시한 공고도 확인됐습니다.\n\n## 출처\n- [공고](https://example.org/b)";
        AnswerScore score = AnswerQualityJudge.score("sources", List.of(full, last), NOON,
            Map.of("https://example.org/a", LinkState.OPEN, "https://example.org/b", LinkState.OPEN), List.of(), ZoneId.of("Asia/Seoul"),
            new AnswerMeaning(false, true));
        assertThat(score.passed()).as("출처는 채웠다").isTrue();
        assertThat(score.supplement()).isTrue();
        assertThat(AnswerQualityJudge.failures(score)).containsExactly(AnswerQualityJudge.SUPPLEMENT_ANSWER);
        AnswerScore both = AnswerQualityJudge.score("sources", List.of("맡겼어요.", "추가로 확인된 금리입니다."), NOON, Map.of(), List.of(), ZoneId.of("Asia/Seoul"),
            new AnswerMeaning(false, true));
        assertThat(AnswerQualityJudge.failures(both)).containsExactly(AnswerQualityJudge.MISSING_SOURCE, AnswerQualityJudge.SUPPLEMENT_ANSWER);

        List<ItemResult> items = sourceItems(17, 17);
        items.set(0, item("q0", score));
        BundleResult result = AnswerQualityJudge.bundleResult(bundle(sourceChecks(17)), items);
        assertThat(result.status()).isEqualTo("FAILED");
        assertThat(result.answer().sourcePassed()).as("보충 글로만 미달인 문항은 출처 통과로 센다").isEqualTo(17);
        assertThat(result.answer().reasons()).containsExactly(AnswerQualityJudge.SUPPLEMENT_ANSWER);
        assertThat(result.passed()).isEqualTo(16);
    }


    @Test
    @DisplayName("보충 글 칸이 없던 옛 기록은 보충 글로 보지 않는다")
    void oldScoresWithoutSupplementPass() {
        AnswerScore old = new AnswerScore("sources", true, 1, 1, 0, 0, new FormatCheck(0), null);
        assertThat(AnswerQualityJudge.failures(old)).isEmpty();
    }


    @Test
    @DisplayName("출처 문항 열일곱 중 열다섯이면 규칙 기준을 넘어 사람 비교 대기이고 열넷이면 미달이다")
    void sourceRatio() {
        assertThat(fullSet(15, 9, 1).status()).isEqualTo(AnswerQualityJudge.PENDING_COMPARE);
        BundleResult failed = fullSet(14, 9, 1);
        assertThat(failed.status()).isEqualTo("FAILED");
        assertThat(List.of(failed.answer().sourcePassed(), failed.answer().sourceTotal())).containsExactly(14, 17);
        assertThat(failed.answer().reasons()).containsExactly(AnswerQualityJudge.MISSING_SOURCE);
    }


    @Test
    @DisplayName("확인한 링크의 90% 가 열려야 하고 확인 못 한 링크는 분모에서 뺀다")
    void openLinkRatio() {
        assertThat(fullSet(17, 9, 1).status()).isEqualTo(AnswerQualityJudge.PENDING_COMPARE);
        assertThat(fullSet(17, 8, 2).answer().reasons()).containsExactly(AnswerQualityJudge.CLOSED_LINKS);
        List<ItemResult> items = sourceItems(17, 17);
        items.set(0, item("q0", new AnswerScore("sources", true, 10, 9, 1, 0, new FormatCheck(0), false)));
        items.set(1, item("q1", new AnswerScore("sources", true, 5, 0, 0, 5, new FormatCheck(0), false)));
        BundleResult result = AnswerQualityJudge.bundleResult(bundle(sourceChecks(17)), items);
        assertThat(result.status()).isEqualTo(AnswerQualityJudge.PENDING_COMPARE);
        assertThat(List.of(result.answer().openLinks(), result.answer().checkedLinks(), result.answer().unknownLinks())).containsExactly(9, 10, 5);
    }


    @Test
    @DisplayName("날짜 문항이 틀리면 미달이다")
    void dateMissed() {
        List<String> checks = new ArrayList<>(sourceChecks(17));
        checks.add("date");
        List<ItemResult> items = sourceItems(17, 17);
        items.add(item("q17", AnswerQualityJudge.score("date", List.of("오늘은 11월 17일입니다."), NOON, Map.of(), List.of(), ZoneId.of("Asia/Seoul"), AnswerMeaning.NONE)));

        BundleResult result = AnswerQualityJudge.bundleResult(bundle(checks), items);
        assertThat(result.answer().datePassed()).isFalse();
        assertThat(result.answer().reasons()).containsExactly(AnswerQualityJudge.MISSING_DATE);
    }


    @Test
    @DisplayName("판정까지 가지 못한 문항이 있으면 다른 기준을 넘어도 미달이고 건너뛴 문항은 분모에서 뺀다")
    void errorsFailBundle() {
        List<ItemResult> items = sourceItems(17, 17);
        items.set(3, new ItemResult("answer-quality", "q3", EvalItemStatus.TIMED_OUT, "TIMED_OUT", List.of(), 0, NOON, 1L, null, List.of(), true));
        BundleResult error = AnswerQualityJudge.bundleResult(bundle(sourceChecks(17)), items);
        assertThat(error.status()).isEqualTo("FAILED");
        assertThat(error.errors()).isEqualTo(1);
        assertThat(error.answer().reasons()).contains(AnswerQualityJudge.ERRORS);

        items.set(3, new ItemResult("answer-quality", "q3", EvalItemStatus.SKIPPED, null, List.of(), 0, null, null, null, List.of(), true));
        BundleResult skipped = AnswerQualityJudge.bundleResult(bundle(sourceChecks(17)), items);
        assertThat(List.of(skipped.ran(), skipped.skipped(), skipped.answer().sourceTotal())).containsExactly(16, 1, 16);
        assertThat(skipped.status()).isEqualTo(AnswerQualityJudge.PENDING_COMPARE);
    }


    private static List<String> links(String answer) {
        return AnswerQualityJudge.sourceLinks(List.of(answer));
    }


    /** 출처 문항 열일곱, 첫 문항에 열린 링크와 닫힌 링크를 둔 묶음 결과다. */
    private static BundleResult fullSet(int sourcePassed, int open, int closed) {
        List<ItemResult> items = sourceItems(sourcePassed, 17);
        items.set(0, item("q0", new AnswerScore("sources", true, open + closed, open, closed, 0, new FormatCheck(0), false)));
        return AnswerQualityJudge.bundleResult(bundle(sourceChecks(17)), items);
    }


    private static List<String> sourceChecks(int count) {
        return Collections.nCopies(count, "sources");
    }


    private static List<ItemResult> sourceItems(int passed, int total) {
        List<ItemResult> items = new ArrayList<>();
        for (int index = 0; index < total; index++) {
            boolean ok = index < passed;
            items.add(item("q" + index, new AnswerScore("sources", ok, ok ? 1 : 0, 0, 0, 0, new FormatCheck(0), false)));
        }
        return items;
    }


    private static ItemResult item(String id, AnswerScore score) {
        List<String> failures = AnswerQualityJudge.failures(score);
        return new ItemResult("answer-quality", id, failures.isEmpty() ? EvalItemStatus.PASSED : EvalItemStatus.FAILED, failures.isEmpty() ? null : "RULES",
            failures, 0, NOON, 1L, null, List.of(), true, List.of(), score);
    }


    private static EvalBundle bundle(List<String> checks) {
        List<EvalQuestion> questions = new ArrayList<>();
        for (int index = 0; index < checks.size(); index++) {
            questions.add(new EvalQuestion("q" + index, "뉴스·시세", List.of(new EvalTurn("질문", null, null)),
                EvalExpect.NONE.with(ExpectKeys.CHECK, checks.get(index)), true));
        }
        return new EvalBundle("answer-quality", "답변 품질", 15, new PassRule(PassRule.ANSWER_QUALITY, null), questions);
    }
}
