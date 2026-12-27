package com.bifos.assistant.followup.application;

import com.bifos.assistant.chat.turn.application.port.OpenFollowUps;
import com.bifos.assistant.followup.domain.FollowUp;
import com.bifos.assistant.followup.domain.type.FollowUpStatus;
import com.bifos.assistant.followup.infra.repository.FollowUpRepository;
import java.util.Collection;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

/** 자동으로 온 결과가 끝낼 수 있는 할 일 가운데 아직 챙기는 것과, 대화의 답이 시작한 것을 고른다(docs/features/proactive/attention/flow.md). */
@Component
@RequiredArgsConstructor
public class OpenFollowUpReads implements OpenFollowUps {

    private final FollowUpRepository followUps;
    private final FollowUpChatStarts chatStarts;


    @Override
    public Set<String> openAmong(Long userId, Collection<String> publicIds) {
        List<UUID> ids = publicIds.stream().map(UUID::fromString).toList();
        return ids.isEmpty() ? Set.of() : followUps.findByUserIdAndPublicIdIn(userId, ids).stream()
            .filter(row -> row.status() == FollowUpStatus.OPEN)
            .map(FollowUp::publicId).map(UUID::toString)
            .collect(Collectors.toUnmodifiableSet());
    }


    @Override
    public Set<String> startedInChat(Long userId, Long conversationId, Collection<Long> rootExecutionIds) {
        return chatStarts.startedBy(userId, conversationId, rootExecutionIds);
    }
}
