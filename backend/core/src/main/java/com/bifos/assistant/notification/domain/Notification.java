package com.bifos.assistant.notification.domain;

import com.bifos.assistant.shared.domain.CreatedAtEntity;
import com.bifos.assistant.notification.domain.type.NotificationKind;
import com.bifos.assistant.notification.domain.type.NotificationTargetType;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import jakarta.persistence.Transient;
import jakarta.persistence.UniqueConstraint;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.Objects;
import java.util.UUID;
import lombok.AccessLevel;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.experimental.Accessors;
import org.hibernate.annotations.DynamicUpdate;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.annotations.UuidGenerator;
import org.hibernate.type.SqlTypes;

/**
 * 사용자에게 대화 밖에서 알리는 줄 하나다(ADR-070).
 *
 * <p>칸의 뜻은 {@code backend/docs/data-schema.md} 가 갖는다. 받는 사람은 번호로만 둔다. 갈 곳은 지워져도 이 줄을
 * 남기므로 갈 곳에는 외래 키를 걸지 않는다.
 *
 * <p>제목과 본문은 받는 사람의 데이터 key 로 암호화해 저장한다(ADR-20261008 / data-encryption). 옛 줄 배치가 다른 트랜잭션에서
 * 두 칸을 암호문으로 바꾸므로, 바꾼 칸만 쓰는 {@code @DynamicUpdate} 로 그 사이 읽어 둔 알림의 읽음 표시가 두 칸을 옛 평문으로 되돌리지
 * 않게 한다.
 */
@Entity
@DynamicUpdate
@Table(
    name = "notification",
    uniqueConstraints = @UniqueConstraint(name = "uk_notification_public_id", columnNames = "public_id"))
@Getter
@Accessors(fluent = true)
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class Notification extends CreatedAtEntity {

    /** 제목 평문의 길이 상한이다. 넘으면 잘라 저장한다. */
    public static final int TITLE_MAX = 200;

    /** 본문 평문의 길이 상한이다. 넘으면 잘라 저장한다. */
    public static final int BODY_MAX = 500;

    /** 풀지 못한 알림의 제목과 본문이다(ADR-20261008 / data-encryption). */
    public static final String UNREADABLE_CONTENT = "읽을 수 없는 알림입니다.";

    /** {@code title} 칸의 길이다. 평문 상한을 채운 글의 암호문도 들어간다. */
    private static final int TITLE_COLUMN = 1024;

    /** {@code body} 칸의 길이다. 평문 상한을 채운 글의 암호문도 들어간다. */
    private static final int BODY_COLUMN = 2560;

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    /**
     * 화면과 API 가 쓰는 알림 번호다. 대화의 공개 식별자와 같은 방식이다(ADR-025).
     *
     * <p>넣을 때 Hibernate 가 v7 을 채운다. {@code BINARY} 로 못 박아 테스트의 H2 와 운영의 MySQL 이 같은 바이트
     * 16개로 저장한다.
     */
    @UuidGenerator(style = UuidGenerator.Style.VERSION_7)
    @JdbcTypeCode(SqlTypes.BINARY)
    @Column(name = "public_id", nullable = false, updatable = false, columnDefinition = "BINARY(16)")
    private UUID publicId;

    @Column(name = "user_id", nullable = false)
    private Long userId;

    @Enumerated(EnumType.STRING)
    @Column(name = "kind", nullable = false, length = 32)
    private NotificationKind kind;

    /** 칸에 저장된 제목 그대로다. {@link #contentKeyId} 가 있으면 암호문이다. 제목을 내는 곳은 {@link #title()} 을 쓴다. */
    @Column(name = "title", nullable = false, length = TITLE_COLUMN)
    private String storedTitle;

    /**
     * 칸에 저장된 본문 그대로다. 규칙은 {@link #storedTitle} 과 같다. 빈 글을 받는다. 도구 인자 원문, 비밀값, 모델 답 전문을 넣지
     * 않는다.
     */
    @Column(name = "body", nullable = false, length = BODY_COLUMN)
    private String storedBody;

    /** 제목과 본문을 암호화한 데이터 key({@code user_data_key.id}). 비어 있으면 두 칸 모두 평문이다. */
    @Column(name = "content_key_id")
    private Long contentKeyId;

    /** 푼 제목이다. 처음 꺼낼 때 채운다. 저장하지 않는다. */
    @Transient
    @Getter(AccessLevel.NONE)
    private volatile String plainTitle;

    /** 푼 본문이다. 처음 꺼낼 때 채운다. 저장하지 않는다. */
    @Transient
    @Getter(AccessLevel.NONE)
    private volatile String plainBody;

    /** 읽어 올 때 붙인 복호화 도구다. 새로 만든 알림은 비어 있다. */
    @Transient
    @Getter(AccessLevel.NONE)
    private NotificationContentOpener opener;

    /**
     * 갈 곳이 없으면 비운다. {@code targetPublicId} 와 함께 채우거나 함께 비운다. 목록 화면을 가리키는 종류
     * ({@code ADMIN_CONNECTIONS}, {@code CONNECTIONS})만 이 칸을 채우고 {@code targetPublicId} 를 비운다.
     */
    @Enumerated(EnumType.STRING)
    @Column(name = "target_type", length = 20)
    private NotificationTargetType targetType;

    @JdbcTypeCode(SqlTypes.BINARY)
    @Column(name = "target_public_id", columnDefinition = "BINARY(16)")
    private UUID targetPublicId;

    /**
     * 이 알림을 만든 원인의 공개 식별자다. 원인이 끝나면 이 번호로 이 알림만 읽음으로 바꾼다. 원인을 따로 가리키지 않는
     * 알림은 비운다. 외래 키를 걸지 않는다.
     */
    @JdbcTypeCode(SqlTypes.BINARY)
    @Column(name = "source_public_id", columnDefinition = "BINARY(16)")
    private UUID sourcePublicId;

    /** 갈 곳이 실행 기록({@code EXECUTION})일 때 그 루트 실행 번호다. 그 밖에는 비운다. 번호로 가리켜도 실행 기록 화면이 요청자의 것만 연다. */
    @Column(name = "target_execution_id")
    private Long targetExecutionId;

    /**
     * 미룬 알림의 보낼 시각이다. 비어 있지 않으면 보내기 전까지 목록, 읽지 않은 수, 웹 푸시, 기본 대화 알림 줄에 나오지 않는다. 미룰 때의 조용한 시간이 끝나는
     * 시각이고, 실제로 보내는 때는 그때의 설정으로 정한다. 보내면 비운다. {@code DATETIME(6)} 칸에 맞춰 마이크로초까지만 둔다.
     */
    @Column(name = "deliver_after")
    private Instant deliverAfter;

    /** 만든 때가 그때의 설정으로 받는 사람의 조용한 시간이었는가. 뒤에 조용한 시간을 바꿔도 고치지 않는다. */
    @Column(name = "created_in_quiet_hours", nullable = false, updatable = false)
    private boolean createdInQuietHours;

    /** 읽음으로 표시한 시각이다. 비면 읽지 않았다. {@code DATETIME(6)} 칸에 맞춰 마이크로초까지만 둔다. */
    @Column(name = "read_at")
    private Instant readAt;


    /**
     * 읽지 않은 알림 한 줄이다. 제목과 본문은 칸 길이를 넘으면 잘라 둔다.
     *
     * @param target 누르면 갈 곳. 갈 곳이 없으면 null
     */
    public static Notification of(
        Long userId, NotificationKind kind, String title, String body, NotificationTarget target) {
        Notification notification = new Notification();
        notification.userId = Objects.requireNonNull(userId, "userId");
        notification.kind = Objects.requireNonNull(kind, "kind");
        notification.storedTitle = clip(Objects.requireNonNull(title, "title"), TITLE_MAX);
        notification.storedBody = clip(Objects.requireNonNull(body, "body"), BODY_MAX);
        if (target != null) {
            notification.targetType = target.type();
            notification.targetPublicId = target.publicId();
            notification.targetExecutionId = target.executionId();
        }
        return notification;
    }


    /**
     * 제목을 낸다. 암호문이면 처음 부를 때 풀어 둔다. 풀지 못하면 {@link #UNREADABLE_CONTENT} 다.
     *
     * <p>제목을 내는 곳은 모두 이 메서드를 거친다. 저장된 글이 필요하면 {@code storedTitle()} 을 쓴다.
     */
    public String title() {
        String opened = plainTitle;
        if (opened != null) {
            return opened;
        }
        if (contentKeyId == null) {
            return storedTitle;
        }
        opened = opener == null ? UNREADABLE_CONTENT : opener.openTitle(this);
        plainTitle = opened;
        return opened;
    }


    /** 본문을 낸다. 규칙은 {@link #title()} 과 같다. */
    public String body() {
        String opened = plainBody;
        if (opened != null) {
            return opened;
        }
        if (contentKeyId == null) {
            return storedBody;
        }
        opened = opener == null ? UNREADABLE_CONTENT : opener.openBody(this);
        plainBody = opened;
        return opened;
    }


    public void attachOpener(NotificationContentOpener opener) {
        this.opener = opener;
    }


    /**
     * 처음 저장하기 전에 평문 제목과 본문을 칸에서 빼 두고 두 칸에 빈 글을 넣는다.
     *
     * <p>줄 번호가 생긴 뒤에야 AAD 를 만들 수 있어, 비워 넣은 다음 같은 트랜잭션에서 {@link #sealContent} 로 암호문을 적는다.
     * 데이터베이스에 평문이 한 번도 쓰이지 않는다. 푼 글은 이 객체가 계속 들고 있다.
     */
    public void detachPlainForSealing() {
        this.plainTitle = storedTitle;
        this.plainBody = storedBody;
        this.storedTitle = "";
        this.storedBody = "";
    }


    /** 두 칸의 암호문과 그 데이터 key 를 적는다. */
    public void sealContent(String sealedTitle, String sealedBody, Long keyId) {
        this.plainTitle = title();
        this.plainBody = body();
        this.storedTitle = sealedTitle;
        this.storedBody = sealedBody;
        this.contentKeyId = keyId;
    }


    /** 암호문을 풀어 평문과 빈 key 칸으로 되돌린다. 옛 버전으로 내리기 전의 풀기 배치만 쓴다. */
    public void unsealContent(String title, String body) {
        this.plainTitle = title;
        this.plainBody = body;
        this.storedTitle = title;
        this.storedBody = body;
        this.contentKeyId = null;
    }


    /** 이 알림을 만든 원인을 적는다. 저장하기 전에 부른다. */
    public Notification caused(UUID sourcePublicId) {
        this.sourcePublicId = sourcePublicId;
        return this;
    }


    /** 만드는 지금이 받는 사람의 조용한 시간인지 적는다. 저장하기 전에 부른다. */
    public Notification inQuietHours(boolean quiet) {
        this.createdInQuietHours = quiet;
        return this;
    }


    /** 이 알림을 그 시각까지 미룬다. 저장하기 전에 부른다. */
    public Notification deferredUntil(Instant when) {
        this.deliverAfter = when.truncatedTo(ChronoUnit.MICROS);
        return this;
    }


    /** 미룬 알림을 보낸다. 미루지 않은 줄에는 아무 일도 하지 않는다. */
    public void release() {
        this.deliverAfter = null;
    }


    /** 보낼 시각을 기다리는 미룬 알림인가. */
    public boolean deferred() {
        return deliverAfter != null;
    }


    /** 읽음으로 표시한다. 이미 읽은 줄은 처음 읽은 시각을 그대로 둔다. */
    public void markRead(Instant now) {
        if (readAt == null) {
            readAt = now.truncatedTo(ChronoUnit.MICROS);
        }
    }


    public boolean unread() {
        return readAt == null;
    }


    /** 칸 길이까지만 남긴다. 상한 자리에서 대리 쌍이 나뉘면 그 앞에서 자른다. */
    private static String clip(String text, int max) {
        if (text.length() <= max) {
            return text;
        }
        return text.substring(0, Character.isHighSurrogate(text.charAt(max - 1)) ? max - 1 : max);
    }
}
