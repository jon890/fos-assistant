package com.bifos.assistant.admin.cache;

import static org.assertj.core.api.Assertions.assertThat;

import com.bifos.assistant.crypto.domain.ServerSecrets;
import com.bifos.assistant.shared.domain.type.UserRole;
import com.bifos.assistant.testsupport.AdminHttpResponseContract;
import com.bifos.assistant.testsupport.BackendIntegrationTest;
import com.bifos.assistant.user.application.GroupSettingStore;
import com.bifos.assistant.user.domain.AppUser;
import com.bifos.assistant.user.infra.AppUserRepository;
import io.jsonwebtoken.Jwts;
import io.jsonwebtoken.security.Keys;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.Date;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.jdbc.core.JdbcTemplate;
import tools.jackson.databind.DeserializationFeature;
import tools.jackson.databind.json.JsonMapper;

/** 관리자가 메모리에 둔 값의 목록을 보고 다시 읽게 하는지, 다른 사용자는 부르지 못하는지 본다. */
@BackendIntegrationTest
class CacheAdminApiTest {

    private static final String LIST = "/api/v1/admin/caches";
    private static final String REFRESH = LIST + "/refresh";
    private static final long GROUP = 8_403_000_001L;
    private static final JsonMapper JSON = JsonMapper.builder().enable(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES).build();

    @LocalServerPort
    int port;

    @Autowired
    AppUserRepository users;

    @Autowired
    GroupSettingStore settings;

    @Autowired
    ServerSecrets secrets;

    @Autowired
    JdbcTemplate jdbc;

    private final HttpClient client = HttpClient.newHttpClient();
    private AppUser admin;


    @BeforeEach
    void setUp() {
        admin = user(UserRole.ADMIN);
    }


    @Test
    @DisplayName("관리자는 이름과 담은 수, 마지막으로 비운 때만 보고 담은 값과 열쇠는 보지 못한다")
    void listsNamesAndCounts() throws Exception {
        settings.write(GROUP, "TEST.cache-admin", "value-in-memory");
        settings.read(GROUP, "TEST.cache-admin");
        secrets.write("cache_admin_probe", "secret-in-memory-0000", Map.of(), admin.id());
        secrets.read("cache_admin_probe");

        HttpResponse<String> response = call(admin, "GET", LIST);

        Caches caches = body(response, 200);
        assertThat(caches.caches()).extracting(Cache::name).contains("group-settings", "instructions", "playbooks", "server-secrets").isSorted();
        assertThat(caches.named("group-settings").size()).isPositive();
        assertThat(caches.named("instructions").size()).isPositive();
        assertThat(caches.named("server-secrets").size()).isPositive();
        assertThat(response.body()).doesNotContain("value-in-memory", "TEST.cache-admin", String.valueOf(GROUP), "cache_admin_probe", "secret-in-memory-0000");
    }


    @Test
    @DisplayName("DB 를 직접 고친 값은 그 이름의 캐시나 전부를 다시 읽게 한 뒤에 읽힌다")
    void refreshesOneOrAll() throws Exception {
        settings.write(GROUP, "TEST.cache-admin", "old");
        settings.read(GROUP, "TEST.cache-admin");
        change("by-hand");
        assertThat(settings.read(GROUP, "TEST.cache-admin")).contains("old");

        assertThat(call(admin, "POST", REFRESH + "?name=playbooks").statusCode()).isEqualTo(200);
        assertThat(settings.read(GROUP, "TEST.cache-admin")).contains("old");

        Caches one = body(call(admin, "POST", REFRESH + "?name=group-settings"), 200);
        assertThat(one.named("group-settings").size()).isZero();
        assertThat(one.named("group-settings").refreshedAt()).isNotNull();
        assertThat(settings.read(GROUP, "TEST.cache-admin")).contains("by-hand");

        change("by-hand-again");
        Caches all = body(call(admin, "POST", REFRESH), 200);
        assertThat(all.kept()).isEmpty();
        assertThat(all.caches()).extracting(Cache::refreshedAt).doesNotContainNull();
        assertThat(all.named("instructions").size()).isPositive();
        assertThat(settings.read(GROUP, "TEST.cache-admin")).contains("by-hand-again");
    }


    @Test
    @DisplayName("목록에 없는 이름은 400 으로 거절한다")
    void rejectsUnknownName() throws Exception {
        assertThat(call(admin, "POST", REFRESH + "?name=nothing").statusCode()).isEqualTo(400);
    }


    @Test
    @DisplayName("관리자가 아닌 사용자는 목록을 보지도 다시 읽게 하지도 못한다")
    void rejectsMember() throws Exception {
        settings.write(GROUP, "TEST.cache-admin", "old");
        settings.read(GROUP, "TEST.cache-admin");
        change("by-hand");
        AppUser member = user(UserRole.MEMBER);

        assertThat(call(member, "GET", LIST).statusCode()).isEqualTo(403);
        assertThat(call(member, "POST", REFRESH).statusCode()).isEqualTo(403);
        assertThat(settings.read(GROUP, "TEST.cache-admin")).contains("old");
    }


    private void change(String value) {
        jdbc.update("UPDATE group_setting SET setting_value = ? WHERE group_id = ?", value, GROUP);
    }


    private AppUser user(UserRole role) {
        return users.save(AppUser.of("cache-" + UUID.randomUUID() + "@example.com", "사용자", 1L, role));
    }


    private HttpResponse<String> call(AppUser user, String method, String path) throws Exception {
        var key = Keys.hmacShaKeyFor("test-secret-test-secret-test-secret-test-secret".getBytes(StandardCharsets.UTF_8));
        String token = Jwts.builder().subject(user.email()).claim("name", user.displayName())
            .expiration(Date.from(Instant.now().plusSeconds(120))).signWith(key).compact();
        var request = HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + port + path))
            .header("Authorization", "Bearer " + token).method(method, HttpRequest.BodyPublishers.noBody()).build();
        return AdminHttpResponseContract.check(client.send(request, HttpResponse.BodyHandlers.ofString()));
    }


    /** 이름, 담은 수, 비운 때 말고 다른 칸이 오면 읽기가 실패한다. */
    private static Caches body(HttpResponse<String> response, int status) {
        assertThat(response.statusCode()).describedAs(response.body()).isEqualTo(status);
        return JSON.readValue(response.body(), Caches.class);
    }


    private record Caches(List<Cache> caches, List<String> kept) {

        Cache named(String name) {
            return caches.stream().filter(cache -> name.equals(cache.name())).findFirst().orElseThrow();
        }
    }

    private record Cache(String name, int size, Instant refreshedAt) {
    }
}
