package com.bifos.assistant.connector.handoff.application.dto;

import com.bifos.assistant.browser.login.domain.LoginSites;
import java.util.Collection;

/**
 * 시간이 지나 닫힌 로그인 카드 하나다. 다음 글이 그 로그인의 일을 이어 갔는지는 이 카드의 플러그인과 사이트로만 본다. 같은 답이나 옆 하위 작업이 쓴 다른 도구는 세지 않는다.
 *
 * @param connectorId 로그인할 플러그인 번호. 사이트에 로그인하는 비서의 카드면 null 이다. 비서의 번호는 사이트와 상관없이 같아 일을 구분하지 못한다
 * @param site 로그인할 사이트(등록 도메인). 모르면 null
 */
public record ExpiredLogin(ExpiredLoginState state, String connectorId, String site) {

    /** 그 플러그인들이나 사이트들을 쓴 실행이 이 로그인의 일을 다시 했는가. */
    public boolean usedBy(Collection<String> connectorIds, Collection<String> sites) {
        return connectorId != null && connectorIds.contains(connectorId)
            || sites.stream().anyMatch(used -> LoginSites.serviceSite(site, used).isPresent());
    }
}
