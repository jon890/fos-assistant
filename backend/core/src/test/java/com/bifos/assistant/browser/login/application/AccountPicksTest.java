package com.bifos.assistant.browser.login.application;

import static com.bifos.assistant.browser.domain.BrowserKeys.browser;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import com.bifos.assistant.browser.login.application.dto.LoginTab;
import com.bifos.assistant.browser.login.domain.LoginMethod;
import com.bifos.assistant.browser.login.domain.LoginScreenDigest;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * 사용자가 전에 고른 계정이 화면의 어느 요소인지 알아내는 경계를 본다(docs/features/browser/in-chat-login/flow.md 의 「로그인 고리」). 그 번호는 판단의 맥락이
 * 되고, 누를지는 판단이 정한다.
 */
@DisplayName("전에 고른 계정 알아보기")
class AccountPicksTest {

    private static final Long OWNER = 7L;
    private static final Long OTHER_USER = 8L;
    private static final String SITE = "shop-example.com";
    private static final String PROVIDER = "idp-example.com";
    private static final String ACCOUNT_TAB = "ACC1";
    private static final LoginScreenDigest.Element FIRST = new LoginScreenDigest.Element(1, "div", "", "link", "홍길동");
    private static final LoginScreenDigest.Element SECOND = new LoginScreenDigest.Element(2, "div", "", "link", "홍길동");
    private static final LoginScreenDigest.Element ALLOW = new LoginScreenDigest.Element(3, "button", "", "", "a@example.com 로 계속");

    private final SavedLogins saved = mock(SavedLogins.class);
    private final LoginScreens elements = mock(LoginScreens.class);
    private final AccountPicks picks = new AccountPicks(JudgeDoubles.userMacs(), saved, elements);
    private LoginEntry entry;


    @BeforeEach
    void setUp() {
        entry = new LoginEntry(browser(OWNER), Instant.parse("2026-12-08T00:00:00Z"));
        entry.site = SITE;
        entry.tab = new LoginTab("T1", "www." + SITE, null);
        ProviderStage stage = new ProviderStage(new LoginMethod.Option("IdP", "IdP 로 계속", PROVIDER), List.of(), 1, false);
        stage.account = new LoginTab(ACCOUNT_TAB, "accounts." + PROVIDER, null);
        stage.accountSite = PROVIDER;
        entry.provider = stage;
    }


    /** 이 사이트에 이 제공자로 로그인한 적이 있게 한다. {@code account} 는 기억한 계정의 HMAC 이다. */
    private void loggedInBefore(List<String> account) {
        when(saved.method(OWNER, SITE)).thenReturn(Optional.of(LoginMethod.provider("IdP 로 계속", "IdP", PROVIDER, List.of()).withAccount(account)));
    }


    /** 그 사용자의 key 로 만든 덩어리 HMAC 이다. */
    private static List<String> macs(Long userId, String... chunks) {
        return JudgeDoubles.accountPicks().macs(userId, List.of(chunks)).orElseThrow();
    }


    /** 항목 1(홍길동, a@example.com)과 항목 2(홍길동, {@code secondMail})가 있는 제공자의 계정 고르기 화면이다. */
    private static LoginScreenDigest screen(String url, String secondMail) {
        return new LoginScreenDigest(url, "계정 선택", 4,
            List.of(new LoginScreenDigest.Text(0, "홍길동", 1), new LoginScreenDigest.Text(1, "a@example.com", 1), new LoginScreenDigest.Text(2, "홍길동", 2),
                new LoginScreenDigest.Text(3, secondMail, 2)),
            List.of(FIRST, SECOND, ALLOW), List.of());
    }


    private static LoginScreenDigest accountScreen() {
        return screen("https://accounts." + PROVIDER + "/choose", "b@example.com");
    }


    @Test
    @DisplayName("이 사이트에 같은 제공자로 로그인하며 기억한 계정을 모두 품은 요소 하나의 번호를 낸다")
    void findsRememberedAccount() {
        loggedInBefore(macs(OWNER, "홍길동", "b@example.com"));

        assertThat(picks.remembered(entry, accountScreen())).contains(2);
    }


    @Test
    @DisplayName("이 흐름에서 이미 고른 계정이 있으면 전에 기억한 계정보다 그 계정을 낸다")
    void accountChosenInThisFlowWins() {
        loggedInBefore(macs(OWNER, "홍길동", "b@example.com"));
        picks.chosen(entry, List.of("홍길동", "a@example.com"));

        assertThat(picks.remembered(entry, accountScreen())).contains(1);
    }


    @Test
    @DisplayName("처음 쓰는 조합이거나 사이트 줄의 방식이 다른 제공자이거나 기억한 계정이 비면 내지 않는다")
    void nothingRememberedFindsNothing() {
        when(saved.method(OWNER, SITE)).thenReturn(Optional.empty());
        assertThat(picks.remembered(entry, accountScreen())).isEmpty();

        LoginMethod other = LoginMethod.provider("다른 곳으로 계속", "다른 곳", "other-example.com", List.of()).withAccount(macs(OWNER, "홍길동", "b@example.com"));
        when(saved.method(OWNER, SITE)).thenReturn(Optional.of(other));
        assertThat(picks.remembered(entry, accountScreen())).isEmpty();

        loggedInBefore(List.of());
        assertThat(picks.remembered(entry, accountScreen())).isEmpty();
    }


    @Test
    @DisplayName("같은 글자의 계정이 둘이거나, 이름만 같은 다른 계정이거나, 다른 사용자의 key 로 만든 값이면 내지 않는다")
    void ambiguousOrOtherAccountFindsNothing() {
        loggedInBefore(macs(OWNER, "홍길동", "a@example.com"));
        assertThat(picks.remembered(entry, screen("https://accounts." + PROVIDER + "/choose", "a@example.com"))).isEmpty();

        loggedInBefore(macs(OWNER, "홍길동", "c@example.com"));
        assertThat(picks.remembered(entry, accountScreen())).isEmpty();

        loggedInBefore(macs(OTHER_USER, "홍길동", "b@example.com"));
        assertThat(picks.remembered(entry, accountScreen())).isEmpty();
    }


    @Test
    @DisplayName("화면의 등록 도메인이 그 제공자가 아니거나, https 가 아니거나, 간편 로그인 중이 아니면 내지 않는다")
    void wrongPlaceFindsNothing() {
        loggedInBefore(macs(OWNER, "홍길동", "b@example.com"));

        assertThat(picks.remembered(entry, screen("https://login." + SITE + "/choose", "b@example.com"))).isEmpty();
        assertThat(picks.remembered(entry, screen("http://accounts." + PROVIDER + "/choose", "b@example.com"))).isEmpty();
        entry.provider = null;
        assertThat(picks.remembered(entry, accountScreen())).isEmpty();
    }


    @Test
    @DisplayName("판단이 도는 사이 같은 문서의 계정 글이 숫자만 바뀌어도 바뀐 것으로 보고, 다시 읽은 글이 같으면 그대로다")
    void digitChangeIsNoticed() {
        when(elements.digest(browser(OWNER), ACCOUNT_TAB)).thenReturn(Optional.of(screen("https://accounts." + PROVIDER + "/choose", "b2@example.com")));
        assertThat(picks.unchanged(entry, ACCOUNT_TAB, accountScreen(), 2)).isFalse();

        when(elements.digest(browser(OWNER), ACCOUNT_TAB)).thenReturn(Optional.of(accountScreen()));
        assertThat(picks.unchanged(entry, ACCOUNT_TAB, accountScreen(), 2)).isTrue();
    }
}
