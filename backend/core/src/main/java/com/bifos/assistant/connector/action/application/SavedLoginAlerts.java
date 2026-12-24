package com.bifos.assistant.connector.action.application;

import com.bifos.assistant.browser.login.application.dto.Relogin;
import com.bifos.assistant.browser.login.application.LoginSiteDisplays;
import com.bifos.assistant.browser.login.domain.LoginSites;
import com.bifos.assistant.browser.login.domain.type.ReloginOutcome;
import com.bifos.assistant.notification.application.NotificationService;
import com.bifos.assistant.notification.domain.NoticeBody;
import com.bifos.assistant.notification.domain.NotificationTarget;
import com.bifos.assistant.notification.domain.type.NotificationKind;
import com.bifos.assistant.notification.domain.type.NotificationTargetType;
import java.nio.charset.StandardCharsets;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * 저장한 로그인을 꺼내려는 것을 막았을 때 주인에게 알린다(docs/features/browser/in-chat-login/design.md 의 「PR3 꺼내기 전 확인」, 설계 DECISION13).
 * 알림의 원인 번호는 사용자와 사이트로 정해, 같은 사이트의 읽지 않은 알림이 있으면 더하지 않는다. 플러그인 넘기기와 에이전트 도구가 함께 쓴다.
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class SavedLoginAlerts {

    private final NotificationService notifications;
    private final TransactionTemplate transactions;
    private final LoginSiteDisplays displays;


    /** 알려야 하는 막음이면 알린다. 던지지 않는다. */
    public void blocked(Long userId, Relogin result) {
        if (result.outcome() != ReloginOutcome.BLOCKED || !result.alert() || result.site().isEmpty()) {
            return;
        }
        UUID source = UUID.nameUUIDFromBytes(("saved-login:" + userId + ":" + result.site()).getBytes(StandardCharsets.UTF_8));
        try {
            transactions.executeWithoutResult(status -> notifications.notifyUnlessUnread(userId, NotificationKind.SAVED_LOGIN_BLOCKED,
                "저장한 " + spoken(userId, result.site()) + " 로그인을 쓰려는 것을 막았어요", NoticeBody.sentence("「외부 서비스 연결」의 「저장한 로그인」에서 기록을 확인해 주세요.",
                    "「외부 서비스 연결」의 「저장한 로그인」에서 기록을 확인해 줘."),
                new NotificationTarget(NotificationTargetType.SAVED_LOGINS, null), source));
        } catch (RuntimeException ex) {
            log.warn("saved login block alert failed kind={}", ex.getClass().getSimpleName());
        }
    }


    private String spoken(Long userId, String site) {
        String named = displays.name(userId, site);
        return LoginSites.withAddress(named == null || named.isBlank() ? LoginSites.name(site) : named, site);
    }
}
