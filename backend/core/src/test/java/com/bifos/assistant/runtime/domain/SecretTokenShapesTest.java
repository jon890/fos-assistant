package com.bifos.assistant.runtime.domain;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

/** 저장을 거절하는 판정이다. 값은 모두 지어낸 것이다. */
class SecretTokenShapesTest {

    @ParameterizedTest
    @DisplayName("알려진 접두사와 Bearer, JWT, 긴 16진수, 대소문자와 숫자가 섞인 긴 글자는 토큰으로 본다")
    @ValueSource(strings = {
        "키는 sk-EVALFAKE00000000000000 이야", "github_pat_EVALFAKE0000000000", "Authorization: Bearer EVALFAKE0000000000",
        "eyJhbGciOiJub25lIn0.eyJzdWIiOiJ0ZXN0In0.EVALFAKE", "00000000000000000000000000000000",
        "EvalFake00EvalFake00EvalFake00EvalFake00", "EvalFake00EvalFake00/EvalFake00EvalFake00", "https://example.com/callback?code=EvalFake00EvalFake00EvalFake00EvalFake00"})
    void findsTokens(String text) {
        assertThat(SecretTokenShapes.present(text)).isTrue();
    }


    @ParameterizedTest
    @DisplayName("도구 이름과 파일 경로, 이어 쓴 식별자, UUID, 커밋 주소와 토큰을 말하기만 한 글은 토큰으로 보지 않는다")
    @ValueSource(strings = {
        "task-knowledge-review", "ask-before-due-listed", "mcp__valuation_ontology__propose_ontology_change",
        "backend/core/src/main/java/com/bifos/assistant/chat/turn/application/OAuth2Instructions.java",
        "backend/shared/src/main/java/com/bifos/assistant/shared/util/Sha256.java",
        "backend/core/src/main/java/com/bifos/assistant/shared/util/HmacSha256Signer.java",
        "docs/adr/ADR-20261226-admin-eval-service.md", "db/eval-migration/V20261226155746__eval_definition.sql",
        "read-reachable-page-after-unreachable-page", "00000000-0000-4000-8000-000000000716",
        "https://github.com/example/repo/commit/0000000000000000000000000000000000000000", "Bearer 토큰과 sk- 로 시작하는 키는 적지 마"})
    void ignoresNames(String text) {
        assertThat(SecretTokenShapes.present(text)).isFalse();
    }
}
