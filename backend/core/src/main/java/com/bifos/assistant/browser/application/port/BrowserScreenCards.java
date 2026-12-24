package com.bifos.assistant.browser.application.port;

import com.bifos.assistant.browser.domain.BrowserKey;
import java.util.Optional;
import java.util.UUID;

/** 넘기기 카드로 원격 화면을 열 때 그 카드가 어느 일의 브라우저를 넘겼는지 답한다. */
public interface BrowserScreenCards {

    /** 그 사용자의 열린 카드이고 사람이 브라우저 화면에서 할 일이 남았을 때만 준다. 남의 카드, 닫힌 카드, 없는 카드는 모두 비어 있다. */
    Optional<BrowserKey> find(Long userId, UUID handoffId);
}
