package com.bifos.assistant.chat.modelchoice.application.port;

/**
 * 개인 구독 범주 실행이 실패한 뒤 토큰 상태와 알림을 다룬다(Claude 구독 설계 「실패 분류」).
 *
 * <p>토큰 항목과 profile 반영은 {@code chat} 보다 위층의 {@code subscription} 이 갖는다. 그래서 port 를 여기 두고 그쪽이 구현한다.
 */
public interface PersonalCredentialFailures {

    /** 그 에이전트 profile 에 그 선언의 토큰이 반영됐다고 확인한 번호다. 확인한 적이 없으면 null 이다. */
    String appliedRevision(Long agentId, String declarationId);


    /**
     * 인증 실패를 받았다. 실행이 시작할 때 든 번호가 지금 항목과 같고 다시 쓰기가 같은 값을 확인했을 때만 항목을 거절됨으로 바꾸고 주인에게 알린다.
     * 토큰 사본은 지우지 않는다.
     */
    void authFailed(Long agentId, String declarationId, String revisionAtStart);


    /** provider 를 부르지 못했다. 다시 써서 고쳐지지 않으면 관리자에게 알린다. */
    void unavailable(Long agentId, String declarationId);
}
