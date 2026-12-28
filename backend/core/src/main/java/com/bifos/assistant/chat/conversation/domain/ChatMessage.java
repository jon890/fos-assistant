package com.bifos.assistant.chat.conversation.domain;

import com.bifos.assistant.chat.conversation.domain.type.MessageRole;
import com.bifos.assistant.chat.conversation.domain.type.SteerChild;
import com.bifos.assistant.chat.conversation.domain.type.SteerState;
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
import java.util.List;
import java.util.Optional;
import java.util.Set;
import lombok.AccessLevel;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.experimental.Accessors;

/**
 * 대화에 남은 메시지 한 줄이다.
 *
 * <p>이전 버전({@link #replacesMessageId} 가 가리키는 줄)은 지우지 않는다. 화면이 넘겨 보고, 그 버전을 만든 실행이 그 줄을 가리킨다.
 */
@Entity
@Table(name = "chat_message")
@Accessors(fluent = true)
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class ChatMessage {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    @Getter
    private Long id;

    @Column(name = "conversation_id", nullable = false)
    @Getter
    private Long conversationId;

    @Enumerated(EnumType.STRING)
    @Column(name = "role", nullable = false, length = 20)
    @Getter
    private MessageRole role;

    /** 풀지 못한 본문 대신 내는 글이다. 데이터 key 가 없거나 암호문이 다른 줄에서 옮겨 왔을 때다. */
    public static final String UNREADABLE_CONTENT = "읽을 수 없는 메시지입니다.";

    // @Lob 대신 칸 정의를 직접 적는다. 크기 없는 @Lob 문자열은 MySQL 에서 tinytext 로 잡혀 마이그레이션이 만든
    // LONGTEXT 와 달라지고 기동 검증이 실패한다.
    /**
     * 칸에 저장된 글 그대로다. {@link #contentKeyId} 가 있으면 암호문이다(ADR-20261008 / data-encryption).
     *
     * <p>본문을 내는 곳은 {@link #content()} 를 쓴다.
     */
    @Column(name = "content", nullable = false, columnDefinition = "LONGTEXT")
    @Getter
    private String storedContent;

    /** 본문을 암호화한 데이터 key({@code user_data_key.id}). 비어 있으면 {@link #content} 는 평문이다. */
    @Column(name = "content_key_id")
    @Getter
    private Long contentKeyId;

    /** 푼 본문이다. 처음 꺼낼 때 채운다. 저장하지 않는다. */
    @Transient
    private volatile String plain;

    /** 읽어 올 때 붙인 복호화 도구다. 새로 만든 메시지는 비어 있다. */
    @Transient
    private MessageContentOpener opener;

    /** 이 메시지를 쓴 사용자다. 답 메시지와 {@code SYSTEM} 줄은 비어 있다. */
    @Column(name = "sender_user_id")
    @Getter
    private Long senderUserId;

    /** 이 메시지를 만든 실행이다. 사용자 메시지는 비어 있다. {@code SYSTEM} 줄은 기본 대화의 결과 메시지({@link #fromResult})만 찬다. */
    @Column(name = "execution_id")
    @Getter
    private Long executionId;

    /** 이 메시지가 대신한 바로 앞 버전의 메시지 번호다. 다시 받은 답과 예전에 고친 사용자 메시지에 남아 있고, 지금은 새로 채우는 곳이 없다. */
    @Column(name = "replaces_message_id")
    @Getter
    private Long replacesMessageId;

    @Column(name = "created_at", nullable = false)
    @Getter
    private Instant createdAt;

    /** 도는 실행에 끼워 넣은 사용자 글이면 그 상태다. 보통 메시지는 비어 있다(ADR-20261116 / run-steer). */
    @Enumerated(EnumType.STRING)
    @Column(name = "steer_state", length = 20)
    @Getter
    private SteerState steerState;

    /**
     * 끼워 넣은 turn 의 루트 실행이다. {@code execution_id} 는 사용자 메시지에서 비어 있다는 규칙을 지키려고 따로 둔다. 답을 읽는 질의가
     * {@code execution_id} 로 답을 고른다.
     */
    @Column(name = "steer_execution_id")
    @Getter
    private Long steerExecutionId;

    /** 받은 순간 돈 자식의 종류다. 없으면 비어 있다. */
    @Enumerated(EnumType.STRING)
    @Column(name = "steer_child", length = 20)
    @Getter
    private SteerChild steerChild;

    /** 사용자가 집어 답장한 메시지 줄이다(스펙 chat-reference). 답장이 아니면 null 이다. 첨부와 그림 칸의 뜻은 {@link ReplyRef} 가 갖는다. */
    @Column(name = "reply_message_id")
    private Long replyMessageId;

    @Column(name = "reply_attachment_id")
    private Long replyAttachmentId;

    @Column(name = "reply_artifact_id")
    private Long replyArtifactId;

    /** 기본 대화에 남긴 알림 줄이면 그 알림이다(single-chat-ui 설계 「할 일과 알림의 새 자리」). 다른 메시지는 null 이다. */
    @Column(name = "notification_id")
    @Getter
    private Long notificationId;

    /** 사용자 메시지에 든 글마다의 경계다. 어느 메시지에 있고 무엇을 담는지는 {@link SentParts} 가 갖는다. 다른 메시지와 읽지 못한 값은 null 이다. */
    @Convert(converter = SentPartsConverter.class)
    @Column(name = "sent_parts", updatable = false, columnDefinition = "TEXT")
    @Getter
    private SentParts sentParts;

    /**
     * 비서 답의 로그인이나 연결을 마친 뒤 서버가 사용자 메시지 없이 이어 간 답이면 잇는 앞 답이다. 화면이 두 답을 한 답으로 이어 그린다
     * (multi-task-card 설계 「비서의 먼저 로그인(PR4)」). 다른 메시지와 앞 답이 없는 답은 null 이다.
     */
    @Column(name = "continues_message_id", updatable = false)
    @Getter
    private Long continuesMessageId;


    private ChatMessage(
        Long conversationId,
        MessageRole role,
        String content,
        Long senderUserId,
        Long executionId,
        Instant now) {
        this.conversationId = conversationId;
        this.role = role;
        this.storedContent = content;
        this.senderUserId = senderUserId;
        this.executionId = executionId;
        this.createdAt = now;
    }


    /**
     * 본문을 낸다. 암호문이면 처음 부를 때 풀어 둔다. 풀지 못하면 {@link #UNREADABLE_CONTENT} 다.
     *
     * <p>본문을 내는 곳은 모두 이 메서드를 거친다. 저장된 글이 필요하면 {@code storedContent()} 를 쓴다.
     */
    public String content() {
        if (contentKeyId == null) {
            return storedContent;
        }
        String opened = plain;
        if (opened == null) {
            opened = opener == null ? UNREADABLE_CONTENT : opener.open(this);
            plain = opened;
        }
        return opened;
    }


    /** 사용자가 직접 쓴 글이다. 단추나 서버가 대신 넣은 글, 풀지 못한 글, 빈 글은 뺀다. 다른 역할의 메시지는 빈 목록이다. */
    public List<String> typed() {
        String text = content();
        if (role != MessageRole.USER || UNREADABLE_CONTENT.equals(text)) {
            return List.of();
        }
        return (sentParts == null ? List.of(text) : sentParts.typed(text)).stream().filter(part -> !part.isBlank()).toList();
    }


    /** 사용자가 직접 쓴 글로만 된 메시지인가. 대기 줄에서 단추가 넣은 글과 합쳐졌으면 어느 쪽의 부탁인지 나눌 수 없어 거짓이다. */
    public boolean typedOnly() {
        return role == MessageRole.USER && (sentParts == null || sentParts.typedOnly());
    }


    /**
     * 사용자의 말로 보아도 되는 본문이다. 비서가 쓴 제안의 시작 글은 사용자가 눌러 보냈어도 뺀다. 그 글은 메일이나 웹을 읽은 실행이 썼을 수 있어, 사용자가 말했는지를 근거로
     * 허락하는 곳이 본문 대신 이것을 본다. 남는 글이 없으면 비어 있다.
     */
    public Optional<String> saidByUser() {
        if (role != MessageRole.USER) {
            return Optional.empty();
        }
        String text = content();
        return Optional.ofNullable(sentParts == null || text == null ? text : sentParts.withoutAssistantText(text)).filter(said -> !said.isBlank());
    }


    /** 카드 단추가 만든 이어 가기 글만 있는 메시지면 그 카드들을 띄운 실행이다. 사용자가 쓴 글이 함께 있으면 새 부탁이라 비어 있다. */
    public Set<Long> continuedExecutionIds() {
        return sentParts == null ? Set.of() : sentParts.continuedExecutionIds();
    }


    public void attachOpener(MessageContentOpener opener) {
        this.opener = opener;
    }


    /**
     * 처음 저장하기 전에 평문을 칸에서 빼 둔다. 칸에는 빈 글이 들어간다.
     *
     * <p>줄 번호가 생긴 뒤에야 AAD 를 만들 수 있어, 빈 글로 넣은 다음 같은 트랜잭션에서 {@link #seal} 로 암호문을 적는다.
     * 데이터베이스에 평문이 한 번도 쓰이지 않는다.
     *
     * @return 뺀 평문
     */
    public String detachPlainForSealing() {
        String detached = storedContent;
        this.plain = detached;
        this.storedContent = "";
        return detached;
    }


    /** 암호문과 그 데이터 key 를 적는다. 푼 본문은 그대로 둔다. */
    public void seal(String sealedContent, Long keyId) {
        this.storedContent = sealedContent;
        this.contentKeyId = keyId;
    }


    /** 암호문을 풀어 평문과 빈 key 칸으로 되돌린다. 옛 버전으로 내리기 전의 풀기 배치만 쓴다. */
    public void unseal(String plainContent) {
        this.plain = plainContent;
        this.storedContent = plainContent;
        this.contentKeyId = null;
    }


    public static ChatMessage fromUser(Long conversationId, Long senderUserId, String content, Instant now) {
        return new ChatMessage(conversationId, MessageRole.USER, content, senderUserId, null, now);
    }


    /**
     * 도는 실행에 끼워 넣은 사용자 글이다. 본문과 보낸 사람은 사용자 메시지와 같고 steer 칸을 채운다.
     *
     * @param steerExecutionId 끼워 넣은 turn 의 루트 실행
     */
    public static ChatMessage fromSteer(
        Long conversationId,
        Long senderUserId,
        String content,
        Long steerExecutionId,
        SteerState state,
        SteerChild child,
        Instant now) {
        ChatMessage message = new ChatMessage(conversationId, MessageRole.USER, content, senderUserId, null, now);
        message.steerState = state;
        message.steerExecutionId = steerExecutionId;
        message.steerChild = child;
        return message;
    }


    /** 사용자 메시지에 집은 것을 적는다. null 이면 바꾸지 않는다. */
    public ChatMessage replyTo(ReplyRef reply) {
        if (reply != null) {
            this.replyMessageId = reply.messageId();
            this.replyAttachmentId = reply.attachmentId();
            this.replyArtifactId = reply.artifactId();
        }
        return this;
    }


    /** 답이 잇는 앞 답을 적는다. 처음 저장하기 전에만 부른다. null 이면 잇는 답이 없다. */
    public ChatMessage continuing(Long previousAnswerId) {
        this.continuesMessageId = previousAnswerId;
        return this;
    }


    /** 사용자 메시지에 글마다의 경계를 적는다. 처음 저장하기 전에만 부른다. */
    public ChatMessage withSentParts(SentParts parts) {
        this.sentParts = parts;
        return this;
    }


    /** 집은 것이다. 답장이 아니면 null 이다. */
    public ReplyRef reply() {
        return replyMessageId == null ? null : new ReplyRef(replyMessageId, replyAttachmentId, replyArtifactId);
    }


    /** steer 말풍선의 상태를 바꾼다. steer 말풍선이 아니면 바꾸지 않는다. */
    public void changeSteerState(SteerState state) {
        if (steerState != null) {
            this.steerState = state;
        }
    }


    public static ChatMessage fromAssistant(Long conversationId, String content, Long executionId, Instant now) {
        return new ChatMessage(conversationId, MessageRole.ASSISTANT, content, null, executionId, now);
    }


    /** Control Plane 이 적는 메시지다. 보낸 사용자도, 만든 실행도, 대신한 메시지도 없다. */
    public static ChatMessage fromSystem(Long conversationId, String content, Instant now) {
        return new ChatMessage(conversationId, MessageRole.SYSTEM, content, null, null, now);
    }


    /** 기본 대화의 결과 메시지다. 알림이 그 메시지를 찾게 결과를 낸 루트 실행을 적는다. */
    public static ChatMessage fromResult(Long conversationId, String content, Long rootExecutionId, Instant now) {
        return new ChatMessage(conversationId, MessageRole.SYSTEM, content, null, rootExecutionId, now);
    }


    /** 알림 하나를 기본 대화에 옮긴 알림 줄이다. 응답이 그 알림의 갈 곳을 붙인다. */
    public static ChatMessage fromNotification(Long conversationId, String content, Long notificationId, Instant now) {
        ChatMessage message = fromSystem(conversationId, content, now);
        message.notificationId = notificationId;
        return message;
    }
}
