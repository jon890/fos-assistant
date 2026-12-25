package com.bifos.assistant.user;

import static org.assertj.core.api.Assertions.assertThat;

import com.bifos.assistant.testsupport.BackendIntegrationTest;
import com.bifos.assistant.user.application.port.UserPurgeParticipant;
import java.util.List;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.aop.support.AopUtils;
import org.springframework.beans.factory.annotation.Autowired;

/** 개인 데이터 단계에 참여하는 기능과 그 순서를 지킨다(ADR-20261101 / user-purge). */
@BackendIntegrationTest
class UserPurgeParticipantsTest {

    @Autowired
    List<UserPurgeParticipant> participants;


    /** 하나가 빠지면 그 기능의 표가 조용히 남고, 순서가 바뀌면 중간에 실패했을 때 외부에 남는 것이 달라진다. */
    @Test
    @DisplayName("개인 데이터는 기억, 할 일, 알림, 점검, 커넥터, 상품 카드, 구독, 예약 작업, 브라우저, 작업 기록 순서로 지운다")
    void purgesPersonalDataInFixedOrder() {
        assertThat(participants).extracting(participant -> AopUtils.getTargetClass(participant).getSimpleName())
            .containsExactly(
                "MemoryUserPurge",
                "FollowUpUserPurge",
                "NotificationUserPurge",
                "ProactiveUserPurge",
                "ConnectorUserPurge",
                "ProductOfferPurge",
                "ProviderCredentialUserPurge",
                "TaskUserPurge",
                "UserBrowserPurge",
                "WorkLogResults");
    }
}
