package com.bifos.assistant.orchestration.subtask.application.service;

import com.bifos.assistant.orchestration.subtask.domain.DelegatedSubtask;
import com.bifos.assistant.orchestration.subtask.domain.type.PurchaseScope;
import com.bifos.assistant.orchestration.subtask.infra.repository.DelegatedSubtaskRepository;
import java.util.Collection;
import java.util.HashSet;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.stream.Collectors;
import java.util.stream.Stream;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** 맡긴 일과 그 일을 맡긴 사용자의 글을 저장한 번호로 잇는다. 글의 뜻은 보지 않는다. */
@Service
@RequiredArgsConstructor
@Transactional(readOnly = true)
public class DelegatedRequests {
    private final DelegatedSubtaskRepository subtasks;


    /** 그 일을 맡긴 글의 번호다. 구매로 등록했으면 그 구매를 부탁한 글이고, 스킬로 맡겼으면 맡긴 글이다. 답 안에서 맡긴 그 밖의 일이면 비어 있다. */
    public Optional<Long> messageOf(Long userId, Long subtaskId) {
        return subtasks.findById(subtaskId).filter(row -> userId.equals(row.userId()))
            .flatMap(row -> messagesOf(row).findFirst());
    }


    /**
     * 그 글들 가운데 다른 구매나 스킬을 맡긴 글의 번호다. 그 글의 말은 그 일에 한 것이라 {@code subtaskId} 의 일에 쓰지 않는다. 조회만 맡긴 글은 사는 일이 아니라 넣지 않는다.
     *
     * @param subtaskId 말을 볼 하위 작업. 하위 작업이 아니면 null 이다
     */
    public Set<Long> startingOtherWork(Long userId, Long conversationId, Long subtaskId, Collection<Long> messageIds) {
        if (messageIds.isEmpty()) {
            return Set.of();
        }
        Set<Long> others = subtasks.findRequestedBy(userId, conversationId, messageIds).stream()
            .filter(row -> !Objects.equals(row.id(), subtaskId) && row.purchaseScope() != PurchaseScope.LOOKUP)
            .flatMap(DelegatedRequests::messagesOf).filter(messageIds::contains).collect(Collectors.toCollection(HashSet::new));
        if (subtaskId != null) {
            messageOf(userId, subtaskId).ifPresent(others::remove);
        }
        return others;
    }


    /** 그 글로 맡긴 일의 하위 작업 번호다. 한 글로 여러 단계를 맡겼으면 그 단계를 모두 준다. */
    public List<Long> startedBy(Long userId, Long conversationId, Long messageId) {
        return subtasks.findRequestedBy(userId, conversationId, List.of(messageId)).stream().map(DelegatedSubtask::workId).distinct()
            .flatMap(workId -> subtasks.findByWorkIdOrderBySeqAsc(workId).stream()).map(DelegatedSubtask::id).toList();
    }


    private static Stream<Long> messagesOf(DelegatedSubtask row) {
        return Stream.of(row.purchaseQuestionId(), row.questionMessageId()).filter(Objects::nonNull);
    }
}
