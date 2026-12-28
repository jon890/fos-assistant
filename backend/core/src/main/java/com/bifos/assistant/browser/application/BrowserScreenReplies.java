package com.bifos.assistant.browser.application;

import com.bifos.assistant.browser.application.dto.PageRead;
import com.bifos.assistant.browser.application.dto.PageReadStatus;
import com.bifos.assistant.browser.application.dto.ScreenRead;
import com.bifos.assistant.browser.domain.BrowserScreenLink;
import com.bifos.assistant.browser.domain.ScreenFailure;
import com.bifos.assistant.browser.domain.CrashedTabException;
import com.bifos.assistant.browser.domain.WebHosts;
import com.bifos.assistant.browser.application.dto.PageClick;
import com.bifos.assistant.browser.domain.BrowserScreenLink.ActStep;
import com.bifos.assistant.browser.domain.BrowserScreenLink.Acted;
import com.bifos.assistant.browser.domain.BrowserScreenLink.ActedStep;
import com.bifos.assistant.browser.domain.BrowserScreenLink.Cover;
import com.bifos.assistant.browser.domain.BrowserScreenLink.PageDialogs;
import com.bifos.assistant.browser.domain.OwnedSite;
import java.util.List;
import lombok.extern.slf4j.Slf4j;
import java.util.Set;
import java.util.function.Predicate;
import lombok.AccessLevel;
import lombok.NoArgsConstructor;
import tools.jackson.databind.JsonNode;

/**
 * 브라우저 서비스가 읽기와 사진에 준 답을 도구가 쓰는 읽기 결과로 옮긴다(docs/features/browser/browser-service/design.md 의 「사이트 판정 순서와 응답」).
 * 상태가 없고 {@link BrowserTabControl} 만 부른다.
 */
@NoArgsConstructor(access = AccessLevel.PRIVATE)
@Slf4j
final class BrowserScreenReplies {

    /** 올릴 파일을 보내지 못해 조작 요청을 보내지 않았다. 서비스의 답이 아니라 {@link BrowserPageActs} 가 붙인다. */
    static final String FILE_NOT_SENT = "file_not_sent";
    /** 서비스가 아무것도 하지 않고 끝냈다고 서명해 답하는 원인 code 다. 이 밖의 실패는 단계가 됐는지 모른다. */
    static final Set<String> NOTHING_DONE = Set.of("page_changed", "tab_in_use", "blocked_site", "owned_site", "page_unreachable", "tab_crashed",
        "dialog_open", "page_waiting", FILE_NOT_SENT);


    /** 서비스의 원인 code 를 옮기기 전 읽기 결과로 옮긴다(설계의 「사이트 판정 순서와 응답」 표). */
    static ScreenRead refused(BrowserScreenLink.Refused<BrowserScreenLink.Screen> refused) {
        ScreenRead read = switch (refused.code()) {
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
            case "page_waiting" -> ScreenRead.failed(PageReadStatus.PAGE_WAITING);
            case "secret_visible" -> ScreenRead.failed(PageReadStatus.SECRET_VISIBLE);
            case "too_large" -> ScreenRead.failed(PageReadStatus.TOO_LARGE);
            case "dialog_open" -> new ScreenRead(refused.tabId(), PageRead.failed(PageReadStatus.DIALOG_OPEN), null);
            case "tab_crashed" -> throw new CrashedTabException(refused.tabId());
            default -> {
                if (refused.dialogs().closed().isEmpty()) {
                    throw failure(refused);
                }
                // 알림창을 닫은 뒤 마감에 걸렸다. 닫은 글을 잃지 않게 화면이 바뀐 것으로 알리고 다시 읽게 한다
                yield new ScreenRead(refused.tabId(), PageRead.failed(PageReadStatus.PAGE_CHANGED), null);
            }
        };
        return read.with(refused.dialogs());
    }


    /** 서명된 실패가 Chromium 연결의 끊김이면 되살리기의 끊김 신호로 세도록 그 종류를 담는다. 그 밖은 닿지 못함이다. */
    private static IllegalStateException failure(BrowserScreenLink.Refused<BrowserScreenLink.Screen> refused) {
        return switch (refused.kind()) {
            case "closed" -> new ScreenFailure(ScreenFailure.Kind.CLOSED, "");
            case "connect" -> new ScreenFailure(ScreenFailure.Kind.CONNECT, "");
            default -> new IllegalStateException("browser service failed code=" + refused.code());
        };
    }


    /** 서비스가 성공으로 답한 화면을 뒤따르는 조작까지 쓸 결과로 옮긴다. */
    static ScreenRead read(BrowserScreenLink.Screen screen) {
        PageRead read = page(screen);
        JsonNode page = screen.page();
        // 뒤따르는 조작이 같은 문서인지 서비스에 알릴 주소와 문서가 열린 시각이다. 읽기 식이 준 값 그대로다
        return read.status() != PageReadStatus.OK ? new ScreenRead(screen.tabId(), read, null)
            : page == null ? new ScreenRead(screen.tabId(), read, null).with(screen.dialogs())
                : new ScreenRead(screen.tabId(), read, null, page.path("url").asString(""), page.path("document").asString(""), page.get("login_context"), screen.dialogs(),
                    PageReadScript.rest(page), PageReadScript.unreadFrames(screen));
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
        if (rules.excludedTabIds().contains(screen.tabId())) {
            return true;
        }
        return screen.openerTabIds().stream().limit(BrowserTabControl.MAX_LOGIN_OPENER_DEPTH)
            .anyMatch(opener -> rules.busyRootTabIds().contains(opener));
    }


    /** 조작 요청의 답과 그 사이 사람이 가져갔는지다. */
    record Sent(BrowserScreenLink.Reply<Acted> reply, boolean taken) {
    }


    /**
     * 서명된 응답을 다시 판정해 믿을 수 있는 단계 수를 돌려준다. 단계마다 직전 주소가 공개 웹 주소이고 플러그인이 맡는 사이트가 아니며, 문서와 대상 줄이 보낸 것과
     * 같아야 한다. 대상 줄은 번호가 밀렸을 수 있어 종류, 이름, 사람 몫 여부, 켜짐 상태로 비교한다. 걸린 단계의 번호(0부터)가 답이고, 모두 지나면 시작한 단계 수다.
     */
    static int verified(Acted acted, ScreenRead seen, List<ActStep> steps, List<OwnedSite> ownedSites, Predicate<String> owned) {
        if (!acted.tabId().equals(seen.tabId())) {
            return 0;
        }
        for (int i = 0; i < acted.steps().size(); i++) {
            ActedStep step = acted.steps().get(i);
            String host = WebHosts.host(step.beforeUrl());
            boolean ownedSite = ownedSites.stream().anyMatch(site -> host.equals(site.host()) || host.endsWith("." + site.host()));
            if (BrowserTabControl.nonPublicAddress(step.beforeUrl()) || ownedSite || owned.test(step.beforeUrl())
                || !step.document().equals(seen.documentOpened()) || !step.target().sameAs(steps.get(i).target())) {
                return i;
            }
        }
        return acted.steps().size();
    }


    /** 서비스가 한 단계도 시작하지 않은 것이 확실한가. 답을 받지 못했거나, 시작한 뒤에도 나올 수 있는 거절과 실패면 확실하지 않다. */
    static boolean notStarted(BrowserScreenLink.Reply<Acted> reply) {
        return switch (reply) {
            case BrowserScreenLink.Unreachable<Acted> unreachable -> false;
            case BrowserScreenLink.Refused<Acted> refused -> BrowserScreenLink.TAKEN.equals(refused.code()) || NOTHING_DONE.contains(refused.code());
            case BrowserScreenLink.Done<Acted> done -> done.value().done() == 0 && done.value().steps().isEmpty()
                && !BrowserScreenLink.FAILED.equals(done.value().stopped());
        };
    }


    /** 단계 하나짜리 조작의 답을 누르기 결과로 옮긴다(설계의 「판정 순서와 응답」 표). */
    static PageClick.Status clicked(Sent sent, ScreenRead seen, ActStep step, List<OwnedSite> ownedSites, Predicate<String> owned) {
        if (sent.taken()) {
            return notStarted(sent.reply()) ? PageClick.Status.TAKEN_BEFORE : PageClick.Status.TAKEN_OVER;
        }
        return switch (sent.reply()) {
            case BrowserScreenLink.Unreachable<Acted> unreachable -> throw new IllegalStateException("page click failed");
            case BrowserScreenLink.Refused<Acted> refused -> switch (refused.code()) {
                case "page_changed", "dialog_open" -> PageClick.Status.PAGE_CHANGED;
                case "page_waiting" -> PageClick.Status.PAGE_WAITING;
                case "tab_in_use" -> PageClick.Status.UNKNOWN_TAB;
                case "blocked_site" -> PageClick.Status.NON_PUBLIC_ADDRESS;
                case "owned_site" -> PageClick.Status.OWNED_SITE;
                case "page_unreachable" -> PageClick.Status.PAGE_UNREACHABLE;
                default -> throw actFailure(refused);
            };
            case BrowserScreenLink.Done<Acted> done -> {
                Acted acted = done.value();
                if (verified(acted, seen, List.of(step), ownedSites, owned) < acted.steps().size()) {
                    log.warn("browser page click reply did not match the request");
                    yield PageClick.Status.PAGE_CHANGED;
                }
                yield acted.stopped() == null ? PageClick.Status.CLICKED : acted.cover() != null ? PageClick.Status.COVERED
                    : !BrowserScreenLink.TAKEN.equals(acted.stopped()) ? PageClick.Status.PAGE_CHANGED
                        : notStarted(done) ? PageClick.Status.TAKEN_BEFORE : PageClick.Status.TAKEN_OVER;
            }
        };
    }


    /** 누르기가 띄운 화면이 아직 다 뜨지 않았거나 할 일이 남았는가. 답을 받지 못했으면 모르므로 거짓이다. */
    static boolean loading(Sent sent) {
        return sent.reply() instanceof BrowserScreenLink.Done<Acted> done && done.value().loading();
    }


    /** 조작이 만난 창이다. 답을 받지 못했으면 없다. */
    static PageDialogs dialogs(Sent sent) {
        return switch (sent.reply()) {
            case BrowserScreenLink.Unreachable<Acted> unreachable -> PageDialogs.NONE;
            case BrowserScreenLink.Refused<Acted> refused -> refused.dialogs();
            case BrowserScreenLink.Done<Acted> done -> done.value().dialogs();
        };
    }


    /** 누르려던 요소를 덮은 요소다. 가려져서 멈춘 답이 아니면 null 이다. */
    static Cover cover(Sent sent) {
        return sent.reply() instanceof BrowserScreenLink.Done<Acted> done ? done.value().cover() : null;
    }


    /** 그 창이 지킬 창이거나 중계가 쥔 창인가. 그 창을 연 창까지 따라가는 판정은 서비스가 한다. */
    static boolean inUse(BrowserScreenLink.Rules rules, String tabId) {
        return rules.excludedTabIds().contains(tabId);
    }


    /** 표 밖의 서명된 실패다. 렌더러가 죽었으면 그 탭을 정리하게 알리고, Chromium 연결의 끊김이면 되살리기의 끊김 신호로 세도록 그 종류를 담는다. */
    static IllegalStateException actFailure(BrowserScreenLink.Refused<Acted> refused) {
        return switch (refused.code()) {
            case "tab_crashed" -> new CrashedTabException(refused.tabId());
            default -> switch (refused.kind()) {
                case "closed" -> new ScreenFailure(ScreenFailure.Kind.CLOSED, "");
                case "connect" -> new ScreenFailure(ScreenFailure.Kind.CONNECT, "");
                default -> new IllegalStateException("browser service failed code=" + refused.code());
            };
        };
    }
}
