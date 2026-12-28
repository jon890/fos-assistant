package com.bifos.assistant.hermes.application.dto;

/**
 * 승인됐는지 회사에 한 번 물은 답이다({@code POST /api/model-provider-logins/poll}).
 *
 * @param accessToken {@code APPROVED} 일 때만 있는 접근 토큰. 로그에 남기지 않는다
 * @param refreshToken {@code APPROVED} 일 때만 있는 갱신 토큰. 로그에 남기지 않는다
 * @param expiresInSeconds 접근 토큰의 남은 시간. 모르면 null
 */
public record ModelProviderLoginPoll(Outcome outcome, String accessToken, String refreshToken, Integer expiresInSeconds) {

    /** 회사의 답이다. */
    public enum Outcome {
        /** 아직 승인하지 않았다. */
        PENDING,
        /** 더 천천히 물어야 한다. */
        SLOW_DOWN,
        APPROVED,
        DENIED,
        EXPIRED,
        /** 잠깐의 장애라 다음에 다시 묻는다. */
        UNAVAILABLE,
        /** 그 밖의 거절이다. */
        FAILED
    }


    @Override
    public String toString() {
        return "ModelProviderLoginPoll[outcome=" + outcome + "]";
    }
}
