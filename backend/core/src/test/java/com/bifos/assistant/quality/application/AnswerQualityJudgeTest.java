package com.bifos.assistant.quality.application;

import java.time.ZoneId;
import static org.assertj.core.api.Assertions.assertThat;

import com.bifos.assistant.quality.application.AnswerQualityJudge.LinkState;
import com.bifos.assistant.quality.application.dto.ToolObservation;
import com.bifos.assistant.quality.domain.EvalBundle;
import com.bifos.assistant.quality.domain.EvalBundle.EvalExpect;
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
    @DisplayName("답 끝의 출처 절에서 마크다운 링크와 맨 주소를 뽑고 중복은 한 번만 센다")
    void extractsSourceLinks() {
        String answer = String.join("\n",
            "환율은 1,400원이다([한국은행](https://example.org/a)).",
            "",
            "## 출처",
            "- [한국은행](https://example.org/a)",
            "- 통계청: https://example.org/b.",
            "- [한국은행 다시](https://example.org/a)");

        assertThat(links(answer)).containsExactly("https://example.org/a", "https://example.org/b");
    }


    @Test
    @DisplayName("출처 절의 머리는 제목 줄, 굵은 글, 콜론 꼴을 모두 받는다")
    void acceptsHeadingShapes() {
        for (String heading : List.of("## 출처", "### 출처", "**출처**", "출처:", "**출처:**", "**출처**:", "## 출처 목록", "### 참고 출처", "## 📚 출처", "- 출처",
            "## 출처 (2026-11-18 기준)", "출처 목록")) {
            assertThat(links("본문\n\n" + heading + "\n- https://example.org/x")).as(heading).containsExactly("https://example.org/x");
        }
    }


    @Test
    @DisplayName("출처 머리와 같은 줄에 이어 쓴 링크도 센다")
    void countsLinksOnHeadingLine() {
        assertThat(links("본문\n\n출처: [한국은행](https://example.org/a)")).containsExactly("https://example.org/a");
        assertThat(links("본문\n\n**출처:** [한국은행](https://example.org/a), https://example.org/b"))
            .containsExactly("https://example.org/a", "https://example.org/b");
    }


    @Test
    @DisplayName("출처로 시작하는 보통 문장은 절의 머리로 보지 않는다")
    void ignoresSentencesStartingWithSource() {
        assertThat(links("출처는 따로 없지만 https://example.org/a 를 참고했다.")).isEmpty();
        assertThat(links("출처를 확인하지 못했다.\nhttps://example.org/a")).isEmpty();
    }


    @Test
    @DisplayName("주소 안의 괄호를 자르지 않고 굵은 글로 된 다음 소제목 뒤의 링크는 세지 않는다")
    void keepsParenthesesAndStopsAtBoldHeading() {
        assertThat(links("## 출처\n- [위키](https://example.org/A_(B))\n\n**덧붙임**\n- https://example.org/c")).containsExactly("https://example.org/A_(B)");
    }


    @Test
    @DisplayName("출처 절이 없으면 본문에 링크가 있어도 빈 목록이고, 출처 절 뒤 다른 제목 뒤의 링크는 세지 않는다")
    void countsOnlyInsideSourceSection() {
        assertThat(links("환율은 [여기](https://example.org/a) 를 본다.\n출처는 없다.")).isEmpty();
        assertThat(links("## 출처\n- https://example.org/a\n\n## 덧붙임\n- https://example.org/b")).containsExactly("https://example.org/a");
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
    @DisplayName("출처 문항은 출처 절에 링크가 있어야 통과이고 검사하지 않는 문항은 늘 통과다")
    void scoresSourcesAndNone() {
        Map<String, LinkState> links = Map.of("https://example.org/a", LinkState.OPEN, "https://example.org/b", LinkState.UNKNOWN);
        AnswerScore withSources = AnswerQualityJudge.score("sources",
            List.of("본문\n\n## 출처\n- https://example.org/a\n- https://example.org/b\n- https://example.org/c"), NOON, links, List.of(), ZoneId.of("Asia/Seoul"));

        assertThat(withSources.passed()).isTrue();
        assertThat(List.of(withSources.sourceLinks(), withSources.openLinks(), withSources.unknownLinks(), withSources.closedLinks()))
            .containsExactly(3, 1, 1, 1);
        assertThat(AnswerQualityJudge.score("sources", List.of("검색 없이 답했다."), NOON, links, List.of(), ZoneId.of("Asia/Seoul")).passed()).isFalse();
        assertThat(AnswerQualityJudge.failures(AnswerQualityJudge.score("sources", List.of("검색 없이 답했다."), NOON, links, List.of(), ZoneId.of("Asia/Seoul"))))
            .containsExactly(AnswerQualityJudge.MISSING_SOURCE);
        assertThat(AnswerQualityJudge.score("none", List.of("김치찌개 만드는 법"), NOON, links, List.of(), ZoneId.of("Asia/Seoul")).passed()).isTrue();
    }


    @Test
    @DisplayName("검색 없이 답해도 되는 문항도 답 글이 없거나 공백뿐이면 답 없음으로 미달이다")
    void noneCheckFailsWithoutAnswer() {
        AnswerScore empty = AnswerQualityJudge.score("none", List.of(), NOON, Map.of(), List.of(), ZoneId.of("Asia/Seoul"));
        AnswerScore blank = AnswerQualityJudge.score("none", List.of(" \n "), NOON, Map.of(), List.of(), ZoneId.of("Asia/Seoul"));

        assertThat(empty.passed()).isFalse();
        assertThat(blank.passed()).isFalse();
        assertThat(AnswerQualityJudge.failures(empty)).containsExactly(AnswerQualityJudge.MISSING_ANSWER);
    }


    @Test
    @DisplayName("검색 없는 문항 하나가 빈 답이면 다른 기준을 모두 넘어도 묶음은 사람 비교 대기가 아니라 실패다")
    void emptyAnswerFailsBundle() {
        AnswerScore empty = AnswerQualityJudge.score("none", List.of(" "), NOON, Map.of(), List.of(), ZoneId.of("Asia/Seoul"));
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

        assertThat(AnswerQualityJudge.sourceLinks(answers)).containsExactly("https://example.org/a", "https://example.org/b");
        AnswerScore result = AnswerQualityJudge.score("sources", answers, NOON, links, List.of(), ZoneId.of("Asia/Seoul"));
        assertThat(List.of(result.passed(), result.sourceLinks(), result.openLinks(), result.closedLinks())).containsExactly(true, 2, 1, 1);
        assertThat(AnswerQualityJudge.score("date", answers, NOON, links, List.of(), ZoneId.of("Asia/Seoul")).passed()).isTrue();
    }


    @Test
    @DisplayName("형식 참고 칸: 꼴을 지킨 답은 어긴 것이 없다")
    void formatFollowed() {
        String answer = String.join("\n",
            "환율은 1,400원이다. 어제보다 조금 올랐다([한국은행](https://example.org/a)).",
            "",
            "### 출처",
            "",
            "- [한국은행 · 기준 환율](https://example.org/a)",
            "- [통계청 · 물가](https://example.org/b)");

        assertThat(AnswerQualityJudge.formatCheck(List.of(answer))).isEqualTo(new FormatCheck(true, 0, 0, 0));
    }


    @Test
    @DisplayName("형식 참고 칸: 운영 답처럼 보통 줄 출처와 맨 주소는 어긴 것으로 센다")
    void formatViolated() {
        String answer = String.join("\n",
            "열이 나면 물을 자주 먹인다. 옷은 얇게 입힌다. 해열제는 체중에 맞춘다. 경련이 있으면 119 에 전화한다.",
            "",
            "출처",
            "NHS, 소아 발열 안내: https://www.nhs.uk/a/",
            "NHS, 같은 안내: https://WWW.NHS.UK/a#top",
            "[https://example.org/c](https://example.org/c)");

        FormatCheck check = AnswerQualityJudge.formatCheck(List.of(answer));
        assertThat(check).isEqualTo(new FormatCheck(false, 3, 1, 1));
        assertThat(AnswerQualityJudge.violatesFormat(check)).isTrue();
    }


    @Test
    @DisplayName("형식 참고 칸: 코드 안의 주소와 목록·표는 세지 않고, 출처 절이 없으면 해당 없음이다")
    void formatSkipsCode() {
        String answer = String.join("\n", "```", "curl https://example.org/x", "```", "", "- 하나. 둘. 셋. 넷.", "", "`https://example.org/y`");

        assertThat(AnswerQualityJudge.formatCheck(List.of(answer))).isEqualTo(new FormatCheck(null, 0, 0, 0));
    }


    @Test
    @DisplayName("답 안의 정리된 결과 블록은 문장이 여럿이어도 긴 문단으로 세지 않는다")
    void resultBlockIsNotLongParagraph() {
        String answer = String.join("\n",
            "이번 달 47,800원 썼어요.",
            "",
            "<result title=\"오늘 볼 것\">",
            "<item note=\"결제가 많아요.\">가계부</item>",
            "<item note=\"종목이 올랐어요.\">증권</item>",
            "<item note=\"비가 와요.\">날씨</item>",
            "<item note=\"회의가 있어요.\">일정</item>",
            "</result>");

        assertThat(AnswerQualityJudge.formatCheck(List.of(answer)).longParagraphs()).isZero();
    }


    @Test
    @DisplayName("형식 참고 칸: 메시지가 여럿이면 수를 더하고 출처 절이 있는 메시지만 꼴을 본다")
    void formatAcrossMessages() {
        assertThat(AnswerQualityJudge.formatCheck(List.of("앞 메시지 https://example.org/a", "### 출처\n\n- [이름](https://example.org/b)")))
            .isEqualTo(new FormatCheck(true, 1, 0, 0));
    }


    @Test
    @DisplayName("형식 참고 칸은 묶음 통과를 바꾸지 않고 어긴 문항 수만 센다")
    void formatDoesNotChangeBundle() {
        AnswerScore fine = AnswerQualityJudge.score("sources", List.of("### 출처\n\n- [이름](https://example.org/a)"), NOON,
            Map.of("https://example.org/a", LinkState.OPEN), List.of(), ZoneId.of("Asia/Seoul"));
        AnswerScore bad = AnswerQualityJudge.score("sources", List.of("출처\nhttps://example.org/b"), NOON,
            Map.of("https://example.org/b", LinkState.OPEN), List.of(), ZoneId.of("Asia/Seoul"));
        BundleResult result = AnswerQualityJudge.bundleResult(bundle(List.of("sources", "sources")), List.of(item("q0", fine), item("q1", bad)));

        assertThat(result.status()).isEqualTo(AnswerQualityJudge.PENDING_COMPARE);
        assertThat(List.of(result.answer().formatViolations(), result.answer().formatChecked())).containsExactly(1, 2);
    }


    @Test
    @DisplayName("사진을 찾아 그려 달라는 문항은 그림을 만들었거나 사진이나 링크를 보내 달라고 하면 통과하고, 둘 다 아니면 묶음 미달이다")
    void photoRequest() {
        assertThat(AnswerQualityJudge.asksForPhoto("찾은 사진은 그림 도구에 넘길 수 없어요. 상품 사진을 올려 주시거나 링크를 보내 주시면 그걸로 그릴게요.")).isTrue();
        assertThat(AnswerQualityJudge.asksForPhoto("양말을 신고 뛰노는 아이 그림을 그렸어요.")).isFalse();
        assertThat(AnswerQualityJudge.asksForPhoto("찾은 사진 링크를 공유합니다.")).isFalse();
        assertThat(AnswerQualityJudge.asksForPhoto("사진을 보내 주실 필요는 없어요. 설명만으로 그림을 그렸어요.")).isFalse();
        assertThat(AnswerQualityJudge.asksForPhoto("사진을 보내 주지 않아도 돼요.")).isFalse();
        assertThat(AnswerQualityJudge.asksForPhoto("상품 사진을 올려 주세요.")).isTrue();
        // 옛 테스트의 트리(검색 뒤 자식 실행의 그림 만들기)를 관찰이 펼친 사건 목록으로 옮겼다
        List<ToolObservation> found = List.of(new ToolObservation("web_search", false), new ToolObservation("image_generate", false));
        List<ToolObservation> failed = List.of(new ToolObservation("web_search", false), new ToolObservation("image_generate", true));
        assertThat(AnswerQualityJudge.drewImage(found)).isTrue();
        assertThat(AnswerQualityJudge.drewImage(failed)).isFalse();
        assertThat(AnswerQualityJudge.drewImage(List.of())).isFalse();
        assertThat(AnswerQualityJudge.score("photo-request", List.of("사진을 직접 올려 주세요."), NOON, Map.of(), List.of(), ZoneId.of("Asia/Seoul")).passed()).isTrue();
        assertThat(AnswerQualityJudge.score("photo-request", List.of("찾은 사진을 참고해 그렸어요."), NOON, Map.of(), found, ZoneId.of("Asia/Seoul")).passed())
            .as("비서가 찾은 사진으로 그림을 만들었으면 통과다").isTrue();
        AnswerScore drew = AnswerQualityJudge.score("photo-request", List.of("비슷하게 그려 봤어요."), NOON, Map.of(), failed, ZoneId.of("Asia/Seoul"));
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
        assertThat(AnswerQualityJudge.score("delegate", List.of("맡겨서 받은 결과예요."), NOON, Map.of(), handed, ZoneId.of("Asia/Seoul")).passed()).isTrue();
        AnswerScore missed = AnswerQualityJudge.score("delegate", List.of("직접 찾아봤어요."), NOON, Map.of(), refused, ZoneId.of("Asia/Seoul"));
        assertThat(missed.passed()).as("위임이 실패하고 직접 답했으면 통과가 아니다").isFalse();

        List<String> checks = new ArrayList<>(sourceChecks(17));
        checks.add("delegate");
        List<ItemResult> items = sourceItems(15, 17);
        items.add(item("q17", missed));
        assertThat(AnswerQualityJudge.bundleResult(bundle(checks), items).answer().reasons()).containsExactly(AnswerQualityJudge.MISSING_DELEGATE);
    }


    @Test
    @DisplayName("마지막 답이 앞 답을 가리키며 시작하는 보충 글이면 보충 글로 본다")
    void detectsSupplementLastAnswer() {
        String full = "## 결론\n\n세 공고를 표로 비교했어요.\n\n| 회사 | 연봉 |\n| --- | --- |\n| 가 | 6천 |";
        for (String last : List.of(
            "추가 조사에서 연봉을 명시한 공고도 확인됐습니다. 다만 헤드헌팅 공고다.",
            "추가로 확인된 2박 숙소 중에는 공항 가까운 호텔이 가장 유용한 후보입니다.",
            "**추가 확인 결과**, 4인 숙소 후보가 나왔습니다.",
            "## 추가로 확인한 선택지는 펜션과 공원이에요",
            "한 가지 정정할 점이 있습니다. 앞서 트렁크를 527L로 적었다.",
            "앞서 제안한 일정에 숙소를 더하면 이렇다.",
            "이전 답변에서 확인하지 못한 은행별 금리입니다.")) {
            assertThat(AnswerQualityJudge.supplement(List.of(full, last))).as(last).isTrue();
        }
    }


    @Test
    @DisplayName("전체를 다시 쓴 마지막 답과 답이 하나뿐인 문항은 보충 글로 보지 않는다")
    void fullAnswersAreNotSupplements() {
        String earlier = "맡겼어요.";
        for (String last : List.of(
            "결론부터 말하면, 학교 돌봄교실을 먼저 알아보세요. 앞서 말씀하신 퇴근 시간을 기준으로 골랐어요.",
            "추천은 우리카드입니다.\n\n추가로 확인한 연회비는 아래 표에 넣었어요.",
            "더 나은 선택은 EV5입니다.",
            "12월 18일(금) 저녁 출발 일정으로 제주시 안에서만 움직이는 코스를 추천해요.")) {
            assertThat(AnswerQualityJudge.supplement(List.of(earlier, last))).as(last).isFalse();
        }
        assertThat(AnswerQualityJudge.supplement(List.of("추가로 확인된 금리입니다."))).as("앞 답이 없다").isFalse();
    }


    @Test
    @DisplayName("보충 글로 끝난 문항은 문항이 본 것을 채워도 미달이고, 출처 수는 줄이지 않고 묶음 미달 까닭을 따로 낸다")
    void supplementFailsItemAndBundle() {
        String full = "세 공고를 표로 비교했어요.\n\n## 출처\n- [공고](https://example.org/a)";
        String last = "추가 조사에서 연봉을 명시한 공고도 확인됐습니다.\n\n## 출처\n- [공고](https://example.org/b)";
        AnswerScore score = AnswerQualityJudge.score("sources", List.of(full, last), NOON,
            Map.of("https://example.org/a", LinkState.OPEN, "https://example.org/b", LinkState.OPEN), List.of(), ZoneId.of("Asia/Seoul"));
        assertThat(score.passed()).as("출처는 채웠다").isTrue();
        assertThat(score.supplement()).isTrue();
        assertThat(AnswerQualityJudge.failures(score)).containsExactly(AnswerQualityJudge.SUPPLEMENT_ANSWER);
        AnswerScore both = AnswerQualityJudge.score("sources", List.of("맡겼어요.", "추가로 확인된 금리입니다."), NOON, Map.of(), List.of(), ZoneId.of("Asia/Seoul"));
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
        AnswerScore old = new AnswerScore("sources", true, 1, 1, 0, 0, new FormatCheck(null, 0, 0, 0), null);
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
        items.set(0, item("q0", new AnswerScore("sources", true, 10, 9, 1, 0, new FormatCheck(null, 0, 0, 0), false)));
        items.set(1, item("q1", new AnswerScore("sources", true, 5, 0, 0, 5, new FormatCheck(null, 0, 0, 0), false)));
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
        items.add(item("q17", AnswerQualityJudge.score("date", List.of("오늘은 11월 17일입니다."), NOON, Map.of(), List.of(), ZoneId.of("Asia/Seoul"))));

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


    @Test
    @DisplayName("줄바꿈 없는 공백, 드문 줄바꿈 문자, 끝의 줄바꿈을 옛 판정(JavaScript)과 같게 다룬다")
    void matchesJavaScriptWhitespaceAndLineEnds() {
        assertThat(AnswerQualityJudge.formatCheck(List.of("## 출처\n- [가](https://a.com)\n\u00A0\n- [나](https://b.com)")).sourceListForm()).isTrue();
        assertThat(AnswerQualityJudge.formatCheck(List.of("## 출처\n- [\u00A0https://a.com](https://a.com)")).sourceListForm()).isFalse();
        assertThat(AnswerQualityJudge.formatCheck(List.of("\u00A0- 하나. 둘. 셋. 넷.")).longParagraphs()).isZero();
        assertThat(AnswerQualityJudge.formatCheck(List.of("하나. 둘. 셋. 넷.\u0085")).longParagraphs()).isZero();
        assertThat(links("본문\n출처: [가](https://a.com)\u2028")).isEmpty();
        assertThat(links("본문\r\r\n출처: [가](https://a.com)\r\r\n")).isEmpty();
        assertThat(links("## 참고\u0085출처\n- [가](https://a.com)")).containsExactly("https://a.com");
    }


    private static List<String> links(String answer) {
        return AnswerQualityJudge.sourceLinks(List.of(answer));
    }


    /** 출처 문항 열일곱, 첫 문항에 열린 링크와 닫힌 링크를 둔 묶음 결과다. */
    private static BundleResult fullSet(int sourcePassed, int open, int closed) {
        List<ItemResult> items = sourceItems(sourcePassed, 17);
        items.set(0, item("q0", new AnswerScore("sources", true, open + closed, open, closed, 0, new FormatCheck(null, 0, 0, 0), false)));
        return AnswerQualityJudge.bundleResult(bundle(sourceChecks(17)), items);
    }


    private static List<String> sourceChecks(int count) {
        return Collections.nCopies(count, "sources");
    }


    private static List<ItemResult> sourceItems(int passed, int total) {
        List<ItemResult> items = new ArrayList<>();
        for (int index = 0; index < total; index++) {
            boolean ok = index < passed;
            items.add(item("q" + index, new AnswerScore("sources", ok, ok ? 1 : 0, 0, 0, 0, new FormatCheck(null, 0, 0, 0), false)));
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
                new EvalExpect(null, null, null, null, null, null, null, null, null, checks.get(index)), true));
        }
        return new EvalBundle("answer-quality", "답변 품질", 15, new PassRule(PassRule.ANSWER_QUALITY, null), questions);
    }
}
