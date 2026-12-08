package com.bifos.assistant.context.application.port;

/** 계획 카드 보이기가 지금 켜져 있는지 알려 준다. 설정을 가진 맡기기 쪽이 구현한다(docs/features/agent/plan-preview/design.md 의 「비서의 지시」). */
public interface PlanPreviewSwitch {

    boolean enabled();
}
