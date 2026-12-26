package com.bifos.assistant.quality.upload.application;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.UUID;
import java.util.function.Consumer;
import lombok.AccessLevel;
import lombok.NoArgsConstructor;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ObjectNode;

/** 로컬 결과 받기의 검사가 함께 쓰는 본문이다. */
@NoArgsConstructor(access = AccessLevel.PRIVATE)
final class EvalImportSamples {

    static final Instant NOW = Instant.parse("2026-12-20T00:00:00Z");
    static final EvalImportReader READER = new EvalImportReader(Clock.fixed(NOW, ZoneOffset.UTC));
    private static final JsonMapper JSON = JsonMapper.builder().build();


    /** 한 문항을 두 번 돌려 처음은 통과하고 다음은 규칙에 미달한 실행이다. */
    static ObjectNode body(UUID key) {
        return (ObjectNode)JSON.readTree("""
            {"externalKey": "%s", "startedAt": "2026-12-19T01:00:00.123Z", "finishedAt": "2026-12-19T01:10:00Z",
             "commitSha": "0123456789abcdef0123456789abcdef01234567", "tier": "MEDIUM", "plannedModel": null,
             "items": [
               {"bundle": "demo", "question": "a", "attempt": 1, "status": "PASSED", "reasonCode": null, "rule": null,
                "startedAt": "2026-12-19T01:00:01Z", "elapsedMs": 1000,
                "usage": {"executions": 2, "toolCalls": 1, "inputTokens": 100, "outputTokens": 10, "costMicros": 5, "currency": "USD",
                          "served": [{"provider": "provider-a", "model": "vendor/model-a:free", "reasoningEffort": "high"}], "errorCodes": []},
                "usageByModel": [{"provider": "provider-a", "model": "vendor/model-a:free", "executions": 2, "inputTokens": 100,
                                  "outputTokens": 10, "costMicros": 5, "judge": false}],
                "turns": [{"index": 1, "startedAt": "2026-12-19T01:00:01Z", "elapsedMs": 900, "state": "DONE", "step": "JUDGE"}]},
               {"bundle": "demo", "question": "a", "attempt": 2, "status": "FAILED", "reasonCode": "RULES", "rule": "MISSING_TOOL",
                "startedAt": "2026-12-19T01:05:01Z", "elapsedMs": 2000, "usage": null, "usageByModel": [],
                "turns": [{"index": 1, "startedAt": "2026-12-19T01:05:01Z", "elapsedMs": 900, "state": "STOPPED", "step": "JUDGE"}]}
             ]}
            """.formatted(key));
    }


    /** 그때 시작해 1분 돈 실행이다. */
    static ObjectNode at(Instant startedAt) {
        return body(UUID.randomUUID()).put("startedAt", startedAt.toString()).put("finishedAt", startedAt.plusSeconds(60).toString());
    }


    static byte[] bytes(ObjectNode body) {
        return JSON.writeValueAsBytes(body);
    }


    static byte[] changed(Consumer<ObjectNode> change) {
        ObjectNode body = body(UUID.randomUUID());
        change.accept(body);
        return bytes(body);
    }


    static ObjectNode item(ObjectNode body, int index) {
        return (ObjectNode)body.path("items").get(index);
    }
}
