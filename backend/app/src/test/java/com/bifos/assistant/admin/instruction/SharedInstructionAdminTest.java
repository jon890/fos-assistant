package com.bifos.assistant.admin.instruction;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.tuple;

import com.bifos.assistant.context.application.SharedInstructionEditor;
import com.bifos.assistant.context.application.SharedInstructions;
import com.bifos.assistant.context.application.dto.DefaultChangeAction;
import com.bifos.assistant.context.application.dto.InstructionScope;
import com.bifos.assistant.context.application.dto.InstructionSectionKey;
import com.bifos.assistant.context.application.dto.SharedInstructionSection;
import com.bifos.assistant.context.application.dto.SharedInstructionState;
import com.bifos.assistant.context.application.dto.SharedInstructionVersion;
import com.bifos.assistant.quality.application.EvalBundles;
import com.bifos.assistant.shared.auth.CurrentUser;
import com.bifos.assistant.shared.domain.type.UserRole;
import com.bifos.assistant.shared.error.ApiException;
import com.bifos.assistant.shared.error.ErrorCode;
import com.bifos.assistant.testsupport.BackendIntegrationTest;
import com.bifos.assistant.testsupport.MysqlCase;
import com.bifos.assistant.user.application.GroupSettingStore;
import com.bifos.assistant.user.domain.AppUser;
import com.bifos.assistant.user.infra.AppUserRepository;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.EnumSet;
import java.util.List;
import java.util.Set;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicLong;
import java.util.regex.Pattern;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;

/**
 * 관리자가 그룹의 공통 지침 절을 읽고, 저장하고, 되돌리고, 기본값 바뀜을 처리하는 것을 확인한다
 * (스펙 {@code docs/features/admin/shared-instructions/spec.md} 의 REQ1, REQ3-REQ7, 설계의 「쓰기 규칙」).
 */
@BackendIntegrationTest
class SharedInstructionAdminTest {

    /** 다른 테스트가 쓰지 않는 그룹 번호에서 시작한다. */
    private static final AtomicLong NEXT_GROUP = new AtomicLong(7_414_000_000L);

    /** 그룹마다 고치는 절이고 대화와 예약 작업 지침의 맨 끝에 든다. */
    private static final InstructionSectionKey KEY = InstructionSectionKey.WORK_WRAPUP;

    /** 글을 DB 로 옮긴 절이다. */
    private static final Set<InstructionSectionKey> STORED = EnumSet.of(
        InstructionSectionKey.ANSWER_FORMAT,
        InstructionSectionKey.RESULT_BLOCK,
        InstructionSectionKey.TOOL_CALL,
        InstructionSectionKey.TOOL_FAILURE,
        InstructionSectionKey.APPROVAL_CARD,
        InstructionSectionKey.RELOGIN,
        InstructionSectionKey.CONNECTION_CARD,
        InstructionSectionKey.TASK_KNOWLEDGE,
        InstructionSectionKey.SERVICE_CONCEPTS,
        InstructionSectionKey.SEARCH,
        InstructionSectionKey.VERIFY,
        InstructionSectionKey.REPORTED_PROBLEM,
        InstructionSectionKey.CONNECTED_FACTS,
        InstructionSectionKey.CALENDAR);

    private static final Pattern HEADING = Pattern.compile("^# ", Pattern.MULTILINE);

    @Autowired
    SharedInstructionEditor editor;

    @Autowired
    SharedInstructions shared;

    @Autowired
    GroupSettingStore settings;

    @Autowired
    AppUserRepository users;

    @Autowired
    JdbcTemplate jdbc;

    @Autowired
    EvalBundles bundles;

    private Long groupId;
    private Long otherGroupId;
    private CurrentUser admin;
    private CurrentUser secondAdmin;
    private CurrentUser member;
    private CurrentUser otherAdmin;


    @BeforeEach
    void setUp() {
        groupId = NEXT_GROUP.incrementAndGet();
        otherGroupId = NEXT_GROUP.incrementAndGet();
        admin = user("관리자 가", groupId, UserRole.ADMIN);
        secondAdmin = user("관리자 나", groupId, UserRole.ADMIN);
        member = user("사용자 다", groupId, UserRole.MEMBER);
        otherAdmin = user("다른 그룹 관리자", otherGroupId, UserRole.ADMIN);
    }


    @AfterEach
    void tearDown() {
        jdbc.update("DELETE FROM group_setting WHERE group_id IN (?, ?)", groupId, otherGroupId);
        jdbc.update("DELETE FROM app_user WHERE group_id IN (?, ?)", groupId, otherGroupId);
    }


    @Test
    @DisplayName("고친 적 없는 그룹은 모든 절 기본값이고 MEMBER 와 모르는 열쇠는 거절하며 다른 그룹의 저장은 보이지 않는다")
    void listsDefaultsAndGuardsAccess() {
        save(otherAdmin, "다른 그룹만의 글");

        List<SharedInstructionSection> sections = editor.list(admin);

        assertThat(sections).hasSize(InstructionSectionKey.values().length);
        // 글을 DB 로 옮긴 절은 첫 버전부터 이력이 있다. InstructionDocumentsTest 가 본다
        assertThat(sections).filteredOn(section -> !STORED.contains(section.key())).allSatisfy(section -> {
            assertThat(section.state()).isEqualTo(SharedInstructionState.DEFAULT);
            assertThat(section.body()).isEqualTo(section.defaultBody());
            assertThat(section.revision()).isZero();
            assertThat(section.versions()).isEmpty();
        });
        assertThat(sections).filteredOn(SharedInstructionSection::installationWide).as("저장하면 모든 그룹에 적용되는 절").extracting(SharedInstructionSection::key)
            .containsExactlyInAnyOrderElementsOf(STORED);
        assertThat(sections.getFirst().scopes()).containsExactly(InstructionScope.values());
        assertThat(sections.get(1).warning()).contains("결과 카드가 그려지지 않을 수 있다");
        assertThat(sections.getFirst().warning()).isNull();
        assertThat(sections.getLast().scopes()).containsExactly(InstructionScope.CONVERSATION, InstructionScope.SCHEDULED);
        assertCode(() -> editor.list(member), ErrorCode.FORBIDDEN);
        assertCode(() -> editor.save(member, KEY, "글", 0), ErrorCode.FORBIDDEN);
        assertCode(() -> InstructionSectionKey.parse("NO_SUCH"), ErrorCode.SHARED_INSTRUCTION_UNKNOWN);
    }


    @Test
    @DisplayName("빈 글은 저장하지 않고, 세 배 길이와 본문 안의 빈 줄과 # 줄은 그대로 저장하며, 끝 줄바꿈만 다른 기본값 글은 기본값으로 남는다")
    void blankLongAndDefaultBodies() {
        String defaultBody = section().defaultBody();

        assertCode(() -> editor.save(admin, KEY, " \n\t ", 0), ErrorCode.SHARED_INSTRUCTION_BLANK);
        assertThat(settings.read(groupId, KEY.settingKey())).isEmpty();
        assertThat(editor.save(admin, KEY, defaultBody + "\r\n\n  ", 0).state()).isEqualTo(SharedInstructionState.DEFAULT);
        assertThat(settings.read(groupId, KEY.settingKey())).isEmpty();

        String tripled = defaultBody.repeat(3);
        assertThat(editor.save(admin, KEY, tripled, 0).body()).isEqualTo(tripled);
        String headed = "첫 문단\n\n# 안쪽 제목\n둘째 문단";
        SharedInstructionSection saved = editor.save(admin, KEY, headed + "\n\n", 1);
        assertThat(saved.body()).isEqualTo(headed);
        assertThat(shared.compose(groupId, InstructionScope.SCHEDULED, false).text()).endsWith("# 작업 마무리\n\n" + headed);

        assertCode(() -> editor.save(admin, KEY, "   ", 2), ErrorCode.SHARED_INSTRUCTION_BLANK);
        assertThat(section().body()).isEqualTo(headed);
        assertThat(section().versions()).hasSize(2);
    }


    @Test
    @DisplayName("한 절을 21번 저장하면 최근 20개만 남고 버전마다 저장한 사람과 때가 있으며 지운 사용자는 이름이 없다")
    void keepsTwentyVersions() {
        for (int i = 1; i <= 21; i++) {
            editor.save(i % 2 == 0 ? secondAdmin : admin, KEY, "글 " + i, i - 1);
        }

        List<SharedInstructionVersion> versions = section().versions();
        assertThat(versions).hasSize(20);
        assertThat(versions.getFirst()).extracting(SharedInstructionVersion::revision, SharedInstructionVersion::body)
            .containsExactly(21L, "글 21");
        assertThat(versions).extracting(SharedInstructionVersion::body).doesNotContain("글 1");
        assertThat(versions).allSatisfy(version -> {
            assertThat(version.savedByName()).isIn("관리자 가", "관리자 나");
            assertThat(version.savedAt()).isNotNull();
        });

        jdbc.update("DELETE FROM app_user WHERE id = ?", secondAdmin.id());
        assertThat(section().versions().get(1).savedByName()).as("지운 사용자").isNull();
    }


    @Test
    @DisplayName("버전 3 으로 되돌리면 다음 조립의 그 절이 버전 3 본문이고 기본값으로 되돌리면 되돌린 관리자가 마지막 저장으로 보이며 조립은 기본값이다")
    void restoresVersionAndDefault() {
        for (int i = 1; i <= 5; i++) {
            save(admin, "버전 " + i);
        }

        SharedInstructionSection restored = editor.restore(admin, KEY, 3L, 5);

        assertThat(restored.body()).isEqualTo("버전 3");
        assertThat(restored.versions().getFirst()).extracting(SharedInstructionVersion::revision, SharedInstructionVersion::restoredFrom)
            .containsExactly(6L, 3L);
        assertThat(shared.compose(groupId, InstructionScope.CONVERSATION, true).text()).endsWith("# 작업 마무리\n\n버전 3");

        SharedInstructionSection reverted = editor.restore(secondAdmin, KEY, null, 6);

        assertThat(reverted.state()).isEqualTo(SharedInstructionState.DEFAULT);
        assertThat(reverted.body()).isEqualTo(reverted.defaultBody());
        assertThat(reverted.versions().getFirst().body()).isNull();
        SharedInstructionSection listed = editor.list(admin).get(KEY.ordinal());
        assertThat(listed.lastSavedByName()).isEqualTo("관리자 나");
        assertThat(listed.lastSavedAt()).isEqualTo(reverted.versions().getFirst().savedAt());
        assertThat(shared.compose(groupId, InstructionScope.SCHEDULED, false).text()).endsWith("# 작업 마무리\n\n" + reverted.defaultBody());
    }


    @Test
    @DisplayName("쓰기 규칙: 같은 글은 쓰지 않고, 기본값 글과 기본값 버전 되돌리기는 기본값 표시 버전을 남기며, 이력 되돌리기는 늘 새 버전을 남긴다")
    void writeRules() {
        String defaultBody = section().defaultBody();
        save(admin, "고친 글");

        assertThat(editor.save(admin, KEY, "고친 글\n", 1).revision()).as("지금 글과 같은 저장").isEqualTo(1);
        assertThat(editor.restore(admin, KEY, 1L, 1).versions())
            .as("지금 글과 같은 버전으로 되돌려도 버전이 는다")
            .extracting(SharedInstructionVersion::revision, SharedInstructionVersion::body, SharedInstructionVersion::restoredFrom)
            .startsWith(tuple(2L, "고친 글", 1L));

        SharedInstructionSection toDefault = editor.save(admin, KEY, defaultBody, 2);
        assertThat(toDefault.state()).as("고친 절에 기본값 글").isEqualTo(SharedInstructionState.DEFAULT);
        assertThat(toDefault.versions().getFirst().body()).isNull();

        SharedInstructionSection again = editor.restore(admin, KEY, 3L, 3);
        assertThat(again.revision()).as("이미 기본값인 절의 이력 되돌리기도 버전을 남긴다").isEqualTo(4);
        assertThat(again.versions().getFirst()).extracting(SharedInstructionVersion::body, SharedInstructionVersion::restoredFrom)
            .containsExactly(null, 3L);
        assertThat(editor.changeDefault(admin, KEY, DefaultChangeAction.ADOPT, 4).revision()).as("기본값인 절의 ADOPT").isEqualTo(4);
        assertThat(editor.changeDefault(admin, KEY, DefaultChangeAction.KEEP, 4).revision()).as("기본값인 절의 KEEP").isEqualTo(4);

        // 옛 배포에서 저장한 본문이 지금 기본값과 같은 버전이다
        settings.write(groupId, KEY.settingKey(), row(5, "고친 글", defaultBody, "{\"revision\":5,\"body\":\"고친 글\",\"savedBy\":" + admin.id()
            + ",\"savedAt\":\"2026-12-04T01:00:00Z\",\"restoredFrom\":null,\"reason\":null},"
            + "{\"revision\":4,\"body\":" + quote(defaultBody) + ",\"savedBy\":" + admin.id()
            + ",\"savedAt\":\"2026-12-01T01:00:00Z\",\"restoredFrom\":null,\"reason\":null}"));
        SharedInstructionSection sameAsDefault = editor.restore(admin, KEY, 4L, 5);
        assertThat(sameAsDefault.state()).as("본문이 지금 기본값과 같은 버전으로 되돌리기").isEqualTo(SharedInstructionState.DEFAULT);
        assertThat(sameAsDefault.versions().getFirst()).extracting(SharedInstructionVersion::body, SharedInstructionVersion::restoredFrom)
            .containsExactly(null, 4L);
    }


    @Test
    @DisplayName("이력에 없는 번호는 404 이고, 쓰지 않는 요청도 오래된 revision 이면 충돌이다")
    void rejectsMissingVersionAndStaleRevision() {
        save(admin, "고친 글");
        save(admin, "다시 고친 글");

        assertCode(() -> editor.restore(admin, KEY, 99L, 2), ErrorCode.SHARED_INSTRUCTION_VERSION_NOT_FOUND);
        assertCode(() -> editor.save(admin, KEY, "다시 고친 글", 1), ErrorCode.SHARED_INSTRUCTION_CONFLICT);
        assertCode(() -> editor.changeDefault(admin, KEY, DefaultChangeAction.KEEP, 1), ErrorCode.SHARED_INSTRUCTION_CONFLICT);
        assertCode(() -> editor.changeDefault(admin, KEY, DefaultChangeAction.ADOPT, 1), ErrorCode.SHARED_INSTRUCTION_CONFLICT);
        assertThat(section().revision()).isEqualTo(2);
    }


    @Test
    @DisplayName("기본값이 바뀐 절은 고친 글로 조립하고 두 기본값을 함께 주며 KEEP 뒤 MODIFIED, 다른 관리자의 KEEP 뒤 같은 revision 의 ADOPT 는 기본값이 된다")
    void defaultChanged() {
        writeModified("고친 글", "옛 기본값");

        SharedInstructionSection changed = section();
        assertThat(changed.state()).isEqualTo(SharedInstructionState.DEFAULT_CHANGED);
        assertThat(changed.baseDefault()).isEqualTo("옛 기본값");
        assertThat(changed.defaultBody()).isNotEqualTo("옛 기본값");
        assertThat(editor.list(admin).get(KEY.ordinal()).baseDefault()).isEqualTo("옛 기본값");
        assertThat(shared.compose(groupId, InstructionScope.SCHEDULED, false).text()).endsWith("# 작업 마무리\n\n고친 글");

        SharedInstructionSection kept = editor.changeDefault(secondAdmin, KEY, DefaultChangeAction.KEEP, 1);
        assertThat(kept.state()).isEqualTo(SharedInstructionState.MODIFIED);
        assertThat(kept.baseDefault()).as("기본값이 바뀐 절에만 그때의 기본값을 준다").isNull();
        assertThat(kept.revision()).as("KEEP 은 revision 을 올리지 않는다").isEqualTo(1);
        assertThat(kept.versions()).hasSize(1);

        SharedInstructionSection adopted = editor.changeDefault(admin, KEY, DefaultChangeAction.ADOPT, 1);
        assertThat(adopted.state()).isEqualTo(SharedInstructionState.DEFAULT);
        assertThat(adopted.revision()).isEqualTo(2);
    }


    @Test
    @DisplayName("같은 revision 으로 두 번 저장하면 뒤 저장은 충돌이고 이력은 하나만 는다")
    void rejectsStaleSave() {
        editor.save(admin, KEY, "관리자 가의 글", 0);

        assertCode(() -> editor.save(secondAdmin, KEY, "관리자 나의 글", 0), ErrorCode.SHARED_INSTRUCTION_CONFLICT);
        assertThat(section().versions()).extracting(SharedInstructionVersion::body).containsExactly("관리자 가의 글");
    }


    @Test
    @DisplayName("배포로 고친 글이 기본값과 같아진 절은 기동 맞추기가 기본값 상태로 바꾼다")
    void catchesUpWithDefault() {
        writeModified(section().defaultBody(), "옛 기본값");

        editor.catchUpDefaults();

        SharedInstructionSection caught = section();
        assertThat(caught.state()).isEqualTo(SharedInstructionState.DEFAULT);
        assertThat(caught.revision()).isEqualTo(2);
        assertThat(caught.versions().getFirst()).extracting(
            SharedInstructionVersion::body, SharedInstructionVersion::savedBy, SharedInstructionVersion::reason)
            .containsExactly(null, null, "DEFAULT_CAUGHT_UP");
        assertThat(caught.lastReason()).isEqualTo("DEFAULT_CAUGHT_UP");
    }


    @Test
    @DisplayName("미리보기는 실행 조립과 같은 글이고 실행 범위에 드는 절을 보인다")
    void previewsEachScope() {
        for (InstructionScope scope : InstructionScope.values()) {
            String text = editor.preview(admin, scope);
            assertThat(text).isEqualTo(shared.compose(groupId, scope, scope == InstructionScope.CONVERSATION).text());
            long sectionCount = editor.list(admin).stream().filter(section -> section.scopes().contains(scope)).count();
            assertThat(HEADING.matcher(text).results().count()).as(scope.name()).isEqualTo(sectionCount);
        }

        save(admin, "고친 마무리 글");

        for (InstructionScope scope : section().scopes()) {
            assertThat(editor.preview(admin, scope)).contains("# 작업 마무리\n\n고친 마무리 글");
        }
        assertThat(editor.preview(admin, InstructionScope.PROACTIVE)).as("이 절을 넣지 않는 실행").doesNotContain("고친 마무리 글");
        assertThat(editor.preview(otherAdmin, InstructionScope.SCHEDULED)).doesNotContain("고친 마무리 글");
        assertCode(() -> editor.preview(member, InstructionScope.CONVERSATION), ErrorCode.FORBIDDEN);
    }


    @Test
    @DisplayName("절마다의 짝 묶음은 모두 있는 품질 묶음이고 이 서비스의 기능 절은 서비스 개념 묶음과 짝이다")
    void qualityBundlesExist() {
        List<SharedInstructionSection> sections = editor.list(admin);

        assertThat(sections).flatMap(SharedInstructionSection::qualityBundles)
            .isNotEmpty()
            .allSatisfy(id -> assertThat(bundles.find(id)).as(id).isPresent());
        assertThat(editor.section(admin, InstructionSectionKey.SERVICE_CONCEPTS).qualityBundles()).containsExactly("service-concepts");
        assertThat(editor.section(admin, InstructionSectionKey.TOOL_CALL).qualityBundles()).isEmpty();
    }


    @Test
    @DisplayName("읽지 못한 줄이 있으면 관리자 읽기와 그 절의 쓰기는 오류이고 줄은 그대로이며 조립은 기본값이다")
    void unreadableRow() {
        settings.write(groupId, KEY.settingKey(), "{broken");

        assertCode(() -> editor.list(admin), ErrorCode.SHARED_INSTRUCTION_UNREADABLE);
        assertCode(() -> editor.preview(admin, InstructionScope.PROACTIVE), ErrorCode.SHARED_INSTRUCTION_UNREADABLE);
        assertCode(() -> editor.section(admin, KEY), ErrorCode.SHARED_INSTRUCTION_UNREADABLE);
        assertCode(() -> editor.save(admin, KEY, "새 글", 0), ErrorCode.SHARED_INSTRUCTION_UNREADABLE);
        assertThat(settings.read(groupId, KEY.settingKey())).contains("{broken");
        assertThat(editor.section(admin, InstructionSectionKey.MEMORY).state()).isEqualTo(SharedInstructionState.DEFAULT);
        assertThat(shared.compose(groupId, InstructionScope.SCHEDULED, false).text()).endsWith(section(otherAdmin).defaultBody());
    }


    @Test
    @MysqlCase(MysqlCase.Reason.MIGRATION_DDL)
    @DisplayName("64KB 를 넘는 글을 저장하고 같은 글로 다시 읽는다")
    void storesRowOverTextLimit() {
        String large = "가".repeat(30_000);

        editor.save(admin, KEY, large, 0);

        assertThat(section().body()).isEqualTo(large);
        assertThat(settings.read(groupId, KEY.settingKey()).orElseThrow().getBytes(StandardCharsets.UTF_8).length)
            .isGreaterThan(65_535);
    }


    @Test
    @MysqlCase(MysqlCase.Reason.ROW_LOCK)
    @DisplayName("줄이 없는 절에 첫 저장 둘이 함께 오면 하나만 성공하고 다른 하나는 충돌이다")
    void concurrentFirstSaves() throws Exception {
        CountDownLatch start = new CountDownLatch(1);
        ExecutorService pool = Executors.newFixedThreadPool(2);
        try {
            List<Future<ErrorCode>> results = new ArrayList<>();
            for (CurrentUser writer : List.of(admin, secondAdmin)) {
                Callable<ErrorCode> task = () -> {
                    start.await();
                    try {
                        editor.save(writer, KEY, writer.displayName() + "의 글", 0);
                        return null;
                    } catch (ApiException ex) {
                        return ex.code();
                    }
                };
                results.add(pool.submit(task));
            }
            start.countDown();
            List<ErrorCode> codes = new ArrayList<>();
            for (Future<ErrorCode> result : results) {
                codes.add(result.get(30, TimeUnit.SECONDS));
            }

            assertThat(codes).containsExactlyInAnyOrder(null, ErrorCode.SHARED_INSTRUCTION_CONFLICT);
            assertThat(section().versions()).hasSize(1);
        } finally {
            pool.shutdownNow();
        }
    }


    private SharedInstructionSection section() {
        return section(admin);
    }


    private SharedInstructionSection section(CurrentUser reader) {
        return editor.section(reader, KEY);
    }


    private void save(CurrentUser writer, String body) {
        editor.save(writer, KEY, body, editor.section(writer, KEY).revision());
    }


    /** 마지막 저장 때의 기본값이 {@code baseDefault} 인 고친 줄을 직접 쓴다. 배포로 기본값이 바뀐 상황을 만든다. */
    private void writeModified(String body, String baseDefault) {
        settings.write(groupId, KEY.settingKey(), row(1, body, baseDefault, "{\"revision\":1,\"body\":" + quote(body) + ",\"savedBy\":"
            + admin.id() + ",\"savedAt\":\"2026-12-01T01:00:00Z\",\"restoredFrom\":null,\"reason\":null}"));
    }


    private static String row(long revision, String body, String baseDefault, String versions) {
        return "{\"version\":1,\"revision\":" + revision + ",\"body\":" + quote(body) + ",\"baseDefault\":" + quote(baseDefault)
            + ",\"versions\":[" + versions + "]}";
    }


    private static String quote(String text) {
        return "\"" + text.replace("\\", "\\\\").replace("\"", "\\\"").replace("\n", "\\n") + "\"";
    }


    private CurrentUser user(String name, Long group, UserRole role) {
        AppUser saved = users.save(AppUser.of("shared-" + group + "-" + role + "-" + name.hashCode() + "@example.com", name, group, role));
        return new CurrentUser(saved.id(), saved.email(), saved.displayName(), saved.groupId(), saved.role());
    }


    private static void assertCode(Runnable call, ErrorCode expected) {
        assertThatThrownBy(call::run)
            .isInstanceOfSatisfying(ApiException.class, ex -> assertThat(ex.code()).isEqualTo(expected));
    }
}
