package com.bifos.assistant.browser.login.application.port;

import com.bifos.assistant.browser.domain.BrowserKey;
import com.bifos.assistant.browser.login.domain.type.LoginStep;
import java.util.UUID;

/**
 * 접힌 로그인 카드의 뒤 따라가기({@code LoginCardFollow})가 위로 알리는 포트다(docs/features/browser/in-chat-login/design.md 의 「PR11 접힌 줄과 서버
 * 단계」). {@code connector.handoff} 가 구현한다. 백그라운드 스레드에서 불리므로 구현이 필요한 트랜잭션을 스스로 연다.
 */
public interface LoginCardSignals {

    /**
     * 사람이 할 단계가 생겨 카드를 다시 펼쳤다. 다시 펼칠 때마다 한 번 불린다.
     *
     * @param handoffId 넘기기 공개 번호
     * @param step 펼친 카드의 단계
     * @param siteMessage 사이트 거부 문구. 넣은 값으로 가린 글이고 없으면 null
     * @param siteName 사이트 이름
     */
    void reopened(UUID handoffId, BrowserKey browserKey, LoginStep step, String siteMessage, String siteName);


    /** 로그인이 끝나 저장까지 마쳤다. */
    void finished(UUID handoffId, BrowserKey browserKey);
}
