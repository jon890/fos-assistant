package com.bifos.assistant.quality.checkmodel.application.dto;

import com.bifos.assistant.model.domain.type.ModelTier;

/**
 * 관리자가 배포 뒤 확인에 정한 개인 구독 범주와 단계다. 모델 이름은 담지 않는다. 확인을 시작할 때 그룹의 단계표에서 읽는다.
 *
 * @param category 개인 구독 선언의 id
 */
public record CheckModelChoice(String category, ModelTier tier) {
}
