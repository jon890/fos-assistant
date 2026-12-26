package com.bifos.assistant.quality.checkmodel.application.dto;

/**
 * 관리자가 읽는 확인 모델 설정의 상태다.
 *
 * @param choice 정한 범주와 단계. 정하지 않았거나 읽지 못하면 null
 * @param unreadable 저장된 값이 깨져 읽지 못한다. 이때 확인은 공용 모델로 돌지 않고 실패한다
 */
public record CheckModelState(CheckModelChoice choice, boolean unreadable) {
}
