package com.bifos.assistant.hermes.application.port;

import com.bifos.assistant.hermes.application.dto.ModelProviderCredentialWrite;
import com.bifos.assistant.shared.error.ApiException;
import java.util.List;

/** 대시보드 plugin 으로 profile 에 개인 구독 토큰을 쓰고 지운다({@code /api/model-provider-credentials}). */
public interface HermesModelProviderCredentialClient {

    /**
     * 그 profile 에 토큰과 provider 플러그인, 그 설정을 쓴다. 값은 로그와 예외에 남기지 않는다.
     *
     * @param provider provider 선언 id
     * @param revision 그 값의 비밀이 아닌 번호
     * @throws ApiException {@code HERMES_UNAVAILABLE}. 부르지 못했거나 성공으로 답하지 않았을 때
     */
    ModelProviderCredentialWrite putCredential(String profile, String provider, String value, String revision);


    /**
     * 토큰과 함께 단계가 쓰는 모델을 보낸다. plugin 은 자동 목록에 없는 모델에도 사진 지원을 표시한다. 옛 plugin 은 모르는 칸이 있는 요청을
     * 거절하므로 선언에 모델 목록 칸({@code catalog})이 있을 때만 부른다.
     */
    ModelProviderCredentialWrite putCredential(String profile, String provider, String value, String revision, List<String> models);


    /**
     * 그 profile 에서 토큰과 provider 플러그인, 그 설정을 지운다. 없으면 성공이다.
     *
     * @throws ApiException {@code HERMES_UNAVAILABLE}. 부르지 못했거나 성공으로 답하지 않았을 때
     */
    void deleteCredential(String profile, String provider);


    /** 지금 profile 설정으로 입력 모드와 모델 지원이 모두 사진 원본 전달을 허용하는지 본다. */
    boolean allowsNativeImages(String profile, String provider, String model);
}
