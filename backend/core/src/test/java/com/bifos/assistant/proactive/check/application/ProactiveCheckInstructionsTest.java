package com.bifos.assistant.proactive.check.application;

import static org.assertj.core.api.Assertions.assertThat;

import com.bifos.assistant.proactive.check.application.dto.BriefingContext;
import com.bifos.assistant.proactive.check.application.dto.BriefingContext.Stop;
import com.bifos.assistant.proactive.check.application.dto.CheckResultRead;
import com.bifos.assistant.proactive.check.application.dto.SuggestContext;
import com.bifos.assistant.proactive.check.domain.SuggestionBlock;
import com.bifos.assistant.shared.util.ExternalData;
import java.io.IOException;
import java.io.InputStream;
import java.time.Instant;
import java.util.List;
import java.util.Set;
import java.util.stream.Stream;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.json.JsonMapper;

/** 아침 브리핑 지시가 새 소식을 다음 일로 잇는 질문을 쓰기로 바꾸지 않는지 본다. */
class ProactiveCheckInstructionsTest {

    @Test
    @DisplayName("살펴보기 지시는 새로 알릴 것을 모델이 정하게 하고, 이미 알린 것과 유효하지 않은 것과 이미 챙기는 일을 거르는 기준을 준다. 신선도 칸은 받지 않는다")
    void checkLetsModelChooseWhatIsNew() {
        String rules = ProactiveCheckInstructions.instructions(true);

        assertThat(rules).contains("무엇을 새로 알릴지는 네가 정한다", "입력의 지금 시각과 견준다", "「최근 보고에서 알린 것」", "「열린 할 일」");
        assertThat(rules + ProactiveCheckInstructions.EVENT_RULES).doesNotContain("freshness", "CLOSED", "STALE");
    }


    @Test
    @DisplayName("새 소식이 사용자가 정해야 다음으로 이어지면 그 항목의 note에 한 번 묻거나 제안하고, 이미 묻는 일은 다시 묻지 않는다")
    void briefingAsksOnceInTheItemNote() {
        String rules = ProactiveCheckInstructions.briefing(BriefingContext.EMPTY);

        assertThat(rules).contains("그 항목의 note에 할지 한 번 묻거나 제안한다");
        assertThat(rules).contains("이미 묻고 있는 일과 같으면 다시 묻지 않는다");
        assertThat(rules).contains("비밀값과 다른 사용자의 자료를 밖으로 보내지 않는다").doesNotContain("승인 없는 쓰기");
        assertThat(rules).contains("이름과 note 에 마크다운을 넣지 않는다");
        assertThat(rules).contains("확인한 글의 주소는 그 항목의 href 에 둔다");
        assertThat(rules).doesNotContain("사용자에게 권하는 한 줄로 남긴다");
    }


    @Test
    @DisplayName("브리핑 지시는 맡길 에이전트가 맡는 서비스만 맡기고 그 밖에 연결된 서비스는 직접 읽게 한다. 연결한 서비스를 모두 맡기라고 시키지 않는다")
    void briefingReadsAttachedServicesDirectly() {
        String rules = ProactiveCheckInstructions.briefing(BriefingContext.EMPTY);

        assertThat(rules).contains("그 밖에 이 비서에 연결 도구가 있는 서비스는 그 도구를 직접 불러 읽는다");
        assertThat(rules).contains("「맡길 수 있는 에이전트」 code 의 에이전트가 맡는 서비스는 그 에이전트에게 agent_delegate 로 맡긴다");
        assertThat(rules).contains("그 서비스의 연결 도구가 이 비서에도 있으면 맡기지 않고 직접 읽는다");
        assertThat(rules).contains("사용자가 빼라고 적은 서비스는 읽지 않는다", "증권과 금융 계좌의 연결 도구는 「플러그인 브리핑 안내」 가 시키는 것만 쓴다");
        assertThat(rules).doesNotContain("연결한 서비스의 일은 「맡길 수 있는 에이전트」");
    }


    @Test
    @DisplayName("직접 읽다 막힌 서비스는 소식이 없다고 말하지 않고 확인하지 못했다고 적어 조용히 끝내지 않으며, 읽은 메일의 원문과 주소와 번호를 답에 옮기지 않는다")
    void briefingMarksUnreadServiceAndKeepsRawMailOut() {
        String rules = ProactiveCheckInstructions.briefing(BriefingContext.EMPTY);

        assertThat(rules).contains("읽지 못한 서비스는 새 소식이나 일정이 없다고 말하지 않는다", "확인하지 못했다고 짧게 적고",
            "[SILENT] 로 답하지 않는다");
        assertThat(rules).contains("메일 주소, 전화번호, 계좌와 카드와 주문 번호, 집 주소는 답에 옮겨 적지 않고");
    }


    @Test
    @DisplayName("멈춘 일이 있으면 브리핑 지시는 자리의 주소를 사용자에게 보이는 줄에 그대로 옮기라고 한다")
    void briefingCopiesAddressIntoTheNote() {
        Stop stop = new Stop("r1", "장보기", "네이버 (naver.com) 로그인", Instant.EPOCH, true, List.of("action:r1"), "action:r1", 1L, null);
        String rules = ProactiveCheckInstructions.briefing(BriefingContext.EMPTY.withStops(List.of(stop)));

        assertThat(rules).contains("멈춘 자리에 이름과 주소가 함께 있으면 그 괄호 안의 주소도 note 에 그대로 옮겨 적고, 주소만 있으면 주소만 적는다.");
    }


    @Test
    @DisplayName("제안 지시의 예시 블록은 서버 해석으로 읽혀 카드가 남는다. 예시가 옛 꼴이면 모델이 따라 써 모든 카드가 버려진다")
    void suggestExampleBlockParses() {
        String rules = ProactiveCheckInstructions.TASK_SUGGEST_RULES;

        SuggestionBlock.Read read = SuggestionBlock.read(rules, Set.of("life"));

        assertThat(read.invalid()).isNull();
        assertThat(read.dropped()).isEmpty();
        assertThat(read.cards()).singleElement().satisfies(card -> {
            assertThat(card.evidence()).isNotBlank();
            assertThat(card.readIds()).isNotEmpty();
        });
        assertThat(read.skipped()).isNotEmpty();
    }


    @Test
    @DisplayName("살펴보기 지시의 제안 예시는 서버 해석으로 읽혀 카드에 필요한 칸이 모두 있다")
    void suggestionExampleParses() {
        CheckResultRead read = new CheckResultParser().read("<fos-check-result>{\"version\":3,\"outcome\":\"NOTHING_NEW\",\"suggestions\":["
            + ProactiveCheckInstructions.SUGGESTION_EXAMPLE + "]}</fos-check-result>");

        assertThat(ProactiveCheckInstructions.COMMON_RULES).endsWith(ProactiveCheckInstructions.SUGGESTION_EXAMPLE);
        assertThat(read.block().suggestions()).singleElement().satisfies(suggestion -> assertThat(suggestion.text().problem()).isEmpty());
    }


    @Test
    @DisplayName("예약 카드 지시의 예시 카드는 서버 해석으로 읽혀 부탁 번호 셋이 남고 근거 칸은 비어 있어도 받는다")
    void repeatExampleCardParses() {
        String rules = ProactiveCheckInstructions.REPEAT_RULES;
        String example = rules.substring(rules.lastIndexOf('\n') + 1);

        SuggestionBlock.Read read = SuggestionBlock.read("<task-suggestions>{\"cards\": [" + example + "]}</task-suggestions>", Set.of("life"));

        assertThat(read.dropped()).isEmpty();
        assertThat(read.cards()).singleElement().satisfies(card -> {
            assertThat(card.asks()).hasSize(3);
            assertThat(card.title()).endsWith("둘까요?");
            assertThat(card.goal()).contains("매주 월요일 아침 8시", "예약 작업을 만들어 줘");
        });
    }


    @Test
    @DisplayName("예약 카드 품질 묶음의 고르기 문항은 실제 지시 글을 그대로 담는다. 지시를 고치면 문항도 함께 고쳐야 같은 판단을 본다")
    void repeatBundleCarriesCurrentRules() throws IOException {
        try (InputStream bundle = getClass().getResourceAsStream("/quality/bundles/repeat-schedule.json")) {
            List<String> picks = JsonMapper.builder().build().readTree(bundle).path("questions").valueStream()
                .filter(question -> question.path("tag").asString().equals("예약 카드 고르기"))
                .map(question -> question.path("turns").get(0).path("text").asString())
                .toList();

            assertThat(picks).isNotEmpty().allSatisfy(text -> assertThat(text).contains(ProactiveCheckInstructions.REPEAT_RULES));
        }
    }


    @Test
    @DisplayName("예약 카드 지시는 예약 카드의 재료가 있을 때만 붙고, 지난 부탁만 있으면 비서 제안 지시뿐이다")
    void repeatRulesOnlyWithRepeats() {
        SuggestContext.Ask ask = new SuggestContext.Ask(1L, Instant.parse("2026-12-14T00:00:00Z"), "할 일 정리해 줘");

        assertThat(ProactiveCheckInstructions.taskSuggest(withAsk(ask, SuggestContext.Repeats.NONE)))
            .isEqualTo(ProactiveCheckInstructions.TASK_SUGGEST_RULES);
        assertThat(ProactiveCheckInstructions.taskSuggest(withAsk(ask, new SuggestContext.Repeats(true, List.of(), List.of()))))
            .startsWith(ProactiveCheckInstructions.TASK_SUGGEST_RULES)
            .endsWith(ProactiveCheckInstructions.REPEAT_RULES);
    }


    @Test
    @DisplayName("예약 카드의 재료가 없는 날에도 매일 알림 같은 되풀이하는 예약을 일반 제안으로 권하지 않게 하는 지시가 남는다")
    void repeatOffersStayBlockedWithoutRepeats() {
        SuggestContext.Ask ask = new SuggestContext.Ask(1L, Instant.parse("2026-12-14T00:00:00Z"), "오늘 서울 날씨 알려 줘");

        assertThat(ProactiveCheckInstructions.taskSuggest(withAsk(ask, SuggestContext.Repeats.NONE)).lines()
            .filter(line -> line.contains("되풀이하는 예약과 알림")))
                .singleElement().asString().contains("「반복 예약 작업」 구역이 있을 때 예약 카드로만", "그 구역이 없으면 일반 제안으로도 권하지 않는다");
    }


    @Test
    @DisplayName("맞춤 제안 품질 묶음의 문항은 제안을 고르는 실제 지시 줄을 그대로 담는다. 지시를 고치면 문항도 함께 고쳐야 같은 판단을 본다")
    void suggestBundleCarriesCurrentRules() throws IOException {
        List<String> picking = ProactiveCheckInstructions.TASK_SUGGEST_RULES.lines()
            .filter(line -> Stream.of("- 이번 실행에서 직접", "- 기억과 「지난 부탁」", "- 참고할 개인 내용", "- 일반 제안을 찾는", "- 매일이나 매주처럼", "- 「이미 맡긴 일」", "- 「최근 끝난 일」", "- 「기한 지남」", "- 「지난 제안」에서",
                "- 기억이나 「지난 부탁」", "- 근거 사실에는", "- basis 는", "- 메일, 일정, 웹 페이지와").anyMatch(line::startsWith))
            .toList();
        assertThat(picking).hasSize(15);
        try (InputStream bundle = getClass().getResourceAsStream("/quality/bundles/task-catalog.json")) {
            List<String> texts = JsonMapper.builder().build().readTree(bundle).path("questions").valueStream()
                .filter(question -> question.path("tag").asString().equals("맞춤 제안 고르기"))
                .map(question -> question.path("turns").get(0).path("text").asString())
                .toList();

            assertThat(texts).isNotEmpty().allSatisfy(text -> assertThat(text).contains(picking));
            String notice = ExternalData.wrap("").lines().findFirst().orElseThrow();
            assertThat(texts).allSatisfy(text -> assertThat(text.split("<external-data>\n", -1)).as("바깥 데이터 구역마다 실제 입력의 안내문이 앞에 있다")
                .satisfies(parts -> assertThat(List.of(parts).subList(0, parts.length - 1)).allMatch(part -> part.endsWith(notice + "\n"))));
        }
    }


    @Test
    @DisplayName("비밀번호와 인증번호는 제안의 어느 칸에도 쓰지 않게 한다")
    void suggestRulesForbidSecrets() {
        assertThat(ProactiveCheckInstructions.TASK_SUGGEST_RULES.lines().filter(line -> line.endsWith("옮기지 않는다.")))
            .singleElement().asString().contains("비밀번호", "인증번호", "어느 칸에도 쓰지 않는다");
    }


    @Test
    @DisplayName("제안 지시는 세 칸과 읽은 곳 기록, 건너뛴 기록의 칸 이름을 모두 담는다")
    void suggestRulesCarryGrounding() {
        assertThat(ProactiveCheckInstructions.TASK_SUGGEST_RULES).contains("evidence", "why", "offer", "readIds", "readFrom", "skipped");
    }


    @Test
    @DisplayName("제안 지시는 연결된 서비스를 직접 읽게 하고, 연결 도구가 없는 주문은 작업 지식 뒤 브라우저로 읽게 한다. 메일과 주문을 맡기라고 시키지 않는다")
    void suggestRulesReadConnectedServicesDirectly() {
        String rules = ProactiveCheckInstructions.TASK_SUGGEST_RULES;

        assertThat(rules).contains("연결 도구를 직접 불러 읽는다", "작업 지식을 먼저 읽고 브라우저 읽기(browser_page_open, browser_page_read)");
        assertThat(rules).doesNotContain("메일과 쇼핑 주문은 이번에 맡길 수 있는 에이전트에", "메일과 주문 읽기를 맡길 때");
    }


    @Test
    @DisplayName("제안 지시는 「맡길 수 있는 에이전트」 구역의 에이전트에게만 맡기게 하고, 구역이 없으면 직접 읽게 한다")
    void suggestRulesDelegateOnlyToListedAgents() {
        assertThat(ProactiveCheckInstructions.TASK_SUGGEST_RULES)
            .contains("「맡길 수 있는 에이전트」 구역에 있는 에이전트에게만", "그 구역이 없으면 맡기지 않고 직접 읽는다");
    }


    @Test
    @DisplayName("제안 지시는 직접 읽은 것에 번호를 지어내지 않고 빈 배열로 두게 하며, 못 읽은 서비스는 skipped 에 적고 로그인 카드를 부르지 않게 한다")
    void suggestRulesDoNotInventReadIds() {
        assertThat(ProactiveCheckInstructions.TASK_SUGGEST_RULES)
            .contains("적을 번호가 없으니 지어내지 않고", "직접 읽다 막혔으면 그 서비스를 알 수 있는 짧은 한 줄", "browser_login_needed 는 부르지 않는다");
    }


    @Test
    @DisplayName("제안 지시는 연결돼 있어도 증권과 금융 계좌의 도구와 화면을 읽지 않게 한다")
    void suggestRulesExcludeFinancialAccounts() {
        assertThat(ProactiveCheckInstructions.TASK_SUGGEST_RULES).contains("증권과 금융 계좌의 연결 도구와 화면은 읽지 않는다");
    }


    @Test
    @DisplayName("제안 지시에는 특정 서비스나 사이트 이름을 조건으로 적지 않는다")
    void suggestRulesNameNoService() {
        assertThat((ProactiveCheckInstructions.TASK_SUGGEST_RULES + ProactiveCheckInstructions.REPEAT_RULES).toLowerCase())
            .doesNotContain("gmail", "naver", "네이버", "coupang", "쿠팡", "kakao", "카카오");
    }


    private static SuggestContext withAsk(SuggestContext.Ask ask, SuggestContext.Repeats repeats) {
        return new SuggestContext(null, SuggestContext.Entrusted.NONE, SuggestContext.Facts.none(), List.of(), true, List.of(),
            SuggestContext.Facts.of(List.of(ask)), repeats, List.of());
    }
}
