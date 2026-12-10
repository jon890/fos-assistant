package com.bifos.assistant.connector.handoff.application;

import com.bifos.assistant.browser.login.application.LoginFollows;
import com.bifos.assistant.connector.action.application.dto.ConnectorActionChanged;
import com.bifos.assistant.connector.action.domain.ConnectorAction;
import com.bifos.assistant.connector.action.domain.type.HandoffNeed;
import com.bifos.assistant.connector.action.domain.type.HandoffOutcome;
import com.bifos.assistant.connector.handoff.infra.ConnectorHandoffRepository;
import com.bifos.assistant.shared.concurrent.BackgroundTasks;
import java.util.List;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Component;

/**
 * 로그인 카드가 닫히면 그 카드를 따라가던 로그인 넘기기를 정리한다(docs/features/browser/in-chat-login/design.md 의 「같은 로그인을 기다리는 다른 하위
 * 작업」).
 *
 * <p>앞 카드가 「다 했어요」 로 닫혔으면 로그인이 끝난 것이므로 따라가던 넘기기도 같은 끝으로 닫는다. 그 닫기가 낸 사건을
 * {@link ConnectorSubtaskResumeListener} 가 받아 기다리던 하위 작업을 다시 실행한다. 앞 카드를 그만뒀거나 다른 까닭으로 닫혔으면 따라가기만 푼다. 그
 * 넘기기는 보통 로그인 카드가 되어 사람이 그 카드에서 로그인하거나 그만둔다.
 */
@Slf4j
@Component
@RequiredArgsConstructor
class LoginFollowerClose {

    private final LoginFollows follows;
    private final ConnectorHandoffRepository actions;
    private final ConnectorHandoffs handoffs;
    private final BackgroundTasks tasks;


    @EventListener
    public void onChanged(ConnectorActionChanged event) {
        try {
            if (!follows.leads(event.actionId())) {
                return;
            }
            ConnectorAction leader = actions.findByPublicId(event.actionId()).orElse(null);
            if (leader == null || leader.handoff() == null || leader.handoff().closedAt() == null) {
                return;
            }
            List<UUID> followers = follows.release(event.actionId());
            if (leader.handoff().outcome() != HandoffOutcome.DONE || followers.isEmpty()) {
                return;
            }
            // 사건은 앞 카드를 닫은 트랜잭션의 커밋 콜백에서 온다. 그 자리의 끝난 트랜잭션에 참여하면 닫기가 저장되지 않으므로 새 스레드에서 한다
            tasks.start("login-follower-close", () -> followers.forEach(this::close));
        } catch (RuntimeException ex) {
            log.warn("따라가던 로그인 넘기기를 정리하지 못했다 actionId={}", event.actionId(), ex);
        }
    }


    private void close(UUID follower) {
        try {
            actions.findByPublicId(follower)
                .filter(action -> action.handoff() != null && action.handoff().need() == HandoffNeed.LOGIN && action.handoff().closedAt() == null)
                .ifPresent(action -> handoffs.close(action, false, HandoffOutcome.DONE));
        } catch (RuntimeException ex) {
            log.warn("따라가던 로그인 넘기기를 닫지 못했다 actionId={}", follower, ex);
        }
    }
}
