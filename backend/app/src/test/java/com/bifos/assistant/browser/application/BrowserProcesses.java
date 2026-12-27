package com.bifos.assistant.browser.application;

import com.bifos.assistant.browser.domain.BrowserRef;
import com.bifos.assistant.browser.domain.HostedBrowser;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.net.http.WebSocket;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Base64;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.stream.Stream;
import org.springframework.util.FileSystemUtils;
import tools.jackson.databind.json.JsonMapper;

/**
 * {@link ProcessBrowserHost} 가 브라우저를 두는 곳이다. Chromium 과 브라우저 서비스를 이 테스트의 자식 프로세스로 띄운다. 띄우는 인자는
 * {@code browser/tests/support/live-browser.ts} 를 따른다.
 *
 * <p>Control Plane 이 다시 떠도 남아 있는 쪽이라 구현을 새로 만들어도 이 객체는 이어 쓴다. 죽은 서비스를 다시 띄우고, 거듭 죽으면 그 브라우저를 끝낸다.
 *
 * <p>주소는 예외 메시지에 싣지 않고 자식의 출력은 버린다.
 */
final class BrowserProcesses implements AutoCloseable {

    /** 서비스가 이만큼 죽으면 다시 띄우지 않는다. 운영 이미지의 시작 프로세스와 같은 수다. */
    private static final int SERVICE_DEATH_LIMIT = 3;
    /** 정상으로 닫을 때 Chromium 이 쿠키를 저장하고 끝나기를 기다리는 시간이다. */
    private static final Duration CLOSE_LIMIT = Duration.ofSeconds(8);
    private static final Duration KILL_LIMIT = Duration.ofSeconds(5);
    private static final String LOOPBACK = "127.0.0.1";
    private static final JsonMapper JSON = JsonMapper.builder().build();


    /**
     * 브라우저 하나를 물었을 때의 답이다.
     *
     * @param servicePort 서비스의 포트. 부를 길이 없으면 null 이다
     * @param chromiumAlive Chromium 프로세스가 살아 있는가
     * @param broken 서비스가 거듭 죽어 끝났는가
     */
    record View(Integer servicePort, boolean chromiumAlive, boolean broken) {
    }


    private final Path root;
    private final String chromium;
    private final int sitePort;
    private final Path serviceScript = serviceScript();
    private final HttpClient http = HttpClient.newHttpClient();
    private final OrphanGuard guard = new OrphanGuard();
    private final Map<BrowserRef, Running> browsers = new ConcurrentHashMap<>();
    private final AtomicInteger calls = new AtomicInteger();
    private volatile boolean disconnected;
    private volatile boolean nextFails;
    private volatile Runnable beforeStart = () -> {
    };


    /**
     * @param root 프로필과 서비스의 임시 파일을 둘 폴더
     * @param chromium Chromium 실행 파일
     * @param sitePort 합성 사이트의 포트. {@code *.example.org} 가 모두 이리로 간다
     */
    BrowserProcesses(Path root, String chromium, int sitePort) {
        this.root = root;
        this.chromium = chromium;
        this.sitePort = sitePort;
    }

    // 구현이 곳에 묻고 시키는 것이다


    void start(BrowserRef browser, String profileKey, String keyLine) {
        ask();
        Running started = new Running(profileKey, keyLine);
        browsers.put(browser, started);
        beforeStart.run();
        started.start();
    }


    /** 끝낸다. 없으면 아무것도 하지 않는다. */
    void stop(BrowserRef browser, boolean gracefully) {
        ask();
        Running running = browsers.get(browser);
        if (running != null) {
            running.end(gracefully);
            browsers.remove(browser);
        }
    }


    List<HostedBrowser> list() {
        ask();
        return browsers.entrySet().stream()
            .map(entry -> new HostedBrowser(entry.getKey(), entry.getValue().profileKey, !entry.getValue().broken)).toList();
    }


    Optional<View> look(BrowserRef browser) {
        ask();
        return Optional.ofNullable(browsers.get(browser)).map(Running::view);
    }


    void wipe(String profileKey) {
        ask();
        try {
            FileSystemUtils.deleteRecursively(profile(profileKey));
        } catch (IOException ex) {
            throw new UncheckedIOException(ex);
        }
    }


    private void ask() {
        calls.incrementAndGet();
        if (disconnected) {
            throw new IllegalStateException("browser processes unreachable");
        }
    }


    private Path profile(String profileKey) {
        return root.resolve("profiles").resolve(profileKey);
    }

    // 테스트가 상황을 만드는 것이다


    int calls() {
        return calls.get();
    }


    void disconnect() {
        disconnected = true;
    }


    /** 다음 Chromium 이 뜨자마자 끝나게 한다. */
    void failNext() {
        nextFails = true;
    }


    void beforeStart(Runnable work) {
        beforeStart = work;
    }


    void hide(BrowserRef browser, boolean hidden) {
        browsers.get(browser).hidden = hidden;
    }


    void killChromium(BrowserRef browser) {
        kill(browsers.get(browser).chromiumProcess);
    }


    /** 다시 뜰 때마다 죽여 곳이 되살리기를 포기하게 한다. */
    void breakService(BrowserRef browser) throws InterruptedException {
        Running running = browsers.get(browser);
        while (!running.broken) {
            kill(running.service);
            Thread.sleep(20);
        }
    }


    /** 서비스를 멈춰 세운다. 살아 있지만 답하지 않는다. */
    void freezeService(BrowserRef browser) throws IOException, InterruptedException {
        Process signal = new ProcessBuilder("kill", "-STOP", Long.toString(browsers.get(browser).service.pid())).start();
        if (signal.waitFor() != 0) {
            throw new IllegalStateException("service did not stop");
        }
    }


    /** 그 동작이 없는 옛 서비스로 바꿔 띄운다. */
    void forget(BrowserRef browser, String operation) {
        Running running = browsers.get(browser);
        String protocol = serviceScript.resolveSibling("protocol.ts").toUri().toString();
        String source = "import { OPERATIONS } from '" + protocol + "'; delete OPERATIONS['" + operation + "'];";
        running.nodeOptions = List.of("--import", "data:text/javascript;base64," + Base64.getEncoder()
            .encodeToString(source.getBytes(StandardCharsets.UTF_8)));
        kill(running.service);
    }


    /** 밖에 드러나면 안 되는 주소와 열쇠다. */
    List<String> secrets(BrowserRef browser) {
        Running running = browsers.get(browser);
        return List.of(LOOPBACK + ":" + running.servicePort, ":" + running.servicePort, ":" + running.cdpPort, running.keyLine.strip());
    }


    /** 지금까지 띄운 프로세스와 그 자손 가운데 살아 있는 것이다. */
    List<ProcessHandle> alive() {
        return browsers.values().stream().flatMap(running -> Stream.of(running.chromiumProcess, running.service))
            .filter(process -> process != null).flatMap(process -> tree(process).stream()).filter(ProcessHandle::isAlive).toList();
    }


    /** 남은 프로세스를 모두 끝낸다. 곳에 닿지 못하는 상황이어도 돈다. */
    @Override
    public void close() {
        // 시간이 넘어 중단된 테스트에서도 끝까지 치운다
        boolean interrupted = Thread.interrupted();
        try {
            browsers.values().forEach(running -> running.end(false));
        } finally {
            browsers.clear();
            // 끝내지 못한 것이 있으면 pipe 가 끊긴 지킴이가 끝낸다
            guard.close();
            http.shutdownNow();
            if (interrupted) {
                Thread.currentThread().interrupt();
            }
        }
    }


    private static List<ProcessHandle> tree(Process process) {
        List<ProcessHandle> tree = new ArrayList<>(process.descendants().toList());
        tree.add(process.toHandle());
        return tree;
    }


    /** 자손까지 강제로 끝내고 끝난 것을 확인한다. */
    private void kill(Process process) {
        if (process != null) {
            kill(process, tree(process));
        }
    }


    private void kill(Process process, List<ProcessHandle> tree) {
        tree.forEach(ProcessHandle::destroyForcibly);
        try {
            CompletableFuture.allOf(tree.stream().map(ProcessHandle::onExit).toArray(CompletableFuture[]::new))
                .get(KILL_LIMIT.toMillis(), TimeUnit.MILLISECONDS);
        } catch (InterruptedException ex) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException("interrupted while killing", ex);
        } catch (ExecutionException | TimeoutException ex) {
            throw new IllegalStateException("browser process did not end", ex);
        }
        guard.drop(process);
    }


    private Process spawn(List<String> command, ProcessBuilder.Redirect input, Path temporary) {
        ProcessBuilder builder = new ProcessBuilder(command).redirectInput(input).redirectOutput(ProcessBuilder.Redirect.DISCARD)
            .redirectError(ProcessBuilder.Redirect.DISCARD);
        if (temporary != null) {
            builder.environment().put("TMPDIR", temporary.toString());
        }
        try {
            Process process = builder.start();
            guard.add(process);
            return process;
        } catch (IOException ex) {
            throw new UncheckedIOException(ex);
        }
    }


    private static Path serviceScript() {
        for (Path folder = Path.of("").toAbsolutePath(); folder != null; folder = folder.getParent()) {
            Path script = folder.resolve("browser/service/server/server.ts");
            if (Files.exists(script)) {
                return script;
            }
        }
        throw new IllegalStateException("browser service not found");
    }


    /** 켜진 브라우저 하나의 프로세스 둘이다. */
    private final class Running {

        private final String profileKey;
        private final String keyLine;
        private int cdpPort;
        private int servicePort;
        private Path temporary;
        private volatile Process chromiumProcess;
        private volatile Process service;
        private volatile List<String> nodeOptions = List.of();
        private volatile boolean hidden;
        private volatile boolean broken;
        private boolean ended;
        private int deaths;


        Running(String profileKey, String keyLine) {
            this.profileKey = profileKey;
            this.keyLine = keyLine;
        }


        synchronized void start() {
            try (ServerSocket cdp = new ServerSocket(0, 1, InetAddress.getLoopbackAddress());
                ServerSocket own = new ServerSocket(0, 1, InetAddress.getLoopbackAddress())) {
                cdpPort = cdp.getLocalPort();
                servicePort = own.getLocalPort();
                Files.createDirectories(profile(profileKey));
                // 서비스가 임시 폴더에 두는 탭 장부가 다른 브라우저와 섞이지 않게 한다
                temporary = Files.createTempDirectory(root, "service-");
            } catch (IOException ex) {
                throw new UncheckedIOException(ex);
            }
            String program = nextFails ? "false" : chromium;
            nextFails = false;
            chromiumProcess = spawn(List.of(program, "--headless=new", "--kiosk-printing", "--no-sandbox", "--no-first-run",
                "--disable-background-networking", "--disable-sync", "--password-store=basic", "--use-mock-keychain",
                "--disable-features=HttpsUpgrades,HttpsFirstBalancedMode,HttpsFirstBalancedModeAutoEnable,MacAllowBackgroundingRenderProcesses",
                "--remote-debugging-address=" + LOOPBACK, "--remote-debugging-port=" + cdpPort, "--user-data-dir=" + profile(profileKey),
                "--host-resolver-rules=MAP *.example.org " + LOOPBACK + ":" + sitePort, "about:blank"),
                ProcessBuilder.Redirect.from(Path.of("/dev/null").toFile()), null);
            serve(false);
        }


        /** 열쇠는 인자와 환경 변수에 넣지 않는다. 자바는 fd 3 을 열어 주지 못해 셸이 표준 입력을 fd 3 으로 옮긴다. */
        private void serve(boolean restarted) {
            List<String> command = new ArrayList<>(List.of("sh", "-c", "exec \"$@\" 3<&0 </dev/null", "sh", "node"));
            command.addAll(nodeOptions);
            command.addAll(List.of(serviceScript.toString(), "--port", Integer.toString(servicePort), "--cdp-port", Integer.toString(cdpPort),
                "--allow", LOOPBACK));
            if (restarted) {
                command.add("--restarted");
            }
            Process started = spawn(command, ProcessBuilder.Redirect.PIPE, temporary);
            service = started;
            started.onExit().thenAccept(this::serviceEnded);
            try (var input = started.getOutputStream()) {
                input.write(keyLine.getBytes(StandardCharsets.UTF_8));
            } catch (IOException ex) {
                // 열쇠를 읽기 전에 끝난 서비스다. 끝났다는 소식이 따로 와서 다시 띄운다
            }
        }


        private synchronized void serviceEnded(Process process) {
            if (ended || process != service) {
                return;
            }
            deaths++;
            if (deaths < SERVICE_DEATH_LIMIT) {
                serve(true);
                return;
            }
            ended = true;
            kill(chromiumProcess);
            broken = true;
        }


        View view() {
            boolean alive = chromiumProcess != null && chromiumProcess.isAlive();
            return new View(hidden || broken || service == null ? null : servicePort, alive, broken);
        }


        void end(boolean gracefully) {
            synchronized (this) {
                ended = true;
            }
            kill(service);
            if (chromiumProcess == null) {
                return;
            }
            List<ProcessHandle> tree = tree(chromiumProcess);
            if (gracefully && chromiumProcess.isAlive()) {
                closeChromium();
            }
            kill(chromiumProcess, tree);
        }


        /** 신호로 끄면 저장하지 않은 쿠키를 잃는다. 운영 이미지처럼 CDP 의 닫기로 끈다. 제때 끝나지 않으면 부른 쪽이 강제로 끝낸다. */
        private void closeChromium() {
            try {
                HttpRequest request = HttpRequest.newBuilder(URI.create("http://" + LOOPBACK + ":" + cdpPort + "/json/version"))
                    .timeout(KILL_LIMIT).build();
                String version = http.send(request, HttpResponse.BodyHandlers.ofString()).body();
                URI address = URI.create(JSON.readTree(version).path("webSocketDebuggerUrl").asString());
                WebSocket socket = http.newWebSocketBuilder().connectTimeout(KILL_LIMIT).buildAsync(address, new WebSocket.Listener() {
                }).join();
                socket.sendText("{\"id\":1,\"method\":\"Browser.close\"}", true);
                chromiumProcess.waitFor(CLOSE_LIMIT.toMillis(), TimeUnit.MILLISECONDS);
            } catch (InterruptedException ex) {
                Thread.currentThread().interrupt();
                throw new IllegalStateException("interrupted while closing", ex);
            } catch (IOException | RuntimeException ex) {
                // 답하지 않는 Chromium 이다. 부른 쪽이 강제로 끝낸다
            }
        }
    }
}
