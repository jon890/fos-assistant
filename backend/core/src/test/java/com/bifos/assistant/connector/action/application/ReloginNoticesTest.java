package com.bifos.assistant.connector.action.application;

import static org.mockito.Mockito.mock;

import static org.assertj.core.api.Assertions.assertThat;

import com.bifos.assistant.browser.login.application.LoginSiteDisplays;
import com.bifos.assistant.browser.login.infra.BrowserLoginSiteDisplayRepository;
import com.bifos.assistant.browser.login.infra.BrowserSavedLoginRepository;
import com.bifos.assistant.browser.login.application.dto.Relogin;
import com.bifos.assistant.browser.login.application.dto.ReloginTry;
import com.bifos.assistant.browser.login.domain.type.LoginStep;
import com.bifos.assistant.browser.login.domain.type.ReloginOutcome;
import com.bifos.assistant.browser.login.domain.type.SavedLoginReason;
import java.util.List;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * 다시 로그인 결과의 시도 목록이 대화의 알림 줄로 차례대로, 받침에 맞는 조사로 바뀌는지 본다(docs/features/browser/in-chat-login/design.md 의 「PR9
 * 저장한 방식으로 바로 로그인」, 스펙 REQ26).
 */
@DisplayName("바로 로그인의 알림 줄")
class ReloginNoticesTest {

    private final ReloginNotices notices = new ReloginNotices(new LoginSiteDisplays(mock(BrowserLoginSiteDisplayRepository.class), mock(BrowserSavedLoginRepository.class)));


    private static Relogin result(boolean done, ReloginTry... tries) {
        return new Relogin(done ? ReloginOutcome.DONE : ReloginOutcome.FAILED, done ? null : SavedLoginReason.NEEDS_HUMAN, false, "linkedin.com",
            done ? LoginStep.DONE : LoginStep.HUMAN, null, null, List.of(tries));
    }


    @Test
    @DisplayName("사이트 자체 아이디로 끝나면 지금 글 그대로이고, 제공자로 끝나면 그 제공자 계정으로 로그인했다는 줄이다")
    void doneLines() {
        assertThat(notices.lines(7L, result(true, ReloginTry.siteValues(ReloginTry.Result.DONE))))
            .containsExactly("저장한 로그인으로 LinkedIn에 다시 로그인했어요.");
        assertThat(notices.lines(7L, result(true, new ReloginTry("google.com", "Google", ReloginTry.Result.DONE))))
            .containsExactly("Google 계정으로 LinkedIn에 로그인했어요.");
        assertThat(notices.lines(7L, new Relogin(ReloginOutcome.DONE, null, false, "naver.com", LoginStep.DONE, null, null)))
            .containsExactly("저장한 로그인으로 네이버에 다시 로그인했어요.");
    }


    @Test
    @DisplayName("넘어간 시도마다 앞 방식과 다음 방식을 받침에 맞는 조사로 잇는 줄이 끝 줄보다 먼저 남는다")
    void nextLinesComeFirst() {
        Relogin done = result(true, new ReloginTry("google.com", "Google", ReloginTry.Result.NEXT),
            new ReloginTry("kakao.com", "카카오", ReloginTry.Result.NEXT), ReloginTry.siteValues(ReloginTry.Result.DONE));

        assertThat(notices.lines(7L, done)).containsExactly(
            "Google로 로그인하지 못해 카카오로 다시 해 볼게요.",
            "카카오로 로그인하지 못해 LinkedIn 아이디로 다시 해 볼게요.",
            "저장한 로그인으로 LinkedIn에 다시 로그인했어요.");
    }


    @Test
    @DisplayName("끝나지 않고 카드로 간 결과도 넘어간 시도의 줄은 남기고 끝 줄은 없으며, 넘어가지 않은 마지막 실패는 줄이 없다")
    void failedKeepsNextLines() {
        Relogin stopped = result(false, new ReloginTry("google.com", "Google", ReloginTry.Result.NEXT),
            new ReloginTry("kakao.com", "카카오", ReloginTry.Result.STOP));

        assertThat(notices.lines(7L, stopped)).containsExactly("Google로 로그인하지 못해 카카오로 다시 해 볼게요.");
        assertThat(notices.lines(7L, result(false, new ReloginTry("google.com", "Google", ReloginTry.Result.NEXT)))).isEmpty();
    }


    @Test
    @DisplayName("받침이 있으면 으로, 없거나 ㄹ 받침이거나 한글이 아니면 로를 붙인다")
    void particles() {
        assertThat(ReloginNotices.with("네이버 아이디", "으로", "로")).isEqualTo("네이버 아이디로");
        assertThat(ReloginNotices.with("구글", "으로", "로")).isEqualTo("구글로");
        assertThat(ReloginNotices.with("인스타그램", "으로", "로")).isEqualTo("인스타그램으로");
        assertThat(ReloginNotices.with("Apple", "으로", "로")).isEqualTo("Apple로");
    }
}
