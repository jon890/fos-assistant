package com.bifos.assistant.connector.connection.application.dto;

import com.bifos.assistant.shared.error.ApiException;
import com.bifos.assistant.shared.error.ErrorCode;
import java.util.Optional;
import java.util.Set;
import tools.jackson.databind.JsonNode;

/**
 * 연결 확인 도구가 서비스 로그인 화면에서 멈췄다는 결과다. 칸이 없는 플러그인은 로그인한 뒤에야 확인이 통과한다.
 *
 * <p>플러그인은 지금 도구처럼 {@code status: HUMAN_ACTION_REQUIRED} 와 {@code handoff: {code, need: login, tab}} 를 낸다. 정확히 이 모양일 때만
 * 읽는다. 연결은 저장하지 않는다. 남긴 탭은 대화의 연결 카드가 로그인 카드로 바뀔 때 쓴다.
 */
public class ConnectorLoginRequired extends ApiException {

    private static final String TAB = "[A-Za-z0-9]{1,128}";
    private static final String CODE = "[A-Z][A-Z0-9_]{0,63}";

    private final String tab;


    private ConnectorLoginRequired(String tab) {
        super(ErrorCode.CONNECTOR_LOGIN_REQUIRED, "the connector check stopped at a login screen");
        this.tab = tab;
    }


    /** 확인 도구가 로그인 화면에 남긴 탭이다. */
    public String tab() {
        return tab;
    }


    /** 확인 도구가 사람이 해야 하는 화면에서 멈췄다는 결과인가. 로그인으로 이어 갈 수 없는 모양도 포함한다. 연결을 저장하면 안 된다. */
    public static boolean stoppedForHuman(JsonNode result) {
        return result != null && result.isObject() && "HUMAN_ACTION_REQUIRED".equals(result.path("status").asString(""));
    }


    /** 확인 도구의 성공 결과가 로그인에서 멈춘 모양이면 그 탭을 담아 돌려준다. */
    public static Optional<ConnectorLoginRequired> of(JsonNode result) {
        if (result == null || !result.isObject() || !"HUMAN_ACTION_REQUIRED".equals(result.path("status").asString(""))) {
            return Optional.empty();
        }
        JsonNode handoff = result.get("handoff");
        if (handoff == null || !handoff.isObject() || !handoff.propertyNames().equals(Set.of("code", "need", "tab"))
            || !handoff.get("code").isString() || !handoff.get("code").stringValue().matches(CODE)
            || !"login".equals(handoff.get("need").asString(""))
            || !handoff.get("tab").isString() || !handoff.get("tab").stringValue().matches(TAB)) {
            return Optional.empty();
        }
        return Optional.of(new ConnectorLoginRequired(handoff.get("tab").stringValue()));
    }
}
