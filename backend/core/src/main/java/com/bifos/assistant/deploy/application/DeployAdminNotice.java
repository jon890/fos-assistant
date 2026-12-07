package com.bifos.assistant.deploy.application;

import com.bifos.assistant.notification.domain.NoticeBody;
import com.bifos.assistant.notification.application.NotificationService;
import com.bifos.assistant.notification.domain.type.NotificationKind;
import com.bifos.assistant.shared.domain.type.UserRole;
import com.bifos.assistant.user.application.port.SignInRevocation;
import com.bifos.assistant.user.domain.AppUser;
import com.bifos.assistant.user.infra.AppUserRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

/** 배포가 받지 않기를 풀지 않아 서버가 푼 것을 모든 그룹의 관리자에게 알린다(스펙 REQ7). 볼 화면이 없어 갈 곳은 두지 않는다. */
@Component
@RequiredArgsConstructor
class DeployAdminNotice {
    static final String TITLE = "배포가 끝나지 않았어요";
    static final String BODY = "배포가 새 요청을 다시 받도록 풀지 않아 서버가 풀었어요. 배포 기록을 확인해 주세요.";
    static final String BODY_CASUAL = "배포가 새 요청을 다시 받도록 풀지 않아 서버가 풀었어. 배포 기록을 확인해 줘.";

    private final AppUserRepository users;
    private final SignInRevocation access;
    private final NotificationService notifications;


    @Transactional
    public void notReleased() {
        for (AppUser admin : users.findByRole(UserRole.ADMIN)) {
            if (!access.revoked(admin.email())) {
                notifications.notify(admin.id(), NotificationKind.DEPLOY_NOT_RELEASED, TITLE, NoticeBody.sentence(BODY, BODY_CASUAL), null);
            }
        }
    }
}
