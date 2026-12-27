package com.bifos.assistant.chat.delivery.domain;

import com.bifos.assistant.shared.domain.CreatedAtEntity;
import com.bifos.assistant.chat.delivery.domain.type.DeliveryAttemptStatus;
import com.bifos.assistant.chat.delivery.domain.type.DeliveryStatus;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import java.time.Instant;
import java.util.List;
import lombok.AccessLevel;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.experimental.Accessors;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;

/**
 * 자동 turn 하나가 부모 대화에 넘긴 결과들의 묶음과 그 마지막 전달 시도다(ADR-075, ADR-20261202 / table-drop-steps).
 *
 * <p>결과를 전했다고 적는 트랜잭션에서 항목, 첫 시도와 함께 생긴다. 항목은 {@code items_json} 에, 시도는 마지막 시도 하나만
 * {@code last_attempt_*} 칸에 둔다. 다시 전달하면 마지막 시도 칸을 새 시도로 덮는다. 묶음의 상태는 마지막 시도가 끝난
 * 방식과 같고, 두 상태를 한 update 에서 바꾼다.
 *
 * <p>마지막 시도의 번호는 {@code attempt_count} 다.
 *
 * <p>대화, 실행, 메시지에는 외래 키를 두지 않는다. 대화가 지워져도 기록은 남고, 지운 대화의 묶음은 다시 전달하지 못한다.
 */
@Entity
@Table(name = "result_delivery")
@Getter
@Accessors(fluent = true)
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class ResultDelivery extends CreatedAtEntity {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "conversation_id", nullable = false)
    private Long conversationId;

    @Enumerated(EnumType.STRING)
    @Column(name = "status", nullable = false, length = 20)
    private DeliveryStatus status;

    /** 지금까지 만든 시도 수다. 마지막 시도의 번호와 같다. */
    @Column(name = "attempt_count", nullable = false)
    private int attemptCount;

    /** 상태가 바뀐 시각이다. */
    @Column(name = "updated_at", nullable = false)
    private Instant updatedAt;

    /**
     * 묶음에 든 결과들이다. 넣은 순서이고, 다시 전달할 때 이 순서로 입력을 만든다. 결과 본문은 두지 않고 결과를 낸 쪽에서 다시 읽는다.
     *
     * <p>{@code resultKey} 는 출처마다 다르다. {@code DELEGATION} 은 {@code agent_execution.id}, {@code NATIVE_DELEGATION} 은
     * {@code hermes_session_binding.id}, {@code CONNECTOR_ACTION} 은 {@code connector_action.public_id}, {@code WORK} 는
     * {@code delegated_subtask.work_id} 다.
     */
    @JdbcTypeCode(SqlTypes.JSON)
    @Column(name = "items_json", nullable = false, columnDefinition = "TEXT")
    @Getter(AccessLevel.NONE)
    private DeliveryItems items;

    @Enumerated(EnumType.STRING)
    @Column(name = "last_attempt_status", nullable = false, length = 20)
    private DeliveryAttemptStatus lastAttemptStatus;

    /** 마지막 시도의 부모 turn 실행 줄이다. 실행 줄이 생기기 전에 끝났으면 비어 있다. */
    @Column(name = "last_attempt_execution_id")
    private Long lastAttemptExecutionId;

    /** 마지막 시도가 저장한 마지막 {@code SYSTEM} 줄이다. 화면이 이 줄 아래에 상태와 단추를 그린다. 알림 줄 없이 전한 시도는 비어 있다. */
    @Column(name = "last_attempt_notice_message_id")
    private Long lastAttemptNoticeMessageId;

    /** 마지막 시도가 {@code FAILED} 일 때의 원인이다. 실행 줄 없이 프로세스가 내려간 시도는 {@code INTERRUPTED} 다. */
    @Column(name = "last_attempt_error_code", length = 64)
    private String lastAttemptErrorCode;

    @Column(name = "last_attempt_started_at", nullable = false)
    private Instant lastAttemptStartedAt;

    /** 마지막 시도가 {@code RUNNING} 이면 비어 있다. */
    @Column(name = "last_attempt_finished_at")
    private Instant lastAttemptFinishedAt;

    /**
     * 첫 시도가 저장한 위임 결과 알림 줄이다. 결과 도착 줄이 맡은 에이전트를 찾는 데 쓴다. 위임 결과는 이제 알림 줄 없이 전해 새 묶음은 늘 비어 있고 옛 줄만 찬다.
     * 다시 전달은 바꾸지 않는다.
     */
    @Column(name = "delegation_notice_message_id")
    private Long delegationNoticeMessageId;

    /** 이 묶음이 결과 답을 전하는 일({@code delegated_subtask.work_id})이다. 일이 아닌 묶음은 비어 있다. */
    @Column(name = "work_id")
    private Long workId;


    private ResultDelivery(Long conversationId, List<DeliveryItem> items, Long noticeMessageId, Instant now) {
        this.conversationId = conversationId;
        this.status = DeliveryStatus.DELIVERING;
        this.attemptCount = 1;
        this.updatedAt = now;
        this.items = DeliveryItems.of(items);
        this.lastAttemptStatus = DeliveryAttemptStatus.RUNNING;
        this.lastAttemptNoticeMessageId = noticeMessageId;
        this.lastAttemptStartedAt = now;
    }


    /**
     * 첫 시도가 도는 중인 묶음이다. 실행 줄은 만든 뒤에 잇는다.
     *
     * @param items 묶음에 든 결과들
     * @param noticeMessageId 첫 시도가 저장한 마지막 알림 줄
     */
    public static ResultDelivery opened(Long conversationId, List<DeliveryItem> items, Long noticeMessageId, Instant now) {
        return new ResultDelivery(conversationId, items, noticeMessageId, now);
    }


    /**
     * 위임 결과 알림 줄을 함께 적은 첫 시도의 묶음이다.
     *
     * @param delegationNoticeMessageId 첫 시도가 저장한 위임 결과 알림 줄. 위임 결과가 없으면 null
     */
    public static ResultDelivery opened(
        Long conversationId, List<DeliveryItem> items, Long noticeMessageId, Long delegationNoticeMessageId, Instant now) {
        ResultDelivery delivery = new ResultDelivery(conversationId, items, noticeMessageId, now);
        delivery.delegationNoticeMessageId = delegationNoticeMessageId;
        return delivery;
    }


    /** 일의 결과 답을 전하는 첫 시도의 묶음이다. 알림 줄이 없으면 {@code noticeMessageId} 가 null 이다. */
    public static ResultDelivery openedForWork(Long conversationId, List<DeliveryItem> items, Long noticeMessageId, Long workId, Instant now) {
        ResultDelivery delivery = new ResultDelivery(conversationId, items, noticeMessageId, now);
        delivery.workId = workId;
        return delivery;
    }


    /**
     * 자동 turn 을 열 수 없어 실행 없이 실패로 시작하는 묶음이다(docs/features/agent/multi-task-card/design.md 의 「일 하나의 결과 답」). 사용자가 다시
     * 전달로 받는다.
     *
     * @param errorCode 열 수 없던 까닭
     */
    public static ResultDelivery failedWithoutRun(Long conversationId, List<DeliveryItem> items, Long workId, String errorCode, Instant now) {
        ResultDelivery delivery = new ResultDelivery(conversationId, items, null, now);
        delivery.workId = workId;
        delivery.status = DeliveryStatus.FAILED;
        delivery.lastAttemptStatus = DeliveryAttemptStatus.FAILED;
        delivery.lastAttemptErrorCode = errorCode;
        delivery.lastAttemptFinishedAt = now;
        return delivery;
    }


    /** 묶음에 든 결과들이다. 넣은 순서다. */
    public List<DeliveryItem> items() {
        return items.items();
    }


    /** 다시 전달할 때 적을 항목 칸이다. 지금 시도의 실행 번호를 앞선 시도로 더한다. */
    public DeliveryItems itemsForRetry() {
        return items.withEarlierRun(lastAttemptExecutionId);
    }


    /** 그 실행이 다시 전달하기 전의 시도였는가. */
    public boolean attemptedBefore(Long executionId) {
        return items.earlierRuns().contains(executionId);
    }
}
