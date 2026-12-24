package com.bifos.assistant.browser.login.application.port;

import java.util.UUID;

/**
 * 로그인 화면을 판단한 모델이 사이트가 로그인을 막았다고 본 카드를 알리는 포트다(docs/features/browser/login-card-reopen/design.md 의 "사이트가 막은 카드").
 * {@code connector.workloop} 이 구현한다. 백그라운드 스레드에서도 불리므로 구현이 필요한 트랜잭션을 스스로 연다.
 */
public interface LoginCardBlocks {

    /**
     * 열린 로그인 카드에 막힘을 남긴다. 이미 닫혔거나 로그인을 확인한 카드는 바꾸지 않는다. 여러 번 불러도 결과가 같다.
     *
     * @param handoffId 넘기기 공개 번호
     * @param site 로그인 진행 기록이 아는 사이트. 카드에 사이트가 없을 때 함께 적는다. 모르면 null 이나 빈 글이다
     */
    void blocked(UUID handoffId, Long userId, String site);
}
