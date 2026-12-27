package com.bifos.assistant.hermes;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.bifos.assistant.hermes.domain.CallResult;
import com.bifos.assistant.hermes.domain.ConnectorCallError;
import com.bifos.assistant.hermes.domain.ConnectorErrorDetail;
import com.bifos.assistant.hermes.domain.ConnectorUnknownDetail;
import com.bifos.assistant.hermes.domain.ConnectorUnknownErrors;
import com.bifos.assistant.hermes.domain.ConnectorRecovery;
import java.util.Map;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

class ConnectorErrorDetailTest {
    private static final JsonMapper JSON = JsonMapper.builder().build();


    private static JsonNode answer(String details) {
        return JSON.readTree(
            "{\"ok\":false,\"error\":\"invalid_input\",\"code\":\"DEMO_STALE\",\"details\":" + details + "}");
    }


    @Test
    @DisplayName("세부 값은 절댓값 10억 이하의 정수와 boolean 만 남기고 글, 실수, 배열, 객체, null 은 버린다")
    void detailsKeepOnlyBoundedIntegersAndBooleans() {
        ConnectorErrorDetail detail = ConnectorErrorDetail.fromAnswer(
            answer("{\"count\":17,\"ok\":true,\"text\":\"17\",\"ratio\":0.5}"))
            .orElseThrow();
        assertThat(detail.details()).isEqualTo(Map.of("count", 17L, "ok", true));

        assertThat(ConnectorErrorDetail.fromAnswer(answer("{\"a\":1000000000,\"b\":-1000000000,\"c\":1000000001}"))
            .orElseThrow()
            .details())
                .isEqualTo(Map.of("a", 1_000_000_000L, "b", -1_000_000_000L));
        assertThat(ConnectorErrorDetail.fromAnswer(
            answer("{\"a\":17.0,\"b\":1e3,\"c\":-9223372036854775808,\"d\":92233720368547758070}"))
            .orElseThrow()
            .details())
                .as("실수, 지수 표기, long 의 가장 작은 값, long 을 넘는 정수")
                .isEmpty();
        assertThat(ConnectorErrorDetail.fromAnswer(answer("{\"a\":{\"n\":1},\"b\":null,\"c\":[1],\"Upper\":1}"))
            .orElseThrow()
            .details())
                .isEmpty();
    }


    @Test
    @DisplayName("직접 만드는 오류 계약도 상한 안의 Long 과 Boolean 세부만 받는다")
    void constructorRejectsOtherDetailValues() {
        assertThatThrownBy(() -> new ConnectorErrorDetail("DEMO_STALE", Map.of("count", 17), null))
            .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new ConnectorErrorDetail("DEMO_STALE", Map.of("count", Long.MIN_VALUE), null))
            .isInstanceOf(IllegalArgumentException.class);
        assertThat(new ConnectorErrorDetail("DEMO_STALE", null, null).details()).isEmpty();
    }


    @Test
    @DisplayName("세부 칸은 넷까지 받고 다섯이면 모두 버린다")
    void detailsAreLimitedToFour() {
        assertThat(ConnectorErrorDetail.fromAnswer(answer("{\"a\":1,\"b\":2,\"c\":3,\"d\":false}"))
            .orElseThrow()
            .details())
                .hasSize(4);
        assertThat(ConnectorErrorDetail.fromAnswer(answer("{\"a\":1,\"b\":2,\"c\":3,\"d\":4,\"e\":5}"))
            .orElseThrow()
            .details())
                .isEmpty();
    }


    @Test
    @DisplayName("저장 글은 kind 를 붙여 쓰고, kind 가 없거나 다른 글은 오류 계약으로 읽지 않는다")
    void storedTextNeedsTheKind() {
        ConnectorErrorDetail detail = new ConnectorErrorDetail(
            "GMAIL_TARGET_COUNT_CHANGED", Map.of("actual_count", 17L), ConnectorRecovery.RECHECK);

        assertThat(ConnectorErrorDetail.fromStored(detail.toStored())).contains(detail);
        assertThat(ConnectorErrorDetail.fromStored("{\"code\":\"GMAIL_FORBIDDEN\"}"))
            .isEmpty();
        assertThat(ConnectorErrorDetail.fromStored("{\"kind\":\"result\",\"code\":\"GMAIL_FORBIDDEN\"}"))
            .isEmpty();
        assertThat(ConnectorErrorDetail.fromStored("not json")).isEmpty();
        assertThat(ConnectorErrorDetail.fromStored(null)).isEmpty();
    }


    @Test
    @DisplayName("결과 모름의 선언을 읽지 못하면 코드로 끝난 쓰기를 실패로 확정하지 않는다")
    void unreadableDeclarationIsNeverCertain() {
        var declared = ConnectorUnknownErrors.read(JSON.readTree("{\"DEMO_LOST\":null}"));
        assertThat(declared.certainFailure("DEMO_REJECTED")).isTrue();
        assertThat(declared.certainFailure("DEMO_LOST")).isFalse();
        assertThat(ConnectorUnknownErrors.read(JSON.readTree("{}")).certainFailure("DEMO_REJECTED")).as("결과 모름 코드가 없는 플러그인").isTrue();
        for (String broken : new String[] {"null", "[]", "{\"demo lost\":null}", "{\"DEMO_LOST\":1}"}) {
            var unread = ConnectorUnknownErrors.read(JSON.readTree(broken)).withUpstreamCodes(JSON.readTree("[\"DEMO_REJECTED\"]"));
            assertThat(unread.certainFailure("DEMO_REJECTED")).as(broken).isFalse();
            assertThat(unread.certainFailure("invalid_params")).as("도구가 돌기 전의 인자 거절").isTrue();
        }
        assertThat(ConnectorUnknownErrors.read(null).certainFailure("DEMO_REJECTED")).isFalse();
    }


    @Test
    @DisplayName("외부 오류는 크기와 형식을 확인하고 선언한 코드의 값만 저장한다")
    void upstreamRequiresDeclaration() {
        var body = JSON.readTree("""
            {"code":"DEMO_REJECTED","upstream":{"code":"confirm-high-value-required",
              "message":"토스의 \u202e\u200b설명", "data":{"tick":"0.5","object":{},"flag":true}}}
            """);
        var detail = ConnectorErrorDetail.fromAnswer(body).orElseThrow();
        var result = CallResult.failure(ConnectorCallError.INVALID_INPUT, detail);
        assertThat(ConnectorUnknownErrors.NONE.admitUpstream(result).detail().upstream()).isNull();
        var allowed = new ConnectorUnknownErrors(Map.of("DEMO_REJECTED", ""))
            .withUpstreamCodes(JSON.readTree("[\"DEMO_REJECTED\"]"));
        var stored = allowed.admitUpstream(result).detail().toStored();
        assertThat(ConnectorErrorDetail.fromStored(stored).orElseThrow().upstream())
            .contains("confirm-high-value-required", "토스의 설명", "tick", "flag").doesNotContain("object");
        var unknown = ConnectorUnknownDetail.fromAnswer(body).orElseThrow();
        assertThat(allowed.admit(unknown).map(ConnectorUnknownDetail::toStored))
            .flatMap(ConnectorUnknownDetail::fromStored).contains(unknown);
        assertThat(new ConnectorUnknownErrors(Map.of("DEMO_REJECTED", ""))
            .admit(unknown).orElseThrow().upstream()).isNull();
    }
}
