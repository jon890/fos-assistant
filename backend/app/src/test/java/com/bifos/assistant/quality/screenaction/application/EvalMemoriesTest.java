package com.bifos.assistant.quality.screenaction.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.bifos.assistant.memory.application.MemoryCaptureService;
import com.bifos.assistant.memory.application.MemoryForgetting;
import com.bifos.assistant.memory.application.MemoryService;
import com.bifos.assistant.memory.application.dto.MemoryAccess;
import com.bifos.assistant.memory.application.dto.MemoryRememberRequest;
import com.bifos.assistant.memory.application.dto.MemoryRememberResult;
import com.bifos.assistant.memory.domain.MemoryKinds;
import com.bifos.assistant.memory.domain.MemoryPlacement;
import com.bifos.assistant.memory.domain.entity.Memory;
import com.bifos.assistant.memory.domain.entity.MemoryCapture;
import com.bifos.assistant.memory.domain.type.MemoryCaptureKind;
import com.bifos.assistant.memory.domain.type.MemoryKind;
import com.bifos.assistant.memory.domain.type.MemoryRetrieval;
import com.bifos.assistant.memory.domain.type.MemoryScope;
import com.bifos.assistant.memory.domain.type.MemoryStatus;
import com.bifos.assistant.memory.evaluation.application.EvaluationMemories;
import com.bifos.assistant.memory.evaluation.application.dto.EvaluationMemory;
import com.bifos.assistant.memory.infra.MemoryCaptureRepository;
import com.bifos.assistant.memory.infra.MemoryRepository;
import com.bifos.assistant.quality.domain.EvalBundle.EvalQuestion;
import com.bifos.assistant.quality.domain.EvalBundle.EvalSetup;
import com.bifos.assistant.quality.domain.EvalBundle.EvalTurn;
import com.bifos.assistant.quality.domain.EvalMemorySetup;
import com.bifos.assistant.quality.domain.EvalResult.MadeThing;
import com.bifos.assistant.quality.expect.domain.SavedKinds;
import com.bifos.assistant.quality.screenaction.application.dto.EvalActionTrail;
import com.bifos.assistant.shared.auth.CurrentUser;
import com.bifos.assistant.shared.domain.type.UserRole;
import com.bifos.assistant.shared.error.ApiException;
import com.bifos.assistant.shared.error.ErrorCode;
import com.bifos.assistant.testsupport.BackendIntegrationTest;
import com.bifos.assistant.user.domain.AppUser;
import com.bifos.assistant.user.infra.AppUserRepository;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.support.TransactionTemplate;

/** 문항 준비가 평가 사용자의 기억을 만들고 비우기가 그것만 지우는지, 판정이 지금 종류를 읽는지, 사람 계정의 기억은 건드리지 않는지 실제 DB 로 본다. */
@BackendIntegrationTest
class EvalMemoriesTest {

    private static final Long GROUP = 83L;
    private static final Long CONVERSATION = 8_300_001L;
    private static final EvalMemorySetup PREFERENCE = new EvalMemorySetup("다음 회사에서 하고 싶은 일", "백엔드 일을 찾는다.", "career",
        List.of(MemoryKind.ROLE_PREFERENCE), false);
    private static final EvalMemorySetup ARCHIVED = new EvalMemorySetup("지난 공부 기록", "예전에 읽은 책이다.", "learning", null, true);

    @Autowired
    EvalOutsideActions actions;

    @Autowired
    EvalMemories evalMemories;

    @Autowired
    EvaluationMemories prepared;

    @Autowired
    EvalMadeCleaner cleaner;

    @Autowired
    AppUserRepository users;

    @Autowired
    MemoryRepository memories;

    @Autowired
    MemoryCaptureRepository captures;

    @Autowired
    MemoryCaptureService captureService;

    @Autowired
    MemoryService memoryService;

    @Autowired
    MemoryForgetting forgetting;

    @Autowired
    TransactionTemplate transactions;

    @Autowired
    JdbcTemplate jdbc;

    private final List<MadeThing> made = new ArrayList<>();
    private final EvalActionTrail trail = new EvalActionTrail();
    private CurrentUser user;


    @BeforeEach
    void setUp() {
        user = userOf("evaluation");
        jdbc.update("UPDATE app_user SET evaluation = true WHERE id = ?", user.id());
        trail.recordsTo(made::add);
    }


    @Test
    @DisplayName("제목, 본문, 영역, 종류, 보관 여부대로 만들고, 비우기가 그것만 지워 원래 있던 기억은 남고 같은 제목으로 다시 준비된다")
    void preparesAndCleans() {
        Long existing = memoryService.create(user, MemoryScope.USER, "원래 있던 기억", "본문", false).id();

        assertThat(actions.prepare(user, question(PREFERENCE, ARCHIVED), trail)).isNull();

        assertThat(made).extracting(MadeThing::kind).containsExactly(EvalMadeCleaner.MEMORY, EvalMadeCleaner.MEMORY);
        assertThat(trail.prepared()).as("정리 후보가 고르는 개인 요령의 차례와 섞이지 않는다").isEmpty();
        Memory preference = memories.findById(trail.preparedMemories().getFirst()).orElseThrow();
        assertThat(preference.title()).isEqualTo(PREFERENCE.title());
        assertThat(preference.content()).isEqualTo(PREFERENCE.content());
        assertThat(preference.collection()).isEqualTo("career");
        assertThat(preference.kinds().values()).containsExactly(MemoryKind.ROLE_PREFERENCE);
        assertThat(preference.retrieval()).isEqualTo(MemoryRetrieval.SEARCH);
        assertThat(preference.status()).isEqualTo(MemoryStatus.ACCEPTED);
        Memory archived = memories.findById(trail.preparedMemories().getLast()).orElseThrow();
        assertThat(archived.retrieval()).isEqualTo(MemoryRetrieval.ARCHIVE);
        assertThat(archived.kinds()).isEqualTo(MemoryKinds.NONE);

        assertThat(cleaner.clean(user, made, true)).isTrue();
        assertThat(cleaner.clean(user, made, true)).as("다시 비워도 끝난다").isTrue();
        assertThat(trail.preparedMemories()).allSatisfy(id -> assertThat(memories.findById(id)).isEmpty());
        assertThat(memories.findById(existing)).isPresent();
        assertThat(actions.prepare(user, question(PREFERENCE, ARCHIVED), trail)).isNull();
    }


    @Test
    @DisplayName("둘째 기억을 만들지 못하면 까닭을 내고, 비우기가 앞에서 만든 기억만 지우며 제목이 같던 원래 기억은 남긴다")
    void cleansPartlyPrepared() {
        Long existing = memoryService.create(user, MemoryScope.USER, ARCHIVED.title(), "사람이 적은 본문", false).id();

        assertThat(actions.prepare(user, question(PREFERENCE, ARCHIVED), trail)).isEqualTo("기억 2 을 준비하지 못했어요 MEMORY_DOCUMENT_EXISTS");

        assertThat(made).hasSize(1);
        assertThat(cleaner.clean(user, made, false)).isTrue();
        assertThat(memories.findById(trail.preparedMemories().getFirst())).isEmpty();
        assertThat(memories.findById(existing)).isPresent();
    }


    @Test
    @DisplayName("문항의 대화가 지워 지우기 대기로 남은 기억도 비우기가 줄까지 지운다")
    void cleansForgottenMemory() {
        assertThat(actions.prepare(user, question(PREFERENCE), trail)).isNull();
        Long id = trail.preparedMemories().getFirst();
        transactions.executeWithoutResult(status -> {
            Memory memory = memories.findByIdForUpdate(id).orElseThrow();
            memory.changeStatus(MemoryStatus.FORGOTTEN, Instant.now());
            memories.save(memory);
        });
        assertThat(evalMemories.kinds(user, CONVERSATION, trail).prepared()).as("지운 기억은 종류 없음과 다르다").containsExactly(Optional.empty());

        assertThat(cleaner.clean(user, made, false)).isTrue();

        assertThat(memories.findById(id)).isEmpty();
    }


    @Test
    @DisplayName("문항의 대화가 준비한 기억을 새 기억에 합쳤으면 판정은 사라진 것으로 읽고, 비우기가 옛 기억의 줄까지 지운다")
    void cleansMergedMemory() {
        assertThat(actions.prepare(user, question(PREFERENCE), trail)).isNull();
        Long id = trail.preparedMemories().getFirst();
        MemoryRememberResult merged = captureService.remember(user, MemoryAccess.of(Set.of("core", "career")), new MemoryRememberRequest(
            "합친 역할 선호", "백엔드 일을 원격으로 찾는다.", null, "career", null, 8_300_101L, CONVERSATION, false, List.of(id), List.of()));
        assertThat(merged.replaced()).containsExactly(id);
        assertThat(evalMemories.kinds(user, CONVERSATION, trail).prepared()).containsExactly(Optional.empty());

        assertThat(cleaner.clean(user, made, false)).isTrue();

        assertThat(memories.findById(id)).isEmpty();
        assertThat(memories.findById(merged.memoryId())).as("대화가 만든 기억은 대화 비우기의 몫이다").isPresent();
    }


    @Test
    @DisplayName("기억을 만든 뒤 번호를 적지 못하면 방금 만든 기억을 그 자리에서 지우고 원래 까닭을 낸다")
    void erasesMemoryWhoseNumberWasNotRecorded() {
        trail.recordsTo(thing -> {
            throw new IllegalStateException("the run has ended");
        });

        assertThatThrownBy(() -> actions.prepare(user, question(PREFERENCE), trail)).isInstanceOf(IllegalStateException.class).hasMessage("the run has ended");

        assertThat(memories.findByScopeAndOwnerUserIdAndStatusOrderByIdAsc(MemoryScope.USER, user.id(), MemoryStatus.ACCEPTED)).isEmpty();
    }


    @Test
    @DisplayName("판정은 준비한 기억의 바뀐 종류와 그 대화가 저장한 기억의 종류를 읽고, 다른 대화의 저장은 읽지 않는다")
    void readsCurrentKinds() {
        assertThat(actions.prepare(user, question(PREFERENCE, ARCHIVED), trail)).isNull();
        transactions.executeWithoutResult(
            status -> memories.updateKinds(trail.preparedMemories().getFirst(), new MemoryKinds(List.of(MemoryKind.INTERVIEW))));
        savedBy(CONVERSATION, "저장한 경력", MemoryKind.CAREER);
        savedBy(CONVERSATION + 1, "다른 대화의 이력서", MemoryKind.RESUME);

        SavedKinds kinds = evalMemories.kinds(user, CONVERSATION, trail);

        assertThat(kinds.prepared()).containsExactly(Optional.of(new MemoryKinds(List.of(MemoryKind.INTERVIEW))), Optional.of(MemoryKinds.NONE));
        assertThat(kinds.saved()).containsExactly(new MemoryKinds(List.of(MemoryKind.CAREER)));
    }


    @Test
    @DisplayName("평가 표시가 없는 사람 계정으로는 기억을 만들지도 지우지도 못하고, 만들려던 줄이 남지 않는다")
    void refusesPersonAccount() {
        CurrentUser person = userOf("person");
        Long own = memoryService.create(person, MemoryScope.USER, "사람의 기억", "본문", false).id();

        assertThatThrownBy(() -> prepared.prepare(person, new EvaluationMemory("준비", "본문", "career", MemoryKinds.NONE, false)))
            .isInstanceOfSatisfying(ApiException.class, ex -> assertThat(ex.code()).isEqualTo(ErrorCode.FORBIDDEN));
        assertThatThrownBy(() -> prepared.erase(person, own))
            .isInstanceOfSatisfying(ApiException.class, ex -> assertThat(ex.code()).isEqualTo(ErrorCode.FORBIDDEN));
        assertThat(cleaner.clean(person, List.of(new MadeThing(EvalMadeCleaner.MEMORY, own.toString())), true)).isFalse();

        assertThat(memories.findByScopeAndOwnerUserIdAndStatusOrderByIdAsc(MemoryScope.USER, person.id(), MemoryStatus.ACCEPTED))
            .extracting(Memory::id).containsExactly(own);
    }


    @Test
    @DisplayName("평가 사용자의 비우기에 사람 기억이나 그룹 기억의 번호가 들어와도 그 기억을 지우지 않는다")
    void keepsMemoriesOfOthers() {
        CurrentUser person = userOf("person");
        Long own = memoryService.create(person, MemoryScope.USER, "사람의 기억", "본문", false).id();
        Long shared = memories.save(Memory.accepted(MemoryScope.GROUP, null, GROUP, "그룹의 기억", "본문", MemoryPlacement.core(MemoryRetrieval.SEARCH),
            person.id(), Instant.now())).id();

        cleaner.clean(user, List.of(new MadeThing(EvalMadeCleaner.MEMORY, own.toString()), new MadeThing(EvalMadeCleaner.MEMORY, shared.toString())), true);

        assertThat(memories.findById(own)).isPresent();
        assertThat(memories.findById(shared)).isPresent();
    }


    private void savedBy(Long conversationId, String title, MemoryKind kind) {
        Memory saved = memories.save(Memory.remembered(user.id(), title, "본문", new MemoryPlacement("career", MemoryRetrieval.SEARCH), null, Instant.now())
            .kinds(new MemoryKinds(List.of(kind))));
        captures.save(MemoryCapture.of(saved.id(), user.id(), conversationId, 1L, MemoryCaptureKind.CREATED, saved.revision(), null, false));
    }


    private CurrentUser userOf(String name) {
        AppUser saved = users.save(AppUser.of(name + "-" + UUID.randomUUID() + "@quality.invalid", "평가 준비 시험", GROUP, UserRole.MEMBER));
        return new CurrentUser(saved.id(), saved.email(), saved.displayName(), saved.groupId(), saved.role());
    }


    private static EvalQuestion question(EvalMemorySetup... items) {
        return new EvalQuestion("q", "tag", List.of(new EvalTurn("공고를 추천해 줘", null, null)), null, false, null, null,
            new EvalSetup(null, null, null, List.of(items)));
    }
}
