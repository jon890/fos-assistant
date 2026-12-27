package com.bifos.assistant.instruction;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.groups.Tuple.tuple;

import com.bifos.assistant.context.application.SharedInstructionEditor;
import com.bifos.assistant.context.application.SharedInstructions;
import com.bifos.assistant.context.application.dto.DefaultChangeAction;
import com.bifos.assistant.context.application.dto.InstructionScope;
import com.bifos.assistant.context.application.dto.InstructionSectionKey;
import com.bifos.assistant.context.application.dto.SharedInstructionSection;
import com.bifos.assistant.context.application.dto.SharedInstructionState;
import com.bifos.assistant.context.application.dto.SharedInstructionVersion;
import com.bifos.assistant.instruction.application.InstructionSets;
import com.bifos.assistant.instruction.domain.InstructionCatalog;
import com.bifos.assistant.shared.auth.CurrentUser;
import com.bifos.assistant.shared.domain.type.UserRole;
import com.bifos.assistant.shared.error.ApiException;
import com.bifos.assistant.shared.error.ErrorCode;
import com.bifos.assistant.testsupport.BackendIntegrationTest;
import com.bifos.assistant.testsupport.MysqlCase;
import com.bifos.assistant.user.domain.AppUser;
import com.bifos.assistant.user.infra.AppUserRepository;
import java.util.ArrayList;
import java.util.EnumSet;
import java.util.List;
import java.util.Set;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicLong;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;

/** DB 로 옮긴 절을 지금의 공통 지침 화면으로 저장하고 되돌리는 길을 본다(스펙 {@code docs/features/admin/shared-instructions/spec.md} 의 REQ4, REQ5, REQ7, REQ19). */
@BackendIntegrationTest
class InstructionDocumentsTest {

    private static final InstructionSectionKey KEY = InstructionSectionKey.CONNECTED_FACTS;

    /** 코드가 쓰는 두 이름을 담은 글이다. 이름이 빠지면 저장되지 않는다. */
    private static final String NAMES = " agent_report 에 connection_not_needed 를 적는다.";

    /** 고칠 때 화면이 경고를 보이는 절이다. */
    private static final Set<InstructionSectionKey> WARNED = EnumSet.of(
        InstructionSectionKey.RESULT_BLOCK,
        InstructionSectionKey.TOOL_CALL,
        InstructionSectionKey.TOOL_FAILURE,
        InstructionSectionKey.APPROVAL_CARD,
        InstructionSectionKey.RELOGIN,
        InstructionSectionKey.CONNECTION_CARD);

    /** 다른 테스트가 쓰지 않는 그룹 번호에서 시작한다. */
    private static final AtomicLong NEXT_GROUP = new AtomicLong(7_513_000_000L);

    @Autowired
    SharedInstructionEditor editor;

    @Autowired
    SharedInstructions shared;

    @Autowired
    InstructionSets sets;

    @Autowired
    AppUserRepository users;

    @Autowired
    JdbcTemplate jdbc;

    private Long groupId;
    private CurrentUser admin;
    private CurrentUser second;


    @BeforeEach
    void setUp() {
        groupId = NEXT_GROUP.incrementAndGet();
        admin = user("관리자 가");
        second = user("관리자 나");
    }


    @AfterEach
    void tearDown() {
        jdbc.update("DELETE FROM app_user WHERE group_id = ?", groupId);
    }


    @Test
    @DisplayName("옮긴 절의 첫 버전은 첫 채우기이고 기본값으로 보인다")
    void showsSeededVersion() {
        SharedInstructionSection section = editor.section(admin, KEY);

        assertThat(section.state()).isEqualTo(SharedInstructionState.DEFAULT);
        assertThat(section.title()).isEqualTo("선택을 바꿀 사실 알리기");
        assertThat(section.body()).isEqualTo(sets.current().body(InstructionCatalog.CONNECTED_FACTS)).isEqualTo(section.defaultBody());
        assertThat(section.versions()).singleElement()
            .extracting(SharedInstructionVersion::revision, SharedInstructionVersion::savedByName, SharedInstructionVersion::reason)
            .containsExactly(1L, null, "SEED");
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM group_setting WHERE setting_key = ?", Integer.class, KEY.settingKey())).isZero();
    }


    @Test
    @MysqlCase(MysqlCase.Reason.MIGRATION_DDL)
    @DisplayName("21번 저장해도 모든 버전이 저장한 사람과 함께 남고, 첫 버전으로 되돌리면 새 버전이 생기며 판 번호가 저장마다 1 는다")
    void keepsEveryVersionAndRestores() {
        String first = editor.section(admin, KEY).body();
        int edition = sets.current().edition();
        for (int i = 1; i <= 21; i++) {
            editor.save(i % 2 == 0 ? second : admin, KEY, "글 " + i + NAMES, i);
        }

        SharedInstructionSection saved = editor.section(admin, KEY);
        assertThat(saved.state()).isEqualTo(SharedInstructionState.MODIFIED);
        assertThat(saved.versions()).hasSize(22);
        assertThat(saved.versions().getFirst()).extracting(SharedInstructionVersion::revision, SharedInstructionVersion::body, SharedInstructionVersion::savedByName, SharedInstructionVersion::reason)
            .containsExactly(22L, "글 21" + NAMES, "관리자 가", null);
        assertThat(saved.versions().get(1)).extracting(SharedInstructionVersion::body, SharedInstructionVersion::savedByName).containsExactly("글 20" + NAMES, "관리자 나");
        assertThat(saved.versions().getLast().body()).isEqualTo(first);
        assertThat(sets.current().edition()).isEqualTo(edition + 21);

        SharedInstructionSection restored = editor.restore(second, KEY, 3L, 22);
        assertThat(restored.versions().getFirst()).extracting(SharedInstructionVersion::revision, SharedInstructionVersion::body, SharedInstructionVersion::restoredFrom)
            .containsExactly(23L, "글 2" + NAMES, 3L);
        assertThat(editor.restore(admin, KEY, null, 23).state()).as("기본값으로 되돌리기는 첫 버전으로 되돌리기다").isEqualTo(SharedInstructionState.DEFAULT);
        assertThat(sets.current().body(InstructionCatalog.CONNECTED_FACTS)).isEqualTo(first);
        // 판 번호 문서의 이력이 있어 지난 판이 어떤 버전들이었는지 다시 만들 수 있다
        assertThat(jdbc.queryForList("SELECT content FROM memory_revision WHERE document_key = 'instruction/_edition' ORDER BY revision", String.class))
            .map(content -> content.lines().filter(line -> line.startsWith("connected-facts@")).findFirst().orElseThrow())
            .hasSize(edition + 22).endsWith("connected-facts@1 r23").containsSubsequence("connected-facts@1 r1", "connected-facts@1 r2", "connected-facts@1 r23");
    }


    @Test
    @DisplayName("다른 그룹의 관리자가 저장한 글도 저장한 사람의 이름을 보이고, 관리자가 아니면 읽지 못한다")
    void showsNameOfAdminInAnotherGroup() {
        editor.save(admin, KEY, "다른 그룹이 고친 글" + NAMES, 1);
        CurrentUser other = new CurrentUser(second.id(), second.email(), second.displayName(), groupId + 500_000, UserRole.ADMIN);

        SharedInstructionSection section = editor.section(other, KEY);

        assertThat(section.versions().getFirst().savedByName()).isEqualTo("관리자 가");
        assertThat(editor.list(other)).filteredOn(listed -> listed.key() == KEY)
            .singleElement().extracting(SharedInstructionSection::lastSavedByName).isEqualTo("관리자 가");
        CurrentUser member = new CurrentUser(second.id(), second.email(), second.displayName(), groupId, UserRole.MEMBER);
        assertCode(() -> editor.section(member, KEY), ErrorCode.FORBIDDEN);
        assertCode(() -> editor.list(member), ErrorCode.FORBIDDEN);
    }


    @Test
    @DisplayName("같은 글은 새 버전을 만들지 않고, 오래된 버전으로 온 저장은 충돌이며, 없는 버전으로는 되돌리지 못한다")
    void rejectsStaleAndUnknownVersions() {
        String body = editor.section(admin, KEY).body();
        int edition = sets.current().edition();

        assertThat(editor.save(admin, KEY, body + "\n\n", 1).revision()).isEqualTo(1);
        assertThat(editor.changeDefault(admin, KEY, DefaultChangeAction.KEEP, 1).revision()).isEqualTo(1);
        assertCode(() -> editor.save(admin, KEY, "글" + NAMES, 0), ErrorCode.SHARED_INSTRUCTION_CONFLICT);
        assertCode(() -> editor.restore(admin, KEY, 9L, 1), ErrorCode.SHARED_INSTRUCTION_VERSION_NOT_FOUND);
        assertThat(sets.current().edition()).isEqualTo(edition);
    }


    @Test
    @DisplayName("빈 글과 코드가 쓰는 이름이 빠진 글, 모르는 자리가 있는 글은 저장되지 않고 지금 글이 그대로다")
    void rejectsBodiesThatBreakTheDeclaration() {
        assertCode(() -> editor.save(admin, KEY, "  ", 1), ErrorCode.SHARED_INSTRUCTION_BLANK);
        assertCode(() -> editor.save(admin, KEY, "이 절은 비어 있다.", 1), ErrorCode.VALIDATION_FAILED);
        assertCode(() -> editor.save(admin, KEY, "{{모르는 자리}}" + NAMES, 1), ErrorCode.VALIDATION_FAILED);

        assertThat(editor.section(admin, KEY).versions()).hasSize(1);
    }


    @ParameterizedTest
    @EnumSource(value = InstructionSectionKey.class, names = {
        "ANSWER_FORMAT", "RESULT_BLOCK", "TOOL_CALL", "TOOL_FAILURE", "APPROVAL_CARD", "RELOGIN", "CONNECTION_CARD", "TASK_KNOWLEDGE", "SERVICE_CONCEPTS", "SEARCH", "VERIFY", "REPORTED_PROBLEM", "CALENDAR", "MEMORY", "PERSONAL_KNOWLEDGE", "LINKED_RECORDS", "NEXT_STEP_HABIT", "WORK_WRAPUP"})
    @DisplayName("옮긴 절은 첫 버전이 보이고, 잘못 고치면 위험한 절에만 경고가 있으며, 저장하면 모든 그룹에서 그 절을 넣는 실행에만 들고, 되돌리면 첫 글이다")
    void savesAndRestoresMovedSections(InstructionSectionKey moved) {
        SharedInstructionSection seeded = editor.section(admin, moved);
        assertThat(seeded.state()).isEqualTo(SharedInstructionState.DEFAULT);
        assertThat(seeded.revision()).isEqualTo(1);
        assertThat(seeded.warning() != null).as("경고가 있는 절").isEqualTo(WARNED.contains(moved));

        String edited = seeded.body() + "\n관리자가 더한 줄이다.";
        SharedInstructionSection saved = editor.save(admin, moved, edited, 1);

        assertThat(saved).extracting(SharedInstructionSection::state, SharedInstructionSection::revision, SharedInstructionSection::body, SharedInstructionSection::defaultBody)
            .containsExactly(SharedInstructionState.MODIFIED, 2L, edited, seeded.body());
        // 기억 절은 계좌 도구를 말하는 부분을 떼고 모든 실행이 받는 부분만 본다. 끝에 더한 줄은 이 부분에 든다
        String shown = moved == InstructionSectionKey.MEMORY ? sets.current().part(InstructionCatalog.MEMORY, "common") : edited;
        assertThat(shown).endsWith("\n관리자가 더한 줄이다.");
        for (InstructionScope scope : InstructionScope.values()) {
            // 딸린 기록 맞추기와 이어서 할 일 절은 사람이 시작한 일의 답에만 든다
            assertThat(shared.compose(groupId + 500_000, scope, scope == InstructionScope.CONVERSATION).text().contains("# " + seeded.title() + "\n\n" + shown)).as(scope.name())
                .isEqualTo(seeded.scopes().contains(scope));
        }
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM group_setting WHERE setting_key = ?", Integer.class, moved.settingKey())).isZero();
        assertThat(editor.restore(admin, moved, null, 2).body()).isEqualTo(seeded.body());
    }


    @Test
    @DisplayName("작업 지식 절을 고쳐도 브라우저 공통 요령을 먼저 읽는 줄이 모든 실행에서 바로 뒤에 붙는다")
    void browserGuideSurvivesTaskKnowledgeEdit() {
        String edited = editor.section(admin, InstructionSectionKey.TASK_KNOWLEDGE).body() + "\n관리자가 더한 줄이다.";
        editor.save(admin, InstructionSectionKey.TASK_KNOWLEDGE, edited, 1);

        for (InstructionScope scope : InstructionScope.values()) {
            assertThat(shared.compose(groupId, scope, false).text()).contains(edited + "\n" + sets.current().body(InstructionCatalog.BROWSER_GUIDE) + "\n공용 playbook: ");
        }
    }


    @Test
    @DisplayName("승인 판정을 가리키는 이름이 빠진 승인 카드 글은 저장되지 않는다")
    void rejectsApprovalCardWithoutVerdictName() {
        String broken = editor.section(admin, InstructionSectionKey.APPROVAL_CARD).body().replace("[승인 대기]", "승인 판정");

        assertCode(() -> editor.save(admin, InstructionSectionKey.APPROVAL_CARD, broken, 1), ErrorCode.VALIDATION_FAILED);
        assertThat(editor.section(admin, InstructionSectionKey.APPROVAL_CARD).versions()).hasSize(1);
    }


    @Test
    @MysqlCase(MysqlCase.Reason.ROW_LOCK)
    @DisplayName("두 사람이 같은 버전에서 함께 저장하면 하나만 되고 다른 하나는 충돌이다")
    void concurrentSaves() throws Exception {
        CountDownLatch start = new CountDownLatch(1);
        ExecutorService pool = Executors.newFixedThreadPool(2);
        try {
            List<Future<ErrorCode>> results = new ArrayList<>();
            for (CurrentUser writer : List.of(admin, second)) {
                results.add(pool.submit(() -> {
                    start.await();
                    try {
                        editor.save(writer, KEY, writer.displayName() + NAMES, 1);
                        return null;
                    } catch (ApiException ex) {
                        return ex.code();
                    }
                }));
            }
            start.countDown();
            List<ErrorCode> codes = new ArrayList<>();
            for (Future<ErrorCode> result : results) {
                codes.add(result.get(30, TimeUnit.SECONDS));
            }

            assertThat(codes).containsExactlyInAnyOrder(null, ErrorCode.SHARED_INSTRUCTION_CONFLICT);
            assertThat(editor.section(admin, KEY).versions()).extracting(SharedInstructionVersion::revision, SharedInstructionVersion::reason)
                .containsExactly(tuple(2L, null), tuple(1L, "SEED"));
        } finally {
            pool.shutdownNow();
        }
    }


    private CurrentUser user(String name) {
        AppUser saved = users.save(AppUser.of("instruction-" + groupId + "-" + name.hashCode() + "@example.com", name, groupId, UserRole.ADMIN));
        return new CurrentUser(saved.id(), saved.email(), saved.displayName(), saved.groupId(), saved.role());
    }


    private static void assertCode(Runnable call, ErrorCode expected) {
        assertThatThrownBy(call::run).isInstanceOfSatisfying(ApiException.class, ex -> assertThat(ex.code()).isEqualTo(expected));
    }
}
