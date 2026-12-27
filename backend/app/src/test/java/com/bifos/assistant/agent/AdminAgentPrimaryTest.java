package com.bifos.assistant.agent;

import static org.assertj.core.api.Assertions.assertThat;

import com.bifos.assistant.agent.application.PrimaryAgents;
import com.bifos.assistant.agent.application.port.ReservedProfileNames;
import com.bifos.assistant.agent.domain.Agent;
import com.bifos.assistant.agent.domain.type.AgentVisibility;
import com.bifos.assistant.agent.domain.type.CostMode;
import com.bifos.assistant.agent.domain.type.CredentialScope;
import com.bifos.assistant.agent.infra.AgentRepository;
import com.bifos.assistant.user.domain.AllowedPerson;
import com.bifos.assistant.user.infra.repository.AllowedPersonRepository;
import com.bifos.assistant.shared.domain.type.UserRole;
import com.bifos.assistant.testsupport.BackendIntegrationTest;
import com.bifos.assistant.user.domain.AppUser;
import com.bifos.assistant.user.infra.AppUserRepository;
import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

/**
 * 관리 목록의 {@code primary} 가 주인의 기본 비서에만 참인지 실제 저장소로 본다
 * (docs/features/chat/assistant-presence/design.md 의 「관리자 응답의 비서 표시(PR2)」).
 *
 * <p>기본 비서는 주인이 허용 목록에서 쥔 profile 을 가리키는 에이전트다. 모든 값은 합성이고 만든 줄은 검사가 끝나면 지운다.
 */
@BackendIntegrationTest
class AdminAgentPrimaryTest {

    @Autowired
    PrimaryAgents primaryAgents;

    @Autowired
    ReservedProfileNames reservedProfileNames;

    @Autowired
    AgentRepository agents;

    @Autowired
    AppUserRepository users;

    @Autowired
    AllowedPersonRepository people;

    private final List<Long> createdUserIds = new ArrayList<>();
    private final List<Long> createdAgentIds = new ArrayList<>();
    private final List<Long> createdPersonIds = new ArrayList<>();


    @AfterEach
    void deleteCreatedRows() {
        agents.deleteAllById(createdAgentIds);
        people.deleteAllById(createdPersonIds);
        users.deleteAllById(createdUserIds);
    }


    @Test
    @DisplayName("주인의 허용 목록 profile 을 가리키는 에이전트만 기본 비서이고, 전문 에이전트와 주인 없는 에이전트, 주인을 바꾼 옛 비서는 아니다")
    void onlyOwnersPrimaryIsPrimary() {
        String alice = profileName("alice");
        String bob = profileName("bob");
        AppUser aliceUser = person(alice, true);
        AppUser bobUser = person(bob, true);
        Agent alicePrimary = agent(alice, aliceUser.id());
        Agent aliceSpecialist = agent(profileName("spec"), aliceUser.id());
        Agent ownerless = agent(profileName("none"), null);
        // 옛 주인의 비서였다가 주인을 밥으로 바꾼 에이전트다. profile 은 옛 주인의 것이라 밥의 기본 비서가 아니다.
        String former = profileName("former");
        person(former, true);
        Agent transferred = agent(former, bobUser.id());
        Agent bobPrimary = agent(bob, bobUser.id());

        var primaryIds = primaryAgents.ownersPrimaryIds(
            List.of(alicePrimary, aliceSpecialist, ownerless, transferred, bobPrimary));

        assertThat(primaryIds).containsExactlyInAnyOrder(alicePrimary.id(), bobPrimary.id());
    }


    @Test
    @DisplayName("허용 목록에서 꺼진 사람의 비서는 기본 비서로 보지 않는다")
    void disabledPersonHasNoPrimary() {
        String carol = profileName("carol");
        AppUser carolUser = person(carol, false);
        Agent carolAgent = agent(carol, carolUser.id());

        assertThat(primaryAgents.ownersPrimaryIds(List.of(carolAgent))).isEmpty();
    }


    @Test
    @DisplayName("목록은 에이전트가 여럿이어도 허용 목록을 한 번만 읽는다")
    void readsAllowedListOnce() {
        String dave = profileName("dave");
        String erin = profileName("erin");
        AppUser daveUser = person(dave, true);
        AppUser erinUser = person(erin, true);
        List<Agent> listed = List.of(
            agent(dave, daveUser.id()),
            agent(profileName("dave2"), daveUser.id()),
            agent(erin, erinUser.id()));
        AtomicInteger reads = new AtomicInteger();
        ReservedProfileNames counting = new ReservedProfileNames() {
            @Override
            public boolean reservedByPerson(String profileName) {
                return reservedProfileNames.reservedByPerson(profileName);
            }


            @Override
            public Optional<String> profileOf(String email) {
                reads.incrementAndGet();
                return reservedProfileNames.profileOf(email);
            }


            @Override
            public Map<Long, String> profilesOfUsers(Collection<Long> userIds) {
                reads.incrementAndGet();
                return reservedProfileNames.profilesOfUsers(userIds);
            }
        };

        var primaryIds = new PrimaryAgents(agents, counting).ownersPrimaryIds(listed);

        assertThat(reads).hasValue(1);
        assertThat(primaryIds).containsExactlyInAnyOrder(listed.get(0).id(), listed.get(2).id());
    }


    @Test
    @DisplayName("빈 목록은 허용 목록을 읽지 않고 비어 있다")
    void emptyListIsEmpty() {
        assertThat(reservedProfileNames.profilesOfUsers(List.of())).isEmpty();
        assertThat(primaryAgents.ownersPrimaryIds(List.of())).isEmpty();
    }


    /** 허용 목록 줄과 그 사람의 사용자를 만든다. {@code enabled} 가 거짓이면 허용 목록 줄을 끈다. */
    private AppUser person(String profile, boolean enabled) {
        String email = profile + "@example.com";
        AllowedPerson person = AllowedPerson.of(email, profile, profile);
        if (!enabled) {
            person.disable();
        }
        createdPersonIds.add(people.save(person).id());
        AppUser user = users.save(AppUser.of(email, profile, 1L, UserRole.MEMBER));
        createdUserIds.add(user.id());
        return user;
    }


    private Agent agent(String profile, Long ownerUserId) {
        Agent saved = agents.save(Agent.of(
            profile,
            profile,
            profile,
            "http://agent-runtime.test/p/" + profile,
            CostMode.SUBSCRIPTION,
            CredentialScope.SHARED_HOUSEHOLD,
            AgentVisibility.PRIVATE,
            ownerUserId));
        createdAgentIds.add(saved.id());
        return saved;
    }


    /** profile 이름 규칙에 맞는 소문자와 숫자로 검사마다 겹치지 않게 만든다. */
    private static String profileName(String prefix) {
        return prefix + UUID.randomUUID().toString().replace("-", "").substring(0, 12);
    }
}
