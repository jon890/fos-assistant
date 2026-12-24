package com.bifos.assistant.connector.payment.application;

import com.bifos.assistant.chat.nextturn.application.port.RoomCards;
import com.bifos.assistant.connector.action.domain.type.ActionStatus;
import com.bifos.assistant.connector.action.infra.ConnectorActionRepository;
import com.bifos.assistant.connector.handoff.infra.ConnectorHandoffRepository;
import java.time.Instant;
import java.util.EnumSet;
import java.util.Set;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * 플러그인 쪽에서 사용자를 기다리는 카드다. 닫지 않은 넘기기(로그인, 연결, 결제 등), 끝나지 않은 승인, 끝나지 않은 결제 묶음을 본다. 결제 카드를 닫은 뒤의 내역
 * 확인과 할 일로 내린 결제도 서버가 같은 대화에서 이어 가므로 묶음의 상태까지 본다. 넘기기는 카드를 띄운 시각, 승인과 결제는 줄을 만든
 * 시각으로 지금 session 의 것인지 가린다. 셋을 모두 읽을 수 있는 맨 위 하위 기능이 결제라 여기에 둔다.
 */
@Service
@RequiredArgsConstructor
public class ConnectorRoomCards implements RoomCards {

    /** 결과가 아직 나오지 않은 승인 줄의 상태다. */
    private static final Set<ActionStatus> UNFINISHED = EnumSet.of(ActionStatus.PENDING, ActionStatus.EXECUTING, ActionStatus.WAITING);

    private final ConnectorHandoffRepository handoffs;
    private final ConnectorActionRepository actions;
    private final PaymentFlows payments;


    @Override
    @Transactional(readOnly = true)
    public boolean anyOpen(Long userId, Long conversationId, Instant since) {
        return handoffs.findOpen(conversationId, userId).stream().anyMatch(card -> !card.handoff().at().isBefore(since))
            || UNFINISHED.stream()
                .flatMap(status -> actions.findByConversationIdAndUserIdAndStatusOrderByIdAsc(conversationId, userId, status).stream())
                .anyMatch(approval -> !approval.createdAt().isBefore(since))
            || payments.roots(userId, conversationId).stream()
                .anyMatch(root -> !root.first().createdAt().isBefore(since) && !root.flow().phase().ended());
    }
}
