package com.bifos.assistant.connector.oauth.application.service;

import com.bifos.assistant.connector.oauth.application.support.ConnectorOAuthAlerts;
import com.bifos.assistant.connector.connection.application.ConnectorManifests;
import com.bifos.assistant.connector.connection.domain.ConnectionSecrets;
import com.bifos.assistant.connector.connection.domain.ConnectionSecrets.OAuthGrant;
import com.bifos.assistant.connector.connection.domain.ConnectorConnection;
import com.bifos.assistant.connector.connection.domain.type.ConnectionStatus;
import com.bifos.assistant.connector.connection.infra.ConnectorConnectionRepository;
import com.bifos.assistant.connector.connection.infra.ConnectorSecretStore;
import com.bifos.assistant.connector.oauth.application.dto.ConnectorOAuthApp;
import com.bifos.assistant.connector.oauth.application.dto.ConnectorOAuthRefresh;
import com.bifos.assistant.connector.oauth.application.dto.ConnectorOAuthToken;
import com.bifos.assistant.hermes.domain.ConnectorManifest;
import com.bifos.assistant.hermes.application.dto.ConnectorOAuth.Grant;
import com.bifos.assistant.hermes.application.dto.ConnectorOAuth.Outcome;
import com.bifos.assistant.hermes.application.dto.ConnectorOAuth.Token;
import com.bifos.assistant.hermes.application.port.HermesConnectorOAuthClient;
import com.bifos.assistant.user.infra.AppUserRepository;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Supplier;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * 단추 연결의 access token 을 메모리에 두고 갱신한다(스펙 REQ6, 설계 「갱신 주기」).
 *
 * <p>현재 칸은 연결마다 하나이고 토큰 통로가 내준다. 대기 칸은 확인 전 흐름의 것이라 돌고 있는 바인딩에 가지 않는다. 재기동하면 비고 다음
 * 갱신이 다시 채운다(서버 한 대 전제). 토큰은 로그와 예외 메시지에 쓰지 않는다.
 *
 * <p>refresh token 의 원본은 연결 줄 암호문의 {@code oauth} 칸이다(docs/features/platform/user-secret-store/design.md 의 「PR2 단추 연결」).
 * 갱신은 그 값을 대시보드에 보내고 바뀐 값을 같은 칸에 쓴다. 그 칸이 없는 연결은 대시보드를 부르지 않고 {@code MISSING} 이다.
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class ConnectorOAuthTokens {
    private final ConnectorConnectionRepository connections;
    private final ConnectorManifests connectorManifests;
    private final HermesConnectorOAuthClient oauth;
    private final ConnectorOAuthApps apps;
    private final ConnectorOAuthAlerts alerts;
    private final ConnectorSecretStore secrets;
    private final AppUserRepository users;
    /** Spring Boot 가 transaction manager 로 만든 기본 설정이다. */
    private final TransactionTemplate transactions;
    private final Clock clock;

    /** 이 시간 안에 만료되는 토큰을 예약 갱신이 새로 받는다. 주기(10분)보다 길어 한 주기를 놓쳐도 만료 전에 다시 본다. */
    static final Duration AHEAD = Duration.ofMinutes(15);

    /**
     * 값 받기 뒤 본 연결 표식이 토큰을 받는 시간이다. 플러그인은 도구를 부르는 동안 통로를 부르고 그 직전에 값 받기가 있다
     * (docs/features/platform/user-secret-store/design.md 의 「PR2 단추 연결」, 설계 DECISION10).
     */
    public static final Duration RUN_WINDOW = Duration.ofMinutes(2);

    private final Map<Long, ConnectorOAuthToken> current = new ConcurrentHashMap<>();
    private final Map<String, ConnectorOAuthToken> pending = new ConcurrentHashMap<>();
    private final Map<Long, Object> locks = new ConcurrentHashMap<>();
    /** 값 받기가 그 연결의 값을 내준 마지막 시각이다. 본 연결 표식({@code k})은 이 뒤 {@link #RUN_WINDOW} 안에만 토큰을 받는다. */
    private final Map<Long, Instant> opened = new ConcurrentHashMap<>();
    /** 다시 연결하거나 칸을 지울 때마다 오른다. 그 전에 시작한 갱신의 늦은 응답이 새 칸을 덮지 못하게 한다. */
    private final Map<Long, Integer> generations = new ConcurrentHashMap<>();


    public Optional<ConnectorOAuthToken> current(long connectionId) {
        return Optional.ofNullable(current.get(connectionId));
    }


    public Optional<ConnectorOAuthToken> pending(long connectionId, String nonce) {
        return Optional.ofNullable(pending.get(pendingKey(connectionId, nonce)));
    }


    public void putPending(long connectionId, String nonce, ConnectorOAuthToken token) {
        pending.put(pendingKey(connectionId, nonce), token);
    }


    /** 확인한 흐름의 토큰을 현재 칸으로 옮긴다. */
    public void promote(long connectionId, String nonce) {
        ConnectorOAuthToken token = pending.remove(pendingKey(connectionId, nonce));
        if (token != null) {
            generations.merge(connectionId, 1, Integer::sum);
            current.put(connectionId, token);
        }
    }


    public void dropPending(long connectionId, String nonce) {
        pending.remove(pendingKey(connectionId, nonce));
    }


    /** 해제했거나 붙여 넣기로 바꾼 연결의 현재 칸과 열림을 지운다. */
    public void forget(long connectionId) {
        generations.merge(connectionId, 1, Integer::sum);
        current.remove(connectionId);
        opened.remove(connectionId);
    }


    /** 값 받기가 그 연결의 값을 내줬다. 본 연결 표식이 {@link #RUN_WINDOW} 동안 토큰을 받는다. */
    public void opened(long connectionId) {
        opened.put(connectionId, clock.instant());
    }


    /** 그 연결의 값 받기가 {@link #RUN_WINDOW} 안에 있었는가. */
    public boolean openedRecently(long connectionId) {
        Instant at = opened.get(connectionId);
        return at != null && !clock.instant().isAfter(at.plus(RUN_WINDOW));
    }


    /**
     * 그 연결의 access token 을 새로 받는다. 연결마다 한 번에 하나만 돌고, 기다린 요청은 앞 갱신이 넣은 칸을 쓴다. 트랜잭션 밖에서 부른다.
     *
     * <p>결과별 처리는 설계 「끊김과 알림」 과 같다. 서비스가 갱신을 거절했을 때만 연결을 다시 연결 필요로 바꾼다. 대시보드에 닿지 못했거나
     * 서비스가 잠시 답하지 않으면 아무것도 바꾸지 않는다(스펙 DECISION13).
     *
     * @param ahead 현재 칸이 이 시간 뒤에도 쓸 수 있으면 그대로 돌려준다. null 이면 늘 새로 받는다
     */
    public ConnectorOAuthRefresh refresh(long connectionId, Duration ahead) {
        synchronized (lock(connectionId)) {
            ConnectorOAuthToken held = current.get(connectionId);
            if (ahead != null && held != null && held.validFor(ahead, clock.instant())) {
                return new ConnectorOAuthRefresh(Outcome.OK, held);
            }
            ConnectorConnection connection = connections.findById(connectionId).orElse(null);
            if (connection == null || connection.status() == ConnectionStatus.DISCONNECTED
                || !connection.fields().auth().usesOAuth()) {
                current.remove(connectionId);
                return new ConnectorOAuthRefresh(Outcome.MISSING, null);
            }
            Outcome outcome = refresh(connection);
            if (outcome != Outcome.OK) {
                log.warn("connector OAuth refresh did not succeed connection={} outcome={}", connectionId, outcome);
            }
            return new ConnectorOAuthRefresh(outcome, outcome == Outcome.OK ? current.get(connectionId) : null);
        }
    }


    /**
     * 원격 서버가 거절한 토큰을 새로 받는다. 기다리는 동안 다른 요청이 이미 바꿨으면 그 토큰을 쓴다. 같은 토큰을 거절당한 동시 요청이 저마다
     * 갱신하지 않게 하려는 것이다.
     */
    public ConnectorOAuthRefresh replace(long connectionId, String rejected, Duration ahead) {
        synchronized (lock(connectionId)) {
            ConnectorOAuthToken held = current.get(connectionId);
            return refresh(connectionId, held == null || held.accessToken().equals(rejected) ? null : ahead);
        }
    }


    /**
     * 그 연결의 갱신 잠금 안에서 일을 한다. 그동안 그 연결의 갱신과 토큰 통로 요청은 기다린다. 해제가 암호문의 refresh token 을
     * 읽고 지우는 동안 갱신이 그 값을 바꾸지 않게 하려는 것이다.
     */
    public <T> T underRefreshLock(long connectionId, Supplier<T> work) {
        synchronized (lock(connectionId)) {
            return work.get();
        }
    }


    private Object lock(long connectionId) {
        return locks.computeIfAbsent(connectionId, id -> new Object());
    }


    /**
     * 도구를 부르지 않는 연결도 만료 전에 갱신한다(스펙 DECISION17). 10분마다 돌고 검사에서는 {@code -} 로 끄고 직접 부른다.
     *
     * <p>{@code READY} 인 단추 연결 가운데 현재 칸이 없거나 곧 만료되는 것이 대상이다. 재기동 뒤 첫 주기는 메모리가 비어 모두 갱신한다.
     * 한 연결의 실패는 경고로 남기고 다음 연결로 간다.
     */
    @Scheduled(cron = "${assistant.connector.oauth.refresh-cron}")
    public void refreshDue() {
        for (ConnectorConnection connection : connections.findByStatus(ConnectionStatus.READY)) {
            try {
                if (connection.fields().auth().usesOAuth()) {
                    refresh(connection.id(), AHEAD);
                }
            } catch (RuntimeException ex) {
                log.warn("connector OAuth scheduled refresh failed connection={} exception={}",
                    connection.id(), ex.getClass().getSimpleName());
            }
        }
    }


    private Outcome refresh(ConnectorConnection connection) {
        final ConnectorManifest manifest;
        final ConnectorOAuthApp app;
        final Token token;
        Integer generation = generations.get(connection.id());
        try {
            manifest = connectorManifests.find(connection.connectorId()).orElse(null);
            app = manifest == null ? null : apps.app(manifest).orElse(null);
            if (app == null) {
                // 카탈로그에서 빠졌거나 관리자가 앱 값을 비웠다. 사용자 연결의 탓이 아니라 상태를 두고 이 호출만 실패시킨다.
                return Outcome.UNAVAILABLE;
            }
            OAuthGrant grant = secrets.openSecrets(connection).map(ConnectionSecrets::oauth).orElse(null);
            if (grant == null) {
                // 암호문에 refresh token 이 없다(붙여 넣기 연결이거나 다시 연결이 필요한 연결). 대시보드를 부르지 않고 `missing` 으로 답한다.
                token = new Token(Outcome.MISSING, null, null);
            } else {
                Grant answer = oauth.refresh(connection.vault(), connection.connectorId(), app.credentials(), grant.refreshToken());
                token = answer.token();
                if (answer.outcome() == Outcome.OK && !answer.refreshToken().equals(grant.refreshToken())
                    && !persistRotated(connection, generation, grant.refreshToken(), answer.refreshToken())) {
                    // 옛 refresh token 은 제공자가 이미 거뒀을 수 있다. access token 을 두지 않아 다음 갱신이 그 결과를 드러낸다.
                    // 그 사이 다시 연결했으면 새 흐름이 넣은 칸은 건드리지 않는다.
                    log.warn("connector OAuth rotated refresh token was not stored connection={}", connection.id());
                    if (Objects.equals(generation, generations.get(connection.id()))) {
                        current.remove(connection.id());
                    }
                    return Outcome.UNAVAILABLE;
                }
            }
        } catch (RuntimeException ex) {
            log.warn("connector OAuth refresh failed connection={} exception={}", connection.id(), ex.getClass().getSimpleName());
            return Outcome.UNAVAILABLE;
        }
        if (!Objects.equals(generation, generations.get(connection.id()))) {
            return Outcome.UNAVAILABLE;
        }
        switch (token.outcome()) {
            case OK -> {
                current.put(connection.id(), new ConnectorOAuthToken(token.accessToken(), token.expiresAt()));
                if (connection.fields().auth().reconnectRequired()) {
                    alerts.recovered(connection);
                }
            }
            case GRANT_REVOKED -> {
                current.remove(connection.id());
                alerts.reconnectRequired(connection, manifest.title());
            }
            case APP_REJECTED -> alerts.appRejected(connection.userId(), app.secretName(), manifest.title());
            // 그 사이 붙여 넣기로 바뀌어 refresh token 이 없다. 메모리 칸만 지운다.
            case MISSING -> current.remove(connection.id());
            default -> {
                return Outcome.UNAVAILABLE;
            }
        }
        return token.outcome();
    }


    /**
     * 갱신이 바꾼 refresh token 을 암호문의 {@code oauth} 칸에 쓴다. 주인 행을 잠그고 연결과 암호문을 다시 읽는다.
     *
     * <p>그 사이 해제했거나 다시 연결했거나(세대가 바뀜) 저장된 값이 보낸 값과 다르면 쓰지 않는다. 늦은 갱신이 새 연결의 값을 덮지 않게 한다.
     *
     * @return 썼으면 참
     */
    private boolean persistRotated(ConnectorConnection connection, Integer generation, String sent, String rotated) {
        try {
            Boolean written = transactions.execute(status -> {
                if (users.findByIdForUpdate(connection.userId()).isEmpty() || !Objects.equals(generation, generations.get(connection.id()))) {
                    return false;
                }
                ConnectorConnection fresh = connections.findById(connection.id())
                    .filter(found -> found.status() != ConnectionStatus.DISCONNECTED).orElse(null);
                ConnectionSecrets stored = fresh == null ? null : secrets.openSecrets(fresh).orElse(null);
                if (stored == null || stored.oauth() == null || !stored.oauth().refreshToken().equals(sent)) {
                    return false;
                }
                secrets.seal(fresh, stored.values(), stored.oauth().withRefreshToken(rotated));
                return true;
            });
            return Boolean.TRUE.equals(written);
        } catch (RuntimeException ex) {
            log.warn("connector OAuth rotated refresh token write failed connection={} exception={}",
                connection.id(), ex.getClass().getSimpleName());
            return false;
        }
    }


    private static String pendingKey(long connectionId, String nonce) {
        return connectionId + "." + nonce;
    }
}
