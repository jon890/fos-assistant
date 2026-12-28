package com.bifos.assistant.quality.question.domain;

/**
 * 묶음 안의 문항 하나가 돈 글을 가리킨다.
 *
 * @param question 돈 문항의 식별자. {@code {store}} 를 적은 글은 펼친 뒤의 것이다
 * @param hash {@link DefinitionBody#hash}
 */
public record DefinitionKey(String bundle, String question, String hash) {
}
