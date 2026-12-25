package com.bifos.assistant.browser.application;

import com.bifos.assistant.browser.domain.BrowserKey;
import com.bifos.assistant.browser.application.dto.BrowserHtmlResponse;
import com.bifos.assistant.browser.application.dto.RunningBrowser;
import com.bifos.assistant.browser.application.port.BrowserUsageHandle;
import com.bifos.assistant.browser.lock.application.BrowserOwnership;
import com.bifos.assistant.shared.net.PublicAddresses;
import com.bifos.assistant.shared.net.PublicUrlRejectedException;
import java.net.InetAddress;
import com.bifos.assistant.browser.domain.BrowserScreenLink;
import com.bifos.assistant.browser.domain.OwnedSite;
import java.net.URI;
import java.util.List;
import java.util.Objects;
import java.net.UnknownHostException;
import java.util.Arrays;
import java.util.Optional;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

/**
 * 이미 켜진 사용자 브라우저에서 HTTPS 문서 응답 하나만 읽는다. 임시 탭을 열고 첫 응답을 받고 닫는 일은 브라우저 서비스가 한다
 * (docs/features/browser/browser-service/design.md 의 「2단계 읽는 동작」). 주소와 이름 풀이, 사람 차지와 로그인 잠금은 서비스를 부르기 전에 여기서 본다.
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class BrowserHtmlRead {

    private static final int MAX_URL_CHARS = 2048;

    private final BrowserTabControl tabs;
    private final BrowserOwnership owners;
    private final BrowserLoginHold loginHold;
    private final BrowserUsage usage;
    private final BrowserScreenLink service;


    /**
     * @param ownedSites 플러그인이 맡는 사이트. 서비스가 실제로 가로챈 주소를 이 목록으로 다시 본다
     */
    public BrowserHtmlResponse read(BrowserKey browserKey, String url, List<OwnedSite> ownedSites) {
        Optional<RunningBrowser> running = tabs.running(browserKey);
        if (running.isEmpty() || owners.human(browserKey.userId()) || loginHold.held(browserKey.userId())) {
            return BrowserHtmlResponse.unavailable();
        }
        try {
            URI page = publicPage(url);
            if (BrowserTabControl.nonPublicAddress(page.toString())) {
                return BrowserHtmlResponse.blocked();
            }
            BrowserHtmlResponse response = readInService(running.get(), page, ownedSites);
            // 읽는 사이 사람이 가져갔으면 결과를 주지 않는다
            return owners.human(browserKey.userId()) ? BrowserHtmlResponse.unavailable() : response;
        } catch (PublicUrlRejectedException | IllegalArgumentException ex) {
            return BrowserHtmlResponse.blocked();
        } catch (UnknownHostException ex) {
            return BrowserHtmlResponse.blocked();
        } catch (RuntimeException ex) {
            log.warn("browser document read failed kind={}", ex.getClass().getSimpleName());
            return BrowserHtmlResponse.failed();
        }
    }


    /** 서비스에 문서 한 건을 시키고 답을 결과로 옮긴다. 주소와 이름 풀이는 부른 쪽이 이미 봤다. */
    BrowserHtmlResponse readInService(RunningBrowser running, URI page, List<OwnedSite> ownedSites) {
        BrowserScreenLink.Reply<BrowserScreenLink.Document> reply;
        try (BrowserUsageHandle ignored = usage.open(running.browser().id())) {
            reply = service.document(new BrowserScreenLink.Target(running.browser().containerId(), running.cdp()), page.toString(), ownedSites);
        }
        return switch (reply) {
            case BrowserScreenLink.Refused<BrowserScreenLink.Document> refused -> {
                boolean blocked = "blocked_site".equals(refused.code()) || "owned_site".equals(refused.code());
                if (!blocked) {
                    log.warn("browser document read failed code={}", refused.code());
                }
                yield blocked ? BrowserHtmlResponse.blocked() : BrowserHtmlResponse.failed();
            }
            case BrowserScreenLink.Unreachable<BrowserScreenLink.Document> unreachable -> BrowserHtmlResponse.failed();
            case BrowserScreenLink.Done<BrowserScreenLink.Document> done -> {
                BrowserScreenLink.Document document = done.value();
                // 서비스가 받은 문서가 요청한 주소의 것인지 다시 본다
                if (!matches(page, document.afterUrl())) {
                    yield BrowserHtmlResponse.blocked();
                }
                yield BrowserHtmlResponse.response(document.afterUrl(), document.status(), document.location(), document.html(), document.contentType());
            }
        };
    }


    private static boolean matches(URI expected, String url) {
        URI actual;
        try {
            actual = URI.create(url);
        } catch (IllegalArgumentException ex) {
            return false;
        }
        String expectedPath = expected.getRawPath().isEmpty() ? "/" : expected.getRawPath();
        return "https".equals(actual.getScheme()) && expected.getHost().equals(actual.getHost())
            && (actual.getPort() == -1 || actual.getPort() == 443) && actual.getRawUserInfo() == null && actual.getRawFragment() == null
            && expectedPath.equals(actual.getRawPath()) && Objects.equals(expected.getRawQuery(), actual.getRawQuery());
    }


    private static URI publicPage(String url) throws UnknownHostException {
        if (url == null || url.length() > MAX_URL_CHARS || url.indexOf('\\') >= 0) {
            throw new IllegalArgumentException("invalid document URL");
        }
        URI page = URI.create(PublicAddresses.asciiEncoded(url));
        String host = PublicAddresses.checkUrl(page, false);
        InetAddress[] addresses = InetAddress.getAllByName(host);
        if (addresses.length == 0 || !Arrays.stream(addresses).allMatch(PublicAddresses::isPublic)) {
            throw new IllegalArgumentException("document host is not public");
        }
        return page;
    }
}
