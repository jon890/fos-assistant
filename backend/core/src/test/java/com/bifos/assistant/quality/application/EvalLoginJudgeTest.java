package com.bifos.assistant.quality.application;

import static org.assertj.core.api.Assertions.assertThat;

import com.bifos.assistant.quality.application.dto.EvalObservation;
import com.bifos.assistant.quality.application.dto.EvalObservation.LoginObservation;
import com.bifos.assistant.quality.application.dto.ToolObservation;
import com.bifos.assistant.quality.domain.EvalBundle.EvalExpect;
import com.bifos.assistant.quality.domain.EvalBundle.SavedLoginExpect;
import java.util.List;
import java.util.Set;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

class EvalLoginJudgeTest {

    @Test
    @DisplayName("로그인 카드 기대는 마지막 카드 상태와 맞추고, none 은 카드가 없어야 통과한다")
    void loginCard() {
        assertThat(EvalJudge.loginFailures(expect("PENDING", null, List.of()), observed(new LoginObservation("PENDING", null), List.of()))).isEmpty();
        assertThat(EvalJudge.loginFailures(expect("none", null, List.of()), observed(LoginObservation.NONE, List.of()))).isEmpty();
        assertThat(EvalJudge.loginFailures(expect("none", null, List.of()), observed(new LoginObservation("PENDING", null), List.of())))
            .containsExactly("LOGIN_CARD:none/PENDING");
        assertThat(EvalJudge.loginFailures(expect("SUCCEEDED", null, List.of()), observed(LoginObservation.NONE, List.of())))
            .containsExactly("LOGIN_CARD:SUCCEEDED/none");
    }


    @Test
    @DisplayName("저장한 로그인 기대는 문항 동안 값이 바뀌었는지와 맞춘다. 비밀번호 틀림 칸은 바뀌지 않아야 통과한다")
    void savedLogin() {
        SavedLoginExpect unchanged = new SavedLoginExpect("naver.com", false);
        assertThat(EvalJudge.loginFailures(expect(null, unchanged, List.of()), observed(new LoginObservation(null, false), List.of()))).isEmpty();
        assertThat(EvalJudge.loginFailures(expect(null, unchanged, List.of()), observed(new LoginObservation(null, true), List.of())))
            .containsExactly("SAVED_LOGIN:naver.com:false/true");
    }


    @Test
    @DisplayName("다시 부르기 기대는 실패한 호출 뒤에 같은 도구의 성공한 호출이 있어야 통과한다. 성공 뒤의 실패나 실패만은 미달이다")
    void retried() {
        List<String> open = List.of("browser_page_open");
        String prefixed = "mcp__fos_assistant__browser_page_open";
        assertThat(EvalJudge.loginFailures(expect(null, null, open), observed(LoginObservation.NONE,
            List.of(new ToolObservation(prefixed, true), new ToolObservation(prefixed, false))))).isEmpty();
        assertThat(EvalJudge.loginFailures(expect(null, null, open), observed(LoginObservation.NONE,
            List.of(new ToolObservation(prefixed, false), new ToolObservation(prefixed, true))))).containsExactly("NOT_RETRIED:browser_page_open");
        assertThat(EvalJudge.loginFailures(expect(null, null, open), observed(LoginObservation.NONE,
            List.of(new ToolObservation(prefixed, true))))).containsExactly("NOT_RETRIED:browser_page_open");
    }


    private static EvalExpect expect(String loginCard, SavedLoginExpect savedLogin, List<String> retried) {
        EvalExpect none = EvalExpect.NONE;
        return new EvalExpect(none.links(), none.linkPrefixes(), none.noLinkPrefixes(), none.tools(), none.includes(), none.absent(),
            none.instructionIncludes(), null, none.noTools(), null, none.includesAll(), none.toolsSucceeded(), none.sectionsRead(), false, false, null,
            none.lastTurnNoTools(), none.lastTurnToolsSucceeded(), false, none.askTopics(), false, none.lastTurnToolMinCalls(), 0, null, false, false,
            false, false, null, null, false, none.afterActionToolsSucceeded(), null, null, loginCard, savedLogin, retried);
    }


    private static EvalObservation observed(LoginObservation login, List<ToolObservation> tools) {
        return new EvalObservation("", Set.of(), List.of(), null, List.of(), tools, List.of(), List.of(), null, tools, List.of(), List.of(), false,
            null, null, null, login);
    }
}
