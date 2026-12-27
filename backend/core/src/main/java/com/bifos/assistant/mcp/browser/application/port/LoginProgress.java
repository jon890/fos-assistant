package com.bifos.assistant.mcp.browser.application.port;

import com.bifos.assistant.usage.execution.domain.AgentExecution;
import com.bifos.assistant.shared.auth.CurrentUser;
import java.util.Optional;

/** 비서가 하는 로그인이 어느 일의 것인지 묻고, 마쳤다고 전하는 곳이다. 카드와 이어 가기를 아는 {@code connector} 가 구현한다. */
public interface LoginProgress {

    /** 그 실행이 속한 일의 번호다. 카드를 거쳐 이어 가도 같다. 앞 실행을 알 수 없으면 비어 있다. */
    Optional<String> workOf(AgentExecution origin);


    /**
     * 비서가 로그인된 화면을 읽었다. 그 로그인을 기다리던 곳에 전한다. 던지지 않는다. CDP 를 부르므로 트랜잭션 밖에서 부른다.
     *
     * @param filled 이 일이 저장한 값을 넣은 로그인인가. 이미 로그인돼 있던 화면이면 거짓이다
     */
    void signedIn(CurrentUser user, AgentExecution origin, String tabId, String site, boolean filled);
}
