package com.bifos.assistant.connector.action.domain;

import com.bifos.assistant.browser.login.domain.LoginSites;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Optional;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * Control Plane 동작 {@code service_connect} 줄의 인자다(docs/features/connectors/chat-service-connection/design.md 의 「PR2 연결 도구」, 설계 DECISION2).
 *
 * <p>{@code site} 는 서버가 정한 등록 도메인이고 {@code then} 은 연결과 함께 부탁한 일이 있는가다. 암호문 칸({@code args_json})에 둔다.
 *
 * @param site 연결할 사이트의 등록 도메인
 * @param then 연결이 끝난 뒤 맡긴 일을 이어 가는가
 */
public record ServiceConnectArgs(String site, boolean then) {

    private static final JsonMapper JSON = JsonMapper.builder().build();


    /** 줄의 인자 글이다. 넣은 순서가 해시를 정하므로 바꾸지 않는다. */
    public String json() {
        Map<String, Object> args = new LinkedHashMap<>();
        args.put("site", site);
        args.put("then", then);
        return JSON.writeValueAsString(args);
    }


    /** 그 줄이 {@code service_connect} 면 인자다. 읽지 못하면 {@code then} 을 참으로 본다. 틀려도 이어 가기가 될 뿐 권한은 바뀌지 않는다(스펙 DECISION31). */
    public static Optional<ServiceConnectArgs> of(ConnectorAction action) {
        if (!ControlPlaneActions.owns(action) || !ControlPlaneActions.SERVICE_CONNECT.equals(action.toolName())) {
            return Optional.empty();
        }
        return Optional.of(parse(action.argsJson()));
    }


    static ServiceConnectArgs parse(String json) {
        try {
            JsonNode node = json == null ? null : JSON.readTree(json);
            if (node == null || !node.isObject()) {
                return new ServiceConnectArgs("", true);
            }
            JsonNode site = node.get("site");
            JsonNode then = node.get("then");
            return new ServiceConnectArgs(site != null && site.isString() ? site.asString() : "", then == null || !then.isBoolean() || then.asBoolean());
        } catch (JacksonException ex) {
            return new ServiceConnectArgs("", true);
        }
    }


    /** 연결만 부탁한 카드가 끝났을 때 남기는 알림 줄이다(스펙 REQ2). */
    public static String connectedNotice(String site) {
        return "연결됐어요. 이제 " + LoginSites.name(site) + " 일을 맡겨 주세요.";
    }
}
