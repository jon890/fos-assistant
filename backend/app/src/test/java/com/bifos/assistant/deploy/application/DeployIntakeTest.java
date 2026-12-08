package com.bifos.assistant.deploy.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.bifos.assistant.deploy.application.dto.Admission;
import com.bifos.assistant.deploy.application.dto.IntakeStatus;
import com.bifos.assistant.deploy.application.dto.IntakeStatus.State;
import com.bifos.assistant.shared.domain.type.UserRole;
import com.bifos.assistant.shared.error.ApiException;
import com.bifos.assistant.shared.error.ErrorCode;
import com.bifos.assistant.testsupport.BackendIntegrationTest;
import com.bifos.assistant.testsupport.InternalResponseContract;
import com.bifos.assistant.testsupport.TestClock;
import com.bifos.assistant.user.domain.AppUser;
import com.bifos.assistant.user.infra.AppUserRepository;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.time.Instant;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.jdbc.core.JdbcTemplate;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * 받지 않기 켜기, 조회, 풀기와 두 시계를 본다(무중단 배포 스펙 REQ3, REQ5, REQ7, REQ10). 운영 요청은 실제 HTTP 와 보안 필터로 부른다.
 *
 * <p>끊길 일은 입장권으로 만든다. 각 기능의 끊길 일은 {@code DeployIntakeApiTest} 가 본다.
 */
@BackendIntegrationTest
class DeployIntakeTest {
    private static final JsonMapper MAPPER = JsonMapper.builder().build();
    private static final String TOKEN = "Bearer test-deploy-token";
    private static final Instant T0 = Instant.parse("2026-12-03T09:00:00Z");

    @LocalServerPort
    int port;

    @Autowired
    DeployIntake intake;

    @Autowired
    TestClock clock;

    @Autowired
    AppUserRepository users;

    @Autowired
    JdbcTemplate jdbc;


    @BeforeEach
    void setUp() {
        DeployIntakeTestSupport.settleLeftoverWork(jdbc);
        clock.set(T0);
    }


    @AfterEach
    void tearDown() {
        jdbc.update("DELETE FROM notification");
        users.deleteAll();
    }


    @Test
    @DisplayName("토큰이 없거나 틀리면 세 요청 모두 401 이고 받지 않기가 켜지지 않는다")
    void rejectsMissingOrWrongToken() throws Exception {
        assertThat(send("POST", "/pause", null).statusCode()).isEqualTo(401);
        assertThat(send("POST", "/pause", "Bearer wrong").statusCode()).isEqualTo(401);
        assertThat(send("GET", "/1", null).statusCode()).isEqualTo(401);
        assertThat(send("POST", "/1/release", null).statusCode()).isEqualTo(401);
        assertThat(intake.admitRequest()).isPresent().get().satisfies(Admission::close);
    }


    @Test
    @DisplayName("끊길 일이 없으면 켜자마자 DRAINED 이고, 풀 때까지 사람 요청과 이어지는 실행을 막으며 풀면 다시 받는다")
    void drainsAtOnceWhenNothingRunsAndReleases() throws Exception {
        JsonNode paused = ok("POST", "/pause");
        long id = paused.get("pauseId").longValue();
        assertThat(paused.get("state").stringValue()).isEqualTo("DRAINED");
        assertThat(ok("POST", "/pause").get("pauseId").longValue()).as("이미 켜져 있으면 같은 번호").isEqualTo(id);

        assertThat(intake.admitRequest()).isEmpty();
        assertThat(intake.admitAuto()).isEmpty();
        assertThat(intake.admitFollowUp()).isEmpty();
        assertThatThrownBy(() -> intake.checkSubmit("test"))
            .isInstanceOfSatisfying(ApiException.class, ex -> assertThat(ex.code()).isEqualTo(ErrorCode.SERVICE_UPDATING));

        assertThat(ok("POST", "/" + id + "/release").get("state").stringValue()).isEqualTo("RELEASED");
        assertThat(ok("POST", "/" + id + "/release").get("state").stringValue()).as("이미 닫힌 번호도 성공").isEqualTo("RELEASED");
        assertThat(ok("GET", "/" + id).get("state").stringValue()).isEqualTo("RELEASED");
        Optional<Admission> admitted = intake.admitRequest();
        assertThat(admitted).isPresent();
        admitted.get().close();
    }


    @Test
    @DisplayName("기다리는 중에는 입장권까지 종류별로 세어 WAITING 이고, 이어지는 실행만 열며, 3분이 지나면 접고 다시 받는다")
    void waitsOnAdmissionsAndAbortsAfterThreeMinutes() throws Exception {
        Admission running = intake.admitRequest().orElseThrow();
        JsonNode paused = ok("POST", "/pause");
        long id = paused.get("pauseId").longValue();
        assertThat(paused.get("state").stringValue()).isEqualTo("WAITING");
        assertThat(paused.get("work").get(DeployIntake.ADMISSIONS).intValue()).isEqualTo(1);
        assertThat(paused.get("remainingSeconds").longValue()).isEqualTo(180);

        assertThat(intake.admitRequest()).isEmpty();
        assertThat(intake.admitAuto()).isEmpty();
        Admission followUp = intake.admitFollowUp().orElseThrow();
        followUp.close();
        intake.checkSubmit("test");

        clock.advance(Duration.ofMinutes(3));
        JsonNode aborted = ok("GET", "/" + id);
        assertThat(aborted.get("state").stringValue()).isEqualTo("ABORTED");
        assertThat(ok("POST", "/" + id + "/release").get("state").stringValue()).isEqualTo("ABORTED");
        running.close();
        Admission next = intake.admitRequest().orElseThrow();
        next.close();
    }


    @Test
    @DisplayName("일정도 기다리는 중인 줄을 3분에 접지만 DRAINED 로는 바꾸지 않는다")
    void tickAbortsButNeverDrains() {
        Admission running = intake.admitRequest().orElseThrow();
        Long id = intake.pause(false).pauseId();
        running.close();

        intake.tick();
        assertThat(jdbc.queryForObject("SELECT drained_at FROM deploy_pause WHERE id = ?", Instant.class, id))
            .as("조회만 DRAINED 로 바꾼다").isNull();
        clock.advance(Duration.ofMinutes(3));
        intake.tick();
        assertThat(intake.status(id).state()).isEqualTo(State.ABORTED);
    }


    @Test
    @DisplayName("DRAINED 인 줄은 3분이 지나도 접지 않고, 서버가 다시 떠도 받지 않기가 이어진다")
    void drainedSurvivesAbortClockAndRestart() {
        Long id = intake.pause(false).pauseId();
        clock.advance(Duration.ofMinutes(4));
        DeployIntakeTestSupport.forget(intake);

        intake.tick();
        assertThat(intake.status(id).state()).isEqualTo(State.DRAINED);
        assertThat(intake.admitRequest()).isEmpty();
        assertThat(intake.admitFollowUp()).isEmpty();
    }


    @Test
    @DisplayName("DRAINED 뒤 15분이 지나도 풀지 않으면 서버가 풀고 접근이 남은 관리자에게만 알린다")
    void autoReleasesAfterFifteenMinutesAndNotifiesAdmins() {
        AppUser admin = users.save(AppUser.of("admin-" + UUID.randomUUID() + "@example.com", "관리자", 1L, UserRole.ADMIN));
        AppUser member = users.save(AppUser.of("member-" + UUID.randomUUID() + "@example.com", "사용자", 1L, UserRole.MEMBER));
        Long id = intake.pause(false).pauseId();

        clock.advance(Duration.ofMinutes(15).minusSeconds(1));
        intake.tick();
        assertThat(intake.status(id).state()).isEqualTo(State.DRAINED);

        clock.advance(Duration.ofSeconds(1));
        intake.tick();
        assertThat(intake.status(id).state()).isEqualTo(State.RELEASED);
        assertThat(jdbc.queryForObject("SELECT close_reason FROM deploy_pause WHERE id = ?", String.class, id))
            .isEqualTo("AUTO_RELEASED");
        assertThat(intake.admitRequest()).isPresent().get().satisfies(Admission::close);
        assertThat(jdbc.queryForList("SELECT user_id FROM notification WHERE kind = 'DEPLOY_NOT_RELEASED'", Long.class))
            .containsExactly(admin.id())
            .doesNotContain(member.id());
    }


    @Test
    @DisplayName("강제 표시로 켜면 끊길 일이 있어도 곧바로 DRAINED 이고 3분 시계로 접히지 않는다")
    void forcedPauseDrainsAtOnce() throws Exception {
        Admission running = intake.admitRequest().orElseThrow();
        HttpResponse<String> response = send("POST", "/pause", TOKEN, "{\"force\":true}");
        assertThat(response.statusCode()).isEqualTo(200);
        long id = MAPPER.readTree(response.body()).get("pauseId").longValue();
        assertThat(MAPPER.readTree(response.body()).get("state").stringValue()).isEqualTo("DRAINED");

        clock.advance(Duration.ofMinutes(5));
        intake.tick();
        IntakeStatus status = intake.status(id);
        assertThat(status.state()).isEqualTo(State.DRAINED);
        running.close();
    }


    @Test
    @DisplayName("입장권은 두 번 닫아도 한 번만 빠진다")
    void admissionClosesOnce() {
        Admission first = intake.admitRequest().orElseThrow();
        Admission second = intake.admitRequest().orElseThrow();
        first.close();
        first.close();
        IntakeStatus waiting = intake.pause(false);
        assertThat(waiting.state()).isEqualTo(State.WAITING);
        assertThat(waiting.work()).containsEntry(DeployIntake.ADMISSIONS, 1);
        second.close();
        assertThat(intake.status(waiting.pauseId()).state()).isEqualTo(State.DRAINED);
    }


    private JsonNode ok(String method, String path) throws Exception {
        HttpResponse<String> response = send(method, path, TOKEN);
        assertThat(response.statusCode()).as(response.body()).isEqualTo(200);
        return MAPPER.readTree(response.body());
    }


    private HttpResponse<String> send(String method, String path, String authorization) throws Exception {
        return send(method, path, authorization, null);
    }


    private HttpResponse<String> send(String method, String path, String authorization, String body) throws Exception {
        HttpRequest.Builder builder = HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + port + "/internal/ops/deploy-intake" + path))
            .timeout(Duration.ofSeconds(10));
        if ("GET".equals(method)) {
            builder.GET();
        } else if (body == null) {
            builder.POST(HttpRequest.BodyPublishers.noBody());
        } else {
            builder.header("Content-Type", "application/json").POST(HttpRequest.BodyPublishers.ofString(body));
        }
        if (authorization != null) {
            builder.header("Authorization", authorization);
        }
        try (HttpClient client = HttpClient.newHttpClient()) {
            return InternalResponseContract.check(client.send(builder.build(), HttpResponse.BodyHandlers.ofString()));
        }
    }
}
