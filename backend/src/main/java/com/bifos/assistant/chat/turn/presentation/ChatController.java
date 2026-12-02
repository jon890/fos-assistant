package com.bifos.assistant.chat.turn.presentation;

import com.bifos.assistant.chat.conversation.application.dto.MessageCursor;
import com.bifos.assistant.chat.turn.application.dto.NativeResultView;
import com.bifos.assistant.chat.delivery.application.AutoTurnNoticeStatuses;
import com.bifos.assistant.agent.application.AgentService;
import com.bifos.assistant.agent.domain.Agent;
import com.bifos.assistant.chat.turn.application.dto.SteerView;
import com.bifos.assistant.chat.turn.application.dto.ActivitySummary;
import com.bifos.assistant.chat.turn.application.ChatService;
import com.bifos.assistant.chat.turn.application.dto.DelegationLine;
import com.bifos.assistant.chat.turn.application.dto.MentionMarks;
import com.bifos.assistant.chat.turn.application.dto.ChatTurn;
import com.bifos.assistant.chat.conversation.application.ConversationAccess;
import com.bifos.assistant.chat.conversation.application.ConversationEntry;
import com.bifos.assistant.chat.conversation.application.dto.ConversationPage;
import com.bifos.assistant.chat.conversation.application.port.ConversationTaskLabels;
import com.bifos.assistant.chat.modelchoice.application.dto.ModelTierOptions;
import com.bifos.assistant.chat.modelchoice.application.ModelTierService;
import com.bifos.assistant.chat.conversation.application.SourceReadSummaries;
import com.bifos.assistant.chat.conversation.application.dto.SourceReadSummary;
import com.bifos.assistant.chat.delivery.application.dto.DeliveryState;
import com.bifos.assistant.chat.conversation.application.dto.TaskLabel;
import com.bifos.assistant.chat.artifact.application.ArtifactPutFiles;
import com.bifos.assistant.chat.artifact.application.GeneratedImageService;
import com.bifos.assistant.chat.artifact.application.dto.GeneratedImageDetail;
import com.bifos.assistant.chat.artifact.application.dto.PutFileDetail;
import com.bifos.assistant.chat.artifact.domain.ChatArtifact;
import com.bifos.assistant.chat.artifact.domain.MediaPathMask;
import com.bifos.assistant.chat.attachment.domain.ChatAttachment;
import com.bifos.assistant.chat.conversation.domain.ChatMessage;
import com.bifos.assistant.chat.conversation.domain.Conversation;
import com.bifos.assistant.chat.conversation.domain.type.MessageRole;
import com.bifos.assistant.chat.turn.presentation.ChatDtos.ArtifactView;
import com.bifos.assistant.chat.turn.application.dto.RoomNoticeLink;
import com.bifos.assistant.notification.application.NotificationService;
import com.bifos.assistant.chat.turn.presentation.ChatDtos.AttachmentView;
import com.bifos.assistant.chat.turn.presentation.ChatDtos.ChooseModelTierRequest;
import com.bifos.assistant.chat.turn.presentation.ChatDtos.ConversationPageView;
import com.bifos.assistant.chat.turn.presentation.ChatDtos.ConversationRefView;
import com.bifos.assistant.chat.turn.presentation.ChatDtos.ConversationView;
import com.bifos.assistant.chat.turn.presentation.ChatDtos.DeliveryView;
import com.bifos.assistant.chat.turn.presentation.ChatDtos.MessageView;
import com.bifos.assistant.chat.turn.presentation.ChatDtos.RenameConversationRequest;
import com.bifos.assistant.chat.turn.presentation.ChatDtos.RunningTurnView;
import com.bifos.assistant.chat.turn.presentation.ChatDtos.SendMessageRequest;
import com.bifos.assistant.chat.turn.presentation.ChatDtos.SendMessageResponse;
import com.bifos.assistant.chat.turn.presentation.ChatDtos.StartConversationRequest;
import com.bifos.assistant.chat.turn.presentation.ChatDtos.StartConversationResponse;
import com.bifos.assistant.chat.turn.presentation.ChatDtos.StopResponse;
import com.bifos.assistant.chat.turn.presentation.ChatDtos.UpdateGroupModelTiersRequest;
import com.bifos.assistant.shared.error.ApiException;
import com.bifos.assistant.shared.error.ErrorCode;
import com.bifos.assistant.shared.auth.CurrentUser;
import com.bifos.assistant.shared.auth.CurrentUserProvider;
import com.bifos.assistant.usage.execution.domain.type.ExecutionStatus;
import com.bifos.assistant.user.application.UserDisplayNameService;
import jakarta.validation.Valid;
import java.util.Collection;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.function.Predicate;
import java.util.stream.Collectors;
import java.util.stream.Stream;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

@RestController
@RequestMapping("/api/v1/chat")
public class ChatController {

    private final ChatService chat;
    private final CurrentUserProvider currentUser;
    private final UserDisplayNameService userNames;
    private final AgentService agents;
    private final ConversationAccess access;
    private final ChatEventStreams streams;
    private final ModelTierService modelTiers;
    private final List<ConversationTaskLabels> taskLabels;
    private final SourceReadSummaries sourceReads;
    private final AutoTurnNoticeStatuses noticeStatuses;
    private final GeneratedImageService generatedImages;
    private final ArtifactPutFiles putFiles;
    private final ConversationEntry entry;
    private final NotificationService notifications;


    @Autowired
    public ChatController(
        ChatService chat,
        CurrentUserProvider currentUser,
        UserDisplayNameService userNames,
        AgentService agents,
        ConversationAccess access,
        ChatEventStreams streams,
        ModelTierService modelTiers,
        List<ConversationTaskLabels> taskLabels,
        SourceReadSummaries sourceReads,
        AutoTurnNoticeStatuses noticeStatuses,
        GeneratedImageService generatedImages,
        ArtifactPutFiles putFiles,
        ConversationEntry entry,
        NotificationService notifications) {
        this.chat = chat;
        this.currentUser = currentUser;
        this.userNames = userNames;
        this.agents = agents;
        this.access = access;
        this.streams = streams;
        this.modelTiers = modelTiers;
        this.taskLabels = taskLabels;
        this.sourceReads = sourceReads;
        this.noticeStatuses = noticeStatuses;
        this.generatedImages = generatedImages;
        this.putFiles = putFiles;
        this.entry = entry;
        this.notifications = notifications;
    }


    @PostMapping("/messages")
    public SendMessageResponse send(@Valid @RequestBody SendMessageRequest request) {
        CurrentUser user = currentUser.require();
        // 답장은 흐르는 보내기만 받는다. 화면은 흐르는 보내기만 쓰고, 받지 않는 칸을 조용히 버리지 않는다(스펙 chat-reference).
        if (request.reply() != null) {
            throw new ApiException(ErrorCode.VALIDATION_FAILED, "a reply is sent through the stream");
        }
        ChatTurn turn = chat.send(
            user,
            numberOf(user, request.conversationId()),
            request.text(),
            request.agentCode(),
            request.attachmentIds(),
            request.delegateTo());
        return new SendMessageResponse(
            turn.conversationPublicId(), turn.executionId(), MediaPathMask.strip(turn.assistantText()));
    }


    @PostMapping("/executions/{executionId}/stop")
    @ResponseStatus(HttpStatus.ACCEPTED)
    public StopResponse stop(@PathVariable Long executionId) {
        chat.stop(currentUser.require(), executionId);
        return new StopResponse("stopping");
    }


    @PostMapping(path = "/messages/stream", produces = MediaType.TEXT_EVENT_STREAM_VALUE)
    public SseEmitter stream(@Valid @RequestBody SendMessageRequest request) {
        CurrentUser user = currentUser.require();
        // 스트림 안에서 바꿔야 없는 대화가 지금처럼 SSE error 사건으로 알려진다.
        // 도구의 명령 원문과 내부 값은 보내기 직전에 보는 사람에 맞춰 뺀다. 근거는 ADR-038 과 ADR-063 에 있다.
        return streams.open(send -> chat.stream(
            user,
            numberOf(user, request.conversationId()),
            request.text(),
            request.agentCode(),
            request.attachmentIds(),
            request.delegateTo(),
            request.replyPick(),
            event -> event.forViewer(user).ifPresent(send)));
    }


    @PostMapping(
        path = "/conversations/{conversationId}/regenerate/stream",
        produces = MediaType.TEXT_EVENT_STREAM_VALUE)
    public SseEmitter regenerate(@PathVariable UUID conversationId) {
        CurrentUser user = currentUser.require();
        // SSE 를 열기 전에 확인해야 남의 대화에 200 스트림 오류가 아닌 404를 돌려준다.
        Long id = access.requireOwnId(user, conversationId);
        // 비서가 아닌 대화는 읽기 전용이다(스펙 REQ5). ChatService 가 파일 길이 상한에 닿아 여기서 막는다.
        entry.requireWritable(user, id);
        return streams.open(
            send -> chat.regenerate(user, id, event -> event.forViewer(user).ifPresent(send)));
    }


    /** 저장된 결과만 다시 읽어 그 전달 묶음을 부모 에이전트에 다시 넘긴다(ADR-075). 사건은 요청한 창에만 간다. */
    @PostMapping(
        path = "/conversations/{conversationId}/deliveries/{deliveryId}/retry/stream",
        produces = MediaType.TEXT_EVENT_STREAM_VALUE)
    public SseEmitter retryDelivery(@PathVariable UUID conversationId, @PathVariable Long deliveryId) {
        CurrentUser user = currentUser.require();
        // SSE 를 열기 전에 확인해야 남의 대화에 200 스트림 오류가 아닌 404를 돌려준다.
        Long id = access.requireOwnId(user, conversationId);
        entry.requireWritable(user, id);
        return streams.open(send -> chat.retryDelivery(
            user, id, deliveryId, event -> event.forViewer(user).ifPresent(send)));
    }


    /** 본문의 공개 식별자를 서비스가 받는 대화 번호로 바꾼다. 비어 있으면 새 대화다. */
    private Long numberOf(CurrentUser user, UUID publicId) {
        return publicId == null ? null : access.requireOwnId(user, publicId);
    }


    /** 빈 대화 만들기는 새 대화 대신 요청자의 기본 대화를 돌려준다(single-chat-ui spec REQ1). 본문의 에이전트 코드는 읽지 않는다. */
    @PostMapping("/conversations")
    public StartConversationResponse start(@RequestBody StartConversationRequest request) {
        return new StartConversationResponse(chat.openRoom(currentUser.require()).publicId());
    }


    /** 대화 목록을 최근에 바뀐 것부터 한 쪽 돌려준다. 다음 쪽은 {@code nextCursor} 를 {@code cursor} 로 넘겨 읽는다. */
    @GetMapping("/conversations")
    public ConversationPageView conversations(
        @RequestParam(required = false) String cursor, @RequestParam(defaultValue = "30") int limit) {
        CurrentUser user = currentUser.require();
        ConversationPage page = chat.conversationsOf(user, cursor, limit);
        Predicate<Conversation> writable = entry.writableFor(user);
        // 목록은 에이전트와 작업 이름을 줄마다 읽지 않고 한 번에 읽는다. 행이 없는 줄은 그 칸만 비운다.
        Map<Long, Agent> byId = agents.byIds(page.items().stream().map(Conversation::agentId).toList());
        Map<Long, TaskLabel> labels = labelsOf(page.items().stream()
            .map(Conversation::taskId)
            .filter(Objects::nonNull)
            .distinct()
            .toList());
        return new ConversationPageView(
            page.items().stream()
                .map(conversation -> ConversationView.of(
                    conversation,
                    byId.get(conversation.agentId()),
                    conversation.taskId() == null ? null : labels.get(conversation.taskId()),
                    writable.test(conversation)))
                .toList(),
            page.nextCursor());
    }


    /** 대화 한 줄을 읽는다. 목록의 첫 쪽에 없는 오래된 대화를 열 때 쓴다. */
    @GetMapping("/conversations/{conversationId}")
    public ConversationView conversation(@PathVariable UUID conversationId) {
        Conversation found = chat.conversationOf(currentUser.require(), conversationId);
        return viewOf(found);
    }


    @PatchMapping("/conversations/{conversationId}")
    public ConversationView rename(
        @PathVariable UUID conversationId, @Valid @RequestBody RenameConversationRequest request) {
        CurrentUser user = currentUser.require();
        Conversation renamed = chat.rename(user, access.requireOwnId(user, conversationId));
        return viewOf(renamed);
    }


    @GetMapping("/model-tiers")
    public ModelTierOptions modelTiers(@RequestParam String agentCode) {
        CurrentUser user = currentUser.require();
        return modelTiers.optionsFor(user, agents.requireStartable(user, agentCode));
    }


    @PutMapping("/model-tiers/group")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void updateGroupModelTiers(@Valid @RequestBody UpdateGroupModelTiersRequest request) {
        CurrentUser user = currentUser.require();
        modelTiers.saveGroup(
            user,
            request.tiers().stream()
                .map(tier -> new ModelTierOptions.Tier(
                    tier.tier(), null, tier.provider(), tier.model(), tier.reasoningEffort()))
                .toList(),
            request.defaultTier());
    }


    /** 대화가 고른 칸을 저장하고, 그 칸을 요청자의 다음 새 대화에도 남긴다. 바뀐 대화 한 줄을 돌려준다. */
    @PutMapping("/conversations/{conversationId}/model-tier")
    public ConversationView chooseModelTier(
        @PathVariable UUID conversationId, @Valid @RequestBody ChooseModelTierRequest request) {
        CurrentUser user = currentUser.require();
        Conversation chosen = chat.chooseModelTier(user, access.requireOwnId(user, conversationId), request.mode(), request.tier());
        return viewOf(chosen);
    }


    @DeleteMapping("/conversations/{conversationId}")
    public ResponseEntity<Void> delete(@PathVariable UUID conversationId) {
        CurrentUser user = currentUser.require();
        chat.delete(user, access.requireOwnId(user, conversationId));
        return ResponseEntity.noContent().build();
    }


    /**
     * 옛 주소의 대화 번호로 공개 식별자를 찾는다.
     *
     * <p>옛 링크를 새 주소로 넘겨 주는 데만 쓴다. 주인이 아니거나 지운 대화면 다른 경로와 같은 응답이다.
     */
    @GetMapping("/conversations/by-number/{number}")
    public ConversationRefView byNumber(@PathVariable Long number) {
        return new ConversationRefView(
            access.requireOwn(currentUser.require(), number).publicId());
    }


    /** 대화 한 줄의 에이전트와 작업 이름을 읽어 줄을 만든다. */
    private ConversationView viewOf(Conversation conversation) {
        Long taskId = conversation.taskId();
        TaskLabel label = taskId == null ? null : labelsOf(List.of(taskId)).get(taskId);
        return ConversationView.of(
            conversation,
            agents.findById(conversation.agentId()).orElse(null),
            label,
            entry.writable(currentUser.require(), conversation));
    }


    /** 작업 번호마다 이름이다. 구현이 없으면 비어 있다. */
    private Map<Long, TaskLabel> labelsOf(Collection<Long> taskIds) {
        if (taskIds.isEmpty()) {
            return Map.of();
        }
        Map<Long, TaskLabel> labels = new HashMap<>();
        taskLabels.forEach(source -> labels.putAll(source.labelsOf(taskIds)));
        return labels;
    }


    /**
     * 대화에 지금 도는 turn 이 있는지 알려 준다. 같은 대화를 연 다른 창이 주기적으로 부른다.
     *
     * <p>주인 확인을 먼저 해 남의 대화에 도는 turn 이 있는지 새지 않게 한다.
     */
    @GetMapping("/conversations/{conversationId}/running")
    public RunningTurnView running(@PathVariable UUID conversationId) {
        CurrentUser user = currentUser.require();
        return RunningTurnView.from(chat.running(user, access.requireOwnId(user, conversationId)));
    }


    @GetMapping("/conversations/{conversationId}/messages")
    public List<MessageView> messages(@PathVariable UUID conversationId) {
        CurrentUser user = currentUser.require();
        Long number = access.requireOwnId(user, conversationId);
        String senderName = userNames.find(user.id());
        List<ChatMessage> history = chat.history(user, number, MessageCursor.ALL).messages();
        Set<Long> withChildren = chat.executionIdsHavingChildren(history);
        Map<Long, String> switched = chat.switchedLabels(user, history);
        Map<Long, ActivitySummary> activity = chat.activitySummaries(history);
        Map<Long, ExecutionStatus> statuses = chat.statuses(history);
        Map<Long, List<ChatAttachment>> attached = chat.attachmentsByMessage(user, number);
        Map<Long, List<ChatArtifact>> produced = chat.artifactsByMessage(history);
        Map<Long, GeneratedImageDetail> images = generatedImages.details(user.id(), number, produced.values());
        Map<Long, List<PutFileDetail>> put = putFiles.byMessage(history.stream().map(ChatMessage::id).toList());
        Map<Long, DeliveryState> deliveries = chat.deliveryStates(number);
        Map<Long, SourceReadSummary> sourceReadByMessage = sourceReads.of(history);
        Map<Long, List<DelegationLine>> delegations = chat.delegationsByAnswer(history);
        Map<Long, List<DelegationLine>> deliveredResults = chat.deliveredResults(user, number);
        MentionMarks mentions = chat.mentionMarks(user, number);
        Map<Long, String> nativeStatuses = noticeStatuses.byNotice(number);
        Map<Long, ChatMessage> byId = history.stream().collect(Collectors.toMap(ChatMessage::id, it -> it));
        Map<Long, RoomNoticeLink> links = noticeLinks(user, history);
        return history.stream()
            .map(it -> new MessageView(
                it.id(),
                it.role().name(),
                // 답에 남은 Hermes 쪽 그림 경로는 내보낼 때 가린다. 사용자가 쓴 글은 그대로 둔다.
                it.role() == MessageRole.ASSISTANT ? MediaPathMask.strip(it.content()) : it.content(),
                it.senderUserId() == null ? null : senderName,
                it.executionId(),
                // 사용자 메시지는 실행 번호가 없다. 빈 번호로 묶음을 묻지 않는다.
                it.executionId() != null && withChildren.contains(it.executionId()),
                it.executionId() == null ? null : switched.get(it.executionId()),
                it.replacesMessageId(),
                it.createdAt(),
                attached.getOrDefault(it.id(), List.of()).stream()
                    .map(AttachmentView::from)
                    .toList(),
                Stream.concat(
                    produced.getOrDefault(it.id(), List.of()).stream()
                        .map(artifact -> ArtifactView.from(artifact, images.get(artifact.id()))),
                    put.getOrDefault(it.id(), List.of()).stream().map(ArtifactView::from))
                    .toList(),
                it.executionId() == null ? null : activity.get(it.executionId()),
                it.executionId() == null || statuses.get(it.executionId()) == null
                    ? null
                    : statuses.get(it.executionId()).name(),
                deliveryOf(it, deliveries),
                it.role() == MessageRole.ASSISTANT ? sourceReadByMessage.get(it.id()) : null,
                it.role() == MessageRole.ASSISTANT && it.executionId() != null
                    ? delegations.getOrDefault(it.executionId(), List.of())
                    : List.of(),
                it.role() == MessageRole.SYSTEM ? deliveredResults.getOrDefault(it.id(), List.of()) : List.of(),
                it.role() == MessageRole.ASSISTANT && it.executionId() != null
                    ? mentions.answers().get(it.executionId())
                    : null,
                it.role() == MessageRole.USER ? mentions.questions().get(it.id()) : null,
                SteerView.of(it),
                it.role() == MessageRole.SYSTEM ? NativeResultView.of(nativeStatuses.get(it.id())) : null,
                ReplyViews.of(it, byId, attached, produced),
                // 알림이 보관 기간으로 지워져도 알림 줄임은 남긴다. 화면이 끼어든 줄로 알아보고 링크만 그리지 않는다
                it.notificationId() == null ? null : links.getOrDefault(it.notificationId(), RoomNoticeLink.GONE)))
            .toList();
    }


    /** 알림 줄마다 그 알림의 종류와 갈 곳이다. 알림이 보관 기간으로 지워졌거나 남의 것이면 빠져 글만 보인다. */
    private Map<Long, RoomNoticeLink> noticeLinks(CurrentUser user, List<ChatMessage> history) {
        Set<Long> ids = history.stream().map(ChatMessage::notificationId).filter(Objects::nonNull).collect(Collectors.toSet());
        Map<Long, RoomNoticeLink> links = new HashMap<>();
        notifications.byIds(ids).values().stream()
            .filter(notification -> notification.userId().equals(user.id()))
            .forEach(notification -> links.put(notification.id(), RoomNoticeLink.of(notification)));
        return links;
    }


    /** 알림 줄이 아니거나 그 줄을 마지막 알림 줄로 가진 묶음이 없으면 null 이다. */
    private static DeliveryView deliveryOf(ChatMessage message, Map<Long, DeliveryState> deliveries) {
        if (message.role() != MessageRole.SYSTEM) {
            return null;
        }
        DeliveryState state = deliveries.get(message.id());
        return state == null
            ? null
            : new DeliveryView(state.deliveryId(), state.status().name());
    }
}
