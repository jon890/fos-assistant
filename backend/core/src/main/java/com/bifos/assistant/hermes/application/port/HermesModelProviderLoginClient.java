package com.bifos.assistant.hermes.application.port;

import com.bifos.assistant.hermes.application.dto.ModelProviderLoginPoll;
import com.bifos.assistant.hermes.application.dto.ModelProviderLoginStart;
import com.bifos.assistant.hermes.application.dto.ModelProviderVerification;
import com.bifos.assistant.shared.error.ApiException;

/**
 * 버튼으로 연결하는 구독의 로그인을 대시보드 plugin 에 한 번씩 부탁한다. plugin 은 상태를 갖지 않고 되풀이해 묻지 않는다.
 *
 * <p>모든 메서드는 부르지 못했거나 답의 모양이 틀리면 {@code HERMES_UNAVAILABLE} 의 {@link ApiException} 을 던진다. 토큰과 내부 로그인 값은 로그와
 * 예외에 남기지 않는다.
 */
public interface HermesModelProviderLoginClient {

    /** 회사에서 코드를 받는다. {@code provider} 는 선언 id 다. */
    ModelProviderLoginStart start(String provider);


    /** 승인됐는지 회사에 한 번 묻는다. {@code login} 은 시작할 때 받은 내부 값이다. */
    ModelProviderLoginPoll poll(String provider, String login);


    /** 접근 토큰으로 짧은 모델 요청을 한 번 보낸다. 구독 한도를 요청 하나만큼 쓴다. */
    ModelProviderVerification verify(String provider, String accessToken, String model);
}
