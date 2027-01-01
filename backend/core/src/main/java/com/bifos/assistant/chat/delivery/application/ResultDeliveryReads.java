package com.bifos.assistant.chat.delivery.application;

import com.bifos.assistant.chat.conversation.infra.ChatMessageRepository;
import com.bifos.assistant.chat.delivery.application.dto.DeliveryItemRef;
import com.bifos.assistant.chat.delivery.application.dto.DeliveryState;
import com.bifos.assistant.chat.delivery.application.dto.UnattachedDelivery;
import com.bifos.assistant.chat.delivery.domain.ResultDelivery;
import com.bifos.assistant.chat.delivery.domain.type.DeliveryStatus;
import com.bifos.assistant.chat.delivery.infra.repository.ResultDeliveryRepository;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * 결과 전달 묶음을 읽는 자리다. 쓰기는 {@link ResultDeliveryRecorder} 가 갖는다.
 *
 * <p>주인 확인은 부르는 쪽이 마친 대화 번호로 부른다.
 *
 * <p>다시 전달 단추의 자리는 묶음마다 하나다. 마지막 시도에 알림 줄이 있으면 그 줄, 없고 마지막 시도 실행의 결과 답이 있으면 그 답, 둘 다
 * 없으면 실패한 때의 마지막 메시지 아래, 그 메시지도 없으면 대화 끝이다. 일의 결과 답 묶음({@code work_id} 가 있다)은 세 자리 모두에서 빼고 일 카드가 갖는다(docs/features/agent/multi-task-card/design.md
 * 의 「일 하나의 결과 답」).
 */
@Service
@RequiredArgsConstructor
public class ResultDeliveryReads {

    private final ResultDeliveryRepository deliveries;
    private final ChatMessageRepository messages;


    /**
     * 그 대화의 일 번호마다 그 일의 결과 답 묶음이다. 한 일에 묶음이 여럿이면 가장 늦게 만든 것이다. 카드가 결과 답의 상태와 다시 전달에 쓴다.
     */
    @Transactional(readOnly = true)
    public Map<Long, ResultDelivery> byWork(Long conversationId) {
        Map<Long, ResultDelivery> byWork = new HashMap<>();
        deliveries.findByConversationIdAndWorkIdIsNotNullOrderByIdAsc(conversationId)
            .forEach(delivery -> byWork.put(delivery.workId(), delivery));
        return byWork;
    }


    /** 실패한 일 카드가 이동할 수 있는 결과 답의 실행 번호만 모아서 확인한다. */
    @Transactional(readOnly = true)
    public Set<Long> ownedAnswers(Long userId, Long conversationId, List<Long> executionIds) {
        return executionIds.isEmpty() ? Set.of()
            : Set.copyOf(messages.findOwnedAssistantExecutionIdsAmong(userId, conversationId, executionIds));
    }


    /**
     * 알림 줄도 결과 답도 없어 단추를 그릴 자리가 없는 {@code FAILED}, {@code STOPPED} 묶음이다. 결과 답 turn 이 실패하면 답 메시지가
     * 저장되지 않아 이리로 온다. 카드 응답이 실패한 자리와 함께 내고 화면이 다시 전달 단추로 그린다. 번호순이고 일 묶음은 뺀다.
     */
    @Transactional(readOnly = true)
    public List<UnattachedDelivery> unattachedRetryable(Long conversationId) {
        List<ResultDelivery> found = deliveries
            .findByConversationIdAndStatusInAndLastAttemptNoticeMessageIdIsNullOrderByIdAsc(
                conversationId, List.of(DeliveryStatus.FAILED, DeliveryStatus.STOPPED))
            .stream()
            .filter(delivery -> delivery.workId() == null)
            .toList();
        List<Long> executionIds = found.stream().map(ResultDelivery::lastAttemptExecutionId).filter(Objects::nonNull).distinct().toList();
        Set<Long> answered = executionIds.isEmpty()
            ? Set.of()
            : new HashSet<>(messages.findAssistantExecutionIdsAmong(conversationId, executionIds));
        List<UnattachedDelivery> unattached = new ArrayList<>();
        found.stream()
            .filter(delivery -> delivery.lastAttemptExecutionId() == null || !answered.contains(delivery.lastAttemptExecutionId()))
            .forEach(delivery -> unattached.add(new UnattachedDelivery(delivery.id(), delivery.status(), delivery.updatedAt())));
        return unattached;
    }


    /** 그 실행이 전한 묶음에 든 결과들이다. 다시 전달하기 전의 실패한 시도도 본다. 결과를 전하는 실행이 아니면 비어 있다. */
    @Transactional(readOnly = true)
    public List<DeliveryItemRef> itemsDeliveredBy(Long conversationId, Long executionId) {
        List<ResultDelivery> last = deliveries.findByConversationIdAndLastAttemptExecutionIdIn(conversationId, List.of(executionId));
        List<ResultDelivery> found = !last.isEmpty() ? last
            : deliveries.findByConversationIdAndAttemptCountGreaterThan(conversationId, 1).stream()
                .filter(delivery -> delivery.attemptedBefore(executionId)).toList();
        return found.stream()
            .flatMap(delivery -> ResultDeliveryRecorder.itemsOf(delivery).stream())
            .toList();
    }


    /** 그 실행이 마지막으로 전하려 한 일의 번호다. 일반 결과 답과 일반 대화에는 일 번호가 없다. */
    @Transactional(readOnly = true)
    public Optional<Long> workOfAttempt(Long executionId) {
        return deliveries.findByLastAttemptExecutionIdAndWorkIdIsNotNull(executionId).map(ResultDelivery::workId);
    }


    /** 알림 줄과 상관없이 그 대화의 모든 묶음이 전한 위임 결과의 실행 번호다. 배포 확인이 맡긴 답의 도구 응답으로 전한 결과를 가른다. */
    @Transactional(readOnly = true)
    public Set<Long> delegationResults(Long conversationId) {
        Set<Long> results = new HashSet<>();
        deliveries.findByConversationId(conversationId)
            .forEach(delivery -> results.addAll(ResultDeliveryRecorder.delegationExecutionIds(delivery)));
        return results;
    }


    /** 알림 줄과 상관없이 그 대화의 모든 묶음의 번호와 상태다. 배포 확인이 위임 결과가 전해졌는지 본다. */
    @Transactional(readOnly = true)
    public List<DeliveryState> states(Long conversationId) {
        return deliveries.findByConversationId(conversationId).stream()
            .map(delivery -> new DeliveryState(delivery.id(), delivery.status()))
            .toList();
    }
}
