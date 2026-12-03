package com.bifos.assistant.subscription.application;

import com.bifos.assistant.people.application.port.UserPurgeParticipant;
import com.bifos.assistant.subscription.infra.ProviderCredentialRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/**
 * 사용자 정리 때 개인 구독 토큰 항목을 비운다(ADR-20261101 / user-purge, Claude 구독 스펙 REQ13).
 *
 * <p>사용자 줄이 지워지며 칸도 사라지지만, 정리가 사용자 줄 앞 단계에서 멈춰도 암호문이 남지 않게 먼저 비운다. 데이터 key 도 정리가 지우므로
 * 남은 백업의 암호문은 풀리지 않는다. profile 에 쓴 사본을 지우는 일은 profile 에 쓰는 반영이 들어올 때 여기 더한다.
 */
@Component
@RequiredArgsConstructor
@Transactional(propagation = Propagation.MANDATORY)
class ProviderCredentialUserPurge implements UserPurgeParticipant {

    private final ProviderCredentialRepository repository;


    @Override
    public void purgeUser(Long userId) {
        repository.storeJson(userId, null);
    }
}
