package com.bifos.assistant.orchestration.work.application;

import com.bifos.assistant.context.application.port.PlanPreviewSwitch;
import com.bifos.assistant.orchestration.delegation.config.DelegationProperties;
import com.bifos.assistant.shared.config.LiveProperties;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

/** 설정 {@code assistant.delegation.plan-preview} 의 지금 값을 지시문 조립에 알려 준다. 도구 정의가 보는 값과 같다. */
@Component
@RequiredArgsConstructor
class PlanPreviewSetting implements PlanPreviewSwitch {

    private final LiveProperties<DelegationProperties> delegation;


    @Override
    public boolean enabled() {
        return delegation.current().planPreview();
    }
}
