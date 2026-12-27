package com.bifos.assistant.quality.upload.application.dto;

import java.util.UUID;

/**
 * 받은 로컬 결과다.
 *
 * @param created 새 줄을 만들었으면 참. 같은 결과를 이미 받았으면 거짓이고 {@code publicId} 는 앞 줄의 것이다
 */
public record ImportedEval(UUID publicId, boolean created) {
}
