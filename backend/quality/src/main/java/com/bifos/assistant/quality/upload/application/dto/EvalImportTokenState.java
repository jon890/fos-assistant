package com.bifos.assistant.quality.upload.application.dto;

import java.time.Instant;

/** 그룹에 묶인 결과 올리기 인증값의 상태다. 값은 담지 않는다. */
public record EvalImportTokenState(boolean set, Instant updatedAt) {
}
