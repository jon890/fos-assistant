package com.bifos.assistant.task.domain;

import com.bifos.assistant.shared.domain.AuditedEntity;
import com.bifos.assistant.shared.util.Sha256;
import com.bifos.assistant.model.domain.type.ModelTier;
import com.bifos.assistant.task.domain.type.ConversationMode;
import com.bifos.assistant.task.domain.type.NotifyPolicy;
import com.bifos.assistant.task.domain.type.InstructionSource;
import com.bifos.assistant.task.domain.type.MissedPolicy;
import com.bifos.assistant.task.domain.type.TriggerType;
import com.bifos.assistant.task.domain.type.TaskKind;
import com.bifos.assistant.task.domain.type.TaskState;
import jakarta.persistence.AttributeOverride;
import jakarta.persistence.Column;
import jakarta.persistence.Embedded;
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
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.Objects;
import java.util.UUID;
import java.util.stream.Collectors;
import java.util.stream.Stream;
import lombok.AccessLevel;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.experimental.Accessors;
import org.hibernate.annotations.ColumnDefault;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.annotations.UuidGenerator;
import org.hibernate.type.SqlTypes;

/**
 * 예약 작업 하나다(ADR-076).
 *
 * <p>일정도 이 줄에 둔다. 시간대 칸은 없고 서비스 시간대로 해석한다. 지우면 줄을
 * 남기고 {@code ARCHIVED} 로 둔다. 발화 기록과 대화가 이 줄을 가리킨다.
 *
 * <p>시각 칸은 {@code DATETIME(6)} 이라 마이크로초까지만 둔다. 메모리의 값과 DB 에서 다시 읽은 값이 같아야 한다.
 */
@Entity
@AttributeOverride(name = "updatedAt", column = @Column(name = "updated_at", nullable = false))
@Table(name = "task", uniqueConstraints = @UniqueConstraint(name = "uk_task_public_id", columnNames = "public_id"))
@Getter
@Accessors(fluent = true)
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class Task extends AuditedEntity {

    /** 평문 제목의 글자 수 상한이다. 칸은 암호문이 들어가도록 이보다 넓다. */
    public static final int TITLE_MAX = 100;

    /** 칸의 길이다. 암호문은 평문 UTF-8 바이트의 약 4/3 에 44자쯤이 붙는다(ADR-20261008 / data-encryption). */
    private static final int TITLE_COLUMN = 512;

    /** 풀지 못한 제목이나 지시문 대신 내는 글이다. 데이터 key 가 없거나 암호문이 다른 줄에서 옮겨 왔을 때다. */
    public static final String UNREADABLE_CONTENT = "읽을 수 없는 글입니다.";

    /** 지시 글의 상한이다. 대화 메시지 상한과 같다. */
    public static final int INSTRUCTION_MAX = 8000;

    /** cron식 저장 길이의 상한이다. */
    public static final int CRON_MAX = 100;

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    /** 화면과 API 가 쓰는 작업 번호다. 넣을 때 Hibernate 가 v7 을 채운다. */
    @UuidGenerator(style = UuidGenerator.Style.VERSION_7)
    @JdbcTypeCode(SqlTypes.BINARY)
    @Column(name = "public_id", nullable = false, updatable = false, columnDefinition = "BINARY(16)")
    private UUID publicId;

    /** 누구의 권한으로 도는가. 바뀌지 않는다. */
    @Column(name = "owner_user_id", nullable = false, updatable = false)
    private Long ownerUserId;

    /** 아침 브리핑은 만들 때의 기본 비서를 적고 발화 때 기본 비서를 다시 찾는다. 에이전트를 지워도 이 줄이 남아 외래 키를 두지 않는다. */
    @Column(name = "agent_id", nullable = false)
    private Long agentId;

    /** 칸에 저장된 제목 그대로다. {@link #titleKeyId} 가 있으면 암호문이다. 제목을 내는 곳은 {@link #title()} 을 쓴다. */
    @Column(name = "title", nullable = false, length = TITLE_COLUMN)
    private String storedTitle;

    /** 제목을 암호화한 데이터 key({@code user_data_key.id}). 비어 있으면 제목은 평문이다. */
    @Column(name = "title_key_id")
    private Long titleKeyId;

    /** 칸에 저장된 지시문 그대로다. {@link #instructionKeyId} 가 있으면 암호문이다. 점검 작업은 비어 있다. */
    @Column(name = "instruction", columnDefinition = "TEXT")
    private String storedInstruction;

    /** 지시문을 암호화한 데이터 key. 비어 있으면 지시문은 평문이거나 없다. */
    @Column(name = "instruction_key_id")
    private Long instructionKeyId;

    /** 칸에 저장된 시작 글 그대로다. {@link #startTextKeyId} 가 있으면 암호문이다. 시작 글을 정하지 않은 작업은 비어 있다. */
    @Column(name = "start_text", columnDefinition = "TEXT")
    private String storedStartText;

    /** 시작 글을 암호화한 데이터 key. 비어 있으면 시작 글은 평문이거나 없다. */
    @Column(name = "start_text_key_id")
    private Long startTextKeyId;

    /**
     * 종류마다 다른 JSON 이다. 아침 브리핑 줄은 서비스 지침(BriefingItems), 보통 작업 줄은 묻지 않고 써도 되는 곳(TaskContents)이다. key 칸이 있으면 암호문이다. 엔티티 저장이
     * 덮지 않게 전용 UPDATE 로만 쓴다.
     */
    @Column(name = "briefing_items", columnDefinition = "MEDIUMTEXT", insertable = false, updatable = false)
    private String briefingItems;

    @Column(name = "briefing_items_key_id", insertable = false, updatable = false)
    private Long briefingItemsKeyId;

    /** 품질 평가가 만들어 발화하는 작업인가. 참이면 그 실행을 하루 한도에서 뺀다. {@code TaskRepository.markEvaluation} 으로만 바꾼다. */
    @ColumnDefault("false")
    @Column(name = "evaluation", nullable = false, insertable = false, updatable = false)
    private boolean evaluation;

    /** 푼 제목이다. 처음 꺼낼 때 채운다. 저장하지 않는다. */
    @Transient
    @Getter(AccessLevel.NONE)
    private volatile String plainTitle;

    /** 푼 지시문이다. 처음 꺼낼 때 채운다. 저장하지 않는다. */
    @Transient
    @Getter(AccessLevel.NONE)
    private volatile String plainInstruction;

    /** 푼 시작 글이다. 처음 꺼낼 때 채운다. 저장하지 않는다. */
    @Transient
    @Getter(AccessLevel.NONE)
    private volatile String plainStartText;

    /** 이번에 바꾼 쓸 곳이다. 바꾸지 않았으면 비어 있고 저장한 값을 푼다. 저장하지 않는다. */
    @Transient
    @Getter(AccessLevel.NONE)
    private WriteTarget changedWriteTarget;

    /** 읽어 올 때 붙인 복호화 도구다. 새로 만든 작업은 비어 있다. */
    @Transient
    @Getter(AccessLevel.NONE)
    private TaskContentOpener opener;

    /**
     * 표의 생성 열이 이 값으로 유일 제약을 건다. {@code CHECK} 는 주인과 에이전트마다, {@code BRIEFING} 은 주인마다 한 줄이다. 다른 종류는 생성 열이
     * 비어 여러 줄을 둔다.
     */
    @Enumerated(EnumType.STRING)
    @Column(name = "kind", nullable = false, length = 16)
    private TaskKind kind;

    @Enumerated(EnumType.STRING)
    @Column(name = "state", nullable = false, length = 20)
    private TaskState state;

    @Enumerated(EnumType.STRING)
    @Column(name = "conversation_mode", nullable = false, length = 20)
    private ConversationMode conversationMode;

    /** {@code SINGLE} 일 때 결과를 쌓는 대화. 첫 발화가 만들기 전에는 비어 있다. */
    @Column(name = "conversation_id")
    private Long conversationId;

    /** 알림 설정이다. {@code Object.notify()} 와 이름이 겹치지 않게 칸과 다른 이름을 쓴다. */
    @Enumerated(EnumType.STRING)
    @Column(name = "notify", nullable = false, length = 20)
    private NotifyPolicy notifyPolicy;

    /** 발화하는 대화를 고를 모델 단계. 비면 대화의 선택을 건드리지 않는다. {@code CHECK} 작업은 늘 비어 있다. */
    @Enumerated(EnumType.STRING)
    @Column(name = "model_tier", length = 16)
    private ModelTier modelTier;

    /** 지운 시각. {@code state} 가 {@code ARCHIVED} 일 때만 찬다. */
    @Column(name = "archived_at")
    private Instant archivedAt;

    @Enumerated(EnumType.STRING)
    @Column(name = "trigger_type", nullable = false, length = 20)
    private TriggerType type;

    /** {@code CRON} 일 때 5필드 cron. {@code ONCE} 는 비운다. */
    @Column(name = "cron_expr", length = CRON_MAX)
    private String cronExpr;

    /** {@code ONCE} 일 때 그 시각(UTC). {@code CRON} 은 비운다. */
    @Column(name = "fire_at")
    private Instant fireAt;

    /** {@code CRON} 을 끝내는 날. 서비스 시간대로 그날의 마지막 시각까지 발화한다. 끝이 없으면 비어 있고 {@code ONCE} 는 늘 비운다. */
    @Column(name = "end_date")
    private LocalDate endDate;

    @Enumerated(EnumType.STRING)
    @Column(name = "missed_policy", nullable = false, length = 20)
    private MissedPolicy missedPolicy;

    /** 다음 예정 시각(UTC). 한 번 발화한 {@code ONCE} 와 종료일까지 다 돈 작업, 다음 시각이 없는 작업은 비어 있다. */
    @Column(name = "next_fire_at")
    private Instant nextFireAt;

    /** 마지막으로 처리한 예정 시각이다. */
    @Column(name = "last_fired_at")
    private Instant lastFiredAt;

    /** {@code CHECK} 작업의 매일 루프 동의다. 일정의 켜짐({@code state})과 다른 동의라 따로 둔다. */
    @Column(name = "loop_enabled", nullable = false)
    private boolean loopEnabled;

    /** {@code CHECK} 작업의 매일 루프 쉬기 끝 시각이다. 이 시각 전의 깨우기는 루프로 잇지 않는다. 비어 있으면 쉬지 않는다. */
    @Column(name = "snoozed_until")
    private Instant snoozedUntil;

    /** 멈춘 지켜보기를 사용자가 마지막으로 다시 켠 시각이다. 한 번도 다시 켜지 않았으면 비어 있다. */
    @Column(name = "resumed_at")
    private Instant resumedAt;

    /** 사용자가 지금 지시를 정한 때다. 비서가 적은 지시면 근거가 되는 사용자의 글과 함께 저장한 때다. 비어 있으면 누가 정했는지 모르는 지시라 이 작업의 발화는 바깥 서비스를 읽기만 한다. */
    @Column(name = "user_instructed_at")
    private Instant userInstructedAt;

    /**
     * 비서가 적은 지시를 사용자가 아직 확인하지 않았는가다. 참이면 {@link #requestMessageIds} 의 글이 시킨 쓰기만 열린다. 거짓이면서 {@link #userInstructedAt} 이 비어 있으면 기록이 없는 옛 작업이다.
     */
    @Column(name = "instruction_unconfirmed", nullable = false)
    private boolean instructionUnconfirmed;

    /**
     * 지켜보기의 처음 부탁과 그 뒤에 바꾼 조건이 담긴 사용자 메시지 번호다. 보통 작업에서는 비서가 적은 지시의 근거가 되는 사용자의 글이고, 사용자가 지시를 정했으면 비운다. 모르면 null 이고 빈 목록은 저장하지 않는다.
     */
    @JdbcTypeCode(SqlTypes.JSON)
    @Column(name = "request_message_ids", columnDefinition = "TEXT")
    @Getter(AccessLevel.NONE)
    private List<Long> requestMessageIds;

    /** 플러그인 선언으로 만든 작업이면 그 선언이다. 사람이 만든 작업은 비어 있다. */
    @Embedded
    private ConnectorOrigin connectorOrigin;


    /**
     * 시각을 바꾼다. 종류에 맞지 않는 칸은 비운다.
     *
     * @param cronExpr {@code CRON} 일 때만 쓴다
     * @param fireAt {@code ONCE} 일 때만 쓴다
     * @param nextFireAt 새 시각으로 계산한 다음 예정 시각. 없으면 null
     */
    public void reschedule(TriggerType type, String cronExpr, Instant fireAt, Instant nextFireAt) {
        this.type = Objects.requireNonNull(type, "type");
        this.cronExpr = type == TriggerType.CRON ? cronExpr : null;
        this.fireAt = type == TriggerType.ONCE ? micros(fireAt) : null;
        this.endDate = null;
        this.nextFireAt = micros(nextFireAt);
    }


    /**
     * 되풀이하는 시각을 종료일과 함께 바꾼다.
     *
     * @param endDate 되풀이를 끝내는 날. 끝이 없으면 null
     * @param nextFireAt 종료일까지의 다음 예정 시각. 없으면 null
     */
    public void repeatUntil(String cronExpr, LocalDate endDate, Instant nextFireAt) {
        reschedule(TriggerType.CRON, cronExpr, null, nextFireAt);
        this.endDate = endDate;
    }


    /** 종료일이 지났거나 종료일까지 남은 예정 시각이 없는가. 멈춰 둔 작업은 다음 예정 시각이 남아 있어도 종료일이 지났으면 끝난 것이다. */
    public boolean ended(Instant now, ZoneId zone) {
        return endDate != null && (nextFireAt == null || !now.isBefore(TaskSchedule.endOf(endDate, zone)));
    }


    /** 그 예정 시각의 발화가 종료일까지의 마지막인가. 끝난 뒤에 사람이 누른 「지금 실행」 은 예정 시각의 발화가 아니라 거짓이다. */
    public boolean lastBeforeEnd(Instant scheduledFor) {
        return endDate != null && nextFireAt == null && scheduledFor.equals(lastFiredAt);
    }


    /** 놓친 발화를 어떻게 다룰지 바꾼다. 시각은 그대로다. */
    public void changeMissedPolicy(MissedPolicy missed) {
        this.missedPolicy = Objects.requireNonNull(missed, "missed");
    }


    /** 다음 예정 시각만 다시 정한다. 다시 켤 때 쓴다. 없으면 null 이다. */
    public void moveNext(Instant nextFireAt) {
        this.nextFireAt = micros(nextFireAt);
    }


    /**
     * 예정 시각 하나를 처리했다고 적고 다음 시각으로 옮긴다.
     *
     * @param lastFired 처리한 예정 시각
     * @param next 그 뒤의 다음 예정 시각. {@code ONCE} 와 다음 시각이 없는 cron, 종료일까지 다 돈 cron 은 null
     */
    public void advance(Instant lastFired, Instant next) {
        this.lastFiredAt = micros(Objects.requireNonNull(lastFired, "lastFired"));
        this.nextFireAt = micros(next);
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
        if (titleKeyId == null) {
            return storedTitle;
        }
        opened = opener == null ? UNREADABLE_CONTENT : opener.openTitle(this);
        plainTitle = opened;
        return opened;
    }


    /** 지시문을 낸다. 규칙은 {@link #title()} 과 같다. 점검 작업은 null 이다. */
    public String instruction() {
        String opened = plainInstruction;
        if (opened != null) {
            return opened;
        }
        if (instructionKeyId == null) {
            return storedInstruction;
        }
        opened = opener == null ? UNREADABLE_CONTENT : opener.openInstruction(this);
        plainInstruction = opened;
        return opened;
    }


    /**
     * 이 작업의 발화가 처음 만든 할 일에 붙일 시작 글을 낸다. 정하지 않았거나 풀지 못하면 null 이다. 풀지 못한 글 대신 다른 글을 사용자 메시지로 보내지 않는다.
     */
    public String startText() {
        String opened = plainStartText;
        if (opened != null) {
            return opened;
        }
        if (startTextKeyId == null) {
            return storedStartText;
        }
        opened = opener == null ? null : opener.openStartText(this);
        plainStartText = opened;
        return opened;
    }


    /** 묻지 않고 써도 되는 곳이다. 정하지 않았거나 풀지 못했거나 보통 작업이 아니면 null 이다. */
    public WriteTarget writeTarget() {
        if (kind != TaskKind.TURN) {
            return null;
        }
        return changedWriteTarget != null ? changedWriteTarget : briefingItems == null || opener == null ? null : opener.openWriteTarget(this);
    }


    /** 묻지 않고 써도 되는 곳을 바꾼다. 부르는 쪽이 전용 UPDATE 로 이어서 저장한다. 보통 작업만 정할 수 있다. */
    public void changeWriteTarget(WriteTarget target) {
        if (kind != TaskKind.TURN) {
            throw new IllegalStateException("only TURN tasks can have a write target");
        }
        this.changedWriteTarget = Objects.requireNonNull(target, "target");
    }


    /** 시작 글을 바꾼다. null 이면 지운다. 줄 번호가 있는 작업이면 부르는 쪽이 이어서 암호화한다. */
    public void changeStartText(String text) {
        this.storedStartText = text;
        this.startTextKeyId = null;
        this.plainStartText = null;
    }


    /**
     * 사람이 고칠 수 있는 내용의 지문이다. 읽은 뒤 다른 곳에서 고쳤는지 보는 데 쓴다.
     *
     * <p>발화와 멈추기는 {@code updatedAt} 도 바꾼다. 그것만으로 고치기를 거절하지 않게 고칠 수 있는 칸만 넣는다. 글에 구분자가 들어 있어도
     * 다른 내용이 같은 지문이 되지 않게 칸마다 길이를 앞에 적는다. 시작 글은 넣지 않는다. 화면의 고치기가 그 칸을 받지 않아 덮을 수 없다.
     * 쓸 곳은 화면이 고치지 않아도 넣는다. 화면이 보인 뒤 바뀐 곳을 사용자가 확인한 것으로 적지 않게 한다.
     */
    public String contentHash() {
        WriteTarget target = writeTarget();
        return Sha256.hex16(Stream.of(
            title(), instruction(), type, cronExpr, fireAt, endDate, conversationMode, missedPolicy, notifyPolicy, modelTier, requestMessageIds(),
            target == null ? null : target.id(), target == null ? null : target.tab(), target == null ? null : target.title())
            .map(value -> value == null ? "-" : value.toString().length() + ":" + value)
            .collect(Collectors.joining()));
    }


    public void attachOpener(TaskContentOpener opener) {
        this.opener = opener;
    }


    /**
     * 처음 저장하기 전에 평문 제목과 지시문, 시작 글을 칸에서 빼 둔다. 제목 칸에는 빈 글이, 나머지 칸에는 null 이 들어간다.
     *
     * <p>줄 번호가 생긴 뒤에야 AAD 를 만들 수 있어, 비워 넣은 다음 같은 트랜잭션에서 {@link #sealContent} 로 암호문을 적는다.
     * 데이터베이스에 평문이 한 번도 쓰이지 않는다. 푼 글은 이 객체가 계속 들고 있다.
     */
    public void detachPlainForSealing() {
        this.plainTitle = storedTitle;
        this.plainInstruction = storedInstruction;
        this.plainStartText = storedStartText;
        this.storedTitle = "";
        this.storedInstruction = null;
        this.storedStartText = null;
    }


    /** 암호문과 그 데이터 key 를 적는다. 지시문이 없으면({@code null}) 그 칸은 비운 채 둔다. */
    public void sealContent(String sealedTitle, Long titleKey, String sealedInstruction, Long instructionKey) {
        this.plainTitle = title();
        this.plainInstruction = instruction();
        this.storedTitle = sealedTitle;
        this.titleKeyId = titleKey;
        this.storedInstruction = sealedInstruction;
        this.instructionKeyId = instructionKey;
    }


    /** 시작 글의 암호문과 그 데이터 key 를 적는다. */
    public void sealStartText(String sealed, Long keyId) {
        this.plainStartText = startText();
        this.storedStartText = sealed;
        this.startTextKeyId = keyId;
    }


    /** 암호문을 풀어 평문과 빈 key 칸으로 되돌린다. 옛 버전으로 내리기 전의 풀기 배치만 쓴다. 지시문과 시작 글이 없으면({@code null}) 그 칸은 비운다. */
    public void unsealContent(String title, String instruction, String startText) {
        this.plainTitle = title;
        this.plainInstruction = instruction;
        this.storedTitle = title;
        this.titleKeyId = null;
        this.storedInstruction = instruction;
        this.instructionKeyId = null;
        this.plainStartText = startText;
        this.storedStartText = startText;
        this.startTextKeyId = null;
    }


    /** {@code ACTIVE} 인 새 작업이다. 값의 검사는 부르는 쪽이 끝낸다. */
    public static Task create(
        Long ownerUserId,
        Long agentId,
        String title,
        String instruction,
        ConversationMode mode,
        NotifyPolicy notify) {
        Task task = new Task();
        task.ownerUserId = Objects.requireNonNull(ownerUserId, "ownerUserId");
        task.kind = TaskKind.TURN;
        task.state = TaskState.ACTIVE;
        task.apply(agentId, title, instruction, mode, notify);
        return task;
    }


    /** 플러그인이 선언한 정기 작업으로 만든 {@code ACTIVE} 작업이다. 늘 알린다. 시각과 놓친 발화 처리는 부르는 쪽이 정한다. */
    public static Task fromConnector(
        Long ownerUserId, Long agentId, String connectorId, String taskKey, String title, String instruction) {
        Task task = create(ownerUserId, agentId, title, instruction, ConversationMode.NEW_PER_RUN, NotifyPolicy.ALWAYS);
        task.connectorOrigin = new ConnectorOrigin(connectorId, taskKey, null);
        return task;
    }


    /** 연결 해제로 멈춘다. {@code ACTIVE} 인 연결 작업만 바꾸고 멈춘 시각을 남긴다. 바꿨으면 true 다. */
    public boolean pauseForConnector(Instant now) {
        if (connectorOrigin == null || state != TaskState.ACTIVE) {
            return false;
        }
        state = TaskState.PAUSED;
        connectorOrigin = connectorOrigin.pausedAt(now);
        return true;
    }


    /** 다시 연결해 켠다. 연결 해제가 멈춘 줄만 바꾸고 {@code next}(지금 뒤의 첫 예정 시각)로 옮긴다. 바꿨으면 true 다. */
    public boolean resumeForConnector(Instant next) {
        if (connectorOrigin == null || connectorOrigin.pausedAt() == null || state != TaskState.PAUSED) {
            return false;
        }
        state = TaskState.ACTIVE;
        connectorOrigin = connectorOrigin.withoutPause();
        moveNext(next);
        return true;
    }


    /** 에이전트 하나의 매일 깨우기 설정이다. */
    public static Task check(Long ownerUserId, Long agentId, String title) {
        Task task = new Task();
        task.ownerUserId = Objects.requireNonNull(ownerUserId, "ownerUserId");
        task.agentId = Objects.requireNonNull(agentId, "agentId");
        task.storedTitle = Objects.requireNonNull(title, "title");
        task.kind = TaskKind.CHECK;
        task.storedInstruction = null;
        task.state = TaskState.ACTIVE;
        task.conversationMode = ConversationMode.SINGLE;
        task.notifyPolicy = NotifyPolicy.NEVER;
        return task;
    }


    /** 사용자의 아침 브리핑 일정이다. 지시문과 알림 설정이 없고 결과는 기본 대화에 남는다(ADR-20261130 / morning-briefing). */
    public static Task briefing(Long ownerUserId, Long agentId, String title) {
        Task task = check(ownerUserId, agentId, title);
        task.kind = TaskKind.BRIEFING;
        return task;
    }


    /** 조건 지켜보기다. 늘 알리고, 놓친 회차는 몰아서 하지 않는다. 시각은 부르는 쪽이 정한다(condition-watch 설계 「데이터의 자리」). */
    public static Task watch(Long ownerUserId, Long agentId, String title, String instruction, List<Long> requestMessageIds) {
        Task task = create(ownerUserId, agentId, title, instruction, ConversationMode.NEW_PER_RUN, NotifyPolicy.ALWAYS);
        task.kind = TaskKind.WATCH;
        task.missedPolicy = MissedPolicy.SKIP;
        task.requestMessageIds = requestMessageIds.isEmpty() ? null : List.copyOf(requestMessageIds);
        return task;
    }


    /** 부탁이 담긴 사용자 메시지 번호다. 모르면 빈 목록이다. */
    public List<Long> requestMessageIds() {
        return requestMessageIds == null ? List.of() : requestMessageIds;
    }


    /** 지켜보기에 저장한 부탁을 이 목록으로 바꾼다. */
    public void changeRequest(List<Long> messageIds) {
        requireWatch();
        this.requestMessageIds = messageIds.isEmpty() ? null : List.copyOf(messageIds);
    }


    /** 사용자가 멈춘 지켜보기를 다시 켰다고 적는다. 이 시각보다 앞의 막힘과 실패는 더 보지 않는다. */
    public void markResumed(Instant now) {
        requireWatch();
        this.resumedAt = micros(Objects.requireNonNull(now, "now"));
    }


    private void requireWatch() {
        if (kind != TaskKind.WATCH) {
            throw new IllegalStateException("only WATCH tasks keep the request and the resumed time");
        }
    }


    /**
     * 결과를 쌓을 대화를 처음 저장하기 전에 정한다. 에이전트가 대화에서 만든 작업이 부탁한 그 대화에 이어 쌓이게 한다(스펙
     * service-concepts DECISION29). {@code SINGLE} 작업만 정할 수 있다.
     */
    public void presetConversation(Long conversationId) {
        if (id != null || kind != TaskKind.TURN || conversationMode != ConversationMode.SINGLE) {
            throw new IllegalStateException("only a new SINGLE task can preset its conversation");
        }
        this.conversationId = Objects.requireNonNull(conversationId, "conversationId");
    }


    /** 매일 깨우기와 아침 브리핑의 켜짐 상태를 바꾼다. */
    public void changeCheckEnabled(boolean enabled) {
        if (kind != TaskKind.CHECK && kind != TaskKind.BRIEFING) {
            throw new IllegalStateException("only CHECK tasks can change the proactive schedule");
        }
        state = enabled ? TaskState.ACTIVE : TaskState.PAUSED;
    }


    /** 매일 루프의 동의와 쉬기 끝 시각을 정한다. 일정의 켜짐은 바꾸지 않는다. {@code CHECK} 작업만 쓴다. */
    public void changeLoop(boolean enabled, Instant snoozeUntil) {
        if (kind != TaskKind.CHECK) {
            throw new IllegalStateException("only CHECK tasks can hold the proactive loop setting");
        }
        this.loopEnabled = enabled;
        this.snoozedUntil = micros(snoozeUntil);
    }


    /** 에이전트, 이름, 지시, 대화 방식, 알림을 고친다. 일정은 reschedule로 고친다. */
    public void edit(
        Long agentId, String title, String instruction, ConversationMode mode, NotifyPolicy notify) {
        apply(agentId, title, instruction, mode, notify);
    }


    /**
     * 지금 지시를 누가 정했는지 적는다. 지시를 만들거나 저장한 뒤에 부른다. 사용자가 만든 보통 작업만 시각을 갖고 지켜보기와 연결이 만든 작업은 늘 비어 있다
     * (docs/features/proactive/scheduled-write-permission/design.md 의 「사용자가 정한 지시」).
     *
     * @param changed 이번 저장이 지시를 만들거나 바꿨는가. 묻지 않고 써도 되는 곳을 바꾼 것도 지시를 바꾼 것이다
     * @param requests 대화에서 적은 지시의 근거가 되는, 사용자가 직접 쓴 메시지 번호. 없으면 빈 목록이고 그 지시는 읽기만 한다. 화면에서 적은 지시는 그 글이 근거라 보지 않는다
     */
    public void instructedBy(InstructionSource source, boolean changed, List<Long> requests, Instant now) {
        if (kind != TaskKind.TURN || connectorOrigin != null) {
            userInstructedAt = null;
            return;
        }
        switch (source) {
            case SCREEN -> {
                // 비서가 적은 지시는 이름이나 시각만 고친 저장으로 열지 않는다. 사용자가 그 지시를 보지 않았을 수 있다
                if (changed || userInstructedAt == null && !instructionUnconfirmed) {
                    confirmInstruction(now);
                }
            }
            case MESSAGE -> {
                // 사용자의 말로 시작했어도 지시 글은 비서가 옮겨 적는다. 확인은 새로 묻지 않되 사용자의 글을 근거로 남겨 그 글과 대조한다.
                // 비서가 적은 지시의 일부만 고쳐 달라고 했을 수 있어, 확인을 기다리던 표시는 지우지 않는다
                if (changed) {
                    basedOn(requests, now);
                    instructionUnconfirmed |= requests.isEmpty();
                }
            }
            case ASSISTANT -> {
                if (changed) {
                    basedOn(requests, now);
                    instructionUnconfirmed = true;
                }
            }
        }
    }


    private void basedOn(List<Long> requests, Instant now) {
        requestMessageIds = requests.isEmpty() ? null : List.copyOf(requests);
        userInstructedAt = requests.isEmpty() ? null : micros(Objects.requireNonNull(now, "now"));
    }


    /** 비서가 적은 지시라 사용자가 화면에서 확인하면 지시 자체가 근거가 되는가. 근거로 저장한 사용자의 글이 있어도 그 글에 없는 일은 열리지 않으므로 확인을 받는다. 지켜보기의 부탁은 근거가 아니다. */
    public boolean instructionConfirmable() {
        return kind == TaskKind.TURN && connectorOrigin == null && (instructionUnconfirmed || requestMessageIds != null);
    }


    /** 사용자가 화면에서 지금 지시를 보고 맞다고 확인했다. 이미 사용자가 정한 지시면 그대로 둔다. */
    public void instructionConfirmed(Instant now) {
        if (instructionConfirmable()) {
            confirmInstruction(now);
        }
    }


    private void confirmInstruction(Instant now) {
        userInstructedAt = micros(Objects.requireNonNull(now, "now"));
        instructionUnconfirmed = false;
        requestMessageIds = null;
    }


    /** 모델 단계를 고른다. null 이면 단계를 지운다. {@code TURN} 작업만 고를 수 있다. */
    public void chooseModelTier(ModelTier tier) {
        if (kind != TaskKind.TURN) {
            throw new IllegalStateException("only TURN tasks can choose a model tier");
        }
        modelTier = tier;
    }


    /**
     * 사람이 멈춘다. {@code ACTIVE} 만 바꾼다. 연결이 멈춘 표시는 지운다.
     *
     * @return 바꿨으면 true
     */
    public boolean pause() {
        forgetConnectorPause();
        if (state != TaskState.ACTIVE) {
            return false;
        }
        state = TaskState.PAUSED;
        return true;
    }


    /**
     * 사람이 다시 켠다. {@code PAUSED} 만 바꾼다. 연결이 멈춘 표시는 지운다.
     *
     * @return 바꿨으면 true
     */
    public boolean resume() {
        forgetConnectorPause();
        if (state != TaskState.PAUSED) {
            return false;
        }
        state = TaskState.ACTIVE;
        return true;
    }


    /** 지운다. 이미 지웠으면 처음 지운 시각을 그대로 둔다. */
    public void archive(Instant now) {
        forgetConnectorPause();
        if (state == TaskState.ARCHIVED) {
            return;
        }
        state = TaskState.ARCHIVED;
        archivedAt = micros(Objects.requireNonNull(now, "now"));
    }


    public boolean archived() {
        return state == TaskState.ARCHIVED;
    }


    /** 사람이 상태를 바꿨다. 그 뒤의 다시 연결이 사람의 선택을 되돌리지 않게 연결이 멈춘 표시를 지운다. */
    private void forgetConnectorPause() {
        if (connectorOrigin != null) {
            connectorOrigin = connectorOrigin.withoutPause();
        }
    }


    private void apply(
        Long agentId, String title, String instruction, ConversationMode mode, NotifyPolicy notify) {
        this.agentId = Objects.requireNonNull(agentId, "agentId");
        this.storedTitle = Objects.requireNonNull(title, "title");
        this.titleKeyId = null;
        this.plainTitle = null;
        this.storedInstruction = Objects.requireNonNull(instruction, "instruction");
        this.instructionKeyId = null;
        this.plainInstruction = null;
        this.conversationMode = Objects.requireNonNull(mode, "mode");
        this.notifyPolicy = Objects.requireNonNull(notify, "notify");
    }


    private static Instant micros(Instant instant) {
        return instant == null ? null : instant.truncatedTo(ChronoUnit.MICROS);
    }
}
