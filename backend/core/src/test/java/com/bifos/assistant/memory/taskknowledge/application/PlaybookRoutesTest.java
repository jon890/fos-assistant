package com.bifos.assistant.memory.taskknowledge.application;

import com.bifos.assistant.shared.cache.RefreshableCaches;
import com.bifos.assistant.memory.taskknowledge.application.dto.PlaybookSite;
import com.bifos.assistant.memory.taskknowledge.domain.Playbook;
import com.bifos.assistant.memory.taskknowledge.application.dto.PlaybookFile;
import com.bifos.assistant.memory.domain.entity.Memory;
import com.bifos.assistant.memory.taskknowledge.domain.PlaybookFormat;
import com.bifos.assistant.memory.taskknowledge.infra.TaskKnowledgeRepository;
import java.time.Clock;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.stream.Stream;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;
import static org.mockito.ArgumentMatchers.anyList;

class PlaybookRoutesTest {
    private final ServicePlaybooks books = mock(ServicePlaybooks.class);
    private final PlaybookRoutes routes = new PlaybookRoutes(books);


    @Test
    @DisplayName("같은 사이트의 이전 절과 범용 절을 분리하고 평가 중 편집하면 다음 대화에서만 새 본문을 쓴다")
    void separatesRoutesAndRejectsChangedVersion() {
        var first = book("처음", 1);
        var next = book("편집", 2);
        when(books.findAvailable("store")).thenReturn(Optional.of(first), Optional.of(next));
        assertThatThrownBy(() -> routes.withBrowser(1L, 2L, "store", () -> {
            assertThat(routes.evaluation(1L, 2L).orElseThrow().playbook().sections()).extracting(Playbook.Section::body).containsExactly("처음");
            assertThat(routes.evaluation(2L, 2L)).isEmpty();
            assertThat(routes.evaluation(1L, 3L)).isEmpty();
        })).isInstanceOf(IllegalStateException.class).hasMessageContaining("바뀌었습니다");
        assertThat(routes.evaluation(1L, 2L)).isEmpty();
        routes.withBrowser(1L, 3L, "store", () -> assertThat(routes.evaluation(1L, 3L).orElseThrow().playbook().sections()).extracting(Playbook.Section::body).containsExactly("편집"));
    }


    @Test
    @DisplayName("브라우저 요령이 없는 사이트에서는 일반 대화가 기존 절을 계속 읽는다")
    void keepsOrdinarySectionsUntilBrowserGuideExists() {
        var first = legacyBook();
        assertThat(PlaybookRoutes.ordinary(first)).isEqualTo(first);
    }


    @Test
    @DisplayName("종료 플러그인의 브라우저 요령은 계속 주되 전용 요령만 남은 사이트는 관리자 기록에만 남긴다")
    void retainsBrowserPlaybookAfterPluginRetirement() {
        var repository = mock(TaskKnowledgeRepository.class);
        var files = Stream.concat(retiredFiles("blog", "naver-blog", ""),
            retiredFiles("store", "naver-shopping", "\n## 검색 {#browser-search}\n검색한다.\n")).toList();
        when(repository.publicFiles()).thenReturn(files);
        when(repository.publicFilesWithKeys(anyList())).thenAnswer(invocation -> {
            List<String> keys = invocation.getArgument(0);
            return files.stream().filter(file -> keys.contains(file.documentKey())).toList();
        });
        var source = new ServicePlaybooks(repository, new RefreshableCaches(Clock.systemUTC()));

        assertThat(source.all()).extracting(Playbook::site).containsExactly("store");
        assertThat(source.find("blog")).isPresent();
        assertThat(source.findAvailable("blog")).isEmpty();
        assertThat(source.siteKey("store.example.com")).contains("store");
        assertThat(PlaybookRoutes.ordinary(source.findAvailable("store").orElseThrow()).playbook().sections())
            .extracting(Playbook.Section::key).containsExactly("browser-search");
    }


    private static Stream<Memory> retiredFiles(String site, String connector, String browserSection) {
        var main = """
            ---
            site: %s
            title: 합성 사이트
            domains: [%s.example.com]
            connector: %s
            ---
            ## 이전 경로 {#old}
            이전 도구를 쓴다.
            %s
            """.formatted(site, site, connector, browserSection);
        return PlaybookFormat.FILES.stream().map(file -> {
            var row = mock(Memory.class);
            when(row.documentKey()).thenReturn(PlaybookFormat.documentKey(site, file));
            String key = file.substring(file.lastIndexOf('/') + 1, file.length() - 3);
            when(row.content()).thenReturn(PlaybookFormat.MAIN.equals(file) ? main : "## 이전 절 {#" + key + "}\n이전 도구를 쓴다.\n");
            return row;
        });
    }


    @Test
    @DisplayName("이전 절만 남았을 때 범용 구매를 시작하지 않는다")
    void stopsBeforeWork() {
        when(books.findAvailable("store")).thenReturn(Optional.of(legacyBook()));
        assertThatThrownBy(() -> routes.withBrowser(1L, 2L, "store", () -> {
            throw new AssertionError();
        }))
            .isInstanceOf(IllegalStateException.class);
    }


    @Test
    @DisplayName("범용 파일의 사용 날짜와 이전 경로 전용 파일의 버전이 바뀌어도 같은 평가를 유지한다")
    void ignoresUsageDatesAndUnrelatedFiles() {
        var first = book("처음", 1);
        var next = new PlaybookSite(first.playbook(), Map.of(
            "main", new PlaybookFile(1L, "main", "처음", 1, LocalDate.of(2026, 12, 13)),
            "other", new PlaybookFile(2L, "other", "이전 경로 편집", 2, null)));
        when(books.findAvailable("store")).thenReturn(Optional.of(first), Optional.of(next));
        routes.withBrowser(1L, 2L, "store", () -> assertThat(PlaybookRoutes.versions(routes.evaluation(1L, 2L).orElseThrow())).containsExactly("main@r1"));
    }


    @Test
    @DisplayName("연결 화면용 summary 절은 브라우저 요령이 있든 없든 비서가 읽는 절 목록에서 빠지고 나머지 절은 그대로 남는다")
    void dropsSummaryFromAssistantReads() {
        var files = Map.of("main", new PlaybookFile(1L, "main", "본문", 1, null));
        var plain = new PlaybookSite(new Playbook("store", "판매처", List.of(), null, List.of(
            new Playbook.Section("summary", "할 수 있는 일", "main", "상품을 찾아요"),
            new Playbook.Section("old", "기존", "main", "기존"),
            new Playbook.Section("terms", "약관", "main", "안내"))), files);
        var browser = new PlaybookSite(new Playbook("store", "판매처", List.of(), null, List.of(
            new Playbook.Section("summary", "할 수 있는 일", "main", "상품을 찾아요"),
            new Playbook.Section("browser-find", "검색", "main", "검색"),
            new Playbook.Section("terms", "약관", "main", "안내"))), files);

        assertThat(PlaybookRoutes.ordinary(plain).playbook().sections()).extracting(Playbook.Section::key).containsExactly("old", "terms");
        assertThat(PlaybookRoutes.ordinary(browser).playbook().sections()).extracting(Playbook.Section::key).containsExactly("browser-find", "terms");
    }


    private static PlaybookSite legacyBook() {
        var site = book("처음", 1);
        var playbook = site.playbook();
        return new PlaybookSite(new Playbook(playbook.site(), playbook.title(), playbook.domains(), playbook.connector(),
            List.of(playbook.sections().getFirst())), site.files());
    }


    private static PlaybookSite book(String body, int revision) {
        return new PlaybookSite(new Playbook("store", "판매처", List.of(), null, List.of(
            new Playbook.Section("old", "기존", "other", "기존"),
            new Playbook.Section("browser-find", "검색", "main", body))), Map.of(
                "main", new PlaybookFile(1L, "main", body, revision, null),
                "other", new PlaybookFile(2L, "other", "기존", 1, null)));
    }


    @Test
    @DisplayName("마지막 선택 절은 마지막 선택으로 받은 구매에만 주고 같은 이름의 이전 절을 대신하며, 이전 방식의 실행에는 새 절을 주지 않는다")
    void choiceSectionsFollowIntake() {
        var files = Map.of("main", new PlaybookFile(1L, "main", "본문", 1, null));
        var site = new PlaybookSite(new Playbook("store", "판매처", List.of(), null, List.of(
            new Playbook.Section("browser-search", "검색", "main", "검색"),
            new Playbook.Section("browser-checkout", "주문서 넘기기", "main", "ORDER_SHEET 로 넘긴다"),
            new Playbook.Section("browser-checkout-choice", "주문서 채우고 제출", "main", "마지막 선택대로 제출한다"),
            new Playbook.Section("choice", "이름만 같은 절", "main", "그대로"))), files);

        assertThat(PlaybookRoutes.forIntake(site, false).playbook().sections()).extracting(Playbook.Section::key)
            .containsExactly("browser-search", "browser-checkout", "choice");
        assertThat(PlaybookRoutes.forIntake(site, true).playbook().sections()).extracting(Playbook.Section::key)
            .containsExactly("browser-search", "browser-checkout-choice", "choice");
        assertThat(PlaybookRoutes.choice("-choice")).isFalse();
    }
}
