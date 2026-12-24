package com.bifos.assistant.mcp.toollist.application;

import com.bifos.assistant.mcp.application.McpToolCatalog;
import com.bifos.assistant.shared.util.Sha256;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.UUID;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import tools.jackson.databind.SerializationFeature;
import tools.jackson.databind.json.JsonMapper;

/**
 * MCP 연결마다 어느 도구 정의를 받아 갔는지 보고, 정의가 바뀐 연결에 {@code notifications/tools/list_changed} 를 보낼지 정한다.
 *
 * <p>Hermes 는 이 서버가 다시 뜬 것을 모르고, 다시 연결해도 이미 등록한 도구의 정의를 바꾸지 않는다. 알림을 받을 때만 {@code tools/list} 를 다시 읽어 바꾼다.
 * 그래서 연결할 때 주는 {@code Mcp-Session-Id} 에 그때의 정의 지문을 넣는다. 서버가 다시 떠도 연결이 돌려주는 값만으로 옛 정의인지 안다. 세션을 저장하지 않고, 모르는
 * 값이나 빈 값도 거절하지 않는다. 근거는 {@code hermes/docs/contract/mcp-connectors.md} 의 「도구 정의의 갱신」 이 갖는다.
 */
@Service
@RequiredArgsConstructor
public class McpToolListSessions {

    /** 알린 뒤 이 시간 안에 온 {@code tools/list} 를 알림의 답으로 본다. 안 오면 알림이 사라진 것으로 보고 다시 알린다. keepalive 기본 간격 180초보다 짧아야 한다. */
    static final Duration REFRESH_WAIT = Duration.ofSeconds(60);
    /** 기억하는 연결 수의 상한이다. 넘치면 오래 쓰지 않은 것부터 잊는다. 잊은 연결은 한 번 더 알릴 뿐이다. */
    static final int MAX_REMEMBERED = 1000;

    private static final Pattern SESSION = Pattern.compile("[0-9a-f-]{36}\\.([0-9a-f]{32})");
    /** {@code Map.of} 의 순서는 프로세스마다 다르다. 키를 정렬하지 않으면 다시 뜰 때마다 정의가 바뀐 것으로 보인다. */
    private static final JsonMapper SORTED = JsonMapper.builder().enable(SerializationFeature.ORDER_MAP_ENTRIES_BY_KEYS).build();

    private final McpToolCatalog catalog;
    private final Clock clock;
    private final Map<String, Notice> notices = new LinkedHashMap<>(16, 0.75f, true) {
        @Override
        protected boolean removeEldestEntry(Map.Entry<String, Notice> eldest) {
            return size() > MAX_REMEMBERED;
        }
    };


    private record Notice(String fingerprint, Instant sentAt, boolean refreshed) {
    }


    /** 새 연결에 줄 {@code Mcp-Session-Id} 다. */
    public String open() {
        return UUID.randomUUID() + "." + fingerprint();
    }


    /**
     * 이 요청의 답에 목록 변경 알림을 함께 보낼지 정한다. 참을 돌려주면 보낸 것으로 적는다.
     *
     * @param sessionId 요청의 {@code Mcp-Session-Id}. 없거나 이 서버가 만든 모양이 아니면 알리지 않는다
     * @param listing {@code tools/list} 요청이면 참
     */
    public boolean notifyChange(String sessionId, boolean listing) {
        Matcher session = SESSION.matcher(sessionId == null ? "" : sessionId);
        if (!session.matches()) {
            return false;
        }
        String current = fingerprint();
        synchronized (notices) {
            Notice last = notices.get(sessionId);
            if (last == null && session.group(1).equals(current)) {
                return false;
            }
            if (last != null && last.fingerprint().equals(current)) {
                if (last.refreshed()) {
                    return false;
                }
                if (clock.instant().isBefore(last.sentAt().plus(REFRESH_WAIT))) {
                    if (listing) {
                        notices.put(sessionId, new Notice(current, last.sentAt(), true));
                    }
                    return false;
                }
            }
            notices.put(sessionId, new Notice(current, clock.instant(), false));
            return true;
        }
    }


    private String fingerprint() {
        return Sha256.hex16(SORTED.writeValueAsString(catalog.tools()));
    }
}
