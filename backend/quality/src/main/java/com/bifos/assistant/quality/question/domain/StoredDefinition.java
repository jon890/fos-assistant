package com.bifos.assistant.quality.question.domain;

/**
 * 묶음이나 문항 하나와 지금 버전의 글이다.
 *
 * @param pending 화면에서 고친 글과 겹쳐 기다리는 파일의 글. 없으면 null
 */
public record StoredDefinition(EvalDefinition definition, DefinitionVersion current, BundleFile.Entry pending) {
}
