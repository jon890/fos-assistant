package com.bifos.assistant.browser.login.application;

import static org.assertj.core.api.Assertions.assertThat;

import com.bifos.assistant.browser.domain.CdpConnection;
import com.bifos.assistant.browser.login.domain.LoginScreenDigest;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * 같은 등록 도메인의 끼워진 화면을 화면 요약에 더하고 그 화면 요소를 다루는 경계를 가짜 CDP 로 본다(docs/features/browser/in-chat-login/design.md 의
 * 「PR9 같은 등록 도메인의 끼워진 화면」, 스펙 REQ8). 실제 Chromium 의 프레임 트리, 틀 요소 좌표, 초점 동작은 설계 문서의 2026-12-08 측정이 근거다.
 */
@DisplayName("같은 등록 도메인의 끼워진 화면 읽기")
class LoginFramesTest {

    private static final JsonMapper JSON = JsonMapper.builder().build();
    private static final String TOP = "https://www.example.com/signin";


    /** 가짜 화면 하나다. {@code parent} 가 null 이면 최상위다. */
    private record Frame(String id, String parent, String url, List<Map<String, Object>> elements, boolean shown) {
    }

    /** 프레임 트리와 화면마다의 식 답을 흉내 내는 연결이다. 만든 실행 공간의 frame 번호와 보낸 명령을 남긴다. */
    private static final class Screen implements CdpConnection {

        final List<Frame> frames = new ArrayList<>();
        final Set<String> worlds = new HashSet<>();
        final List<Map<String, Object>> sent = new ArrayList<>();
        /** 화면 식이 돌려줄 주소를 트리와 다르게 바꾼다. 화면 번호에서 주소다. */
        final Map<String, String> answeredUrl = new LinkedHashMap<>();
        boolean focused = true;
        boolean ownerOnTop = true;
        /** 화면마다 돌려줄 글 덩어리 수다. */
        int texts = 1;
        private final Map<Long, String> contexts = new LinkedHashMap<>();


        Screen frame(String id, String parent, String url, boolean shown, Map<String, Object>... elements) {
            frames.add(new Frame(id, parent, url, List.of(elements), shown));
            return this;
        }


        private Map<String, Object> tree(Frame frame) {
            List<Map<String, Object>> children = frames.stream().filter(child -> frame.id().equals(child.parent())).map(this::tree).toList();
            return Map.of("frame", Map.of("id", frame.id(), "url", frame.url()), "childFrames", children);
        }


        private Frame byId(String id) {
            return frames.stream().filter(frame -> frame.id().equals(id)).findFirst().orElseThrow();
        }


        @Override
        public CompletableFuture<JsonNode> send(String method, Map<String, Object> params) {
            sent.add(Map.of("method", method, "params", params));
            Object answer = switch (method) {
                case "Page.getFrameTree" -> Map.of("frameTree", tree(frames.getFirst()));
                case "Page.createIsolatedWorld" -> {
                    String id = String.valueOf(params.get("frameId"));
                    worlds.add(id);
                    long context = contexts.size() + 1L;
                    contexts.put(context, id);
                    yield Map.of("executionContextId", context);
                }
                case "DOM.getFrameOwner" -> Map.of("backendNodeId", frames.indexOf(byId(String.valueOf(params.get("frameId")))) + 100);
                case "DOM.resolveNode" -> Map.of("object", Map.of("objectId", "owner-" + params.get("backendNodeId")));
                case "DOM.getBoxModel" -> Map.of("model", Map.of("content", List.of(100, 200, 300, 200, 300, 400, 100, 400)));
                case "Runtime.callFunctionOn" -> {
                    String function = String.valueOf(params.get("functionDeclaration"));
                    int index = Integer.parseInt(String.valueOf(params.get("objectId")).substring("owner-".length())) - 100;
                    yield Map.of("result", Map.of("value", function.contains("elementFromPoint") ? ownerOnTop : frames.get(index).shown()));
                }
                case "Runtime.evaluate" -> evaluate(contexts.get(((Number)params.get("contextId")).longValue()), String.valueOf(params.get("expression")));
                default -> Map.of();
            };
            return CompletableFuture.completedFuture(JSON.valueToTree(answer));
        }


        private Map<String, Object> evaluate(String frameId, String expression) {
            Frame frame = byId(frameId);
            Map<String, Object> value = new LinkedHashMap<>();
            value.put("top", frame.parent() == null);
            value.put("url", answeredUrl.getOrDefault(frameId, frame.url()));
            value.put("title", "");
            value.put("timeOrigin", frame.parent() == null ? 1000.0 : 2000.0 + frames.indexOf(frame));
            List<Map<String, Object>> rows = new ArrayList<>();
            for (int i = 0; i < texts; i++) {
                rows.add(Map.of("n", i, "text", "글 " + frameId + " " + i, "within", -1));
            }
            value.put("texts", rows);
            value.put("elements", frame.elements());
            value.put("frames", List.of());
            value.put("ok", true);
            value.put("x", 10);
            value.put("y", 20);
            value.put("focused", focused);
            return Map.of("result", Map.of("value", value));
        }


        @Override
        public void close() {
        }
    }


    private static Map<String, Object> input(int n, String type, String label) {
        return Map.of("n", n, "tag", "input", "type", type, "label", label, "form", 0);
    }


    private static LoginScreenDigest read(Screen screen) {
        return LoginScreenScript.read(screen, LoginScreenScript.DIGEST, url -> false);
    }


    @Test
    @DisplayName("최상위와 같은 등록 도메인의 보이는 https 끼워진 화면은 요소와 글에 화면 번호를 붙여 더하고, 번호가 최상위 요소와 겹치지 않는다")
    void addsSameSiteFrame() {
        Screen screen = new Screen().frame("F1", null, TOP, true, input(0, "text", "검색"))
            .frame("F2", "F1", "https://idmsa.example.com/signin?x=1", true, input(0, "text", "아이디"), input(1, "password", "비밀번호"));

        LoginScreenDigest digest = read(screen);

        assertThat(digest.inner()).singleElement().satisfies(inner -> {
            assertThat(inner.index()).isEqualTo(1);
            assertThat(inner.frameId()).isEqualTo("F2");
            assertThat(inner.host()).isEqualTo("idmsa.example.com");
        });
        assertThat(digest.elements()).extracting(LoginScreenDigest.Element::n).containsExactly(0, 1_000_000, 1_000_001);
        assertThat(digest.elements()).extracting(LoginScreenDigest.Element::frame).containsExactly(0, 1, 1);
        assertThat(digest.element(1_000_001).orElseThrow().localN()).isEqualTo(1);
        assertThat(digest.texts()).extracting(LoginScreenDigest.Text::n).containsExactly(0, 1);
        assertThat(digest.texts().get(1).frame()).isEqualTo(1);
        assertThat(digest.passwords()).isEqualTo(1);
        assertThat(digest.docOf(digest.element(1_000_000).orElseThrow())).contains(new LoginScreenDigest.Doc("F2", 2001.0));
    }


    @Test
    @DisplayName("등록 도메인이 다른 끼워진 화면은 실행 공간을 만들지 않고 읽지 않는다")
    void skipsOtherSite() {
        Screen screen = new Screen().frame("F1", null, TOP, true).frame("F2", "F1", "https://captcha.example.net/box", true, input(0, "text", "글자"));

        LoginScreenDigest digest = read(screen);

        assertThat(digest.inner()).isEmpty();
        assertThat(screen.worlds).containsExactly("F1");
    }


    @Test
    @DisplayName("부모 화면 하나가 다른 등록 도메인이면 그 안의 같은 등록 도메인 화면도 읽지 않는다")
    void skipsSameSiteInsideOtherSite() {
        Screen screen = new Screen().frame("F1", null, TOP, true).frame("F2", "F1", "https://ads.example.net/slot", true)
            .frame("F3", "F2", "https://login.example.com/frame", true, input(0, "password", "비밀번호"));

        LoginScreenDigest digest = read(screen);

        assertThat(digest.inner()).isEmpty();
        assertThat(screen.worlds).containsExactly("F1");
        assertThat(screen.sent).noneMatch(sent -> "DOM.getFrameOwner".equals(sent.get("method")));
    }


    @Test
    @DisplayName("같은 등록 도메인이어도 틀 요소가 보이지 않는 화면은 읽지 않고, 그 아래 화면도 읽지 않는다")
    void skipsHiddenFrame() {
        Screen screen = new Screen().frame("F1", null, TOP, true).frame("F2", "F1", "https://logout.example.com/frame", false, input(0, "text", "아이디"))
            .frame("F3", "F2", "https://login.example.com/frame", true, input(0, "password", "비밀번호"));

        LoginScreenDigest digest = read(screen);

        assertThat(digest.inner()).isEmpty();
        assertThat(screen.worlds).containsExactly("F1");
    }


    @Test
    @DisplayName("http 끼워진 화면과 그룹이 막은 사이트의 끼워진 화면은 읽지 않는다")
    void skipsHttpAndBlockedFrames() {
        Screen screen = new Screen().frame("F1", null, TOP, true).frame("F2", "F1", "http://login.example.com/frame", true, input(0, "text", "아이디"))
            .frame("F3", "F1", "https://blocked.example.com/frame", true, input(0, "text", "아이디"));

        LoginScreenDigest digest = LoginScreenScript.read(screen, LoginScreenScript.DIGEST, url -> url.contains("blocked."));

        assertThat(digest.inner()).isEmpty();
        assertThat(screen.worlds).containsExactly("F1");
    }


    @Test
    @DisplayName("http 최상위 화면에서는 끼워진 화면을 읽지 않는다")
    void httpTopReadsNoFrame() {
        Screen screen = new Screen().frame("F1", null, "http://www.example.com/signin", true)
            .frame("F2", "F1", "https://login.example.com/frame", true, input(0, "text", "아이디"));

        assertThat(read(screen).inner()).isEmpty();
        assertThat(screen.worlds).containsExactly("F1");
    }


    @Test
    @DisplayName("끼워진 화면의 식이 트리와 다른 호스트에서 돌았으면(그 사이 옮겨 감) 그 화면을 버린다")
    void dropsFrameThatMoved() {
        Screen screen = new Screen().frame("F1", null, TOP, true).frame("F2", "F1", "https://login.example.com/frame", true, input(0, "text", "아이디"));
        screen.answeredUrl.put("F2", "https://other.example.com/frame");

        assertThat(read(screen).inner()).isEmpty();
    }


    @Test
    @DisplayName("끼워진 화면 요소를 누를 좌표는 틀 요소 내용 상자를 더한 최상위 좌표이고, 그 점을 다른 요소가 덮으면 누르지 않는다")
    void locatesWithFrameOffset() {
        Screen screen = new Screen().frame("F1", null, TOP, true).frame("F2", "F1", "https://login.example.com/frame", true,
            Map.of("n", 2, "tag", "button", "type", "submit", "label", "계속", "form", 0));
        LoginScreenDigest digest = read(screen);
        LoginScreenDigest.Element button = digest.element(1_000_002).orElseThrow();
        LoginScreenDigest.Doc doc = digest.docOf(button).orElseThrow();

        LoginScreenScript.Located located = LoginScreenScript.locate(screen, doc, button);

        assertThat(located.ok()).isTrue();
        assertThat(located.x()).isEqualTo(110.0);
        assertThat(located.y()).isEqualTo(220.0);
        assertThat(screen.sent).anyMatch(sent -> "Runtime.evaluate".equals(sent.get("method"))
            && LoginScriptCommand.of(((Map<?, ?>)sent.get("params")).get("expression")).path("n").asInt(-1) == 2);

        screen.ownerOnTop = false;
        assertThat(LoginScreenScript.locate(screen, doc, button).ok()).isFalse();
    }


    @Test
    @DisplayName("끼워진 화면 칸의 초점은 그 문서가 초점을 쥐었을 때만 성공으로 본다")
    void focusNeedsFrameFocus() {
        Screen screen = new Screen().frame("F1", null, TOP, true).frame("F2", "F1", "https://login.example.com/frame", true, input(0, "text", "아이디"));
        LoginScreenDigest digest = read(screen);
        LoginScreenDigest.Element field = digest.element(1_000_000).orElseThrow();
        LoginScreenDigest.Doc doc = digest.docOf(field).orElseThrow();
        long context = LoginScreenScript.context(screen, doc);

        assertThat(LoginScreenScript.focus(screen, context, doc, field)).isTrue();
        screen.focused = false;
        assertThat(LoginScreenScript.focus(screen, context, doc, field)).isFalse();
    }


    @Test
    @DisplayName("모델 입력의 요소와 글에는 최상위면 frame 칸이 없고, 끼워진 화면이면 그 화면 번호가 있다")
    void frameMarkInModelInput() {
        LoginScreenDigest.Element top = new LoginScreenDigest.Element(0, "input", "text", "", "아이디");

        assertThat(JSON.writeValueAsString(top)).doesNotContain("frame").contains("\"disabled\":false");
        assertThat(JSON.writeValueAsString(top.in(2))).contains("\"frame\":2", "\"n\":2000000");
        assertThat(JSON.writeValueAsString(new LoginScreenDigest.Text(0, "글"))).doesNotContain("frame");
    }


    @Test
    @DisplayName("끼워진 화면은 5개까지만 읽고, 숨은 같은 사이트 화면이 많아도 안을 볼지 확인하는 화면은 20개에서 멈춘다")
    void capsFramesAndVisits() {
        Screen shownFrames = new Screen().frame("F1", null, TOP, true);
        for (int i = 0; i < 7; i++) {
            shownFrames.frame("S" + i, "F1", "https://login" + i + ".example.com/frame", true, input(0, "text", "아이디"));
        }
        assertThat(read(shownFrames).inner()).hasSize(LoginScreenScript.MAX_INNER);

        Screen hidden = new Screen().frame("F1", null, TOP, true);
        for (int i = 0; i < 30; i++) {
            hidden.frame("H" + i, "F1", "https://hidden" + i + ".example.com/frame", false);
        }
        read(hidden);
        assertThat(hidden.sent).filteredOn(sent -> "DOM.getFrameOwner".equals(sent.get("method"))).hasSize(LoginScreenScript.MAX_VISITS);
    }


    @Test
    @DisplayName("끼워진 화면 하나에서 요소는 글자 칸을 먼저 남겨 60개, 글 덩어리는 40개까지 더한다")
    void capsElementsAndTextsPerFrame() {
        List<Map<String, Object>> many = new ArrayList<>();
        for (int i = 0; i < 80; i++) {
            many.add(Map.of("n", i, "tag", "a", "type", "", "label", "링크 " + i, "form", -1));
        }
        many.add(input(80, "password", "비밀번호"));
        Screen screen = new Screen().frame("F1", null, TOP, true);
        screen.frames.add(new Frame("F2", "F1", "https://login.example.com/frame", many, true));
        screen.texts = 50;

        LoginScreenDigest digest = read(screen);

        assertThat(digest.elements()).filteredOn(element -> element.frame() == 1).hasSize(LoginScreenScript.INNER_ELEMENTS)
            .anyMatch(LoginScreenDigest.Element::password);
        assertThat(digest.texts()).filteredOn(text -> text.frame() == 1).hasSize(LoginScreenScript.INNER_TEXTS);
    }


    @Test
    @DisplayName("끼워진 화면의 글과 요소 이름표도 넣은 값과 같은 글자를 가린다")
    void masksFrameTexts() {
        LoginScreenDigest digest = new LoginScreenDigest(TOP, "", 1, List.of(new LoginScreenDigest.Text(0, "fos-test-user 님", -1).in(1, 0)),
            List.of(new LoginScreenDigest.Element(0, "button", "", "", "fos-test-user 계속").in(1)), List.of(),
            List.of(new LoginScreenDigest.Inner(1, "F2", "https://login.example.com/frame", 2)));

        LoginScreenDigest masked = digest.masked(List.of("fos-test-user"));

        assertThat(masked.texts().getFirst().text()).isEqualTo(LoginScreenDigest.MASK + " 님");
        assertThat(masked.texts().getFirst().frame()).isEqualTo(1);
        assertThat(masked.elements().getFirst().label()).isEqualTo(LoginScreenDigest.MASK + " 계속");
        assertThat(masked.inner()).hasSize(1);
    }
}
