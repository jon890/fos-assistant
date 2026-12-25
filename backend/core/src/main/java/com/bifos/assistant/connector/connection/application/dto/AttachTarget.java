package com.bifos.assistant.connector.connection.application.dto;

import com.bifos.assistant.agent.domain.Agent;
import com.bifos.assistant.shared.auth.CurrentUser;

/** 서버가 연결을 저절로 붙일 자리다. 연결의 주인과 그 사람의 기본 비서다. */
public record AttachTarget(CurrentUser user, Agent primary) {
}
