package com.bifos.assistant.quality.upload.application.dto;

import com.bifos.assistant.quality.domain.EvalResult;
import java.time.Instant;
import java.util.UUID;

/** 확인을 마친 로컬 결과다. 저장할 모양이다. */
public record EvalImport(UUID externalKey, Instant startedAt, Instant finishedAt, String commitSha, EvalResult result) {
}
