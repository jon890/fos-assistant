package com.bifos.assistant.browser.service.application;

import com.bifos.assistant.browser.config.BrowserProperties;
import com.bifos.assistant.browser.domain.BrowserProfileStore;
import com.bifos.assistant.browser.domain.BrowserServiceLink;
import com.bifos.assistant.browser.domain.BrowserUse;
import com.bifos.assistant.browser.domain.ServiceState;
import com.bifos.assistant.browser.domain.ServiceVersion;
import com.bifos.assistant.browser.service.application.dto.ServiceReply;
import com.bifos.assistant.browser.service.domain.ServiceKeys;
import com.bifos.assistant.browser.service.domain.ServiceOperation;
import com.bifos.assistant.shared.config.LiveProperties;
import java.time.LocalDate;
import java.net.URI;
import java.time.Duration;
import java.util.EnumSet;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;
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
 *
 * <p>기대 commit({@code assistant.browser.image-commit})이 설정됐으면 응답의 {@code commit} 칸이 그 값과 같아야 같은 버전이다. 다르거나 없으면
 * {@link ServiceState#STALE} 이다. 껐다 켤지는 부르는 쪽이 정한다.
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class BrowserServiceGate implements BrowserServiceLink {

    // 합성 문항, 사이트 표시, 끝난 인증 탭을 일반 탭으로 바꾸는 동작, 확인 창 답하기, 받은 파일 동작이 없어도 새로 켜거나 일반 자동 조작을 할 수 있다. 받은 파일은 그 도구만 실패한다.
    private static final Set<ServiceOperation> STARTUP = Set.copyOf(EnumSet.complementOf(
        EnumSet.of(ServiceOperation.EVALUATION_OPEN, ServiceOperation.EVALUATION_TOOL, ServiceOperation.EVALUATION_CLOSE,
            ServiceOperation.LOGIN_SITE_DISPLAY, ServiceOperation.LOGIN_RELEASE, ServiceOperation.SCREEN_DIALOG, ServiceOperation.FILE_LATEST,
            ServiceOperation.FILE_READ, ServiceOperation.FILE_REMOVE)));
    static final Map<BrowserUse, Set<ServiceOperation>> USED = Map.of(
        BrowserUse.AUTOMATION, automation(),
        BrowserUse.HUMAN_SCREEN, Set.of(ServiceOperation.SCREEN_STREAM),
        BrowserUse.STARTUP, STARTUP);
    /** 서비스가 서명해 준 실패 가운데 Chromium 이 답하지 않았다는 뜻의 원인 code 다. */
    static final Set<String> CHROMIUM_SILENT = Set.of("timeout", "chromium_unreachable");
    /** 탭 정리는 0.5초 간격으로 세 번 본다. 그보다 넉넉하게 둔다. */
    static final Duration TRIM_DEADLINE = Duration.ofSeconds(10);
    /** 준비 응답의 {@code commit} 칸이 받아 주는 모양이다. 이미지가 같은 모양만 알린다. */
    static final Pattern COMMIT = Pattern.compile("^[0-9a-f]{40}$");

    private final BrowserServiceClient client;
    private final BrowserServiceSecret secret;
    private final BrowserProfileStore profiles;
    private final LiveProperties<BrowserProperties> properties;


    private static Set<ServiceOperation> automation() {
        EnumSet<ServiceOperation> required = EnumSet.copyOf(STARTUP);
        required.remove(ServiceOperation.SCREEN_STREAM);
        return Set.copyOf(required);
    }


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
        if (!ok.result().path("chromium").asBoolean(false)) {
            return ServiceState.CHROMIUM_DOWN;
        }
        String expected = properties.current().imageCommit();
        if (expected != null && !expected.equals(commit(ok.result()))) {
            return ServiceState.STALE;
        }
        return ServiceState.READY;
    }


    @Override
    public ServiceVersion version(String containerId, URI cdp) {
        return switch (client.call(ServiceOperation.READY, containerId, cdp, BrowserServiceClient.READY_DEADLINE, false)) {
            case ServiceReply.Ok ok -> new ServiceVersion(true, commit(ok.result()));
            // 서명된 실패는 서비스가 답한 것이다. 준비 응답이 아니라 commit 은 모른다
            case ServiceReply.Failed failed -> new ServiceVersion(true, null);
            case ServiceReply.Unreachable unreachable -> ServiceVersion.UNREACHABLE;
        };
    }


    /** 준비 응답의 {@code commit} 칸이다. 없거나 모양이 틀리면 null 이다. */
    private static String commit(JsonNode result) {
        String value = result.path("commit").asString("");
        return COMMIT.matcher(value).matches() ? value : null;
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
