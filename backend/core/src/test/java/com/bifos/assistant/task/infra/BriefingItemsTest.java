package com.bifos.assistant.task.infra;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import com.bifos.assistant.crypto.domain.TextCipher;
import com.bifos.assistant.shared.error.ApiException;
import com.bifos.assistant.shared.error.ErrorCode;
import com.bifos.assistant.task.domain.BriefingWebService;
import com.bifos.assistant.task.domain.Task;
import com.bifos.assistant.task.domain.type.TaskKind;
import com.bifos.assistant.task.infra.repository.TaskRepository;
import java.time.Instant;
import java.util.Map;
import java.util.Optional;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

class BriefingItemsTest {
    private final TaskRepository tasks = mock(TaskRepository.class);
    private final TextCipher cipher = mock(TextCipher.class);
    private final BriefingItems items = new BriefingItems(tasks, cipher, new TransactionTemplate(mock(PlatformTransactionManager.class)));
    private final Task task = mock(Task.class);


    @BeforeEach
    void usePlaintextItems() {
        when(task.briefingItemsKeyId()).thenReturn(null);
    }


    @Test
    @DisplayName("저장한 값이 없으면 빈 목록과 빈 지침을 돌려준다")
    void readsMissingItemsAsEmpty() {
        assertThat(items.webServices(task)).hasValueSatisfying(web -> assertThat(web).isEmpty());
        assertThat(items.connectorGuides(task)).hasValueSatisfying(guides -> assertThat(guides).isEmpty());
        verifyNoInteractions(cipher);
    }


    @Test
    @DisplayName("평문이 깨진 JSON이거나 객체가 아니면 복호화를 시도하지 않고 읽기와 수정을 거절한다")
    void rejectsMalformedPlaintext() {
        for (String invalid : new String[] {"{", "[]", "null"}) {
            when(task.briefingItems()).thenReturn(invalid);
            assertUnreadable();
        }
        verifyNoInteractions(cipher);
    }


    @Test
    @DisplayName("암호문을 열지 못하면 내용이 유효한 JSON처럼 보여도 읽기와 수정을 거절한다")
    void rejectsUnopenedCiphertext() {
        when(task.id()).thenReturn(2L);
        when(task.ownerUserId()).thenReturn(1L);
        when(task.briefingItemsKeyId()).thenReturn(3L);
        when(task.briefingItems()).thenReturn("{}");
        String aad = "task:2:briefing_items:user:1";
        when(cipher.open(3L, 1L, aad, "{}")).thenReturn(Optional.empty());

        assertUnreadable();

        verify(cipher, times(3)).open(3L, 1L, aad, "{}");
    }


    private void assertUnreadable() {
        when(tasks.findByOwnerUserIdAndKindForUpdate(1L, TaskKind.BRIEFING)).thenReturn(Optional.of(task));
        assertThat(items.webServices(task)).isEmpty();
        assertThat(items.connectorGuides(task)).isEmpty();
        assertThatThrownBy(() -> items.updateConnectorGuide(1L, "a", "지침"))
            .isInstanceOfSatisfying(ApiException.class, ex -> assertThat(ex.code()).isEqualTo(ErrorCode.BRIEFING_ITEMS_UNREADABLE));
    }


    @Test
    @DisplayName("빈 지침과 필수 값이 빠진 웹 서비스만 건너뛰고 순서와 선택 칸의 기본값을 지킨다")
    void readsValidEntriesInOrder() {
        when(task.briefingItems()).thenReturn("""
            {"connectors":{"z":" 글 ","x":3,"y":" ","a":"둘"},"web":[
              {"id":"b","url":"u","site":"s","addedAt":"잘못된 시각"},
              null,{"url":"u","site":"s"},{"id":"c","url":"","site":"s"},
              {"id":"a","url":"v","site":"t","name":"이름","read":"글","enabled":true,"loginRequired":true,"addedAt":"2026-01-01T00:00:00Z"}]}
            """);
        assertThat(items.connectorGuides(task).orElseThrow()).containsExactly(Map.entry("z", " 글 "), Map.entry("a", "둘"));
        assertThat(items.webServices(task).orElseThrow()).containsExactly(
            new BriefingWebService("b", "s", "u", "s", "", false, false, null),
            new BriefingWebService("a", "이름", "v", "t", "글", true, true, Instant.parse("2026-01-01T00:00:00Z")));
    }


    @Test
    @DisplayName("로그인 표시는 같은 번호의 첫 항목만 바꾸고 버전과 모르는 칸, 잘못된 행도 그대로 저장한다")
    void keepsUnknownFieldsOnLoginChange() {
        when(task.id()).thenReturn(2L);
        when(tasks.findByOwnerUserIdAndKindForUpdate(1L, TaskKind.BRIEFING)).thenReturn(Optional.of(task));
        when(task.briefingItems()).thenReturn("""
            {"v":2,"other":[1],"web":[false,{"id":"a","extra":3},{"id":"a"}]}
            """);
        items.markLoginRequired(1L, Map.of("a", true, "b", true));
        verify(tasks).writeBriefingItems(2L, """
            {"v":2,"other":[1],"web":[false,{"id":"a","extra":3,"loginRequired":true},{"id":"a"}]}""", null);
    }


    @Test
    @DisplayName("웹 서비스를 더하면 기존 행 뒤에 번호와 기본 상태, 등록 시각을 정해진 칸 순서로 저장한다")
    void appendsWebService() {
        when(task.id()).thenReturn(2L);
        when(tasks.findByOwnerUserIdAndKindForUpdate(1L, TaskKind.BRIEFING)).thenReturn(Optional.of(task));
        when(task.briefingItems()).thenReturn("""
            {"web":[false]}
            """);
        items.addWebService(1L, "이름", "주소", "사이트", "글", Instant.EPOCH);
        var saved = ArgumentCaptor.forClass(String.class);
        verify(tasks).writeBriefingItems(eq(2L), saved.capture(), isNull());
        assertThat(saved.getValue().replaceFirst("w[0-9a-f]{8}", "번호")).isEqualTo("""
            {"web":[false,{"id":"번호","name":"이름","url":"주소","site":"사이트","read":"글","enabled":true,"loginRequired":false,"addedAt":"1970-01-01T00:00:00Z"}],"v":1}""");
    }
}
