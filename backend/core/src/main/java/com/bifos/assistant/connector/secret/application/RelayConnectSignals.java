package com.bifos.assistant.connector.secret.application;

import com.bifos.assistant.connector.connection.application.port.ConnectorRelayConnections;
import com.bifos.assistant.connector.connection.config.ConnectorBindingProperties;
import com.bifos.assistant.connector.connection.infra.ConnectorBindingRepository;
import java.time.Clock;
import java.time.Instant;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

/**
 * 공유 gateway 가 중계로 새로 붙은 것을 보고 반영 예정 시각을 지금으로 당긴다(ADR-20261204 / connector-apply 의 「반영 예정 확인」).
 *
 * <p>{@code initialize} 다음에 {@code tools/list} 까지 답했으면 gateway 가 이번 설치를 읽고 도구를 받은 것이다. 옛 연결도
 * {@code tools/list} 를 되풀이해 보내므로 {@code initialize} 가 없는 목록 요청은 세지 않는다. 대시보드의 probe 도 중계로 붙지만 반영 예정이
 * 남은 동안에는 나가지 않는다. {@code READY} 로 두는 판정은 {@code ConnectorBindingApplier} 의 확인이 그대로 한다.
 *
 * <p>연결을 연 시각은 이 컴포넌트의 필드(JVM 메모리)다. 다시 띄워 잃으면 예정 시각까지 기다린다.
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class RelayConnectSignals implements ConnectorRelayConnections {
    private final ConnectorBindingRepository bindings;
    private final ConnectorBindingProperties properties;
    private final Clock clock;

    /** 바인딩 번호마다 도구 목록을 아직 받지 않은 가장 늦은 연결의 시작 시각이다. */
    private final Map<Long, Instant> opened = new ConcurrentHashMap<>();


    /** 그 바인딩의 {@code initialize} 에 성공으로 답했다. */
    void opened(long bindingId) {
        opened.put(bindingId, clock.instant());
    }


    @Override
    public void forget(Long bindingId) {
        opened.remove(bindingId);
    }


    /**
     * 그 바인딩의 {@code tools/list} 에 도구 목록으로 답했다. 이번 설치 뒤에 연 연결이면 예정 시각을 당겨 다음 예약 확인이 집게 한다.
     *
     * <p>예정 시각은 설치 시작 시각에 {@code apply-delay} 를 더한 값이다. 연결을 연 시각에 같은 값을 더한 것보다 늦은 예정은 그 연결 뒤에 보낸
     * 설치의 것이라 당기지 않는다.
     */
    @Transactional
    public void listed(long bindingId) {
        Instant openedAt = opened.remove(bindingId);
        if (openedAt == null) {
            return;
        }
        if (bindings.advanceApplyDue(bindingId, clock.instant(), openedAt.plus(properties.applyDelay())) > 0) {
            log.info("connector binding {} connected through relay, applying now", bindingId);
        }
    }
}
