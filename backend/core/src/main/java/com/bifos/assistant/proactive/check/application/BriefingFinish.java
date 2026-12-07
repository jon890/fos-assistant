package com.bifos.assistant.proactive.check.application;

import com.bifos.assistant.notification.domain.NoticeBody;
import com.bifos.assistant.chat.turn.application.ConversationNotices;
import com.bifos.assistant.notification.application.NotificationService;
import com.bifos.assistant.notification.domain.NotificationTarget;
import com.bifos.assistant.notification.domain.type.NotificationKind;
import com.bifos.assistant.notification.domain.type.NotificationTargetType;
import com.bifos.assistant.proactive.check.application.port.CheckNotificationPolicy;
import com.bifos.assistant.proactive.check.domain.ProactiveCheck;
import com.bifos.assistant.proactive.check.domain.type.CheckOutcome;
import com.bifos.assistant.proactive.check.domain.type.CheckTrigger;
import com.bifos.assistant.proactive.check.infra.ProactiveCheckRepository;
import java.time.Clock;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * 답을 남긴 아침 브리핑의 뒤를 정리한다(ADR-20261130 / morning-briefing). 규칙은 {@code docs/features/proactive/proactive/README.md} 의 「아침 브리핑」
 * 이 갖는다.
 *
 * <p>처음 남긴 브리핑이면 끄는 길을 알리는 알림 줄을 하나 더 남기고, 조용한 시간 밖이면 정한 글의 {@code MORNING_BRIEFING} 알림을
 * 만든다. 웹 푸시는 그 알림이 커밋된 뒤 간다. 모델이 쓴 글을 알림에 넣지 않는다. 잠금 화면에 메일 내용이 보이지 않게 하려는 것이다.
 */
@Component
@RequiredArgsConstructor
class BriefingFinish {

    static final String FIRST_NOTICE = "아침 브리핑은 설정의 「아침 브리핑」 에서 시각을 바꾸거나 끌 수 있어요";
    static final String PUSH_TITLE = "아침 브리핑";
    static final String PUSH_BODY = "오늘 아침 브리핑이 도착했어요";
    static final String PUSH_BODY_CASUAL = "오늘 아침 브리핑 왔어";

    private final ProactiveCheckRepository checks;
    private final ConversationNotices notices;
    private final NotificationService notifications;
    private final CheckNotificationPolicy policy;
    private final TransactionTemplate transactions;
    private final Clock clock;


    /** 줄을 적은 뒤 부른다. 답을 남기지 않은 브리핑은 아무것도 하지 않는다. */
    void answered(ProactiveCheck check) {
        if (check.trigger() != CheckTrigger.BRIEFING || check.outcome() != CheckOutcome.FINDINGS) {
            return;
        }
        boolean first = !checks.existsByUserIdAndTriggerAndOutcomeAndIdNot(
            check.userId(), CheckTrigger.BRIEFING, CheckOutcome.FINDINGS, check.id());
        if (first) {
            notices.post(check.conversationId(), FIRST_NOTICE);
        }
        if (!policy.briefingPushAllowed(check.userId(), clock.instant())) {
            return;
        }
        notices.publicIdOf(check.conversationId()).ifPresent(publicId -> transactions.executeWithoutResult(
            status -> notifications.notify(
                check.userId(),
                NotificationKind.MORNING_BRIEFING,
                PUSH_TITLE,
                NoticeBody.sentence(PUSH_BODY, PUSH_BODY_CASUAL),
                new NotificationTarget(NotificationTargetType.CONVERSATION, publicId))));
    }
}
