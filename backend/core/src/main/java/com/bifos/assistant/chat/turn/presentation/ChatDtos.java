package com.bifos.assistant.chat.turn.presentation;

import com.bifos.assistant.chat.turn.application.dto.RoomNoticeLink;
import com.bifos.assistant.chat.turn.application.dto.NativeResultView;
import com.bifos.assistant.agent.application.dto.AgentLabel;
import com.bifos.assistant.agent.domain.Agent;
import com.bifos.assistant.chat.conversation.application.dto.TaskLabel;
import com.bifos.assistant.chat.conversation.domain.Conversation;
import com.bifos.assistant.chat.turn.application.dto.SteerView;
import com.bifos.assistant.chat.turn.application.dto.DelegationLine;
import com.bifos.assistant.chat.turn.application.dto.ActivitySummary;
import com.bifos.assistant.chat.conversation.application.dto.MemoryUseReaction;
import com.bifos.assistant.chat.turn.application.dto.PendingQueue;
import com.bifos.assistant.chat.reply.application.dto.AskAnswerMark;
import com.bifos.assistant.chat.reply.application.dto.ReplyPick;
import com.bifos.assistant.chat.turn.application.dto.RunningTurn;
import com.bifos.assistant.chat.conversation.application.dto.SourceReadSummary;
import com.bifos.assistant.chat.starter.application.dto.StarterSuggestions;
import com.bifos.assistant.chat.artifact.application.dto.GeneratedImageDetail;
import com.bifos.assistant.chat.artifact.application.dto.PutFileDetail;
import com.bifos.assistant.chat.artifact.domain.entity.ChatArtifact;
import com.bifos.assistant.chat.attachment.domain.ChatAttachment;
import com.bifos.assistant.chat.conversation.domain.PendingMessage;
import com.bifos.assistant.chat.conversation.domain.type.PendingJudgment;
import com.bifos.assistant.chat.conversation.domain.SentParts;
import com.bifos.assistant.chat.conversation.domain.type.TextSource;
import com.fasterxml.jackson.annotation.JsonInclude;
import com.bifos.assistant.chat.conversation.domain.type.ConversationPurpose;
import com.bifos.assistant.chat.conversation.domain.type.ModelSelectionMode;
import com.bifos.assistant.memory.application.dto.CapturedMemory;
import com.bifos.assistant.memory.application.dto.MemoryCaptureChanges;
import com.bifos.assistant.memory.domain.MemoryCollection;
import com.bifos.assistant.memory.domain.entity.Memory;
import com.bifos.assistant.memory.domain.type.MemoryCaptureKind;
import com.bifos.assistant.memory.domain.type.MemoryEntryType;
import com.bifos.assistant.memory.domain.type.MemoryRetrieval;
import com.bifos.assistant.memory.domain.type.MemoryStatus;
import com.bifos.assistant.model.domain.type.ModelTier;
import com.bifos.assistant.shared.error.ApiException;
import com.bifos.assistant.shared.error.ErrorCode;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import java.time.Instant;
import com.bifos.assistant.chat.conversation.domain.PlanChoice;
import com.bifos.assistant.chat.conversation.domain.PlanEdit;
import java.util.List;
import java.util.UUID;
import lombok.AccessLevel;
import lombok.NoArgsConstructor;

@NoArgsConstructor(access = AccessLevel.PRIVATE)
public final class ChatDtos {
    /**
     * @param conversationId 이어 쓸 대화의 공개 식별자. 없으면 새 대화를 만든다
     * @param attachmentIds 이 메시지와 함께 보낼 첨부 번호들. 화면이 비워 보내든 빼고 보내든 같게 다루려고
     * null 을 빈 목록으로 바꾼다
     */
    /**
     * @param delegateTo 옛 화면이 {@code @} 로 고른 에이전트의 코드. {@code @} 맡기기는 없앴으므로(비서 중심 대화 스펙 REQ6) 있으면
     * {@code VALIDATION_FAILED} 로 거절한다
     * @param reply 답장으로 집은 것(스펙 chat-reference). 흐르는 보내기만 받는다. 답장이 아니면 null
     * @param planWorkId 계획 카드의 「고칠게요」 로 보낸 글이면 그 계획의 일 번호. 아니면 null
     * @param button 제안의 「시작하기」 처럼 단추가 대신 넣은 글이면 참. 사용자가 직접 쓴 글로 세지 않는 데만 쓰고 권한을 늘리지 않는다
     * @param askMessageId 질문 카드(선택 카드)의 답이면 그 카드가 든 답의 번호. 하루 한도를 다 써도 이 답을 막지 않으려고 받는다. 서버가 열린 카드의 답인지 확인하고, 아니면 새 요청으로 본다
     * @param cardAnswer 질문 카드의 답이면 참. 화면이 카드가 든 답의 번호를 아직 몰라도 보낸다. 스킬을 글 맨 앞에서만 찾는 데 쓴다
     */
    public record SendMessageRequest(
        UUID conversationId,
        String text,
        String agentCode,
        List<Long> attachmentIds,
        @Size(max = 64) String delegateTo,
        @Valid ReplyRequest reply,
        @Size(max = 3) List<@NotNull @Valid PlanChoice> planChoices,
        Long planWorkId,
        Boolean button,
        Long askMessageId,
        Boolean cardAnswer) {

        public SendMessageRequest {
            attachmentIds = attachmentIds == null ? List.of() : attachmentIds;
        }


        public PlanEdit planEdit() {
            return new PlanEdit(planWorkId, planChoices);
        }


        /** 단추 표시로 정한, 이 글을 만든 쪽이다. */
        public TextSource source() {
            return Boolean.TRUE.equals(button) ? TextSource.BUTTON : TextSource.PERSON;
        }


        public AskAnswerMark askAnswer() {
            return AskAnswerMark.of(cardAnswer, askMessageId);
        }


        public SendMessageRequest(UUID conversationId, String text, String agentCode, List<Long> attachmentIds) {
            this(conversationId, text, agentCode, attachmentIds, null, null, null, null, null, null, null);
        }


        public SendMessageRequest(
            UUID conversationId, String text, String agentCode, List<Long> attachmentIds, String delegateTo) {
            this(conversationId, text, agentCode, attachmentIds, delegateTo, null, null, null, null, null, null);
        }


        /** 본문 길이를 검사하고 첨부만 보낸 요청에는 기본 질문을 넣는다. */
        public String validatedText() {
            if (text != null && text.length() > 8_000) {
                throw new ApiException(ErrorCode.VALIDATION_FAILED, "메시지는 8,000자까지 보낼 수 있어요.");
            }
            if (text != null && !text.isBlank()) {
                return text;
            }
            if (attachmentIds.isEmpty()) {
                throw new ApiException(ErrorCode.VALIDATION_FAILED, "메시지를 쓰거나 파일을 붙여 주세요.");
            }
            return "첨부한 파일을 봐 주세요.";
        }


        /** 검사하기 전의 집은 것이다. 답장이 아니면 null 이다. */
        public ReplyPick replyPick() {
            return reply == null ? null : new ReplyPick(reply.messageId(), reply.attachmentId(), reply.imagePath());
        }
    }

    /**
     * 답장으로 집은 것이다(스펙 chat-reference REQ1). 사진이나 그림 한 장을 집었으면 그 번호나 이력의 그림 경로 하나가 찬다.
     */
    public record ReplyRequest(@NotNull Long messageId, Long attachmentId, @Size(max = 512) String imagePath) {
    }

    /** 사진을 먼저 올리거나 첫 메시지 전에 모델을 고르려고 메시지 없이 대화를 만든다. */
    public record StartConversationRequest(String agentCode) {
    }

    public record StartConversationResponse(UUID conversationId) {
    }

    public record SendMessageResponse(UUID conversationId, Long executionId, String assistantText) {
    }

    /**
     * @param hasChildren 이 답이 여러 실행으로 만들어졌다. 화면이 이때만 실행 트리로 가는 길을 보인다
     * @param switchedTo 앞 provider 가 막혀 넘어간 경우 그 답을 만든 provider 와 모델. 넘어가지
     * 않았으면 null
     * @param attachments 이 메시지에 붙은 첨부. 지워진 것도 자리를 남기려고 담는다. 없으면 빈 목록
     * @param artifacts 이 답의 turn 이 대화 폴더에 만든 HTML 과 비서가 만든 그림. 지워진 것도 담는다. 사용자 메시지와 결과물이 없는
     * 답은 빈 목록
     * @param delivery 이 알림 줄이 묶음의 마지막 시도의 마지막 알림 줄이면 그 묶음의 번호와 상태. 아니면 null
     * @param delegations 이 답의 실행이 바로 맡긴 위임. 실행 번호순이다. 답이 아니거나 맡긴 것이 없으면 빈 목록
     * @param deliveredResults 이 위임 결과 알림 줄이 전한 결과. 묶음의 항목 순서다. 그런 알림 줄이 아니면 빈 목록
     * @param answeredBy {@code @} 로 맡긴 일의 답이면 맡은 에이전트의 이름표. 대화의 에이전트가 쓴 답과 답이 아닌 줄은 null
     * @param delegatedTo {@code @} 로 맡긴 질문이면 그 맡김. 부모 실행 번호는 비어 있다. 아니면 null
     * @param steer 도는 실행에 끼워 넣은 사용자 글이면 그 상태와 자식 종류(ADR-20261116 / run-steer). 아니면 null
     * @param nativeResult Hermes 내장 위임 결과 알림 줄이면 그 결과 상태(ADR-20261117 / native-delegation-wake). 아니면 null
     * @param reply 답장으로 보낸 사용자 메시지면 집은 것의 상자(스펙 chat-reference REQ6). 아니면 null
     * @param parts 대기 줄에서 합쳐 저장한 사용자 메시지면 글마다의 대기 번호, 길이, 보낸 시각(instant-bubble 설계). 아니면 null
     * @param continuesMessageId 로그인이나 연결을 마친 뒤 사용자 메시지 없이 이어 간 답이면 잇는 앞 답의 번호(multi-task-card 설계 「비서의 먼저
     * 로그인(PR4)」). 화면이 두 답을 한 답으로 이어 그린다. 아니면 null
     * @param taskRunId 예약 작업의 발화가 만든 답이면 그 발화의 번호. 그 발화가 한 일을 찾을 때 쓴다. 아니면 null
     * @param appliedSkillName 사용자 메시지에서 실행이 커맨드로 적용한 스킬 이름. 아니면 null
     */
    public record MessageView(
        Long id,
        String role,
        String content,
        String senderName,
        Long executionId,
        boolean hasChildren,
        String switchedTo,
        Long replacesMessageId,
        Instant createdAt,
        List<AttachmentView> attachments,
        List<ArtifactView> artifacts,
        ActivitySummary activity,
        String status,
        DeliveryView delivery,
        SourceReadSummary sourceReads,
        List<DelegationLine> delegations,
        List<DelegationLine> deliveredResults,
        AgentLabel answeredBy,
        DelegationLine delegatedTo,
        SteerView steer,
        NativeResultView nativeResult,
        ReplyView reply,
        RoomNoticeLink notice,
        List<SentParts.Part> parts,
        Long continuesMessageId,
        UUID taskRunId,
        String appliedSkillName) {
    }

    /**
     * 나눠 받은 대화 기록의 한 범위다(chat-paging 설계 「인터페이스와 데이터」).
     *
     * @param messages 번호 오름차순의 메시지. 단위와 그 앞 버전, 경계 묶음의 시작 줄을 담는다
     * @param hasOlder 이 범위보다 앞선 기록이 더 있다
     * @param hasNewer 이 범위보다 뒤의 기록이 더 있다
     */
    public record MessagePageView(List<MessageView> messages, boolean hasOlder, boolean hasNewer) {
    }

    /**
     * 보낸 답장 위에 그리는 상자다(스펙 chat-reference REQ6, REQ13).
     *
     * @param messageId 집은 메시지 줄. 화면이 그 자리로 스크롤한다
     * @param role 집은 메시지의 {@code USER} 나 {@code ASSISTANT}. 원래를 찾지 못하면 null
     * @param excerpt 그림 경로를 가린 글의 빈 줄이 아닌 앞 두 줄. 원래를 찾지 못하면 빈 글
     * @param available 원래 메시지 줄이 있다
     * @param images 집은 그림 한 장, 또는 메시지 전체를 집었으면 그 메시지의 사진과 그림
     */
    public record ReplyView(Long messageId, String role, String excerpt, boolean available, List<ReplyImageView> images) {
    }

    /**
     * 상자의 작은 그림 하나다.
     *
     * @param kind {@code GENERATED} 는 만든 그림, {@code ATTACHMENT} 는 올린 사진
     * @param path 만든 그림이면 그 경로. 사진이면 null
     * @param attachmentId 사진이면 그 첨부 번호. 그림이면 null
     * @param deleted 파일이 지워져 볼 수 없다
     */
    public record ReplyImageView(String kind, String path, Long attachmentId, boolean deleted) {
    }

    /**
     * 알림 줄 아래에 그리는 전달 묶음이다(ADR-075). 오류 코드는 싣지 않는다. 원인은 관리자 영역의 실행 상세가 보인다.
     * @param id 전달 묶음 번호. 다시 전달할 때 이 번호로 부른다
     * @param status {@code DELIVERING}, {@code DELIVERED}, {@code FAILED}, {@code STOPPED} 가운데 하나
     */
    public record DeliveryView(Long id, String status) {
    }

    public record StopResponse(String status) {
    }

    /**
     * 대화에 지금 도는 turn 이다. 같은 대화를 연 다른 창이 이것으로 답이 오는 중인지 안다.
     * @param executionId 그 turn 의 루트 실행 번호. 돌지 않거나 아직 번호가 붙기 전이면 null
     * @param startedAt 그 실행이 시작한 시각. 번호가 없거나 실행 줄을 찾지 못하면 null
     */
    public record RunningTurnView(boolean running, Long executionId, Instant startedAt) {
        static RunningTurnView from(RunningTurn turn) {
            return new RunningTurnView(turn.running(), turn.executionId(), turn.startedAt());
        }
    }

    /**
     * 응답 중에 보내는 메시지다. 글만 받는다.
     *
     * @param steer 입력창에 쓴 글이다. 참이면 도는 실행에 끼워 넣어 본다(ADR-20261116 / run-steer). 카드 답은 싣지 않는다
     * @param replyMessageId 지난 선택 카드에 한 답이면 그 카드가 든 답의 번호(open-ask-cards 설계). 아니면 null
     * @param planWorkId 계획 카드의 「고칠게요」 로 보낸 글이면 그 계획의 일 번호. 아니면 null
     * @param button 제안의 「시작하기」 처럼 단추가 대신 넣은 글이면 참
     * @param askMessageId 질문 카드(선택 카드)의 답이면 그 카드가 든 답의 번호. 하루 한도를 다 써도 이 답을 막지 않으려고 받는다. 서버가 열린 카드의 답인지 확인하고, 아니면 새 요청으로 본다
     * @param cardAnswer 질문 카드의 답이면 참. 화면이 카드가 든 답의 번호를 아직 몰라도 보낸다. 스킬을 글 맨 앞에서만 찾는 데 쓴다
     */
    public record PendingMessageRequest(
        @NotBlank @Size(max = 8000) String text,
        Boolean steer,
        Long replyMessageId,
        @Size(max = 3) List<@NotNull @Valid PlanChoice> planChoices,
        Long planWorkId,
        Boolean button,
        Long askMessageId,
        Boolean cardAnswer) {

        public PendingMessageRequest(String text) {
            this(text, null, null, null, null, null, null, null);
        }


        public PendingMessageRequest(String text, Boolean steer) {
            this(text, steer, null, null, null, null, null, null);
        }


        public PlanEdit planEdit() {
            return new PlanEdit(planWorkId, planChoices);
        }


        /** 단추 표시로 정한, 이 글을 만든 쪽이다. */
        public TextSource source() {
            return Boolean.TRUE.equals(button) ? TextSource.BUTTON : TextSource.PERSON;
        }


        public AskAnswerMark askAnswer() {
            return AskAnswerMark.of(cardAnswer, askMessageId);
        }
    }

    /**
     * @param messageId 이미 대화에 보인 steer 말풍선의 번호. 화면은 멈추지 않은 줄에서 이 글을 그리지 않는다. 보통 글은 null
     * @param steering 끼우기 답을 기다리는 중이다. 취소할 수 없다
     * @param replyMessageId 지난 선택 카드에 한 답이면 그 카드가 든 답의 번호. 대기 말풍선이 인용 상자를 그린다. 아니면 null
     * @param judgment 답 중 글의 판단 상태. 판단하지 않은 글은 null(mid-turn-message 설계 「대기 글의 판단 상태」)
     */
    public record PendingMessageView(
        Long id, String text, Instant createdAt, Long messageId, boolean steering, Long replyMessageId, PendingJudgment judgment) {
        static PendingMessageView from(PendingMessage message) {
            return new PendingMessageView(
                message.id(), message.content(), message.createdAt(), message.messageId(), message.steering(),
                message.replyMessageId(), message.judgment());
        }
    }

    /**
     * @param held 멈춰 두었다. 사용자가 「보내기」 를 누를 때까지 보내지 않는다
     * @param added 대기 저장 응답에만 있는 방금 더한 글. 응답의 줄에서 이미 빠졌어도 화면이 그 글을 안다(instant-bubble 설계)
     */
    public record PendingQueueView(
        boolean held,
        List<PendingMessageView> items,
        @JsonInclude(JsonInclude.Include.NON_NULL) PendingMessageView added) {
        public static PendingQueueView from(PendingQueue queue) {
            return new PendingQueueView(
                queue.held(),
                queue.items().stream().map(PendingMessageView::from).toList(),
                queue.added() == null ? null : PendingMessageView.from(queue.added()));
        }
    }

    /**
     * 첨부 한 장이다. 본문과 주소를 담지 않는다. 화면이 대화의 공개 식별자와 첨부 번호로 본문 경로를 만든다.
     * @param contentType 저장한 형식. 화면이 {@code image/} 로 시작하면 사진, 아니면 문서 칩으로 그린다
     * @param visible 아직 볼 수 있다. 보관 기간이 지났거나 사용자가 지웠으면 false
     * @param expiresAt 파일을 지울 시각
     */
    public record AttachmentView(Long id, String originalName, String contentType, long byteSize, boolean visible, Instant expiresAt) {
        static AttachmentView from(ChatAttachment attachment) {
            return new AttachmentView(
                attachment.id(),
                attachment.originalName(),
                attachment.contentType(),
                attachment.byteSize(),
                attachment.isVisible(),
                attachment.expiresAt());
        }
    }

    /**
     * 답에 묶인 결과물 파일 하나다. 화면이 대화의 공개 식별자와 이 경로로 본문 주소를 만든다.
     * {@code FILE} 은 넣기 도구가 「내 파일」 에 넣은 파일이라 대화 폴더의 파일이 아니다. 화면은 {@code vaultItemId} 로 주소를 만든다.
     * @param path 대화 폴더 안의 상대 경로. {@code /} 로 나눈다. {@code FILE} 은 보관본의 경로이고 지웠으면 빈 글이다
     * @param byteSize 답에 묶을 때의 크기. {@code FILE} 은 묶음 전체의 크기다
     * @param deleted 보관 기간이 지나 파일을 지웠다. {@code FILE} 은 「내 파일」 에서 지웠다
     * @param autoVault 자동 보관 상태({@code PENDING}, {@code RUNNING}, {@code DONE}, {@code SKIPPED}, {@code FAILED}).
     * 자동 보관 대상이 아니면 null
     * @param autoVaultError {@code FAILED} 일 때 그 까닭의 오류 코드. 아니면 null
     * @param kind {@code IMAGE} 는 비서가 만든 그림, {@code HTML} 은 결과물 페이지, {@code FILE} 은 넣기 도구가 넣은 파일이다
     * @param prompt 그림 지시문. 그림이 아니거나 풀지 못하면 null
     * @param vaultItemId 그 그림이나 넣은 파일의 살아 있는 보관본 번호. 없으면 null
     * @param title {@code FILE} 의 제목. 없으면 null 이고 화면이 파일 이름을 쓴다
     * @param sourceLinks 그림을 만들 때 참고한 링크 주소. 쓴 순서다. 그림이 아니거나 없으면 빈 목록이다
     * @param foundSourceLinks {@code sourceLinks} 가운데 비서가 찾은 주소. 같은 순서다. 화면이 「비서가 찾음」 을 붙인다. 없으면 빈 목록이다
     */
    public record ArtifactView(
        String path, long byteSize, boolean deleted, String autoVault, String autoVaultError, String kind, String prompt,
        Long vaultItemId, String title, List<String> sourceLinks, List<String> foundSourceLinks) {
        static ArtifactView from(ChatArtifact artifact, GeneratedImageDetail image) {
            return new ArtifactView(
                artifact.path(),
                artifact.byteSize(),
                artifact.isDeleted(),
                artifact.autoVaultState() == null ? null : artifact.autoVaultState().name(),
                artifact.autoVaultError(),
                artifact.isGeneratedImage() ? "IMAGE" : "HTML",
                image == null ? null : image.prompt(),
                image == null ? null : image.vaultItemId(),
                null,
                image == null ? List.of() : image.sourceLinks(),
                image == null ? List.of() : image.foundSourceLinks());
        }


        static ArtifactView from(PutFileDetail file) {
            return new ArtifactView(
                file.path(), file.byteSize(), file.deleted(), null, null, "FILE", null, file.vaultItemId(), file.title(), List.of(),
                List.of());
        }
    }

    /**
     * 대화 한 줄이다. 목록, 이름 바꾸기, 모델 선택이 같은 모양으로 돌려준다.
     * @param id 대화의 공개 식별자
     * @param agentCode 대화의 에이전트 코드. 에이전트 행이 없거나 지웠거나 대화에 에이전트가 없으면 null. 지운 에이전트를 정리 전에도
     * 「지운 에이전트」 로 그리게 행이 없을 때와 같게 둔다
     * @param agentName 대화의 에이전트 이름. 에이전트 행이 없거나 지웠거나 대화에 에이전트가 없으면 null
     * @param agentIcon 대화의 에이전트 아이콘. 정하지 않았거나 {@code agentName} 이 null 이면 null
     * @param agentColor 대화의 에이전트 색 이름. 정하지 않았거나 {@code agentName} 이 null 이면 null
     * @param purpose 보통 대화인지 먼저 살펴보기의 점검 대화인지. 화면이 점검 대화를 알아보는 데 쓴다
     * @param taskId 이 대화를 만든 예약 작업의 공개 식별자. 작업이 만든 대화가 아니면 null
     * @param taskTitle 그 작업의 이름. 지운 작업도 이름을 싣는다. 작업이 만든 대화가 아니면 null
     * @param writable 사람이 이어 쓸 수 있는 대화다. 대화의 에이전트가 요청자의 기본 비서가 아니면 거짓이다(비서 중심 대화 스펙
     * REQ5). 점검 대화는 늘 참이다
     */
    public record ConversationView(
        UUID id,
        String title,
        String agentCode,
        String agentName,
        String agentIcon,
        String agentColor,
        Instant updatedAt,
        ModelSelectionMode modelSelectionMode,
        ModelTier modelTier,
        ConversationPurpose purpose,
        UUID taskId,
        String taskTitle,
        boolean writable) {

        /**
         * 에이전트 행이 없거나({@code found} 가 null) 지운 에이전트면 에이전트 칸만 비운 줄이다. 작업이 만든 대화가 아니거나 작업 행이
         * 없으면({@code label} 이 null) 작업 칸을 비운다.
         */
        public static ConversationView of(Conversation conversation, Agent found, TaskLabel label, boolean writable) {
            Agent agent = found == null || found.isDeleted() ? null : found;
            return new ConversationView(
                conversation.publicId(),
                conversation.title(),
                agent == null ? null : agent.code(),
                agent == null ? null : agent.name(),
                agent == null ? null : agent.icon(),
                agent == null || agent.color() == null ? null : agent.color().name(),
                conversation.updatedAt(),
                conversation.modelSelectionMode(),
                conversation.modelTier(),
                conversation.purpose(),
                label == null ? null : label.taskId(),
                label == null ? null : label.title(),
                writable);
        }
    }

    public record RenameConversationRequest(@NotNull String title) {
    }

    /**
     * @param category 고를 범주. 빈 글이면 공용 범주다. 없으면(범주를 모르는 옛 화면) 지금 범주를 그대로 두고 단계만 바꾼다
     */
    public record ChooseModelTierRequest(@NotNull ModelSelectionMode mode, ModelTier tier, @Size(max = 64) String category) {
    }

    /**
     * 새 대화 화면이 받는 추천 질문이다.
     * @param prompts 추천 질문. 보이는 차례대로다. {@code READY} 가 아니면 빈 목록
     * @param status {@code READY}, {@code GENERATING}, {@code NONE} 가운데 하나. {@code GENERATING} 이면
     * 화면이 잠시 뒤 다시 읽는다
     */
    public record StartersView(List<String> prompts, String status) {
        static StartersView from(StarterSuggestions suggestions) {
            return new StartersView(suggestions.prompts(), suggestions.status().name());
        }
    }

    /**
     * 고친 기억 기록의 고치기 전과 뒤의 본문이다. {@code comparable} 이 거짓이면 어느 한쪽 버전을 읽을 수 없어 두 본문이 빈 글이다.
     */
    public record MemoryCaptureChangesView(boolean comparable, String before, String after) {
        static MemoryCaptureChangesView from(MemoryCaptureChanges changes) {
            return new MemoryCaptureChangesView(changes.comparable(), changes.before(), changes.after());
        }
    }

    /**
     * 대화의 답 아래에 그릴 기억 기록 하나다(ADR-20261204 / memory-auto-save).
     * <p>{@code kind} 는 {@code CREATED}, {@code UPDATED}, {@code PROPOSED}, {@code ARCHIVED} 이고 {@code status} 는 항목의 지금 승인 상태다. 풀지
     * 못한 항목과 고친 기록({@code UPDATED})은 본문을 싣지 않는다. 고친 기록의 앞뒤 본문은 {@link MemoryCaptureChangesView} 가 따로 준다. {@code replacedTitles} 는 합치기에서 대신한(제안이면 대신할) 옛 기억 가운데 요청자가 지금 읽을 수 있는 것의
     * 제목이고 합치기가 아니면 빈 배열이다. {@code document} 는 개인 지식 문서의 기록이고, {@code archive} 는 그 항목이 보관(제안이면 보관 제안)이다.
     * {@code revision} 은 항목의 지금 버전 번호다. 카드의 고치기가 {@code expectedRevision} 으로 돌려보낸다. 지우기가
     * 확정되어 항목이 없으면 null 이다. {@code changeNote} 는 고친 기록에 비서가 쓴 바뀐 점 한 줄이고 없으면 null 이다.
     */
    public record MemoryCaptureView(
        Long id,
        Long memoryId,
        Long executionId,
        Long answerExecutionId,
        String kind,
        String status,
        String title,
        String content,
        boolean alwaysInject,
        Integer revision,
        boolean externalRead,
        Instant createdAt,
        List<String> replacedTitles,
        boolean document,
        boolean taskKnowledge,
        String documentKey,
        boolean archive,
        boolean undoable,
        String changeNote) {
        static MemoryCaptureView from(CapturedMemory captured, Long answerExecutionId) {
            var capture = captured.capture();
            var memory = captured.memory();
            if (MemoryCaptureKind.forgetting(capture.kind())) {
                return forgotten(captured, answerExecutionId);
            }
            return new MemoryCaptureView(
                capture.id(),
                memory.id(),
                capture.executionId(),
                answerExecutionId,
                capture.kind().name(),
                memory.status().name(),
                memory.title(),
                showsContent(capture.kind(), memory) ? memory.content() : "",
                memory.alwaysInject(),
                memory.revision(),
                capture.externalRead(),
                capture.createdAt(),
                captured.replacedTitles(),
                memory.entryType() == MemoryEntryType.DOCUMENT,
                MemoryCollection.TASK_KNOWLEDGE.equals(memory.collection()),
                memory.documentKey(),
                memory.retrieval() == MemoryRetrieval.ARCHIVE,
                captured.undoable(),
                captured.changeNote());
        }


        private static boolean showsContent(MemoryCaptureKind kind, Memory memory) {
            return kind != MemoryCaptureKind.UPDATED && memory.readable() && !MemoryCollection.TASK_KNOWLEDGE.equals(memory.collection());
        }


        /** 지우기 기록은 본문을 내지 않는다. 현재 전체 지우기 대기 줄의 제목과 key 는 그 지우기를 되돌릴 수 있는 기록 하나에만 낸다. */
        private static MemoryCaptureView forgotten(CapturedMemory captured, Long answerExecutionId) {
            var capture = captured.capture();
            var memory = captured.memory();
            boolean currentWhole = memory != null && memory.status() == MemoryStatus.FORGOTTEN
                && capture.kind() == MemoryCaptureKind.FORGOTTEN && capture.baseRevision() != null
                && memory.revision() == capture.baseRevision() + 1 && captured.undoable();
            boolean present = currentWhole || memory != null && memory.status() == MemoryStatus.ACCEPTED
                && capture.kind() == MemoryCaptureKind.FORGOTTEN_PART;
            return new MemoryCaptureView(
                capture.id(),
                capture.memoryId(),
                capture.executionId(),
                answerExecutionId,
                capture.kind().name(),
                memory == null ? MemoryStatus.FORGOTTEN.name() : memory.status().name(),
                present && memory.readable() ? memory.title() : "",
                "",
                false,
                present ? memory.revision() : null,
                capture.externalRead(),
                capture.createdAt(),
                List.of(),
                memory != null && memory.entryType() == MemoryEntryType.DOCUMENT,
                memory != null && MemoryCollection.TASK_KNOWLEDGE.equals(memory.collection()),
                present ? memory.documentKey() : null,
                false,
                present && captured.undoable(),
                null);
        }
    }

    /** 「기억을 떠올렸어요」 줄의 기억 단추 요청이다. 어느 답의 어느 기억인지와 누른 단추만 받는다. */
    public record MemoryUseReactionRequest(
        @NotNull Long executionId, @NotNull Long memoryId, @NotNull MemoryUseReaction reaction) {
    }
}
