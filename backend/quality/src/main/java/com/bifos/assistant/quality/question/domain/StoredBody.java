package com.bifos.assistant.quality.question.domain;

import com.bifos.assistant.quality.question.domain.type.DefinitionKind;

/** 평가 DB 에 있는 묶음이나 문항의 글 한 버전이다. */
public record StoredBody(DefinitionKind kind, String bundle, String question, int version, DefinitionBody body) {
}
