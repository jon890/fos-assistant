package com.bifos.assistant.connector.action.application;

import com.bifos.assistant.browser.application.BrowserHumanHold;
import com.bifos.assistant.chat.turn.application.ConversationNotices;
import com.bifos.assistant.connector.action.application.dto.HandoffNotice;
import com.bifos.assistant.connector.action.domain.ActionHandoff;
import com.bifos.assistant.connector.action.domain.ConnectorAction;
import com.bifos.assistant.connector.action.domain.type.HandoffNeed;
import com.bifos.assistant.connector.action.infra.ConnectorActionRepository;
import com.bifos.assistant.notification.application.NotificationService;
import com.bifos.assistant.notification.domain.NotificationTarget;
import com.bifos.assistant.notification.domain.type.NotificationKind;
import com.bifos.assistant.notification.domain.type.NotificationTargetType;
import java.util.List;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.stereotype.Component;

/**
 * 대화의 승인 줄에 넘기기를 열고 알리는 일을 한곳에서 한다. 저장, 알림을 낼지와 그 본문, 알림이 데려갈 대화, 카드를 다시 읽게 하는 변경 사건을 모두 맡는다.
 * 플러그인, 로그인, 간편인증, 서비스 연결, 사람 몫 단계, 결제, 브라우저 넘겨받음이 모두 이것으로 연다. 부르는 쪽은 넘기기 종류와 탭, 알림 본문만 정한다.
 *
 * <p>알리지 않는 때는 여기서만 정한다.
 * <ul>
 * <li>대화가 없거나 지워진 줄. 눌러 갈 곳이 없다
 * <li>부르는 쪽이 알리지 않는다고 정한 넘기기({@link HandoffNotice#quiet()})
 * <li>사람이 그 대화의 패널에서 브라우저를 넘겨받아 생긴 넘기기. 보고 있는 대화의 카드라 알림은 소음이다(spec DECISION18). 결제 경로는
 * {@link HandoffNotice#evenWhenWatching()} 로 이 규칙을 끈다
 * <li>미뤘다가 내는 알림({@link #announceDeferred})이 이미 나간 넘기기({@link #announced}). 미룬 로그인 알림을 여러 길(다시 로그인 실패, 이어 가기
 * 실패, 기동 점검)이 낼 수 있어도 한 건만 남는다. 새로 연 넘기기에는 보지 않는다. 같은 승인 줄이 같은 시각에 넘기기를 바꿔 열면 앞 넘기기의 알림을 새
 * 넘기기의 것으로 세기 때문이다
 * </ul>
 *
 * <p>저장소, 알림, 변경 사건은 부르는 쪽의 트랜잭션 안에서 쓴다. 변경 사건은 커밋한 뒤에 나간다.
 */
@Component
@RequiredArgsConstructor
public class HandoffOpenings {

    private final ConnectorActionRepository actions;
    private final NotificationService notifications;
    private final ConversationNotices conversations;
    private final BrowserHumanHold holds;
    private final ApplicationEventPublisher events;


    /**
     * 아직 저장하지 않은 승인 줄에 넘기기를 열고 저장한 뒤 알린다. 공개 번호는 저장한 줄의 것이다.
     *
     * @return 저장한 그 줄
     */
    public ConnectorAction open(ConnectorAction action, ActionHandoff handoff, HandoffNotice notice) {
        action.handOff(handoff);
        actions.saveAndFlush(action);
        announce(action, notice);
        return action;
    }


    /**
     * 방금 넘기기를 적은 줄을 알리고 변경 사건을 낸다. 결과 판정이나 저장소 갱신이 넘기기를 적었을 때 쓴다. 알림 제목은 그 줄의 넘기기 종류가 정한다.
     */
    public void announce(ConnectorAction action, HandoffNotice notice) {
        if (!notice.silent() && action.conversationId() != null) {
            notify(action, notice);
        }
        new ConnectorActionSignals(events, notifications, conversations).publishAfterCommit(List.of(action));
    }


    /** 알림을 미뤘던 넘기기를 알리고 변경 사건을 낸다. 이 넘기기의 알림이 이미 나갔으면 다시 알리지 않고 변경 사건만 낸다. */
    public void announceDeferred(ConnectorAction action, HandoffNotice notice) {
        if (!notice.silent() && action.conversationId() != null && !announced(action)) {
            notify(action, notice);
        }
        new ConnectorActionSignals(events, notifications, conversations).publishAfterCommit(List.of(action));
    }


    /**
     * 열린 넘기기를 다시 알린다. 이미 알렸어도 한 건을 더 낸다. 접혔던 로그인 카드가 사람이 할 단계로 다시 펼쳐질 때마다 쓴다(in-chat-login 설계 「PR11 접힌 줄과
     * 서버 단계」 의 포트, 스펙 DECISION106). 부르는 쪽의 트랜잭션 안에서 쓴다.
     */
    public void renotify(ConnectorAction action, HandoffNotice notice) {
        if (!notice.silent() && action.conversationId() != null && action.handoff() != null && action.handoff().closedAt() == null) {
            notify(action, notice);
        }
    }


    private void notify(ConnectorAction action, HandoffNotice notice) {
        HandoffNeed need = action.handoff().need();
        conversations.publicIdOf(action.conversationId())
            .filter(conversation -> notice.notifyWatching() || !watchingHold(action.userId(), need, conversation))
            .ifPresent(conversation -> notifications.notify(action.userId(), NotificationKind.HANDOFF_REQUESTED, need.title(),
                notice.body(), new NotificationTarget(NotificationTargetType.CONVERSATION, conversation), action.publicId()));
    }


    /** 이 넘기기를 연 뒤의 알림이 이미 있는가(읽었어도). 같은 승인 줄이 여러 번 멈추므로 그 넘기기를 연 시각보다 앞선 알림은 세지 않는다. */
    public boolean announced(ConnectorAction action) {
        return notifications.notifiedSince(action.userId(), NotificationKind.HANDOFF_REQUESTED, action.publicId(), action.handoff().at());
    }


    /** 사람이 그 대화의 패널에서 브라우저를 넘겨받아 생긴 넘기기인가. 다른 대화나 「내 브라우저」 에서 넘겨받았으면 알린다. */
    private boolean watchingHold(Long userId, HandoffNeed need, UUID conversation) {
        return need == HandoffNeed.HUMAN_BROWSER && holds.heldFrom(userId).filter(conversation.toString()::equals).isPresent();
    }
}
