package com.bifos.assistant.testsupport;

import com.bifos.assistant.browser.domain.CdpConnection;
import com.bifos.assistant.browser.domain.CdpConnector;
import com.bifos.assistant.browser.domain.CdpEvent;
import com.bifos.assistant.browser.domain.CdpTarget;
import com.bifos.assistant.browser.domain.CdpTargets;
import java.net.URI;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.function.Consumer;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * 메모리에서 Chrome 의 탭 HTTP 창구를 흉내 내는 대역이다. {@link IntegrationTestDoubles} 가 운영 {@link CdpTargets} 자리에 넣고
 * {@link IntegrationTestIsolation} 이 검사 뒤에 {@link #reset()} 으로 비운다. 주소는 보지 않는다.
 *
 * <p>탭 연결({@link CdpConnector})도 흉내 낸다. 읽기 식에는 {@link #pageRead} 를 돌려주고, 요소 하나를 다루는 식에는 했다고 답한다.
 * {@link #pageRead} 가 없으면 빈 답이라 읽기가 실패한다.
 */
public final class FakeCdpTargets implements CdpTargets, CdpConnector {

    private static final JsonMapper JSON = JsonMapper.builder().build();

    /** 열린 탭이다. 검사가 직접 넣고 뺀다. */
    public final List<CdpTarget> pages = new CopyOnWriteArrayList<>();
    /** 닫은 탭 번호다. */
    public final List<String> closed = new CopyOnWriteArrayList<>();
    /** 연 주소다. */
    public final List<String> created = new CopyOnWriteArrayList<>();
    /** 탭 연결로 보낸 명령 이름이다. */
    public final List<String> sent = new CopyOnWriteArrayList<>();
    /** 넣은 글이다. */
    public final List<String> inserted = new CopyOnWriteArrayList<>();
    /** 요소 하나를 다루는 식에 넣은 명령(JSON 글)이다. */
    public final List<String> commands = new CopyOnWriteArrayList<>();
    /** 읽기 식의 {@code Runtime.evaluate} 답(JSON 글)이다. */
    public volatile String pageRead;
    /** 로그인 판정 식({@code browser/login-form.js})의 답이다. 없으면 읽기 식과 같은 {@link #pageRead} 다. */
    public volatile String loginForm;
    /** 로그인 화면 요약 식의 답(JSON 글)이다. 없으면 {@link #pageRead} 의 주소로 빈 요약을 만든다. */
    public volatile String loginScreen;
    /** 주소 이동 뒤 실제 도착한 곳이다. 비어 있으면 요청한 주소에 도착한다. */
    public volatile String navigationDestination;
    /** 원격 입력과의 경합을 재현할 때 첫 입력을 보낸 직후 부른다. */
    public volatile Runnable afterInsert;


    @Override
    public List<CdpTarget> list(URI cdp) {
        return new ArrayList<>(pages);
    }


    @Override
    public CdpTarget create(URI cdp, String url) {
        CdpTarget tab = new CdpTarget("NEW" + (created.size() + 1), "", url);
        created.add(url);
        pages.add(tab);
        return tab;
    }


    @Override
    public void activate(URI cdp, String id) {
        // 앞으로 가져오기는 탭 목록을 바꾸지 않는다
    }


    @Override
    public void close(URI cdp, String id) {
        if (!pages.removeIf(page -> page.id().equals(id))) {
            throw new IllegalStateException("cdp close returned status 404");
        }
        closed.add(id);
    }


    /**
     * 로그인 화면 요약 식({@code browser/login-screen.js} 의 {@code digest})에 답한다. {@link #loginScreen} 이 없으면 읽기 식 답의 주소로 글과 요소가 빈
     * 최상위 요약이다. 조작 앞 판단의 답은 판단 실행 대역({@link SwitchableLoginJudgeRuns})이 정한다.
     */
    private String loginScreen() {
        if (loginScreen != null) {
            return loginScreen;
        }
        String url = pageRead == null ? "" : JSON.readTree(pageRead).path("result").path("value").path("url").asString("");
        return "{\"result\":{\"value\":{\"top\":true,\"timeOrigin\":1,\"url\":" + JSON.writeValueAsString(url)
            + ",\"title\":\"\",\"texts\":[],\"elements\":[],\"frames\":[]}}}";
    }


    /** 사진 뒤 문서 주소 확인에 답한다. 읽기 식 답이 보고한 주소와 같은 문서에 있다고 본다. */
    private String documentUrl() {
        String url = pageRead == null ? "" : JSON.readTree(pageRead).path("result").path("value").path("url").asString("");
        return "{\"result\":{\"value\":" + JSON.writeValueAsString(url) + "}}";
    }


    @Override
    public CdpConnection connect(URI cdp, String targetId, Consumer<CdpEvent> events, Runnable closed) {
        return new CdpConnection() {
            @Override
            public CompletableFuture<JsonNode> send(String method, Map<String, Object> params) {
                sent.add(method);
                String expression = String.valueOf(params.get("expression"));
                boolean digest = expression.contains("\"op\":\"digest\"");
                if ("Runtime.evaluate".equals(method) && expression.contains("\"op\":") && !digest) {
                    commands.add(expression.substring(expression.lastIndexOf("})(") + 3));
                }
                String answer = switch (method) {
                    case "Page.navigate" -> {
                        String url = navigationDestination == null ? String.valueOf(params.get("url")) : navigationDestination;
                        pages.replaceAll(page -> page.id().equals(targetId) ? new CdpTarget(targetId, page.title(), url) : page);
                        yield "{\"frameId\":\"F1\",\"loaderId\":\"L1\"}";
                    }
                    case "Page.getFrameTree" -> {
                        String url = pages.stream().filter(page -> page.id().equals(targetId)).map(CdpTarget::url).findFirst().orElse("");
                        yield JSON.writeValueAsString(Map.of("frameTree", Map.of("frame", Map.of("id", "F1", "loaderId", "L1", "url", url))));
                    }
                    case "Page.createIsolatedWorld" -> "{\"executionContextId\":7}";
                    case "Runtime.evaluate" -> "location.href".equals(expression) ? documentUrl()
                        : digest ? loginScreen()
                            : expression.contains("\"op\":") ? "{\"result\":{\"value\":{\"ok\":true}}}"
                                : loginForm != null && expression.contains("USERNAME_AUTOCOMPLETE") ? loginForm : pageRead == null ? "{}" : pageRead;
                    case "Page.captureScreenshot" -> "{\"data\":\"/9j/AAA=\"}";
                    case "Input.insertText" -> {
                        inserted.add(String.valueOf(params.get("text")));
                        if (afterInsert != null) {
                            afterInsert.run();
                        }
                        yield "{}";
                    }
                    default -> "{}";
                };
                return CompletableFuture.completedFuture(JSON.readTree(answer));
            }


            @Override
            public void close() {
                // 메모리 연결이라 닫을 것이 없다
            }
        };
    }


    @Override
    public CdpConnection connectBrowser(URI cdp, Consumer<CdpEvent> events, Runnable closed) {
        return connect(cdp, "BROWSER", events, closed);
    }


    @Override
    public Map<String, String> openers(URI cdp) {
        return Map.of();
    }


    public void reset() {
        navigationDestination = null;
        afterInsert = null;
        pages.clear();
        closed.clear();
        created.clear();
        sent.clear();
        inserted.clear();
        commands.clear();
        pageRead = null;
        loginForm = null;
        loginScreen = null;
    }
}
