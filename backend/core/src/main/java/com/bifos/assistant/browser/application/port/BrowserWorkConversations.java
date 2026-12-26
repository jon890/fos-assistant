package com.bifos.assistant.browser.application.port;

import com.bifos.assistant.browser.domain.BrowserKey;
import java.util.Optional;

/**
 * 브라우저를 쓰는 일이 어느 대화의 것인지 답한다(docs/features/browser/browser-files/design.md 의 「파일을 받은 대화」). 받은 파일을 그 대화에서만 저장하려고 쓴다.
 */
public interface BrowserWorkConversations {

    /** 그 일을 시킨 대화의 번호다. 하위 작업이면 맡긴 대화다. 대화 밖의 일이거나 그 사용자의 일로 확인되지 않으면 빈 값이다. */
    Optional<Long> conversationOf(BrowserKey browserKey);
}
