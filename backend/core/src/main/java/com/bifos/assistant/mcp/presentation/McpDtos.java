package com.bifos.assistant.mcp.presentation;

import com.bifos.assistant.mcp.application.McpApprovalResumeTool;
import com.bifos.assistant.shared.error.ApiException;
import com.bifos.assistant.shared.error.ErrorCode;
import java.util.Set;
import java.util.UUID;
import lombok.AccessLevel;
import lombok.NoArgsConstructor;
import tools.jackson.databind.JsonNode;

/** MCP 도구가 받는 JSON 인자 모양과 하위 에이전트 session 등록의 응답 모양을 한곳에 둔다. */
@NoArgsConstructor(access = AccessLevel.PRIVATE)
public final class McpDtos {
    /**
     * 이어 가기의 선택 인자다. {@code stuck} 은 비서가 주문서에 닿지 못한 단계를 적은 한 줄(200자까지), {@code end} 는 그 승인을 끝내는 것이다
     * (docs/features/connectors/purchase-flow/design.md 의 「PR1 구매 탭 허락」). 둘을 함께 받지 않는다. 모르는 키는 거절한다.
     */
    public record ApprovalResumeArguments(String stuck, boolean end, UUID offer, String pointsMode, UUID cardId) {
        static ApprovalResumeArguments from(JsonNode node) {
            if (node == null || !node.isObject() || !Set.of("stuck", "end", "offer", "pointsMode", "cardId").containsAll(node.propertyNames())) {
                throw invalidResume();
            }
            JsonNode stuck = node.get("stuck");
            JsonNode end = node.get("end");
            if (stuck != null && (!stuck.isString() || stuck.stringValue().isBlank()
                || stuck.stringValue().codePointCount(0, stuck.stringValue().length()) > McpApprovalResumeTool.MAX_STUCK
                || stuck.stringValue().matches("(?s).*\\p{Cntrl}.*"))
                || end != null && !end.isBoolean() || stuck != null && end != null && end.booleanValue()) {
                throw invalidResume();
            }
            JsonNode offer = node.get("offer");
            UUID offerId = null;
            if (offer != null) {
                try {
                    if (!offer.isString() || offer.stringValue().length() != 36) {
                        throw invalidResume();
                    }
                    offerId = UUID.fromString(offer.stringValue());
                } catch (IllegalArgumentException ex) {
                    throw invalidResume();
                }
            }
            var points = node.get("pointsMode");
            var card = node.get("cardId");
            if ((points != null || card != null) && (offerId == null || stuck != null || end != null
                || points != null && (!points.isString() || !Set.of("ALL", "NONE").contains(points.stringValue()))
                || card != null && (!card.isString() || card.stringValue().length() != 36))) {
                throw invalidResume();
            }
            try {
                return new ApprovalResumeArguments(stuck == null ? null : stuck.stringValue().strip(), end != null && end.booleanValue(),
                    offerId, points == null ? null : points.stringValue(), card == null ? null : UUID.fromString(card.stringValue()));
            } catch (IllegalArgumentException ex) {
                throw invalidResume();
            }
        }


        private static ApiException invalidResume() {
            return new ApiException(ErrorCode.VALIDATION_FAILED, "invalid approval resume arguments");
        }
    }

    /**
     * 도구 판정의 답이다. 모양은 플러그인 정책 판정과 같고, 허용이면 푼 실행의 모델을 더 실을 수 있다(ADR-20261105 / event-watch).
     *
     * @param modelTier 푼 실행의 모델 단계. 없거나 막는 답이면 null
     * @param modelLabel 푼 실행의 읽기 쉬운 모델 이름. 없거나 막는 답이면 null
     */
    public record ToolGuardResponse(String decision, String message, String modelTier, String modelLabel) {
        public static ToolGuardResponse allow() {
            return allow(null, null);
        }


        public static ToolGuardResponse allow(String modelTier, String modelLabel) {
            return new ToolGuardResponse("allow", null, modelTier, modelLabel);
        }


        public static ToolGuardResponse block(String message) {
            return new ToolGuardResponse("block", message, null, null);
        }
    }

    /** 하위 에이전트 session 등록의 응답이다. {@code created} 나 {@code exists} 다. */
    public record SubagentRegistrationResponse(String result) {
    }

    /** 하위 에이전트 끝 소식의 응답이다. {@code recorded} 나 {@code ignored} 다. */
    public record SubagentStopResponse(String result) {
    }

    /** 실행 기록 묶음의 응답이다. 실행에 옮긴 기록의 수다. 버린 기록은 따로 알리지 않는다. */
    public record RunTraceResponse(int accepted) {
    }
}
