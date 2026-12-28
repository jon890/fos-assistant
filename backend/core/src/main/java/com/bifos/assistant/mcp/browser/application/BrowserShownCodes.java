package com.bifos.assistant.mcp.browser.application;

import com.bifos.assistant.browser.application.BrowserTabControl;
import com.bifos.assistant.browser.application.dto.PageRead;
import com.bifos.assistant.browser.application.dto.PageReadStatus;
import com.bifos.assistant.browser.application.dto.ScreenRead;
import com.bifos.assistant.browser.login.domain.LoginSites;
import com.bifos.assistant.mcp.application.dto.McpCaller;
import com.bifos.assistant.shared.error.ApiException;
import com.bifos.assistant.shared.error.ErrorCode;
import java.time.Duration;
import java.util.Optional;
import java.util.function.Predicate;
import java.util.regex.Pattern;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;

/** 로그인 카드를 띄우기 직전에 사이트가 휴대폰 앱에 넣으라고 띄운 코드를 읽는다. 로그인 알림과 서비스 연결이 함께 쓴다. */
@Slf4j
@Component
@RequiredArgsConstructor
public class BrowserShownCodes {
    /** 코드를 함께 줄 때 비서에게 알리는 글이다. */
    public static final String TELL = "code 는 사이트가 휴대폰 앱에 넣으라고 띄운 숫자다. 답의 첫 줄에 code 를 굵게 그대로 적고, 어느 앱의 어느 메뉴에 넣는지 알린다. "
        + "코드를 읽지 못했다거나 카드에서 확인하라고 하지 않는다. 코드를 기억이나 다른 도구에 적지 않는다. ";
    /** 앱에 넣을 코드나 인증번호를 말하는 글이다. 이 글이 있는데 코드가 없으면 사이트가 아직 불러오는 중일 수 있다. */
    private static final Pattern CODE_NAME = Pattern.compile("인증\\s*코드|인증\\s*번호|숫자\\s*코드|verification code", Pattern.CASE_INSENSITIVE);
    private static final int CODE_READS = 5;
    private static final Duration CODE_GAP = Duration.ofMillis(600);
    private final BrowserTabControl tabs;
    private final BrowserOwnedSites ownedSites;
    private final BrowserPurchaseGrant purchase;


    /**
     * 사이트가 앱에 넣으라고 띄운 코드다. 비서가 화면을 읽은 순간에는 창이 아직 불러오는 중이라 코드가 없을 수 있어, 카드를 띄우기 직전에 서버가 한 번 더 읽는다. 코드를
     * 말하는 글이 있는데 코드가 아직 없으면 짧게 기다린다. 그 사이 다른 사이트로 옮겨 간 화면의 코드는 주지 않는다. 읽지 못해도 카드는 그대로 띄우므로 빈 값이다.
     *
     * @throws ApiException 그 사이 사람이 화면을 가져갔으면 {@code BROWSER_HUMAN_HELD}. 카드를 띄우지 않고 차례를 기다린다
     */
    public Optional<String> read(McpCaller caller, String tabId, String site) {
        return read(caller, tabId, site::equals);
    }


    /**
     * {@link #read(McpCaller, String, String)} 와 같고 사이트를 정하지 않는다. 화면을 사람에게 넘기기 전처럼 어느 사이트인지 따로 판단하지 않은 탭에 쓴다.
     *
     * @throws ApiException 그 사이 사람이 화면을 가져갔으면 {@code BROWSER_HUMAN_HELD}
     */
    public Optional<String> read(McpCaller caller, String tabId) {
        return read(caller, tabId, site -> true);
    }


    private Optional<String> read(McpCaller caller, String tabId, Predicate<String> onSite) {
        try {
            for (int left = CODE_READS; left > 0; left--) {
                Optional<PageRead> read = ownedSites.sites(caller).map(sites -> {
                    ScreenRead seen = tabs.readLeavingAlerts(caller.browserKey(), caller.browserTabScope(), sites);
                    purchase.guard(caller, seen);
                    return seen;
                })
                    .filter(seen -> seen.connectorId() == null && tabId.equals(seen.tabId()) && seen.read().status() == PageReadStatus.OK
                        && LoginSites.site(seen.read().site()).filter(onSite).isPresent())
                    .map(ScreenRead::read);
                Optional<String> code = read.flatMap(PageRead::codeForApp);
                if (code.isPresent() || left == 1 || read.filter(seen -> CODE_NAME.matcher(seen.text()).find()).isEmpty()) {
                    log.info("browser login code read executionId={} shown={} reads={}", caller.executionId(), code.isPresent(), CODE_READS - left + 1);
                    return code;
                }
                Thread.sleep(CODE_GAP);
            }
        } catch (InterruptedException ex) {
            Thread.currentThread().interrupt();
        } catch (RuntimeException ex) {
            if (ex instanceof ApiException held && held.code() == ErrorCode.BROWSER_HUMAN_HELD) {
                throw held;
            }
            log.warn("browser login code read failed executionId={} kind={}", caller.executionId(), ex.getClass().getSimpleName());
        }
        return Optional.empty();
    }
}
