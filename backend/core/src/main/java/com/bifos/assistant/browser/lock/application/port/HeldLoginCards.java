package com.bifos.assistant.browser.lock.application.port;

import com.bifos.assistant.browser.lock.application.dto.HeldLogin;
import com.bifos.assistant.browser.lock.application.dto.LoginCardWish;
import java.util.Optional;

/** 새 글로 시작한 turn 을 막은 것이 같은 대화의 로그인 카드인지 알리고, 부탁받으면 그 자리를 넘긴다. 구현은 넘기기 카드를 가진 connector 쪽이 둔다. */
public interface HeldLoginCards {

    /**
     * 그 실행을 막은 로그인 카드다. 다음이 모두 맞을 때만 답한다. 브라우저를 붙잡은 것이 같은 대화의 로그인 카드이고, 그 실행이 카드보다 나중에 온 사람의 새
     * 글로 시작했다. 아니면 빈 값이고 부른 쪽은 지금처럼 차례를 기다린다.
     *
     * @param wish 그 카드에 바라는 것. {@code REPLACE} 는 바꿀 수 있을 때만 그 카드의 자리를 이 실행으로 넘기고, {@code KEEP} 은 로그인이 끝나면 하던 일을
     * 이어 가게 적어 둔다
     */
    Optional<HeldLogin> find(Long userId, Long executionId, LoginCardWish wish);
}
