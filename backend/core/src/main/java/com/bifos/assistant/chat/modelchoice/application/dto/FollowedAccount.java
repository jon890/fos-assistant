package com.bifos.assistant.chat.modelchoice.application.dto;

/**
 * 이어 하기가 따를 계정이다. 같은 값이면 한 turn 으로 묶을 수 있다(docs/features/admin/usage-daily-quota/design.md 의 "시작 종류").
 *
 * @param known 원래 실행의 계정을 안다. 모르면 지금의 모델 규칙으로 돈다
 * @param evaluation 품질 평가의 실행이다. 사람의 실행과 묶지 않는다
 * @param provider 자기 구독의 Hermes provider. 공용이면 null 이다
 */
public record FollowedAccount(boolean known, boolean evaluation, String provider) {

    /** 따를 실행을 모르거나 그 실행이 모델을 정하지 못했다. */
    public static final FollowedAccount UNKNOWN = new FollowedAccount(false, false, null);
}
