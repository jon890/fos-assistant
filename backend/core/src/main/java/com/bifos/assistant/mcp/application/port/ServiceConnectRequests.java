package com.bifos.assistant.mcp.application.port;

import com.bifos.assistant.shared.auth.CurrentUser;
import java.util.Map;
import java.util.Optional;
import java.util.function.BiFunction;

/**
 * 대화에서 부탁한 사이트 연결을 한다(docs/features/connectors/chat-service-connection/design.md 의 「PR2 연결 도구」). 연결 동작 줄과 넘기기는
 * {@code connector} 가 갖고 {@code mcp} 가 그보다 아래라 이 인터페이스를 두고 {@code connector} 가 구현한다.
 *
 * <p>돌려주는 표의 {@code status} 가 아래 상수 가운데 하나다. 탭을 열었으면 {@code tab_id} 와 {@code site} 가 있다.
 */
public interface ServiceConnectRequests {
    /** 로그인 카드를 띄웠거나 같은 사이트의 열린 카드를 다시 펼쳤다. */
    String LOGIN_REQUESTED = "login_requested";
    /** 연 화면이 로그인 화면이 아니다. 탭은 남는다. */
    String NOT_LOGIN_PAGE = "not_login_page";
    /** 연 화면이 로그인 화면인지 판단하지 못했다(시간 초과, 오류, 판단 상한). 탭은 남고, 화면에 뜬 코드가 있으면 {@code code} 가 있다. */
    String SCREEN_UNJUDGED = "screen_unjudged";
    /** 저장한 로그인으로 다시 로그인했다. 줄은 적지 않았다. */
    String RELOGGED = "relogged";
    /** 같은 실행이 같은 사이트로 띄운 카드가 이미 닫혔다. */
    String CLOSED = "closed";
    /** 카드를 보일 대화가 없는 실행이다. */
    String NO_CONVERSATION = "no_conversation";
    /** 브라우저가 꺼져 있고 켜지 않았다. */
    String BROWSER_STOPPED = "browser_stopped";
    /** 옮겨 간 주소를 플러그인이 맡는다. */
    String PLUGIN_SITE = "plugin_site";

    /** 이 서비스의 화면이라 열지 않았다. */
    String OWN_SERVICE = "own_service";
    /** 공개 웹 주소가 아니거나 로그인 화면이 HTTPS 를 쓰지 않는다. */
    String INVALID_URL = "invalid_url";
    /** 맡는 사이트를 판정하지 못했다. 열지 않았다. */
    String UNAVAILABLE = "unavailable";
    /** 플러그인 연결 칸 카드를 띄웠거나 같은 플러그인의 열린 카드를 다시 펼쳤다. */
    String CONNECTION_REQUESTED = "connection_requested";
    /** 그 플러그인은 이미 연결돼 있어 카드 없이 알림 줄만 남겼다. */
    String ALREADY_CONNECTED = "already_connected";
    /** 그 번호의 플러그인이 카탈로그에 없다. */
    String UNKNOWN_CONNECTOR = "unknown_connector";


    /**
     * 그 주소를 그 실행의 탭으로 열고, 로그인 화면이면 로그인 카드를 띄운다. 같은 사용자와 사이트의 열린 카드가 있으면 새 탭을 열지 않는다. CDP 를
     * 부르므로 트랜잭션 밖에서 돈다.
     *
     * @param then 연결과 함께 부탁한 일이 있는가
     * @param start 꺼진 브라우저를 켜도 되는 실행인가
     * @param shownCode 새 카드를 띄우기 직전에 탭과 사이트를 받아 그 화면에 뜬 코드를 읽는다. 카드를 띄웠거나 화면을 판단하지 못했고 코드가 있으면 돌려주는 표의 {@code code} 에 넣는다
     * @throws com.bifos.assistant.shared.error.ApiException 브라우저를 켤 수 없거나 사람이 쥐고 있다
     */
    Map<String, Object> connect(CurrentUser user, Long originExecutionId, String url, boolean then, boolean start, BiFunction<String, String, Optional<String>> shownCode);


    /**
     * 그 플러그인의 연결 칸 카드를 대화에 띄운다. 이미 연결돼 있으면(READY) 카드 없이 알림 줄을 남긴다. 같은 대화에 같은 플러그인의 열린 카드가 있으면 새
     * 줄 없이 그 카드를 다시 펼치고 {@code then} 은 참으로만 바뀐다. 브라우저를 쓰지 않으므로 스위치를 보지 않는다(스펙 DECISION60).
     *
     * @param then 연결과 함께 부탁한 일이 있는가
     */
    Map<String, Object> connectPlugin(CurrentUser user, Long originExecutionId, String connectorId, boolean then);
}
