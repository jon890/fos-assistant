package com.bifos.assistant.connector.action.application.port;

import com.bifos.assistant.shared.auth.CurrentUser;
import com.bifos.assistant.connector.action.domain.ConnectorAction;
import com.bifos.assistant.usage.execution.domain.AgentExecution;
import com.bifos.assistant.connector.action.domain.ServiceConnectArgs;
import java.util.Optional;
import java.util.UUID;

/**
 * 새 로그인 요청이 다른 사이트의 열린 로그인을 멈추게 할 때, 사용자에게 선택 카드를 만든다.
 *
 * <p>로그인 요청을 받는 {@code connector.action}은 카드의 대상과 수명 판단을 소유하지 않는다. 이 포트의 구현은 현재
 * 로그인 카드와 맡긴 일을 다시 읽어, 선택이 필요하면 그 카드의 공개 번호를 돌려준다.
 */
public interface SiteChangeRequests {

    /**
     * 지금 로그인 요청이 다른 사이트의 일을 멈추게 하면 선택 카드를 만들거나 기존 카드를 돌려준다.
     *
     * @return 선택 카드 공개 번호. 비어 있으면 로그인 요청을 바로 이어도 된다
     */
    default Optional<UUID> offer(CurrentUser user, AgentExecution origin, String site, String tabId, String guide, boolean siteBlocked) {
        return offer(user, origin, site, tabId, guide, null, siteBlocked);
    }


    /**
     * 서비스 연결에서 요청하면 연결 뒤 할 일이 있는지도 함께 보존한다.
     *
     * @param siteBlocked 요청한 화면을 사이트가 막았다고 판단했는가. 고른 뒤에 뜨는 카드에 남긴다
     */
    Optional<UUID> offer(CurrentUser user, AgentExecution origin, String site, String tabId, String guide, ServiceConnectArgs connect, boolean siteBlocked);


    /** 같은 사이트에 자동으로 로그인한 뒤 멈춘 작업을 깨운다. */
    void loggedIn(CurrentUser user, String site);


    /** 새 카드 전이를 쓸 화면 계약이 준비됐는가. */
    default boolean enabled() {
        return false;
    }


    /** 같은 사이트의 새 로그인에 연결하기 전에 앞 카드와 기다리던 작업을 새 카드로 옮긴다. */
    default boolean replaceSameSite(CurrentUser user, ConnectorAction earlier, ConnectorAction replacement) {
        return false;
    }
}
