package com.bifos.assistant.subscription.application.service;

import com.bifos.assistant.subscription.application.support.ProviderCredentialStore;
import com.bifos.assistant.chat.modelchoice.application.ModelSettingStore;
import com.bifos.assistant.chat.modelchoice.application.dto.ModelSetting;
import com.bifos.assistant.hermes.application.dto.ModelProviderDeclaration;
import com.bifos.assistant.model.provider.application.ModelProviderDeclarations;
import com.bifos.assistant.notification.domain.NoticeBody;
import com.bifos.assistant.subscription.domain.ProviderCredential;
import com.bifos.assistant.subscription.domain.type.CredentialState;
import com.bifos.assistant.subscription.infra.repository.ProviderCredentialRepository;
import com.bifos.assistant.user.domain.AppUser;
import com.bifos.assistant.user.infra.AppUserRepository;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/**
 * 개인 구독 토큰이 끝나기 전에 주인에게 미리 알린다(Claude 구독 스펙 REQ9, 설계 「토큰 보관」 의 {@code expiryNoticeAt}).
 *
 * <p>넣은 날로부터 선언의 {@code lifetimeDays - noticeBeforeDays} 일이 지난 「입력됨」 항목에 알림 하나를 남기고 보낸 시각을 적는다. 관리자가
 * 그 범주를 끈 그룹과 거절됨 항목, 수명이나 미리 알림이 없는 선언은 건너뛴다. 거절됨은 이미 다시 넣으라는 알림을 받았다. 선언을 읽지 못했으면 아무것도 하지 않는다.
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class ProviderCredentialExpiryNotice {

    private final ProviderCredentialRepository credentialRows;
    private final ProviderCredentialStore store;
    private final ModelProviderDeclarations declarations;
    private final ModelSettingStore settings;
    private final AppUserRepository users;
    private final CredentialOwnerNotices ownerNotices;
    private final Clock clock;


    /** 하루 한 번 돈다. 검사에서는 {@code -} 로 끄고 {@link #checkAll} 을 직접 부른다. */
    @Scheduled(cron = "${assistant.subscription.expiry-cron}", zone = "${assistant.service-time.zone}")
    public void runScheduled() {
        checkAll();
    }


    /** 토큰 항목이 있는 사용자를 모두 본다. 한 사용자의 실패가 나머지를 멈추지 않는다. */
    public void checkAll() {
        if (declarations.current().isEmpty()) {
            return;
        }
        Instant now = clock.instant();
        for (Long userId : credentialRows.findUserIdsWithCredentials()) {
            try {
                check(userId, now);
            } catch (RuntimeException ex) {
                log.warn("개인 구독 토큰의 만료 미리 알림을 확인하지 못했다 user={} kind={}", userId, ex.getClass().getSimpleName());
            }
        }
    }


    private void check(Long userId, Instant now) {
        Optional<AppUser> user = users.findById(userId);
        if (user.isEmpty()) {
            return;
        }
        ModelSetting setting = settings.read();
        List<ProviderCredential> items = store.read(userId).items();
        for (ProviderCredential item : items) {
            Optional<ModelProviderDeclaration> declaration = declarations.find(item.provider());
            if (declaration.isEmpty() || !due(item, declaration.get(), setting, now)) {
                continue;
            }
            ModelProviderDeclaration.Credential credential = declaration.get().credential();
            String title = declaration.get().providerLabel() + " 토큰이 곧 끝나요";
            String label = declaration.get().providerLabel() + " 토큰이 " + credential.noticeBeforeDays();
            NoticeBody body = NoticeBody.sentence(label + "일 뒤 끝나요. 자기 PC 에서 새로 만들어 넣어 주세요.", label + "일 뒤 끝나. 자기 PC 에서 새로 만들어 넣어 줘.");
            if (store.markExpiryNoticed(userId, item.provider(), item.revision(), ownerNotices.expiring(title, body))) {
                log.info("개인 구독 토큰의 만료 미리 알림을 남겼다 user={} provider={}", userId, item.provider());
            }
        }
    }


    private static boolean due(ProviderCredential item, ModelProviderDeclaration declaration, ModelSetting setting, Instant now) {
        ModelSetting.PersonalCategory category = setting.personal().get(declaration.id());
        ModelProviderDeclaration.Credential credential = declaration.credential();
        if (item.state() != CredentialState.ACTIVE || item.expiryNoticeAt() != null || credential == null
            || credential.lifetimeDays() == null || credential.noticeBeforeDays() == null
            || category == null || !category.enabled()) {
            return false;
        }
        Instant noticeFrom = item.expiresAt(credential.lifetimeDays()).minus(Duration.ofDays(credential.noticeBeforeDays()));
        return !now.isBefore(noticeFrom);
    }
}
