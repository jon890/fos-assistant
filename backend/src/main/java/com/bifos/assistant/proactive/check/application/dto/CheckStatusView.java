package com.bifos.assistant.proactive.check.application.dto;

import com.bifos.assistant.proactive.check.domain.ProactiveCheck;

/**
 * 에이전트 화면의 살펴보기 절이 읽는 상태다.
 *
 * @param lastCheck 요청자가 그 에이전트로 연 마지막 살펴보기. 없으면 null
 */
public record CheckStatusView(CheckReadiness readiness, ProactiveCheck lastCheck) {
}
