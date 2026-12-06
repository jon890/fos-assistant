package com.bifos.assistant.worklog.application.dto;

import com.bifos.assistant.worklog.domain.type.WorkLogKind;
import com.bifos.assistant.worklog.domain.type.WorkLogResult;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

/** 원문 없이 읽는 작업 기록 한 쪽이다. 에이전트 선택지는 첫 쪽에만 붙는다. */
public record WorkLogPage(List<Entry> items, UUID nextCursor, List<AgentOption> agents) {

    public record Entry(
        UUID publicId,
        String agentName,
        UUID conversationPublicId,
        Long executionId,
        boolean deletedConversation,
        WorkLogKind kind,
        String target,
        String summary,
        Instant occurredAt,
        WorkLogResult result,
        boolean rawErased,
        boolean hasRaw) {
    }

    public record AgentOption(Long id, String name) {
    }
}
