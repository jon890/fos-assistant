package com.bifos.assistant.worklog;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.bifos.assistant.crypto.domain.KeyOwner;
import com.bifos.assistant.crypto.domain.OwnedTextCipher;
import com.bifos.assistant.testsupport.BackendIntegrationTest;
import com.bifos.assistant.user.domain.AppUser;
import com.bifos.assistant.shared.domain.type.UserRole;
import com.bifos.assistant.user.infra.AppUserRepository;
import com.bifos.assistant.worklog.application.WorkLogResults;
import com.bifos.assistant.worklog.application.WorkLogUnavailable;
import com.bifos.assistant.worklog.application.WorkLogWriter;
import com.bifos.assistant.worklog.application.dto.WorkLogContext;
import com.bifos.assistant.worklog.application.dto.WorkLogEntry;
import com.bifos.assistant.worklog.domain.entity.WorkLog;
import com.bifos.assistant.worklog.domain.type.WorkLogKind;
import com.bifos.assistant.worklog.domain.type.WorkLogResult;
import com.bifos.assistant.worklog.infra.WorkLogRepository;
import java.time.Clock;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mockito.Mockito;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/** 작업 기록을 쓰고, 결과를 한 번 채우고, 원문과 줄을 지우는 길을 실제 저장소로 본다(ADR-20261203 / work-log). */
@BackendIntegrationTest
class WorkLogWriterTest {

    private static final JsonMapper JSON = JsonMapper.builder().build();

    @Autowired
    private WorkLogWriter writer;
    @Autowired
    private WorkLogResults results;
    @Autowired
    private WorkLogRepository logs;
    @Autowired
    private OwnedTextCipher cipher;
    @Autowired
    private AppUserRepository users;
    @Autowired
    private JdbcTemplate jdbc;

    private Long owner;
    private Long other;


    @BeforeEach
    void setUp() {
        owner = users.save(AppUser.of("work-log-" + UUID.randomUUID() + "@example.com", "주인", 1L, UserRole.MEMBER)).id();
        other = users.save(AppUser.of("work-log-" + UUID.randomUUID() + "@example.com", "다른 사람", 1L, UserRole.MEMBER)).id();
    }


    @Test
    @DisplayName("줄은 요약과 대상을 남기고 원문은 주인의 데이터 key 로 봉인해 평문이 저장되지 않는다")
    void sealsRaw() {
        WorkLog saved = writer.record(entry(owner, UUID.randomUUID(), "key-1", "{\"to\":\"friend@example.com\"}"));

        Map<String, Object> row = jdbc.queryForMap("SELECT summary, target, raw_sealed, raw_key_id, result FROM work_log WHERE id = ?", saved.id());
        assertThat(row.get("summary")).isEqualTo("Gmail 에서 메일 보내기를 했다");
        assertThat(row.get("target")).isEqualTo("Gmail");
        assertThat(row.get("result")).isNull();
        assertThat((String) row.get("raw_sealed")).doesNotContain("friend@example.com");
        String opened = cipher.open(saved.rawKeyId(), KeyOwner.user(owner), WorkLogWriter.aad(owner, "key-1"), saved.rawSealed()).orElseThrow();
        assertThat(JSON.readTree(opened).path("text").asString()).contains("friend@example.com");
        // 다른 사용자로는 풀리지 않는다
        assertThat(cipher.open(saved.rawKeyId(), KeyOwner.user(other), WorkLogWriter.aad(other, "key-1"), saved.rawSealed())).isEmpty();
    }


    @Test
    @DisplayName("같은 사용자의 같은 키는 새 줄 없이 앞 줄을 돌려주고 다른 사용자의 같은 키는 따로 남는다")
    void keepsOneRowPerKey() {
        WorkLog first = writer.record(entry(owner, null, "key-dup", "{}"));
        WorkLog again = writer.record(entry(owner, null, "key-dup", "{\"changed\":true}"));
        WorkLog others = writer.record(entry(other, null, "key-dup", "{}"));

        assertThat(again.id()).isEqualTo(first.id());
        assertThat(others.id()).isNotEqualTo(first.id());
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM work_log WHERE source_key = 'key-dup'", Integer.class)).isEqualTo(2);
    }


    @Test
    @DisplayName("64 KiB 를 넘는 원문은 앞부분과 전체 바이트 수, SHA-256 만 남긴다")
    void truncatesLargeRaw() {
        String raw = "가".repeat(30_000);
        WorkLog saved = writer.record(entry(owner, null, "key-large", raw));

        JsonNode packed = JSON.readTree(cipher.open(saved.rawKeyId(), KeyOwner.user(owner), WorkLogWriter.aad(owner, "key-large"), saved.rawSealed())
            .orElseThrow());
        assertThat(packed.path("bytes").asInt()).isEqualTo(90_000);
        assertThat(packed.path("sha256").asString()).hasSize(64);
        assertThat(packed.path("head").asString()).hasSize(65_536 / 3).matches("가+");
        assertThat(packed.has("text")).isFalse();
    }


    @Test
    @DisplayName("결과는 한 번만 채우고 끝난 실행의 hook 결과 줄만 결과 모름이 된다")
    void settlesOnce() {
        WorkLog done = writer.record(entry(owner, null, "key-settle", "{}"));
        WorkLog open = writer.record(new WorkLogEntry(new WorkLogContext(owner, null, null, null, 4242L), WorkLogKind.WRITE, "Gmail",
            "Gmail 에서 메일 보내기를 했다", WorkLogResults.HOOK_PREFIX + "key-open", "{}"));
        WorkLog card = writer.record(new WorkLogEntry(new WorkLogContext(owner, null, null, null, 4242L), WorkLogKind.WRITE, "Gmail",
            "Gmail 에서 메일 보내기를 했다", "card-key", "{}"));

        assertThat(results.settle(done.id(), WorkLogResult.DONE)).isTrue();
        assertThat(results.settle(done.id(), WorkLogResult.FAILED)).isFalse();
        assertThat(results.settleUnfinished(4242L)).isEqualTo(1);
        assertThat(results.settleBySource(owner, WorkLogResults.HOOK_PREFIX + "key-open", WorkLogResult.DONE)).isZero();

        assertThat(resultOf(done.id())).isEqualTo("DONE");
        assertThat(resultOf(open.id())).isEqualTo("UNKNOWN");
        // 승인 카드처럼 Control Plane 이 결과를 채우는 줄은 실행이 끝나도 그대로 둔다
        assertThat(resultOf(card.id())).isNull();
    }


    @Test
    @DisplayName("대화를 지우면 그 대화 줄의 원문만 지우고 요약과 결과, 다른 대화의 원문은 남는다")
    void erasesConversationRaw() {
        UUID deleted = UUID.randomUUID();
        WorkLog erased = writer.record(entry(owner, deleted, "key-erase", "{}"));
        WorkLog kept = writer.record(entry(owner, UUID.randomUUID(), "key-keep", "{}"));
        results.settle(erased.id(), WorkLogResult.DONE);

        assertThat(results.eraseConversation(deleted)).isEqualTo(1);

        Map<String, Object> row = jdbc.queryForMap(
            "SELECT raw_sealed, raw_key_id, raw_erased_at, summary, result FROM work_log WHERE id = ?", erased.id());
        assertThat(row.get("raw_sealed")).isNull();
        assertThat(row.get("raw_key_id")).isNull();
        assertThat(row.get("raw_erased_at")).isNotNull();
        assertThat(row.get("summary")).isEqualTo("Gmail 에서 메일 보내기를 했다");
        assertThat(row.get("result")).isEqualTo("DONE");
        assertThat(jdbc.queryForObject("SELECT raw_sealed FROM work_log WHERE id = ?", String.class, kept.id())).isNotNull();
    }


    @Test
    @DisplayName("사용자 정리는 그 사용자의 줄만 지운다")
    void purgesUserRows() {
        writer.record(entry(owner, null, "key-purge", "{}"));
        WorkLog others = writer.record(entry(other, null, "key-purge", "{}"));

        assertThat(results.purgeUser(owner)).isEqualTo(1);

        assertThat(logs.findByUserIdAndSourceKey(owner, "key-purge")).isEmpty();
        assertThat(logs.findByUserIdAndSourceKey(other, "key-purge")).map(WorkLog::id).contains(others.id());
    }


    @Test
    @DisplayName("원문을 봉인하지 못하면 줄을 쓰지 않고 실패한다")
    void failsWithoutSealing() {
        OwnedTextCipher broken = Mockito.mock(OwnedTextCipher.class);
        Mockito.when(broken.enabled()).thenReturn(true);
        Mockito.when(broken.seal(Mockito.any(), Mockito.anyString(), Mockito.anyString())).thenThrow(new IllegalStateException("data key"));
        WorkLogWriter failing = new WorkLogWriter(logs, broken, Clock.systemUTC());

        assertThatThrownBy(() -> failing.record(entry(owner, null, "key-broken", "{}"))).isInstanceOf(WorkLogUnavailable.class);
        Mockito.when(broken.enabled()).thenReturn(false);
        assertThatThrownBy(() -> failing.record(entry(owner, null, "key-broken", "{}"))).isInstanceOf(WorkLogUnavailable.class);
        assertThat(logs.findByUserIdAndSourceKey(owner, "key-broken")).isEmpty();
    }


    private String resultOf(Long id) {
        return jdbc.queryForObject("SELECT result FROM work_log WHERE id = ?", String.class, id);
    }


    private static WorkLogEntry entry(Long userId, UUID conversation, String key, String raw) {
        return new WorkLogEntry(new WorkLogContext(userId, 7L, "비서", conversation, null), WorkLogKind.SEND, "Gmail",
            "Gmail 에서 메일 보내기를 했다", key, raw);
    }
}
