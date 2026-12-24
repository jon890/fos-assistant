package com.bifos.assistant.memory;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.bifos.assistant.agent.domain.Agent;
import com.bifos.assistant.agent.domain.type.AgentVisibility;
import com.bifos.assistant.agent.domain.type.CostMode;
import com.bifos.assistant.agent.domain.type.CredentialScope;
import com.bifos.assistant.agent.infra.AgentMemoryCollectionRepository;
import com.bifos.assistant.agent.infra.AgentRepository;
import com.bifos.assistant.context.application.ContextAssembler;
import com.bifos.assistant.memory.application.KnowledgeDocuments;
import com.bifos.assistant.memory.application.MemoryCaptureService;
import com.bifos.assistant.memory.application.MemoryService;
import com.bifos.assistant.memory.application.dto.KnowledgeArchiveRequest;
import com.bifos.assistant.memory.application.dto.KnowledgeProposal;
import com.bifos.assistant.memory.application.dto.KnowledgeResult;
import com.bifos.assistant.memory.application.dto.KnowledgeResult.Outcome;
import com.bifos.assistant.memory.application.dto.KnowledgeWriteRequest;
import com.bifos.assistant.memory.application.dto.MemoryAccess;
import com.bifos.assistant.memory.domain.MemoryCollection;
import com.bifos.assistant.memory.domain.MemoryPlacement;
import com.bifos.assistant.memory.domain.MemoryProvenance.Kind;
import com.bifos.assistant.memory.domain.MemoryProvenance.Mark;
import com.bifos.assistant.memory.domain.entity.MemoryCapture;
import com.bifos.assistant.memory.domain.entity.Memory;
import com.bifos.assistant.memory.domain.type.MemoryEntryType;
import com.bifos.assistant.memory.domain.type.MemoryCaptureKind;
import com.bifos.assistant.memory.domain.type.MemoryRetrieval;
import com.bifos.assistant.memory.domain.type.MemoryScope;
import com.bifos.assistant.memory.domain.type.MemoryStatus;
import com.bifos.assistant.memory.infra.MemoryCaptureRepository;
import com.bifos.assistant.memory.infra.MemoryRepository;
import com.bifos.assistant.shared.auth.CurrentUser;
import com.bifos.assistant.shared.domain.type.UserRole;
import com.bifos.assistant.shared.error.ApiException;
import com.bifos.assistant.shared.error.ErrorCode;
import com.bifos.assistant.testsupport.BackendIntegrationTest;
import java.time.Instant;
import java.util.List;
import java.util.Set;
import java.util.concurrent.atomic.AtomicLong;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;

/**
 * 지식 문서의 바로 쓰기와 출처 표시, 남아 있던 제안과 거절 줄을 만난 쓰기, 고치기와 보관 제안을 받아들일 때의 key 옮기기, 되돌리기를 확인한다
 * (docs/features/proactive/personal-knowledge/spec.md 의 REQ2, REQ3, REQ6, docs/features/memory/memory-capture-rules/spec.md 의 REQ2, REQ5).
 */
@BackendIntegrationTest
class KnowledgeDocumentsTest {

    private static final CurrentUser DAD = new CurrentUser(1L, "dad@example.com", "dad", 1L, UserRole.ADMIN);
    private static final CurrentUser KID = new CurrentUser(2L, "kid@example.com", "kid", 1L, UserRole.MEMBER);
    private static final String AGENT_CODE = "knowledge-documents-test";
    private static final AtomicLong EXECUTIONS = new AtomicLong(910_000L);

    @Autowired
    KnowledgeDocuments knowledge;

    @Autowired
    MemoryService memories;

    @Autowired
    MemoryCaptureService captureService;

    @Autowired
    MemoryRepository repository;

    @Autowired
    MemoryCaptureRepository captures;

    @Autowired
    ContextAssembler assembler;

    @Autowired
    AgentRepository agents;

    @Autowired
    AgentMemoryCollectionRepository grants;

    @Autowired
    JdbcTemplate jdbc;

    private Long agentId;


    @BeforeEach
    void setUp() {
        captures.deleteAll();
        repository.deleteAll();
        agentId = agents.findByCode(AGENT_CODE).orElseGet(() -> agents.save(Agent.of(
            AGENT_CODE, "지식 쓰기 검사", AGENT_CODE, "http://runtime.test/p/" + AGENT_CODE,
            CostMode.API, CredentialScope.DEDICATED, AgentVisibility.GROUP, null))).id();
        grants.deleteAll(grants.findByIdAgentId(agentId));
    }


    private KnowledgeResult write(String key, String title, String content, Long memoryId) {
        return knowledge.write(DAD, new KnowledgeWriteRequest(key, title, content, memoryId, EXECUTIONS.incrementAndGet(), 77L, false, List.of()));
    }


    /** 건강 영역까지 받는 에이전트처럼 영역을 골라 쓴다. */
    private KnowledgeResult writeIn(String collection, String key, String title, String content, Long memoryId, String summary) {
        return knowledge.write(DAD, MemoryAccess.of(Set.of("core", "health", MemoryCollection.KNOWLEDGE.key())),
            new KnowledgeWriteRequest(key, title, content, memoryId, EXECUTIONS.incrementAndGet(), 77L, false, List.of(), summary, List.of(), collection),
            null);
    }


    private KnowledgeResult archive(Long memoryId) {
        return knowledge.archive(DAD, MemoryAccess.of(Set.of("core", MemoryCollection.KNOWLEDGE.key())), new KnowledgeArchiveRequest(memoryId, EXECUTIONS.incrementAndGet(), 77L, false));
    }


    /**
     * 이 기능 전에 에이전트가 남긴 제안을 만든다. 지금 에이전트는 제안을 만들지 않지만 남은 제안은 사람이 화면에서 받아들인다(스펙 DECISION42).
     *
     * @param target 고치기나 보관 제안이면 대신할 문서, 새 문서 제안이면 null
     */
    private Long leftoverProposal(String key, String title, String content, Memory target, MemoryRetrieval retrieval) {
        long execution = EXECUTIONS.incrementAndGet();
        Memory saved = repository.save(Memory.proposed(DAD.id(), title, content,
            new MemoryPlacement(MemoryCollection.KNOWLEDGE.key(), retrieval), execution, null, Instant.now()).asDocument(key));
        captures.save(MemoryCapture.of(saved.id(), DAD.id(), 77L, execution, MemoryCaptureKind.PROPOSED,
            target == null ? null : target.revision(), null, false).replacing(target == null ? List.of() : List.of(target.id())));
        return saved.id();
    }


    private String context() {
        String instructions = assembler.assemble(DAD, agentId).instructions();
        return instructions == null ? "" : instructions;
    }


    private Memory memory(Long id) {
        return repository.findById(id).orElseThrow();
    }


    private Long captureOf(Long memoryId, MemoryCaptureKind kind) {
        return captures.findFirstByMemoryIdAndKindOrderByIdDesc(memoryId, kind).orElseThrow().id();
    }


    private static void assertCode(Runnable action, ErrorCode code) {
        assertThatThrownBy(action::run).isInstanceOfSatisfying(ApiException.class, e -> assertThat(e.code()).isEqualTo(code));
    }


    @Test
    @DisplayName("바로 쓴 지식 문서는 다음 조립에 있고 기록을 되돌리면 없다")
    void directWriteIsInjectedAndUndoRemovesIt() {
        KnowledgeResult created = write("moving", "이사 준비", "다음 달 15일까지 이사 준비", null);

        assertThat(created.outcome()).isEqualTo(Outcome.CREATED);
        Memory stored = memory(created.memoryId());
        assertThat(stored.scope()).isEqualTo(MemoryScope.USER);
        assertThat(stored.collection()).isEqualTo(MemoryCollection.KNOWLEDGE.key());
        assertThat(stored.documentKey()).isEqualTo("moving");
        assertThat(context()).contains("이사 준비");

        captureService.undo(DAD, captureOf(created.memoryId(), MemoryCaptureKind.CREATED));
        assertThat(repository.findById(created.memoryId())).isEmpty();
        assertThat(context()).doesNotContain("이사 준비");
    }


    @Test
    @DisplayName("바깥 글을 읽은 대화에서 쓴 문서도 바로 쓰이고 출처 표시가 남는다. 대화로 고쳐도 남고 사람이 화면에서 고치면 사라진다")
    void externalWriteIsDirectWithProvenance() {
        Mark external = new Mark(Kind.EXTERNAL, 77L, 1L, Instant.parse("2026-12-04T00:00:00Z"));
        Long id = knowledge.write(DAD, new KnowledgeWriteRequest("interview", "면접", "면접은 12월 10일", null, EXECUTIONS.incrementAndGet(), 77L,
            true, List.of(external))).memoryId();

        assertThat(memory(id).status()).isEqualTo(MemoryStatus.ACCEPTED);
        assertThat(memory(id).provenance().marks()).containsExactly(external);
        assertThat(write(null, "면접", "면접은 12월 11일", id).outcome()).isEqualTo(Outcome.UPDATED);
        assertThat(memory(id).provenance().marks()).containsExactly(external);
        assertThat(context()).contains("면접");

        memories.reviseDocument(DAD, id, "사람이 화면에서 고친 본문", memory(id).revision());
        assertThat(memory(id).provenance().isEmpty()).isTrue();
    }


    @Test
    @DisplayName("요약이 있는 지식 문서를 사람이 화면에서 고치면 옛 사실이 든 요약을 비우고, 본문이 그대로면 요약도 그대로다")
    void screenEditClearsSummary() {
        Long id = knowledge.write(DAD, new KnowledgeWriteRequest("moving", "이사", "이사는 3월 2일", null, EXECUTIONS.incrementAndGet(), 77L,
            false, List.of(), "3월 2일 이사")).memoryId();
        assertThat(memory(id).summary()).isEqualTo("3월 2일 이사");

        memories.reviseDocument(DAD, id, "이사는 3월 2일", memory(id).revision());
        assertThat(memory(id).summary()).isEqualTo("3월 2일 이사");

        memories.reviseDocument(DAD, id, "이사는 3월 9일로 미뤘다", memory(id).revision());
        assertThat(memory(id).summary()).isEmpty();
        assertThat(context()).doesNotContain("3월 2일 이사");
    }


    @Test
    @DisplayName("같은 key 의 남은 제안은 본문이 같으면 받아들이고 되돌리면 제안으로 돌아가며, 본문이 다르면 지우고 이번 본문으로 새로 만든다")
    void leftoverProposalWithSameKey() {
        Long same = leftoverProposal("moving", "이사 업체 견적", "견적을 비교한다", null, MemoryRetrieval.SEARCH);
        KnowledgeResult accepted = write("moving", "이사 업체 견적", "견적을 비교한다", null);
        assertThat(accepted.outcome()).isEqualTo(Outcome.CREATED);
        assertThat(accepted.memoryId()).isEqualTo(same);
        assertThat(memory(same).status()).isEqualTo(MemoryStatus.ACCEPTED);
        captureService.undo(DAD, captures.findFirstByMemoryIdAndKindOrderByIdDesc(same, MemoryCaptureKind.CREATED).orElseThrow().id());
        assertThat(memory(same).status()).isEqualTo(MemoryStatus.PROPOSED);
        assertThat(memory(same).content()).isEqualTo("견적을 비교한다");

        Long differs = leftoverProposal("exam", "시험", "다음 주 시험", null, MemoryRetrieval.SEARCH);
        KnowledgeResult created = write("exam", "시험", "다음 주 수요일 시험", null);
        assertThat(created.outcome()).isEqualTo(Outcome.CREATED);
        assertThat(repository.findById(differs)).isEmpty();
        assertThat(memory(created.memoryId()).content()).isEqualTo("다음 주 수요일 시험");
    }


    @Test
    @DisplayName("받아들인 새 문서 제안은 실린다. 같은 key 의 받아들인 문서가 있으면 고치라고 답한다")
    void acceptedProposalIsInjectedAndSameKeyAsksForUpdate() {
        Long proposed = leftoverProposal("moving", "이사 준비", "다음 달 이사", null, MemoryRetrieval.SEARCH);

        memories.accept(DAD, proposed);

        assertThat(context()).contains("이사 준비");
        KnowledgeResult again = write("moving", "다른 제목", "다른 본문", null);
        assertThat(again.outcome()).isEqualTo(Outcome.KEY_EXISTS);
        assertThat(again.memoryId()).isEqualTo(proposed);
    }


    @Test
    @DisplayName("바로 보관한 문서는 실리지 않고 되돌리면 돌아온다")
    void directArchiveAndUndo() {
        Long id = write("moving", "이사 준비", "다음 달 이사", null).memoryId();

        assertThat(archive(id).outcome()).isEqualTo(Outcome.ARCHIVED);
        assertThat(memory(id).retrieval()).isEqualTo(MemoryRetrieval.ARCHIVE);
        assertThat(context()).doesNotContain("이사 준비");
        assertCode(() -> memories.bodyFor(DAD, memories.accessOf(agentId), id), ErrorCode.MEMORY_NOT_FOUND);
        assertThat(archive(id).outcome()).isEqualTo(Outcome.ALREADY_ARCHIVED);

        captureService.undo(DAD, captureOf(id, MemoryCaptureKind.ARCHIVED));
        assertThat(memory(id).retrieval()).isEqualTo(MemoryRetrieval.SEARCH);
        assertThat(context()).contains("이사 준비");
    }


    @Test
    @DisplayName("보관한 문서와 같은 key 로 다른 글을 쓰면 고칠 번호를 주지 않고, 옛 문서는 그대로 둔 채 다른 key 로는 새로 만든다")
    void archivedDocumentKeyAsksForAnotherKey() {
        Long old = write("next-step-purchase-accountbook", "이어서 할 일: 가계부", "구매 뒤 가계부 등록을 제안한다", null).memoryId();
        archive(old);

        KnowledgeResult same = write("next-step-purchase-accountbook", "이어서 할 일: 가계부", "구매 뒤 가계부 등록을 다시 제안한다", null);
        KnowledgeResult other = write("next-step-purchase-accountbook-2", "이어서 할 일: 가계부", "구매 뒤 가계부 등록을 다시 제안한다", null);

        assertThat(same.outcome()).isEqualTo(Outcome.KEY_EXISTS);
        assertThat(same.memoryId()).isNull();
        assertThat(other.outcome()).isEqualTo(Outcome.CREATED);
        assertThat(other.memoryId()).isNotEqualTo(old);
        assertThat(memory(old).retrieval()).isEqualTo(MemoryRetrieval.ARCHIVE);
        assertThat(memory(old).content()).isEqualTo("구매 뒤 가계부 등록을 제안한다");
    }


    @Test
    @DisplayName("남의 문서, 일반 기억 항목, 받지 않는 영역의 문서는 고치거나 보관할 대상이 아니다")
    void targetsOnlyOwnKnowledgeDocuments() {
        Long kids = knowledge.write(KID, new KnowledgeWriteRequest("exam", "기말 시험", "다음 주 시험", null, 1L, 78L, false, List.of())).memoryId();
        Long plain = memories.create(DAD, MemoryScope.USER, "일반 기억", "본문", false).id();
        Long other = memories.createDocument(DAD, "core", "profile", "프로필", "본문").id();

        assertThat(write(null, "고침", "고친 본문", kids).outcome()).isEqualTo(Outcome.TARGET_NOT_FOUND);
        assertThat(write(null, "고침", "고친 본문", plain).outcome()).isEqualTo(Outcome.TARGET_NOT_FOUND);
        assertThat(write(null, "고침", "고친 본문", other).outcome()).isEqualTo(Outcome.TARGET_NOT_FOUND);
        assertThat(archive(kids).outcome()).isEqualTo(Outcome.TARGET_NOT_FOUND);
    }


    @Test
    @DisplayName("모델이 고른 받는 영역에 이슈 문서를 만들고 요약과 함께 다음 조립의 요약 구역에 그 영역 key 로 든다")
    void writesIssueDocumentInChosenArea() {
        KnowledgeResult created = writeIn("health", "ankle-sprain", "발목 염좌", "왼쪽 발목 인대가 늘어나 반깁스를 했다", null, "반깁스 중, 다음 주 재진");

        assertThat(created.outcome()).isEqualTo(Outcome.CREATED);
        Memory stored = memory(created.memoryId());
        assertThat(stored.collection()).isEqualTo("health");
        assertThat(stored.entryType()).isEqualTo(MemoryEntryType.DOCUMENT);
        assertThat(stored.summary()).isEqualTo("반깁스 중, 다음 주 재진");
    }


    @Test
    @DisplayName("받지 않는 영역과 작업 지식 영역에는 새 문서를 만들지 않고 영역을 다시 고르라고 답한다")
    void refusesAreasNotReceived() {
        assertThat(writeIn("finance", "budget", "예산", "이번 달 예산", null, null).outcome()).isEqualTo(Outcome.COLLECTION_NOT_ALLOWED);
        assertThat(writeIn("task-knowledge", "site-tip", "요령", "본문", null, null).outcome()).isEqualTo(Outcome.COLLECTION_NOT_ALLOWED);
        assertThat(repository.findAll()).isEmpty();
    }


    @Test
    @DisplayName("사람이 화면에서 만든 받는 영역의 문서를 memory_id 로 고치면 같은 문서의 본문과 요약이 바뀐다")
    void updatesScreenDocumentByMemoryId() {
        Long screen = memories.createDocument(DAD, "health", "knee", "무릎 통증", "계단에서 아프다").id();

        KnowledgeResult updated = writeIn(null, null, "무릎 통증", "계단에서 아프고 병원 예약을 했다", screen, "병원 예약함");

        assertThat(updated.outcome()).isEqualTo(Outcome.UPDATED);
        assertThat(updated.memoryId()).isEqualTo(screen);
        assertThat(memory(screen).content()).contains("병원 예약");
        assertThat(memory(screen).summary()).isEqualTo("병원 예약함");
        assertThat(memory(screen).collection()).isEqualTo("health");
    }


    @Test
    @DisplayName("같은 사용자의 다른 영역에 같은 key 의 문서가 있으면 만들지 않고, 받는 영역이면 그 번호를, 받지 않는 영역이면 번호 없이 알린다")
    void refusesSameKeyInOtherArea() {
        Long known = writeIn("core", "ankle", "발목", "본문", null, null).memoryId();
        Long hidden = memories.createDocument(DAD, "finance", "insurance", "보험", "본문").id();

        KnowledgeResult visible = writeIn("health", "ankle", "발목 염좌", "본문", null, null);
        KnowledgeResult unseen = writeIn("health", "insurance", "보험 청구", "본문", null, null);

        assertThat(visible.outcome()).isEqualTo(Outcome.KEY_EXISTS);
        assertThat(visible.memoryId()).isEqualTo(known);
        assertThat(unseen.outcome()).isEqualTo(Outcome.KEY_EXISTS);
        assertThat(unseen.memoryId()).isNull();
        assertThat(repository.findAll()).extracting(Memory::id).containsExactlyInAnyOrder(known, hidden);
    }


    @Test
    @DisplayName("건강처럼 민감한 주제를 바로 쓰고 한 실행으로 지식 문서를 네 개 남긴다")
    void writesFourDocumentsInOneExecution() {
        assertThat(write("health", "허리 치료", "요즘 허리 디스크 치료 중", null).outcome()).isEqualTo(Outcome.CREATED);

        long execution = EXECUTIONS.incrementAndGet();
        for (int i = 0; i < 4; i++) {
            KnowledgeResult result = knowledge.write(
                DAD, new KnowledgeWriteRequest("goal-" + i, "목표 " + i, "본문 " + i, null, execution, 77L, false, List.of()));
            assertThat(result.outcome()).isEqualTo(Outcome.CREATED);
        }
    }


    @Test
    @DisplayName("보관한 문서의 고치기 제안을 받아들여도 보관한 채로 남는다")
    void updateProposalKeepsArchive() {
        Long old = write("moving", "이사 준비", "다음 달 이사", null).memoryId();
        archive(old);

        Long proposed = leftoverProposal(null, "이사 준비", "이사 끝, 정산만 남음", memory(old), MemoryRetrieval.ARCHIVE);
        assertThat(knowledge.proposalOf(memory(proposed))).isEqualTo(new KnowledgeProposal(KnowledgeProposal.Kind.UPDATE, old));
        memories.accept(DAD, proposed);

        assertThat(memory(proposed).retrieval()).isEqualTo(MemoryRetrieval.ARCHIVE);
        assertThat(context()).doesNotContain("이사 준비");
    }


    @Test
    @DisplayName("문서를 고칠 때는 요청의 제목이 아니라 남을 제목과 새 본문으로 비밀값을 본다")
    void reviseChecksKeptTitleForSecrets() {
        Long id = write("salary-account", "급여 계좌", "월급 받는 곳을 적는다", null).memoryId();

        assertThat(write(null, "급여 정보", "123456-78-901234", id).outcome()).isEqualTo(Outcome.SECRET_REFUSED);
        assertThat(memory(id).content()).isEqualTo("월급 받는 곳을 적는다");
    }


    @Test
    @DisplayName("같은 key 의 남은 제안을 받아들일 때는 남을 제안의 제목으로 비밀값을 보고 비밀값이면 제안으로 둔다")
    void leftoverProposalChecksKeptTitleForSecrets() {
        Long proposal = leftoverProposal("salary", "급여 계좌", "123456-78-901234", null, MemoryRetrieval.SEARCH);

        assertThat(write("salary", "급여 정보", "123456-78-901234", null).outcome()).isEqualTo(Outcome.SECRET_REFUSED);
        assertThat(memory(proposal).status()).isEqualTo(MemoryStatus.PROPOSED);
    }


    @Test
    @DisplayName("풀지 못한 같은 key 의 제안은 지우지 않고 암호화를 쓸 수 없다고 답한다")
    void unreadableLeftoverProposalIsKept() {
        // 그 사용자의 데이터 key 로 묶인 줄이어야 깬 제목을 풀지 못한다. 바로 쓴 문서가 그 key 를 만든다
        Long sealed = write("sealed-plan", "묶인 계획", "묶인 본문", null).memoryId();
        Long proposal = leftoverProposal("broken-plan", "깨질 계획", "옛 본문", null, MemoryRetrieval.SEARCH);
        jdbc.update("UPDATE memory SET title = 'v1.AAAAAAAAAAAAAAAA.AAAA', data_key_id = (SELECT data_key_id FROM memory WHERE id = ?) WHERE id = ?",
            sealed, proposal);

        assertThat(write("broken-plan", "새 계획", "새 본문", null).outcome()).isEqualTo(Outcome.ENCRYPTION_UNAVAILABLE);
        assertThat(repository.findById(proposal)).isPresent();
    }
}
