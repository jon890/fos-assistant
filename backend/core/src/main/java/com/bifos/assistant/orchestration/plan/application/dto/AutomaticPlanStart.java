package com.bifos.assistant.orchestration.plan.application.dto;

/** 자동 시작을 요청한 계획의 상태다. 새로 로그인 확인을 열어야 할 때만 확인 요청을 돌려준다. */
public record AutomaticPlanStart(boolean queued, boolean checkingLogin, LoginStart login, boolean purchaseApprovalRequired) {
}
