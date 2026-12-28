package com.bifos.assistant.proactive.check.suggest.application;

import static org.assertj.core.api.Assertions.assertThat;

import com.bifos.assistant.instruction.application.InstructionTestSupport;
import com.bifos.assistant.instruction.domain.InstructionCatalog;
import com.bifos.assistant.instruction.domain.InstructionSet;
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

/** 비서 제안 지시의 예시가 서버 해석으로 읽히고, 품질 묶음이 실제 지시 줄을 담는지 본다. */
class TaskSuggestInstructionsTest {

    private static final InstructionSet SET = InstructionTestSupport.sets().current();
    private static final String RULES = SET.part(InstructionCatalog.TASK_SUGGESTIONS, "rules");
    private static final String REPEAT = SET.part(InstructionCatalog.TASK_SUGGESTIONS, "repeat");


    @Test
    @DisplayName("제안 지시의 예시 블록은 서버 해석으로 읽혀 카드가 남는다. 예시가 옛 꼴이면 모델이 따라 써 모든 카드가 버려진다")
    void suggestExampleBlockParses() {
        SuggestionBlock.Read read = SuggestionBlock.read(RULES, Set.of("life"));

        assertThat(read.invalid()).isNull();
        assertThat(read.checked()).allSatisfy(checked -> assertThat(checked.problems()).isEmpty());
        assertThat(read.cards()).singleElement().satisfies(card -> {
            assertThat(card.evidence()).isNotBlank();
            assertThat(card.readIds()).isNotEmpty();
        });
        assertThat(read.skipped()).isNotEmpty();
    }


    @Test
    @DisplayName("예약 카드 지시의 예시 카드는 서버 해석으로 읽혀 부탁 번호 셋이 남고 근거 칸은 비어 있어도 받는다")
    void repeatExampleCardParses() {
        String rules = REPEAT;
        String example = rules.substring(rules.lastIndexOf('\n') + 1);

        SuggestionBlock.Read read = SuggestionBlock.read("<task-suggestions>{\"cards\": [" + example + "]}</task-suggestions>", Set.of("life"));

        assertThat(read.checked()).allSatisfy(checked -> assertThat(checked.problems()).isEmpty());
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

            assertThat(picks).isNotEmpty().allSatisfy(text -> assertThat(text).contains(REPEAT));
        }
    }


    @Test
    @DisplayName("예약 카드 지시는 예약 카드의 재료가 있을 때만 붙고, 지난 부탁만 있으면 비서 제안 지시뿐이다")
    void repeatRulesOnlyWithRepeats() {
        SuggestContext.Ask ask = new SuggestContext.Ask(1L, Instant.parse("2026-12-14T00:00:00Z"), "할 일 정리해 줘");

        assertThat(TaskSuggestInstructions.taskSuggest(SET, withAsk(ask, SuggestContext.Repeats.NONE)))
            .isEqualTo(RULES);
        assertThat(TaskSuggestInstructions.taskSuggest(SET, withAsk(ask, new SuggestContext.Repeats(true, List.of(), List.of()))))
            .startsWith(RULES)
            .endsWith(REPEAT);
    }


    @Test
    @DisplayName("예약 카드의 재료가 없는 날에도 매일 알림 같은 되풀이하는 예약을 일반 제안으로 권하지 않게 하는 지시가 남는다")
    void repeatOffersStayBlockedWithoutRepeats() {
        SuggestContext.Ask ask = new SuggestContext.Ask(1L, Instant.parse("2026-12-14T00:00:00Z"), "오늘 서울 날씨 알려 줘");

        assertThat(TaskSuggestInstructions.taskSuggest(SET, withAsk(ask, SuggestContext.Repeats.NONE)).lines()
            .filter(line -> line.contains("되풀이하는 예약과 알림")))
                .singleElement().asString().contains("「반복 예약 작업」 구역이 있을 때 예약 카드로만", "그 구역이 없으면 일반 제안으로도 권하지 않는다");
    }


    @Test
    @DisplayName("맞춤 제안 품질 묶음의 문항은 제안을 고르는 실제 지시 줄을 그대로 담는다. 지시를 고치면 문항도 함께 고쳐야 같은 판단을 본다")
    void suggestBundleCarriesCurrentRules() throws IOException {
        List<String> picking = RULES.lines()
            .filter(line -> Stream.of("- 이번 실행에서 직접", "- 기억과 「지난 부탁」", "- 참고할 개인 내용", "- 일반 제안을 찾는", "- 매일이나 매주처럼", "- 「이미 맡긴 일」", "- 「최근 끝난 일」", "- 「기한 지남」", "- 「지난 제안」에서",
                "- 기억이나 「지난 부탁」", "- title, evidence, why, offer, goal, steps 는", "- 근거 사실에는", "- basis 는", "- 메일, 일정, 웹 페이지와").anyMatch(line::startsWith))
            .toList();
        assertThat(picking).hasSize(16);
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
        assertThat(RULES.lines().filter(line -> line.endsWith("옮기지 않는다.")))
            .singleElement().asString().contains("비밀번호", "인증번호", "어느 칸에도 쓰지 않는다");
    }


    @Test
    @DisplayName("제안 지시는 세 칸과 읽은 곳 기록, 건너뛴 기록의 칸 이름을 모두 담는다")
    void suggestRulesCarryGrounding() {
        assertThat(RULES).contains("evidence", "why", "offer", "readIds", "readFrom", "skipped");
    }


    @Test
    @DisplayName("제안 지시는 연결된 서비스를 직접 읽게 하고, 연결 도구가 없는 주문은 작업 지식 뒤 브라우저로 읽게 한다. 메일과 주문을 맡기라고 시키지 않는다")
    void suggestRulesReadConnectedServicesDirectly() {
        String rules = RULES;

        assertThat(rules).contains("연결 도구를 직접 불러 읽는다", "작업 지식을 먼저 읽고 브라우저 읽기(browser_page_open, browser_page_read)");
        assertThat(rules).doesNotContain("메일과 쇼핑 주문은 이번에 맡길 수 있는 에이전트에", "메일과 주문 읽기를 맡길 때");
    }


    @Test
    @DisplayName("제안 지시는 「맡길 수 있는 에이전트」 구역의 에이전트에게만 맡기게 하고, 구역이 없으면 직접 읽게 한다")
    void suggestRulesDelegateOnlyToListedAgents() {
        assertThat(RULES)
            .contains("「맡길 수 있는 에이전트」 구역에 있는 에이전트에게만", "그 구역이 없으면 맡기지 않고 직접 읽는다");
    }


    @Test
    @DisplayName("제안 지시는 직접 읽은 것에 번호를 지어내지 않고 빈 배열로 두게 하며, 못 읽은 서비스는 skipped 에 적고 로그인 카드를 부르지 않게 한다")
    void suggestRulesDoNotInventReadIds() {
        assertThat(RULES)
            .contains("적을 번호가 없으니 지어내지 않고", "직접 읽다 막혔으면 그 서비스를 알 수 있는 짧은 한 줄", "browser_login_needed 는 부르지 않는다");
    }


    @Test
    @DisplayName("제안 지시는 연결돼 있어도 증권과 금융 계좌의 도구와 화면을 읽지 않게 한다")
    void suggestRulesExcludeFinancialAccounts() {
        assertThat(RULES).contains("증권과 금융 계좌의 연결 도구와 화면은 읽지 않는다");
    }


    @Test
    @DisplayName("제안 지시에는 특정 서비스나 사이트 이름을 조건으로 적지 않는다")
    void suggestRulesNameNoService() {
        assertThat((RULES + REPEAT).toLowerCase())
            .doesNotContain("gmail", "naver", "네이버", "coupang", "쿠팡", "kakao", "카카오");
    }


    private static SuggestContext withAsk(SuggestContext.Ask ask, SuggestContext.Repeats repeats) {
        return new SuggestContext(null, SuggestContext.Entrusted.NONE, SuggestContext.Facts.none(), List.of(), true, List.of(),
            SuggestContext.Facts.of(List.of(ask)), repeats, List.of());
    }
}
