package com.bifos.assistant.connector.contentdraft.application.dto;

import com.bifos.assistant.hermes.application.dto.ContentDraftWorkerStamp;
import java.time.Instant;
import java.util.UUID;

/** 원고 저장 ticket이 서명하는 칸이다. 본문·경로·비밀값은 담지 않는다. */
public record ContentDraftSaveTicketPayload(
    UUID jobId,
    UUID snapshotId,
    String snapshotHash,
    UUID actionId,
    Long ownerUserId,
    Long conversationId,
    Long bindingId,
    Long connectionId,
    Instant bindingUpdatedAt,
    Instant connectionUpdatedAt,
    Instant issuedAt,
    Instant expiresAt) {

    /** 원고 저장 worker 에 넘기고 응답에서 그대로 돌려받을 stamp 다. */
    public ContentDraftWorkerStamp workerStamp(String profile) {
        return ContentDraftWorkerStamp.of(profile, snapshotId, jobId, snapshotHash, bindingId, connectionId,
            bindingUpdatedAt, connectionUpdatedAt);
    }
}
