package com.bifos.assistant.quality.question.domain;

/**
 * 묶음 안의 글 하나를 가리킨다.
 *
 * @param hash {@link DefinitionBody#hash}
 */
public record DefinitionKey(String bundle, String hash) {
}
