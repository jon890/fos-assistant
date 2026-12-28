package com.bifos.assistant.chat.turn.presentation;

import com.bifos.assistant.chat.artifact.application.ArtifactPutFiles;
import com.bifos.assistant.chat.artifact.application.GeneratedImageService;
import com.bifos.assistant.chat.artifact.application.dto.GeneratedImageDetail;
import com.bifos.assistant.chat.artifact.application.dto.PutFileDetail;
import com.bifos.assistant.chat.artifact.domain.entity.ChatArtifact;
import com.bifos.assistant.chat.artifact.domain.MediaPathMask;
import com.bifos.assistant.chat.attachment.domain.ChatAttachment;
import com.bifos.assistant.chat.conversation.application.MessagePages;
import com.bifos.assistant.chat.conversation.application.SourceReadSummaries;
import com.bifos.assistant.chat.conversation.application.dto.SourceReadSummary;
import com.bifos.assistant.chat.conversation.domain.ChatMessage;
import com.bifos.assistant.chat.conversation.domain.ReplyRef;
import com.bifos.assistant.chat.conversation.domain.type.MessageRole;
import com.bifos.assistant.chat.delivery.application.AutoTurnNoticeStatuses;
import com.bifos.assistant.chat.delivery.application.ResultDeliveryRecorder;
import com.bifos.assistant.chat.delivery.application.dto.DeliveryState;
import com.bifos.assistant.chat.turn.application.ChatService;
import com.bifos.assistant.chat.turn.application.dto.ActivitySummary;
import com.bifos.assistant.chat.turn.application.dto.DelegationLine;
import com.bifos.assistant.chat.turn.application.dto.MentionMarks;
import com.bifos.assistant.chat.turn.application.dto.NativeResultView;
import com.bifos.assistant.chat.turn.application.dto.RoomNoticeLink;
import com.bifos.assistant.chat.turn.application.dto.SteerView;
import com.bifos.assistant.chat.turn.application.port.ScheduledRunIds;
import com.bifos.assistant.chat.turn.presentation.ChatDtos.ArtifactView;
import com.bifos.assistant.chat.turn.presentation.ChatDtos.AttachmentView;
import com.bifos.assistant.chat.turn.presentation.ChatDtos.DeliveryView;
import com.bifos.assistant.chat.turn.presentation.ChatDtos.MessageView;
import com.bifos.assistant.notification.application.NotificationService;
import com.bifos.assistant.shared.auth.CurrentUser;
import com.bifos.assistant.usage.execution.domain.type.ExecutionStatus;
import com.bifos.assistant.user.application.UserDisplayNameService;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;
import java.util.stream.Stream;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

/**
 * 대화 기록의 줄을 화면이 받는 메시지 응답으로 만든다. 옛 전체 조회와 나눠 받는 조회가 함께 쓴다(chat-paging 설계 「책임과 경계」).
 *
 * <p>부가 정보(작업 과정 요약, 맡긴 일, 첨부, 결과물, 전달 상태, 위임 결과, 맡김 표시, 자동 turn 알림 상태)는 받은 줄로만 묻는다. 그래서 기록을
 * 더 쌓아도 요청한 범위 밖 줄의 부가 정보까지 읽지 않는다(스펙 REQ7). 모든 줄을 넘기면 옛 조회와 같은 결과다.
 */
@Component
@RequiredArgsConstructor
public class MessageHistoryViews {

    private final ChatService chat;
    private final UserDisplayNameService userNames;
    private final SourceReadSummaries sourceReads;
    private final AutoTurnNoticeStatuses noticeStatuses;
    private final GeneratedImageService generatedImages;
    private final ArtifactPutFiles putFiles;
    private final NotificationService notifications;
    private final ResultDeliveryRecorder deliveries;
    private final MessagePages pages;
    private final ScheduledRunIds scheduledRuns;


    /**
     * 받은 줄의 응답이다. 줄 순서를 그대로 둔다.
     *
     * @param conversationId 주인인 것을 이미 확인한 대화의 번호
     */
    public List<MessageView> of(CurrentUser user, Long conversationId, List<ChatMessage> history) {
        Lookups found = lookups(user, conversationId, history);
        return history.stream().map(it -> viewOf(it, found)).toList();
    }


    private Lookups lookups(CurrentUser user, Long conversationId, List<ChatMessage> history) {
        Map<Long, ChatMessage> byId = new HashMap<>();
        history.forEach(it -> byId.put(it.id(), it));
        List<ChatMessage> originals = originalsOutside(conversationId, history, byId);
        originals.forEach(it -> byId.put(it.id(), it));
        List<ChatMessage> withOriginals = Stream.concat(history.stream(), originals.stream()).toList();
        List<Long> noticeIds = history.stream().filter(it -> it.role() == MessageRole.SYSTEM).map(ChatMessage::id).toList();
        Set<Long> withChildren = chat.executionIdsHavingChildren(history);
        Map<Long, String> switched = chat.switchedLabels(user, history);
        Map<Long, ActivitySummary> activity = chat.activitySummaries(history);
        Map<Long, ExecutionStatus> statuses = chat.statuses(history);
        Map<Long, List<ChatAttachment>> attached = chat.attachmentsByMessage(user, conversationId, withOriginals.stream().map(ChatMessage::id).toList());
        Map<Long, List<ChatArtifact>> produced = chat.artifactsByMessage(withOriginals);
        Map<Long, GeneratedImageDetail> images = generatedImages.details(user.id(), conversationId, produced.values());
        Map<Long, List<PutFileDetail>> put = putFiles.byMessage(history.stream().map(ChatMessage::id).toList());
        Map<Long, DeliveryState> deliveryStates = deliveries.statesByNotice(conversationId, noticeIds);
        Map<Long, DeliveryState> answerStates = answerStates(conversationId, history);
        Map<Long, SourceReadSummary> sourceReadByMessage = sourceReads.of(history);
        Map<Long, List<DelegationLine>> delegations = chat.delegationsByAnswer(history);
        Map<Long, List<DelegationLine>> deliveredResults = chat.deliveredResults(user, conversationId, noticeIds);
        MentionMarks mentions = chat.mentionMarks(user, conversationId, history);
        Map<Long, String> nativeStatuses = noticeStatuses.byNotice(conversationId, noticeIds);
        Map<Long, RoomNoticeLink> links = noticeLinks(user, history);
        Map<Long, UUID> taskRuns = scheduledRuns.byExecution(user.id(), history.stream().filter(it -> it.role() == MessageRole.ASSISTANT)
            .map(ChatMessage::executionId).filter(Objects::nonNull).distinct().toList());
        return new Lookups(userNames.find(user.id()), byId, withChildren, switched, activity, statuses, attached, produced, images, put, deliveryStates, answerStates, sourceReadByMessage, delegations, deliveredResults, mentions, nativeStatuses, links, taskRuns, chat.appliedSkillNames(conversationId, history));
    }


    private static MessageView viewOf(ChatMessage it, Lookups found) {
        return new MessageView(
            it.id(),
            it.role().name(),
            // 답에 남은 Hermes 쪽 그림 경로는 내보낼 때 가린다. 사용자가 쓴 글은 그대로 둔다.
            it.role() == MessageRole.ASSISTANT ? MediaPathMask.strip(it.content()) : it.content(),
            it.senderUserId() == null ? null : found.senderName(),
            it.executionId(),
            // 사용자 메시지는 실행 번호가 없다. 빈 번호로 묶음을 묻지 않는다.
            it.executionId() != null && found.withChildren().contains(it.executionId()),
            it.executionId() == null ? null : found.switched().get(it.executionId()),
            it.replacesMessageId(),
            it.createdAt(),
            found.attached().getOrDefault(it.id(), List.of()).stream()
                .map(AttachmentView::from)
                .toList(),
            Stream.concat(
                found.produced().getOrDefault(it.id(), List.of()).stream()
                    .map(artifact -> ArtifactView.from(artifact, found.images().get(artifact.id()))),
                found.put().getOrDefault(it.id(), List.of()).stream().map(ArtifactView::from))
                .toList(),
            it.executionId() == null ? null : found.activity().get(it.executionId()),
            it.executionId() == null || found.statuses().get(it.executionId()) == null
                ? null
                : found.statuses().get(it.executionId()).name(),
            deliveryOf(it, found),
            it.role() == MessageRole.ASSISTANT ? found.sourceReadByMessage().get(it.id()) : null,
            it.role() == MessageRole.ASSISTANT && it.executionId() != null
                ? found.delegations().getOrDefault(it.executionId(), List.of())
                : List.of(),
            it.role() == MessageRole.SYSTEM ? found.deliveredResults().getOrDefault(it.id(), List.of()) : List.of(),
            it.role() == MessageRole.ASSISTANT && it.executionId() != null
                ? found.mentions().answers().get(it.executionId())
                : null,
            it.role() == MessageRole.USER ? found.mentions().questions().get(it.id()) : null,
            SteerView.of(it),
            it.role() == MessageRole.SYSTEM ? NativeResultView.of(found.nativeStatuses().get(it.id())) : null,
            ReplyViews.of(it, found.byId(), found.attached(), found.produced()),
            // 알림이 보관 기간으로 지워져도 알림 줄임은 남긴다. 화면이 끼어든 줄로 알아보고 링크만 그리지 않는다
            it.notificationId() == null ? null : found.links().getOrDefault(it.notificationId(), RoomNoticeLink.GONE),
            it.sentParts() == null || it.sentParts().byServer() ? null : it.sentParts().parts(),
            it.continuesMessageId(),
            it.role() == MessageRole.ASSISTANT && it.executionId() != null ? found.taskRuns().get(it.executionId()) : null,
            found.appliedSkillNames().get(it.id()));
    }


    /** 받은 줄의 부가 정보다. 줄마다 한 번에 읽은 것이다. */
    private record Lookups(
        String senderName,
        Map<Long, ChatMessage> byId,
        Set<Long> withChildren,
        Map<Long, String> switched,
        Map<Long, ActivitySummary> activity,
        Map<Long, ExecutionStatus> statuses,
        Map<Long, List<ChatAttachment>> attached,
        Map<Long, List<ChatArtifact>> produced,
        Map<Long, GeneratedImageDetail> images,
        Map<Long, List<PutFileDetail>> put,
        Map<Long, DeliveryState> deliveryStates,
        Map<Long, DeliveryState> answerStates,
        Map<Long, SourceReadSummary> sourceReadByMessage,
        Map<Long, List<DelegationLine>> delegations,
        Map<Long, List<DelegationLine>> deliveredResults,
        MentionMarks mentions,
        Map<Long, String> nativeStatuses,
        Map<Long, RoomNoticeLink> links,
        Map<Long, UUID> taskRuns,
        Map<Long, String> appliedSkillNames) {
    }


    /** 답장 원문이 받은 줄 밖에 있으면 같은 대화에서 번호로 따로 읽는다. 상자만 만들고 원문 줄은 응답에 넣지 않는다(설계 「답장 상자의 원문」). */
    private List<ChatMessage> originalsOutside(Long conversationId, List<ChatMessage> history, Map<Long, ChatMessage> byId) {
        return pages.byIds(conversationId, history.stream()
            .map(ChatMessage::reply)
            .filter(Objects::nonNull)
            .map(ReplyRef::messageId)
            .filter(id -> !byId.containsKey(id))
            .distinct()
            .toList());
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


    /**
     * 결과 답 메시지 번호마다 그 답의 실행을 마지막 시도로 가진 알림 줄 없는 묶음의 번호와 상태다. 한 실행의 답이 여럿이면 마지막 답에만 둔다. 단추가
     * 한 묶음에 하나이게 한다.
     */
    private Map<Long, DeliveryState> answerStates(Long conversationId, List<ChatMessage> history) {
        Map<Long, Long> lastAnswer = new HashMap<>();
        history.stream()
            .filter(it -> it.role() == MessageRole.ASSISTANT && it.executionId() != null)
            .forEach(it -> lastAnswer.merge(it.executionId(), it.id(), Math::max));
        Map<Long, DeliveryState> byMessage = new HashMap<>();
        deliveries.statesByExecution(conversationId, lastAnswer.keySet())
            .forEach((executionId, state) -> byMessage.put(lastAnswer.get(executionId), state));
        return byMessage;
    }


    /**
     * 다시 전달 단추를 그릴 묶음이다. 알림 줄은 그 줄을 마지막 알림 줄로 가진 묶음, 결과 답은 {@link #answerStates} 다
     * (단추 자리는 {@link com.bifos.assistant.chat.delivery.application.ResultDeliveryReads} 가 설명한다). 없으면 null 이다.
     */
    private static DeliveryView deliveryOf(ChatMessage message, Lookups found) {
        DeliveryState state = switch (message.role()) {
            case SYSTEM -> found.deliveryStates().get(message.id());
            case ASSISTANT -> found.answerStates().get(message.id());
            default -> null;
        };
        return state == null
            ? null
            : new DeliveryView(state.deliveryId(), state.status().name());
    }
}
