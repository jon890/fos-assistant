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
 * @param formerAgents 연결을 끊을 때 붙어 있던 에이전트의 번호. 최근에 떨어진 것이 앞이다. 다시 연결할 때 새로 만들지 않고 여기서 찾는다. 사용자가
 * 에이전트에서 직접 뗀 것은 넣지 않는다
 * @param madeAgent 이 연결을 맡기려고 서버가 만든 에이전트의 번호. 사용자가 따로 붙인 에이전트와 구분한다. 만든 적이 없으면 null
 */
public record ConnectionFields(
    Map<String, String> values, Map<String, String> secretPrefixes, ConnectionAuth auth, List<Long> formerAgents, Long madeAgent) {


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
        this(values, secretPrefixes, auth, List.of(), null);
    }


    /** 칸 값만 바꾸고 붙었던 에이전트의 기록은 이어 간다. */
    ConnectionFields withAgentsOf(ConnectionFields previous) {
        return new ConnectionFields(values, secretPrefixes, auth, previous.formerAgents, previous.madeAgent);
    }


    ConnectionFields withAuth(ConnectionAuth changed) {
        return new ConnectionFields(values, secretPrefixes, changed, formerAgents, madeAgent);
    }


    /** 연결을 끊어 떨어진 에이전트를 맨 앞에 둔다. 이미 있으면 앞으로 옮긴다. */
    ConnectionFields withFormerAgent(Long agentId) {
        List<Long> agents = Stream.concat(Stream.of(agentId), withoutFormerAgent(agentId).formerAgents.stream())
            .limit(FORMER_AGENTS_LIMIT)
            .toList();
        return new ConnectionFields(values, secretPrefixes, auth, agents, madeAgent);
    }


    ConnectionFields withoutFormerAgent(Long agentId) {
        List<Long> agents = formerAgents.stream().filter(id -> !Objects.equals(id, agentId)).toList();
        return new ConnectionFields(values, secretPrefixes, auth, agents, madeAgent);
    }


    ConnectionFields withMadeAgent(Long agentId) {
        return new ConnectionFields(values, secretPrefixes, auth, formerAgents, agentId);
    }


    public static ConnectionFields empty() {
        return new ConnectionFields(Map.of(), Map.of());
    }


    private static Map<String, String> copy(Map<String, String> source) {
        return source == null ? Map.of() : Collections.unmodifiableMap(new LinkedHashMap<>(source));
    }
}
