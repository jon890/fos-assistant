package com.bifos.assistant.agent.application;

import com.bifos.assistant.agent.application.port.AgentRunningExecutions;
import com.bifos.assistant.agent.domain.Agent;
import com.bifos.assistant.hermes.application.port.HermesProfileRunGate;
import com.bifos.assistant.shared.error.ApiException;
import com.bifos.assistant.shared.error.ErrorCode;
import java.util.List;
import java.util.concurrent.atomic.AtomicBoolean;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

/**
 * 실행 공간 주인 키가 바뀐 에이전트의 실행 공간 도구를 새 공간으로 옮긴다(ADR-20261203 / open-tool-tiers).
 */
@Component
@Slf4j
@RequiredArgsConstructor
public class AgentSandboxRelocation {

    private final AgentDefaultToolsets defaultToolsets;
    private final HermesProfileRunGate runGate;
    private final AgentRunningExecutions runningExecutions;


    /**
     * 주인이나 공개 범위가 바뀌어 실행 공간 주인 키({@link Agent#sandboxOwner()})가 달라진 에이전트의 실행 공간 도구를 새 공간으로
     * 다시 저장한다(ADR-20261203 / open-tool-tiers). 키가 그대로면 아무것도 하지 않는다. 그룹 공개 에이전트의 주인 바꾸기가 그렇다.
     *
     * <p>도구를 쓸 때 profile 의 실행 공간이 그때 주인 키의 디렉터리로 정해진다. 키를 맞추지 않으면 새 주인의 에이전트가 옛 주인의 파일을
     * 읽고 쓰거나, 그룹 공개로 바꾼 에이전트를 그룹 사용자가 주인의 공간에서 쓴다. 부르는 쪽이 에이전트 행을 잠근 트랜잭션 안에서 주인이나
     * 공개 범위를 바꾼 엔티티로 부른다. plugin 은 도구 목록을 쓸 때 실행 공간
     * 설정(스크립트 스킬의 마운트 포함)을 새 주인 키로 다시 쓴다. 실행 공간 도구가 꺼져 있으면 아무것도 하지 않는다. 사진 첨부는
     * 실행 때 주인 키로 고르므로 다음 실행부터 새 주인의 것만 붙는다.
     *
     * <p>Hermes 를 먼저 쓰고 데이터베이스를 나중에 커밋한다. 그 사이 옛 주인이 새 주인의 공간을 보는 실행을 시작하지 못하게, 다시 저장할
     * 목록을 읽은 뒤 트랜잭션이 끝날 때까지 그 profile 의 새 실행을 막는다. 되돌려졌고 Hermes 쓰기를 시도했으면 미리 읽은 목록을
     * 옛 주인 키로 다시 쓴 뒤 푼다. 쓰기를 시도하기 전에 실패했으면 되돌릴 것이 없어 바로 푼다. 되돌리기가 실패하거나 커밋 여부를
     * 모르면 오류 로그를 남기고 푼다. 그 에이전트를 아예 못 쓰게 두는 것보다 낫다고 정했다. 그때 Hermes 의 키와 데이터베이스의 주인이
     * 다를 수 있다(설계 open-agent-tools 의 "주인 바꾸기의 Hermes 쓰기와 커밋 사이").
     *
     * @param previousSandboxOwner 주인이나 공개 범위를 바꾸기 전 {@link Agent#sandboxOwner()}
     * @throws ApiException 정책 밖 profile 이라 새 공간으로 다시 쓰지 못했다. 부르는 쪽의 바꾸기도 되돌린다
     */
    public void rewriteSandboxForOwner(Agent agent, String previousSandboxOwner) {
        if (!previousSandboxOwner.equals(agent.sandboxOwner())) {
            rewriteSandbox(agent, previousSandboxOwner);
        }
    }


    /**
     * 키가 같아도 지금 실행 공간 주인 키로 다시 저장한다. 꺼진 동안 공개 범위나 주인이 바뀌었을 수 있는 에이전트를 켤 때와, 이미 있는
     * profile 을 에이전트로 등록할 때 부른다.
     * 막기와 되돌리기는 {@link #rewriteSandboxForOwner} 와 같다.
     *
     * @param previousSandboxOwner 되돌려지면 다시 쓸 키. 데이터베이스에 남아 있던 행의 {@link Agent#sandboxOwner()} 다
     */
    public void rewriteSandbox(Agent agent, String previousSandboxOwner) {
        // 실행 공간 도구가 꺼져 있어도 본다. 나중에 주인이 셸을 켜면 남은 그룹 사용자의 실행이 주인 공간에서 시작할 수 있다.
        requireIdleLeavingAgentSpace(agent, previousSandboxOwner);
        List<String> desired = defaultToolsets.sandboxRewriteList(agent);
        if (desired.isEmpty()) {
            return;
        }
        if (!TransactionSynchronizationManager.isSynchronizationActive()) {
            throw new IllegalStateException("the owner change must run inside a transaction");
        }
        Long agentId = agent.id();
        String profile = agent.hermesProfile();
        AtomicBoolean writeAttempted = new AtomicBoolean();
        runGate.close(profile);
        TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
            @Override
            public void afterCompletion(int status) {
                try {
                    if (status == STATUS_UNKNOWN) {
                        log.error("주인 바꾸기의 커밋 여부를 몰라 실행 공간 키를 맞추지 못했다 agentId={} profile={}", agentId, profile);
                    } else if (status == STATUS_ROLLED_BACK && writeAttempted.get()) {
                        restoreSandbox(agentId, profile, desired, previousSandboxOwner);
                    }
                } finally {
                    runGate.open(profile);
                }
            }
        });
        // 새 실행을 막은 뒤에 본다. 에이전트 공간에서 나가는데 끝나지 않은 실행이 있으면 그룹 사용자가 시작한 실행일 수 있어, 그 실행이
        // 주인 공간을 이어받지 않게 거절한다. Hermes 는 아직 바뀌지 않아 되돌릴 것이 없다.
        requireIdleLeavingAgentSpace(agent, previousSandboxOwner);
        writeAttempted.set(true);
        if (!defaultToolsets.writeSandbox(profile, desired, agent.sandboxOwner())) {
            // 정책 밖 거절이라 Hermes 는 바뀌지 않았다. 되돌릴 것이 없다.
            writeAttempted.set(false);
            throw new ApiException(
                ErrorCode.AGENT_SANDBOX_UNAVAILABLE, "the sandbox could not be moved to the new owner");
        }
    }


    /**
     * 에이전트 전용 공간에서 나가는데 끝나지 않은 실행이 있으면 {@code AGENT_BUSY} 로 거절한다.
     *
     * <p>꺼진 채 비공개로 바꿀 때도 부른다. 그때는 Hermes 를 쓰지 않지만, 공개 상태에서 받은 실행이 Hermes 대기열에 남아 있으면 나중에 켤 때
     * 주인 공간을 읽고 시작할 수 있다. 실행 시작은 같은 에이전트 잠금 안에서 권한을 다시 보므로, 바꾼 뒤에는 그룹 사용자의 새 실행이 생기지
     * 않는다.
     */
    public void requireIdleLeavingAgentSpace(Agent agent, String previousSandboxOwner) {
        if (leavesAgentSpace(agent, previousSandboxOwner) && runningExecutions.anyRunning(agent.id(), agent.hermesProfile())) {
            throw new ApiException(ErrorCode.AGENT_BUSY, "retry after the agent finishes running");
        }
    }


    /** 에이전트 전용 공간({@code a<에이전트 번호>})에서 다른 공간으로 옮기는가. 그룹 공개를 비공개로 되돌릴 때다. */
    private static boolean leavesAgentSpace(Agent agent, String previousSandboxOwner) {
        String agentSpace = Agent.sandboxOwner(agent.id(), null, agent.visibility());
        return agentSpace.equals(previousSandboxOwner) && !agentSpace.equals(agent.sandboxOwner());
    }


    /** 되돌려진 주인 바꾸기의 실행 공간을 옛 주인 키로 다시 쓴다. 실패하면 오류 로그만 남긴다. */
    private void restoreSandbox(Long agentId, String profile, List<String> desired, String previousSandboxOwner) {
        try {
            defaultToolsets.writeSandbox(profile, desired, previousSandboxOwner);
        } catch (RuntimeException failure) {
            log.error(
                "되돌린 주인 바꾸기의 실행 공간을 옛 주인 키로 돌리지 못했다 agentId={} profile={} 까닭={}",
                agentId,
                profile,
                failure.toString());
        }
    }
}
