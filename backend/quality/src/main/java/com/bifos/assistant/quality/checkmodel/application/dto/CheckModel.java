package com.bifos.assistant.quality.checkmodel.application.dto;

import com.bifos.assistant.model.domain.ModelChoice;
import com.bifos.assistant.quality.domain.type.CheckReason;

/**
 * 확인 한 번이 돌 모델이다. 확인을 시작할 때 한 번 정하고 끝까지 바꾸지 않는다.
 *
 * @param choice 고정할 모델. 관리자가 정하지 않았거나 정한 값에서 모델을 읽지 못했으면 null 이다
 * @param blocked 정한 모델로 돌 수 없는 까닭. 있으면 기능을 보내지 않는다. 다른 모델로 넘어가지 않는다
 */
public record CheckModel(ModelChoice choice, CheckReason blocked) {

    /** 그림 도구가 부르는 서비스의 provider 다. 대화 모델을 바꿔도 그림은 늘 이 구독의 한도로 만든다. */
    private static final String IMAGE_PROVIDER = "openai-codex";


    /** 정하지 않은 확인이다. 평가 사용자의 기본 단계로 돈다. */
    public static CheckModel shared() {
        return new CheckModel(null, null);
    }


    public boolean pinned() {
        return choice != null;
    }


    /** 그림 기능을 건너뛸까. 정한 모델이 그림 서비스와 다른 provider 면 확인이 아끼려던 한도를 쓰므로 보내지 않는다. */
    public boolean skipsImage() {
        return pinned() && !IMAGE_PROVIDER.equals(choice.provider());
    }
}
