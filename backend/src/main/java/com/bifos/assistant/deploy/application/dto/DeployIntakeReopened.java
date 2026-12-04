package com.bifos.assistant.deploy.application.dto;

/** 받지 않기가 닫혀 다시 받는다. 미뤄 둔 이어지는 실행을 여는 쪽이 듣는다. 잠금 밖에서 커밋 뒤에 낸다. */
public record DeployIntakeReopened(Long pauseId) {
}
