package com.bifos.assistant.admin.secret.application;

import com.bifos.assistant.admin.secret.application.dto.ServerSecretOverview;
import com.bifos.assistant.crypto.application.ServerSecretService;
import com.bifos.assistant.notification.application.VapidKeyService;
import com.bifos.assistant.shared.error.ApiException;
import com.bifos.assistant.shared.error.ErrorCode;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;

/**
 * 관리자 「서버 비밀값」 화면의 흐름을 잇는다(서버 비밀값 스펙 REQ1-REQ3).
 */
@Service
@RequiredArgsConstructor
public class ServerSecretAdminService {

    private final ServerSecretService store;
    private final VapidKeyService vapid;


    public ServerSecretOverview overview() {
        return new ServerSecretOverview(store.storeAvailable(), vapid.status());
    }


    /**
     * 웹 푸시 VAPID 키를 새로 만들고 모든 사용자의 등록 기기를 비운다(서버 비밀값 스펙 REQ6).
     *
     * @param subject 푸시 서비스가 연락할 곳. 비어 있으면 만드는 관리자의 이메일이다
     * @param expectedPublicKey 화면이 읽은 공개 키. 키가 없던 화면이면 null
     * @return 기기가 해제된 사용자 수
     */
    public int regenerateVapid(Long adminId, String adminEmail, String subject, String expectedPublicKey) {
        boolean noSubject = subject == null || subject.isBlank();
        if (noSubject && (adminEmail == null || adminEmail.isBlank())) {
            throw new ApiException(ErrorCode.VALIDATION_FAILED, "subject is required when the admin has no email");
        }
        String contact = noSubject ? "mailto:" + adminEmail : subject;
        return vapid.regenerate(adminId, contact, expectedPublicKey);
    }


    /** @return 기기가 해제된 사용자 수 */
    public int deleteVapid(Long adminId) {
        return vapid.delete(adminId);
    }
}
