package com.bifos.assistant.mcp.browser.application;

import com.bifos.assistant.browser.application.BrowserTabControl;
import com.bifos.assistant.browser.application.dto.PageRead;
import com.bifos.assistant.browser.application.dto.PageReadStatus;
import com.bifos.assistant.browser.application.dto.ScreenRead;
import com.bifos.assistant.browser.domain.BrowserScreenLink;
import com.bifos.assistant.browser.domain.OwnedSite;
import com.bifos.assistant.browser.login.application.LoginPages;
import com.bifos.assistant.browser.login.domain.LoginSites;
import com.bifos.assistant.browser.login.domain.OAuthRequests;
import com.bifos.assistant.browser.login.domain.type.ScreenVerdict;
import com.bifos.assistant.mcp.application.McpToolService;
import com.bifos.assistant.mcp.application.dto.McpCaller;
import com.bifos.assistant.mcp.browser.application.dto.SimpleAuthEntryChecked;
import com.bifos.assistant.shared.error.ApiException;
import com.bifos.assistant.shared.error.ErrorCode;
import com.bifos.assistant.shared.util.ToolFailureText;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.function.Predicate;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

/**
 * 간편인증 도구가 여는 항목 요청을 받기 전의 경계다(docs/features/connectors/chat-service-connection/design.md 의 「PR8 간편인증 카드」 의 「여는 항목 요청」,
 * 설계 DECISION14).
 *
 * <p>로그인 화면 판단이 로그인 화면이라 한 화면의 요소만 받는다. 요소는 화면 읽기와 같은 판정으로 다시 보고, 사람만 할 요소는 목적지가 공개 웹 주소가 아닌
 * 링크(로그인 방식 항목이 흔히 이 모양이다)만 받는다. 화면 읽기가 결제, 금융 제출, 비밀 칸으로 분류한 요소와 분류를 정하지 못한 요소, 글자 칸과 고를 칸은 받지
 * 않는다. 목적지를 아는 링크는 같은 사이트이고 OAuth 승인 주소가 아니며 플러그인이 맡지 않는 주소일 때만 받는다. 받은 항목은 {@link SimpleAuthEntryOpener}
 * 가 브라우저 서비스에 시켜 한 번 누르고, 서비스도 누르기 직전에 같은 경계를 다시 본다.
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class SimpleAuthEntryCheck {

    /** 여는 항목으로 받지 않은 결과의 {@code status} 다. */
    public static final String REFUSED = "entry_refused";
    /** 사람만 할 요소 가운데 여는 항목으로 받는 까닭이다. 목적지가 공개 웹 주소가 아닌 링크다. */
    private static final String BLOCKED_LINK = "blocked";
    private static final String NEXT = "url 없이 browser_login_needed 로 지금 화면을 알린다";

    private final BrowserTabControl tabs;
    private final BrowserOwnedSites ownedSites;
    private final LoginPages pages;
    private final BrowserPurchaseGrant purchase;


    /**
     * 그 탭의 그 요소({@code ref}, 읽기 도구의 요소 번호)가 간편인증 화면을 여는 항목으로 받을 만하면 확인한 화면과 요소이고, 아니면 도구 결과가 든 거절이다. 판단
     * 실행이 Hermes 를 기다리므로 트랜잭션 밖에서 부른다. 화면을 읽거나 판단하지 못하면 받지 않는 쪽으로 끝난다.
     *
     * @throws ApiException 사람이 카드로 브라우저를 넘겨받아 쥐고 있으면 {@code BROWSER_HUMAN_HELD}
     */
    public SimpleAuthEntryChecked check(McpCaller caller, String tabId, String ref) {
        try {
            Optional<Found> found = find(caller, tabId, ref);
            if (found.isEmpty()) {
                return SimpleAuthEntryChecked.refused(refuse("지금 화면에서 그 요소를 확인하지 못했다."));
            }
            Optional<String> why = why(found.get(), caller, tabId, ref);
            if (why.isPresent()) {
                return SimpleAuthEntryChecked.refused(refuse(why.get()));
            }
            Optional<String> site = LoginSites.site(found.get().site());
            Optional<BrowserScreenLink.ActTarget> target = found.get().seen().read().target(ref);
            if (site.isEmpty() || target.isEmpty()) {
                return SimpleAuthEntryChecked.refused(refuse("지금 화면에서 그 요소를 확인하지 못했다."));
            }
            Predicate<String> owned = ownedSites.owns(caller);
            return new SimpleAuthEntryChecked(null, found.get().seen(), ref, target.get(), site.get(), found.get().ownedSites(),
                url -> inside(url, site.get(), owned));
        } catch (ApiException ex) {
            if (ex.code() == ErrorCode.BROWSER_HUMAN_HELD) {
                // 사람이 브라우저를 쥐고 있다. 도구가 그 까닭을 알리게 그대로 던진다
                throw ex;
            }
            log.warn("simple auth entry check failed executionId={} kind={}", caller.executionId(), ex.code());
            return SimpleAuthEntryChecked.refused(refuse("지금 화면을 확인하지 못했다."));
        } catch (RuntimeException ex) {
            log.warn("simple auth entry check failed executionId={} kind={}", caller.executionId(), ex.getClass().getSimpleName());
            return SimpleAuthEntryChecked.refused(refuse("지금 화면을 확인하지 못했다."));
        }
    }


    private Optional<String> why(Found found, McpCaller caller, String tabId, String ref) {
        Map<String, Object> element = found.element();
        Object kind = element.get("kind");
        boolean typing = "select".equals(kind) || "textarea".equals(kind) || "editor".equals(kind)
            || ("input".equals(kind) && !Boolean.TRUE.equals(element.get("toggle")));
        if (typing) {
            return Optional.of("글자 칸이나 고를 칸이라 여는 항목으로 받지 않았다.");
        }
        if (Boolean.TRUE.equals(element.get("human_only")) && !BLOCKED_LINK.equals(element.get("reason"))) {
            return Optional.of("사람만 할 요소(결제, 금융 제출, 비밀 칸 같은 것)라 여는 항목으로 받지 않았다.");
        }
        if (element.get(PageRead.HREF) instanceof String href
            && !LoginSites.site(found.site()).map(site -> inside(href, site, ownedSites.owns(caller))).orElse(false)) {
            return Optional.of("다른 사이트나 로그인 제공자의 승인 주소로 가는 링크라 여는 항목으로 받지 않았다.");
        }
        ScreenVerdict verdict = pages.screen(caller.browserKey(), caller.originExecution().id(), caller.originExecution().treeRootId(), tabId, false,
            List.of(ref)).verdict();
        return verdict == ScreenVerdict.LOGIN ? Optional.empty() : Optional.of("로그인 화면이 아니라 여는 항목으로 받지 않았다.");
    }


    /**
     * 그 주소가 여는 항목의 경계 안인가. 그 사이트의 공개 웹 주소이고 OAuth 승인 주소가 아니며 플러그인이 맡지 않아야 한다. 링크의 목적지와, 서버가 누르기 직전과
     * 누른 뒤의 주소가 이 경계를 쓴다.
     */
    private static boolean inside(String url, String site, Predicate<String> owned) {
        return !BrowserTabControl.nonPublicAddress(url) && LoginSites.urlSite(url).filter(site::equals).isPresent() && !OAuthRequests.authorize(url)
            && !owned.test(url);
    }


    /** 지금 화면을 읽어 그 탭의 그 요소와 화면의 사이트를 돌려준다. 다른 탭이거나 읽지 못했거나 플러그인이 맡는 화면이면 빈 값이다. */
    private Optional<Found> find(McpCaller caller, String tabId, String ref) {
        Optional<List<OwnedSite>> sites = ownedSites.sites(caller);
        Optional<ScreenRead> screen = sites.map(each -> tabs.readLeavingAlerts(caller.browserKey(), caller.browserTabScope(), each));
        screen.ifPresent(seen -> purchase.guard(caller, seen));
        if (screen.isEmpty() || screen.get().connectorId() != null || !tabId.equals(screen.get().tabId())
            || screen.get().read().status() != PageReadStatus.OK) {
            return Optional.empty();
        }
        PageRead read = screen.get().read();
        return read.element(ref).map(element -> new Found(element, read.site(), screen.get(), sites.get()));
    }


    private record Found(Map<String, Object> element, String site, ScreenRead seen, List<OwnedSite> ownedSites) {
    }


    private static Map<String, Object> refuse(String message) {
        return McpToolService.jsonFailure(Map.of("status", REFUSED, "message", message), ToolFailureText.alternative(REFUSED, NEXT));
    }
}
