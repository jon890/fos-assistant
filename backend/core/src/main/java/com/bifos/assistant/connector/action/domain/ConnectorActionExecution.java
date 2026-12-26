package com.bifos.assistant.connector.action.domain;

import com.bifos.assistant.shared.domain.CreatedAtEntity;
import jakarta.persistence.Column;
import jakarta.persistence.Convert;
import jakarta.persistence.Entity;
import jakarta.persistence.FetchType;
import jakarta.persistence.Id;
import jakarta.persistence.Index;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.MapsId;
import jakarta.persistence.OneToOne;
import jakarta.persistence.PostLoad;
import jakarta.persistence.PostPersist;
import jakarta.persistence.Table;
import jakarta.persistence.Transient;
import jakarta.persistence.UniqueConstraint;
import java.time.Instant;
import java.util.Objects;
import java.util.UUID;
import lombok.AccessLevel;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.experimental.Accessors;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.annotations.OnDelete;
import org.hibernate.annotations.OnDeleteAction;
import org.hibernate.type.SqlTypes;
import org.springframework.data.domain.Persistable;

/**
 * 승인 줄에 속한 금융 실행 내용이다. 저장한 값은 대화 purge의 본문 삭제 외에는 바꾸지 않는다. 결제 넘기기의 다시 누르기 증거와 두 claim
 * 시각만 비었을 때 한 번 적는다.
 */
@Entity
@Table(
    name = "connector_action_execution",
    indexes = @Index(name = "idx_connector_action_execution_request", columnList = "request_key"),
    uniqueConstraints = {
        @UniqueConstraint(name = "uk_connector_action_execution_ticket", columnNames = "ticket_id"),
        @UniqueConstraint(
            name = "uk_connector_action_execution_supersedes",
            columnNames = "supersedes_unknown_action_id")
    })
@Getter
@Accessors(fluent = true)
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class ConnectorActionExecution extends CreatedAtEntity implements Persistable<Long> {
    @Transient
    private boolean persisted;

    @Id
    @Column(name = "action_id")
    private Long actionId;

    @MapsId
    @OneToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "action_id", nullable = false, updatable = false)
    @OnDelete(action = OnDeleteAction.CASCADE)
    private ConnectorAction action;

    @Column(name = "connection_id", nullable = false, updatable = false)
    private Long connectionId;

    @Column(name = "binding_id", nullable = false, updatable = false)
    private Long bindingId;

    @Column(name = "connection_updated_at", nullable = false, updatable = false)
    private Instant connectionUpdatedAt;

    @Column(name = "binding_updated_at", nullable = false, updatable = false)
    private Instant bindingUpdatedAt;

    @Convert(converter = StoredActionBodyConverter.class)
    @Column(name = "execution_args_json", updatable = false, columnDefinition = "MEDIUMTEXT")
    private StoredActionBody executionArgsJson;

    @Convert(converter = StoredActionBodyConverter.class)
    @Column(name = "summary_json", updatable = false, columnDefinition = "MEDIUMTEXT")
    private StoredActionBody summaryJson;

    @Convert(converter = StoredActionBodyConverter.class)
    @Column(name = "scope_json", updatable = false, columnDefinition = "MEDIUMTEXT")
    private StoredActionBody scopeJson;

    @Column(name = "content_key_id", updatable = false)
    private Long contentKeyId;

    @Column(name = "execution_args_sha256", nullable = false, updatable = false, length = 64)
    private String executionArgsSha256;

    @Column(name = "scope_sha256", nullable = false, updatable = false, length = 64)
    private String scopeSha256;

    @Column(name = "request_key", nullable = false, updatable = false, length = 64)
    private String requestKey;

    /** 명시적 새 요청 경로를 열기 전에는 NULL로 두는 이력 식별자다. */
    @Column(name = "supersedes_unknown_action_id", updatable = false)
    private Long supersedesUnknownActionId;

    @Column(name = "protocol", nullable = false, updatable = false, length = 32)
    private String protocol;

    /** 권한 원문을 담지 않고 일회성 발급 식별자만 보존한다. */
    @JdbcTypeCode(SqlTypes.BINARY)
    @Column(name = "ticket_id", columnDefinition = "BINARY(16)")
    private UUID ticketId;

    @Column(name = "ticket_expires_at")
    private Instant ticketExpiresAt;

    @Column(name = "consumed_at")
    private Instant consumedAt;

    /** 다시 누르기 직전에 새로 읽은 결제 증거의 암호문이다. {@link #contentKeyId} 를 함께 쓴다. 한 번 적으면 바꾸지 않는다. */
    @Column(name = "resubmit_evidence", columnDefinition = "TEXT")
    private String resubmitEvidence;

    /** 다시 누르기 claim 을 소비한 시각이다. 승인 하나에 한 번이다. */
    @Column(name = "resubmit_claimed_at")
    private Instant resubmitClaimedAt;

    /** 인증 뒤 확정 단추 claim 을 소비한 시각이다. 승인 하나에 한 번이다. */
    @Column(name = "confirm_claimed_at")
    private Instant confirmClaimedAt;

    /** 확정 단추 누르기가 끝난 시각이다. 비어 있으면 누르는 중이거나 끝을 적지 못했다. */
    @Column(name = "confirm_finished_at")
    private Instant confirmFinishedAt;


    /** 검증하고 암호화한 값을 담는다. 원래 action의 인자와 상태를 바꾸지 않는다. */
    public static ConnectorActionExecution stored(
        ConnectorAction action,
        Long connectionId,
        Long bindingId,
        Instant connectionUpdatedAt,
        Instant bindingUpdatedAt,
        String executionArgsJson,
        String summaryJson,
        String scopeJson,
        Long contentKeyId,
        String executionArgsSha256,
        String scopeSha256,
        String requestKey,
        String protocol) {
        ConnectorActionExecution row = new ConnectorActionExecution();
        row.action = Objects.requireNonNull(action);
        row.actionId = Objects.requireNonNull(action.id());
        row.connectionId = Objects.requireNonNull(connectionId);
        row.bindingId = Objects.requireNonNull(bindingId);
        row.connectionUpdatedAt = Objects.requireNonNull(connectionUpdatedAt);
        row.bindingUpdatedAt = Objects.requireNonNull(bindingUpdatedAt);
        row.executionArgsJson = new StoredActionBody(executionArgsJson);
        row.summaryJson = new StoredActionBody(summaryJson);
        row.scopeJson = new StoredActionBody(scopeJson);
        row.contentKeyId = contentKeyId;
        row.executionArgsSha256 = Objects.requireNonNull(executionArgsSha256);
        row.scopeSha256 = Objects.requireNonNull(scopeSha256);
        row.requestKey = Objects.requireNonNull(requestKey);
        row.protocol = Objects.requireNonNull(protocol);
        return row;
    }


    /** 기존 승인 번호를 기본 키로 쓰므로 새 내용은 persist 경로로 저장한다. */
    @Override
    public Long getId() {
        return actionId();
    }


    /**
     * 사람 화면에서 claim 전에 멈춰 사람을 기다린다. 쓰지 않은 권한을 거둬, 기다리는 동안 어떤 권한도 claim 되지 않고 이어 갈 때 새로
     * 발급한다(ADR-20261113 / purchase-checkout). 소비한 권한은 거두지 않는다. 그래서 claim 소비는 승인 하나에 한 번 그대로다.
     */
    public void releaseTicket() {
        if (ticketId == null || consumedAt != null) {
            throw new IllegalStateException("financial execution unavailable");
        }
        ticketId = null;
        ticketExpiresAt = null;
    }


    /**
     * claim 한 뒤 비서를 기다리는 주문서 채우기의 권한을 거둔다(docs/features/connectors/purchase-flow/design.md 의 「실패와 일관성」). claim 한 시각은
     * 그대로 둔다. 이어 가기는 원문 대조용 새 ticket 만 받고, 소비한 줄의 ticket 은 claim 이 다시 받지 않는다.
     */
    public void releaseClaimedTicket() {
        if (ticketId == null || consumedAt == null) {
            throw new IllegalStateException("financial execution unavailable");
        }
        ticketId = null;
        ticketExpiresAt = null;
    }


    /**
     * 한 번 발급한 권한은 만료되거나 응답이 유실돼도 다시 발급하지 않는다. {@link #releaseTicket} 이나 {@link #releaseClaimedTicket} 으로 거둔 뒤에만
     * 새로 발급한다. claim 한 줄에 다시 낸 ticket 은 {@link #consumeTicket} 이 받지 않는다.
     */
    public void issueTicket(UUID id, Instant expiry) {
        if (ticketId != null || ticketExpiresAt != null) {
            throw new IllegalStateException("financial execution unavailable");
        }
        ticketId = Objects.requireNonNull(id);
        ticketExpiresAt = Objects.requireNonNull(expiry);
    }


    /** 같은 식별자의 미만료 권한만 한 번 소비한다. */
    public void consumeTicket(UUID id, Instant now) {
        if (!Objects.equals(ticketId, id)
            || ticketExpiresAt == null
            || consumedAt != null
            || !now.isBefore(ticketExpiresAt)) {
            throw new IllegalStateException("financial execution unavailable");
        }
        consumedAt = now;
    }


    /**
     * 다시 누를 새 증거를 봉인해 둔다. 첫 claim 을 소비한 줄에만, 한 번만 적는다(docs/features/connectors/payment-handoff/design.md 의
     * 「다시 누르기와 다시 열기」). 첫 {@code consumed_at} 은 그대로 둔다.
     */
    public void sealResubmit(String stored) {
        if (consumedAt == null || resubmitEvidence != null || resubmitClaimedAt != null) {
            throw new IllegalStateException("financial execution unavailable");
        }
        resubmitEvidence = Objects.requireNonNull(stored);
        // 두 번째 claim 은 새 ticket 으로 한다. 첫 claim 의 ticket 은 소비했으므로 거둔다
        ticketId = null;
        ticketExpiresAt = null;
    }


    /** 다시 누르기 증거가 있는 줄의 미만료 권한을 한 번 소비한다. 첫 claim 과 따로 센다. */
    public void consumeResubmit(UUID id, Instant now) {
        if (resubmitEvidence == null
            || resubmitClaimedAt != null
            || !Objects.equals(ticketId, id)
            || ticketExpiresAt == null
            || !now.isBefore(ticketExpiresAt)) {
            throw new IllegalStateException("financial execution unavailable");
        }
        resubmitClaimedAt = now;
    }


    /** 인증 뒤 확정 단추 누르기를 한 번만 허락한다. 첫 claim 을 소비한 줄에만 쓴다. */
    public void claimConfirm(Instant now) {
        if (consumedAt == null || confirmClaimedAt != null) {
            throw new IllegalStateException("financial execution unavailable");
        }
        confirmClaimedAt = Objects.requireNonNull(now);
    }


    /** 확정 단추 누르기가 끝났다. 눌렀는지는 묻지 않는다. */
    public void finishConfirm(Instant now) {
        if (confirmClaimedAt != null && confirmFinishedAt == null) {
            confirmFinishedAt = Objects.requireNonNull(now);
        }
    }


    @Override
    public boolean isNew() {
        return !persisted;
    }


    @PostLoad
    @PostPersist
    void markPersisted() {
        persisted = true;
    }
}
