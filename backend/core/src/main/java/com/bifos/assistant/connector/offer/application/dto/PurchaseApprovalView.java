package com.bifos.assistant.connector.offer.application.dto;

import com.fasterxml.jackson.annotation.JsonInclude;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

/**
 * 사용자에게 보이는 주문서 조건이다. 탭과 제공자의 결제수단 식별자는 서버에만 둔다.
 *
 * <p>{@code facts} 와 {@code choices} 는 사이트와 무관한 승인 카드의 두 묶음이다(docs/features/connectors/purchase-flow/design.md 의 「승인 카드의
 * 칸 계약」). {@code pointChoices}, {@code cards} 는 그 묶음을 그리기 전의 웹을 위해 남긴 같은 값이다.
 *
 * @param facts 읽기 전용 줄. 결제 직전 대조에 쓰지 않는다
 * @param choices 고를 묶음. 선택지 식별자는 승인 요청의 {@code pointsMode} 와 {@code cardId} 에 그대로 쓴다
 */
public record PurchaseApprovalView(UUID offerId, long revision, Instant expiresAt, String title, List<String> options,
    int quantity, long orderTotalKrw, long usablePointsKrw, List<PointChoice> pointChoices, List<CardChoice> cards,
    UUID defaultCardId, PointsMode defaultPointsMode, Status status, List<Fact> facts, List<ChoiceGroup> choices) {


    /** 배송지 줄의 종류다. */
    public static final String SHIPPING = "shipping";
    /** 포인트나 캐시 사용 묶음의 종류다. 금액을 바꾸는 묶음은 이것 하나다 */
    public static final String POINTS = "points";
    /** 결제 수단 묶음의 종류다. 금액을 바꾸지 않는 선택지만 연다 */
    public static final String PAYMENT_METHOD = "payment_method";

    public enum PointsMode {
        ALL,
        NONE
    }

    public enum Status {
        READY,
        EXECUTING,
        FINISHED,
        EXPIRED
    }

    public record PointChoice(PointsMode mode, long pointsKrw, long chargeKrw, boolean enabled) {
    }

    public record CardChoice(UUID id, String label) {
    }

    /** @param kind {@code shipping}, {@code delivery}, {@code subscription}, {@code note} 가운데 하나 */
    public record Fact(String kind, String text) {
    }

    /**
     * @param kind {@code points} 나 {@code payment_method}
     * @param selected 기본으로 고른 선택지 식별자. 없으면 null
     */
    public record ChoiceGroup(String kind, String selected, List<ChoiceOption> options) {
    }

    /**
     * @param id 카드 안 식별자. 포인트는 {@code ALL}, {@code NONE}, 결제 수단은 서버가 부여한 카드 번호다
     * @param pointsKrw 그 선택의 포인트 사용액. {@code points} 묶음만 있다
     * @param chargeKrw 그 선택의 청구액. {@code points} 묶음만 있다
     * @param enabled 고를 수 있는가. {@code points} 묶음만 있다
     */
    @JsonInclude(JsonInclude.Include.NON_NULL)
    public record ChoiceOption(String id, String label, Long pointsKrw, Long chargeKrw, Boolean enabled) {
    }
}
