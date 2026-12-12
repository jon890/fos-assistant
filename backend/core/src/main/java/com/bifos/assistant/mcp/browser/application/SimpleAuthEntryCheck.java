package com.bifos.assistant.mcp.browser.application;

import com.bifos.assistant.browser.application.BrowserTabControl;
import com.bifos.assistant.browser.application.dto.PageRead;
import com.bifos.assistant.browser.application.dto.PageReadStatus;
import com.bifos.assistant.browser.application.dto.ScreenRead;
import com.bifos.assistant.browser.login.application.LoginPages;
import com.bifos.assistant.browser.login.domain.LoginSites;
import com.bifos.assistant.browser.login.domain.OAuthRequests;
import com.bifos.assistant.browser.login.domain.type.ScreenVerdict;
import com.bifos.assistant.mcp.application.McpToolService;
import com.bifos.assistant.mcp.application.dto.McpCaller;
import com.bifos.assistant.mcp.browser.application.dto.SimpleAuthEntryVerdict;
import com.bifos.assistant.shared.error.ApiException;
import com.bifos.assistant.shared.error.ErrorCode;
import com.bifos.assistant.shared.util.ToolFailureText;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

/**
 * 간편인증 도구가 여는 항목을 대신 누르기 전의 경계다(docs/features/connectors/chat-service-connection/design.md 의 「PR8 간편인증 카드」 의 「여는 항목 누르기」, 설계
 * DECISION14).
 *
 * <p>서버가 누르는 길은 비서의 화면 조작 거절을 지나지 않으므로 여기서 다시 막는다. 로그인 화면 판단이 로그인 화면이라 한 화면에서만 누른다. 요소는 화면 읽기와 같은
 * 판정으로 다시 보고, 사람만 할 요소는 목적지가 공개 웹 주소가 아닌 링크(로그인 방식 항목이 흔히 이 모양이다)만 받는다. 화면 읽기가 결제, 금융 제출, 비밀 칸으로 분류한 요소와
 * 분류를 정하지 못한 요소는 누르지 않는다. 목적지를 아는 링크는 같은 사이트이고 OAuth 승인 주소가 아니며 플러그인이 맡지 않는 주소일 때만 누른다.
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class SimpleAuthEntryCheck {

    /** 누르지 않은 결과의 {@code status} 다. */
    public static final String REFUSED = "entry_refused";
    /** 사람만 할 요소 가운데 여는 항목으로 누를 수 있는 까닭이다. 목적지가 공개 웹 주소가 아닌 링크다. */
    private static final String BLOCKED_LINK = "blocked";
    private static final String NEXT = "여는 항목은 누르지 않는다. url 없이 browser_login_needed 로 지금 화면을 알린다";

    private final BrowserTabControl tabs;
    private final BrowserOwnedSites ownedSites;
    private final LoginPages pages;


    /**
     * 그 탭의 그 요소({@code ref}, 읽기 도구의 요소 번호)를 간편인증 도구가 눌러도 되는지 본다. 눌러도 되면 확인한 요소의 신원을, 아니면 도구 결과를 준다. 판단
     * 실행이 Hermes 를 기다리므로 트랜잭션 밖에서 부른다. 화면을 읽거나 판단하지 못하면 누르지 않는 쪽으로 끝난다.
     *
     * @throws ApiException 사람이 「직접 할게요」 로 브라우저를 쥐고 있으면 {@code BROWSER_HUMAN_HELD}
     */
    public SimpleAuthEntryVerdict check(McpCaller caller, String tabId, String ref) {
        try {
            Optional<Found> found = find(caller, tabId, ref);
            if (found.isEmpty()) {
                return SimpleAuthEntryVerdict.refused(refuse("지금 화면에서 그 요소를 확인하지 못해 누르지 않았다."));
            }
            Optional<String> why = why(found.get(), caller, tabId, ref);
            return why.isPresent() ? SimpleAuthEntryVerdict.refused(refuse(why.get())) : new SimpleAuthEntryVerdict(null, found.get().identity());
        } catch (ApiException ex) {
            if (ex.code() == ErrorCode.BROWSER_HUMAN_HELD) {
                // 사람이 브라우저를 쥐고 있다. 도구가 그 까닭을 알리게 그대로 던진다
                throw ex;
            }
            log.warn("simple auth entry check failed executionId={} kind={}", caller.executionId(), ex.code());
            return SimpleAuthEntryVerdict.refused(refuse("지금 화면을 확인하지 못해 누르지 않았다."));
        } catch (RuntimeException ex) {
            log.warn("simple auth entry check failed executionId={} kind={}", caller.executionId(), ex.getClass().getSimpleName());
            return SimpleAuthEntryVerdict.refused(refuse("지금 화면을 확인하지 못해 누르지 않았다."));
        }
    }


    private Optional<String> why(Found found, McpCaller caller, String tabId, String ref) {
        Map<String, Object> element = found.element();
        Object kind = element.get("kind");
        boolean typing = "select".equals(kind) || "textarea".equals(kind) || "editor".equals(kind)
            || ("input".equals(kind) && !Boolean.TRUE.equals(element.get("toggle")));
        if (typing) {
            return Optional.of("글자 칸이나 고를 칸이라 누르지 않았다.");
        }
        if (Boolean.TRUE.equals(element.get("human_only")) && !BLOCKED_LINK.equals(element.get("reason"))) {
            return Optional.of("사람만 할 요소(결제, 금융 제출, 비밀 칸 같은 것)라 누르지 않았다.");
        }
        if (element.get(PageRead.HREF) instanceof String href && !sameSiteLink(caller, href, found.site())) {
            return Optional.of("다른 사이트나 로그인 제공자의 승인 주소로 가는 링크라 누르지 않았다.");
        }
        ScreenVerdict verdict = pages.screen(caller.user().id(), caller.originExecution().id(), caller.originExecution().treeRootId(), tabId, false,
            List.of(ref)).verdict();
        return verdict == ScreenVerdict.LOGIN ? Optional.empty() : Optional.of("로그인 화면이 아니라 누르지 않았다.");
    }


    private boolean sameSiteLink(McpCaller caller, String href, String host) {
        Optional<String> site = LoginSites.urlSite(href);
        return site.isPresent() && site.equals(LoginSites.site(host)) && !OAuthRequests.authorize(href) && !ownedSites.owns(caller).test(href);
    }


    /** 지금 화면을 읽어 그 탭의 그 요소와 화면의 사이트를 돌려준다. 다른 탭이거나 읽지 못했거나 플러그인이 맡는 화면이면 빈 값이다. */
    private Optional<Found> find(McpCaller caller, String tabId, String ref) {
        Optional<ScreenRead> screen = ownedSites.sites(caller).map(sites -> tabs.read(caller.user().id(), caller.browserTabScope(), sites));
        if (screen.isEmpty() || screen.get().connectorId() != null || !tabId.equals(screen.get().tabId())
            || screen.get().read().status() != PageReadStatus.OK) {
            return Optional.empty();
        }
        PageRead read = screen.get().read();
        return read.element(ref).map(element -> new Found(element, read.site(), List.of(read.document(), read.identity(ref))));
    }


    private record Found(Map<String, Object> element, String site, List<Object> identity) {
    }


    private static Map<String, Object> refuse(String message) {
        return McpToolService.jsonFailure(Map.of("status", REFUSED, "message", message), ToolFailureText.alternative(REFUSED, NEXT));
    }
}
