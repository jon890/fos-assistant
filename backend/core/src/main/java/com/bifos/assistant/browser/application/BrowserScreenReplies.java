package com.bifos.assistant.browser.application;

import com.bifos.assistant.browser.application.dto.PageRead;
import com.bifos.assistant.browser.application.dto.PageReadStatus;
import com.bifos.assistant.browser.application.dto.ScreenRead;
import com.bifos.assistant.browser.domain.BrowserScreenLink;
import com.bifos.assistant.browser.domain.CdpFailure;
import com.bifos.assistant.browser.domain.CrashedTabException;
import com.bifos.assistant.browser.domain.WebHosts;
import java.util.function.Predicate;
import lombok.AccessLevel;
import lombok.NoArgsConstructor;

/**
 * 브라우저 서비스가 읽기와 사진에 준 답을 도구가 쓰는 읽기 결과로 옮긴다(docs/features/browser/browser-service/design.md 의 「사이트 판정 순서와 응답」).
 * 상태가 없고 {@link BrowserTabControl} 만 부른다.
 */
@NoArgsConstructor(access = AccessLevel.PRIVATE)
final class BrowserScreenReplies {

    /** 서비스의 원인 code 를 옮기기 전 읽기 결과로 옮긴다(설계의 「사이트 판정 순서와 응답」 표). */
    static ScreenRead refused(BrowserScreenLink.Refused<BrowserScreenLink.Screen> refused) {
        return switch (refused.code()) {
            case "blocked_site" -> ScreenRead.failed(PageReadStatus.NON_PUBLIC_ADDRESS);
            case "owned_site" -> {
                if (refused.connectorId().isEmpty()) {
                    throw new IllegalStateException("browser service owner is unknown");
                }
                yield new ScreenRead(null, PageRead.failed(PageReadStatus.PAGE_CHANGED), refused.connectorId());
            }
            case "tab_in_use" -> ScreenRead.failed(PageReadStatus.UNKNOWN_TAB);
            case "page_changed" -> ScreenRead.failed(PageReadStatus.PAGE_CHANGED);
            case "page_unreachable" -> ScreenRead.failed(PageReadStatus.PAGE_UNREACHABLE);
            case "secret_visible" -> ScreenRead.failed(PageReadStatus.SECRET_VISIBLE);
            case "too_large" -> ScreenRead.failed(PageReadStatus.TOO_LARGE);
            case "tab_crashed" -> throw new CrashedTabException(refused.tabId());
            default -> throw failure(refused);
        };
    }


    /** 서명된 실패가 Chromium 연결의 끊김이면 되살리기의 끊김 신호로 세도록 그 종류를 담는다. 그 밖은 닿지 못함이다. */
    private static IllegalStateException failure(BrowserScreenLink.Refused<BrowserScreenLink.Screen> refused) {
        return switch (refused.kind()) {
            case "closed" -> new CdpFailure(CdpFailure.Kind.CLOSED, "");
            case "connect" -> new CdpFailure(CdpFailure.Kind.CONNECT, "");
            default -> new IllegalStateException("browser service failed code=" + refused.code());
        };
    }


    /** 서비스가 성공으로 답한 화면의 주소를 다시 보고 읽기 결과로 옮긴다. 읽기 식이 돈 문서와 읽은 뒤의 주소가 고른 창의 사이트가 아니면 내용을 버린다. */
    static PageRead page(BrowserScreenLink.Screen screen) {
        Predicate<String> readable = url -> !BrowserTabControl.nonPublicAddress(url);
        if (!readable.test(screen.beforeUrl()) || !readable.test(screen.afterUrl())) {
            return PageRead.failed(PageReadStatus.PAGE_CHANGED);
        }
        String site = WebHosts.host(screen.beforeUrl());
        boolean same = readable.test(screen.documentUrl()) && site.equals(WebHosts.host(screen.documentUrl()))
            && site.equals(WebHosts.host(screen.afterUrl()));
        if (!same) {
            return PageRead.failed(PageReadStatus.PAGE_CHANGED);
        }
        return screen.image() == null ? PageReadScript.parseValue(screen.page(), site, readable) : PageRead.image(site, screen.image());
    }


    /** 그 화면이 지킬 창이거나 중계나 로그인이 쥔 창, 또는 그 창이 연 창인가. */
    static boolean inUse(BrowserScreenLink.Rules rules, BrowserScreenLink.Screen screen) {
        if (rules.excludedTabIds().contains(screen.tabId()) || rules.relayTabIds().contains(screen.tabId())) {
            return true;
        }
        return screen.openerTabIds().stream().limit(BrowserTabControl.MAX_LOGIN_OPENER_DEPTH)
            .anyMatch(opener -> rules.relayTabIds().contains(opener) || rules.loginTabIds().contains(opener));
    }
}
