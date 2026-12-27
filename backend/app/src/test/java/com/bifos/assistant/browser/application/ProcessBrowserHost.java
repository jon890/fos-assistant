package com.bifos.assistant.browser.application;

import com.bifos.assistant.browser.domain.BrowserHealth;
import com.bifos.assistant.browser.domain.BrowserHost;
import com.bifos.assistant.browser.domain.BrowserRef;
import com.bifos.assistant.browser.domain.BrowserUse;
import com.bifos.assistant.browser.domain.HostedBrowser;
import com.bifos.assistant.browser.domain.HostedVersion;
import com.bifos.assistant.browser.domain.Opening;
import com.bifos.assistant.browser.domain.ServiceState;
import com.bifos.assistant.browser.domain.ServiceVersion;
import com.bifos.assistant.browser.service.application.port.BrowserServiceChecks;
import com.bifos.assistant.browser.service.application.port.BrowserServiceKeys;
import com.bifos.assistant.browser.service.application.port.BrowserServiceRoutes;
import com.bifos.assistant.browser.service.application.dto.ServiceRoute;
import com.bifos.assistant.browser.service.domain.ServiceKeys;
import java.net.URI;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;

/**
 * Docker 없이 Chromium 과 브라우저 서비스를 이 프로세스의 자식으로 띄우는 {@link BrowserHost} 의 둘째 구현이다. 계약이 Docker 에만 맞는 뜻을 갖지 않는지
 * 확인하려고 테스트에만 둔다(docs/features/browser/browser-runtime/design.md 의 「둘째 구현」). 운영에 싣지 않는다.
 *
 * <p>화면과 창, 파일 동작은 운영의 화면 구현을 고치지 않고 그대로 쓴다. 이 클래스가 새로 갖는 것은 켜고 닫는 방법, 번호의 모양, 길을 찾는 방법이다.
 */
@Slf4j
@RequiredArgsConstructor
final class ProcessBrowserHost implements BrowserHost {

    private static final long POLL_MILLIS = 50;

    private final BrowserProcesses processes;
    private final Routes routes;
    private final BrowserServiceKeys keys;
    private final BrowserServiceChecks service;


    @Override
    public Opening open(String profileKey, Duration limit) {
        // 컨테이너 번호와 다른 모양이다. 부르는 쪽이 번호를 풀어 읽거나 주소에 끼워 넣으면 드러나게 한글과 빈칸, 빗금을 넣는다
        BrowserRef browser = new BrowserRef("이 컴퓨터의 브라우저/" + UUID.randomUUID());
        Opening.Reason reason = Opening.Reason.FAILED;
        try {
            for (HostedBrowser hosted : processes.list()) {
                if (hosted.profileKey().equals(profileKey)) {
                    discard(hosted.browser());
                }
            }
            processes.start(browser, profileKey, ServiceKeys.keyLine(keys.key(browser)));
            Optional<Opening.Reason> notReady = awaitReady(browser, System.nanoTime() + limit.toNanos());
            if (notReady.isEmpty()) {
                return new Opening.Opened(browser);
            }
            reason = notReady.get();
        } catch (RuntimeException ex) {
            log.warn("browser process start failed kind={}", ex.getClass().getSimpleName());
        }
        try {
            discard(browser);
        } catch (RuntimeException ex) {
            log.warn("browser process cleanup failed kind={}", ex.getClass().getSimpleName());
        }
        return new Opening.NotOpened(reason);
    }


    /** 서비스가 준비되면 복원된 탭을 닫고 Chromium 에 붙기를 기다린다. */
    private Optional<Opening.Reason> awaitReady(BrowserRef browser, long deadline) {
        boolean trimmed = false;
        ServiceState last = ServiceState.UNREACHABLE;
        while (System.nanoTime() < deadline) {
            Optional<BrowserProcesses.View> seen = processes.look(browser);
            if (seen.isEmpty() || seen.get().broken() || !seen.get().chromiumAlive()) {
                return Optional.of(Opening.Reason.EXITED);
            }
            if (!trimmed && remember(browser, seen)) {
                last = service.state(browser, BrowserUse.STARTUP, false);
                if (last == ServiceState.READY) {
                    service.trim(browser);
                    trimmed = true;
                }
            }
            if (trimmed && service.attached(browser)) {
                return Optional.empty();
            }
            pause();
        }
        return Optional.of(last == ServiceState.CHROMIUM_DOWN ? Opening.Reason.TIMED_OUT : Opening.Reason.SERVICE_NOT_READY);
    }


    @Override
    public void close(String profileKey, BrowserRef browser) {
        // 열쇠를 파일로 넘기지 않아 번호가 없으면 할 일이 없다
        if (browser != null) {
            processes.stop(browser, true);
            routes.ports.remove(browser);
        }
    }


    @Override
    public void discard(BrowserRef browser) {
        processes.stop(browser, false);
        routes.ports.remove(browser);
    }


    @Override
    public List<HostedBrowser> list() {
        return processes.list();
    }


    @Override
    public boolean locate(BrowserRef browser) {
        return remember(browser, processes.look(browser));
    }


    private boolean remember(BrowserRef browser, Optional<BrowserProcesses.View> seen) {
        Integer port = seen.map(BrowserProcesses.View::servicePort).orElse(null);
        if (port == null) {
            routes.ports.remove(browser);
            return false;
        }
        routes.ports.put(browser, port);
        return true;
    }


    @Override
    public BrowserHealth health(BrowserRef browser, BrowserUse use, boolean waitForRecovery) {
        if (!routes.ports.containsKey(browser)) {
            Optional<BrowserHealth> lost = withoutRoute(browser);
            if (lost.isPresent()) {
                return lost.get();
            }
        }
        return switch (service.state(browser, use, waitForRecovery)) {
            case READY -> BrowserHealth.USABLE;
            case CHROMIUM_DOWN -> BrowserHealth.NOT_ANSWERING;
            case MISMATCH, STALE -> BrowserHealth.OUTDATED;
            case UNREACHABLE -> withoutRoute(browser).orElse(BrowserHealth.UNREACHABLE);
        };
    }


    private Optional<BrowserHealth> withoutRoute(BrowserRef browser) {
        Optional<BrowserProcesses.View> seen = processes.look(browser);
        if (seen.isEmpty()) {
            return Optional.of(BrowserHealth.GONE);
        }
        if (seen.get().broken()) {
            return Optional.of(BrowserHealth.BROKEN_DOWN);
        }
        return seen.get().servicePort() == null ? Optional.of(BrowserHealth.UNROUTABLE) : Optional.empty();
    }


    @Override
    public HostedVersion version(BrowserRef browser) {
        ServiceVersion version = locate(browser) ? service.version(browser) : ServiceVersion.UNREACHABLE;
        return new HostedVersion(null, version.commit(), version.reachable());
    }


    @Override
    public void wipe(String profileKey) {
        processes.wipe(profileKey);
    }


    @Override
    public boolean controlsEarlierBrowsers() {
        return keys.persistent();
    }


    private static void pause() {
        try {
            Thread.sleep(POLL_MILLIS);
        } catch (InterruptedException ex) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException("interrupted while waiting for the browser", ex);
        }
    }


    /** 찾아 둔 서비스의 자리다. 화면 구현이 이 창구로만 읽는다. */
    @RequiredArgsConstructor
    static final class Routes implements BrowserServiceRoutes {

        private final BrowserServiceKeys keys;
        private final Map<BrowserRef, Integer> ports = new ConcurrentHashMap<>();


        @Override
        public Optional<ServiceRoute> route(BrowserRef browser) {
            return Optional.ofNullable(ports.get(browser)).map(port -> new ServiceRoute(
                URI.create("http://127.0.0.1:" + port), URI.create("ws://127.0.0.1:" + port), keys.key(browser)));
        }
    }
}
