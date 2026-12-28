package com.bifos.assistant.subscription.application.dto;

import com.bifos.assistant.hermes.application.dto.ModelProviderDeclaration;
import com.bifos.assistant.subscription.domain.type.SubscriptionRejection;
import com.bifos.assistant.subscription.domain.type.CredentialState;
import com.bifos.assistant.subscription.domain.type.LoginState;
import java.time.Instant;
import java.util.List;

/**
 * 「AI 구독」 화면의 한 줄이다. 개인 구독 범주 하나와 그 사용자의 토큰 항목이다. 토큰 원문과 암호문은 담지 않는다.
 *
 * @param provider provider 선언 id
 * @param name 범주 이름. 선언을 읽지 못했거나 선언이 사라졌으면 null
 * @param offered 지금 연결하거나 바꿀 수 있는가. 거짓이면 화면은 지우기만 보인다
 * @param appearance 우리가 만든 회사 표식. 선언에 없으면 null
 * @param howTo 연결하는 방법 안내. 선언이 갖는다
 * @param notices 구독을 쓸 때 알아 둘 안내. 선언이 갖고, 언제 펼치는지는 화면이 정한다
 * @param credential 연결한 구독. 없으면 null
 * @param login 기다리거나 연결하지 못하고 끝난 로그인. 없으면 null
 */
public record AiSubscription(
    String provider,
    String name,
    boolean offered,
    SubscriptionMethod method,
    ModelProviderDeclaration.Appearance appearance,
    String howTo,
    List<String> notices,
    Credential credential,
    Login login) {

    public AiSubscription {
        notices = notices == null ? List.of() : List.copyOf(notices);
    }


    /**
     * @param prefix 붙여 넣은 토큰의 앞부분. 짧은 값이거나 버튼으로 연결했으면 null
     * @param savedAt 넣거나 연결한 시각. 갱신으로 바뀌지 않는다
     * @param rejection 버튼으로 연결한 구독이 거절된 까닭
     */
    public record Credential(String prefix, Instant savedAt, CredentialState state, SubscriptionRejection rejection) {
    }

    /**
     * @param userCode 회사 화면에 넣을 코드. 기다리는 중이 아니면 null
     * @param verificationUrl 여는 회사 화면. 기다리는 중이 아니면 null
     */
    public record Login(LoginState state, String userCode, String verificationUrl, Instant expiresAt) {
    }
}
