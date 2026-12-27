package com.bifos.assistant.subscription.application.service;

import com.bifos.assistant.subscription.application.support.AgentCredentialLocks;
import com.bifos.assistant.agent.domain.Agent;
import com.bifos.assistant.agent.infra.AgentRepository;
import com.bifos.assistant.hermes.application.port.HermesModelProviderCredentialClient;
import com.bifos.assistant.user.application.port.UserPurgeParticipant;
import com.bifos.assistant.runtime.domain.type.RuntimeKind;
import com.bifos.assistant.subscription.domain.ProviderCredential;
import com.bifos.assistant.subscription.infra.repository.ProviderCredentialRepository;
import com.bifos.assistant.subscription.infra.ProviderCredentialsCodec;
import java.util.List;
import lombok.RequiredArgsConstructor;
import org.springframework.core.annotation.Order;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/**
 * 사용자 정리 때 개인 구독 토큰의 profile 사본을 지우고 토큰 칸을 비운다(ADR-20261101 / user-purge, Claude 구독 스펙 REQ13).
 *
 * <p>지울 선언은 저장된 항목에서 읽으므로 선언 목록을 읽지 못해도 지운다. 그 사용자가 주인인 지우지 않은 에이전트 모두에 지우기를 보낸 뒤 칸을
 * 비운다. 정리 트랜잭션 안에서 불리므로 에이전트 잠금은 기다리지 않고 시도만 하고, 잡은 잠금은 정리 트랜잭션이 끝날 때까지 쥔다. 그래서 칸을
 * 비우는 커밋 전에 맞추기 주기가 옛 항목을 읽고 다시 쓰지 못한다. 잠금을 잡지 못하거나 지우기가 실패하면 예외를 던져 정리가 다음
 * 차례에 다시 한다. 사용자 줄이 지워지며 칸도 사라지고, 데이터 key 도 정리가 지우므로 남은 백업의 암호문은 풀리지 않는다.
 */
@Component
@Order(70)
@RequiredArgsConstructor
@Transactional(propagation = Propagation.MANDATORY)
class ProviderCredentialUserPurge implements UserPurgeParticipant {

    private final ProviderCredentialRepository repository;
    private final AgentRepository agents;
    private final HermesModelProviderCredentialClient profiles;
    private final AgentCredentialLocks locks;


    @Override
    public void purgeUser(Long userId) {
        List<ProviderCredential> items = ProviderCredentialsCodec.decode(repository.findJson(userId).orElse(null)).items();
        if (!items.isEmpty()) {
            for (Agent agent : agents.findByOwnerUserIdAndDeletedAtIsNullOrderByIdAsc(userId)) {
                if (agent.runtime() != RuntimeKind.HERMES || agent.hermesProfile() == null) {
                    continue;
                }
                if (!locks.tryHoldUntilTransactionEnds(agent.id())) {
                    throw new IllegalStateException("agent credential lock is busy; purge retries later");
                }
                items.forEach(item -> profiles.deleteCredential(agent.hermesProfile(), item.provider()));
            }
        }
        repository.storeJson(userId, null);
    }
}
