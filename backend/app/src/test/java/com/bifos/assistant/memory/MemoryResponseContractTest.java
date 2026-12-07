package com.bifos.assistant.memory;

import static org.assertj.core.api.Assertions.assertThat;
import static com.bifos.assistant.shared.contract.OpenApiResponseContract.matchesContract;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;
import static org.springframework.http.MediaType.APPLICATION_JSON;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.bifos.assistant.context.application.ContextAssembler;
import java.util.Set;
import java.time.Duration;
import com.bifos.assistant.memory.infra.MemoryCaptureRepository;
import com.bifos.assistant.memory.domain.type.MemoryCaptureKind;
import com.bifos.assistant.memory.application.dto.MemoryRememberResult;
import com.bifos.assistant.memory.application.dto.MemoryRememberRequest;
import com.bifos.assistant.memory.application.dto.MemoryAccess;
import com.bifos.assistant.memory.application.MemoryCaptureService;
import com.bifos.assistant.feedback.application.MaintenanceEventLog;
import com.bifos.assistant.memory.application.KnowledgeDocuments;
import com.bifos.assistant.memory.application.MemoryArchiving;
import com.bifos.assistant.memory.application.MemoryForgetting;
import com.bifos.assistant.memory.application.MemoryProvenanceLinks;
import com.bifos.assistant.memory.application.MemoryMerges;
import com.bifos.assistant.memory.application.MemoryService;
import com.bifos.assistant.memory.application.MemorySources;
import com.bifos.assistant.memory.domain.MemoryCollection;
import com.bifos.assistant.memory.domain.MemoryProvenance;
import com.bifos.assistant.memory.domain.type.MemoryStatus;
import com.bifos.assistant.memory.domain.type.MemoryScope;
import com.bifos.assistant.memory.infra.MemoryRepository;
import com.bifos.assistant.memory.maintenance.application.MemoryMaintenanceService;
import com.bifos.assistant.memory.maintenance.presentation.MemoryMaintenanceController;
import com.bifos.assistant.memory.presentation.MemoryController;
import com.bifos.assistant.memory.presentation.MemoryDocumentController;
import com.bifos.assistant.shared.auth.CurrentUser;
import com.bifos.assistant.shared.auth.CurrentUserProvider;
import com.bifos.assistant.shared.domain.type.UserRole;
import com.bifos.assistant.shared.error.GlobalExceptionHandler;
import com.bifos.assistant.testsupport.BackendIntegrationTest;
import java.time.Instant;
import java.util.List;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.json.JsonMapper;

@BackendIntegrationTest
@Transactional
class MemoryResponseContractTest {

    private static final CurrentUser USER = new CurrentUser(1L, "memory-contract@example.test", "계약 검사", 1L, UserRole.ADMIN);
    private static final String MEMORIES = "/api/v1/memories";
    private static final String DOCUMENTS = "/api/v1/memory-documents";
    private static final String CANDIDATES = "/api/v1/memory/maintenance-candidates";

    @Autowired
    MemoryService memories;

    @Autowired
    MemoryMerges merges;

    @Autowired
    MemoryCaptureService captureService;

    @Autowired
    MemoryCaptureRepository captures;

    @Autowired
    ContextAssembler context;

    @Autowired
    MemorySources sources;

    @Autowired
    KnowledgeDocuments knowledge;

    @Autowired
    MemoryProvenanceLinks provenance;

    @Autowired
    MemoryRepository repository;

    @Autowired
    MemoryArchiving archiving;

    @Autowired
    MemoryForgetting forgetting;

    @Autowired
    MemoryMaintenanceService maintenance;

    @Autowired
    MaintenanceEventLog maintenanceEvents;

    @Autowired
    JsonMapper json;

    private MockMvc mvc;


    @BeforeEach
    void setUp() {
        var currentUser = mock(CurrentUserProvider.class);
        when(currentUser.require()).thenReturn(USER);
        mvc = MockMvcBuilders.standaloneSetup(
            new MemoryController(memories, context, sources, currentUser, knowledge, provenance, archiving, forgetting, merges),
            new MemoryDocumentController(memories, currentUser, knowledge, provenance),
            new MemoryMaintenanceController(maintenance, currentUser))
            .setControllerAdvice(new GlobalExceptionHandler())
            .build();
    }


    @Test
    @DisplayName("기억 목록과 생성, 편집, 삭제 응답을 계약에 대조하고, 없어진 제안 받아들이기와 거절 경로는 4xx 다")
    void memoriesMatch() throws Exception {
        long id = number(mvc.perform(post(MEMORIES).contentType(APPLICATION_JSON).content("""
                {"scope":"USER","title":"계약 검사","content":"기억 내용","alwaysInject":false}
                """)), "id");
        var memory = repository.findById(id).orElseThrow();
        repository.save(memory.provenance(new MemoryProvenance(List.of(
            new MemoryProvenance.Mark(MemoryProvenance.Kind.CLEANUP, null, null, Instant.parse("2026-12-01T00:00:00Z"))))));
        mvc.perform(get(MEMORIES)).andExpect(status().isOk()).andExpect(matchesContract("memory"));
        mvc.perform(patch(MEMORIES + "/{id}", id).contentType(APPLICATION_JSON).content("""
                {"content":"바꾼 내용","alwaysInject":true}
                """)).andExpect(status().isOk()).andExpect(matchesContract("memory"));

        // 검토할 기억의 받아들이기와 거절은 없다. 남은 제안은 하루 정리가 처리한다(기억 저장 기준 스펙 REQ2)
        var proposed = memories.proposeUser(USER, "남은 제안", "내용", 1L);
        mvc.perform(post(MEMORIES + "/{id}/accept", proposed.id())).andExpect(status().is4xxClientError());
        mvc.perform(post(MEMORIES + "/{id}/reject", proposed.id())).andExpect(status().is4xxClientError());
        assertThat(repository.findById(proposed.id()).orElseThrow().status()).isEqualTo(MemoryStatus.PROPOSED);
        mvc.perform(delete(MEMORIES + "/{id}", id)).andExpect(status().isOk()).andExpect(matchesContract("memory"));
    }


    @Test
    @DisplayName("목록 응답의 merge 칸은 되돌릴 수 있는 합치기로 만든 새 기억에만 기록 번호, 돌아올 옛 기억 수, 24시간 뒤 마감을 내고 계약에 맞는다")
    void listMergeMatches() throws Exception {
        Long first = remember("계약 아침", "아침에 걷는다", List.of()).memoryId();
        Long second = remember("계약 저녁", "저녁에 걷는다", List.of()).memoryId();
        Long merged = remember("계약 산책", "아침과 저녁에 걷는다", List.of(first, second)).memoryId();
        var capture = captures.findByMemoryIdAndKindAndUndoneAtIsNull(merged, MemoryCaptureKind.CREATED).getFirst();

        mvc.perform(get(MEMORIES)).andExpect(status().isOk()).andExpect(matchesContract("memory"))
            .andExpect(jsonPath("$[?(@.id == %d)].merge.captureId".formatted(merged)).value(capture.id().intValue()))
            .andExpect(jsonPath("$[?(@.id == %d)].merge.count".formatted(merged)).value(2))
            .andExpect(jsonPath("$[?(@.id == %d)].merge.undoableUntil".formatted(merged)).value(
                capture.createdAt().plus(Duration.ofHours(24)).toString()));
    }


    @Test
    @DisplayName("이력, 보관과 되살리기, 출처별 지우기와 되돌리기 응답을 계약에 대조한다")
    void topicApisMatch() throws Exception {
        long id = number(mvc.perform(post(MEMORIES).contentType(APPLICATION_JSON).content("""
                {"scope":"USER","title":"계약 주제","content":"처음 내용","alwaysInject":false}
                """)), "id");
        mvc.perform(patch(MEMORIES + "/{id}", id).contentType(APPLICATION_JSON).content("""
                {"content":"바꾼 내용","alwaysInject":false}
                """)).andExpect(status().isOk());
        var memory = repository.findById(id).orElseThrow();
        repository.save(memory.provenance(new MemoryProvenance(List.of(
            new MemoryProvenance.Mark(MemoryProvenance.Kind.EXTERNAL, null, null, Instant.parse("2026-12-01T00:00:00Z"))))));

        mvc.perform(get(MEMORIES + "/{id}/revisions", id)).andExpect(status().isOk()).andExpect(matchesContract("memory"));
        mvc.perform(post(MEMORIES + "/{id}/archive", id)).andExpect(status().isOk()).andExpect(matchesContract("memory"));
        mvc.perform(post(MEMORIES + "/{id}/restore", id)).andExpect(status().isOk()).andExpect(matchesContract("memory"));
        mvc.perform(post(MEMORIES + "/forget-by-provenance").contentType(APPLICATION_JSON).content("""
                {"kind":"EXTERNAL"}
                """)).andExpect(status().isOk()).andExpect(matchesContract("memory"));
        mvc.perform(post(MEMORIES + "/forget-by-provenance/undo").contentType(APPLICATION_JSON).content("""
                {"ids":[%d]}
                """.formatted(id))).andExpect(status().isOk()).andExpect(matchesContract("memory"));
        mvc.perform(get(MEMORIES + "/forget-by-provenance")).andExpect(status().isOk()).andExpect(matchesContract("memory"));
    }


    @Test
    @DisplayName("문서와 collection 응답을 계약에 대조하고 문서 목록에는 본문이 없는지 본다")
    void documentsMatch() throws Exception {
        mvc.perform(get("/api/v1/memory-collections")).andExpect(status().isOk()).andExpect(matchesContract("memory"));
        long id = number(mvc.perform(post(DOCUMENTS).contentType(APPLICATION_JSON).content("""
                {"collection":"%s","documentKey":"response-contract","title":"계약 문서","content":"문서 본문"}
                """.formatted(MemoryCollection.KNOWLEDGE.key()))), "id");
        mvc.perform(get(DOCUMENTS)).andExpect(status().isOk()).andExpect(matchesContract("memory"))
            .andExpect(jsonPath("$[*].content").isEmpty());
        long revision = number(mvc.perform(get(DOCUMENTS + "/{id}", id)), "revision");
        long revised = number(mvc.perform(put(DOCUMENTS + "/{id}", id).contentType(APPLICATION_JSON).content("""
                {"content":"고친 문서 본문","expectedRevision":%d}
                """.formatted(revision))), "revision");
        long archived = number(mvc.perform(post(DOCUMENTS + "/{id}/archive", id).contentType(APPLICATION_JSON).content("""
                {"expectedRevision":%d}
                """.formatted(revised))), "revision");
        mvc.perform(post(DOCUMENTS + "/{id}/restore", id).contentType(APPLICATION_JSON).content("""
                {"expectedRevision":%d}
                """.formatted(archived))).andExpect(status().isOk()).andExpect(matchesContract("memory"));
    }


    @Test
    @DisplayName("정비 후보 목록과 본문 없는 확인 성공 및 오류 응답을 계약에 대조한다")
    void maintenanceMatches() throws Exception {
        var memory = memories.create(USER, MemoryScope.USER, "정리할 기억", "내용", false);
        var candidate = maintenanceEvents.propose(USER.id(), memory.id(), "ARCHIVE", memory.revision(),
            null, Instant.parse("2026-12-01T00:00:00Z"));
        mvc.perform(get(CANDIDATES)).andExpect(status().isOk()).andExpect(matchesContract("memory"))
            .andExpect(jsonPath("$[0].id").value(candidate.id()));
        var review = put(CANDIDATES + "/{id}/review", candidate.id()).contentType(APPLICATION_JSON).content("""
                {"review":"CORRECT"}
                """);
        mvc.perform(review).andExpect(status().isNoContent()).andExpect(matchesContract("memory"));
        mvc.perform(review).andExpect(status().isNotFound()).andExpect(matchesContract("memory"));
    }


    private MemoryRememberResult remember(String title, String content, List<Long> replaces) {
        return captureService.remember(USER, MemoryAccess.of(Set.of("core")), new MemoryRememberRequest(
            title, content, null, null, null, 990_001L, null, false, false, replaces, List.of()));
    }


    private long number(ResultActions result, String name) throws Exception {
        byte[] body = result.andExpect(status().isOk()).andExpect(matchesContract("memory")).andReturn().getResponse().getContentAsByteArray();
        return json.readTree(body).required(name).asLong();
    }
}
