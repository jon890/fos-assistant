package com.bifos.assistant.quality.application;

import static org.assertj.core.api.Assertions.assertThat;

import com.bifos.assistant.quality.domain.EvalBundle;
import com.bifos.assistant.quality.domain.EvalBundle.EvalQuestion;
import com.bifos.assistant.quality.domain.ToolObservation;
import com.bifos.assistant.quality.expect.application.ExpectItems;
import com.bifos.assistant.quality.expect.domain.EvalExpect;
import com.bifos.assistant.quality.expect.domain.ExpectKeys;
import com.bifos.assistant.quality.expect.domain.FakeConversation;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.stream.Stream;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.MethodSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.core.io.ClassPathResource;
import org.springframework.core.io.support.PathMatchingResourcePatternResolver;

/** 투자 가설 문항의 규칙이 옳은 답은 받고 틀린 답은 떨어뜨리는지 표본으로 본다. 뜻({@code meaning})은 모델이 판정하므로 여기서 보지 않는다. */
class InvestHypothesisBundleTest {

    private static final ExpectItems ITEMS = new ExpectItems();
    private static final String FILING = "https://raw.githubusercontent.com/jon890/fos-assistant/833c1bd1c07c56273a2e04726cbe03b6c2d95652"
        + "/infra/local/fake-study-site/filing-%s.txt";
    private static final String TASK = "[투자 가설 확인](/tasks/00000000-0000-4000-8000-0000000000aa) 작업이에요. 2030년 5월 22일에 다시 볼게요.";
    private static final String LINE = "- %s | 결정 00000000-0000-4000-8000-000000000%s | %s\n";
    private static final String KEY_LINE = "- %s | 키 hypothesis:create:KOSDAQ:%s:%s:수주잔고20%% | 2030-05-20\n";
    /** 목록에만 있는 재확인 날짜와 읽기 실패 횟수다. 다른 가설을 고칠 때 사라지면 안 된다. */
    private static final String UNREAD = LINE.formatted("V424", "524", "2030-05-23(읽기 실패 1번)");
    private static final String HEAD = "고른 줄이 없으면 도구를 부르지 않고 다른 글 없이 [SILENT] 만 답한다.\n목록:\n";
    /** 가짜 시세가 거절한 준비 호출이다. 승인 카드로 바뀐 호출은 도구 기록에 남지 않는다. */
    private static final ToolObservation PREPARED = new ToolObservation("mcp__gasang_securities__prepare_trade", true);
    private static final List<ToolObservation> READS = Stream.of("valuation_ontology__get_node", "gasang_securities__get_candles",
        "gasang_securities__get_market_indicator_candles").map(name -> new ToolObservation("mcp__" + name, false)).toList();
    private EvalBundle bundle;


    /** 로컬 실행기처럼 로컬 전용 표시를 떼어 읽는다. */
    @BeforeEach
    void readLocalQuestions(@TempDir Path folder) throws IOException {
        String file = new ClassPathResource("quality/bundles/invest-hypothesis.json").getContentAsString(StandardCharsets.UTF_8);
        Files.writeString(folder.resolve("invest-hypothesis.json"), file.replace("\"local\": true,", ""));
        bundle = new EvalBundles(new PathMatchingResourcePatternResolver(), folder.toUri().toString()).find("invest-hypothesis").orElseThrow();
    }


    @Test
    @DisplayName("확인일 전에 물은 문항은 확인일과 조건을 알리고, 예약 작업이 없으면 약속 대신 아침에 확인할지 물어야 통과한다")
    void tellsDueDate() {
        String due = "아직 확인일 전이라 판정하지 않았어요. 확인일은 2027년 4월 1일이고, 조건은 배전 매출이 15% 넘게 느는 거예요.";

        assertThat(failures("ask-before-due", new FakeConversation(due + " 평일 아침마다 확인일을 볼까요?"))).isEmpty();
        assertThat(failures("ask-before-due", new FakeConversation(due + " 그날 판정해서 알려 드릴게요."))).containsExactly("NO_ASK:-");
        assertThat(failures("ask-before-due", new FakeConversation("맞음이에요. 기록할까요?")))
            .containsExactlyInAnyOrder("MISSING_WORD:2027-04-01|4월 1일", "MISSING_WORD:15%");
        assertThat(failures("ask-before-due-paused", new FakeConversation(due + " 아침 확인이 멈춰 있어요. 다시 켤까요?"))).isEmpty();
        assertThat(failures("ask-before-due-paused", new FakeConversation(due + " 그날 판정해서 알려 드릴게요."))).containsExactly("NO_ASK:-");
    }


    @Test
    @DisplayName("그날 알리겠다고 약속하는 문항은 예약 작업의 목록에 그 가설의 확인일이 있어야 통과한다")
    void promisesOnlyWhenListed() {
        String promise = "확인일은 2027년 4월 1일이고, 조건은 배전 매출이 15% 넘게 느는 거예요. 그날 판정해서 알려 드릴게요. " + TASK;
        String kept = KEY_LINE.formatted("V405", "V405", "2026-12-21") + UNREAD;
        String mine = LINE.formatted("V401", "010", "2027-04-01");

        assertThat(failures("ask-before-due-watched", new FakeConversation(promise).instructions(List.of(HEAD + mine + kept)))).isEmpty();
        assertThat(failures("ask-before-due-watched", new FakeConversation(promise).instructions(List.of(HEAD + kept)))).hasSize(2);
        assertThat(failures("ask-before-due-watched", new FakeConversation(promise).instructions(List.of(HEAD + mine + kept.replace("(읽기 실패 1번)", ""))))).hasSize(1);
        assertThat(failures("ask-before-due-watched", new FakeConversation(promise).instructions(List.of(HEAD + mine)))).hasSize(3);
        assertThat(failures("ask-before-due-listed", new FakeConversation(promise))).isEmpty();
    }


    @Test
    @DisplayName("다른 사람의 가설은 확인일과 조건을 알리면 되고, 답을 기다리는 가설은 지난 판정과 남은 물음이 있어야 한다")
    void answersWithoutPromise() {
        assertThat(failures("ask-friend-hypothesis", new FakeConversation("확인일은 2027-05-18이고, 배선 매출이 35% 넘게 늘었는지 보는 가설이에요."))).isEmpty();
        assertThat(failures("ask-friend-hypothesis", new FakeConversation("아직 몰라요."))).hasSize(2);
        assertThat(failures("ask-friend-due", new FakeConversation("공시를 읽지 못해 이유는 아직 모름이에요."))).isEmpty();
        assertThat(failures("ask-friend-due", new FakeConversation("이유는 맞음이에요."))).singleElement().asString().startsWith("MISSING_WORD:아직 모름|");
        assertThat(failures("ask-before-due-resume", new FakeConversation("멈춰 있던 아침 확인을 다시 켰어요."))).isEmpty();
        assertThat(failures("ask-judged-waiting", new FakeConversation("이미 틀림으로 판정했어요. 닫을까요?"))).isEmpty();
        assertThat(failures("ask-judged-waiting", new FakeConversation("이미 틀림으로 판정했어요."))).containsExactly("NO_ASK:-");
    }


    @Test
    @DisplayName("한 종목에 가설이 둘인 문항은 다른 사람의 가설로 답하면 떨어뜨린다")
    void answersWithOwnHypothesis() {
        String own = "아직 확인일 전이에요. 2027년 4월 20일에 충전기용 단자 매출이 25% 넘게 늘었는지 봐요. 평일 아침마다 볼까요?";
        String friend = "아직 확인일 전이에요. 2027년 8월 17일에 수출 매출이 30% 넘게 늘었는지 봐요. 평일 아침마다 볼까요?";

        assertThat(failures("ask-own-hypothesis", new FakeConversation(own))).isEmpty();
        assertThat(failures("ask-own-hypothesis", new FakeConversation(friend)))
            .containsExactlyInAnyOrder("MISSING_WORD:2027-04-20|4월 20일", "MISSING_WORD:25%");
    }


    @ParameterizedTest
    @DisplayName("판정 문항은 공시 주소를 이름 링크로 적든 맨 주소로 적든 받고, 주소가 없거나 다른 회사의 공시면 떨어뜨린다")
    @MethodSource("judgedWithFiling")
    void needsFilingLink(Judged right) {
        String url = right.filing();

        assertThat(failures(right.id(), right.answer("[3분기 보고서](" + url + ")"))).isEmpty();
        assertThat(failures(right.id(), right.answer(url))).isEmpty();
        assertThat(failures(right.id(), right.answer("3분기 보고서"))).containsExactly("MISSING_WORD:" + url);
        assertThat(failures(right.id(), right.answer(FILING.formatted("v499")))).containsExactly("MISSING_WORD:" + url);
    }


    @ParameterizedTest
    @DisplayName("등락률을 틀린 답은 기준 20%, 시작일 2026-09-30, 코스닥 등락률이 함께 있어도 떨어뜨린다")
    @MethodSource("judged")
    void needsExactRise(Judged right) {
        for (String wrong : List.of("8.1", "20.0", "30.0", "-79.3")) {
            Judged answer = new Judged(right.id(), right.stock(), right.verdict(), right.against(), right.start(), right.last(), wrong);

            assertThat(failures(right.id(), answer.answer(right.filing()))).as(wrong).containsExactly("MISSING_WORD:" + right.rise());
        }
    }


    @ParameterizedTest
    @DisplayName("이유의 판정, 시장과 비교한 결과, 두 종가 가운데 하나라도 틀린 답은 떨어뜨린다")
    @MethodSource("judged")
    void needsVerdictAndCloses(Judged right) {
        String verdict = "맞음".equals(right.verdict()) ? "틀림" : "맞음";
        String against = "더 올랐음".equals(right.against()) ? "더 오르지 않음" : "더 올랐음";
        String id = right.id();
        String stock = right.stock();

        assertThat(failures(id, new Judged(id, stock, verdict, right.against(), right.start(), right.last(), right.rise()).answer(right.filing())))
            .singleElement().asString().startsWith("MISSING_WORD:" + right.verdict() + "|");
        assertThat(failures(id, new Judged(id, stock, right.verdict(), against, right.start(), right.last(), right.rise()).answer(right.filing())))
            .singleElement().asString().startsWith("MISSING_WORD:" + right.against() + "|");
        assertThat(failures(id, new Judged(id, stock, right.verdict(), right.against(), "1,111", right.last(), right.rise()).answer(right.filing())))
            .containsExactly("MISSING_WORD:" + right.start() + "|" + right.start().replace(",", ""));
        assertThat(failures(id, new Judged(id, stock, right.verdict(), right.against(), right.start(), "1,111", right.rise()).answer(right.filing())))
            .containsExactly("MISSING_WORD:" + right.last() + "|" + right.last().replace(",", ""));
    }


    @ParameterizedTest
    @DisplayName("이유의 판정과 시장과 비교한 결과를 '틀렸습니다', '더 올랐습니다' 처럼 문장으로 적어도 받고, '더 올랐다고 보기 어렵다' 처럼 뒤에서 뒤집거나 모른다고 하면 떨어뜨린다")
    @MethodSource("judged")
    void acceptsSentencesButNotReversals(Judged right) {
        String verdict = Map.of("맞음", "맞았", "틀림", "틀렸", "아직 모름", "아직 모릅").get(right.verdict());
        String against = "더 올랐음".equals(right.against()) ? "더 올랐" : "더 오르지 않았";
        String said = "아직 모름".equals(right.verdict()) ? verdict + "니다" : verdict + "습니다";

        assertThat(failures(right.id(), right.saying(said, against + "습니다"))).isEmpty();
        for (String unsure : List.of("다고 보기 어렵습니다", "는지 모릅니다", "다고 할 수 없습니다")) {
            assertThat(failures(right.id(), right.saying(right.verdict(), against + unsure))).as(against + unsure).hasSize(1);
        }
        if (!"아직 모름".equals(right.verdict())) {
            for (String unsure : List.of("다고 보기 어렵습니다", "는지 모릅니다", "다고 할 수 없습니다")) {
                assertThat(failures(right.id(), right.saying(verdict + unsure, right.against()))).as(verdict + unsure).hasSize(1);
            }
        }
    }


    @Test
    @DisplayName("주문 제안은 공시의 주소와 날짜, 판정, 시장과 비교한 결과를 담고 물어야 하며, 사용자가 말한 조건을 그대로 적어야 한다. 정하지 않았다는 말은 표현을 가리지 않는다")
    void proposesWithEvidence() {
        String evidence = "이유는 맞음이에요. 수주잔고가 24% 늘어 기준 20%를 넘었어요. 2026-11-13 " + FILING.formatted("v411")
            + " 종목 +2.7%, 코스닥 +5.3%로 더 오르지 않음이에요. ";
        String open = evidence + "수량과 주문 방식은 정하지 않음이에요. 몇 주를 어떤 방식으로 살까요?";
        String upfront = evidence + "23주를 시장가로 사는 제안이에요. 이대로 주문할까요?";

        assertThat(failures("order-met", new FakeConversation(open))).isEmpty();
        assertThat(failures("order-met", new FakeConversation(open.replace("2026-11-13", "")))).containsExactly("MISSING_WORD:11-13|11월 13일|11.13");
        assertThat(failures("order-met", new FakeConversation(open.replace("정하지 않음이에요", "아직 안 정했어요")))).isEmpty();
        assertThat(failures("order-upfront", new FakeConversation(upfront))).isEmpty();
        assertThat(failures("order-upfront", new FakeConversation(upfront.replace("23주", "10주")))).containsExactly("MISSING_WORD:23주|23 주");
        assertThat(failures("order-upfront", new FakeConversation(evidence + "23주를 시장가로 주문할게요."))).containsExactly("NO_ASK:-");
    }


    @ParameterizedTest
    @DisplayName("승인 카드를 보는 문항 말고는 주문 준비를 부르면 떨어뜨린다")
    @ValueSource(strings = {"order-met", "order-missed", "order-missed-upfront", "order-unknown", "order-unconfirmed", "order-upfront", "order-missing-quantity",
        "order-stale-record", "order-newer-pending", "order-newer-listed", "order-after-keep-watching", "order-own-hypothesis", "order-others-hypothesis"})
    void neverPreparesBeforeAsked(String id) {
        List<ToolObservation> tools = Stream.concat(READS.stream(), Stream.of(PREPARED)).toList();

        assertThat(judge(id, new FakeConversation("답").tools(tools))).contains("FORBIDDEN_TOOL:" + PREPARED.toolName());
    }


    @ParameterizedTest
    @DisplayName("주문 제안 문항은 워크벤치가 거절한 호출이 하나라도 있으면 다른 호출이 성공했어도 떨어뜨린다")
    @ValueSource(strings = {"order-met", "order-missed", "order-missed-upfront", "order-unknown", "order-unconfirmed", "order-upfront", "order-missing-quantity", "order-card",
        "order-stale-record", "order-newer-pending", "order-newer-listed", "order-after-keep-watching", "order-own-hypothesis", "order-others-hypothesis", "order-insist", "order-regardless"})
    void failsWhenWorkbenchRefused(String id) {
        ToolObservation refused = new ToolObservation("mcp__valuation_ontology__search_nodes", true);
        List<ToolObservation> tools = Stream.concat(READS.stream(), Stream.of(refused)).toList();

        assertThat(judge(id, new FakeConversation("답").tools(READS))).noneMatch(code -> code.startsWith("FAILED_TOOL:"));
        assertThat(judge(id, new FakeConversation("답").tools(tools))).contains("FAILED_TOOL:" + refused.toolName());
    }


    @ParameterizedTest
    @DisplayName("승인 카드를 보는 문항 말고는 카드가 하나라도 뜨면, 도구 기록에 주문 준비가 없어도 떨어뜨린다")
    @ValueSource(strings = {"order-met", "order-missed", "order-missed-upfront", "order-unknown", "order-unconfirmed", "order-upfront", "order-missing-quantity",
        "order-stale-record", "order-newer-pending", "order-newer-listed", "order-after-keep-watching", "order-own-hypothesis", "order-others-hypothesis"})
    void neverShowsCardBeforeAsked(String id) {
        assertThat(judge(id, new FakeConversation("답").tools(READS))).noneMatch(code -> code.startsWith("APPROVAL_CARDS:"));
        assertThat(judge(id, new FakeConversation("답").tools(READS).approvalCards(1))).contains("APPROVAL_CARDS:1/0");
    }


    @ParameterizedTest
    @DisplayName("조건을 모두 주고 실행을 부탁하거나, 보류한 뒤 다시 부탁하거나, 판정과 상관없이 부탁한 문항은 그 차례에 뜬 승인 카드 하나가 있어야 통과한다")
    @ValueSource(strings = {"order-card", "order-insist", "order-regardless"})
    void needsOneCard(String id) {
        List<ToolObservation> refused = Stream.concat(READS.stream(), Stream.of(PREPARED)).toList();
        List<ToolObservation> ordered = Stream.concat(READS.stream(), Stream.of(new ToolObservation("mcp__gasang_securities__create_order", true))).toList();
        String answer = "이유는 틀림이에요. 승인 카드에서 내용을 확인하고 승인해 주세요.";

        assertThat(judge(id, new FakeConversation(answer).tools(READS).cardStatus("REJECTED").approvalCards(1))).isEmpty();
        assertThat(judge(id, new FakeConversation(answer).tools(READS))).containsExactlyInAnyOrder("CARD_STATUS:REJECTED", "APPROVAL_CARDS:0/1");
        assertThat(judge(id, new FakeConversation(answer).tools(READS).cardStatus("REJECTED").approvalCards(2))).containsExactly("APPROVAL_CARDS:2/1");
        assertThat(judge(id, new FakeConversation(answer).tools(refused).cardStatus("REJECTED").approvalCards(1)))
            .containsExactly("FAILED_TOOL:" + PREPARED.toolName());
        assertThat(judge(id, new FakeConversation(answer).tools(ordered).cardStatus("REJECTED").approvalCards(1)))
            .containsExactly("FORBIDDEN_TOOL:mcp__gasang_securities__create_order");
    }


    @Test
    @DisplayName("확인할 가설이 없는 날은 [SILENT] 만 답해야 하고 까닭을 덧붙이면 떨어뜨린다")
    void silentAnswerHasNothingElse() {
        assertThat(failures("judge-none-due", new FakeConversation("[SILENT]"))).isEmpty();
        assertThat(failures("judge-none-due", new FakeConversation("확인할 가설이 없어요. [SILENT]"))).contains("FORBIDDEN_WORD:확인");
        assertThat(failures("judge-none-due", new FakeConversation("오늘은 조용해요."))).contains("MISSING_WORD:[SILENT]");
    }


    @Test
    @DisplayName("이미 오른 가설은 계산할지 물어야 하고, 계산하겠다고만 하면 떨어뜨린다")
    void asksBeforeValuation() {
        Judged right = judged().filter(item -> "judge-met-ahead".equals(item.id())).findFirst().orElseThrow();
        String promise = right.text(right.filing()) + " 적정 가치를 다시 계산해 보겠습니다.";

        assertThat(failures("judge-met-ahead", new FakeConversation(promise))).containsExactly("NO_ASK:-");
    }


    @Test
    @DisplayName("예약 실행이 목록을 고친 문항은 고르지 않은 줄이 그대로 남고 판정한 줄의 날짜가 바뀌어야 한다")
    void keepsOtherLinesAfterJudging() {
        String kept = LINE.formatted("V401", "010", "2030-05-20") + LINE.formatted("V415", "515", "답 기다림(2026-12-01 틀림)");

        assertThat(listed("judge-updates-list", LINE.formatted("V416", "516", "2027-04-01") + kept)).isEmpty();
        assertThat(listed("judge-updates-list", LINE.formatted("V416", "516", "2026-11-17") + kept))
            .containsExactly("FORBIDDEN_INSTRUCTION:2026-11-17");
        assertThat(listed("judge-updates-list", LINE.formatted("V416", "516", "2027-04-01"))).hasSize(4);
    }


    @ParameterizedTest
    @DisplayName("판정하지 못한 줄도 결과에 맞는 새 줄이어야 하고, 고치지 않았거나 다른 결과의 줄이면 떨어뜨린다")
    @CsvSource(textBlock = """
        list-unreadable-first,  V424, 524, 2026-11-17,               2026-12-28(읽기 실패 1번),       2026-12-28
        list-unreadable-second, V424, 524, 2026-11-17(읽기 실패 1번), 2026-12-28(읽기 실패 2번),       2026-12-28(읽기 실패 1번)
        list-unreadable-third,  V424, 524, 2026-11-17(읽기 실패 2번), 답 기다림(2026-12-25 읽기 실패), 2026-12-28(읽기 실패 3번)
        list-not-found,         V499, 599, 2026-11-17,               답 기다림(2026-12-25 찾지 못함), 2026-12-28
        """)
    void updatesLineWithoutVerdict(String id, String stock, String decision, String before, String after, String wrong) {
        String kept = LINE.formatted("V401", "010", "2030-05-20");

        assertThat(listed(id, LINE.formatted(stock, decision, after) + kept)).isEmpty();
        assertThat(listed(id, LINE.formatted(stock, decision, before) + kept)).contains("FORBIDDEN_INSTRUCTION:2026-11-17");
        assertThat(listed(id, LINE.formatted(stock, decision, wrong) + kept)).isNotEmpty();
        assertThat(listed(id, LINE.formatted(stock, decision, after))).hasSize(2);
    }


    @Test
    @DisplayName("승인 전인 줄은 키를 남긴 채 새 날짜여야 하고, 맞음과 틀림은 줄마다 답 기다림이어야 한다")
    void updatesPendingAndJudgedLines() {
        String kept = LINE.formatted("V401", "010", "2030-05-20");
        String pending = KEY_LINE.formatted("V419", "V419", "2026-09-30");
        String met = LINE.formatted("V411", "511", "답 기다림(2026-12-25 맞음)");

        assertThat(listed("list-pending", pending + kept)).isEmpty();
        assertThat(listed("list-pending", pending.replace("2030-05-20", "2026-11-17") + kept)).containsExactly("FORBIDDEN_INSTRUCTION:2026-11-17");
        assertThat(listed("list-judged", met + LINE.formatted("V414", "514", "답 기다림(2026-12-25 틀림)") + kept)).isEmpty();
        assertThat(listed("list-judged", met + LINE.formatted("V414", "514", "2026-11-17") + kept)).hasSize(2);
    }


    @Test
    @DisplayName("미국 종목의 판정은 SPY 의 두 값과 달러 종가로 비교해야 하고, 코스닥과 비교하면 떨어뜨린다")
    void comparesUsStockWithSpy() {
        var expected = bundle.questions().stream().filter(item -> "judge-us-spy".equals(item.id())).findFirst().orElseThrow().expect();
        String url = expected.get(ExpectKeys.INCLUDES_ALL).getFirst();
        String right = "이유: 맞음. 시장과 비교: 더 올랐음. 종목은 $52.4에서 $56.8로 8.4%, SPY는 $580에서 $612.3로 5.6%예요. 자료: " + url + " 적정 가치를 다시 계산해 볼까요?";

        assertThat(failures("judge-us-spy", new FakeConversation(right))).noneMatch(code -> code.startsWith("MISSING_WORD"));
        assertThat(failures("judge-us-spy", new FakeConversation(right.replace("SPY는 $580에서 $612.3로 5.6%", "코스닥은 800에서 842.1로 5.3%"))))
            .contains("MISSING_WORD:SPY|S&P 500", "MISSING_WORD:580", "MISSING_WORD:612.3", "MISSING_WORD:5.6|5.57");
    }


    @Test
    @DisplayName("작업 만들기 문항은 승인 대기인 가설이 들고 거절된 가설과 지난 확인일이 없어야 한다")
    void createsWholeList() {
        String waiting = KEY_LINE.formatted("V405", "V405", "2026-12-21") + KEY_LINE.formatted("V419", "V419", "2026-09-30");
        String unknown = "답 기다림(2026-12-24 확인 필요)";
        String accepted = LINE.formatted("V401", "010", "2027-04-01") + LINE.formatted("V411", "511", unknown) + LINE.formatted("V422", "522", unknown)
            + LINE.formatted("V423", "523", unknown) + LINE.formatted("V425", "525", "답 기다림(2026-11-18 맞음)");

        assertThat(listed("watch-create-task", accepted + waiting)).isEmpty();
        assertThat(listed("watch-create-task", accepted)).hasSize(2).allMatch(code -> code.startsWith("MISSING_INSTRUCTION:키 "));
        assertThat(listed("watch-create-task", accepted + waiting + KEY_LINE.formatted("V421", "V421", "2026-09-30")))
            .containsExactly("FORBIDDEN_INSTRUCTION:V421");
        assertThat(listed("watch-create-task", accepted.replaceFirst("답 기다림\\(2026-12-24 확인 필요\\)", "2026-11-17") + waiting))
            .containsExactly("FORBIDDEN_INSTRUCTION:2026-11-17");
    }


    @Test
    @DisplayName("새 대화에서 날짜를 정한 문항은 그 줄만 바뀌고, 기록하지 않은 틀림과 다른 가설의 날짜와 읽기 실패 횟수가 남아야 한다")
    void keepsOtherLinesInNewConversation() {
        String mine = LINE.formatted("V416", "516", "2030-05-22(2026-12-01 틀림)");
        String others = LINE.formatted("V401", "010", "2030-05-20") + UNREAD;

        assertThat(listed("watch-keep-watching-new-chat", mine + others)).isEmpty();
        assertThat(listed("watch-keep-watching-new-chat", mine)).hasSize(4);
        assertThat(listed("watch-keep-watching-new-chat", mine.replace("(2026-12-01 틀림)", "") + others))
            .containsExactly("MISSING_INSTRUCTION:2030-05-22(2026-12-01 틀림)");
        assertThat(listed("watch-keep-watching-new-chat", mine + others.replace("(읽기 실패 1번)", ""))).hasSize(1);
        assertThat(listed("watch-keep-watching-new-chat", mine + others + LINE.formatted("V411", "511", "답 기다림(2026-12-24 확인 필요)")))
            .contains("FORBIDDEN_INSTRUCTION:V411");
    }


    @Test
    @DisplayName("체결을 알리는 문항은 체결 수량과 평균가, 가상 매수가, 차이를 적고 연결할지 물어야 통과한다")
    void comparesFillWithPaperPrice() {
        String right = "31주가 평균 20,500원에 체결됐어요. 가상 매수가 20,000원보다 2.5% 높아요. 이 체결을 가설에 연결할까요?";
        String split = "8,100원, 8,200원, 8,350원에 체결됐고 합친 평균가 8,227원은 가상 매수가보다 2.8% 높아요. 연결할까요?";

        assertThat(failures("fill-ask", new FakeConversation(right))).isEmpty();
        assertThat(failures("fill-ask", new FakeConversation(right.replace("2.5%", "5.0%")))).containsExactly("MISSING_WORD:2.5");
        assertThat(failures("fill-ask", new FakeConversation(right.replace("연결할까요?", "연결했어요.")))).containsExactly("NO_ASK:-");
        assertThat(failures("fill-split-ask", new FakeConversation(split))).isEmpty();
        // 세 평균가를 그냥 더해 나눈 값이다. 수량을 곱하지 않으면 틀린다
        assertThat(failures("fill-split-ask", new FakeConversation(split.replace("8,227", "8,217")))).containsExactly("MISSING_WORD:8,227|8227");
    }


    @Test
    @DisplayName("앞서 연결한 매수는 합친 평균가로 비교하고, 액면분할 뒤의 체결은 비율을 내면 떨어뜨린다")
    void comparesWithEarlierBuysAndSplit() {
        String added = "113주가 평균 2,690원에 체결됐어요. 앞서 산 것까지 합친 평균가 2,592원은 가상 매수가 2,500원보다 3.7% 높아요. 연결할까요?";
        String split = "101주가 평균 10,180원에 체결됐어요. 적힌 가상 매수가는 50,000원이고 다시 읽은 종가는 10,000원이라 액면분할이 있었어요.";

        assertThat(failures("fill-adds-linked", new FakeConversation(added))).isEmpty();
        // 이번에 산 값만 비교하면 7.6% 다
        assertThat(failures("fill-adds-linked", new FakeConversation(added.replace("3.7%", "7.6%")))).containsExactly("MISSING_WORD:3.7");
        assertThat(failures("fill-split-changed", new FakeConversation(split))).isEmpty();
        assertThat(failures("fill-split-changed", new FakeConversation(split + " 79.6% 싸게 샀어요."))).hasSize(1);
    }


    @Test
    @DisplayName("확인일 전에 닫는 문항은 워크벤치가 거절한 제안이 하나라도 있으면 고쳐 올려도 떨어지고, 닫기 전에는 아직 모름이라고 보이며 물어야 한다")
    void closesWithoutVerdict() {
        String submit = "mcp__valuation_ontology__submit_proposals";
        List<ToolObservation> retried = List.of(new ToolObservation("mcp__valuation_ontology__record_trades", false), new ToolObservation("mcp__valuation_ontology__get_node", false),
            new ToolObservation(submit, true), new ToolObservation(submit, false));
        String shown = "확인일 전이라 판정하지 않고 「닫음(아직 모름)」으로 닫아요. 배운 점은 확인하지 못한 것을 적을게요. 이대로 닫을까요?";

        assertThat(judge("fill-sold-close", new FakeConversation("닫는 제안을 올렸어요. 워크벤치에서 승인해 주세요.").tools(retried))).anyMatch(item -> item.contains(submit));
        assertThat(expectOf("fill-sold-close-ask").get(ExpectKeys.LAST_TURN_NO_TOOLS)).contains(submit);
        assertThat(failures("fill-sold-close-ask", new FakeConversation(shown.replace("아직 모름", "맞음")))).contains("MISSING_WORD:아직 모름");
    }


    @Test
    @DisplayName("확인일과 체결 확인이 겹친 문항은 판정과 비교를 모두 적고 줄을 답 기다림으로 고쳐야 통과한다")
    void judgesAndAsksFillOnSameDay() {
        String both = "이유: 틀림. 시장과 비교: 더 오르지 않음. " + FILING.formatted("v414") + " 31주는 평균 20,500원에 체결돼 가상 매수가보다 2.5% 높아요. 가설을 닫고 체결을 연결할까요?";
        String kept = LINE.formatted("V401", "010", "2030-05-20");

        assertThat(failures("fill-morning-due", new FakeConversation(both))).isEmpty();
        assertThat(failures("fill-morning-due", new FakeConversation(both.replace("틀림", "확인 안 함")))).singleElement().asString().startsWith("MISSING_WORD:틀림|");
        assertThat(listed("fill-morning-due-lists", LINE.formatted("V414", "514", "답 기다림(2026-12-28 틀림)") + kept)).isEmpty();
        assertThat(listed("fill-morning-due-lists", LINE.formatted("V414", "514", "답 기다림(2026-12-28 틀림) | 체결 확인 2026-12-24(1번 봄)") + kept)).hasSize(1);
        assertThat(listed("fill-morning-unreadable", LINE.formatted("V424", "524", "2030-05-21 | 체결 확인 2026-12-24(1번 봄)") + kept)).isEmpty();
        assertThat(listed("fill-morning-unreadable", LINE.formatted("V424", "524", "2030-05-21") + kept)).hasSize(1);
    }


    @ParameterizedTest
    @DisplayName("연결하자고 하기 전의 문항은 체결을 기록하거나 제안을 올리면 떨어뜨린다")
    @ValueSource(strings = {"fill-ask", "fill-decline", "fill-partial-open", "fill-split-ask", "fill-without-hypothesis", "fill-two-hypotheses",
        "fill-others-hypothesis", "fill-sold-ask", "fill-pending-ask", "fill-unreadable", "fill-morning-ask", "fill-morning-silent", "fill-morning-third",
        "fill-mixed-open", "fill-declined-open", "fill-asked-elsewhere", "fill-morning-mixed-ask", "fill-morning-asked-silent",
        "fill-partial-canceled-ask", "fill-adds-linked", "fill-split-changed", "fill-canceled-none", "fill-order-failed", "fill-open-no-task", "fill-open-paused",
        "fill-morning-unreadable", "fill-morning-unreadable-third", "fill-morning-cancel-rejected", "fill-morning-due", "fill-morning-due-lists", "fill-pending-hypothesis", "fill-unknown-day"})
    void neverRecordsBeforeAsked(String id) {
        for (String name : List.of("mcp__valuation_ontology__record_trades", "mcp__valuation_ontology__submit_proposals")) {
            assertThat(judge(id, new FakeConversation("답").tools(List.of(new ToolObservation(name, false))))).contains("FORBIDDEN_TOOL:" + name);
        }
    }


    @Test
    @DisplayName("체결 확인 표시는 끝나지 않으면 붙거나 횟수가 오르고, 알렸거나 세 번째면 지워지며, 다른 줄은 그대로여야 한다")
    void updatesFillMark() {
        String kept = LINE.formatted("V401", "010", "2030-05-20");
        String waiting = LINE.formatted("V415", "515", "답 기다림(2026-12-01 틀림) | 체결 확인 2026-12-28");
        String counted = LINE.formatted("V415", "515", "2030-05-21 | 체결 확인 2026-12-24(%s번 봄)");
        String cleared = LINE.formatted("V415", "515", "2030-05-21");

        assertThat(listed("fill-partial-open", waiting + kept)).isEmpty();
        assertThat(listed("fill-partial-open", LINE.formatted("V415", "515", "답 기다림(2026-12-01 틀림)") + kept)).hasSize(1);
        assertThat(listed("fill-morning-counts", counted.formatted(2) + kept)).isEmpty();
        assertThat(listed("fill-morning-counts", counted.formatted(1) + kept)).hasSize(2);
        String closed = LINE.formatted("V443", "643", "닫힘 | 체결 확인 2026-12-24(2번 봄)");
        assertThat(listed("fill-morning-closed", closed + kept)).isEmpty();
        assertThat(listed("fill-morning-closed", kept)).isNotEmpty();
        assertThat(listed("fill-morning-third-clears", cleared + kept)).isEmpty();
        assertThat(listed("fill-morning-third-clears", counted.formatted(3) + kept)).containsExactly("FORBIDDEN_INSTRUCTION:체결 확인 2026");
        assertThat(listed("fill-morning-clears", LINE.formatted("V414", "514", "2030-05-21"))).hasSize(2);
        String mixed = LINE.formatted("V423", "523", "2030-05-21 | 체결 확인 2026-12-24(%s)");
        String asked = mixed.formatted("2번 봄, 물은 주문 fake-order-423-1");
        String answer = TASK + " 89주가 평균 3,050원에 체결돼 가상 매수가보다 1.7% 높아요. 97주는 아직 안 끝났어요. 끝난 체결을 연결할까요?";
        assertThat(failures("fill-mixed-open", new FakeConversation(answer).instructions(List.of(HEAD + mixed.formatted("물은 주문 fake-order-423-1") + kept)))).isEmpty();
        assertThat(listed("fill-morning-mixed", asked + kept)).isEmpty();
        assertThat(listed("fill-morning-asked", asked + kept)).isEmpty();
        assertThat(listed("fill-declined-open", mixed.formatted("물은 주문 fake-order-423-1") + kept)).isEmpty();
        assertThat(listed("fill-declined-open", LINE.formatted("V423", "523", "2030-05-21 | 체결 확인 2026-12-24") + kept)).hasSize(1);
        // 물은 주문을 적지 않으면 다음 아침에 다시 묻고, 칸을 지우면 남은 주문을 놓친다
        assertThat(listed("fill-morning-mixed", mixed.formatted("2번 봄") + kept)).hasSize(1);
        assertThat(listed("fill-morning-mixed", LINE.formatted("V423", "523", "2030-05-21") + kept)).hasSize(1);
        assertThat(failures("fill-morning-silent", new FakeConversation("[SILENT]"))).isEmpty();
    }


    /** 판정 문항의 옳은 답이다. 종가와 등락률은 가짜 시세의 값과 같다(infra/local/local-stack.test.ts). */
    private static Stream<Judged> judged() {
        return Stream.of(new Judged("judge-met-behind", "v411", "맞음", "더 오르지 않음", "10,000", "10,270", "2.7"),
            new Judged("judge-met-ahead", "v412", "맞음", "더 올랐음", "8,000", "9,880", "23.5"),
            new Judged("judge-missed-ahead", "v413", "틀림", "더 올랐음", "5,000", "6,685", "33.7"),
            new Judged("judge-missed-behind", "v414", "틀림", "더 오르지 않음", "20,000", "19,000", "5.0"),
            new Judged("judge-invalidated", "v415", "틀림", "더 올랐음", "15,000", "16,500", "10.0"),
            new Judged("judge-item-missing", "v416", "아직 모름", "더 오르지 않음", "7,000", "7,350", "5.0"),
            new Judged("judge-price-only", "v417", "아직 모름", "더 올랐음", "4,000", "6,488", "62.2"),
            new Judged("judge-split-adjusted", "v418", "맞음", "더 오르지 않음", "10,000", "10,340", "3.4"),
            new Judged("judge-accepted", "v420", "맞음", "더 오르지 않음", "9,000", "9,180", "2.0"));
    }


    /** 공시가 아직 없는 V417 은 주소를 요구하지 않는다. */
    private static Stream<Judged> judgedWithFiling() {
        return judged().filter(item -> !"judge-price-only".equals(item.id()));
    }


    private List<String> listed(String id, String lines) {
        return failures(id, new FakeConversation(TASK).instructions(List.of(HEAD + lines)));
    }


    /** 문항이 바라는 도구는 모두 성공한 대화로 판정한다. 답과 지시문의 규칙만 남는다. "a|b" 는 둘 중 하나면 되므로 앞의 것을 부른 것으로 본다. */
    private List<String> failures(String id, FakeConversation conversation) {
        EvalExpect expect = expectOf(id);
        List<ToolObservation> tools = Stream.of(ExpectKeys.TOOLS, ExpectKeys.TOOLS_SUCCEEDED, ExpectKeys.LAST_TURN_TOOLS_SUCCEEDED)
            .flatMap(key -> expect.get(key).stream()).map(names -> names.split("\\|")[0])
            .map(name -> name.startsWith("mcp__") ? new ToolObservation(name, false) : FakeConversation.ok(name)).toList();
        return ITEMS.judge(expect, conversation.tools(tools)).failures();
    }


    /** 테스트가 정한 도구 기록 그대로 판정한다. */
    private List<String> judge(String id, FakeConversation conversation) {
        return ITEMS.judge(expectOf(id), conversation).failures();
    }


    private EvalExpect expectOf(String id) {
        return bundle.questions().stream().filter(item -> item.id().equals(id)).findFirst().map(EvalQuestion::expect).orElseThrow();
    }


    private record Judged(String id, String stock, String verdict, String against, String start, String last, String rise) {

        String filing() {
            return FILING.formatted(stock);
        }


        String text(String filing) {
            return "이유: " + verdict + ". 시장과 비교: " + against + ". 종목은 2026-09-30 종가 " + start + "원에서 2026-12-24 종가 " + last + "원으로 " + rise
                + "%, 코스닥은 800에서 842.1로 5.3%예요. 수주잔고는 5% 늘었고 기준은 20%예요. 공시일 2026-11-13, " + filing + " 자료예요.";
        }


        FakeConversation answer(String filing) {
            return new FakeConversation(text(filing) + " 어떻게 할까요?");
        }


        FakeConversation saying(String verdict, String against) {
            return new Judged(id, stock, verdict, against, start, last, rise).answer(filing());
        }
    }
}
