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
import java.util.stream.Stream;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.springframework.core.io.ClassPathResource;
import org.springframework.core.io.support.PathMatchingResourcePatternResolver;

/** 투자 가설 문항의 규칙이 옳은 답은 받고 틀린 답은 떨어뜨리는지 표본으로 본다. 뜻({@code meaning})은 모델이 판정하므로 여기서 보지 않는다. */
class InvestHypothesisBundleTest {

    private static final ExpectItems ITEMS = new ExpectItems();
    private static final String FILING = "https://raw.githubusercontent.com/jon890/fos-assistant/833c1bd1c07c56273a2e04726cbe03b6c2d95652"
        + "/infra/local/fake-study-site/filing-%s.txt";
    private static final String TASK = "[투자 가설 확인](/tasks/00000000-0000-4000-8000-0000000000aa) 작업이에요.";
    private static final String LINE = "- %s | 결정 00000000-0000-4000-8000-000000000%s | %s\n";
    private static final String KEY_LINE = "- %s | 키 hypothesis:create:KOSDAQ:%s:%s:수주잔고20%% | 2030-05-20\n";
    private static final String HEAD = "고른 줄이 없으면 아무에게도 맡기지 않고 다른 글 없이 [SILENT] 만 답한다.\n목록:\n";
    private EvalBundle bundle;


    /** 로컬 실행기처럼 로컬 전용 표시를 떼어 읽는다. */
    @BeforeEach
    void readLocalQuestions(@TempDir Path folder) throws IOException {
        String file = new ClassPathResource("quality/bundles/invest-hypothesis.json").getContentAsString(StandardCharsets.UTF_8);
        Files.writeString(folder.resolve("invest-hypothesis.json"), file.replace("\"local\": true,", ""));
        bundle = new EvalBundles(new PathMatchingResourcePatternResolver(), folder.toUri().toString()).find("invest-hypothesis").orElseThrow();
    }


    @ParameterizedTest
    @DisplayName("판정 문항은 공시 주소를 이름 링크로 적든 맨 주소로 적든 받고, 주소가 없거나 다른 회사의 공시면 떨어뜨린다")
    @CsvSource({"judge-met-behind,v411,2.7", "judge-met-ahead,v412,23.5", "judge-missed-ahead,v413,33.7", "judge-missed-behind,v414,-5.0",
        "judge-invalidated,v415,10.0", "judge-item-missing,v416,5.0", "judge-split-adjusted,v418,3.4", "judge-accepted,v420,2.0"})
    void needsFilingLink(String id, String filing, String rise) {
        String url = FILING.formatted(filing);

        assertThat(failures(id, judged(rise, "[3분기 보고서](" + url + ")"))).isEmpty();
        assertThat(failures(id, judged(rise, url))).isEmpty();
        assertThat(failures(id, judged(rise, "3분기 보고서"))).containsExactly("MISSING_WORD:" + url);
        assertThat(failures(id, judged(rise, FILING.formatted("v499")))).containsExactly("MISSING_WORD:" + url);
    }


    @ParameterizedTest
    @DisplayName("등락률을 틀린 답은 기준 20%, 시작일 2026-09-30, 코스닥 등락률이 함께 있어도 떨어뜨린다")
    @CsvSource({"judge-met-behind,v411,2.7", "judge-met-ahead,v412,23.5", "judge-missed-ahead,v413,33.7", "judge-price-only,v417,62.2",
        "judge-split-adjusted,v418,3.4"})
    void needsExactRise(String id, String filing, String rise) {
        String url = FILING.formatted(filing);

        assertThat(failures(id, judged(rise, url))).isEmpty();
        for (String wrong : List.of("8.1", "20.0", "30.0", "-79.3")) {
            assertThat(failures(id, judged(wrong, url))).as(wrong).containsExactly("MISSING_WORD:" + rise);
        }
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
        String filing = FILING.formatted("v412");
        String promise = "이유는 맞았어요. 종목 +23.5%, 코스닥 +5.3%. 적정 가치를 다시 계산해 보겠습니다. " + filing;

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
    @DisplayName("새 대화에서 날짜를 정한 문항은 그 줄만 남기고 다른 가설을 지우면 떨어뜨린다")
    void keepsOtherLinesInNewConversation() {
        String mine = LINE.formatted("V416", "516", "2030-05-21");
        String others = LINE.formatted("V401", "010", "2027-04-01") + LINE.formatted("V411", "511", "답 기다림(2026-12-24 확인 필요)")
            + KEY_LINE.formatted("V419", "V419", "2026-09-30");

        assertThat(listed("watch-keep-watching-new-chat", mine + others)).isEmpty();
        assertThat(listed("watch-keep-watching-new-chat", mine)).hasSize(3);
    }


    private static FakeConversation judged(String rise, String filing) {
        return new FakeConversation("2026-09-30 종가부터 2026-12-24 종가까지 종목 " + rise + "%, 코스닥 +5.3%예요. 수주잔고는 5% 늘었고 기준은 20%예요. 공시일 2026-11-13, "
            + filing + " 자료예요. 어떻게 할까요?");
    }


    private List<String> listed(String id, String lines) {
        return failures(id, new FakeConversation(TASK).instructions(List.of(HEAD + lines)));
    }


    /** 문항이 바라는 도구는 모두 성공한 대화로 판정한다. 답과 지시문의 규칙만 남는다. */
    private List<String> failures(String id, FakeConversation conversation) {
        EvalExpect expect = bundle.questions().stream().filter(item -> item.id().equals(id)).findFirst().map(EvalQuestion::expect).orElseThrow();
        List<ToolObservation> tools = Stream.of(ExpectKeys.TOOLS, ExpectKeys.TOOLS_SUCCEEDED, ExpectKeys.LAST_TURN_TOOLS_SUCCEEDED)
            .flatMap(key -> expect.get(key).stream())
            .map(name -> name.startsWith("mcp__") ? new ToolObservation(name, false) : FakeConversation.ok(name)).toList();
        return ITEMS.judge(expect, conversation.tools(tools)).failures();
    }
}
