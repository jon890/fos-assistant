package com.bifos.assistant.quality.question.domain;

import com.bifos.assistant.quality.question.domain.type.DefinitionKind;

/** 평가가 지금 고를 수 있는 묶음이나 문항의 글이다. */
public record StoredBody(DefinitionKind kind, String bundle, String question, int version, DefinitionBody body) {
}
