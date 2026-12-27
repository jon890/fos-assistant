package com.bifos.assistant.agent.application;

import com.bifos.assistant.agent.application.port.AgentConnectorDetacher;
import com.bifos.assistant.agent.application.port.ProfileProvisioning;
import com.bifos.assistant.agent.application.port.ProfileSkillFiles;
import com.bifos.assistant.agent.application.port.ReservedProfileNames;
import com.bifos.assistant.agent.config.AgentProperties;
import com.bifos.assistant.agent.config.PeopleProperties;
import com.bifos.assistant.agent.domain.Agent;
import com.bifos.assistant.agent.domain.AgentIntroduction;
import com.bifos.assistant.agent.domain.AgentToolPolicy;
import com.bifos.assistant.agent.domain.type.CredentialScope;
import com.bifos.assistant.agent.infra.AgentRepository;
import com.bifos.assistant.hermes.config.HermesProperties;
import com.bifos.assistant.hermes.application.port.HermesToolsetClient;
import com.bifos.assistant.shared.auth.CurrentUser;
import com.bifos.assistant.shared.error.ApiException;
import com.bifos.assistant.shared.error.ErrorCode;
import com.bifos.assistant.shared.util.RandomTokens;
import com.bifos.assistant.user.infra.AppUserRepository;
import java.time.Clock;
import java.util.List;
import java.util.Objects;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * 사용자가 에이전트를 만들고, 소개를 바꾸고, 지우는 순서를 안다.
 *
 * <p>만들기는 한 요청 안에서 profile 까지 끝내고, 중간에 실패하면 만든 profile 을 거둔다. 지우기는
 * Control Plane 이 만든 profile 만 profile 까지 거둔다.
 *
 * <p>소개 바꾸기와 지우기는 에이전트 번호를 트랜잭션 밖에서 읽고, 트랜잭션은 잠금 읽기로 시작한다. MySQL 의 REPEATABLE READ
 * 는 트랜잭션의 첫 일반 읽기에서 읽는 시점을 정한다. 잠금을 기다리기 전에 일반 읽기를 하면 기다린 뒤의 바인딩 조회가 붙이기가
 * 그 사이 커밋한 바인딩을 보지 못한다(ADR-20261204 / connector-binding).
 */
@Service
@Slf4j
@RequiredArgsConstructor
public class AgentLifecycleService {

    /** 무작위로 뽑는 글자 수. 소문자 영숫자 36자에서 10자라 겹칠 일이 거의 없다. */
    private static final int RANDOM_CHARS = 10;

    private static final String RANDOM_ALPHABET = "abcdefghijklmnopqrstuvwxyz0123456789";

    /** 에이전트 번호의 머리. profile 이름 규칙에 맞게 영문 소문자로 시작한다. */
    private static final String CODE_PREFIX = "a";

    /** 사용자가 만든 profile 의 머리. 운영에서 손으로 만든 profile 과 이름으로도 구분된다. */
    private static final String PROFILE_PREFIX = "ua-";

    private final AgentRepository agents;
    private final AgentService agentService;
    private final AppUserRepository users;
    private final ReservedProfileNames reservedProfileNames;
    private final ProfileProvisioning provisioner;
    private final HermesToolsetClient hermesToolsets;
    private final HermesProperties hermesProperties;
    private final PeopleProperties peopleProperties;
    private final AgentProperties properties;
    private final ProfileSkillFiles skillFiles;
    private final AgentConnectorDetacher connectorDetacher;
    private final AgentDefaultToolsets defaultToolsets;
    private final TransactionTemplate transactions;
    private final Clock clock;
    private final AgentProfileChanges profileChanges;


    /**
     * 요청자의 에이전트를 만든다. 주인은 요청자다. {@code ADMIN} 이 만들어도 자기 것이 된다.
     *
     * <p>{@code ADMIN} 이 아니면 요청자의 {@code app_user} 행을 잠근 채 수를 세고 끝까지 만든다. 같은 사람이
     * 두 번 눌러도 둘째 요청은 첫째가 커밋한 뒤에 세므로 상한을 넘지 않는다. Hermes 를 부르는 몇 초 동안
     * 잠금을 쥐지만 그 사람의 행이라 다른 사용자는 기다리지 않는다.
     *
     * <p>profile 을 만든 뒤에 그 profile 의 도구 목록을 읽어 plugin 틀이 안전한 기본 도구를 붙였는지 본다.
     * 셸이나 파일 등급이 켜져 있으면 틀이 적용되지 않은 것으로 보고 거둔다. MCP 등록은 이 목록으로 볼 수 없어 profile 만들기가 성공한 것으로 믿는다.
     *
     * <p>두 가지를 알고 받아들인다.
     *
     * <ul>
     * <li>만들기 한 건이 DB 커넥션을 둘 쓴다. 잠금을 쥔 이 트랜잭션과, profile 을 만들며 토큰을 발급하거나
     * 폐기하는 {@code REQUIRES_NEW} 트랜잭션이다. 서로 다른 사용자의 동시 만들기가 커넥션 풀 크기 이상이면
     * 모두 둘째 커넥션을 기다리며 막힐 수 있다. 가족 규모에서는 그만큼 동시에 만들 일이 없다.
     * <li>{@code saveAndFlush} 가 성공한 뒤 커밋 단계에서 실패하면 행은 되돌려지고 profile 은 남는다.
     * 커밋 실패는 드물어 여기서 거두지 않는다. 남은 profile 은 운영에서 지운다.
     * </ul>
     *
     * <p>커밋한 뒤 요청 밖에서 운영 설정의 기본 도구를 켠다. 켜지 못해도 만들기는 성공한다.
     */
    @Transactional
    public Agent create(CurrentUser user, String name) {
        if (!user.isAdmin()) {
            requireBelowLimit(user);
        }
        String agentName = AgentIntroduction.requireName(name);
        Agent created = provisionAgent(user, new AgentIntroduction(agentName, null, null, null));
        defaultToolsets.applyConfiguredAfterCommit(created);
        return created;
    }


    /**
     * 소개까지 채운 에이전트를 만든다. 잠금과 상한, profile 을 거두는 규칙은 {@link #create(CurrentUser, String)}
     * 와 같다. 행을 저장하기 전에 소개를 적으므로 소개 저장이 따로 실패하지 않는다(전문 에이전트 만들기,
     * docs/features/agent/agent-team/flow.md 의 「전문 에이전트 만들기」).
     *
     * <p>기본 도구는 켜지 않는다. 부르는 전문 에이전트 만들기가 연결을 붙이기 전에 같은 요청 안에서 켠다.
     *
     * @param introduction {@link AgentIntroduction#of} 로 판정한 값
     */
    @Transactional
    public Agent create(CurrentUser user, AgentIntroduction introduction) {
        if (!user.isAdmin()) {
            requireBelowLimit(user);
        }
        return provisionAgent(user, introduction);
    }


    private Agent provisionAgent(CurrentUser user, AgentIntroduction introduction) {
        String code = CODE_PREFIX + randomChars();
        String profileName = PROFILE_PREFIX + randomChars();
        if (isTaken(code, profileName)) {
            code = CODE_PREFIX + randomChars();
            profileName = PROFILE_PREFIX + randomChars();
            if (isTaken(code, profileName)) {
                throw new ApiException(
                    ErrorCode.HERMES_PROVISION_FAILED, "could not pick a free agent code and profile name");
            }
        }
        String apiBaseUrl = hermesProperties.profileBaseUrl(profileName);

        provisioner.provision(profileName);
        try {
            // 틀의 셸 계열은 실행 공간 설정 없이 local 로 돌 수 있다. 실행 공간 도구는 만든 뒤 기본 도구 쓰기가 실행 공간 안에서 켠다.
            List<String> templateToolsets = hermesToolsets.readEnabled(apiBaseUrl, profileName);
            if (AgentToolPolicy.hasUnsafeTemplateToolset(templateToolsets)) {
                throw new ApiException(
                    ErrorCode.HERMES_PROVISION_FAILED, "the new profile did not get the safe default toolsets");
            }
            Agent agent = Agent.of(
                code,
                introduction.name(),
                profileName,
                apiBaseUrl,
                peopleProperties.defaultCostMode(),
                CredentialScope.SHARED_HOUSEHOLD,
                user.id());
            agent.changeIntroduction(introduction);
            agent.markManagedProfile();
            // 제약 위반이 커밋 때가 아니라 여기서 드러나야 profile 을 거둘 수 있다.
            Agent saved = agents.saveAndFlush(agent);
            profileChanges.created(saved);
            return saved;
        } catch (RuntimeException failure) {
            withdraw(profileName);
            throw failure;
        }
    }


    /**
     * 주인이나 {@code ADMIN} 이 이름과 소개, 아이콘, 색을 바꾼다(docs/features/agent/agent-team/spec.md 의 REQ1).
     *
     * <p>행을 잠그고 다시 읽은 뒤 쓴다. {@link Agent} 는 저장할 때 모든 칸을 쓰므로, 잠그지 않고 읽어 둔 값을 저장하면 그 사이
     * 바뀐 사용 여부와 지운 시각을 옛 값으로 덮는다.
     */
    public Agent changeIntroduction(CurrentUser user, String code, AgentIntroduction introduction) {
        Long agentId = agents.findIdByCode(code).orElseThrow(AgentLifecycleService::notFound);
        return transactions.execute(status -> {
            Agent agent = requireManageable(user, lockById(agentId));
            agent.changeIntroduction(introduction);
            return agents.save(agent);
        });
    }


    /**
     * 에이전트를 지운다. 행은 남기고 지운 시각을 적는다.
     *
     * <p>붙은 연결을 먼저 모두 뗀다(ADR-20261204 / connector-binding). 사람이 만든 profile 은 거두지 않으므로 떼지 않으면 그 profile 에 커넥터 서버와
     * 값이 남는다. 그 뒤 Control Plane 이 만든 profile 이면 profile 을 거둔다. 떼거나 거두다 실패하면 지우지 않고 그 오류를
     * 올린다. 지운 것으로 적은 뒤에는 다시 거둘 길이 없기 때문이다. 운영에서 만든 profile 과 사용자의 기본 profile 은 남긴다.
     *
     * <p>profile 을 거둔 뒤 그 profile 의 스킬 디렉터리를 지운다. 이것이 실패해도 삭제는 성공으로 둔다.
     * profile 은 이미 지워져 되돌릴 수 없고, 남은 디렉터리는 아무것도 가리키지 않는다.
     *
     * <p>지우기는 주인과 {@code ADMIN} 이 한다. 옛 커넥터 에이전트도 지운다. 사용자가 새 방식으로 옮긴 뒤 그 에이전트를 지울
     * 길이 이것뿐이다.
     *
     * <p>붙이기와 같은 차례로 주인의 사용자 행 다음에 에이전트 행을 잠근다. 떼기가 거절하는 승인 줄을 승인이 같은 사용자 행을
     * 먼저 잠그고 실행으로 바꾸므로, 주인의 행을 잠가야 그 사이 실행으로 바뀌는 줄이 없다. 주인은 트랜잭션 밖에서 읽고 잠근 뒤
     * 다시 견준다.
     */
    public void delete(CurrentUser user, String code) {
        Agent found = agents.findByCode(code).orElseThrow(AgentLifecycleService::notFound);
        requireManageable(user, found);
        // 기본 비서는 지울 수 없다(docs/features/agent/agent-team/spec.md 의 DECISION24). 기본 profile 을 가리키는 에이전트는 첫 로그인이
        // 만든 것뿐이다. 사람을 허용 목록에서 지울 때의 정리는 이 경로를 타지 않는다.
        if (reservedProfileNames.reservedByPerson(found.hermesProfile())) {
            throw new ApiException(ErrorCode.PRIMARY_AGENT_PROTECTED, "the primary assistant cannot be deleted");
        }
        profileChanges.locked(found.id(), current -> {
            requireManageable(user, current);
            if (!current.profileManaged()) {
                profileChanges.clearWhileIdle(current);
            }
            transactions.executeWithoutResult(status -> deleteLocked(user, current.id(), current.ownerUserId()));
            return null;
        });
    }


    private void deleteLocked(CurrentUser user, Long agentId, Long ownerId) {
        if (ownerId != null) {
            users.findByIdForUpdate(ownerId);
        }
        Agent agent = requireManageable(user, lockById(agentId));
        if (!Objects.equals(agent.ownerUserId(), ownerId)) {
            // 주인을 읽은 뒤 바뀌었다. 잠근 사용자 행이 지금 주인의 것이 아니다.
            throw new ApiException(ErrorCode.AGENT_BUSY, "the agent owner changed while deleting");
        }
        connectorDetacher.detachAll(agent);
        if (agent.profileManaged()) {
            provisioner.deprovision(agent.hermesProfile());
            removeSkillDirectory(agent.hermesProfile());
        }
        agent.markDeleted(clock.instant());
        agents.save(agent);
    }


    private void removeSkillDirectory(String profileName) {
        try {
            skillFiles.deleteAll(profileName);
        } catch (RuntimeException failure) {
            log.warn("지운 에이전트의 스킬 디렉터리를 지우지 못했다. 쓰이지 않을 디렉터리가 남는다 profile={}", profileName, failure);
        }
    }


    /** 주인 행을 잠그고 센다. 잠금은 트랜잭션이 끝날 때까지 쥔다. */
    private void requireBelowLimit(CurrentUser user) {
        users.findByIdForUpdate(user.id())
            .orElseThrow(() -> new ApiException(ErrorCode.UNAUTHENTICATED, "sign in first"));
        if (agents.countByOwnerUserIdAndDeletedAtIsNull(user.id()) >= properties.maxPerUser()) {
            throw new ApiException(
                ErrorCode.AGENT_LIMIT_REACHED, "an agent limit of " + properties.maxPerUser() + " was reached");
        }
    }


    /**
     * 번호나 profile 이름이 이미 쓰이는가.
     *
     * <p>profile 이름은 허용 목록과 에이전트 표를 함께 본다. 한쪽만 보면 다른 사람이 쓰던 profile 을 가리켜
     * 격리가 깨진다.
     */
    private boolean isTaken(String code, String profileName) {
        return agents.findByCode(code).isPresent()
            || agents.existsByHermesProfile(profileName)
            || reservedProfileNames.reservedByPerson(profileName);
    }


    /**
     * 에이전트 행을 잠그고 읽는다. 다른 요청이 잠금을 쥐고 있으면 풀릴 때까지 기다린다.
     *
     * <p>트랜잭션에서 그 에이전트를 처음 읽는 자리여야 한다. 먼저 읽어 둔 엔티티가 있으면 기다린 뒤에도 앞의 값이 남는다.
     */
    private Agent lockById(Long agentId) {
        return agents.findByIdForUpdate(agentId).orElseThrow(AgentLifecycleService::notFound);
    }


    /**
     * 고칠 에이전트인지 본다. 주인과 {@code ADMIN} 만 통과한다.
     *
     * <p>{@code ADMIN} 은 남의 에이전트도 번호로 찾는다. 그 밖의 사용자에게 남의 에이전트는 없는 에이전트와 같게
     * {@code AGENT_NOT_FOUND} 다.
     */
    private Agent requireManageable(CurrentUser user, Agent agent) {
        if (agent.isDeleted() || !agentService.isEditableBy(user, agent)) {
            throw notFound();
        }
        return agent;
    }


    private static ApiException notFound() {
        return new ApiException(ErrorCode.AGENT_NOT_FOUND, "no such agent");
    }


    /**
     * 만들다 실패한 profile 을 거둔다.
     *
     * <p>거두기가 실패해도 원래 오류를 가리지 않는다. 부르는 쪽이 원래 오류를 던지고, 거두기 실패는 로그로만
     * 남긴다.
     */
    private void withdraw(String profileName) {
        try {
            provisioner.deprovision(profileName);
        } catch (RuntimeException withdrawFailure) {
            log.error(
                "에이전트를 만들다 실패해 profile 을 거두려 했으나 그것도 실패했다. 쓰이지 않을 profile 이 남는다 profile={}",
                profileName,
                withdrawFailure);
        }
    }


    private static String randomChars() {
        return RandomTokens.of(RANDOM_ALPHABET, RANDOM_CHARS);
    }
}
