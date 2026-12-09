package com.bifos.assistant.memory.taskknowledge.application;

import org.springframework.jdbc.core.ConnectionCallback;
import static org.assertj.core.api.Assertions.assertThat;

import com.bifos.assistant.memory.taskknowledge.domain.Playbook;
import com.bifos.assistant.memory.taskknowledge.domain.PlaybookFormat;
import db.migration.V20261206142728__SeedServicePlaybooks;
import db.migration.V20261206142748__SeedBrowserPlaybook;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;

/** 브라우저 공통 요령을 넣고 사이트 파일을 한 번 정리하는 배포 마이그레이션과 그 리소스를 확인한다. */
class BrowserPlaybookSeedTest {

    private static final String UNTOUCHED = "oliveyoung";
    private static final String EDITED = "coupang";
    private static final String FLOW = "references/flow.md";


    @Test
    @DisplayName("공통 요령 첫 본문은 설계의 절을 모두 갖고 사이트 이름, 도메인, 개인 정보, 다시 시도하는 횟수가 없다")
    void seedHasDesignedSectionsWithoutSiteNames() {
        String seed = V20261206142748__SeedBrowserPlaybook.seed();
        Playbook common = PlaybookFormat.parse(PlaybookFormat.COMMON, Map.of(PlaybookFormat.MAIN, seed));

        assertThat(common.sections()).extracting(Playbook.Section::key)
            .containsExactly("read-first", "popups", "expand", "next-page", "frames", "verify-after", "slow-page", "handoff");
        assertThat(common.domains()).isEmpty();
        assertThat(PlaybookFormat.containsPrivateData(seed)).isFalse();
        assertThat(seed).doesNotContain("3번", "두 번까지", "최대");
        V20261206142728__SeedServicePlaybooks.originals().forEach((site, files) -> {
            Playbook playbook = PlaybookFormat.parse(site, files);
            assertThat(seed).doesNotContain(playbook.title());
            playbook.domains().forEach(domain -> assertThat(seed).doesNotContain(domain));
        });
    }


    @Test
    @DisplayName("정리본은 원래 파일과 합쳐 형식 검사를 통과하고 절 key 목록이 같으며 횟수를 남기지 않는다")
    void cleanupsKeepSections() {
        var originals = V20261206142728__SeedServicePlaybooks.originals();
        var cleaned = V20261206142748__SeedBrowserPlaybook.cleanups();

        V20261206142748__SeedBrowserPlaybook.validateResources(V20261206142748__SeedBrowserPlaybook.seed(), originals, cleaned);
        assertThat(cleaned).isNotEmpty();
        cleaned.values().forEach(files -> files.values().forEach(content -> assertThat(content).doesNotContain("3번")));
        assertThat(V20261206142748__SeedBrowserPlaybook.overlapLines(originals, cleaned))
            .contains("카드를 마쳤다고 하면 멈춘 화면을 한 번 다시 읽는다.", "화면을 다시 읽어 지금 어느 화면인지 확인한다")
            .noneMatch(line -> line.isBlank() || line.startsWith("#"));
    }


    @Test
    @DisplayName("빈 자리에 공통 요령을 넣고, 고치지 않은 파일은 정리본과 수정자 없는 이력으로, 고친 파일은 본문을 두고 겹친 줄만 표시한다")
    void migratesUntouchedAndMarksEdited() {
        String url = "jdbc:h2:mem:browser-playbook-" + UUID.randomUUID() + ";MODE=MySQL;DB_CLOSE_DELAY=-1";
        Flyway.configure().dataSource(url, "sa", "").target("20261206142747").load().migrate();
        var jdbc = new JdbcTemplate(new DriverManagerDataSource(url, "sa", ""));
        String editedKey = PlaybookFormat.documentKey(EDITED, FLOW);
        jdbc.update("update memory set revision = 2 where document_key = ?", editedKey);
        String editedContent = jdbc.queryForObject("select content from memory where document_key = ?", String.class, editedKey);

        Flyway.configure().dataSource(url, "sa", "").target("20261206142748").load().migrate();

        var common = jdbc.queryForMap("select content, revision from memory where document_key = ?",
            PlaybookFormat.documentKey(PlaybookFormat.COMMON, PlaybookFormat.MAIN));
        assertThat(common).containsEntry("CONTENT", V20261206142748__SeedBrowserPlaybook.seed()).containsEntry("REVISION", 1);

        String untouchedKey = PlaybookFormat.documentKey(UNTOUCHED, FLOW);
        var untouched = jdbc.queryForMap("select id, content, revision, task_common_overlap from memory where document_key = ?", untouchedKey);
        assertThat(untouched).containsEntry("CONTENT", V20261206142748__SeedBrowserPlaybook.cleanups().get(UNTOUCHED).get(FLOW))
            .containsEntry("REVISION", 2).containsEntry("TASK_COMMON_OVERLAP", null);
        var history = jdbc.queryForMap("select content, revision, changed_by_user_id from memory_revision where memory_id = ?", untouched.get("ID"));
        assertThat(history).containsEntry("CONTENT", V20261206142728__SeedServicePlaybooks.originals().get(UNTOUCHED).get(FLOW))
            .containsEntry("REVISION", 1).containsEntry("CHANGED_BY_USER_ID", null);

        var edited = jdbc.queryForMap("select content, revision, cast(task_common_overlap as varchar) overlap from memory where document_key = ?",
            editedKey);
        assertThat(edited).containsEntry("CONTENT", editedContent).containsEntry("REVISION", 2);
        assertThat((String)edited.get("OVERLAP")).contains("접힌 메뉴를 먼저 펼친다");

        String blog = PlaybookFormat.documentKey("naver-blog", PlaybookFormat.MAIN);
        assertThat(jdbc.queryForMap("select revision, task_common_overlap from memory where document_key = ?", blog))
            .containsEntry("REVISION", 1).containsEntry("TASK_COMMON_OVERLAP", null);
    }


    @Test
    @DisplayName("공통 요령이 이미 있으면 본문을 덮지 않는다")
    void keepsExistingCommon() {
        String url = "jdbc:h2:mem:browser-playbook-" + UUID.randomUUID() + ";MODE=MySQL;DB_CLOSE_DELAY=-1";
        Flyway.configure().dataSource(url, "sa", "").target("20261206142747").load().migrate();
        var jdbc = new JdbcTemplate(new DriverManagerDataSource(url, "sa", ""));
        String existing = "---\nsite: browser\ntitle: 브라우저 공통\n---\n\n## 먼저 읽기 {#read-first}\n\n관리자가 먼저 쓴 요령이다.\n";
        jdbc.execute((ConnectionCallback<Void>)connection -> {
            V20261206142748__SeedBrowserPlaybook.insertCommon(connection, existing);
            return null;
        });

        Flyway.configure().dataSource(url, "sa", "").target("20261206142748").load().migrate();

        assertThat(jdbc.queryForList("select content from memory where document_key = ?", String.class,
            PlaybookFormat.documentKey(PlaybookFormat.COMMON, PlaybookFormat.MAIN))).isEqualTo(List.of(existing));
    }
}
