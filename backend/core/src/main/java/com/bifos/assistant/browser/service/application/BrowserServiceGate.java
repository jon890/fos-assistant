package com.bifos.assistant.browser.service.application;

import com.bifos.assistant.browser.domain.BrowserProfileStore;
import com.bifos.assistant.browser.domain.BrowserServiceLink;
import com.bifos.assistant.browser.domain.BrowserUse;
import com.bifos.assistant.browser.domain.ServiceState;
import com.bifos.assistant.browser.service.application.dto.ServiceReply;
import com.bifos.assistant.browser.service.domain.ServiceKeys;
import com.bifos.assistant.browser.service.domain.ServiceOperation;
import java.time.LocalDate;
import java.net.URI;
import java.time.Duration;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;
import tools.jackson.databind.JsonNode;

/**
 * 켜기와 되살리기가 브라우저 서비스에 묻는 것을 서비스 동작으로 옮긴다
 * (docs/features/browser/browser-service/design.md 의 「버전 맞추기」, 「켜기와 살아 있음 확인」).
 *
 * <p>쓰려는 쪽마다 쓰는 동작의 목록을 여기 한 곳에 둔다. 단계마다 Control Plane PR 이 이 목록에 더한다. 서명이 확인된 준비 응답의 동작
 * 목록에 이 목록이 모두 있어야 맞는 브라우저다.
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class BrowserServiceGate implements BrowserServiceLink {

    /**
     * 사람의 원격 화면은 서비스로 옮기기 전까지 CDP 로 돌아 목록이 비어 있다. 원격 화면이 지금 화면을 물을 때 쓰는 {@code screen.tabs} 는 실패하면 중계의 목록으로
     * 이어 가므로 사람 쪽 목록에 넣지 않는다.
     */
    static final Map<BrowserUse, Set<ServiceOperation>> USED = Map.of(
        BrowserUse.AUTOMATION, Set.of(ServiceOperation.values()),
        BrowserUse.HUMAN_SCREEN, Set.of());
    /** 서비스가 서명해 준 실패 가운데 Chromium 이 답하지 않았다는 뜻의 원인 code 다. */
    static final Set<String> CHROMIUM_SILENT = Set.of("timeout", "chromium_unreachable");
    /** 탭 정리는 0.5초 간격으로 세 번 본다. 그보다 넉넉하게 둔다. */
    static final Duration TRIM_DEADLINE = Duration.ofSeconds(10);

    private final BrowserServiceClient client;
    private final BrowserServiceSecret secret;
    private final BrowserProfileStore profiles;


    @Override
    public void handKey(String profileKey, String containerId) {
        profiles.writeServiceKey(profileKey, ServiceKeys.keyLine(ServiceKeys.containerKey(secret.secret(), containerId)));
    }


    @Override
    public void pruneLogs(String profileKey, LocalDate todayUtc) {
        profiles.pruneServiceLogs(profileKey, todayUtc);
    }


    @Override
    public void dropKey(String profileKey) {
        try {
            profiles.deleteServiceKey(profileKey);
        } catch (RuntimeException ex) {
            log.warn("browser service key removal failed error={}", ex.getClass().getSimpleName());
        }
    }


    @Override
    public boolean uses(BrowserUse use) {
        return !USED.get(use).isEmpty();
    }


    @Override
    public ServiceState state(String containerId, URI cdp, BrowserUse use, boolean awaitRestart) {
        ServiceReply reply = client.call(ServiceOperation.READY, containerId, cdp, BrowserServiceClient.READY_DEADLINE, awaitRestart);
        if (reply instanceof ServiceReply.Failed failed && CHROMIUM_SILENT.contains(failed.code())) {
            // 서비스는 살아서 답했고 Chromium 이 마감 안에 답하지 않았다. 닿지 못함으로 보면 멈춘 Chromium 을 되살리지 않고 계속 쓴다
            return ServiceState.CHROMIUM_DOWN;
        }
        if (!(reply instanceof ServiceReply.Ok ok)) {
            // 그 밖의 서명이 확인된 실패(시각이 어긋남 등)도 준비 응답이 아니라 판정에 쓰지 못한다
            return ServiceState.UNREACHABLE;
        }
        Set<String> offered = new HashSet<>();
        for (JsonNode name : ok.result().path("operations")) {
            offered.add(name.asString(""));
        }
        boolean complete = USED.get(use).stream().map(ServiceOperation::operationName).allMatch(offered::contains);
        if (!complete) {
            return ServiceState.MISMATCH;
        }
        return ok.result().path("chromium").asBoolean(false) ? ServiceState.READY : ServiceState.CHROMIUM_DOWN;
    }


    @Override
    public boolean attached(String containerId, URI cdp) {
        return client.call(ServiceOperation.READY, containerId, cdp, BrowserServiceClient.READY_DEADLINE, false) instanceof ServiceReply.Ok ok
            && ok.result().path("attached").asBoolean(false);
    }


    @Override
    public void trim(Long browserId, String containerId, URI cdp) {
        try {
            ServiceReply reply = client.call(ServiceOperation.STARTUP_TRIM, containerId, cdp, TRIM_DEADLINE, false);
            switch (reply) {
                case ServiceReply.Ok ok -> {
                    int closed = ok.result().path("closed").asInt(0);
                    if (closed > 0) {
                        log.info("user browser restored tabs closed id={} count={}", browserId, closed);
                    }
                }
                case ServiceReply.Failed failed -> log.warn("user browser restored tab cleanup failed id={} code={}", browserId, failed.code());
                case ServiceReply.Unreachable unreachable -> log.warn("user browser restored tab cleanup failed id={} code=unreachable", browserId);
            }
        } catch (RuntimeException ex) {
            log.warn("user browser restored tab cleanup failed id={} kind={}", browserId, ex.getClass().getSimpleName());
        }
    }


    @Override
    public boolean keysPersist() {
        return secret.persistent();
    }
}
