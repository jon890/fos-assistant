package com.bifos.assistant.chat.modelchoice.application.dto;

import com.bifos.assistant.model.domain.type.ModelTier;

/**
 * 범주와 단계 한 쌍이다. 대화와 사용자 기본에 함께 저장한다.
 *
 * @param category 선언 id. null 이면 공용 범주다
 * @param tier 단계. 공용 범주에서만 null 일 수 있다
 */
public record CategoryChoice(String category, ModelTier tier) {
}
