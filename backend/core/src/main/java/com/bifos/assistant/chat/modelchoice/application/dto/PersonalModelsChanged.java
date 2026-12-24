package com.bifos.assistant.chat.modelchoice.application.dto;

/** 관리자가 개인 구독 범주의 단계를 저장했다. profile 의 모델 설정을 다시 맞출 때 듣는다. */
public record PersonalModelsChanged(Long groupId) {
}
