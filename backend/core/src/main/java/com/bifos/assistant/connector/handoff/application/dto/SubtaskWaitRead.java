package com.bifos.assistant.connector.handoff.application.dto;

import com.bifos.assistant.orchestration.subtask.application.dto.SubtaskWaitState;
import java.util.List;
import java.util.UUID;

/** 기다림과 화면에서 보일 카드다. delivered 는 이어 갈 때 전한 승인 결과의 공개 번호다. */
public record SubtaskWaitRead(SubtaskWaitState state, List<String> delivered, List<UUID> openCards, List<UUID> approvals) {
}
