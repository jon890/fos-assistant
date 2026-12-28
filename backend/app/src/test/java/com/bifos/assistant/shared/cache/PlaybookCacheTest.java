package com.bifos.assistant.shared.cache;

import static org.assertj.core.api.Assertions.assertThat;

import com.bifos.assistant.memory.taskknowledge.application.ServicePlaybookEdits;
import com.bifos.assistant.memory.taskknowledge.application.ServicePlaybooks;
import com.bifos.assistant.memory.taskknowledge.domain.Playbook;
import com.bifos.assistant.memory.taskknowledge.domain.PlaybookFormat;
import com.bifos.assistant.shared.domain.type.UserRole;
import com.bifos.assistant.testsupport.BackendIntegrationTest;
import com.bifos.assistant.testsupport.ThreadSqlCounter;
import com.bifos.assistant.user.domain.AppUser;
import com.bifos.assistant.user.infra.AppUserRepository;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.stream.Collectors;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.support.TransactionTemplate;

/** 메모리에 둔 공용 playbook 의 사이트 목록이 관리자의 편집을 바로 따라가는지 본다. */
@BackendIntegrationTest
class PlaybookCacheTest {

    private static final String SITE = "cacheshop-com";

    @Autowired
    ServicePlaybooks playbooks;

    @Autowired
    ServicePlaybookEdits edits;

    @Autowired
    AppUserRepository users;

    @Autowired
    TransactionTemplate transactions;

    @Autowired
    JdbcTemplate jdbc;

    private Long admin;


    @BeforeEach
    void setUp() {
        admin = users.save(AppUser.of("cache-" + UUID.randomUUID() + "@example.com", "관리자", 1L, UserRole.ADMIN)).id();
    }


    @Test
    @DisplayName("관리자가 사이트를 만들고 고치고 되돌리고 지우면 바로 다음 읽기가 그 목록을 준다")
    void followsEveryEdit() {
        assertThat(title()).isEmpty();

        edits.createDirectly(admin, SITE, files("첫 이름"));
        assertThat(title()).contains("첫 이름");
        assertThat(queries()).isZero();

        edits.save(admin, SITE, PlaybookFormat.MAIN, 1, content("새 이름"));
        assertThat(title()).contains("새 이름");

        edits.restore(admin, SITE, PlaybookFormat.MAIN, 2, 1);
        assertThat(title()).contains("첫 이름");

        edits.delete(admin, SITE, playbooks.find(SITE).orElseThrow().files().entrySet().stream()
            .collect(Collectors.toMap(Map.Entry::getKey, file -> file.getValue().revision())));
        assertThat(title()).isEmpty();
    }


    @Test
    @DisplayName("되돌린 편집은 목록에 남지 않는다")
    void ignoresRolledBackEdit() {
        edits.createDirectly(admin, SITE, files("첫 이름"));
        assertThat(title()).contains("첫 이름");

        transactions.executeWithoutResult(status -> {
            edits.save(admin, SITE, PlaybookFormat.MAIN, 1, content("되돌릴 이름"));
            assertThat(title()).contains("되돌릴 이름");
            status.setRollbackOnly();
        });

        assertThat(title()).contains("첫 이름");
    }


    private Optional<String> title() {
        return playbooks.all().stream().filter(playbook -> SITE.equals(playbook.site())).map(Playbook::title).findFirst();
    }


    private long queries() {
        ThreadSqlCounter.start();
        playbooks.all();
        return ThreadSqlCounter.stop();
    }


    private static Map<String, String> files(String title) {
        return PlaybookFormat.FILES.stream().collect(Collectors.toMap(path -> path,
            path -> PlaybookFormat.MAIN.equals(path) ? content(title) : "## 절 {#section-" + PlaybookFormat.FILES.indexOf(path) + "}\n확인한다."));
    }


    private static String content(String title) {
        return """
            ---
            site: %s
            title: %s
            domains: [cacheshop.com]
            ---
            ## 주문 {#orders}
            주문 목록을 연다.
            """.formatted(SITE, title);
    }
}
