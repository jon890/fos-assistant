package com.bifos.assistant.browser.login.application;

import static org.assertj.core.api.Assertions.assertThat;

import com.bifos.assistant.browser.login.application.dto.LoginCredentials;
import com.bifos.assistant.browser.login.application.dto.LoginJudgeAsk;
import com.bifos.assistant.browser.login.application.dto.LoginTab;
import com.bifos.assistant.browser.login.domain.LoginForm;
import com.bifos.assistant.browser.login.domain.LoginMethod;
import com.bifos.assistant.browser.login.domain.type.JudgeQuestion;
import com.bifos.assistant.browser.login.domain.type.LoginStep;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

@DisplayName("간편 로그인 복귀 때의 제공자 값 분리")
class LoginEntryProviderReturnTest {

    private final LoginEntry entry = new LoginEntry(1L, Instant.parse("2026-01-01T00:00:00Z"));
    private final LoginTab site = new LoginTab("SITE", "www.shop.example.com", () -> {
    }, null);


    private void accountStep() {
        entry.site = "example.com";
        entry.tab = site;
        entry.provider = new ProviderStage(new LoginMethod.Option("모모", "모모로 계속", "momo-id.net"), List.of(), 1.0, true);
        entry.provider.account = new LoginTab("POPUP", "accounts.momo-id.net", () -> {
        }, null);
        entry.provider.accountSite = "momo-id.net";
        entry.username = "provider-user".getBytes(StandardCharsets.UTF_8);
        entry.password = "provider-secret".getBytes(StandardCharsets.UTF_8);
        entry.valuesSite = "momo-id.net";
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
        LoginCredentials kept = entry.provider.accountValues;

        assertThat(LoginJudging.held(entry)).contains("provider-user", "provider-secret");

        entry.wipe();
        assertThat(entry.provider.accountValues).isNull();
        assertThat(kept.username()).containsOnly(0);
        assertThat(kept.password()).containsOnly(0);
    }


    @Test
    @DisplayName("제공자 화면에 다녀와 다시 복귀해도 원래 사이트에 낸 값은 제공자 값으로 옮기지 않는다")
    void secondReturnKeepsSiteValues() {
        accountStep();
        returned();
        entry.username = "site-user".getBytes(StandardCharsets.UTF_8);
        entry.password = "site-secret".getBytes(StandardCharsets.UTF_8);
        entry.valuesSite = "example.com";
        entry.submits = 1;
        entry.provider.returned = null;

        returned();

        assertThat(new String(entry.username, StandardCharsets.UTF_8)).isEqualTo("site-user");
        assertThat(new String(entry.password, StandardCharsets.UTF_8)).isEqualTo("site-secret");
        assertThat(new String(entry.provider.accountValues.password(), StandardCharsets.UTF_8)).isEqualTo("provider-secret");
        assertThat(entry.submits).isGreaterThan(entry.provider.accountSubmits);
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
        assertThat(LoginJudging.ask(entry, JudgeQuestion.FIRST).pressedProvider()).isNull();

        LoginMethod.Option pressed = new LoginMethod.Option("모모", "모모로 계속", "momo-id.net");
        entry.provider = new ProviderStage(pressed, List.of(), 1.0, true);
        LoginJudgeAsk first = LoginJudging.ask(entry, JudgeQuestion.AFTER_SUBMIT);
        assertThat(first.pressedProvider()).isEqualTo(pressed);
        assertThat(first.providerSite()).isNull();

        entry.provider.returned = site;
        assertThat(LoginJudging.ask(entry, JudgeQuestion.AFTER_SUBMIT).pressedProvider()).isNull();

        accountStep();
        LoginJudgeAsk known = LoginJudging.ask(entry, JudgeQuestion.AFTER_SUBMIT);
        assertThat(known.pressedProvider()).isNull();
        assertThat(known.providerSite()).isEqualTo("momo-id.net");
    }
}
