package com.bifos.assistant.connector.action.application;

import com.bifos.assistant.shared.config.ServiceTimeProperties;
import com.bifos.assistant.chat.attachment.application.ChatContentMutationCoordinator;
import com.bifos.assistant.chat.purge.application.port.ConversationActionPurge;
import com.bifos.assistant.connector.action.domain.type.ActionStatus;
import com.bifos.assistant.connector.connection.domain.type.ToolRisk;
import com.bifos.assistant.connector.action.infra.ConnectorActionExecutionRepository;
import com.bifos.assistant.connector.action.infra.ConnectorActionRepository;
import java.time.Instant;
import java.util.List;
import java.util.Set;
import lombok.RequiredArgsConstructor;
import org.springframework.data.domain.PageRequest;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/** 감사 기록을 남기고 실행·복구·금융 한도 계산에 더 쓰지 않는 승인 본문만 지운다. */
@Component
@RequiredArgsConstructor
class ConnectorConversationActionPurge implements ConversationActionPurge {
    private static final Set<ActionStatus> OPEN = Set.of(ActionStatus.PENDING, ActionStatus.EXECUTING, ActionStatus.UNKNOWN,
        ActionStatus.WAITING);
    /** 금융 주문의 하루 합계가 본문을 읽으므로 서비스 시간대의 당일 성공 본문을 보존한다. */
    private static final Set<ToolRisk> SPENDING = Set.of(ToolRisk.FINANCIAL);
    private final ConnectorActionRepository actions;
    private final ConnectorActionExecutionRepository contents;
    private final ChatContentMutationCoordinator mutations;
    private final ServiceTimeProperties serviceTime;


    @Override
    @Transactional(propagation = Propagation.MANDATORY)
    public int eraseBodies(Long conversationId, Instant now) {
        mutations.requireParticipant(conversationId);
        List<Long> ids = actions.findErasableBodyIds(conversationId, OPEN, SPENDING, ActionStatus.SUCCEEDED, dayStart(now));
        if (ids.isEmpty()) {
            return 0;
        }
        int erased = actions.eraseBodiesOf(ids, now);
        contents.eraseBodiesOf(ids);
        return erased;
    }


    @Override
    @Transactional(readOnly = true)
    public List<Long> findPurgedCandidates(List<Long> skipped, int limit, Instant now) {
        return actions.findPurgedConversationsWithBodies(skipped, OPEN, SPENDING, ActionStatus.SUCCEEDED, dayStart(now),
            PageRequest.of(0, limit));
    }


    private Instant dayStart(Instant now) {
        return now.atZone(serviceTime.zone()).toLocalDate().atStartOfDay(serviceTime.zone()).toInstant();
    }
}
