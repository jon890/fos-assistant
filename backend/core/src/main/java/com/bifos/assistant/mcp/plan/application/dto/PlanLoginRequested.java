package com.bifos.assistant.mcp.plan.application.dto;

import com.bifos.assistant.orchestration.plan.application.dto.LoginStart;
import com.bifos.assistant.shared.auth.CurrentUser;

/** 새 계획의 조건이 모두 갖춰져 서버가 로그인 확인을 시작한다. */
public record PlanLoginRequested(CurrentUser user, Long conversationId, LoginStart start) {
}
