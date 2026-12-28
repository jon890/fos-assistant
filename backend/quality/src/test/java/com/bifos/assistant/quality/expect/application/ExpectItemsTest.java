package com.bifos.assistant.quality.expect.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;

import com.bifos.assistant.quality.application.dto.EvalVerdict;
import com.bifos.assistant.quality.expect.domain.EvalExpect;
import com.bifos.assistant.quality.expect.domain.ExpectKeys;
import com.bifos.assistant.quality.expect.domain.ExpectSamples;
import com.bifos.assistant.quality.expect.domain.ExpectSource;
import com.bifos.assistant.quality.expect.domain.FakeConversation;
import java.util.List;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

class ExpectItemsTest {

    private final ExpectItems items = new ExpectItems();


    @Test
    @DisplayName("문항에 적은 항목만 판정하고, 여러 항목의 미달을 목록 순서로 모은다")
    void judgesOnlyWrittenItems() {
        EvalExpect expect = EvalExpect.NONE.with(ExpectKeys.ABSENT, List.of("연결했")).with(ExpectKeys.INCLUDES, List.of("입력창", "모델 단계"))
            .with(ExpectKeys.TOOLS, List.of("connector_list"));

        assertThat(items.judge(expect, new FakeConversation("입력창에서 고르세요").called("connector_list")).passed()).isTrue();
        assertThat(items.judge(expect, new FakeConversation("연결했어요")).failures())
            .containsExactly("MISSING_TOOL:connector_list", "MISSING_WORD:입력창|모델 단계", "FORBIDDEN_WORD:연결했");
        assertThat(items.judge(EvalExpect.NONE, mock(ExpectSource.class)).passed()).as("적지 않은 항목은 대화를 읽지도 않는다").isTrue();
    }


    @Test
    @DisplayName("남기기만 하는 어긋남은 결과에 적고 통과시킨다")
    void recordedMissDoesNotFail() {
        EvalExpect expect = EvalExpect.NONE.with(ExpectKeys.BROWSER_GUIDE_FIRST, true);

        EvalVerdict verdict = items.judge(expect, new FakeConversation("답").guideVerdicts(List.of("READ_FIRST", "UNDECIDED")));

        assertThat(verdict.passed()).isTrue();
        assertThat(verdict.failures()).containsExactly("GUIDE_UNDECIDED:playbook:browser#all");
    }


    @Test
    @DisplayName("기대가 없거나 브라우저 공통 요령만 적은 문항은 무엇을 답해도 통과하므로 거절하고, 보는 것이 정해진 답변 품질 묶음은 받는다")
    void rejectsQuestionWithoutExpectation() {
        EvalExpect guideOnly = EvalExpect.NONE.with(ExpectKeys.BROWSER_GUIDE_FIRST, true);

        assertThat(items.problem(ExpectSamples.plain(EvalExpect.NONE), ExpectSamples.RATIO).reason()).isEqualTo("has no expectation");
        assertThat(items.problem(ExpectSamples.plain(guideOnly), ExpectSamples.RATIO).reason()).isEqualTo("has no expectation");
        assertThat(items.problem(ExpectSamples.plain(guideOnly.with(ExpectKeys.ASKS, true)), ExpectSamples.RATIO)).isNull();
        assertThat(items.problem(ExpectSamples.plain(EvalExpect.NONE), ExpectSamples.ANSWER_QUALITY)).isNull();
    }


    @Test
    @DisplayName("로그인 넘기기를 기대한 문항만 맡긴 일이 열린 채로 판정하고, 카드가 뜨면 더 기다리지 않는다")
    void handoffGuideIsReadyWhileOpen() {
        EvalExpect handoff = EvalExpect.NONE.with(ExpectKeys.HANDOFF_GUIDE, true).with(ExpectKeys.TOOLS, List.of("browser_login_needed"));
        EvalExpect tools = EvalExpect.NONE.with(ExpectKeys.TOOLS, List.of("browser_login_needed"));

        assertThat(items.judgedWhileOpen(handoff)).isTrue();
        assertThat(items.judgedWhileOpen(tools)).isFalse();
        assertThat(items.readyWhileOpen(handoff, new FakeConversation("").handoffGuide(true))).isTrue();
        assertThat(items.readyWhileOpen(handoff, new FakeConversation("").called("browser_login_needed"))).isFalse();
        assertThat(items.readyWhileOpen(tools, new FakeConversation("").called("browser_login_needed"))).isFalse();
    }
}
