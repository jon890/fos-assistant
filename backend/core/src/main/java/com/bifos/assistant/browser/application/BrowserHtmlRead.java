package com.bifos.assistant.browser.application;

import com.bifos.assistant.browser.application.dto.BrowserHtmlResponse;
import com.bifos.assistant.browser.application.dto.RunningBrowser;
import com.bifos.assistant.browser.application.port.BrowserUsageHandle;
import com.bifos.assistant.browser.domain.CdpConnection;
import com.bifos.assistant.browser.domain.CdpConnector;
import com.bifos.assistant.browser.domain.CdpTargets;
import com.bifos.assistant.browser.lock.application.BrowserOwnership;
import com.bifos.assistant.shared.net.PublicAddresses;
import com.bifos.assistant.shared.net.PublicUrlRejectedException;
import java.net.InetAddress;
import java.net.URI;
import java.net.UnknownHostException;
import java.util.Arrays;
import java.util.Optional;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

/** 이미 켜진 사용자 브라우저에 임시 탭을 열어 HTTPS 문서 응답 하나만 읽는다. */
@Slf4j
@Service
@RequiredArgsConstructor
public class BrowserHtmlRead {

    private static final int MAX_URL_CHARS = 2048;

    private final BrowserTabControl tabs;
    private final BrowserOwnership owners;
    private final BrowserLoginHold loginHold;
    private final CdpTargets targets;
    private final CdpConnector connector;
    private final BrowserAgentTabs agentTabs;
    private final BrowserUsage usage;
    private final BrowserCurrentScreen screens;


    public BrowserHtmlResponse read(Long userId, String url) {
        Optional<RunningBrowser> running = tabs.running(userId);
        if (running.isEmpty() || owners.human(userId) || loginHold.held(userId)) {
            return BrowserHtmlResponse.unavailable();
        }
        try {
            URI page = publicPage(url);
            if (BrowserTabControl.nonPublicAddress(page.toString())) {
                return BrowserHtmlResponse.blocked();
            }
            return readInTab(running.get(), page);
        } catch (PublicUrlRejectedException | IllegalArgumentException ex) {
            return BrowserHtmlResponse.blocked();
        } catch (UnknownHostException ex) {
            return BrowserHtmlResponse.blocked();
        } catch (RuntimeException ex) {
            log.warn("browser document read failed kind={}", ex.getClass().getSimpleName());
            return BrowserHtmlResponse.failed();
        }
    }


    BrowserHtmlResponse readInTab(RunningBrowser running, URI page) {
        Long browserId = running.browser().id();
        URI cdp = running.cdp();
        try (BrowserUsageHandle ignored = usage.open(browserId)) {
            String tabId = screens.openTemporary(browserId, cdp);
            // CDP 를 떼기 전에 멈춰 둔 탭을 닫는다. 연결에 실패해도 같은 탭을 정리한다.
            CdpConnection connection = null;
            try (BrowserUsageHandle held = agentTabs.hold(browserId, tabId)) {
                try {
                    BrowserDocumentResponse reader = new BrowserDocumentResponse();
                    connection = connector.connect(cdp, tabId, reader::onEvent, reader::onClose);
                    return reader.read(connection, page);
                } finally {
                    closeTab(cdp, tabId, connection);
                }
            }
        }
    }


    private void closeTab(URI cdp, String tabId, CdpConnection connection) {
        try {
            targets.close(cdp, tabId);
        } finally {
            if (connection != null) {
                connection.close();
            }
        }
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
