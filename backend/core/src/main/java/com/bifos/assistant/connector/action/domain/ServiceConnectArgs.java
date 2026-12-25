package com.bifos.assistant.connector.action.domain;

import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.annotation.JsonPropertyOrder;
import java.util.Optional;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * Control Plane 동작 {@code service_connect} 줄의 인자다(docs/features/connectors/chat-service-connection/design.md 의 「PR2 연결 도구」, 설계 DECISION2).
 *
 * <p>{@code site} 는 서버가 정한 등록 도메인이고 {@code then} 은 연결과 함께 부탁한 일이 있는가다. 플러그인 연결 칸 카드(PR2 후반)의 줄은 {@code site} 가
 * 비고 {@code connector} 에 플러그인 번호가 있다. 암호문 칸({@code args_json})에 둔다.
 *
 * @param site 연결할 사이트의 등록 도메인. 플러그인 연결이면 빈 글이다
 * @param then 연결이 끝난 뒤 맡긴 일을 이어 가는가
 * @param connector 연결 칸 카드로 연결할 플러그인 번호. 사이트 로그인이면 빈 글이다
 * @param loginHost 카드를 적을 때 읽은 로그인 화면의 호스트. 등록 도메인이 {@code site} 와 같을 때만 둔다. 없으면 빈 글이고 json 에 넣지 않는다
 */
public record ServiceConnectArgs(String site, boolean then, String connector, String loginHost) {


    private static final JsonMapper JSON = JsonMapper.builder().build();

    public ServiceConnectArgs {
        connector = connector == null ? "" : connector;
        loginHost = loginHost == null ? "" : loginHost;
    }


    /** 호스트를 아직 모르는 줄의 인자다. */
    public ServiceConnectArgs(String site, boolean then, String connector) {
        this(site, then, connector, "");
    }


    /** 사이트 로그인 줄의 인자다. */
    public ServiceConnectArgs(String site, boolean then) {
        this(site, then, "");
    }


    /** 플러그인 연결 칸 카드 줄의 인자다. */
    public static ServiceConnectArgs plugin(String connector, boolean then) {
        return new ServiceConnectArgs("", then, connector);
    }


    /** 플러그인 연결 칸 카드 줄인가. */
    public boolean forPlugin() {
        return !connector.isEmpty();
    }


    /** 연결과 함께 부탁한 일이 생긴 인자다. 로그인 화면의 호스트는 그대로 둔다. */
    public ServiceConnectArgs withThen() {
        return new ServiceConnectArgs(site, true, connector, loginHost);
    }


    /** 로그인 화면의 호스트를 붙인 인자다. 빈 값이면 지금 인자 그대로다. */
    public ServiceConnectArgs withLoginHost(String host) {
        if (host == null || host.isBlank()) {
            return this;
        }
        return new ServiceConnectArgs(site, then, connector, host);
    }


    /** 줄의 인자 글이다. 넣은 순서가 해시를 정하므로 바꾸지 않는다. 플러그인 번호와 로그인 호스트는 있을 때만 끝에 더해 옛 줄의 해시를 지킨다. */
    public String json() {
        return JSON.writeValueAsString(new Stored(site, then, forPlugin() ? connector : null, loginHost.isBlank() ? null : loginHost));
    }


    /** 줄에 적는 모양이다. 칸의 순서가 해시를 정한다. */
    @JsonPropertyOrder({"site", "then", "connector", "loginHost"})
    private record Stored(String site, boolean then, @JsonInclude(JsonInclude.Include.NON_NULL) String connector,
        @JsonInclude(JsonInclude.Include.NON_NULL) String loginHost) {
    }


    /** 재기동 뒤에도 서버가 카드 생성 때 확인해 봉인한 사이트만 비교한다. */
    public static Optional<String> loginSiteOf(ConnectorAction action) {
        if (!ControlPlaneActions.owns(action)
            || !(ControlPlaneActions.BROWSER_LOGIN.equals(action.toolName()) || ControlPlaneActions.SERVICE_CONNECT.equals(action.toolName()))) {
            return Optional.empty();
        }
        return Optional.of(parse(action.argsJson()).site()).filter(site -> !site.isBlank());
    }


    /** 카드를 적을 때 확인해 둔 로그인 화면의 호스트다. 없거나 그 줄이 로그인이 아니면 빈 값이다. */
    public static Optional<String> loginHostOf(ConnectorAction action) {
        if (!ControlPlaneActions.owns(action)
            || !(ControlPlaneActions.BROWSER_LOGIN.equals(action.toolName()) || ControlPlaneActions.SERVICE_CONNECT.equals(action.toolName()))) {
            return Optional.empty();
        }
        return Optional.of(parse(action.argsJson()).loginHost()).filter(host -> !host.isBlank());
    }


    /** 그 줄이 {@code service_connect} 면 인자다. 읽지 못하면 {@code then} 을 참으로 본다. 틀려도 이어 가기가 될 뿐 권한은 바뀌지 않는다(스펙 DECISION31). */
    public static Optional<ServiceConnectArgs> of(ConnectorAction action) {
        if (!ControlPlaneActions.owns(action) || !ControlPlaneActions.SERVICE_CONNECT.equals(action.toolName())) {
            return Optional.empty();
        }
        return Optional.of(parse(action.argsJson()));
    }


    /**
     * 그 줄이 카드로 연결할 플러그인 번호다. 플러그인 연결 칸 카드의 사이트 연결 줄이면 인자의 번호이고, 그 밖에는 줄의 연결 번호다. 연결 칸 카드 API 와 카드 이름이
     * 같은 번호를 읽게 한다.
     */
    public static String connectorOf(ConnectorAction action) {
        return of(action).filter(ServiceConnectArgs::forPlugin).map(ServiceConnectArgs::connector).orElse(action.connectorId());
    }


    static ServiceConnectArgs parse(String json) {
        try {
            JsonNode node = json == null ? null : JSON.readTree(json);
            if (node == null || !node.isObject()) {
                return new ServiceConnectArgs("", true);
            }
            JsonNode connector = node.get("connector");
            JsonNode site = node.get("site");
            JsonNode then = node.get("then");
            JsonNode loginHost = node.get("loginHost");
            return new ServiceConnectArgs(site != null && site.isString() ? site.asString() : "", then == null || !then.isBoolean() || then.asBoolean(),
                connector != null && connector.isString() ? connector.asString() : "",
                loginHost != null && loginHost.isString() ? loginHost.asString() : "");
        } catch (JacksonException ex) {
            return new ServiceConnectArgs("", true);
        }
    }


    /** 연결만 부탁한 카드가 끝났을 때 보일 서비스 이름으로 알림 줄을 만든다(스펙 REQ2). */
    public static String connectedNoticeOf(String name) {
        return "연결됐어요. 이제 " + name + " 일을 맡겨 주세요.";
    }
}
