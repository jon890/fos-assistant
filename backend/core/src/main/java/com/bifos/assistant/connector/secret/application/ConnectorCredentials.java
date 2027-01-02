package com.bifos.assistant.connector.secret.application;

import com.bifos.assistant.connector.connection.infra.ConnectorSecretStore;
import com.bifos.assistant.connector.secret.application.dto.CredentialRejection;
import com.bifos.assistant.connector.secret.application.dto.CredentialRedeemed;
import com.bifos.assistant.connector.secret.application.dto.CredentialGrant;
import com.bifos.assistant.connector.connection.application.port.ConnectionOAuth;
import com.bifos.assistant.connector.connection.domain.ConnectorBinding;
import com.bifos.assistant.connector.connection.domain.ConnectorConnection;
import com.bifos.assistant.connector.connection.domain.type.BindingStatus;
import com.bifos.assistant.connector.connection.domain.type.ConnectionStatus;
import com.bifos.assistant.connector.connection.infra.ConnectorBindingRepository;
import com.bifos.assistant.connector.connection.infra.ConnectorConnectionRepository;
import com.bifos.assistant.orchestration.trace.application.SessionOwnerResolver;
import com.bifos.assistant.shared.util.Sha256;
import com.bifos.assistant.usage.execution.domain.AgentExecution;
import com.bifos.assistant.worklog.domain.type.WorkLogResult;
import java.security.SecureRandom;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.Base64;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

/**
 * 도구 판정이 허용한 호출 하나에 일회용 값 표식을 주고, 실행기가 그 표식으로 연결 값을 받게 한다
 * (docs/features/platform/user-secret-store/design.md 의 「값 표식」, 「값 받기 경로」).
 *
 * <p>표식은 Control Plane 메모리에 SHA-256 을 key 로 5분 둔다. 서버 한 대 전제다. 표식, 값, session 은 로그에 남기지 않는다.
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class ConnectorCredentials {
    /** 발급 뒤 표식이 사는 시간이다. 판정과 호출 사이에 다른 hook 이나 내장 승인이 끼어도 만료되지 않을 여유다. */
    static final Duration TTL = Duration.ofMinutes(5);

    private static final SecureRandom RANDOM = new SecureRandom();
    private static final int TICKET_BYTES = 32;

    private final ConnectorConnectionRepository connections;
    private final ConnectorBindingRepository bindings;
    private final ConnectorSecretStore secrets;
    private final SessionOwnerResolver owners;
    private final ConnectionOAuth oauth;
    private final Clock clock;
    private final ConnectorSecretWorkLogs workLogs;

    private final Map<String, Issued> grants = new ConcurrentHashMap<>();


    /** 메모리에 둔 표식 하나다. */
    private record Issued(CredentialGrant grant, Instant expiresAt) {
    }


    /** 표식 하나를 만든다. 지난 표식은 이때 치운다. */
    public String issue(CredentialGrant grant) {
        Instant now = clock.instant();
        grants.values().removeIf(issued -> !issued.expiresAt().isAfter(now));
        byte[] raw = new byte[TICKET_BYTES];
        RANDOM.nextBytes(raw);
        String ticket = Base64.getUrlEncoder().withoutPadding().encodeToString(raw);
        grants.put(Sha256.hex(ticket), new Issued(grant, now.plus(TTL)));
        return ticket;
    }


    /**
     * 표식으로 값을 받는다. 확인 순서는 설계의 「값 받기 경로」 표다. 처음 걸린 것으로 거절하고 연결 상태는 바꾸지 않는다.
     *
     * @param connection 요청의 연결 이름({@code c<연결 번호>})
     * @param connectorId 요청의 플러그인 id
     */
    @Transactional(readOnly = true)
    public CredentialRedeemed redeem(String ticket, String connection, String connectorId) {
        return redeem(ticket, connection, connectorId, null, true);
    }


    /**
     * {@link #redeem(String, String, String)} 과 같고, 원격 중계는 그 중계 바인딩의 profile 을 함께 넘긴다. 표식의 profile 이 다르면 다른 연결의
     * 요청과 같이 거절한다(docs/features/platform/user-secret-store/design.md 의 「PR3 원격 중계」).
     *
     * @param expectedProfile 중계 바인딩의 profile. 값 받기 경로는 null 이다
     * @param holdsValues 칸이나 단추 연결이 있는 플러그인인가. 거짓이면 주인의 실행인지만 확인하고, 꺼낼 값이 없으므로 값을 풀지도 값을 꺼냈다고
     * 기록하지도 않는다
     */
    @Transactional(readOnly = true)
    public CredentialRedeemed redeem(String ticket, String connection, String connectorId, String expectedProfile,
        boolean holdsValues) {
        Instant now = clock.instant();
        String ticketHash = ticket == null || ticket.isBlank() ? null : Sha256.hex(ticket);
        CredentialGrant grant = ticketHash == null ? null : take(ticketHash, now);
        if (grant == null) {
            return reject(CredentialRejection.TICKET, null);
        }
        if (!ConnectorConnection.vaultOf(grant.connectionId()).equals(connection) || !grant.connectorId().equals(connectorId)
            || (expectedProfile != null && !expectedProfile.equals(grant.profile()))) {
            return reject(CredentialRejection.CONNECTION_MISMATCH, grant);
        }
        Optional<AgentExecution> origin = owners.resolveRunning(grant.profile(), grant.rootSessionId(), grant.sessionId(), now);
        if (origin.isEmpty() || !Long.valueOf(grant.userId()).equals(origin.get().userId())) {
            return reject(CredentialRejection.RUN_INACTIVE, grant);
        }
        Optional<ConnectorConnection> found = connections.findById(grant.connectionId());
        if (found.isEmpty() || found.get().status() != ConnectionStatus.READY || !bindingReady(origin.get(), grant)) {
            return reject(CredentialRejection.NOT_READY, grant);
        }
        if (found.get().secretsSealed() == null) {
            return reject(CredentialRejection.RECONNECT_REQUIRED, grant);
        }
        if (!holdsValues) {
            return new CredentialRedeemed(null, Map.of(), null);
        }
        // 값을 풀기 전에 값 없는 작업 기록을 남긴다. 남기지 못하면 풀지 않는다(ADR-20261203 / work-log)
        final Long workLog;
        try {
            workLog = workLogs.redeeming(origin.get(), grant.connectorId(), ticketHash);
        } catch (RuntimeException ex) {
            log.warn("connector-values work log failed connection={} kind={}", grant.connectionId(), ex.getClass().getSimpleName());
            return reject(CredentialRejection.KEY_UNAVAILABLE, grant);
        }
        final Map<String, String> values;
        try {
            values = secrets.open(grant.connectionId(), grant.userId()).orElseThrow(IllegalStateException::new);
        } catch (IllegalStateException ex) {
            workLogs.finished(workLog, WorkLogResult.FAILED);
            return reject(CredentialRejection.KEY_UNAVAILABLE, grant);
        }
        workLogs.finished(workLog, WorkLogResult.DONE);
        // 단추 연결이면 본 연결 표식 주소를 주고 통로를 잠깐 연다. 값을 받은 자식 프로세스가 이 도구 호출 동안 토큰을 받는다.
        // 원격 중계는 Control Plane 안에서 토큰을 꺼내므로 통로를 열지 않는다.
        String tokenUrl = expectedProfile == null && found.get().fields().auth().usesOAuth()
            ? oauth.runTokenUrl(grant.connectionId()).orElse(null) : null;
        return new CredentialRedeemed(null, values, tokenUrl);
    }


    /** 그 실행의 에이전트에 그 연결을 붙인 바인딩이 표식의 profile 이고 {@code READY} 인가. */
    private boolean bindingReady(AgentExecution origin, CredentialGrant grant) {
        if (origin.agentId() == null) {
            return false;
        }
        return bindings.findByAgentIdAndConnectionId(origin.agentId(), grant.connectionId())
            .filter(binding -> binding.status() == BindingStatus.READY)
            .map(ConnectorBinding::agent)
            .filter(agent -> grant.profile().equals(agent.hermesProfile()))
            .isPresent();
    }


    /** 표식을 찾으면 바로 지운다. 한 번만 쓴다. 만료됐으면 없는 것과 같다. */
    private CredentialGrant take(String key, Instant now) {
        Issued issued = grants.remove(key);
        return issued == null || !issued.expiresAt().isAfter(now) ? null : issued.grant();
    }


    /** 연결 번호와 까닭만 남긴다. 표식, 값, session 은 남기지 않는다(스펙 DECISION15). */
    private static CredentialRedeemed reject(CredentialRejection rejection, CredentialGrant grant) {
        log.warn("connector-values rejected connection={} reason={}", grant == null ? "-" : grant.connectionId(), rejection.word());
        return new CredentialRedeemed(rejection, null, null);
    }
}
