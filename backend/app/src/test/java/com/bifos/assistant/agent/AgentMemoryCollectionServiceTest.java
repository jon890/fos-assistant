package com.bifos.assistant.agent;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.tuple;

import com.bifos.assistant.agent.application.AgentMemoryCollectionService;
import com.bifos.assistant.agent.application.dto.AgentMemoryGrants;
import com.bifos.assistant.agent.domain.Agent;
import com.bifos.assistant.agent.domain.AgentMemoryCollection;
import com.bifos.assistant.agent.domain.AgentMemoryCollectionChange;
import com.bifos.assistant.agent.domain.type.AgentMemoryCollectionChangeType;
import com.bifos.assistant.agent.domain.type.AgentVisibility;
import com.bifos.assistant.agent.domain.type.CostMode;
import com.bifos.assistant.agent.domain.type.CredentialScope;
import com.bifos.assistant.agent.infra.AgentMemoryCollectionRepository;
import com.bifos.assistant.agent.infra.AgentRepository;
import com.bifos.assistant.people.domain.AllowedPerson;
import com.bifos.assistant.people.infra.AllowedPersonRepository;
import com.bifos.assistant.shared.domain.type.UserRole;
import com.bifos.assistant.shared.error.ApiException;
import com.bifos.assistant.shared.error.ErrorCode;
import com.bifos.assistant.testsupport.BackendIntegrationTest;
import com.bifos.assistant.testsupport.TestClock;
import com.bifos.assistant.user.domain.AppUser;
import com.bifos.assistant.user.infra.AppUserRepository;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;

/**
 * 에이전트가 받는 Memory collection 과 새 에이전트의 기본 부여, 관리자의 변경과 그 기록을 확인한다
 * (ADR-053, ADR-20261008 / agent-memory-grants-admin).
 */
@BackendIntegrationTest
class AgentMemoryCollectionServiceTest {

    private static final Instant NOW = Instant.parse("2026-10-02T00:00:00Z");

    /** 그룹의 collection 목록 key 다. */
    private static final Set<String> LISTED = Set.of("core", "career", "health");

    private static final Long ADMIN_ID = 7L;

    @Autowired
    AgentMemoryCollectionService service;

    @Autowired
    AgentMemoryCollectionRepository grants;

    @Autowired
    AgentRepository agents;

    @Autowired
    TestClock clock;

    @Autowired
    JdbcTemplate jdbc;

    @Autowired
    AppUserRepository users;

    @Autowired
    AllowedPersonRepository people;

    private final List<Long> createdUserIds = new ArrayList<>();
    private final List<Long> createdPersonIds = new ArrayList<>();
    private final List<Long> createdGroupIds = new ArrayList<>();


    @AfterEach
    void deleteCreatedRows() {
        people.deleteAllById(createdPersonIds);
        users.deleteAllById(createdUserIds);
        createdGroupIds.forEach(groupId -> jdbc.update("DELETE FROM group_setting WHERE group_id = ?", groupId));
    }


    @Test
    @DisplayName("주인의 기본 비서는 줄이 core 하나여도 그룹의 기억 영역을 신원만 빼고 모두 받고, 그 영역은 떼지 못하는 영역이다")
    void primaryAgentReceivesEveryAreaExceptIdentity() {
        Agent primary = primaryAgentOf(owner(1L));

        assertThat(grants.findByIdAgentId(primary.id())).extracting(AgentMemoryCollection::collection).containsExactly("core");
        assertThat(service.grantsOf(primary.id()).collections())
            .containsExactlyInAnyOrder("core", "career", "learning", "health", "finance", "home", AgentMemoryGrants.KNOWLEDGE)
            .doesNotContain(AgentMemoryGrants.IDENTITY);
        assertThat(service.fixedOf(primary))
            .containsExactlyInAnyOrder("core", "career", "learning", "health", "finance", "home", AgentMemoryGrants.KNOWLEDGE);
    }


    @Test
    @DisplayName("그룹에 연 기본 비서는 다른 사람도 쓰므로 고정 영역 없이 관리자가 붙인 줄과 개인 지식만 받는다")
    void groupVisiblePrimaryAgentGetsNoFixedAreas() {
        AppUser owner = owner(1L);
        Agent primary = primaryAgentOf(owner);
        primary.changeAccess(true, AgentVisibility.GROUP, owner.id());
        agents.save(primary);

        assertThat(service.fixedOf(primary)).containsExactly(AgentMemoryGrants.KNOWLEDGE);
        assertThat(service.grantsOf(primary.id()).collections()).containsExactlyInAnyOrder("core", AgentMemoryGrants.KNOWLEDGE);

        service.replace(primary.id(), Set.of("health"), Set.of("core", "career", "health", "identity"), ADMIN_ID);

        assertThat(service.grantsOf(primary.id()).collections()).containsExactlyInAnyOrder("health", AgentMemoryGrants.KNOWLEDGE);
    }


    @Test
    @DisplayName("기본 비서를 그룹에 열었다가 다시 주인만 쓰게 하면 자동 영역을 다시 받는다")
    void primaryAgentRegainsFixedAreasWhenPrivateAgain() {
        AppUser owner = owner(1L);
        Agent primary = primaryAgentOf(owner);
        primary.changeAccess(true, AgentVisibility.GROUP, owner.id());
        agents.save(primary);
        assertThat(service.fixedOf(primary)).containsExactly(AgentMemoryGrants.KNOWLEDGE);

        primary.changeAccess(true, AgentVisibility.PRIVATE, owner.id());
        agents.save(primary);

        assertThat(service.grantsOf(primary.id()).collections())
            .containsExactlyInAnyOrder("core", "career", "learning", "health", "finance", "home", AgentMemoryGrants.KNOWLEDGE)
            .doesNotContain(AgentMemoryGrants.IDENTITY);
    }


    @Test
    @DisplayName("그룹에 나중에 더한 영역도 기본 비서가 따로 붙이지 않아도 다음 조회부터 받는다")
    void primaryAgentReceivesAreasAddedLater() {
        Long groupId = 7_000_000L + Math.abs(UUID.randomUUID().getLeastSignificantBits() % 1_000_000L);
        createdGroupIds.add(groupId);
        jdbc.update("INSERT INTO group_setting (group_id, setting_key, setting_value) VALUES (?, 'MEMORY_COLLECTIONS', ?)",
            groupId, """
                {"version":1,"collections":[{"key":"core","name":"기본"},{"key":"identity","name":"신원"}]}""");
        Agent primary = primaryAgentOf(owner(groupId));
        assertThat(service.grantsOf(primary.id()).collections()).containsExactlyInAnyOrder("core", AgentMemoryGrants.KNOWLEDGE);

        jdbc.update("UPDATE group_setting SET setting_value = ? WHERE group_id = ? AND setting_key = 'MEMORY_COLLECTIONS'", """
            {"version":1,"collections":[{"key":"core","name":"기본"},{"key":"identity","name":"신원"},{"key":"pets","name":"반려동물"}]}""",
            groupId);

        assertThat(service.grantsOf(primary.id()).collections()).containsExactlyInAnyOrder("core", "pets", AgentMemoryGrants.KNOWLEDGE);
    }


    @Test
    @DisplayName("주인이 있어도 기본 profile 이 아닌 전문 에이전트는 붙인 줄과 개인 지식만 받는다")
    void specialistAgentKeepsItsRows() {
        AppUser owner = owner(1L);
        primaryAgentOf(owner);
        Agent specialist = agents.save(Agent.of(
            "memory-spec-" + owner.id(),
            "전문 에이전트",
            "memory-spec-" + owner.id(),
            "http://runtime.test/p/memory-spec-" + owner.id(),
            CostMode.API,
            CredentialScope.DEDICATED,
            AgentVisibility.PRIVATE,
            owner.id()));

        assertThat(service.grantsOf(specialist.id()).collections()).containsExactlyInAnyOrder("core", AgentMemoryGrants.KNOWLEDGE);
        assertThat(service.fixedOf(specialist)).containsExactly(AgentMemoryGrants.KNOWLEDGE);
    }


    @Test
    @DisplayName("관리자가 기본 비서의 자동 영역을 빼고 저장해도 그 영역은 떼지 않고 기록도 남기지 않는다")
    void replaceIgnoresFixedAreasOfPrimaryAgent() {
        Agent primary = primaryAgentOf(owner(1L));

        service.replace(primary.id(), Set.of("identity"), Set.of("core", "career", "health", "identity"), ADMIN_ID);

        assertThat(service.grantsOf(primary.id()).collections())
            .contains("core", "career", "health", AgentMemoryGrants.KNOWLEDGE, "identity");
        assertThat(service.recentChangesOf(primary.id()))
            .extracting(AgentMemoryCollectionChange::collection, AgentMemoryCollectionChange::changeType)
            .containsExactly(tuple("identity", AgentMemoryCollectionChangeType.GRANTED));
    }


    @Test
    @DisplayName("새로 저장한 에이전트는 core 를 받고 다시 저장해도 줄이 늘지 않는다")
    void newAgentsReceiveCoreOnce() {
        Agent agent = agents.save(agent());

        assertThat(service.grantsOf(agent.id()).collections()).containsExactlyInAnyOrder("core", AgentMemoryGrants.KNOWLEDGE);

        agents.save(agent);
        agents.saveAndFlush(agents.findById(agent.id()).orElseThrow());
        assertThat(grants.findByIdAgentId(agent.id())).hasSize(1);
    }


    @Test
    @DisplayName("이미 저장한 에이전트를 다시 저장해도 관리자가 바꾼 허용을 되돌리지 않는다")
    void savingAnExistingAgentAgainDoesNotResetItsGrants() {
        Agent agent = agents.save(agent());
        // 관리자가 core 를 빼고 career 를 붙였다. 사건이 다시 나가면 core 가 되살아난다.
        grants.deleteAll(grants.findByIdAgentId(agent.id()));
        grants.save(AgentMemoryCollection.of(agent.id(), "career"));
        agents.save(agents.findById(agent.id()).orElseThrow());
        agents.saveAndFlush(agents.findById(agent.id()).orElseThrow());

        assertThat(service.grantsOf(agent.id()).collections()).containsExactlyInAnyOrder("career", AgentMemoryGrants.KNOWLEDGE);
    }


    @Test
    @DisplayName("saveAndFlush 로 저장한 에이전트도 core 를 받는다")
    void agentsSavedWithFlushAlsoReceiveCore() {
        Agent agent = agents.saveAndFlush(agent());

        assertThat(service.grantsOf(agent.id()).collections()).containsExactlyInAnyOrder("core", AgentMemoryGrants.KNOWLEDGE);
    }


    @Test
    @DisplayName("관리자가 넓힌 collection 을 그대로 낸다")
    void returnsWidenedCollections() {
        Agent agent = agents.save(agent());
        grants.save(AgentMemoryCollection.of(agent.id(), "career"));
        grants.save(AgentMemoryCollection.of(agent.id(), "identity"));

        AgentMemoryGrants granted = service.grantsOf(agent.id());

        assertThat(granted.collections()).containsExactlyInAnyOrder("core", "career", "identity", AgentMemoryGrants.KNOWLEDGE);
    }


    @Test
    @DisplayName("없는 에이전트와 에이전트가 없는 실행은 아무것도 받지 않는다")
    void unknownAgentsReceiveNothing() {
        assertThat(service.grantsOf(9_999_999L).collections()).isEmpty();
        assertThat(service.grantsOf(null).collections()).isEmpty();
    }


    @Test
    @DisplayName("줄을 모두 뺀 에이전트는 core 도 받지 않고 개인 지식만 받는다")
    void agentsWithEveryRowRemovedReceiveOnlyKnowledge() {
        Agent agent = agents.save(agent());
        grants.deleteAll(grants.findByIdAgentId(agent.id()));

        assertThat(service.grantsOf(agent.id()).collections()).containsExactly(AgentMemoryGrants.KNOWLEDGE);
    }


    @Test
    @DisplayName("관리자가 고른 목록으로 바꾸면 붙이고 떼고 한 번에 기록하며 남은 줄의 붙인 시각은 그대로다")
    void replacesCollectionsAndRecordsEachChange() {
        Agent agent = agents.save(agent());
        Instant firstSave = Instant.parse("2026-10-08T01:00:00Z");
        clock.set(firstSave);

        service.replace(agent.id(), Set.of("career"), LISTED, ADMIN_ID);

        assertThat(service.grantsOf(agent.id()).collections()).containsExactlyInAnyOrder("career", AgentMemoryGrants.KNOWLEDGE);
        // 새것부터 낸다. 한 저장의 기록은 collection key 순서로 들어가므로 core 가 career 보다 뒤에 들어갔다.
        assertThat(service.recentChangesOf(agent.id()))
            .extracting(
                AgentMemoryCollectionChange::collection,
                AgentMemoryCollectionChange::changeType,
                AgentMemoryCollectionChange::changedByUserId,
                AgentMemoryCollectionChange::changedAt)
            .containsExactly(
                tuple("core", AgentMemoryCollectionChangeType.REVOKED, ADMIN_ID, firstSave),
                tuple("career", AgentMemoryCollectionChangeType.GRANTED, ADMIN_ID, firstSave));

        clock.advance(Duration.ofHours(1));
        service.replace(agent.id(), Set.of("career", "core"), LISTED, ADMIN_ID);

        assertThat(service.recentChangesOf(agent.id())).hasSize(3).first()
            .extracting(AgentMemoryCollectionChange::collection, AgentMemoryCollectionChange::changeType)
            .containsExactly("core", AgentMemoryCollectionChangeType.GRANTED);
        assertThat(service.rowsOf(agent.id()))
            .extracting(AgentMemoryCollection::collection, AgentMemoryCollection::createdAt)
            .containsExactlyInAnyOrder(tuple("career", firstSave), tuple("core", firstSave.plus(Duration.ofHours(1))));
    }


    @Test
    @DisplayName("없어진 민감 허용을 바꾼 옛 기록은 최근 변경에 내지 않는다")
    void hidesFormerSensitiveChanges() {
        Agent agent = agents.save(agent());
        service.replace(agent.id(), Set.of("career"), LISTED, ADMIN_ID);
        // 직전 이미지가 남긴 기록이다. 없어진 민감 허용을 바꾼 줄이라 값은 남지 않고 종류만 읽힌다
        jdbc.update(
            "INSERT INTO agent_memory_collection_change (agent_id, collection, change_type, changed_by_user_id, changed_at)"
                + " VALUES (?, 'career', 'SENSITIVE_CHANGED', ?, CURRENT_TIMESTAMP(6))",
            agent.id(), ADMIN_ID);

        assertThat(service.recentChangesOf(agent.id()))
            .extracting(AgentMemoryCollectionChange::changeType)
            .containsExactly(AgentMemoryCollectionChangeType.REVOKED, AgentMemoryCollectionChangeType.GRANTED);
    }


    @Test
    @DisplayName("바뀐 것이 없으면 기록하지 않는다")
    void recordsNothingWhenNothingChanges() {
        Agent agent = agents.save(agent());

        service.replace(agent.id(), Set.of("core"), LISTED, ADMIN_ID);

        assertThat(service.recentChangesOf(agent.id())).isEmpty();
        assertThat(service.rowsOf(agent.id())).extracting(AgentMemoryCollection::collection).containsExactly("core");
    }


    @Test
    @DisplayName("빈 목록이면 모두 떼어 그 에이전트는 개인 지식만 받는다")
    void emptyListRevokesEverything() {
        Agent agent = agents.save(agent());

        service.replace(agent.id(), Set.of(), LISTED, ADMIN_ID);

        assertThat(service.grantsOf(agent.id()).collections()).containsExactly(AgentMemoryGrants.KNOWLEDGE);
        assertThat(service.recentChangesOf(agent.id()))
            .extracting(AgentMemoryCollectionChange::collection, AgentMemoryCollectionChange::changeType)
            .containsExactly(tuple("core", AgentMemoryCollectionChangeType.REVOKED));
    }


    @Test
    @DisplayName("그룹 목록에도 지금 줄에도 없는 collection 은 거절한다")
    void rejectsCollectionsNeitherListedNorHeld() {
        Agent agent = agents.save(agent());

        assertThatThrownBy(() -> service.replace(agent.id(), Set.of("nope"), LISTED, ADMIN_ID))
            .isInstanceOfSatisfying(
                ApiException.class, e -> assertThat(e.code()).isEqualTo(ErrorCode.VALIDATION_FAILED));
        assertThat(service.rowsOf(agent.id())).extracting(AgentMemoryCollection::collection).containsExactly("core");
        assertThat(service.recentChangesOf(agent.id())).isEmpty();

        // 목록에서 빠졌지만 지금 받는 줄은 그대로 둘 수 있다.
        grants.save(AgentMemoryCollection.of(agent.id(), "identity"));
        service.replace(agent.id(), Set.of("core", "identity"), LISTED, ADMIN_ID);

        assertThat(service.grantsOf(agent.id()).collections()).containsExactlyInAnyOrder("core", "identity", AgentMemoryGrants.KNOWLEDGE);
    }


    @Test
    @DisplayName("두 관리자가 동시에 저장하면 하나씩 돌고 기록이 둘 다 남는다")
    void concurrentSavesRunOneAtATimeAndBothAreRecorded() throws Exception {
        // H2 는 MySQL 의 스냅샷 문제를 재현하지 못한다. 이 시험은 잠금 경로가 빠지지 않았음만 지킨다.
        Agent agent = agents.save(agent());
        Long first = 7L;
        Long second = 8L;
        CountDownLatch start = new CountDownLatch(1);
        ExecutorService pool = Executors.newFixedThreadPool(2);
        try {
            Future<?> careerOnly = pool.submit(() -> {
                start.await();
                service.replace(agent.id(), Set.of("career"), LISTED, first);
                return null;
            });
            Future<?> keepBoth = pool.submit(() -> {
                start.await();
                service.replace(agent.id(), Set.of("career", "core"), LISTED, second);
                return null;
            });
            start.countDown();
            careerOnly.get(30, TimeUnit.SECONDS);
            keepBoth.get(30, TimeUnit.SECONDS);
        } finally {
            pool.shutdownNow();
        }

        List<AgentMemoryCollectionChange> changes = service.recentChangesOf(agent.id()).stream()
            .sorted(Comparator.comparing(AgentMemoryCollectionChange::id))
            .toList();
        Long later = changes.getLast().changedByUserId();
        int firstSaverRows = (int)changes.stream()
            .takeWhile(c -> !c.changedByUserId().equals(later))
            .count();
        assertThat(changes.subList(firstSaverRows, changes.size()))
            .as("나중 저장의 기록은 앞 저장의 기록 뒤에 모여 있다: %s", changes)
            .allMatch(c -> c.changedByUserId().equals(later));

        if (later.equals(second)) {
            // core 만 받던 상태에서 career 를 붙이고 core 를 뗀 뒤, core 를 다시 붙였다.
            assertThat(changes)
                .extracting(
                    AgentMemoryCollectionChange::changedByUserId,
                    AgentMemoryCollectionChange::collection,
                    AgentMemoryCollectionChange::changeType)
                .containsExactly(
                    tuple(first, "career", AgentMemoryCollectionChangeType.GRANTED),
                    tuple(first, "core", AgentMemoryCollectionChangeType.REVOKED),
                    tuple(second, "core", AgentMemoryCollectionChangeType.GRANTED));
            assertThat(service.rowsOf(agent.id()))
                .extracting(AgentMemoryCollection::collection)
                .containsExactlyInAnyOrder("career", "core");
        } else {
            // core 만 받던 상태에서 career 를 붙인 뒤, core 를 뗐다.
            assertThat(changes)
                .extracting(
                    AgentMemoryCollectionChange::changedByUserId,
                    AgentMemoryCollectionChange::collection,
                    AgentMemoryCollectionChange::changeType)
                .containsExactly(
                    tuple(second, "career", AgentMemoryCollectionChangeType.GRANTED),
                    tuple(first, "core", AgentMemoryCollectionChangeType.REVOKED));
            assertThat(service.rowsOf(agent.id())).extracting(AgentMemoryCollection::collection).containsExactly("career");
        }
    }


    @Test
    @DisplayName("지운 에이전트는 바꾸지 못한다")
    void rejectsDeletedAgents() {
        Agent deleted = agent();
        deleted.markDeleted(NOW);
        Agent savedDeleted = agents.save(deleted);

        assertThatThrownBy(() -> service.replace(savedDeleted.id(), Set.of("core"), LISTED, ADMIN_ID))
            .isInstanceOfSatisfying(
                ApiException.class, e -> assertThat(e.code()).isEqualTo(ErrorCode.AGENT_NOT_FOUND));
        assertThatThrownBy(() -> service.requireEditableAgent(savedDeleted.code()))
            .isInstanceOfSatisfying(
                ApiException.class, e -> assertThat(e.code()).isEqualTo(ErrorCode.AGENT_NOT_FOUND));
        assertThat(service.recentChangesOf(savedDeleted.id())).isEmpty();
    }


    /** 허용 목록에 profile 을 가진 합성 사용자다. 검사가 끝나면 지운다. */
    private AppUser owner(Long groupId) {
        String profile = "memprimary" + UUID.randomUUID().toString().replace("-", "").substring(0, 12);
        String email = profile + "@example.com";
        createdPersonIds.add(people.save(AllowedPerson.of(email, profile, profile)).id());
        AppUser user = users.save(AppUser.of(email, profile, groupId, UserRole.MEMBER));
        createdUserIds.add(user.id());
        return user;
    }


    /** 주인의 기본 profile 을 가리키는 에이전트, 곧 주인의 기본 비서다. */
    private Agent primaryAgentOf(AppUser owner) {
        String profile = owner.email().substring(0, owner.email().indexOf('@'));
        return agents.save(Agent.of(
            profile,
            "기본 비서",
            profile,
            "http://runtime.test/p/" + profile,
            CostMode.SUBSCRIPTION,
            CredentialScope.SHARED_HOUSEHOLD,
            AgentVisibility.PRIVATE,
            owner.id()));
    }


    private static Agent agent() {
        String code = "memory-grant-" + UUID.randomUUID().toString().substring(0, 12);
        return Agent.of(
            code,
            "collection 검사",
            code,
            "http://runtime.test/p/" + code,
            CostMode.API,
            CredentialScope.DEDICATED,
            AgentVisibility.GROUP,
            null);
    }
}
