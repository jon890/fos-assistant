package com.bifos.assistant.mcp.toollist.application;

import com.bifos.assistant.mcp.application.McpToolCatalog;
import com.bifos.assistant.mcp.toollist.config.McpToolListProperties;
import com.bifos.assistant.mcp.toollist.domain.McpSessionId;
import com.bifos.assistant.shared.util.Sha256;
import com.github.benmanes.caffeine.cache.Cache;
import com.github.benmanes.caffeine.cache.Caffeine;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.Optional;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import tools.jackson.databind.SerializationFeature;
import tools.jackson.databind.json.JsonMapper;

/**
 * MCP 연결마다 {@code notifications/tools/list_changed} 를 보낼지 정한다. 연결마다 한 번 보내고, 떠 있는 동안 도구 정의가 바뀌면 다시 보낸다.
 *
 * <p>Hermes 는 이 서버가 다시 뜬 것을 모르고, 다시 연결해도 이미 등록한 도구의 정의를 바꾸지 않는다. 알림을 받을 때만 {@code tools/list} 를 다시 읽어 바꾼다. 어느 정의를
 * 등록해 두었는지 서버는 알 수 없으므로 추측하지 않는다. 이 프로세스가 알린 적 없는 연결이면 정의가 바뀌었는지 묻지 않고 알린다. 기억은 메모리에만 두고, 모르는 세션도 거절하지
 * 않는다. 근거는 {@code hermes/docs/contract/mcp-connectors.md} 의 「도구 정의의 갱신」 이 갖는다.
 */
@Slf4j
@Service
public class McpToolListSessions {

    /** 키를 정렬해 순서만 다른 정의를 바뀐 것으로 보지 않는다. */
    private static final JsonMapper SORTED = JsonMapper.builder().enable(SerializationFeature.ORDER_MAP_ENTRIES_BY_KEYS).build();

    private final McpToolCatalog catalog;
    private final Clock clock;
    private final Duration refreshWait;
    /** 상한을 넘으면 덜 쓴 연결부터 잊는다. 정확히 오래된 순서는 아니지만, 잊은 연결은 한 번 더 알릴 뿐이다. */
    private final Cache<McpSessionId, Notice> notices;


    public McpToolListSessions(McpToolCatalog catalog, Clock clock, McpToolListProperties properties) {
        this.catalog = catalog;
        this.clock = clock;
        this.refreshWait = properties.refreshWait();
        // 버리는 일을 넣은 스레드에서 바로 해, 상한을 넘은 채로 두지 않는다.
        this.notices = Caffeine.newBuilder().maximumSize(properties.maxRemembered()).executor(Runnable::run).build();
    }


    /** 마지막으로 알린 정의와 시각이다. {@code refreshed} 는 알린 뒤 목록을 다시 읽었는지다. */
    private record Notice(String fingerprint, Instant sentAt, boolean refreshed) {

        /** 아직 첫 목록을 읽지 않은 새 연결이다. */
        private static final Notice CONNECTING = new Notice("", Instant.EPOCH, false);
        /** 첫 목록을 읽었고 아직 알리지 않은 연결이다. */
        private static final Notice CONNECTED = new Notice("", Instant.EPOCH, true);
    }


    /** 새 연결에 줄 {@code Mcp-Session-Id} 다. */
    public String open() {
        McpSessionId sessionId = McpSessionId.create();
        notices.put(sessionId, Notice.CONNECTING);
        return sessionId.value();
    }


    /**
     * 이 요청의 답에 목록 변경 알림을 함께 보낼지 정한다. 참을 돌려주면 보낸 것으로 적는다.
     *
     * <p>도구 정의를 읽지 못하면 알리지 않고 다음 요청에서 다시 정한다. 이미 만든 답이 이 실패로 사라지면 비서가 끝난 일을 다시 한다.
     *
     * <p>연결하며 읽는 첫 목록에는 알리지 않는다. Hermes 가 그 목록으로 도구를 처음 등록하는 일과 알림의 처리가 겹치기 때문이다.
     *
     * @param sessionId 요청의 {@code Mcp-Session-Id}. 없거나 이 서버가 만든 모양이 아니면 알리지 않는다
     * @param listing {@code tools/list} 요청이면 참
     */
    public boolean notifyChange(String sessionId, boolean listing) {
        Optional<McpSessionId> session = McpSessionId.read(sessionId);
        if (session.isEmpty()) {
            return false;
        }
        // 정의를 모아 지문을 내는 일은 오래 걸리므로 연결의 기억을 고치기 전에 끝낸다.
        Notice sending;
        try {
            sending = new Notice(fingerprint(), clock.instant(), false);
        } catch (RuntimeException ex) {
            log.warn("도구 정의를 읽지 못해 이번 답에는 목록 변경을 알리지 않는다", ex);
            return false;
        }
        return notices.asMap().compute(session.get(), (id, last) -> next(last, sending, listing)) == sending;
    }


    /** 그 연결에 남길 기억이다. {@code sending} 을 그대로 돌려주면 이번 답에 알림을 보낸다. */
    private Notice next(Notice last, Notice sending, boolean listing) {
        if (last == Notice.CONNECTING && listing) {
            return Notice.CONNECTED;
        }
        if (last == null || !last.fingerprint().equals(sending.fingerprint())) {
            return sending;
        }
        if (last.refreshed()) {
            return last;
        }
        if (!sending.sentAt().isBefore(last.sentAt().plus(refreshWait))) {
            return sending;
        }
        return listing ? new Notice(last.fingerprint(), last.sentAt(), true) : last;
    }


    private String fingerprint() {
        return Sha256.hex16(SORTED.writeValueAsString(catalog.tools()));
    }
}
