package com.bifos.assistant.memory.taskknowledge.application;

import com.bifos.assistant.memory.taskknowledge.application.dto.PlaybookSite;
import com.bifos.assistant.memory.taskknowledge.domain.Playbook;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class PlaybookRoutesTest {
    private final ServicePlaybooks books = mock(ServicePlaybooks.class);
    private final PlaybookRoutes routes = new PlaybookRoutes(books);


    @Test
    @DisplayName("같은 사이트의 이전 절과 범용 절을 분리하고 평가 중 편집하면 다음 대화에서만 새 본문을 쓴다")
    void separatesRoutesAndRejectsChangedVersion() {
        var first = book("처음");
        var next = book("편집");
        when(books.find("store")).thenReturn(Optional.of(first), Optional.of(next));
        assertThat(PlaybookRoutes.select(first, false).playbook().sections()).extracting(Playbook.Section::key).containsExactly("old");
        assertThatThrownBy(() -> routes.withBrowser(1L, 2L, "store", () -> {
            assertThat(routes.evaluation(1L, 2L).orElseThrow().playbook().sections()).extracting(Playbook.Section::body).containsExactly("처음");
            assertThat(routes.evaluation(2L, 2L)).isEmpty();
            assertThat(routes.evaluation(1L, 3L)).isEmpty();
        })).isInstanceOf(IllegalStateException.class).hasMessageContaining("바뀌었습니다");
        assertThat(routes.evaluation(1L, 2L)).isEmpty();
        routes.withBrowser(1L, 3L, "store", () -> assertThat(routes.evaluation(1L, 3L).orElseThrow().playbook().sections()).extracting(Playbook.Section::body).containsExactly("편집"));
    }


    @Test
    @DisplayName("이전 절만 남았을 때 범용 구매를 시작하지 않는다")
    void stopsBeforeWork() {
        when(books.find("store")).thenReturn(Optional.of(PlaybookRoutes.select(book("처음"), false)));
        assertThatThrownBy(() -> routes.withBrowser(1L, 2L, "store", () -> {
            throw new AssertionError();
        }))
            .isInstanceOf(IllegalStateException.class);
    }


    private static PlaybookSite book(String body) {
        return new PlaybookSite(new Playbook("store", "판매처", List.of(), null, List.of(
            new Playbook.Section("old", "기존", "main", "기존"),
            new Playbook.Section("browser-find", "검색", "main", body))), Map.of());
    }
}
