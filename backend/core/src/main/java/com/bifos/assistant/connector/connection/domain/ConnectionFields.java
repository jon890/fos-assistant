package com.bifos.assistant.connector.connection.domain;

import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * 연결에 저장하는 칸 값이다.
 *
 * <p>비밀 칸의 원문은 담지 않는다. 비밀 칸은 앞부분만 {@code secretPrefixes} 에 두고, 비밀이 아닌 칸은 값 그대로
 * {@code values} 에 둔다. 어느 칸이 비밀인지는 manifest 로 판정하므로 이 record 를 만드는 쪽이 나눠 넣는다.
 *
 * @param values 비밀이 아닌 칸의 값
 * @param secretPrefixes 비밀 칸의 앞 4자. 값이 16자 미만인 칸은 없다
 * @param auth 연결 방식과 다시 연결 필요 상태
 * @param homeAgent 끊었다 다시 연결할 때 붙일 원래 에이전트의 번호. 이 연결을 맡기려고 서버가 만든 에이전트이고, 만든 기록이 없으면 마지막까지 붙어 있던
 * 에이전트다. 없으면 null
 * @param detachedAgent 사용자가 직접 떼어 붙은 곳이 없어졌을 때 마지막으로 뗀 에이전트의 번호. 어디에든 다시 붙거나 연결을 끊으면 null
 */
public record ConnectionFields(
    Map<String, String> values, Map<String, String> secretPrefixes, ConnectionAuth auth, Long homeAgent, Long detachedAgent) {


    public ConnectionFields {
        values = copy(values);
        secretPrefixes = copy(secretPrefixes);
        auth = auth == null ? ConnectionAuth.MANUAL : auth;
    }


    public ConnectionFields(Map<String, String> values, Map<String, String> secretPrefixes) {
        this(values, secretPrefixes, ConnectionAuth.MANUAL);
    }


    public ConnectionFields(Map<String, String> values, Map<String, String> secretPrefixes, ConnectionAuth auth) {
        this(values, secretPrefixes, auth, null, null);
    }


    /** 칸 값만 바꾸고 붙었던 에이전트의 기록은 이어 간다. */
    ConnectionFields withAgentsOf(ConnectionFields previous) {
        return new ConnectionFields(values, secretPrefixes, auth, previous.homeAgent, previous.detachedAgent);
    }


    ConnectionFields withAuth(ConnectionAuth changed) {
        return new ConnectionFields(values, secretPrefixes, changed, homeAgent, detachedAgent);
    }


    ConnectionFields withHomeAgent(Long agentId) {
        return new ConnectionFields(values, secretPrefixes, auth, agentId, detachedAgent);
    }


    ConnectionFields withDetachedAgent(Long agentId) {
        return new ConnectionFields(values, secretPrefixes, auth, homeAgent, agentId);
    }


    public static ConnectionFields empty() {
        return new ConnectionFields(Map.of(), Map.of());
    }


    private static Map<String, String> copy(Map<String, String> source) {
        return source == null ? Map.of() : Collections.unmodifiableMap(new LinkedHashMap<>(source));
    }
}
