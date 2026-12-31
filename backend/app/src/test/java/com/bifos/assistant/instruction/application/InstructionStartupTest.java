package com.bifos.assistant.instruction.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.groups.Tuple.tuple;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.bifos.assistant.instruction.application.dto.InstructionConfirmation;
import com.bifos.assistant.instruction.application.dto.InstructionVersion;
import com.bifos.assistant.instruction.domain.IncompleteInstructionsException;
import com.bifos.assistant.instruction.domain.InstructionCatalog;
import com.bifos.assistant.instruction.domain.InstructionChange;
import com.bifos.assistant.instruction.domain.InstructionDeclaration;
import com.bifos.assistant.instruction.domain.InstructionDocument;
import com.bifos.assistant.instruction.domain.InstructionId;
import com.bifos.assistant.instruction.infra.InstructionColumns;
import com.bifos.assistant.instruction.infra.repository.InstructionRepository;
import com.bifos.assistant.testsupport.BackendIntegrationTest;
import com.bifos.assistant.testsupport.MysqlCase;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.stream.Collectors;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.PlatformTransactionManager;

/**
 * 서버가 뜰 때 지시문 한 벌을 준비하는 길을 본다(스펙 {@code docs/features/admin/shared-instructions/spec.md} 의 REQ11, REQ16, REQ17, REQ18, REQ22).
 *
 * <p>같은 DB 에 다른 선언과 변경 파일을 든 {@link Image} 를 띄워 앞 이미지와 뒤 이미지를 흉내 낸다.
 */
@BackendIntegrationTest
class InstructionStartupTest {

    private static final InstructionId FIRST = new InstructionId("sample", 1);
    private static final InstructionId SECOND = new InstructionId("sample", 2);
    private static final InstructionDeclaration BEFORE = declared(FIRST);
    private static final InstructionDeclaration AFTER = declared(SECOND, "new_tool");
    private static final Map<InstructionId, InstructionDocument> COPY = copy("도구는 old_tool 이다.\n한 문장으로 알린다.");
    private static final Map<InstructionId, InstructionChange> CHANGE = Map.of(
        SECOND, change(2, "old_tool", "new_tool"));

    @Autowired
    InstructionStore store;

    @Autowired
    InstructionDocuments documents;

    @Autowired
    InstructionRepository repository;

    @Autowired
    PlatformTransactionManager manager;

    @Autowired
    JdbcTemplate jdbc;


    @Test
    @MysqlCase(MysqlCase.Reason.MIGRATION_DDL)
    @DisplayName("지시문이 한 줄도 없는 DB 로 뜨면 저장소의 사본이 모두 들어가고, 사본이 아직 없는 새 지시문은 변경 파일로 만든다")
    void seedsEmptyDatabase() {
        InstructionTestSupport.clear(jdbc);
        InstructionCatalog catalog = InstructionCatalog.current();
        Image image = new Image(catalog, new InstructionCopies(), new InstructionChanges());

        image.start();

        assertThat(image.sets.current().edition()).as("첫 채우기 뒤 변경 파일마다 하나씩 오른다").isEqualTo(1 + new InstructionChanges().read().size());
        new InstructionCopies().read().forEach((id, copy) -> assertThat(stored(id)).isEqualTo(copy.render()));
        new InstructionChanges().read().values().stream().filter(InstructionChange::creates)
            .forEach(change -> assertThat(stored(change.id())).isEqualTo(change.created().render()));
        assertThat(image.sets.current().body(InstructionCatalog.CONNECTED_FACTS)).isEqualTo(new InstructionCopies().read().get(InstructionCatalog.CONNECTED_FACTS.id()).body());
    }


    @Test
    @MysqlCase(MysqlCase.Reason.MIGRATION_DDL)
    @DisplayName("줄이 있는 DB 로 뜨면 사본이 바뀐 이미지여도 관리자의 글과 판 번호가 그대로고 사본을 읽지 않는다")
    void neverTouchesExistingRows() {
        InstructionTestSupport.clear(jdbc);
        image(BEFORE, COPY, Map.of()).start();
        documents.save(BEFORE, "관리자가 고친 글.", 1, 7L, InstructionConfirmation.NONE);
        InstructionCopies newer = mock(InstructionCopies.class);
        Image next = new Image(new InstructionCatalog(List.of(BEFORE)), newer, changes(Map.of()));

        next.start();

        verifyNoInteractions(newer);
        assertThat(next.sets.current().body(BEFORE)).isEqualTo("관리자가 고친 글.");
        assertThat(next.sets.current().edition()).isEqualTo(2);
    }


    @Test
    @DisplayName("글이나 판 번호 문서가 하나라도 없는 DB 는 채우지 않고 기동을 멈춘다")
    void stopsOnPartialDatabase() {
        InstructionTestSupport.clear(jdbc);
        image(BEFORE, COPY, Map.of()).start();
        jdbc.update("DELETE FROM memory WHERE collection = 'instructions' AND document_key = ?", FIRST.documentKey());

        assertStops(image(BEFORE, COPY, Map.of()), "sample@1 의 글도 변경 파일도 없다");
        assertThat(rowCount()).isEqualTo(1);

        InstructionTestSupport.clear(jdbc);
        image(BEFORE, COPY, Map.of()).start();
        jdbc.update("DELETE FROM memory WHERE collection = 'instructions' AND document_key = ?", InstructionId.EDITION_DOCUMENT);

        assertStops(image(BEFORE, COPY, Map.of()), "판 번호 문서가 없다");
        assertThat(rowCount()).isEqualTo(1);
    }


    @Test
    @DisplayName("선언에 맞지 않는 글이나 판 목록과 버전이 다른 글이 있으면 기동을 멈추고 본문은 알리지 않는다")
    void stopsOnInvalidRows() {
        InstructionTestSupport.clear(jdbc);
        image(BEFORE, COPY, Map.of()).start();

        assertStops(image(declared(FIRST, "missing_tool"), COPY, Map.of()), "코드가 쓰는 이름이 없다: missing_tool");

        jdbc.update("UPDATE memory SET revision = 9 WHERE document_key = ?", FIRST.documentKey());
        assertStops(image(BEFORE, COPY, Map.of()), "버전이 판 목록과 다르다");
    }


    @Test
    @DisplayName("첫 채우기가 확인에 걸리면 한 줄도 남지 않는다")
    void seedingIsAllOrNothing() {
        InstructionTestSupport.clear(jdbc);

        assertStops(image(declared(FIRST, "missing_tool"), COPY, Map.of()), "missing_tool");

        assertThat(rowCount()).isZero();
    }


    @Test
    @MysqlCase(MysqlCase.Reason.MIGRATION_DDL)
    @DisplayName("모양 번호가 오른 이미지는 관리자의 고침을 남긴 채 변경 파일로 새 글을 만들고, 앞 이미지로 되돌리면 앞 글이 그대로 돈다")
    void advancesContractAndRollsBack() {
        InstructionTestSupport.clear(jdbc);
        Image previous = image(BEFORE, COPY, Map.of());
        previous.start();
        documents.save(BEFORE, "도구는 old_tool 이다.\n관리자가 고친 문장.", 1, 7L, InstructionConfirmation.NONE);
        Image next = image(AFTER, COPY, CHANGE);

        next.start();

        assertThat(next.sets.current().body(AFTER)).isEqualTo("도구는 new_tool 이다.\n관리자가 고친 문장.");
        assertThat(next.sets.current().edition()).isEqualTo(3);
        assertThat(previous.sets.current().body(BEFORE)).as("아직 도는 앞 서버").isEqualTo("도구는 old_tool 이다.\n관리자가 고친 문장.");
        next.start();
        assertThat(next.sets.current().edition()).as("다시 떠도 글을 더 만들지 않는다").isEqualTo(3);

        Image rolledBack = image(BEFORE, COPY, Map.of());
        rolledBack.start();
        assertThat(rolledBack.sets.current().body(BEFORE)).isEqualTo("도구는 old_tool 이다.\n관리자가 고친 문장.");
    }


    @Test
    @MysqlCase(MysqlCase.Reason.MIGRATION_DDL)
    @DisplayName("되돌린 동안 앞 글만 고쳐졌으면 그 글에 변경 파일을 다시 적용해 새 버전을 만들고 물러난 글은 이력에 남긴다")
    void reappliesChangeAfterEditDuringRollback() {
        InstructionTestSupport.clear(jdbc);
        image(BEFORE, COPY, Map.of()).start();
        Image next = image(AFTER, COPY, CHANGE);
        next.start();
        image(BEFORE, COPY, Map.of()).start();
        documents.save(BEFORE, "도구는 old_tool 이다.\n되돌린 동안 고친 문장.", 1, 7L, InstructionConfirmation.NONE);

        next.start();

        assertThat(next.sets.current().body(AFTER)).isEqualTo("도구는 new_tool 이다.\n되돌린 동안 고친 문장.");
        assertThat(documents.history(AFTER).versions()).extracting(InstructionVersion::revision, InstructionVersion::body, InstructionVersion::savedBy, InstructionVersion::reason)
            .containsExactly(
                tuple(2, "도구는 new_tool 이다.\n되돌린 동안 고친 문장.", null, "CHANGE:sample/2.md"),
                tuple(1, "도구는 new_tool 이다.\n한 문장으로 알린다.", null, "CHANGE"));
    }


    @Test
    @MysqlCase(MysqlCase.Reason.MIGRATION_DDL)
    @DisplayName("앞 글과 새 글을 사람이 모두 고쳤으면 덮지 않고 멈추며, 앞 글을 되돌리면 새 글의 고침이 남은 채 뜬다")
    void neverOverwritesPersonsEditOnRedeploy() {
        InstructionTestSupport.clear(jdbc);
        image(BEFORE, COPY, Map.of()).start();
        Image next = image(AFTER, COPY, CHANGE);
        next.start();
        documents.save(AFTER, "도구는 new_tool 이다.\n새 이미지에서 고친 문장.", 1, 7L, InstructionConfirmation.NONE);
        documents.save(BEFORE, "도구는 old_tool 이다.\n되돌린 동안 고친 문장.", 1, 7L, InstructionConfirmation.NONE);

        assertStops(image(AFTER, COPY, CHANGE), "사람이 모두 고쳤다");

        documents.restore(BEFORE, 1, 2, 7L, InstructionConfirmation.NONE);
        next.start();
        assertThat(next.sets.current().body(AFTER)).isEqualTo("도구는 new_tool 이다.\n새 이미지에서 고친 문장.");
    }


    @Test
    @DisplayName("이미 적용한 변경 파일을 고치면 멈추고, 번호를 하나 더 올리면 사람이 고친 글에서 다음 글을 만든다")
    void requiresNewContractAfterChangeWasApplied() {
        InstructionTestSupport.clear(jdbc);
        image(BEFORE, COPY, Map.of()).start();
        image(AFTER, COPY, CHANGE).start();
        documents.save(AFTER, "도구는 new_tool 이다.\n새 이미지에서 고친 문장.", 1, 7L, InstructionConfirmation.NONE);

        assertStops(image(AFTER, COPY, Map.of(SECOND, change(2, "old_tool", "edited_tool"))), "이미 적용한 변경 파일이 달라졌다");

        InstructionDeclaration third = declared(SECOND.withContract(3), "third_tool");
        Image next = image(third, COPY, Map.of(SECOND, CHANGE.get(SECOND), third.id(), change(3, "new_tool", "third_tool")));
        next.start();
        assertThat(next.sets.current().body(third)).isEqualTo("도구는 third_tool 이다.\n새 이미지에서 고친 문장.");
    }


    @Test
    @DisplayName("첫 채우기가 다른 서버와 겹쳐 밀리면 한 번 더 읽어 이어 가고, 다시 밀리면 멈춘다")
    void retriesSeedingOnceWhenAnotherServerWins() {
        InstructionTestSupport.clear(jdbc);
        InstructionCopies copies = mock(InstructionCopies.class);
        when(copies.read()).thenThrow(new DataIntegrityViolationException("겹침")).thenReturn(COPY);
        Image late = new Image(new InstructionCatalog(List.of(BEFORE)), copies, changes(Map.of()));

        late.start();

        assertThat(late.sets.current().edition()).isEqualTo(1);
        InstructionTestSupport.clear(jdbc);
        InstructionCopies failing = mock(InstructionCopies.class);
        when(failing.read()).thenThrow(new DataIntegrityViolationException("겹침"));
        assertThatThrownBy(new Image(new InstructionCatalog(List.of(BEFORE)), failing, changes(Map.of()))::start)
            .isInstanceOf(DataIntegrityViolationException.class);
        verify(failing, times(2)).read();
    }


    @Test
    @DisplayName("다음 번호를 함께 배포해도 되돌린 동안 고친 앞 글을 먼저 보고, 다시 적용하지 못하면 고침을 버리지 않고 멈춘다")
    void checksEarlierEditBeforeMakingNextContract() {
        InstructionTestSupport.clear(jdbc);
        image(BEFORE, COPY, Map.of()).start();
        image(AFTER, COPY, CHANGE).start();
        documents.save(BEFORE, "도구 문장을 되돌린 동안 바꿨다.", 1, 7L, InstructionConfirmation.NONE);
        InstructionDeclaration third = declared(SECOND.withContract(3), "third_tool");
        Image next = image(third, COPY, Map.of(SECOND, CHANGE.get(SECOND), third.id(), change(3, "new_tool", "third_tool")));

        assertStops(next, "sample@1 을 앞 버전으로 되돌린 뒤 그 고침을 sample@2 에 저장한다");
        assertThat(rowCount()).as("판 번호 문서와 앞의 두 글만 있다").isEqualTo(3);

        documents.save(BEFORE, "도구는 old_tool 이다.\n되돌린 동안 고친 문장.", 2, 7L, InstructionConfirmation.NONE);
        next.start();
        assertThat(next.sets.current().body(third)).isEqualTo("도구는 third_tool 이다.\n되돌린 동안 고친 문장.");
    }


    @Test
    @DisplayName("관리자가 고쳐 변경 파일의 앞 문장을 찾지 못하면 기동을 멈추고 앞 글은 그대로다")
    void stopsWhenChangeDoesNotApply() {
        InstructionTestSupport.clear(jdbc);
        Image previous = image(BEFORE, COPY, Map.of());
        previous.start();
        documents.save(BEFORE, "도구 문장을 관리자가 바꿨다.", 1, 7L, InstructionConfirmation.NONE);

        assertStops(image(AFTER, COPY, CHANGE), "sample@2 변경 파일의 1번째 짝에서 바꿀 문장이 지금 글에 꼭 한 번 나오지 않는다");

        assertThat(rowCount()).isEqualTo(2);
        assertThat(previous.sets.current().body(BEFORE)).isEqualTo("도구 문장을 관리자가 바꿨다.");
    }


    @Test
    @DisplayName("도는 중에 새 판이 온전하지 않으면 마지막으로 확인한 한 벌을 계속 쓰고, 확인한 한 벌이 없으면 예외를 낸다")
    void keepsLastVerifiedSetWhileRunning() {
        InstructionTestSupport.clear(jdbc);
        Image running = image(BEFORE, COPY, Map.of());
        running.start();
        jdbc.update("UPDATE memory SET revision = 5, content = '모양이 틀린 목록' WHERE document_key = ?", InstructionId.EDITION_DOCUMENT);

        assertThat(running.sets.current().edition()).isEqualTo(1);
        assertThat(running.sets.current().body(BEFORE)).isEqualTo("도구는 old_tool 이다.\n한 문장으로 알린다.");
        assertThatThrownBy(() -> image(BEFORE, COPY, Map.of()).sets.current()).isInstanceOf(IncompleteInstructionsException.class);
    }


    @Test
    @DisplayName("배포 전 확인은 모양 번호가 오른 이미지의 변경 파일이 지금 글에 맞으면 통과하고 아무것도 쓰지 않는다")
    void checkPassesApplicableChangeWithoutWriting() {
        InstructionTestSupport.clear(jdbc);
        image(BEFORE, COPY, Map.of()).check();
        assertThat(rowCount()).as("빈 DB 를 채우지 않는다").isZero();
        image(BEFORE, COPY, Map.of()).start();
        documents.save(BEFORE, "도구는 old_tool 이다.\n관리자가 고친 문장.", 1, 7L, InstructionConfirmation.NONE);
        List<String> before = rows();

        image(AFTER, COPY, CHANGE).check();

        assertThat(rows()).isEqualTo(before);
        image(AFTER, COPY, CHANGE).start();
        before = rows();
        image(AFTER, COPY, CHANGE).check();
        assertThat(rows()).isEqualTo(before);
    }


    @Test
    @DisplayName("배포 전 확인은 앞 문장을 찾지 못하는 변경 파일과 이미 적용했는데 고친 변경 파일을 기동과 같은 까닭으로 막고 본문은 알리지 않는다")
    void checkStopsOnUnusableChange() {
        InstructionTestSupport.clear(jdbc);
        image(BEFORE, COPY, Map.of()).start();
        image(AFTER, COPY, CHANGE).start();
        List<String> before = rows();

        assertCheckStops(image(AFTER, COPY, Map.of(SECOND, change(2, "old_tool", "edited_tool"))), "이미 적용한 변경 파일이 달라졌다");
        assertThat(rows()).isEqualTo(before);

        InstructionTestSupport.clear(jdbc);
        image(BEFORE, COPY, Map.of()).start();
        documents.save(BEFORE, "도구 문장을 관리자가 바꿨다.\n한 문장으로 알린다.", 1, 7L, InstructionConfirmation.NONE);
        before = rows();

        assertCheckStops(image(AFTER, COPY, CHANGE), "sample@2 변경 파일의 1번째 짝에서 바꿀 문장이 지금 글에 꼭 한 번 나오지 않는다");
        assertThat(rows()).isEqualTo(before);
    }


    @Test
    @DisplayName("배포 전 확인은 앞 글과 새 글을 사람이 모두 고쳤으면 막고, 앞 글만 고쳤으면 통과한다")
    void checkSeesWhoSavedEachText() {
        InstructionTestSupport.clear(jdbc);
        image(BEFORE, COPY, Map.of()).start();
        image(AFTER, COPY, CHANGE).start();
        documents.save(BEFORE, "도구는 old_tool 이다.\n되돌린 동안 고친 문장.", 1, 7L, InstructionConfirmation.NONE);

        image(AFTER, COPY, CHANGE).check();

        documents.save(AFTER, "도구는 new_tool 이다.\n새 이미지에서 고친 문장.", 1, 7L, InstructionConfirmation.NONE);
        assertCheckStops(image(AFTER, COPY, CHANGE), "사람이 모두 고쳤다");
    }


    @Test
    @ExtendWith(OutputCaptureExtension.class)
    @DisplayName("배포 전 확인은 사본이 DB 와 다르거나 읽지 못해도 통과하고, 다른 지시문의 열쇠만 알린다")
    void checkOnlyReportsDifferentCopies(CapturedOutput output) {
        InstructionTestSupport.clear(jdbc);
        image(BEFORE, COPY, Map.of()).start();
        image(BEFORE, COPY, Map.of()).check();
        assertThat(output).doesNotContain("instruction copies");

        image(BEFORE, copy("사본에만 있는 글."), Map.of()).check();
        assertThat(output).contains("instruction copies differ from database, ignored instructions=[sample@1]")
            .doesNotContain("사본에만 있는 글", "한 문장으로 알린다");

        InstructionCopies broken = mock(InstructionCopies.class);
        when(broken.read()).thenThrow(new IllegalArgumentException("지시문의 머리를 읽지 못했다"));
        new Image(new InstructionCatalog(List.of(BEFORE)), broken, changes(Map.of())).check();
        assertThat(output).contains("instruction copies are unreadable");
    }


    @Test
    @MysqlCase(MysqlCase.Reason.MIGRATION_DDL)
    @DisplayName("아침 브리핑의 누르기 문장은 빈 DB 와 앞 번호까지 적용된 DB 어느 쪽으로 떠도 새 글로 쓰이고 앞 글은 그대로 남는다")
    void advancesBriefingClickRulesFromEmptyAndPreviousDatabase() {
        InstructionTestSupport.clear(jdbc);
        realImage(InstructionCatalog.current()).start();
        assertBriefingClickRules();

        InstructionTestSupport.clear(jdbc);
        InstructionId first = InstructionCatalog.BRIEFING.id().withContract(1);
        realImage(previousBriefing(first)).start();
        String before = stored(first);
        assertThat(before).contains("양식을 제출하거나 저장, 삭제, 보내기 같은 단추를 누르지 않는다.");

        realImage(InstructionCatalog.current()).check();
        realImage(InstructionCatalog.current()).start();

        assertBriefingClickRules();
        assertThat(stored(first)).isEqualTo(before);
    }


    private void assertBriefingClickRules() {
        Image image = realImage(InstructionCatalog.current());
        assertThat(image.sets.current().part(InstructionCatalog.BRIEFING, "web", Map.of("press", "")))
            .contains("그 밖에 필요한 공개 웹 페이지도 별도로 읽을 수 있다.")
            .doesNotContain("저장, 삭제, 보내기 같은 단추를")
            .as("비서가 저장한 값으로 로그인하고, 사람이 할 단계면 요청하지 않고 남긴다")
            .contains("browser_secret_fill 로 로그인 칸 번호와 종류를 골라 넣고", "휴대폰 승인이나 인증번호를 요청하는 단추", "url 없이 browser_login_needed 를 부른다")
            .doesNotContain("다시 로그인됐으면 이어서 읽는다");
        assertThat(image.sets.current().part(InstructionCatalog.BRIEFING, "rules"))
            .contains("알릴 내용이 없는 서비스나 날짜는 제목도 항목도 만들지 않는다.")
            .doesNotContain("확인하지 못했다고 짧게 적고");
        assertThat(image.sets.current().part(InstructionCatalog.BRIEFING, "web.press"))
            .contains("결제, 송금, 매수, 매도, 충전이 되는 단추는 누르지 않는다.",
                "비밀번호나 개인 정보를 바꾸는 양식의 저장과 변경 단추도 누르지 않는다.",
                "누르면 무엇이 되는지 모르면 누르지 않는다.");
    }


    @Test
    @MysqlCase(MysqlCase.Reason.MIGRATION_DDL)
    @DisplayName("계좌번호를 저장한 계좌로 보내는 기억 지침은 빈 DB 와 앞 번호까지 적용된 DB 어느 쪽으로 떠도 두 부분으로 쓰이고, 관리자가 끝에 더한 문장은 모든 실행이 받는 부분에 남는다")
    void advancesMemoryAccountRulesFromEmptyAndPreviousDatabase() {
        InstructionTestSupport.clear(jdbc);
        realImage(InstructionCatalog.current()).start();
        assertMemoryAccountRules();

        InstructionTestSupport.clear(jdbc);
        InstructionDeclaration now = InstructionCatalog.MEMORY;
        InstructionDeclaration first = new InstructionDeclaration(now.id().withContract(2), now.title(), Set.of(), now.slots(),
            now.names().stream().filter(name -> !Set.of("account_save", "account_list", "asked", "user_said", "memory_undo").contains(name)).collect(Collectors.toSet()));
        Image previous = realImage(replaced(now, first));
        previous.start();
        documents.save(first, previous.sets.current().body(first) + "\n관리자가 더한 문장.", 1, 7L, InstructionConfirmation.NONE);
        String before = stored(first.id());

        realImage(InstructionCatalog.current()).check();
        realImage(InstructionCatalog.current()).start();

        assertMemoryAccountRules();
        assertThat(realImage(InstructionCatalog.current()).sets.current().part(now, "common")).endsWith("\n관리자가 더한 문장.");
        assertThat(stored(first.id())).isEqualTo(before);
    }


    private void assertMemoryAccountRules() {
        InstructionSets sets = realImage(InstructionCatalog.current()).sets;
        assertThat(sets.current().part(InstructionCatalog.MEMORY, "account")).contains("account_save", "account_list");
        assertThat(sets.current().part(InstructionCatalog.MEMORY, "common")).startsWith("기억은 사용자에게 승인받지 않고 바로 저장된다.")
            .contains("요청해도 기억에 남기지 않는다.", "지운 뒤 24시간 동안 답 아래 되돌리기나 사용자의 요청에 따라 memory_undo 로 되돌릴 수 있다", "다음 메시지를 보내도 끝나지 않는다.")
            .doesNotContain("account_", "지운 뒤 다음 메시지를 보내기 전까지");
    }


    /** 저장소의 사본과 변경 파일을 든 이미지다. 선언보다 새 번호의 변경 파일은 그 이미지에 없던 것이라 뺀다. */
    private Image realImage(InstructionCatalog catalog) {
        Map<InstructionId, InstructionChange> known = new TreeMap<>(new InstructionChanges().read());
        known.keySet().removeIf(id -> catalog.declarations().stream()
            .anyMatch(declaration -> declaration.id().key().equals(id.key()) && declaration.id().contract() < id.contract()));
        return new Image(catalog, new InstructionCopies(), changes(known));
    }


    private static Set<String> without(Set<String> names, String added) {
        return names.stream().filter(name -> !name.equals(added)).collect(Collectors.toSet());
    }


    private static InstructionCatalog previousBriefing(InstructionId first) {
        InstructionDeclaration now = InstructionCatalog.BRIEFING;
        // 첫 번호의 글은 비서가 직접 로그인하는 도구와 칸을 말하지 않는다
        Set<String> names = now.names().stream()
            .filter(name -> !Set.of("browser_page_click", "browser_secret_fill", "login_result", "signed_in", "rejected", "neededHuman", "method").contains(name)).collect(Collectors.toSet());
        InstructionDeclaration previous = new InstructionDeclaration(first, now.title(), without(without(now.parts(), "web.press"), "lost"), without(now.slots(), "press"), names);
        return replaced(now, previous);
    }


    private static InstructionCatalog replaced(InstructionDeclaration now, InstructionDeclaration previous) {
        return new InstructionCatalog(InstructionCatalog.current().declarations().stream()
            .map(declaration -> declaration.equals(now) ? previous : declaration).toList());
    }


    private void assertStops(Image image, String problem) {
        assertThatThrownBy(image::start)
            .isInstanceOf(IncompleteInstructionsException.class)
            .hasMessageContaining(problem)
            .hasMessageNotContaining("한 문장으로 알린다");
    }


    private void assertCheckStops(Image image, String problem) {
        assertThatThrownBy(image::check)
            .isInstanceOf(IncompleteInstructionsException.class)
            .hasMessageContaining(problem)
            .hasMessageNotContaining("한 문장으로 알린다");
    }


    /** 지시문의 줄과 이력 전부다. */
    private List<String> rows() {
        return jdbc.queryForList(
            "SELECT CONCAT('now ', id, ' ', revision, ' ', content) FROM memory WHERE collection = 'instructions'"
                + " UNION ALL SELECT CONCAT('old ', memory_id, ' ', revision, ' ', content) FROM memory_revision WHERE collection = 'instructions' ORDER BY 1",
            String.class);
    }


    private String stored(InstructionId id) {
        return jdbc.queryForObject("SELECT content FROM memory WHERE scope = 'SERVICE' AND document_key = ?", String.class, id.documentKey());
    }


    private int rowCount() {
        return jdbc.queryForObject("SELECT COUNT(*) FROM memory WHERE collection = 'instructions'", Integer.class);
    }


    private Image image(InstructionDeclaration declaration, Map<InstructionId, InstructionDocument> copy, Map<InstructionId, InstructionChange> change) {
        InstructionCopies copies = mock(InstructionCopies.class);
        when(copies.read()).thenReturn(copy);
        return new Image(new InstructionCatalog(List.of(declaration)), copies, changes(change));
    }


    private static InstructionChanges changes(Map<InstructionId, InstructionChange> change) {
        InstructionChanges changes = mock(InstructionChanges.class);
        when(changes.read()).thenReturn(change);
        return changes;
    }


    private static InstructionChange change(int contract, String before, String after) {
        return InstructionChange.parse("---\nkey: sample\ncontract: %d\n---\n<<< 앞\n도구는 %s 이다.\n=== 뒤\n도구는 %s 이다.\n>>>\n".formatted(contract, before, after));
    }


    private static InstructionDeclaration declared(InstructionId id, String... names) {
        return new InstructionDeclaration(id, "시험 지시문", Set.of(), Set.of(), Set.of(names));
    }


    private static Map<InstructionId, InstructionDocument> copy(String body) {
        return Map.of(FIRST, InstructionDocument.parse("---\nkey: sample\ncontract: 1\n---\n" + body));
    }


    /** 이미지 하나다. 선언과 사본, 변경 파일이 이미지마다 다르고 DB 는 같다. */
    private final class Image {

        private final InstructionSets sets;
        private final InstructionStartup startup;
        private final InstructionCheck check;


        private Image(InstructionCatalog catalog, InstructionCopies copies, InstructionChanges changes) {
            this.sets = new InstructionSets(catalog, repository);
            this.startup = new InstructionStartup(catalog, copies, changes, store, repository, sets, manager);
            this.check = new InstructionCheck(catalog, copies, changes, new InstructionColumns(jdbc), repository, manager);
        }


        private void start() {
            startup.afterSingletonsInstantiated();
        }


        private void check() {
            check.run();
        }
    }
}
