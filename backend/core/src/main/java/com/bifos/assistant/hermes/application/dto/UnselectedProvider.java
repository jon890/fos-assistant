package com.bifos.assistant.hermes.application.dto;

import lombok.AccessLevel;
import lombok.NoArgsConstructor;

/**
 * Hermes 설정의 기본 제공자 자리에 두는 이름이다. 모델을 부르지 않는다.
 *
 * <p>Hermes 는 요청이 고른 제공자보다 기본 제공자를 먼저 준비한다. 기본 제공자의 한도가 차거나 토큰이 없으면 다른 제공자를 고른 실행도 시작하지
 * 못한다. 그래서 준비가 실패하지 않는 이름만 있는 제공자를 기본값으로 둔다(hermes/docs/contract/runs-api.md 의 「기본 제공자가 먼저 준비된다」).
 *
 * <p>Hermes 응답을 읽는 곳에서 이 이름을 「기본값 없음」 으로 바꾼다. 그 위의 코드는 이 이름을 모른다.
 */
@NoArgsConstructor(access = AccessLevel.PRIVATE)
public final class UnselectedProvider {

    /** 설정 틀({@code hermes/profile-template}, {@code hermes/judge-profile})과 같은 이름이다. */
    public static final String NAME = "fos-unselected";


    public static boolean is(String provider) {
        return NAME.equals(provider);
    }
}
