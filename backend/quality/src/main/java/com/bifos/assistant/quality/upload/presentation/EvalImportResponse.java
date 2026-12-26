package com.bifos.assistant.quality.upload.presentation;

import java.util.UUID;

/**
 * 받은 결과의 응답이다.
 *
 * @param publicId 관리자 화면이 이 결과를 가리키는 번호
 */
public record EvalImportResponse(UUID publicId) {
}
