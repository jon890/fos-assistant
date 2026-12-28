package com.bifos.assistant.chat.conversation.domain;

import com.bifos.assistant.shared.domain.CreatedAtEntity;

import com.bifos.assistant.chat.conversation.domain.type.ConversationPurpose;
import com.bifos.assistant.chat.conversation.domain.type.ModelSelectionMode;
import com.bifos.assistant.model.domain.type.ModelTier;
import com.bifos.assistant.shared.error.ApiException;
import com.bifos.assistant.shared.error.ErrorCode;
import com.bifos.assistant.usage.execution.domain.ExecutionConversation;
import jakarta.persistence.Column;
import jakarta.persistence.Convert;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import jakarta.persistence.Transient;
import java.time.Instant;
import java.util.UUID;
import lombok.AccessLevel;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.experimental.Accessors;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.annotations.UuidGenerator;
import org.hibernate.type.SqlTypes;

/**
 * 사용자와 에이전트가 나눈 대화 하나다. {@code id} 는 Control Plane 밖으로 내보내지 않고 화면과 API 는 {@link #publicId} 로만 가리킨다(ADR-025).
 *
 * <p>비서가 찾은 주소의 해시({@code found_link_hashes})는 매핑하지 않는다. 대화를 읽을 때마다 함께 읽지 않으려는 것이다. 모양과 쓰는 길은 {@code FoundLinks} 가 갖는다.
 */
@Entity
@Table(name = "conversation")
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
@Accessors(fluent = true)
public class Conversation extends CreatedAtEntity {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    @Getter
    private Long id;

    /**
     * 주소와 API 에 내보내는 식별자다. 번호는 Control Plane 안에서만 쓴다.
     *
     * <p>넣을 때 Hibernate 가 v7 을 채운다. {@code BINARY} 로 못 박아 테스트의 H2 와 운영의 MySQL 이 같은
     * 바이트 16개로 저장한다.
     */
    @UuidGenerator(style = UuidGenerator.Style.VERSION_7)
    @JdbcTypeCode(SqlTypes.BINARY)
    @Column(name = "public_id", nullable = false, updatable = false, unique = true, columnDefinition = "BINARY(16)")
    @Getter
    private UUID publicId;

    @Column(name = "user_id", nullable = false)
    @Getter
    private Long userId;

    /**
     * 대화 중간에 바뀌지 않는다. Hermes session 이 이 에이전트의 profile 안에서만 통하기 때문이다.
     *
     * <p>에이전트 정리가 행을 지워도 대화는 남으므로 외래 키를 두지 않는다. 읽는 쪽은 행이 없어도 실패하지 않아야 한다(ADR-20261009 / agent-purge).
     */
    @Column(name = "agent_id")
    @Getter
    private Long agentId;

    /**
     * 다음 turn 에 보낼 Hermes session 이다.
     *
     * <p>새 대화는 첫 turn 을 보내기 전에 Control Plane 이 정한다. 압축 교체로 Hermes 가 다른 session 을
     * 돌려주면 그 값으로 바뀐다.
     */
    @Column(name = "hermes_session_id", length = 128)
    @Getter
    private String hermesSessionId;

    /**
     * 이 대화의 첫 Hermes session. 한 번 정하면 바뀌지 않는다.
     *
     * <p>MCP {@code agent_*} 호출이 들고 오는 서명한 루트 session 이 이 값이다(ADR-031). 이 칸이 생기기
     * 전에 Hermes 가 session 을 정한 대화는 비어 있다.
     */
    @Column(name = "hermes_root_session_id", length = 128)
    @Getter
    private String hermesRootSessionId;

    /** 풀지 못한 제목 대신 내는 글이다. 데이터 key 가 없거나 암호문이 다른 줄에서 옮겨 왔을 때다. */
    public static final String UNREADABLE_TITLE = "읽을 수 없는 제목입니다.";

    /**
     * 칸에 저장된 글 그대로다. {@link #titleKeyId} 가 있으면 암호문이다(ADR-20261008 / data-encryption). 빈 제목은 평문 빈 글이다.
     *
     * <p>제목을 내는 곳은 {@link #title()} 을 쓴다. 칸 길이는 암호문이 들어가도록 평문 상한(200자)보다 넓다.
     */
    @Column(name = "title", nullable = false, length = 1024)
    @Getter
    private String storedTitle;

    /** 제목을 암호화한 데이터 key({@code user_data_key.id}). 비어 있으면 {@link #storedTitle} 은 평문이다. */
    @Column(name = "title_key_id")
    @Getter
    private Long titleKeyId;

    /** 푼 제목이다. 처음 꺼낼 때 채운다. 저장하지 않는다. */
    @Transient
    @Getter(AccessLevel.NONE)
    private volatile String plainTitle;

    /** 읽어 올 때 붙인 복호화 도구다. 새로 만든 대화는 비어 있다. */
    @Transient
    @Getter(AccessLevel.NONE)
    private ConversationTitleOpener opener;

    /**
     * 보통 대화인지, 먼저 살펴보기의 점검 대화인지, 기본 비서와 이어지는 대화방인지다. 만들 때 정하고 바뀌지 않는다.
     *
     * <p>대화방은 사용자마다 지우지 않은 것 가운데 {@code id} 가 가장 큰 것을 쓴다. 점검 자리는 살펴보기마다 새로 만든다(ADR-20261203 / check-run-spot).
     */
    @Enumerated(EnumType.STRING)
    @Column(name = "purpose", nullable = false, updatable = false, length = 16)
    @Getter
    private ConversationPurpose purpose;

    /** 비면 고른 적이 없어 사용자와 그룹의 기본값을 따른다. */
    @Enumerated(EnumType.STRING)
    @Column(name = "model_selection_mode", length = 16)
    @Getter
    private ModelSelectionMode modelSelectionMode;

    @Enumerated(EnumType.STRING)
    @Column(name = "model_tier", length = 16)
    @Getter
    private ModelTier modelTier;

    /** 대화가 고른 모델 범주다. 비면 공용 범주이고 아니면 provider 선언 id 다. 단계와 짝으로 전용 갱신만 바꾼다. */
    @Column(name = "model_category", length = 64)
    @Getter
    private String modelCategory;

    /**
     * 사용자의 질문 없이 Control Plane 이 연 turn 의 수다. 사용자가 질문을 보내면 0 으로 돌아간다.
     *
     * <p>이 칸만 바꾸는 갱신은 {@code ConversationRepository} 의 update 질의로 한다.
     */
    @Column(name = "auto_turn_count", nullable = false)
    @Getter
    private int autoTurnCount;

    /** 이 대화를 만든 예약 작업의 번호다. 배포 전의 옛 작업 대화만 차 있고 새로 적지 않는다. */
    @Column(name = "task_id")
    @Getter
    private Long taskId;

    @Column(name = "updated_at", nullable = false)
    @Getter
    private Instant updatedAt;

    @Column(name = "deleted_at")
    @Getter
    private Instant deletedAt;

    /** 지운 대화의 본문을 실제로 지운 시각이다. 비어 있으면 아직 지우지 않았다. 이때 제목과 두 session 을 비우고, 그 뒤로는 메시지를 저장하지 않는다. */
    @Column(name = "purged_at")
    @Getter
    private Instant purgedAt;

    /**
     * 목록에서만 뺀 시각이다. 비면 목록에 보인다. 예약 작업이 발화마다 새 대화를 열던 때 「보고할 것 없음」 으로 끝낸 대화에만 차 있고, 지금은 새로 적는 곳이 없다.
     *
     * <p>조회와 보내기는 그대로 된다. 사용자가 질문을 보내면 비운다. 이 칸은 {@code ConversationRepository} 의 update 질의로만
     * 바꾼다. 목록 색인에 없어 읽은 뒤 거른다. 숨기는 길을 새로 만들면 색인에 더할지 다시 본다.
     */
    @Column(name = "hidden_at")
    @Getter
    private Instant hiddenAt;

    /**
     * 대기 줄의 JSON 이다(ADR-048). 비면 대기 메시지가 없다.
     *
     * <p>엔티티로 읽지도 쓰지도 않는다. 먼저 읽어 둔 대화를 저장할 때 그 사이 바뀐 대기 줄을 옛 값으로 덮지 않게 한다.
     * {@code PendingMessageStore} 가 줄을 잠그고 전용 질의로만 읽고 바꾼다. 칸을 매핑해 두는 것은 테스트가 엔티티로 만드는
     * 스키마에도 이 칸이 있게 하려는 것이다.
     */
    @Column(name = "pending_messages", insertable = false, updatable = false, columnDefinition = "LONGTEXT")
    @Getter(AccessLevel.NONE)
    private String pendingMessages;

    /**
     * 평가 전용 사용자의 대화가 갖는 자리다. 비면 평가 대화가 아니거나 이 칸이 생기기 전에 연 평가 대화다.
     *
     * <p>{@link #pendingMessages} 와 같은 까닭으로 엔티티로 읽지도 쓰지도 않는다. {@code EvaluationSessions} 만 읽고 바꾼다.
     */
    @Convert(converter = EvaluationSessionJsonConverter.class)
    @JdbcTypeCode(SqlTypes.JSON)
    @Column(name = "evaluation_session", insertable = false, updatable = false, columnDefinition = "JSON")
    @Getter(AccessLevel.NONE)
    private EvaluationSession evaluationSession;


    private Conversation(Long userId, String title, Long agentId, ConversationPurpose purpose, Instant now) {
        this.userId = userId;
        this.storedTitle = title;
        this.agentId = agentId;
        this.purpose = purpose;
        this.updatedAt = now;
    }


    public static Conversation startedBy(Long userId, String title, Long agentId, Instant now) {
        return new Conversation(userId, title, agentId, ConversationPurpose.CHAT, now);
    }


    /** 살펴보기 한 번이 도는 점검 자리를 만든다(ADR-20261203 / check-run-spot). */
    public static Conversation startedForCheckRun(Long userId, String title, Long agentId, Instant now) {
        return new Conversation(userId, title, agentId, ConversationPurpose.CHECK_RUN, now);
    }


    /** 기본 비서와 늘 이어지는 대화방을 만든다. 제목은 고정 글이고 화면은 제목 대신 에이전트 이름표를 그린다. */
    public static Conversation startedForRoom(Long userId, String title, Long agentId, Instant now) {
        return new Conversation(userId, title, agentId, ConversationPurpose.ROOM, now);
    }


    /** 예약 작업이 발화해 연 대화다. 제목은 작업 이름이다. */
    public static Conversation startedForTask(Long userId, String title, Long agentId, Long taskId, Instant now) {
        Conversation conversation = new Conversation(userId, title, agentId, ConversationPurpose.CHAT, now);
        conversation.taskId = taskId;
        return conversation;
    }


    /** 실행 줄이 이 대화에서 읽는 값만 담아 낸다. 대화 번호다. */
    public ExecutionConversation executionConversation() {
        return new ExecutionConversation(id);
    }


    public static String normalizedTitle(String title) {
        String normalized = title == null ? "" : title.strip();
        if (normalized.isEmpty() || normalized.length() > 200) {
            throw new ApiException(ErrorCode.VALIDATION_FAILED, "conversation title must have 1 to 200 characters");
        }
        return normalized;
    }


    /**
     * 제목을 낸다. 암호문이면 처음 부를 때 풀어 둔다. 풀지 못하면 {@link #UNREADABLE_TITLE} 이다.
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
        opened = opener == null ? UNREADABLE_TITLE : opener.open(this);
        plainTitle = opened;
        return opened;
    }


    public void attachOpener(ConversationTitleOpener opener) {
        this.opener = opener;
    }


    /**
     * 처음 저장하기 전에 평문 제목을 칸에서 빼 둔다. 칸에는 빈 글이 들어간다.
     *
     * <p>줄 번호가 생긴 뒤에야 AAD 를 만들 수 있어, 빈 글로 넣은 다음 같은 트랜잭션에서 {@link #sealTitle} 로 암호문을 적는다.
     * 데이터베이스에 평문 제목이 한 번도 쓰이지 않는다.
     *
     * @return 뺀 평문
     */
    public String detachPlainTitleForSealing() {
        String detached = storedTitle;
        this.plainTitle = detached;
        this.storedTitle = "";
        return detached;
    }


    /** 암호문과 그 데이터 key 를 적는다. 푼 제목은 그대로 둔다. */
    public void sealTitle(String sealedTitle, Long keyId) {
        this.plainTitle = title();
        this.storedTitle = sealedTitle;
        this.titleKeyId = keyId;
    }


    /** 암호문 제목을 풀어 평문과 빈 key 칸으로 되돌린다. 옛 버전으로 내리기 전의 풀기 배치만 쓴다. */
    public void unsealTitle(String plain) {
        this.plainTitle = plain;
        this.storedTitle = plain;
        this.titleKeyId = null;
    }


    /**
     * 질의로 채운 제목을 이 객체에 옮긴다. 저장소의 같은 칸에 적은 값과 같게 맞춘다. 평문이면 key 번호가 비어 있다.
     *
     * <p>이미 읽어 둔 대화를 저장할 때 질의가 채운 제목을 빈 글이나 평문으로 덮지 않게 한다.
     */
    public void adoptTitle(String plain, String stored, Long keyId) {
        this.plainTitle = plain;
        this.storedTitle = stored;
        this.titleKeyId = keyId;
    }


    /**
     * Control Plane 이 정한 새 session 을 보낼 session 과 루트 session 에 함께 적는다.
     *
     * <p>{@code updatedAt} 은 바꾸지 않는다. turn 을 시작할 때 부르므로, 바꾸면 실패한 turn 도 대화를
     * 목록 맨 위로 올린다.
     */
    public void assignNewSession(String sessionId) {
        this.hermesSessionId = sessionId;
        this.hermesRootSessionId = sessionId;
    }


    /** 저장소에 이미 적힌 두 session 을 이 객체에 옮긴다. 다른 turn 이 먼저 정했을 때 쓴다. */
    public void adoptSessions(String sessionId, String rootSessionId) {
        this.hermesSessionId = sessionId;
        this.hermesRootSessionId = rootSessionId;
    }


    public void rememberSession(String sessionId, Instant now) {
        if (sessionId != null && !sessionId.isBlank()) {
            this.hermesSessionId = sessionId;
        }
        this.updatedAt = now;
    }
}
