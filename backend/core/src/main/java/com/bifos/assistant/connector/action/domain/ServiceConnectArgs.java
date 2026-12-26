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
 * <p>{@code site} 는 서버가 정한 등록 도메인이다. 연결한 뒤 할 일이 있는지는 적지 않고 비서가 사용자의 처음 메시지로 정한다(스펙 REQ2). 플러그인 연결 칸 카드(PR2 후반)의 줄은 {@code site} 가
 * 비고 {@code connector} 에 플러그인 번호가 있다. 암호문 칸({@code args_json})에 둔다.
 *
 * @param site 연결할 사이트의 등록 도메인. 플러그인 연결이면 빈 글이다
 * @param connector 연결 칸 카드로 연결할 플러그인 번호. 사이트 로그인이면 빈 글이다
 * @param loginHost 카드를 적을 때 읽은 로그인 화면의 호스트. 등록 도메인이 {@code site} 와 같을 때만 둔다. 없으면 빈 글이고 json 에 넣지 않는다
 */
public record ServiceConnectArgs(String site, String connector, String loginHost) {


    private static final JsonMapper JSON = JsonMapper.builder().build();

    public ServiceConnectArgs {
        connector = connector == null ? "" : connector;
        loginHost = loginHost == null ? "" : loginHost;
    }


    /** 사이트 로그인 줄의 인자다. */
    public ServiceConnectArgs(String site) {
        this(site, "", "");
    }


    /** 플러그인 연결 칸 카드 줄의 인자다. */
    public static ServiceConnectArgs plugin(String connector) {
        return new ServiceConnectArgs("", connector, "");
    }


    /** 플러그인 연결 칸 카드 줄인가. */
    public boolean forPlugin() {
        return !connector.isEmpty();
    }


    /** 로그인 화면의 호스트를 붙인 인자다. 빈 값이면 지금 인자 그대로다. */
    public ServiceConnectArgs withLoginHost(String host) {
        if (host == null || host.isBlank()) {
            return this;
        }
        return new ServiceConnectArgs(site, connector, host);
    }


    /** 줄의 인자 글이다. 넣은 순서가 해시를 정하므로 바꾸지 않는다. 플러그인 번호와 로그인 호스트는 있을 때만 끝에 더해 옛 줄의 해시를 지킨다. */
    public String json() {
        return JSON.writeValueAsString(new Stored(site, forPlugin() ? connector : null, loginHost.isBlank() ? null : loginHost));
    }


    /** 줄에 적는 모양이다. 칸의 순서가 해시를 정한다. */
    @JsonPropertyOrder({"site", "connector", "loginHost"})
    private record Stored(String site, @JsonInclude(JsonInclude.Include.NON_NULL) String connector,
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


    /** 그 줄이 {@code service_connect} 면 인자다. 읽지 못하면 사이트와 플러그인이 빈 인자다. */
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
                return new ServiceConnectArgs("");
            }
            JsonNode connector = node.get("connector");
            JsonNode site = node.get("site");
            JsonNode loginHost = node.get("loginHost");
            return new ServiceConnectArgs(site != null && site.isString() ? site.asString() : "",
                connector != null && connector.isString() ? connector.asString() : "",
                loginHost != null && loginHost.isString() ? loginHost.asString() : "");
        } catch (JacksonException ex) {
            return new ServiceConnectArgs("");
        }
    }
}
