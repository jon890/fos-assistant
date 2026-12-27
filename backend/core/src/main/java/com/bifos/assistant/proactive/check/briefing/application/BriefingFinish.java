package com.bifos.assistant.proactive.check.briefing.application;

import com.bifos.assistant.chat.turn.application.ConversationNotices;
import com.bifos.assistant.notification.application.NotificationService;
import com.bifos.assistant.notification.domain.NoticeBody;
import com.bifos.assistant.notification.domain.NotificationTarget;
import com.bifos.assistant.notification.domain.type.NotificationKind;
import com.bifos.assistant.notification.domain.type.NotificationTargetType;
import com.bifos.assistant.proactive.check.application.dto.BriefingContext.Held;
import com.bifos.assistant.proactive.check.domain.ProactiveCheck;
import com.bifos.assistant.proactive.check.domain.type.CheckOutcome;
import com.bifos.assistant.proactive.check.domain.type.CheckStatus;
import com.bifos.assistant.proactive.check.domain.type.CheckTrigger;
import com.bifos.assistant.proactive.check.infra.repository.ProactiveCheckRepository;
import java.util.List;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * 답을 남긴 아침 브리핑의 뒤를 정리한다(ADR-20261130 / morning-briefing). 규칙은 {@code docs/features/proactive/proactive/flow.md} 의 「아침 브리핑」
 * 이 갖는다.
 *
 * <p>처음 남긴 브리핑이면 끄는 길을 알리는 알림 줄을 하나 더 남기고 {@code MORNING_BRIEFING} 알림을 만든다. 본문은 모델이 답 끝에 쓴
 * 브리핑의 핵심 한 줄이고, 없으면 정한 글이다. 주인의 조용한 시간에 끝났으면 알림을 그 시간이 끝날 때까지 미뤄 그때 웹 푸시가 간다
 * (알림 스펙 DECISION25).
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
    private final TransactionTemplate transactions;


    /** 끝까지 돈 브리핑이 받은 미뤄 둔 살펴보기를 다음 브리핑이 다시 받지 않게 한다. 실패하거나 멈춘 브리핑의 것은 남겨 다음 날 다시 넣는다. */
    void received(ProactiveCheck check, List<Held> held) {
        if (check.status() == CheckStatus.SUCCEEDED && !held.isEmpty()) {
            transactions.executeWithoutResult(status -> checks.releaseHeld(held.stream().map(Held::checkId).toList()));
        }
    }


    /**
     * 줄을 적은 뒤 부른다. 답을 남기지 않은 브리핑은 아무것도 하지 않는다.
     *
     * @param summary 답 끝에서 뗀 알림용 요약 한 줄. 없으면 null 이고 정한 글을 쓴다
     */
    void answered(ProactiveCheck check, String summary) {
        if (check.trigger() != CheckTrigger.BRIEFING || check.outcome() != CheckOutcome.FINDINGS) {
            return;
        }
        boolean first = !checks.existsByUserIdAndTriggerAndOutcomeAndIdNot(
            check.userId(), CheckTrigger.BRIEFING, CheckOutcome.FINDINGS, check.id());
        if (first) {
            notices.post(check.conversationId(), FIRST_NOTICE);
        }
        NoticeBody body = summary == null ? NoticeBody.sentence(PUSH_BODY, PUSH_BODY_CASUAL) : NoticeBody.model(summary);
        notices.publicIdOf(check.conversationId()).ifPresent(publicId -> transactions.executeWithoutResult(
            status -> notifications.notifyAfterQuiet(
                check.userId(),
                NotificationKind.MORNING_BRIEFING,
                PUSH_TITLE,
                body,
                new NotificationTarget(NotificationTargetType.CONVERSATION, publicId),
                null)));
    }
}
