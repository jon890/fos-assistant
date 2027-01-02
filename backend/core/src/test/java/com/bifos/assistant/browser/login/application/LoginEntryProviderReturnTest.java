package com.bifos.assistant.browser.login.application;

import static com.bifos.assistant.browser.domain.BrowserKeys.browser;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;
import static org.mockito.Mockito.verifyNoInteractions;

import com.bifos.assistant.browser.domain.BrowserKey;
import com.bifos.assistant.browser.login.application.dto.ReceivedLogin;
import com.bifos.assistant.browser.login.application.dto.LoginCardState;
import com.bifos.assistant.browser.login.application.dto.LoginJudgeAsk;
import com.bifos.assistant.browser.login.application.dto.LoginTab;
import com.bifos.assistant.browser.login.application.dto.LoginValues;
import com.bifos.assistant.browser.login.domain.LoginForm;
import com.bifos.assistant.browser.login.domain.LoginMethod;
import com.bifos.assistant.browser.login.domain.type.JudgeQuestion;
import com.bifos.assistant.browser.login.domain.type.LoginStep;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

@DisplayName("간편 로그인 복귀 때의 제공자 값 분리")
class LoginEntryProviderReturnTest {

    private static final Instant AT = Instant.parse("2026-01-01T00:00:00Z");
    private final LoginEntry entry = new LoginEntry(browser(1L), AT);
    private final LoginTab site = new LoginTab("SITE", "www.shop.example.com", () -> {
    }, null);


    private void accountStep() {
        entry.site = "example.com";
        entry.tab = site;
        entry.provider = new ProviderStage(new LoginMethod.Option("모모", "모모로 계속", "momo-id.net"), List.of(), 1.0, true);
        entry.provider.account = new LoginTab("POPUP", "accounts.momo-id.net", () -> {
        }, null);
        entry.provider.accountSite = "momo-id.net";
        entry.current = JudgeDoubles.sent("momo-id.net", "accounts.momo-id.net", "provider-user", "provider-secret", AT);
        entry.submits = 1;
    }


    private void returned() {
        entry.providerReturned(site, LoginForm.Progress.FRESH);
    }


    @Test
    @DisplayName("복귀로 옮긴 제공자 아이디도 판단 요약에서 가리고, 기록을 지우면 그 바이트를 0 으로 채운다")
    void providerValuesAreMaskedAndWiped() {
        accountStep();
        returned();
        ReceivedLogin kept = entry.provider.row("momo-id.net").login;

        assertThat(LoginJudging.held(entry)).contains("provider-user", "provider-secret");

        entry.wipe();
        assertThat(entry.provider.row("momo-id.net").login).isNull();
        assertThat(kept.username()).containsOnly(0);
        assertThat(kept.password()).containsOnly(0);
    }


    @Test
    @DisplayName("제공자 화면에 다녀와 다시 복귀해도 원래 사이트에 낸 값은 제공자 값으로 옮기지 않는다")
    void secondReturnKeepsSiteValues() {
        accountStep();
        returned();
        entry.current = JudgeDoubles.sent("example.com", "www.shop.example.com", "site-user", "site-secret", AT);
        entry.submits = 1;
        entry.provider.returned = null;

        returned();

        assertThat(new String(entry.current.username(), StandardCharsets.UTF_8)).isEqualTo("site-user");
        assertThat(new String(entry.current.password(), StandardCharsets.UTF_8)).isEqualTo("site-secret");
        assertThat(new String(entry.provider.row("momo-id.net").login.password(), StandardCharsets.UTF_8)).isEqualTo("provider-secret");
        assertThat(entry.submits).isGreaterThan(entry.provider.accountSubmits);
    }


    @Test
    @DisplayName("비밀번호 없이 다른 아이디만 새로 내면 첫 카드에서 받아 쥔 비밀번호를 지우고, 앞서 넣은 저장값이 확인됐다고 보지 않는다")
    void otherUsernameAloneDropsFormerAccount() {
        entry.site = "example.com";
        entry.hold(credentials("first-user", "first-secret"), "example.com", AT);
        entry.savedUsername = "first-user".getBytes(StandardCharsets.UTF_8);
        entry.savedValuesSite = "example.com";

        entry.submitted(JudgeDoubles.sent("example.com", "www.shop.example.com", "other-user", null, AT));
        entry.useHeld("example.com");

        assertThat(new String(entry.current.username(), StandardCharsets.UTF_8)).isEqualTo("other-user");
        assertThat(entry.current.password()).isNull();
        assertThat(entry.savedValuesSite).isNull();
    }


    @Test
    @DisplayName("같은 아이디만 다시 내도 쥔 비밀번호는 그대로 두고 앞서 넣은 저장값이 확인됐다고 보지 않으며, 다른 사이트에 낸 아이디는 그 사이트 밖의 저장값 표시를 지우지 않는다")
    void sameUsernameAloneKeepsHeldPasswordOnly() {
        entry.site = "example.com";
        entry.hold(credentials("first-user", "first-secret"), "example.com", AT);
        entry.savedUsername = "first-user".getBytes(StandardCharsets.UTF_8);
        entry.savedValuesSite = "example.com";

        entry.submitted(JudgeDoubles.sent("example.com", "www.shop.example.com", "first-user", null, AT));

        assertThat(entry.holds("example.com", "password")).isTrue();
        assertThat(entry.savedValuesSite).isNull();

        entry.savedValuesSite = "example.com";
        entry.submitted(JudgeDoubles.sent("momo-id.net", "accounts.momo-id.net", "other-user", null, AT));
        assertThat(entry.savedValuesSite).isEqualTo("example.com");
    }


    /** 받은 값을 앞 단계에 내고 다음 비밀번호 화면을 기다리는 기록이다. */
    private List<byte[]> staged() {
        entry.site = "example.com";
        entry.tab = site;
        entry.hold(credentials("first-user", "first-secret"), entry.site, AT);
        entry.stagedPassword = new LoginEntry.StagedPassword(entry.site, site.tab(), site.loginHost(), 1);
        entry.submits = 1;
        return entry.receivedToMask();
    }


    @ParameterizedTest
    @ValueSource(strings = {"화면 열기", "다른 누르기", "만료", "닫기", "다른 사이트"})
    @DisplayName("다음 화면에 넣기 전 자동 이어 넣기가 끝나면 쥔 비밀번호 바이트가 지워진다")
    void cancelsStagedPassword(String action) {
        List<byte[]> held = staged();
        switch (action) {
            case "화면 열기" -> entry.screenOpened();
            case "다른 누르기" -> entry.pressed();
            case "만료" -> entry.wipeOutlived(AT.plusSeconds(1));
            case "닫기" -> entry.wipe();
            default -> entry.heldFor("other.example.net");
        }
        assertThat(entry.stagedPassword).isNull();
        assertThat(held).allSatisfy(value -> assertThat(value).containsOnly((byte)0));
    }


    @Test
    @DisplayName("다른 일이 카드에서 이어 넣으려 해도 앞 일의 비밀번호를 쓰지 않고 지운다")
    void otherWorkCancelsStagedPassword() {
        List<byte[]> held = staged();
        BrowserLogins logins = mock(BrowserLogins.class);
        LoginCardState state = new LoginCardState(entry.site, entry.site, LoginStep.JUDGING, List.of(), null, site.tab());

        assertThat(LoginCards.resumeStagedPassword(logins, entry, new BrowserKey(1L, "another-work"), state)).isSameAs(state);

        verifyNoInteractions(logins);
        assertThat(entry.stagedPassword).isNull();
        assertThat(held).allSatisfy(value -> assertThat(value).containsOnly((byte)0));
    }


    @Test
    @DisplayName("정기 정리 전에 받은 값의 수명이 지나도 넣지 않고 지운다")
    void expiredStagedPasswordIsNotResumed() {
        List<byte[]> held = staged();
        BrowserLogins logins = mock(BrowserLogins.class);
        when(logins.now()).thenReturn(AT.plus(BrowserLogins.LIFETIME));
        LoginCardState state = new LoginCardState(entry.site, entry.site, LoginStep.JUDGING, List.of(), null, site.tab());

        assertThat(LoginCards.resumeStagedPassword(logins, entry, entry.browserKey, state)).isSameAs(state);

        assertThat(entry.stagedPassword).isNull();
        assertThat(held).allSatisfy(value -> assertThat(value).containsOnly((byte)0));
    }


    private static LoginValues credentials(String username, String password) {
        return new LoginValues(Map.of("username", username.getBytes(StandardCharsets.UTF_8), "password", password.getBytes(StandardCharsets.UTF_8)));
    }


    @Test
    @DisplayName("사람이 원격 화면을 쥔 채 복귀해도 쥔 표시를 풀지 않아 서버가 누르지 않는다")
    void returnKeepsScreenHeld() {
        accountStep();
        entry.screenHeld = true;

        returned();

        assertThat(entry.screenHeld).isTrue();
    }


    @Test
    @DisplayName("복귀로 진행 기록을 새로 잡아도 이 흐름에서 제출한 적이 있다는 표시는 남아 유지 켜기를 막지 않는다")
    void returnRemembersSubmission() {
        accountStep();
        entry.progress = new LoginForm.Progress("accounts.momo-id.net", Optional.of(LoginStep.CREDENTIALS), 1.0, Set.of(), false);

        returned();

        assertThat(entry.progress.submitted()).isEmpty();
        assertThat(entry.submittedInFlow()).isTrue();
    }


    @Test
    @DisplayName("간편 로그인 단추를 누르고 계정 사이트를 아직 모르면 누른 단추를 판단에 알리고, 계정 사이트를 알았거나 돌아왔으면 알리지 않는다")
    void tellsPressedProviderUntilAccountSiteIsKnown() {
        entry.site = "example.com";
        entry.tab = site;
        assertThat(LoginJudging.ask(entry, JudgeQuestion.FIRST, "www.shop.example.com").pressedProvider()).isNull();

        LoginMethod.Option pressed = new LoginMethod.Option("모모", "모모로 계속", "momo-id.net");
        entry.provider = new ProviderStage(pressed, List.of(), 1.0, true);
        LoginJudgeAsk first = LoginJudging.ask(entry, JudgeQuestion.AFTER_SUBMIT, "accounts.momo-id.net");
        assertThat(first.pressedProvider()).isEqualTo(pressed);
        assertThat(first.providerSite()).isNull();

        entry.provider.returned = site;
        assertThat(LoginJudging.ask(entry, JudgeQuestion.AFTER_SUBMIT, "www.shop.example.com").pressedProvider()).isNull();

        accountStep();
        LoginJudgeAsk known = LoginJudging.ask(entry, JudgeQuestion.AFTER_SUBMIT, "accounts.momo-id.net");
        assertThat(known.pressedProvider()).isNull();
        assertThat(known.providerSite()).isEqualTo("momo-id.net");
    }


    @Test
    @DisplayName("고른 단추의 서비스와 다른 도메인이 열렸거나 단추의 도메인을 모르면 카드가 실제 도메인을 보이게 하고 판단에도 누른 단추를 계속 알린다")
    void unconfirmedAccountSiteIsShownAndKeptInAsk() {
        for (String pressed : new String[] {"kakao.com", null}) {
            accountStep();
            entry.provider = new ProviderStage(new LoginMethod.Option("카카오", "카카오 로그인", pressed), List.of(), 1.0, true);
            entry.provider.account = new LoginTab("POPUP", "login.example.org", () -> {
            }, null);
            entry.provider.accountSite = "example.org";

            LoginCardState.Provider shown = LoginCards.state(entry, null).provider();

            assertThat(shown.confirmSite()).as(pressed).isTrue();
            assertThat(shown.site()).isEqualTo("example.org");
            LoginJudgeAsk ask = LoginJudging.ask(entry, JudgeQuestion.AFTER_SUBMIT, "login.example.org");
            assertThat(ask.providerSite()).isEqualTo("example.org");
            assertThat(ask.pressedProvider()).as("이름표에 있는 서비스면 도메인을 채워 알린다")
                .isEqualTo(new LoginMethod.Option("카카오", "카카오 로그인", "kakao.com"));
        }
        entry.provider = new ProviderStage(new LoginMethod.Option("모모", "모모로 계속"), List.of(), 1.0, true);
        entry.provider.account = site;
        entry.provider.accountSite = "momo-id.net";
        assertThat(LoginCards.state(entry, null).provider().confirmSite()).as("이름표에도 없으면 확인하지 못한 것이다").isTrue();
        assertThat(LoginJudging.ask(entry, JudgeQuestion.AFTER_SUBMIT, "accounts.momo-id.net").pressedProvider().site()).isNull();
        accountStep();
        assertThat(LoginCards.state(entry, null).provider().confirmSite()).as("고른 단추의 도메인과 같으면 보이지 않는다").isNull();
    }


    @Test
    @DisplayName("계정 사이트를 확인한 뒤에도 지금 판단하는 화면이 다른 도메인이면 누른 단추를 다시 알리고, 원래 사이트와 확인된 제공자의 화면이면 알리지 않는다")
    void tellsPressedProviderByTheScreenBeingJudged() {
        for (boolean back : new boolean[] {false, true}) {
            accountStep();
            entry.provider.returned = back ? site : null;

            assertThat(LoginJudging.ask(entry, JudgeQuestion.AFTER_SUBMIT, "login.example.org").pressedProvider())
                .isEqualTo(new LoginMethod.Option("모모", "모모로 계속", "momo-id.net"));
            assertThat(LoginJudging.ask(entry, JudgeQuestion.AFTER_SUBMIT, "member.example.com").pressedProvider()).isNull();
            assertThat(LoginJudging.ask(entry, JudgeQuestion.AFTER_SUBMIT, "accounts.momo-id.net").pressedProvider()).isNull();
        }
        accountStep();
        entry.site = "wanted.jobs";
        assertThat(LoginJudging.ask(entry, JudgeQuestion.AFTER_SUBMIT, "www.wanted.co.kr").pressedProvider())
            .as("원래 사이트가 함께 쓰는 도메인은 원래 사이트다").isNull();
    }


    @Test
    @DisplayName("간편 로그인을 진행하는 동안에는 이 사이트의 저장한 로그인이 있다고 판단에 알리지 않는다")
    void savedSiteLoginIsNotToldDuringProviderLogin() {
        entry.site = "example.com";
        entry.tab = site;
        entry.savedSiteLogin = true;
        assertThat(LoginJudging.ask(entry, JudgeQuestion.FIRST, "www.shop.example.com").savedSiteLogin()).isTrue();

        entry.provider = new ProviderStage(new LoginMethod.Option("모모", "모모로 계속", "momo-id.net"), List.of(), 1.0, true);
        assertThat(LoginJudging.ask(entry, JudgeQuestion.AFTER_SUBMIT, "accounts.momo-id.net").savedSiteLogin()).isFalse();
    }
}
