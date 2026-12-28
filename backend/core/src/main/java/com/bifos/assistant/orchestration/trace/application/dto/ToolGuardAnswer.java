package com.bifos.assistant.orchestration.trace.application.dto;

/**
 * 도구 판정 하나의 답이다(ADR-20261105 / event-watch).
 *
 * @param allowed 그 도구 호출을 통과시키는가
 * @param message 막을 때 모델이 받을 글. 통과면 null
 * @param modelTier 푼 실행의 모델 단계. 단계가 없거나 통과가 아니면 null
 * @param modelLabel 푼 실행의 읽기 쉬운 모델 이름. 단계를 모르면 null
 */
public record ToolGuardAnswer(boolean allowed, String message, String modelTier, String modelLabel) {

    public static ToolGuardAnswer allow() {
        return allow(null, null);
    }


    /** 푼 실행의 모델 단계와 이름을 실은 허용 답이다. 단계를 모르면 두 칸이 null 이다. */
    public static ToolGuardAnswer allow(String modelTier, String modelLabel) {
        return new ToolGuardAnswer(true, null, modelTier, modelLabel);
    }


    public static ToolGuardAnswer block(String message) {
        return new ToolGuardAnswer(false, message, null, null);
    }
}
