package com.bifos.assistant.browser.loginattempt.application.port;

import com.bifos.assistant.browser.domain.BrowserKey;
import java.util.Optional;
import java.util.function.Function;

/**
 * 한 일이 자동 로그인을 어디까지 했는지 적는 자리다. 자리는 그 일의 첫 실행이나 하위 작업 줄이라, {@code browser} 가 그 줄을 모르므로 {@code orchestration}
 * 이 구현한다.
 */
public interface WorkLoginRecords {

    /**
     * 그 일의 줄을 잠그고 글을 바꾼 뒤 커밋한다. 겹친 요청은 앞 요청이 적은 글을 본다.
     *
     * @param change 지금 글을 받아 새 글을 낸다. 비어 있으면 바꾸지 않는다
     * @return 바꿨으면 참. 그 일의 줄이 없거나 {@code change} 가 바꾸지 않았으면 거짓
     */
    boolean change(BrowserKey browserKey, Function<String, Optional<String>> change);
}
