package com.bifos.assistant.chat.modelchoice.application.dto;

/** 보낼 모델과 그 모델로 시작한 실행이다. */
public record StartedModelExecution<T>(ResolvedModelTier model, T execution) {
}
