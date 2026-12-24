package com.bifos.assistant.chat.modelchoice.application.port;

import com.bifos.assistant.model.domain.type.ModelTier;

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


    /**
     * provider 플러그인이 profile 에 토큰이 없다며 거절했다. 다시 써서 고쳐지지 않으면 관리자에게 알린다.
     *
     * @return 실제로 한 일. 대화 안내가 이 결과로 문장을 고른다
     */
    UnavailableOutcome unavailable(Long agentId, String declarationId);


    /**
     * 단계에 정한 모델을 provider 가 받지 않았다. 그 그룹의 관리자에게 모델 이름과 단계를 알린다. 같은 모델은 하루 한 번만 알린다.
     *
     * @param model 실행에 보낸 모델 이름
     */
    void modelRejected(Long agentId, String declarationId, String model, ModelTier tier);


    /** 쓸 수 없음을 다룬 결과다. */
    enum UnavailableOutcome {
        /** 그 그룹의 관리자에게 읽지 않은 알림이 있다. 이번에 만들었거나 이미 있었다. */
        NOTIFIED,
        /** profile 에 토큰을 고쳐 썼다. 다음 실행부터 돈다. */
        REPAIRED,
        /** 자격이 없거나 알릴 관리자가 없어 아무것도 하지 않았다. */
        NONE
    }
}
