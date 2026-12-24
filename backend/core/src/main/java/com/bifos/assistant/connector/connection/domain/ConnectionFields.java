package com.bifos.assistant.connector.connection.domain;

import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.stream.Stream;

/**
 * 연결에 저장하는 칸 값이다.
 *
 * <p>비밀 칸의 원문은 담지 않는다. 비밀 칸은 앞부분만 {@code secretPrefixes} 에 두고, 비밀이 아닌 칸은 값 그대로
 * {@code values} 에 둔다. 어느 칸이 비밀인지는 manifest 로 판정하므로 이 record 를 만드는 쪽이 나눠 넣는다.
 *
 * @param values 비밀이 아닌 칸의 값
 * @param secretPrefixes 비밀 칸의 앞 4자. 값이 16자 미만인 칸은 없다
 * @param auth 연결 방식과 다시 연결 필요 상태
 * @param formerAgents 이 연결을 뗀 에이전트의 번호. 최근에 뗀 것이 앞이다. 끊었다 다시 연결할 때 새로 만들지 않고 여기서 찾는다
 */
public record ConnectionFields(Map<String, String> values, Map<String, String> secretPrefixes, ConnectionAuth auth, List<Long> formerAgents) {


    /** 기억하는 뗀 에이전트 수다. 열이 끝없이 길어지지 않게 한다. */
    private static final int FORMER_AGENTS_LIMIT = 5;

    public ConnectionFields {
        values = copy(values);
        secretPrefixes = copy(secretPrefixes);
        auth = auth == null ? ConnectionAuth.MANUAL : auth;
        formerAgents = formerAgents == null ? List.of() : List.copyOf(formerAgents);
    }


    public ConnectionFields(Map<String, String> values, Map<String, String> secretPrefixes) {
        this(values, secretPrefixes, ConnectionAuth.MANUAL);
    }


    public ConnectionFields(Map<String, String> values, Map<String, String> secretPrefixes, ConnectionAuth auth) {
        this(values, secretPrefixes, auth, List.of());
    }


    /** 칸 값만 바꾸고 뗀 에이전트는 이어 간다. */
    ConnectionFields withFormerAgentsOf(ConnectionFields previous) {
        return new ConnectionFields(values, secretPrefixes, auth, previous.formerAgents);
    }


    /** 방금 뗀 에이전트를 맨 앞에 둔다. 이미 있으면 앞으로 옮긴다. */
    ConnectionFields withDetached(Long agentId) {
        List<Long> agents = Stream.concat(Stream.of(agentId), formerAgents.stream().filter(id -> !Objects.equals(id, agentId)))
            .limit(FORMER_AGENTS_LIMIT)
            .toList();
        return new ConnectionFields(values, secretPrefixes, auth, agents);
    }


    public static ConnectionFields empty() {
        return new ConnectionFields(Map.of(), Map.of());
    }


    private static Map<String, String> copy(Map<String, String> source) {
        return source == null ? Map.of() : Collections.unmodifiableMap(new LinkedHashMap<>(source));
    }
}
