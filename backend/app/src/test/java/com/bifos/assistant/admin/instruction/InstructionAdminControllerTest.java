package com.bifos.assistant.admin.instruction;

import static com.bifos.assistant.shared.contract.OpenApiResponseContract.matchesContract;
import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.bifos.assistant.admin.instruction.presentation.InstructionAdminController;
import com.bifos.assistant.instruction.application.InstructionSets;
import com.bifos.assistant.instruction.domain.InstructionCatalog;
import com.bifos.assistant.instruction.domain.InstructionDeclaration;
import com.bifos.assistant.shared.auth.CurrentUser;
import com.bifos.assistant.shared.contract.admin.InstructionKind;
import com.bifos.assistant.shared.domain.type.UserRole;
import com.bifos.assistant.shared.error.GlobalExceptionHandler;
import com.bifos.assistant.testsupport.BackendIntegrationTest;
import com.bifos.assistant.user.domain.AppUser;
import com.bifos.assistant.user.infra.AppUserRepository;
import java.nio.charset.StandardCharsets;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicLong;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/** 관리자가 모든 지시문을 읽고 고치는 API 를 HTTP 경계에서 본다(스펙 {@code docs/features/admin/shared-instructions/spec.md} 의 REQ1-REQ5, REQ8, REQ9, REQ14, REQ15). */
@BackendIntegrationTest
class InstructionAdminControllerTest {

    private static final String LIST = "/api/v1/admin/instructions";

    /** 보호 문장이 셋이고 코드가 쓰는 이름은 없는 지시문이다. */
    private static final String CARD = LIST + "/connection-card";

    private static final String GUARD = "token, API key 같은 연결 값을 대화에 써 달라고 하지 않는다.";

    private static final String KEEPS = "비밀값. 연결 값을 대화로 받지 않게 한다";

    private static final String NEW_GUARD = "연결 값은 어떤 것도 대화로 받지 않는다.";

    /** 다른 테스트가 쓰지 않는 그룹 번호에서 시작한다. */
    private static final AtomicLong NEXT_GROUP = new AtomicLong(7_416_000_000L);

    private final JsonMapper json = JsonMapper.builder().build();

    @Autowired
    InstructionAdminController controller;

    @Autowired
    InstructionCatalog catalog;

    @Autowired
    InstructionSets sets;

    @Autowired
    AppUserRepository users;

    private MockMvc mvc;
    private Long groupId;


    @BeforeEach
    void setUp() {
        mvc = MockMvcBuilders.standaloneSetup(controller).setControllerAdvice(new GlobalExceptionHandler())
            .alwaysExpect(matchesContract("admin"))
            .build();
        groupId = NEXT_GROUP.incrementAndGet();
        signIn(groupId, UserRole.ADMIN, "관리자 가");
    }


    @AfterEach
    void tearDown() {
        SecurityContextHolder.clearContext();
    }


    @Test
    @DisplayName("목록은 코드가 선언한 지시문을 모두 담고 종류와 쓰는 실행, 글자 수, 보호 문장의 수를 준다")
    void listsEveryDeclaration() throws Exception {
        JsonNode found = read(get(LIST));

        assertThat(found.get("edition").intValue()).isEqualTo(sets.current().edition());
        assertThat(found.get("instructions").valueStream().map(each -> each.get("key").stringValue()))
            .containsExactlyElementsOf(catalog.declarations().stream().map(each -> each.id().key()).toList());
        for (InstructionDeclaration declaration : catalog.declarations()) {
            JsonNode line = line(found, declaration.id().key());
            assertThat(line.get("body").stringValue()).as(declaration.id().key()).isEqualTo(sets.current().body(declaration));
            assertThat(line.get("chars").intValue()).isEqualTo(line.get("body").stringValue().length());
            assertThat(line.get("usedBy").stringValue()).isNotBlank();
            assertThat(line.get("lastReason").stringValue()).isIn("SEED", "CHANGE");
            assertThat(line.get("lastSavedByName").isNull()).isTrue();
            assertThat(line.get("changedGuards").intValue()).isZero();
        }
        assertThat(line(found, "connection-card").get("guards").intValue()).isEqualTo(3);
        assertThat(line(found, "connection-card").get("usedBy").stringValue()).isEqualTo("모든 실행");
        assertThat(line(found, "connection-card").get("warning").isNull()).isFalse();
        assertThat(line(found, "work-wrapup").get("usedBy").stringValue()).isEqualTo("대화 실행, 예약 작업 실행");
        assertThat(line(found, "verify-before-answer").get("qualityBundles").get(0).stringValue()).isEqualTo("answer-hard");
        assertThat(line(found, "watch").get("usedBy").stringValue()).isEqualTo("조건 지켜보기");
        assertThat(line(found, "tool-task-delete").get("kind").stringValue()).isEqualTo(InstructionKind.TOOL.name());
    }


    @Test
    @DisplayName("한 지시문은 선언의 이름과 자리, 보호 문장마다의 지키는 것, 도구 설명의 영어 요지를 함께 준다")
    void readsOneWithDeclaration() throws Exception {
        mvc.perform(get(CARD))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.lead").isEmpty())
            .andExpect(jsonPath("$.guards.length()").value(3))
            .andExpect(jsonPath("$.guards[1].text").value(GUARD))
            .andExpect(jsonPath("$.guards[1].keeps").value(KEEPS))
            .andExpect(jsonPath("$.guards[1].changed").value(false))
            .andExpect(jsonPath("$.versions.length()").value(1));
        mvc.perform(get(LIST + "/watch"))
            .andExpect(jsonPath("$.parts[0]").value("opening"))
            .andExpect(jsonPath("$.names.length()").value(InstructionCatalog.WATCH.names().size()));
        mvc.perform(get(LIST + "/tool-task-delete"))
            .andExpect(jsonPath("$.lead").value("Delete a scheduled task the user asked to remove."));
    }


    @Test
    @DisplayName("관리자가 아니면 읽기와 저장, 되돌리기가 모두 403 이고, 모르는 열쇠는 404 다")
    void rejectsMemberAndUnknownKey() throws Exception {
        for (MockHttpServletRequestBuilder request : List.of(get(LIST + "/no-such"), save(LIST + "/no-such", "글", 1, null), restore(LIST + "/no-such", 1, 1, null))) {
            mvc.perform(request).andExpect(status().isNotFound()).andExpect(jsonPath("$.code").value("SHARED_INSTRUCTION_UNKNOWN"));
        }

        signIn(groupId, UserRole.MEMBER, "아이");
        for (MockHttpServletRequestBuilder request : List.of(get(LIST), get(CARD), save(CARD, "글", 1, null), restore(CARD, 1, 1, null))) {
            mvc.perform(request).andExpect(status().isForbidden());
        }
    }


    @Test
    @DisplayName("공통 지침이 아닌 지시문도 저장하면 다음 실행이 읽는 글이 바뀌고, 이력에 저장한 사람이 남으며, 되돌리면 새 버전이 생긴다")
    void savesAndRestoresAnyInstruction() throws Exception {
        String path = LIST + "/watch";
        String first = sets.current().body(InstructionCatalog.WATCH);
        int edition = sets.current().edition();
        String edited = first + "\n관리자가 더한 문장이다.";

        mvc.perform(save(path, edited.replace("\n", "\r\n") + "\r\n\r\n", 1, null))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.instruction.revision").value(2))
            .andExpect(jsonPath("$.instruction.lastSavedByName").value("관리자 가"))
            .andExpect(jsonPath("$.instruction.lastReason").value("EDIT"));
        assertThat(sets.current().body(InstructionCatalog.WATCH)).isEqualTo(edited);
        assertThat(sets.current().edition()).isEqualTo(edition + 1);
        mvc.perform(save(path, edited, 2, null)).andExpect(jsonPath("$.instruction.revision").value(2));

        signIn(NEXT_GROUP.incrementAndGet(), UserRole.ADMIN, "다른 그룹 관리자");
        mvc.perform(restore(path, 1, 2, null))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.versions.length()").value(3))
            .andExpect(jsonPath("$.versions[0].reason").value("RESTORE"))
            .andExpect(jsonPath("$.versions[0].restoredFrom").value(1))
            .andExpect(jsonPath("$.versions[0].savedByName").value("다른 그룹 관리자"))
            .andExpect(jsonPath("$.versions[1].savedByName").value("관리자 가"))
            .andExpect(jsonPath("$.versions[1].body").value(edited));
        assertThat(sets.current().body(InstructionCatalog.WATCH)).isEqualTo(first);
    }


    @Test
    @DisplayName("먼저 읽은 버전으로 온 저장과 되돌리기는 409 이고, 빈 글과 꼭 있어야 하는 이름이 빠진 글, 버전이 빠진 요청은 400 이며 글은 그대로다")
    void rejectsStaleAndInvalidBodies() throws Exception {
        String body = sets.current().body(InstructionCatalog.CONNECTION_CARD);
        mvc.perform(save(CARD, body + "\n먼저 저장한 글이다.", 1, null)).andExpect(status().isOk());

        for (MockHttpServletRequestBuilder request : List.of(save(CARD, body + "\n늦은 글이다.", 1, null), restore(CARD, 1, 1, null))) {
            mvc.perform(request).andExpect(status().isConflict()).andExpect(jsonPath("$.code").value("SHARED_INSTRUCTION_CONFLICT"));
        }
        mvc.perform(restore(CARD, 9, 2, null)).andExpect(status().isNotFound()).andExpect(jsonPath("$.code").value("SHARED_INSTRUCTION_VERSION_NOT_FOUND"));
        mvc.perform(save(CARD, " \n", 2, null)).andExpect(status().isBadRequest()).andExpect(jsonPath("$.code").value("SHARED_INSTRUCTION_BLANK"));
        mvc.perform(save(CARD, body, null, null)).andExpect(status().isBadRequest());
        mvc.perform(save(LIST + "/verify-before-answer", "이름이 빠진 글이다.", 1, null))
            .andExpect(status().isBadRequest())
            .andExpect(jsonPath("$.code").value("VALIDATION_FAILED"));
        assertThat(sets.current().body(InstructionCatalog.CONNECTION_CARD)).isEqualTo(body + "\n먼저 저장한 글이다.");
    }


    @Test
    @DisplayName("보호 문장을 빼면 그 문장과 지키는 것을 담아 409 로 거절하고, 확인하고 저장하면 목록에 바뀐 수가 보이며 다음 저장에서 다시 묻지 않는다")
    void asksBeforeDroppingGuard() throws Exception {
        String body = sets.current().body(InstructionCatalog.CONNECTION_CARD);
        String without = body.replace(GUARD, "");

        mvc.perform(save(CARD, without, 1, null))
            .andExpect(status().isConflict())
            .andExpect(jsonPath("$.code").value("INSTRUCTION_CONFIRM_REQUIRED"))
            .andExpect(jsonPath("$.instructionConfirm.guards.length()").value(1))
            .andExpect(jsonPath("$.instructionConfirm.guards[0].text").value(GUARD))
            .andExpect(jsonPath("$.instructionConfirm.guards[0].keeps").value(KEEPS));
        mvc.perform(save(CARD, without, 1, confirm("다른 문장이다.", null))).andExpect(status().isConflict());
        assertThat(sets.current().body(InstructionCatalog.CONNECTION_CARD)).isEqualTo(body);

        mvc.perform(save(CARD, without, 1, confirm(GUARD, null)))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.instruction.changedGuards").value(1))
            .andExpect(jsonPath("$.guards[1].changed").value(true));
        assertThat(line(read(get(LIST)), "connection-card").get("changedGuards").intValue()).isEqualTo(1);
        mvc.perform(save(CARD, without + "\n더한 문장이다.", 2, null)).andExpect(status().isOk());

        mvc.perform(restore(CARD, 1, 3, null)).andExpect(status().isOk()).andExpect(jsonPath("$.instruction.changedGuards").value(0));
        mvc.perform(restore(CARD, 2, 4, null)).andExpect(status().isConflict()).andExpect(jsonPath("$.code").value("INSTRUCTION_CONFIRM_REQUIRED"));
    }


    @Test
    @DisplayName("바꾼 문장을 새 보호 문장으로 지정하면 그 문장을 지키고, 본문에 없는 문장은 지정하지 못한다")
    void replacesGuardWithNewSentence() throws Exception {
        String changed = sets.current().body(InstructionCatalog.CONNECTION_CARD).replace(GUARD, NEW_GUARD);

        mvc.perform(save(CARD, changed, 1, confirm(GUARD, "본문에 없는 문장이다."))).andExpect(status().isBadRequest());
        mvc.perform(save(CARD, changed, 1, confirm(GUARD, NEW_GUARD)))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.instruction.changedGuards").value(0))
            .andExpect(jsonPath("$.guards.length()").value(3))
            .andExpect(jsonPath("$.guards[1].text").value(NEW_GUARD))
            .andExpect(jsonPath("$.guards[1].keeps").value(KEEPS));

        mvc.perform(save(CARD, changed.replace(NEW_GUARD, ""), 2, null))
            .andExpect(status().isConflict())
            .andExpect(jsonPath("$.instructionConfirm.guards[0].text").value(NEW_GUARD));
    }


    private JsonNode read(MockHttpServletRequestBuilder request) throws Exception {
        ResultActions result = mvc.perform(request).andExpect(status().isOk());
        return json.readTree(result.andReturn().getResponse().getContentAsString(StandardCharsets.UTF_8));
    }


    private static JsonNode line(JsonNode list, String key) {
        return list.get("instructions").valueStream().filter(each -> each.get("key").stringValue().equals(key)).findFirst().orElseThrow();
    }


    private MockHttpServletRequestBuilder save(String path, String body, Integer revision, Map<String, Object> confirmed) {
        Map<String, Object> request = new HashMap<>();
        request.put("body", body);
        request.put("revision", revision);
        return send(put(path), request, confirmed);
    }


    private MockHttpServletRequestBuilder restore(String path, int toRevision, int revision, Map<String, Object> confirmed) {
        return send(post(path + "/restore"), new HashMap<>(Map.of("toRevision", toRevision, "revision", revision)), confirmed);
    }


    private MockHttpServletRequestBuilder send(MockHttpServletRequestBuilder to, Map<String, Object> request, Map<String, Object> confirmed) {
        if (confirmed != null) {
            request.put("confirmed", confirmed);
        }
        return to.contentType("application/json").content(json.writeValueAsString(request));
    }


    private static Map<String, Object> confirm(String guard, String newText) {
        Map<String, Object> answer = new HashMap<>();
        answer.put("text", guard);
        answer.put("newText", newText);
        return Map.of("guards", List.of(answer));
    }


    private void signIn(Long group, UserRole role, String name) {
        AppUser saved = users.save(AppUser.of("library-" + group + "-" + role + "@example.com", name, group, role));
        CurrentUser user = new CurrentUser(saved.id(), saved.email(), saved.displayName(), saved.groupId(), saved.role());
        SecurityContextHolder.getContext().setAuthentication(new UsernamePasswordAuthenticationToken(user, null, List.of()));
    }
}
