package com.bifos.assistant.browser.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.catchThrowable;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

import com.bifos.assistant.browser.domain.BrowserFileLink;
import com.bifos.assistant.browser.domain.BrowserHealth;
import com.bifos.assistant.browser.domain.BrowserHost;
import com.bifos.assistant.browser.domain.BrowserRef;
import com.bifos.assistant.browser.domain.BrowserScreenLink;
import com.bifos.assistant.browser.domain.BrowserScreenLink.Target;
import com.bifos.assistant.browser.domain.BrowserUse;
import com.bifos.assistant.browser.domain.BrowserWindow;
import com.bifos.assistant.browser.domain.BrowserWindowLink;
import com.bifos.assistant.browser.domain.HostedBrowser;
import com.bifos.assistant.browser.domain.Opening;
import java.io.IOException;
import java.time.Duration;
import java.util.List;
import java.util.Set;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;

/**
 * {@link BrowserHost} 의 구현이 모두 지켜야 하는 계약이다. 구현마다 이 테스트를 상속해 돌린다(docs/features/browser/browser-runtime/design.md 의
 * 「계약 테스트」).
 *
 * <p>브라우저를 죽이거나 곳을 끊는 방법이 구현마다 달라, 하위 테스트가 그 준비를 내준다.
 *
 * <p>읽을 수 있는지는 {@link #show} 로 화면을 연 뒤 그 표식이 읽히는지로 본다. 켠 직후의 빈 화면은 주소가 없어 실제 브라우저 서비스가 읽기를 거절한다.
 */
@Timeout(60)
@ExtendWith(OutputCaptureExtension.class)
public abstract class BrowserHostContractTest {

    protected static final String PROFILE = "a".repeat(64);
    protected static final String OTHER_PROFILE = "b".repeat(64);
    protected static final Duration LIMIT = Duration.ofSeconds(30);
    private static final long CONVERSATION = 77L;
    private static final BrowserScreenLink.Rules RULES = new BrowserScreenLink.Rules(List.of(), Set.of(), Set.of());


    /** 구현 하나와, 그 구현이 찾은 길로 부르는 화면 포트다. */
    protected record Deployment(BrowserHost host, BrowserScreenLink screens, BrowserWindowLink windows, BrowserFileLink files) {
    }


    private Deployment now;


    /** 구현을 새로 만든다. 두 번째부터는 Control Plane 이 다시 뜬 것과 같아 앞에서 켠 브라우저가 남아 있다. */
    protected abstract Deployment boot();


    /** 다음 켜기가 실패하게 한다. */
    protected abstract void breakNextOpen();


    /** 다음 켜기가 열쇠를 넘긴 뒤 브라우저를 켜기 전에 이 일을 하게 한다. */
    protected abstract void duringNextOpen(Runnable work);


    /** 그 브라우저의 화면 글을 이 표식으로 바꾼다. */
    protected abstract void show(BrowserRef browser, String marker);


    /** 그 브라우저에 로그인 상태를 심는다. */
    protected abstract void signIn(BrowserRef browser);


    /** 심은 로그인 상태가 그 브라우저에 있는가. */
    protected abstract boolean signedIn(BrowserRef browser);


    /** 닫은 뒤에도 로그인 상태를 보관하는 구현인가. */
    protected abstract boolean keepsLogins();


    /** 서비스는 두고 Chromium 만 죽인다. */
    protected abstract void killChromium(BrowserRef browser);


    /** 서비스가 거듭 죽어 브라우저가 끝난 것으로 만든다. */
    protected abstract void breakService(BrowserRef browser);


    /** 브라우저와 Chromium 은 돌게 두고 서비스만 답하지 않게 한다. */
    protected abstract void silenceService(BrowserRef browser);


    /** 브라우저를 갖고 있는 곳이 답하지 않게 한다. 켜진 브라우저는 그대로 돈다. */
    protected abstract void disconnectHost() throws IOException;


    /** 브라우저는 도는데 부를 길이 없게 한다. */
    protected abstract void hideRoute(BrowserRef browser);


    protected abstract void restoreRoute(BrowserRef browser);


    /** 지금까지 곳에 물은 횟수다. */
    protected abstract int hostCalls();


    /** 그 브라우저가 받은 파일 동작을 모르게 한다. */
    protected abstract void forgetFiles(BrowserRef browser);


    /** 켤 때의 열쇠 삭제가 실패한 것처럼 그 프로필에 열쇠를 남긴다. 열쇠를 파일로 넘기지 않으면 아무것도 하지 않는다. */
    protected abstract void leaveKey(String profileKey) throws IOException;


    /** 그 프로필에 넘기려고 남긴 열쇠가 있는가. 열쇠를 파일로 넘기지 않으면 늘 거짓이다. */
    protected abstract boolean keyLeft(String profileKey);


    /** 밖에 드러나면 안 되는 그 브라우저의 주소와 열쇠다. */
    protected abstract List<String> secrets(BrowserRef browser);


    @BeforeEach
    void start() {
        now = boot();
    }


    @Test
    @DisplayName("1. 켜면 화면 포트로 읽을 수 있고 창은 빈 화면 하나다")
    void opensBlankReadableBrowser() {
        BrowserRef browser = open(PROFILE);

        assertThat(now.windows().windows(new Target(browser))).extracting(BrowserWindow::url).containsExactly("about:blank");
        assertThat(health(browser)).isEqualTo(BrowserHealth.USABLE);
        show(browser, "첫 화면");
        assertThat(text(browser)).contains("첫 화면");
    }


    @Test
    @DisplayName("2. 같은 프로필로 다시 켜면 번호가 다르고 앞의 브라우저는 끝나 있다")
    void reopeningReplacesBrowser() {
        BrowserRef first = open(PROFILE);
        BrowserRef second = open(PROFILE);

        assertThat(second).isNotEqualTo(first);
        assertThat(health(first)).isEqualTo(BrowserHealth.GONE);
        assertThat(now.host().list()).extracting(HostedBrowser::browser).containsExactly(second);
    }


    @Test
    @DisplayName("3. 켜기에 실패하면 던지지 않고 까닭을 답하며 남긴 것이 없다")
    void failedOpenLeavesNothing() {
        breakNextOpen();

        assertThat(now.host().open(PROFILE, LIMIT)).isInstanceOfSatisfying(Opening.NotOpened.class, failed -> assertThat(failed.reason()).isNotNull());

        assertThat(now.host().list()).isEmpty();
        assertThat(keyLeft(PROFILE)).isFalse();
    }


    @Test
    @DisplayName("4. 없는 번호를 닫거나 버려도 성공하고 두 번 닫아도 같다")
    void closingMissingBrowserSucceeds() {
        BrowserRef browser = open(PROFILE);

        now.host().close(PROFILE, browser);

        assertThatCode(() -> now.host().close(PROFILE, browser)).doesNotThrowAnyException();
        assertThatCode(() -> now.host().discard(browser)).doesNotThrowAnyException();
    }


    @Test
    @DisplayName("5. 닫은 번호의 상태는 GONE 이고 그 번호로 부른 화면 동작은 닿지 못함이다")
    void closedBrowserIsGone() {
        BrowserRef browser = open(PROFILE);

        now.host().close(PROFILE, browser);

        assertThat(health(browser)).isEqualTo(BrowserHealth.GONE);
        assertThat(now.host().locate(browser)).isFalse();
        assertThat(now.screens().read(new Target(browser), RULES)).isInstanceOf(BrowserScreenLink.Unreachable.class);
    }


    @Test
    @DisplayName("6. 목록이 프로필 식별자를 주어 번호를 잃은 뒤에도 주인을 찾을 수 있다")
    void listsProfiles() {
        BrowserRef first = open(PROFILE);
        BrowserRef second = open(OTHER_PROFILE);

        assertThat(now.host().list()).containsExactlyInAnyOrder(new HostedBrowser(first, PROFILE, true), new HostedBrowser(second, OTHER_PROFILE, true));
    }


    @Test
    @DisplayName("7. 곳에 닿지 못하면 상태와 목록이 던지고, 없는 브라우저나 빈 목록으로 답하지 않는다")
    void throwsWhenHostUnreachable() throws IOException {
        BrowserRef browser = open(PROFILE);
        now.host().close(PROFILE, browser);

        disconnectHost();

        assertThatThrownBy(() -> now.host().list()).isInstanceOf(RuntimeException.class);
        assertThatThrownBy(() -> health(browser)).isInstanceOf(RuntimeException.class);
        assertThatThrownBy(() -> now.host().locate(browser)).isInstanceOf(RuntimeException.class);
        assertThat(now.host().open(PROFILE, LIMIT)).as("켜기만 던지지 않는다").isInstanceOf(Opening.NotOpened.class);
    }


    @Test
    @DisplayName("8. Chromium 이 죽거나 서비스가 거듭 죽어 끝난 브라우저는 쓸 수 있다고 답하지 않는다")
    void reportsDeadBrowser() {
        BrowserRef silent = open(PROFILE);
        killChromium(silent);
        assertThat(health(silent)).isIn(BrowserHealth.NOT_ANSWERING, BrowserHealth.GONE);

        BrowserRef broken = open(OTHER_PROFILE);
        breakService(broken);
        assertThat(health(broken)).isEqualTo(BrowserHealth.BROKEN_DOWN);
    }


    @Test
    @DisplayName("9. 로그인 상태를 지운 뒤 켜면 앞의 것이 없고, 보관한 것이 없어도 성공한다")
    void wipesLogins() {
        assertThatCode(() -> now.host().wipe(OTHER_PROFILE)).doesNotThrowAnyException();
        BrowserRef browser = open(PROFILE);
        signIn(browser);
        assertThat(signedIn(browser)).isTrue();
        now.host().close(PROFILE, browser);

        now.host().wipe(PROFILE);

        assertThat(signedIn(open(PROFILE))).isFalse();
    }


    @Test
    @DisplayName("10. 로그인 상태를 보관하는 구현은 닫고 다시 켰을 때 그대로 남는다")
    void keepsLoginsAcrossClose() {
        assumeTrue(keepsLogins(), "로그인 상태를 보관하지 않는 구현은 이 사례를 건너뛴다");
        BrowserRef browser = open(PROFILE);
        signIn(browser);

        now.host().close(PROFILE, browser);

        assertThat(signedIn(open(PROFILE))).isTrue();
    }


    @Test
    @DisplayName("11. 한 브라우저의 번호로 다른 브라우저의 화면을 읽지 못한다")
    void readsOnlyOwnScreen() {
        BrowserRef first = open(PROFILE);
        BrowserRef second = open(OTHER_PROFILE);
        show(first, "첫 화면");
        show(second, "둘째 화면");

        assertThat(text(first)).contains("첫 화면").doesNotContain("둘째 화면");
        assertThat(text(second)).contains("둘째 화면").doesNotContain("첫 화면");
        now.host().close(PROFILE, first);
        assertThat(now.screens().read(new Target(first), RULES)).isInstanceOf(BrowserScreenLink.Unreachable.class);
    }


    @Test
    @DisplayName("12. 지원하지 않는 동작은 던지거나 성공으로 답하지 않고 지원하지 않음으로 답한다")
    void answersUnsupported() {
        BrowserRef browser = open(PROFILE);
        forgetFiles(browser);

        assertThat(now.files().latest(new Target(browser, CONVERSATION))).isInstanceOf(BrowserFileLink.Unsupported.class);
    }


    @Test
    @DisplayName("13. 번호와 예외 메시지와 로그에 주소와 열쇠가 없고 번호는 80자를 넘지 않는다")
    void hidesAddressAndKey(CapturedOutput output) throws IOException {
        BrowserRef browser = open(PROFILE);
        List<String> secrets = secrets(browser);
        assertThat(secrets).isNotEmpty();
        killChromium(browser);
        health(browser);
        disconnectHost();
        Throwable failure = catchThrowable(() -> now.host().list());

        assertThat(browser.value()).hasSizeLessThanOrEqualTo(80);
        assertThat(browser.toString()).doesNotContain(browser.value());
        assertThat(failure).isNotNull();
        for (String secret : secrets) {
            assertThat(browser.value()).doesNotContain(secret);
            assertThat(failure.toString()).doesNotContain(secret);
            assertThat(output.getAll()).doesNotContain(secret);
        }
    }


    @Test
    @DisplayName("14. 다시 뜬 뒤 앞의 브라우저를 다룰 수 있는지가 계약의 답과 같다")
    void controlsEarlierBrowsersAsAnswered() {
        BrowserRef browser = open(PROFILE);
        show(browser, "앞 화면");
        assertThat(text(browser)).contains("앞 화면");

        Deployment next = boot();

        assertThat(next.screens().read(new Target(browser), RULES)).as("길을 찾기 전이다").isInstanceOf(BrowserScreenLink.Unreachable.class);
        boolean located = next.host().locate(browser);
        if (next.host().controlsEarlierBrowsers()) {
            assertThat(located).isTrue();
            assertThat(text(next, browser)).contains("앞 화면");
        } else {
            assertThat(next.screens().read(new Target(browser), RULES)).isInstanceOf(BrowserScreenLink.Unreachable.class);
        }
    }


    @Test
    @DisplayName("15. 돌고 있지만 부를 길이 없으면 UNROUTABLE 이고, 길이 다시 생기면 화면을 읽을 수 있다")
    void reportsMissingRoute() {
        BrowserRef browser = open(PROFILE);
        show(browser, "길이 있을 때의 화면");
        hideRoute(browser);

        assertThat(now.host().locate(browser)).isFalse();
        assertThat(health(browser)).isEqualTo(BrowserHealth.UNROUTABLE);

        restoreRoute(browser);
        assertThat(now.host().locate(browser)).isTrue();
        assertThat(text(browser)).contains("길이 있을 때의 화면");
    }


    @Test
    @DisplayName("16. 길을 한 번 찾으면 화면 동작을 여러 번 해도 곳에 묻지 않고, 그사이 곳이 답하지 않아도 끝난다")
    void screensUseFoundRoute() throws IOException {
        BrowserRef browser = open(PROFILE);
        assertThat(now.host().locate(browser)).isTrue();
        int before = hostCalls();

        show(browser, "첫 화면");
        assertThat(text(browser)).contains("첫 화면");
        assertThat(text(browser)).contains("첫 화면");
        assertThat(hostCalls()).isEqualTo(before);

        disconnectHost();
        assertThat(text(browser)).contains("첫 화면");
    }


    @Test
    @DisplayName("17. 닫으면 그 프로필에 남긴 열쇠가 없고, 번호 없이 닫거나 켤 때의 열쇠 삭제가 실패했어도 같다")
    void closeRemovesLeftKey() throws IOException {
        BrowserRef browser = open(PROFILE);
        assertThat(keyLeft(PROFILE)).isFalse();

        leaveKey(PROFILE);
        now.host().close(PROFILE, browser);
        assertThat(keyLeft(PROFILE)).isFalse();

        leaveKey(PROFILE);
        now.host().close(PROFILE, null);
        assertThat(keyLeft(PROFILE)).isFalse();
    }


    @Test
    @DisplayName("18. 같은 프로필로 새 브라우저를 켜는 사이 앞의 번호를 버려도 새 브라우저의 열쇠가 남아 켜기가 끝난다")
    void discardLeavesNewKey() {
        BrowserRef first = open(PROFILE);
        duringNextOpen(() -> now.host().discard(first));

        BrowserRef second = open(PROFILE);

        show(second, "새 화면");
        assertThat(text(second)).contains("새 화면");
    }


    @Test
    @DisplayName("19. 켜진 브라우저의 서비스만 답하지 않으면 UNREACHABLE 이고, 곳까지 함께 답하지 않으면 상태가 던진다")
    void throwsWhenServiceAndHostUnreachable() throws IOException {
        BrowserRef browser = open(PROFILE);
        silenceService(browser);
        assertThat(health(browser)).isEqualTo(BrowserHealth.UNREACHABLE);

        disconnectHost();

        assertThatThrownBy(() -> health(browser)).isInstanceOf(RuntimeException.class);
    }


    private BrowserRef open(String profileKey) {
        Opening opening = now.host().open(profileKey, LIMIT);
        assertThat(opening).isInstanceOf(Opening.Opened.class);
        return ((Opening.Opened)opening).browser();
    }


    private BrowserHealth health(BrowserRef browser) {
        return now.host().health(browser, BrowserUse.AUTOMATION, false);
    }


    private String text(BrowserRef browser) {
        return text(now, browser);
    }


    private static String text(Deployment deployment, BrowserRef browser) {
        BrowserScreenLink.Reply<BrowserScreenLink.Screen> reply = deployment.screens().read(new Target(browser), RULES);
        assertThat(reply).isInstanceOf(BrowserScreenLink.Done.class);
        return ((BrowserScreenLink.Done<BrowserScreenLink.Screen>)reply).value().page().path("text").asString("");
    }
}
