package com.bifos.assistant.orchestration.subtask.domain;

import com.bifos.assistant.shared.error.ErrorCode;
import java.util.Map;
import lombok.AccessLevel;
import lombok.NoArgsConstructor;

/**
 * 맡긴 실행의 오류 코드를 모델이 읽을 뜻으로 푼다. 코드만 받으면 모델이 다시 할지, 다른 방법을 쓸지 정하지 못한다
 * (docs/features/agent/multi-task-card/design.md 의 「실패한 하위 작업 다시 하기」). 뜻을 모르는 코드는 코드만 준다.
 */
@NoArgsConstructor(access = AccessLevel.PRIVATE)
public final class DelegationFailureText {

    private static final Map<String, String> MEANINGS = Map.of(
        ErrorCode.HERMES_RUN_TIMEOUT.name(), "제한 시간 안에 끝나지 못했다. 일이 길면 더 작게 나눠 맡긴다",
        ErrorCode.HERMES_UNAVAILABLE.name(), "에이전트 실행 서버에 연결하지 못했다. 잠깐의 장애일 수 있다",
        ErrorCode.HERMES_RUN_FAILED.name(), "에이전트 실행 서버가 실행을 끝내지 못했다",
        ErrorCode.HERMES_BUSY.name(), "에이전트 실행 서버가 바빠 시작하지 못했다",
        ErrorCode.PROVIDER_BLOCKED.name(), "고른 모델의 제공자가 요청을 받지 않았다",
        ErrorCode.MODEL_QUOTA_EXHAUSTED.name(), "고른 모델의 사용 한도가 찼다",
        ErrorCode.SHARED_QUOTA_EXHAUSTED.name(),
        "사용자가 오늘 공용 AI 사용량을 다 썼고 맡은 에이전트는 사용자의 구독으로 돌 수 없다. 오늘은 다시 맡겨도 시작하지 못한다. 내일 0시에 다시 채워진다고 사용자에게 알린다",
        ErrorCode.MODEL_NOT_CONFIGURED.name(), "돌 모델이 정해져 있지 않다. 고른 모델 단계가 맡긴 뒤에 비었을 수 있다. model_tier 를 비우거나 다른 단계로 다시 맡긴다",
        "FAILED", "맡은 에이전트의 실행이 답을 내지 못하고 오류로 끝났다",
        "UNKNOWN", "까닭을 알 수 없는 오류로 끝났다");


    /** {@code 오류 코드 X: 뜻} 한 줄이다. 코드가 없으면 코드 없이 끝났다고 적는다. */
    public static String of(String errorCode) {
        if (errorCode == null || errorCode.isBlank()) {
            return "오류 코드 없이 실패로 끝났다";
        }
        String meaning = MEANINGS.get(errorCode);
        return meaning == null ? "오류 코드 " + errorCode : "오류 코드 " + errorCode + ": " + meaning;
    }
}
