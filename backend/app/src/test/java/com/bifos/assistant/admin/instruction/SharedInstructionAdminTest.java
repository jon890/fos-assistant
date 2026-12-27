package com.bifos.assistant.admin.instruction;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.tuple;

import com.bifos.assistant.context.application.SharedInstructionEditor;
import com.bifos.assistant.context.application.SharedInstructions;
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
import java.util.List;
import java.util.concurrent.atomic.AtomicLong;
import java.util.regex.Pattern;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;

/**
 * 관리자가 공통 지침 절을 읽고, 저장하고, 되돌리고, 미리 보는 것을 확인한다. 버전과 충돌의 나머지는 {@code InstructionDocumentsTest} 가 본다
 * (스펙 {@code docs/features/admin/shared-instructions/spec.md} 의 REQ1, REQ3-REQ5, REQ7, 설계의 「쓰기 규칙」).
 */
@BackendIntegrationTest
class SharedInstructionAdminTest {

    /** 다른 테스트가 쓰지 않는 그룹 번호에서 시작한다. */
    private static final AtomicLong NEXT_GROUP = new AtomicLong(7_414_000_000L);

    /** 고쳐 보는 절이고 대화와 예약 작업 지침의 맨 끝에 든다. */
    private static final InstructionSectionKey KEY = InstructionSectionKey.WORK_WRAPUP;

    /** 그 절에서 코드가 쓰는 이름이다. 빠지면 저장되지 않는다. */
    private static final String NAMES = " knowledge_write 로 남기고 saved 를 본다.";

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
    @DisplayName("고친 적 없으면 모든 절이 첫 글이고 저장하면 모든 그룹에 적용되는 절이며, MEMBER 와 모르는 열쇠는 거절한다")
    void listsSeededSectionsAndGuardsAccess() {
        List<SharedInstructionSection> sections = editor.list(admin);

        assertThat(sections).extracting(SharedInstructionSection::key).containsExactly(InstructionSectionKey.values());
        assertThat(sections).allSatisfy(section -> {
            assertThat(section.state()).isEqualTo(SharedInstructionState.DEFAULT);
            assertThat(section.body()).isEqualTo(section.defaultBody());
            assertThat(section.revision()).isEqualTo(1);
            assertThat(section.versions()).as("목록에는 이력을 넣지 않는다").isEmpty();
            assertThat(section.installationWide()).isTrue();
        });
        assertThat(sections.getFirst().scopes()).containsExactly(InstructionScope.values());
        assertThat(sections.get(1).warning()).contains("결과 카드가 그려지지 않을 수 있다");
        assertThat(sections.getFirst().warning()).isNull();
        assertThat(sections.getLast().scopes()).containsExactly(InstructionScope.CONVERSATION, InstructionScope.SCHEDULED);
        assertCode(() -> editor.list(member), ErrorCode.FORBIDDEN);
        assertCode(() -> editor.save(member, KEY, "글", 1), ErrorCode.FORBIDDEN);
        assertCode(() -> InstructionSectionKey.parse("NO_SUCH"), ErrorCode.SHARED_INSTRUCTION_UNKNOWN);
    }


    @Test
    @DisplayName("빈 글은 저장하지 않고, 세 배 길이와 본문 안의 빈 줄과 # 줄은 그대로 저장하며, 끝 줄바꿈만 다른 글은 새 버전을 만들지 않는다")
    void blankLongAndSameBodies() {
        String first = section().body();

        assertCode(() -> editor.save(admin, KEY, " \n\t ", 1), ErrorCode.SHARED_INSTRUCTION_BLANK);
        assertThat(editor.save(admin, KEY, first + "\r\n\n  ", 1).revision()).isEqualTo(1);

        String tripled = first.repeat(3);
        assertThat(editor.save(admin, KEY, tripled, 1).body()).isEqualTo(tripled);
        String headed = "첫 문단" + NAMES + "\n\n# 안쪽 제목\n둘째 문단";
        assertThat(editor.save(admin, KEY, headed + "\n\n", 2).body()).isEqualTo(headed);
        assertThat(shared.compose(groupId, InstructionScope.SCHEDULED, false).text()).endsWith("# 작업 마무리\n\n" + headed);

        assertCode(() -> editor.save(admin, KEY, "   ", 3), ErrorCode.SHARED_INSTRUCTION_BLANK);
        assertThat(section().body()).isEqualTo(headed);
        assertThat(section().versions()).hasSize(3);
    }


    @Test
    @DisplayName("지금 글과 같은 버전으로 되돌려도 버전이 늘고, 저장한 사용자를 지우면 그 버전에 이름이 없다")
    void restoresSameBodyAndForgetsDeletedUser() {
        editor.save(secondAdmin, KEY, "고친 글" + NAMES, 1);

        assertThat(editor.restore(admin, KEY, 2L, 2).versions())
            .extracting(SharedInstructionVersion::revision, SharedInstructionVersion::savedByName, SharedInstructionVersion::restoredFrom)
            .containsExactly(tuple(3L, "관리자 가", 2L), tuple(2L, "관리자 나", null), tuple(1L, null, null));

        jdbc.update("DELETE FROM app_user WHERE id = ?", secondAdmin.id());
        assertThat(section().versions().get(1).savedByName()).as("지운 사용자").isNull();
    }


    @Test
    @DisplayName("미리보기는 실행 조립과 같은 글이고 실행 범위에 드는 절을 보이며 저장한 글은 다른 그룹에도 보인다")
    void previewsEachScope() {
        for (InstructionScope scope : InstructionScope.values()) {
            String text = editor.preview(admin, scope);
            assertThat(text).isEqualTo(shared.compose(groupId, scope, scope == InstructionScope.CONVERSATION).text());
            long sectionCount = editor.list(admin).stream().filter(section -> section.scopes().contains(scope)).count();
            assertThat(HEADING.matcher(text).results().count()).as(scope.name()).isEqualTo(sectionCount);
        }

        String edited = "고친 마무리 글" + NAMES;
        editor.save(admin, KEY, edited, 1);

        for (InstructionScope scope : section().scopes()) {
            assertThat(editor.preview(admin, scope)).contains("# 작업 마무리\n\n" + edited);
            assertThat(editor.preview(otherAdmin, scope)).contains("# 작업 마무리\n\n" + edited);
        }
        assertThat(editor.preview(admin, InstructionScope.PROACTIVE)).as("이 절을 넣지 않는 실행").doesNotContain(edited);
        assertCode(() -> editor.preview(member, InstructionScope.CONVERSATION), ErrorCode.FORBIDDEN);
    }


    @Test
    @DisplayName("그룹 설정에 읽지 못하는 옛 줄이 남아 있어도 목록과 미리보기, 저장이 되고 기동 맞추기는 그 줄을 건드리지 않는다")
    void ignoresLeftoverGroupRow() {
        settings.write(groupId, KEY.settingKey(), "{broken");

        editor.catchUpDefaults();

        assertThat(editor.list(admin)).hasSize(InstructionSectionKey.values().length);
        assertThat(editor.preview(admin, InstructionScope.SCHEDULED)).endsWith("# 작업 마무리\n\n" + section().body());
        assertThat(editor.save(admin, KEY, "새 글" + NAMES, 1).revision()).isEqualTo(2);
        assertThat(settings.read(groupId, KEY.settingKey())).contains("{broken");
    }


    @Test
    @MysqlCase(MysqlCase.Reason.MIGRATION_DDL)
    @DisplayName("64KB 를 넘는 글을 저장하고 같은 글로 다시 읽는다")
    void storesBodyOverTextLimit() {
        String large = "가".repeat(30_000) + NAMES;

        editor.save(admin, KEY, large, 1);

        assertThat(section().body()).isEqualTo(large);
        assertThat(large.getBytes(StandardCharsets.UTF_8).length).isGreaterThan(65_535);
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


    private SharedInstructionSection section() {
        return editor.section(admin, KEY);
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
