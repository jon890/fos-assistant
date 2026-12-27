package com.bifos.assistant.browser.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import com.bifos.assistant.browser.domain.BrowserFailureCode;
import com.bifos.assistant.browser.domain.BrowserHost;
import com.bifos.assistant.browser.domain.BrowserRef;
import com.bifos.assistant.browser.domain.Opening;
import com.bifos.assistant.browser.infra.repository.UserBrowserRepository;
import com.bifos.assistant.browser.service.domain.ServiceKeys;
import com.bifos.assistant.crypto.domain.ServerSecrets;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * 가짜 Docker 프록시와 가짜 브라우저 서비스({@link BrowserHostServers})로 {@code DockerBrowserHost} 의 계약을 본다.
 *
 * <p>화면과 로그인 상태를 실제로 보는 1, 9, 10, 11번은 여기서 증명되지 않는다. 로그인 상태는 프로필 폴더의 파일로, 화면은 정한 글로 흉내 낸다.
 */
class DockerBrowserHostContractTest extends BrowserHostContractTest {

    private static final String LOGIN_FILE = "example-login";
    private static final String BLANK = "{\"id\":\"A\",\"url\":\"about:blank\",\"openerTabId\":\"\"}";
    private static final String RESTORED = "{\"id\":\"B\",\"url\":\"https://example.com/\",\"openerTabId\":\"\"}";

    @TempDir
    Path root;

    private BrowserHostServers servers;
    private BrowserHostAssembly assembly;
    private ServerSecrets secrets = storedSecrets();
    private final Map<String, String> markers = new HashMap<>();
    private String reading = "";


    @AfterEach
    void stop() {
        servers.close();
    }


    @Override
    protected Deployment boot() {
        if (servers == null) {
            servers = new BrowserHostServers(root, PROFILE);
            for (String id : List.of("c1", "c2")) {
                servers.when(id + " screen.read", () -> reading = markers.getOrDefault(id, ""));
            }
            servers.answer("screen.read", ignored -> """
                {"tabId":"A","openerTabIds":[],"beforeUrl":"about:blank","documentUrl":"about:blank","afterUrl":"about:blank",
                "page":{"url":"about:blank","document":"1","text":"%s","elements":[]}}""".formatted(reading));
            // 켠 직후의 탭 정리를 받기 전에는 앞에 열려 있던 탭이 함께 보인다
            servers.answer("screen.windows", ignored -> "{\"tabs\":[" + BLANK
                + (servers.events().contains("c1 startup.trim") ? "" : "," + RESTORED) + "]}");
        }
        assembly = new BrowserHostAssembly(servers, root, mock(UserBrowserRepository.class), null, secrets);
        return new Deployment(assembly.host, assembly.screenLink, assembly.windows, assembly.fileLink);
    }


    @Test
    @DisplayName("열쇠를 저장하지 못하는 설치는 다시 뜬 뒤 앞의 브라우저를 다루지 못한다고 답하고 실제로도 읽지 못한다")
    void cannotControlEarlierBrowsersWithoutStoredSecret() {
        secrets = mock(ServerSecrets.class);

        assertThat(boot().host().controlsEarlierBrowsers()).isFalse();
        start();
        controlsEarlierBrowsersAsAnswered();
    }


    @Test
    @DisplayName("열쇠 파일을 지우지 못해도 켜기와 닫기는 성공한다")
    void keyRemovalFailureIsNotFatal() {
        BrowserHost host = boot().host();
        assembly.keyRemovalFails = true;

        Opening opening = host.open(PROFILE, LIMIT);

        assertThat(opening).isInstanceOf(Opening.Opened.class);
        assertThat(keyLeft(PROFILE)).as("삭제가 실제로 실패했다").isTrue();
        assertThatCode(() -> host.close(PROFILE, ((Opening.Opened)opening).browser())).doesNotThrowAnyException();
        assertThat(host.list()).isEmpty();
        assertThat(keyLeft(PROFILE)).isTrue();
    }


    @Override
    protected void breakNextOpen() {
        servers.when("start c1", () -> servers.container("c1").exit = 1);
    }


    @Override
    protected void duringNextOpen(Runnable work) {
        assembly.beforeStart = work;
    }


    @Override
    protected void show(BrowserRef browser, String marker) {
        markers.put(browser.value(), marker);
    }


    @Override
    protected void signIn(BrowserRef browser) {
        try {
            Files.writeString(login(browser), "example");
        } catch (IOException ex) {
            throw new UncheckedIOException(ex);
        }
    }


    @Override
    protected boolean signedIn(BrowserRef browser) {
        return Files.exists(login(browser));
    }


    private Path login(BrowserRef browser) {
        return root.resolve(servers.container(browser.value()).profileKey).resolve(LOGIN_FILE);
    }


    @Override
    protected boolean keepsLogins() {
        return true;
    }


    @Override
    protected void killChromium(BrowserRef browser) {
        servers.container(browser.value()).chromium = false;
    }


    @Override
    protected void breakService(BrowserRef browser) {
        BrowserHostServers.Container container = servers.container(browser.value());
        container.running = false;
        container.exit = BrowserFailureCode.SERVICE_FAILED_EXIT;
    }


    @Override
    protected void silenceService(BrowserRef browser) {
        servers.container(browser.value()).mute = Integer.MAX_VALUE;
    }


    @Override
    protected void disconnectHost() {
        servers.proxyDown();
    }


    @Override
    protected void hideRoute(BrowserRef browser) {
        servers.container(browser.value()).address = false;
    }


    @Override
    protected void restoreRoute(BrowserRef browser) {
        servers.container(browser.value()).address = true;
    }


    @Override
    protected int hostCalls() {
        return (int)servers.events().stream().filter(event -> event.matches("(list|create|inspect|start|stop|remove)( .*)?")).count();
    }


    @Override
    protected void forgetFiles(BrowserRef browser) {
        servers.container(browser.value()).unknown.add("file.latest");
    }


    @Override
    protected void leaveKey(String profileKey) throws IOException {
        Files.writeString(servers.keyFile(profileKey), "example");
    }


    @Override
    protected boolean keyLeft(String profileKey) {
        return Files.exists(servers.keyFile(profileKey));
    }


    @Override
    protected List<String> secrets(BrowserRef browser) {
        return List.of(servers.proxyUrl(), ":" + servers.servicePort(), ServiceKeys.keyLine(servers.key(browser.value())).strip());
    }


    /** 저장한 값을 다음 기동이 읽는 서버 비밀값이다. */
    private static ServerSecrets storedSecrets() {
        AtomicReference<String> stored = new AtomicReference<>();
        ServerSecrets secrets = mock(ServerSecrets.class);
        when(secrets.available()).thenReturn(true);
        when(secrets.read(anyString())).thenAnswer(call -> Optional.ofNullable(stored.get()));
        doAnswer(call -> {
            stored.set(call.getArgument(1));
            return null;
        }).when(secrets).write(anyString(), anyString(), any(), any());
        return secrets;
    }
}
