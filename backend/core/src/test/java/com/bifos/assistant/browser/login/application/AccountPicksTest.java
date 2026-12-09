package com.bifos.assistant.browser.login.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.bifos.assistant.browser.login.application.dto.AccountTab;
import com.bifos.assistant.browser.login.application.dto.LoginCredentials;
import com.bifos.assistant.browser.login.application.dto.LoginTab;
import com.bifos.assistant.browser.login.application.dto.SavedLoginTarget;
import com.bifos.assistant.browser.login.domain.JudgeSlot;
import com.bifos.assistant.browser.login.domain.LoginJudgment;
import com.bifos.assistant.browser.login.domain.LoginMethod;
import com.bifos.assistant.browser.login.domain.LoginScreenDigest;
import com.bifos.assistant.browser.login.domain.type.JudgeStage;
import com.bifos.assistant.worklog.domain.type.WorkLogResult;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * 서버가 사람 없이 계정 항목을 고르는 경계를 본다(docs/features/browser/in-chat-login/design.md 의 「PR9 동의와 계정 고르기」, 「PR8 값 넣기와 제출의
 * 경계」 의 다섯 행, 스펙 REQ30, DECISION80, DECISION81). 그 사이트에 그 제공자로 로그인한 적이 있고 동의 안내가 없을 때만, 저장 아이디나 기억한 계정과
 * 맞는 항목 하나를 고른다.
 */
@DisplayName("서버의 계정 항목 고르기")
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
    private final SavedLoginWorkLogs workLogs = mock(SavedLoginWorkLogs.class);
    private final LoginElements elements = mock(LoginElements.class);
    private final AccountPicks picks = new AccountPicks(JudgeDoubles.userMacs(), saved, workLogs, elements, JudgeDoubles.openSites());
    private LoginEntry entry;


    @BeforeEach
    void setUp() {
        entry = new LoginEntry(OWNER, Instant.parse("2026-12-08T00:00:00Z"));
        entry.site = SITE;
        entry.tab = new LoginTab("T1", "www." + SITE, null);
        ProviderStage stage = new ProviderStage(new LoginMethod.Option("IdP", "IdP 로 계속", PROVIDER), List.of(), 1);
        stage.account = new LoginTab(ACCOUNT_TAB, "accounts." + PROVIDER, null);
        stage.accountSite = PROVIDER;
        entry.provider = stage;
        when(saved.available()).thenReturn(true);
        when(workLogs.opening(any(), any(), any())).thenReturn(31L);
        when(elements.press(anyLong(), any(), any(), any())).thenReturn(true);
    }


    /** 이 사이트에 이 제공자로 로그인한 적이 있게 한다. {@code account} 는 기억한 계정의 HMAC 이다. */
    private void loggedInBefore(List<String> account) {
        when(saved.method(OWNER, SITE)).thenReturn(Optional.of(LoginMethod.provider("IdP 로 계속", "IdP", PROVIDER, List.of()).withAccount(account)));
    }


    /** 제공자 줄에 이 저장 아이디가 있게 한다. */
    private void savedUsername(String username) {
        when(saved.target(OWNER, PROVIDER)).thenReturn(Optional.of(new SavedLoginTarget("accounts." + PROVIDER, 0, null, true)));
        when(saved.open(OWNER, PROVIDER, Set.of("username")))
            .thenAnswer(call -> Optional.of(new LoginCredentials(username.getBytes(StandardCharsets.UTF_8), new byte[0])));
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


    private static JudgeSlot.Result judged(LoginScreenDigest digest, LoginJudgment.Consent consent, List<Integer> accounts) {
        LoginJudgment judgment = new LoginJudgment(true, JudgeStage.ACCOUNT, null, null, null, List.of(), null, List.of(), List.of(), null, false, List.of(),
            null, null, consent, accounts, false, null, null, null);
        return new JudgeSlot.Result(judgment, digest, Instant.parse("2026-12-08T00:00:01Z"));
    }


    private static JudgeSlot.Result accountScreen() {
        return judged(screen("https://accounts." + PROVIDER + "/choose", "b@example.com"), null, List.of(1, 2));
    }


    @Test
    @DisplayName("비서의 다시 로그인이 계정 항목을 누르기 전에 사람이 가져갔으면 누르지 않는다")
    void takenBeforePickDoesNotPress() {
        loggedInBefore(List.of());
        savedUsername("b@example.com");
        when(elements.digest(OWNER, ACCOUNT_TAB)).thenReturn(Optional.of(accountScreen().digest()));
        entry.taken = () -> true;

        assertThat(picks.press(entry, ACCOUNT_TAB, accountScreen())).isFalse();

        verify(elements, never()).press(any(), any(), any(), any());
    }


    @Test
    @DisplayName("로그인한 적 있는 조합에서 저장 아이디와 글자가 같은 항목 하나를 누르고, 그 항목의 HMAC 을 기억할 계정으로 두며 아이디를 푼 작업 기록을 남긴다")
    void picksSavedUsername() {
        loggedInBefore(List.of());
        savedUsername("b@example.com");
        when(elements.digest(OWNER, ACCOUNT_TAB)).thenReturn(Optional.of(accountScreen().digest()));

        assertThat(picks.press(entry, ACCOUNT_TAB, accountScreen())).isTrue();

        verify(elements).press(OWNER, entry.provider.account, new LoginScreenDigest.Doc(null, 4), SECOND);
        assertThat(entry.provider.chosenAccount).isEqualTo(macs(OWNER, "홍길동", "b@example.com"));
        verify(workLogs).finished(31L, WorkLogResult.DONE);
    }


    @Test
    @DisplayName("판단이 도는 사이 같은 문서의 고를 항목이 숫자만 다른 계정으로 바뀌었으면 누르지 않고, 다시 읽은 화면이 같으면 누른다")
    void changedAccountIsNotPressed() {
        loggedInBefore(List.of());
        savedUsername("b@example.com");
        when(elements.digest(OWNER, ACCOUNT_TAB)).thenReturn(Optional.of(screen("https://accounts." + PROVIDER + "/choose", "b2@example.com")));

        assertThat(picks.press(entry, ACCOUNT_TAB, accountScreen())).isFalse();

        verify(elements, never()).press(anyLong(), any(), any(), any());
        assertThat(entry.provider.chosenAccount).isEmpty();
    }


    @Test
    @DisplayName("로그인한 적 있는 조합에서 기억한 계정을 모두 품은 항목 하나를 누른다")
    void picksRememberedAccount() {
        loggedInBefore(macs(OWNER, "홍길동", "b@example.com"));

        assertThat(picks.choose(entry, ACCOUNT_TAB, accountScreen())).contains(SECOND);
    }


    @Test
    @DisplayName("처음 쓰는 조합(사이트 줄에 그 제공자 방식이 없음)이면 저장 아이디가 맞는 항목이 있어도 누르지 않고 아이디도 풀지 않는다")
    void firstUseCombinationPicksNothing() {
        savedUsername("b@example.com");
        when(saved.method(OWNER, SITE)).thenReturn(Optional.empty());

        assertThat(picks.press(entry, ACCOUNT_TAB, accountScreen())).isFalse();

        verify(elements, never()).press(anyLong(), any(), any(), any());
        verify(saved, never()).open(any(), any(), any());
    }


    @Test
    @DisplayName("사이트 줄의 방식이 다른 제공자면 처음 쓰는 조합으로 보고 누르지 않는다")
    void otherProviderPicksNothing() {
        List<String> remembered = macs(OWNER, "홍길동", "b@example.com");
        when(saved.method(OWNER, SITE))
            .thenReturn(Optional.of(LoginMethod.provider("다른 곳으로 계속", "다른 곳", "other-example.com", List.of()).withAccount(remembered)));

        assertThat(picks.choose(entry, ACCOUNT_TAB, accountScreen())).isEmpty();
    }


    @Test
    @DisplayName("동의 안내가 함께 있으면 누르지 않고, 허용 단추만 있는 동의도 누르지 않는다")
    void consentNoticePicksNothing() {
        loggedInBefore(macs(OWNER, "홍길동", "b@example.com"));
        savedUsername("b@example.com");
        LoginScreenDigest digest = screen("https://accounts." + PROVIDER + "/choose", "b@example.com");

        assertThat(picks.choose(entry, ACCOUNT_TAB, judged(digest, new LoginJudgment.Consent(List.of(0), null), List.of(1, 2)))).isEmpty();
        entry.provider.accountTried.clear();
        assertThat(picks.choose(entry, ACCOUNT_TAB, judged(digest, new LoginJudgment.Consent(List.of(), 3), List.of(1, 2)))).isEmpty();
    }


    @Test
    @DisplayName("모델이 동의 화면을 놓쳐 허용 단추를 계정 항목으로 넣어도, 그 글이 저장 아이디나 기억한 계정과 다르면 누르지 않는다")
    void missedConsentDoesNotPressAllow() {
        loggedInBefore(macs(OWNER, "a@example.com"));
        savedUsername("a@example.com");
        LoginScreenDigest digest = new LoginScreenDigest("https://accounts." + PROVIDER + "/consent", "동의", 4,
            List.of(new LoginScreenDigest.Text(0, "이름과 이메일을 공유합니다")), List.of(ALLOW), List.of());

        assertThat(picks.press(entry, ACCOUNT_TAB, judged(digest, null, List.of(3)))).isFalse();

        verify(elements, never()).press(anyLong(), any(), any(), any());
    }


    @Test
    @DisplayName("같은 글자의 계정 항목이 둘이면 누르지 않는다")
    void twoSameItemsPickNothing() {
        loggedInBefore(macs(OWNER, "홍길동", "a@example.com"));
        savedUsername("a@example.com");

        assertThat(picks.choose(entry, ACCOUNT_TAB, judged(screen("https://accounts." + PROVIDER + "/choose", "a@example.com"), null, List.of(1, 2))))
            .isEmpty();
    }


    @Test
    @DisplayName("다른 사용자의 key 로 만든 HMAC 이 사이트 줄에 있으면 같은 계정 글이어도 누르지 않는다")
    void otherUsersMacPicksNothing() {
        loggedInBefore(macs(OTHER_USER, "홍길동", "b@example.com"));

        assertThat(macs(OTHER_USER, "홍길동", "b@example.com")).isNotEqualTo(macs(OWNER, "홍길동", "b@example.com"));
        assertThat(picks.choose(entry, ACCOUNT_TAB, accountScreen())).isEmpty();
    }


    @Test
    @DisplayName("기억한 계정이 화면에 없고 이름만 같은 다른 계정이 있으면 누르지 않는다")
    void rememberedAccountMissing() {
        loggedInBefore(macs(OWNER, "홍길동", "c@example.com"));

        assertThat(picks.choose(entry, ACCOUNT_TAB, accountScreen())).isEmpty();
    }


    @Test
    @DisplayName("기억한 계정이 비고 저장 아이디도 없으면 항목이 하나여도 누르지 않는다")
    void nothingRememberedPicksNothing() {
        loggedInBefore(List.of());

        assertThat(picks.choose(entry, ACCOUNT_TAB, judged(screen("https://accounts." + PROVIDER + "/choose", "b@example.com"), null, List.of(1))))
            .isEmpty();
    }


    @Test
    @DisplayName("같은 문서는 한 번만 해 보아 두 번째 읽기에서 아이디를 다시 풀지 않는다")
    void triesOncePerDocument() {
        loggedInBefore(List.of());
        savedUsername("c@example.com");

        picks.choose(entry, ACCOUNT_TAB, accountScreen());
        picks.choose(entry, ACCOUNT_TAB, accountScreen());

        verify(saved, times(1)).open(OWNER, PROVIDER, Set.of("username"));
        verify(workLogs).finished(31L, WorkLogResult.FAILED);
    }


    @Test
    @DisplayName("계정 로그인 탭이 아니거나, 화면의 등록 도메인이 그 제공자가 아니거나, https 가 아니면 누르지 않는다")
    void wrongPlacePicksNothing() {
        loggedInBefore(macs(OWNER, "홍길동", "b@example.com"));

        assertThat(picks.choose(entry, "T1", accountScreen())).isEmpty();
        assertThat(picks.choose(entry, ACCOUNT_TAB, judged(screen("https://login." + SITE + "/choose", "b@example.com"), null, List.of(1, 2)))).isEmpty();
        assertThat(picks.choose(entry, ACCOUNT_TAB, judged(screen("http://accounts." + PROVIDER + "/choose", "b@example.com"), null, List.of(1, 2))))
            .isEmpty();
        entry.provider = null;
        assertThat(picks.choose(entry, ACCOUNT_TAB, accountScreen())).isEmpty();
    }


    @Test
    @DisplayName("작업 기록을 남기지 못하면 저장 아이디를 풀지 않는다")
    void noWorkLogNoOpening() {
        loggedInBefore(List.of());
        savedUsername("b@example.com");
        when(workLogs.opening(any(), any(), any())).thenThrow(new IllegalStateException("down"));

        assertThat(picks.choose(entry, ACCOUNT_TAB, accountScreen())).isEmpty();

        verify(saved, never()).open(any(), any(), any());
    }


    @Test
    @DisplayName("계정 로그인 탭의 판단이 동의면 멈추고, 맞는 항목 없는 계정 고르기도 멈추며, 맞는 항목이 있으면 고르고, 판단이 없거나 다른 화면이면 그대로다")
    void afterAccountTab() {
        LoginScreenDigest digest = screen("https://accounts." + PROVIDER + "/choose", "b@example.com");
        LoginJudgment consent = new LoginJudgment(true, JudgeStage.CONSENT, null, null, null, List.of(), null, List.of(), List.of(), null, false,
            List.of(), null, null, new LoginJudgment.Consent(List.of(0), 3), List.of(), false, null, null, null);
        LoginJudgment credentials = new LoginJudgment(true, JudgeStage.CREDENTIALS, null, null, null, List.of(), null, List.of(), List.of(), null, false,
            List.of(), null, null, null, List.of(), false, null, null, null);
        Instant at = Instant.parse("2026-12-08T00:00:01Z");

        assertThat(picks.afterAccountTab(entry, ACCOUNT_TAB, Optional.of(new JudgeSlot.Result(consent, digest, at)))).isEqualTo(AccountTab.CONSENT);
        assertThat(picks.afterAccountTab(entry, ACCOUNT_TAB, Optional.of(new JudgeSlot.Result(credentials, digest, at))))
            .isEqualTo(AccountTab.OTHER);
        assertThat(picks.afterAccountTab(entry, ACCOUNT_TAB, Optional.empty())).isEqualTo(AccountTab.OTHER);
        assertThat(picks.afterAccountTab(entry, ACCOUNT_TAB, Optional.of(new JudgeSlot.Result(null, digest, at)))).isEqualTo(AccountTab.OTHER);
        when(saved.method(OWNER, SITE)).thenReturn(Optional.empty());
        assertThat(picks.afterAccountTab(entry, ACCOUNT_TAB, Optional.of(accountScreen()))).isEqualTo(AccountTab.ACCOUNT);
        verify(elements, never()).press(anyLong(), any(), any(), any());

        entry.provider.accountTried.clear();
        loggedInBefore(macs(OWNER, "홍길동", "b@example.com"));
        when(elements.digest(OWNER, ACCOUNT_TAB)).thenReturn(Optional.of(accountScreen().digest()));
        assertThat(picks.afterAccountTab(entry, ACCOUNT_TAB, Optional.of(accountScreen()))).isEqualTo(AccountTab.PRESSED);
    }
}
