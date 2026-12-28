package com.bifos.assistant.hermes.application.dto;

/**
 * 대시보드 plugin 이 회사에서 로그인 코드를 받은 답이다({@code POST /api/model-provider-logins/start}).
 *
 * <p>{@code STARTED} 가 아니면 나머지 칸이 비었다.
 *
 * @param login 승인을 물을 때 그대로 돌려줄 내부 값. 화면과 로그에 내지 않고 암호화해 둔다
 */
public record ModelProviderLoginStart(
    Outcome outcome, String userCode, String verificationUrl, Integer intervalSeconds, Integer expiresInSeconds, String login) {

    /** 코드를 받은 결과다. */
    public enum Outcome {
        STARTED,
        /** 잠깐의 장애다. */
        UNAVAILABLE,
        /** 회사가 거절했다. */
        FAILED
    }


    @Override
    public String toString() {
        return "ModelProviderLoginStart[outcome=" + outcome + "]";
    }
}
