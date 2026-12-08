package com.bifos.assistant.subscription.application;

import com.bifos.assistant.hermes.application.dto.ModelProviderDeclaration;
import com.bifos.assistant.notification.application.NotificationService;
import com.bifos.assistant.notification.domain.NoticeBody;
import com.bifos.assistant.notification.domain.NotificationTarget;
import com.bifos.assistant.notification.domain.type.NotificationKind;
import com.bifos.assistant.notification.domain.type.NotificationTargetType;
import com.bifos.assistant.shared.domain.type.UserRole;
import com.bifos.assistant.user.domain.AppUser;
import com.bifos.assistant.user.infra.AppUserRepository;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

/** 개인 구독 provider 를 부르지 못한 것을 토큰 주인 그룹의 관리자에게 알린다(Claude 구독 설계 「실패 분류」 의 {@code UNAVAILABLE}). */
@Component
@RequiredArgsConstructor
class ProviderCredentialNotices {

    private final AppUserRepository users;
    private final NotificationService notifications;


    /**
     * 같은 선언의 알림이 읽지 않은 채 있는 관리자에게는 더하지 않는다. 서비스 이름은 선언에서 온다.
     *
     * @return 그 그룹의 관리자 모두에게 읽지 않은 알림이 있으면 참. 관리자가 없으면 거짓이다
     */
    @Transactional
    public boolean unavailable(Long ownerUserId, ModelProviderDeclaration declaration) {
        AppUser owner = users.findById(ownerUserId).orElse(null);
        if (owner == null) {
            return false;
        }
        UUID source = UUID.nameUUIDFromBytes(("model-provider:" + declaration.id()).getBytes(StandardCharsets.UTF_8));
        String title = declaration.providerLabel() + "을 지금 쓸 수 없어요";
        NoticeBody body = NoticeBody.sentence("Hermes 의 provider 플러그인과 실행 파일을 확인해 주세요.", "Hermes 의 provider 플러그인과 실행 파일을 확인해 줘.");
        List<AppUser> admins = users.findByGroupIdAndRole(owner.groupId(), UserRole.ADMIN);
        for (AppUser admin : admins) {
            notifications.notifyUnlessUnread(
                admin.id(), NotificationKind.SUBSCRIPTION_UNAVAILABLE, title, body,
                new NotificationTarget(NotificationTargetType.ADMIN_MODELS, null), source);
        }
        return !admins.isEmpty();
    }
}
