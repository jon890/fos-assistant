package com.bifos.assistant.browser.service.application;

import com.bifos.assistant.browser.domain.BrowserRef;
import com.bifos.assistant.browser.domain.BrowserScreenLink.Cover;
import com.bifos.assistant.browser.domain.BrowserScreenLink.CoverElement;
import com.bifos.assistant.browser.domain.BrowserScreenLink.PageDialogs;
import com.bifos.assistant.browser.domain.BrowserScreenLink.PageDialog;
import com.bifos.assistant.browser.domain.BrowserScreenLink.Act;
import com.bifos.assistant.browser.domain.BrowserScreenLink.ActStep;
import com.bifos.assistant.browser.domain.BrowserScreenLink.ActTarget;
import com.bifos.assistant.browser.domain.BrowserScreenLink.Acted;
import com.bifos.assistant.browser.domain.BrowserScreenLink.ActedStep;
import com.bifos.assistant.browser.domain.BrowserScreenLink.Navigated;
import java.util.Collections;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.bifos.assistant.browser.config.BrowserProperties;
import com.bifos.assistant.browser.domain.BrowserScreenLink;
import com.bifos.assistant.browser.domain.BrowserScreenLink.Document;
import com.bifos.assistant.browser.domain.BrowserScreenLink.Done;
import com.bifos.assistant.browser.domain.BrowserScreenLink.Entered;
import com.bifos.assistant.browser.domain.BrowserScreenLink.Entry;
import com.bifos.assistant.browser.domain.BrowserScreenLink.Refused;
import com.bifos.assistant.browser.domain.BrowserScreenLink.Rules;
import com.bifos.assistant.browser.domain.BrowserScreenLink.Screen;
import com.bifos.assistant.browser.domain.BrowserScreenLink.Target;
import com.bifos.assistant.browser.domain.BrowserScreenLink.Unreachable;
import com.bifos.assistant.browser.domain.OwnedSite;
import com.bifos.assistant.browser.service.FakeServiceEndpoint;
import com.bifos.assistant.browser.service.FakeServiceRoutes;
import com.bifos.assistant.browser.service.ServiceFixtures;
import com.bifos.assistant.browser.service.application.dto.ServiceRequest;
import com.bifos.assistant.browser.service.domain.ServiceKeys;
import com.bifos.assistant.browser.service.domain.ServiceSignature;
import com.bifos.assistant.shared.config.LiveProperties;
import com.bifos.assistant.testsupport.InMemoryServerSecrets;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.stream.IntStream;
import com.bifos.assistant.browser.domain.BrowserFileLink.UploadFile;
import com.bifos.assistant.browser.domain.BrowserScreenLink.FileRefusal;
import java.util.Locale;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ObjectNode;

/** 지금 화면 동작의 요청 본문과 응답 검증이다. 서비스 대역은 이미지와 함께 쓰는 응답 견본으로 답한다. */
class BrowserServiceScreensTest {

    private static final JsonMapper JSON = JsonMapper.builder().build();
    private static final String CONTAINER = "container-a";
    private static final Target TARGET = new Target(new BrowserRef(CONTAINER));
    private static final List<OwnedSite> OWNED = List.of(new OwnedSite("mail.example", "probe"));
    private static final Rules RULES = new Rules(OWNED, Set.of("K1"), Set.of("L1"));

    private final Clock clock = Clock.fixed(Instant.parse("2026-12-09T00:00:00Z"), ZoneOffset.UTC);
    private final BrowserServiceSecret secret = new BrowserServiceSecret(new InMemoryServerSecrets());
    private final FakeServiceEndpoint service = new FakeServiceEndpoint(clock, ServiceKeys.containerKey(secret.secret(), CONTAINER));
    private final List<ServiceRequest> sent = new ArrayList<>();
    /** 앞에서부터 이 횟수만큼은 닿지 못한다. */
    private int unreachable;
    private final BrowserServiceClient client = client();
    private final BrowserServiceScreens screens = new BrowserServiceScreens(client);
    private final BrowserServiceWindows windows = new BrowserServiceWindows(client);


    @Test
    @DisplayName("맡긴 주문서를 읽고 조작할 때만 서버가 고른 탭에 구매 신호를 보낸다")
    void sendsPurchaseAssignmentToSelectedTab() {
        var target = new ActTarget("e1", "button", "결제", true, "", null);
        var act = new Act("act-1", "A", "https://screen.example/", "1", List.of(
            new ActStep(BrowserScreenLink.CLICK, target, null, null, null, false, false, "delegated")));
        screens.read(TARGET, RULES);
        screens.act(TARGET, act, RULES);
        screens.read(TARGET, RULES.assigned("A"));
        screens.act(TARGET, act, RULES.assigned("A"));
        assertThat(service.bodies()).extracting(body -> body.path("purchaseAssigned").asBoolean(false)).containsExactly(false, false, true, true);
        assertThat(service.bodies().get(2).path("tabId").asString()).isEqualTo("A");
    }


    @Test
    @DisplayName("읽기는 요청 한 번에 판정 목록을 모두 담아 보내고 읽기 식의 원값과 주소를 돌려준다")
    void readSendsRulesOnce() {
        BrowserScreenLink.Reply<Screen> reply = screens.read(TARGET, RULES);

        assertThat(reply).isInstanceOfSatisfying(Done.class, done -> {
            Screen screen = (Screen)done.value();
            assertThat(screen.tabId()).isEqualTo("A");
            assertThat(screen.beforeUrl()).isEqualTo("https://screen.example/");
            assertThat(screen.afterUrl()).isEqualTo("https://screen.example/");
            assertThat(screen.page().path("text").asString()).isEqualTo("합성 문서");
            assertThat(screen.image()).isNull();
        });
        assertThat(sent).extracting(request -> request.uri().getPath()).containsExactly("/v1/screen.read");
        assertThat(sent.getFirst().headers().get(ServiceSignature.CALLER)).isEqualTo("tool");
        JsonNode body = service.bodies().getFirst();
        assertThat(body.has("blockedSites")).as("그룹 차단 목록은 없어져 보내지 않는다").isFalse();
        assertThat(body.path("ownedSites").toString()).isEqualTo("[{\"host\":\"mail.example\",\"connectorId\":\"probe\"}]");
        assertThat(body.path("pluginTabs").isEmpty()).isTrue();
        assertThat(body.path("excludedTabIds").toString()).isEqualTo("[\"K1\"]");
        assertThat(body.path("busyRootTabIds").path("relay").toString()).isEqualTo("[]");
        assertThat(body.path("busyRootTabIds").path("login").toString()).isEqualTo("[\"L1\"]");
    }


    @Test
    @DisplayName("찾을 이름은 화면을 읽을 때만 보내고 사진에는 보내지 않는다")
    void sendsFindOnlyWhenReading() {
        screens.read(TARGET, RULES);
        screens.read(TARGET, RULES.finding("H11").closingAlerts());
        screens.screenshot(TARGET, RULES.finding("H11"));

        assertThat(service.bodies()).extracting(body -> body.path("find").asString("")).containsExactly("", "H11", "");
    }


    @Test
    @DisplayName("이어 읽을 위치는 화면을 읽을 때만 보내고 사진에는 보내지 않는다")
    void sendsTextPlaceOnlyWhenReading() {
        screens.read(TARGET, RULES);
        screens.read(TARGET, RULES.continuing("0a1b2c3d-19990").closingAlerts());
        screens.screenshot(TARGET, RULES.continuing("0a1b2c3d-19990"));

        assertThat(service.bodies()).extracting(body -> body.path("textFrom").asString("")).containsExactly("", "0a1b2c3d-19990", "");
    }


    @Test
    @DisplayName("사진은 요청 한 번으로 JPEG base64 를 돌려주고 화면 글은 담지 않는다")
    void screenshotReturnsImage() {
        assertThat(screens.screenshot(TARGET, RULES)).isInstanceOfSatisfying(Done.class, done -> {
            Screen screen = (Screen)done.value();
            assertThat(screen.image()).isEqualTo("/9j/2Q==");
            assertThat(screen.page()).isNull();
        });
        assertThat(sent).extracting(request -> request.uri().getPath()).containsExactly("/v1/screen.screenshot");
    }


    @Test
    @DisplayName("문서 한 건은 주소와 맡는 사이트를 보내고 본문을 풀어 돌려준다")
    void documentReturnsHtml() {
        assertThat(screens.document(TARGET, "https://screen.example/", OWNED)).isInstanceOfSatisfying(Done.class, done -> {
            Document document = (Document)done.value();
            assertThat(document.status()).isEqualTo(200);
            assertThat(document.afterUrl()).isEqualTo("https://screen.example/");
            assertThat(new String(document.html(), StandardCharsets.UTF_8)).isEqualTo("<html>");
            assertThat(document.contentType()).isEqualTo("text/html");
        });
        JsonNode body = service.bodies().getFirst();
        assertThat(body.path("url").asString()).isEqualTo("https://screen.example/");
        assertThat(body.path("ownedSites")).hasSize(1);
        assertThat(body.path("blockedSites")).isEmpty();
    }


    @ParameterizedTest(name = "{0}")
    @ValueSource(strings = {
        "blocked_site", "tab_in_use", "page_changed", "page_unreachable", "tab_crashed", "secret_visible", "too_large", "timeout", "chromium_unreachable"})
    @DisplayName("서비스가 서명한 실패는 그 code 를 그대로 돌려주고 다시 보내지 않는다")
    void signedFailureKeepsCode(String code) {
        service.answerWith("screen.read", code);

        assertThat(screens.read(TARGET, RULES)).isInstanceOfSatisfying(Refused.class, refused -> {
            assertThat(refused.code()).isEqualTo(code);
            assertThat(refused.tabId()).isEqualTo("tab_crashed".equals(code) ? "A" : "");
            assertThat(refused.kind()).isEqualTo("chromium_unreachable".equals(code) ? "ECONNREFUSED" : "");
        });
        assertThat(sent).hasSize(1);
    }


    @Test
    @DisplayName("맡는 사이트 거절의 플러그인 번호는 보낸 목록에 있을 때만 돌려준다")
    void connectorIdOnlyFromSentList() {
        service.answerWith("screen.read", "owned_site");

        assertThat(screens.read(TARGET, RULES)).isInstanceOfSatisfying(Refused.class, refused -> assertThat(refused.connectorId()).isEqualTo("probe"));
        Rules other = new Rules(List.of(new OwnedSite("mail.example", "another")), Set.of(), Set.of());
        assertThat(screens.read(TARGET, other)).isInstanceOfSatisfying(Refused.class, refused -> assertThat(refused.connectorId()).isEmpty());
    }


    @Test
    @DisplayName("서명이 맞아도 약속한 칸이 없거나 모양이 다른 응답은 닿지 못한 것으로 본다")
    void unexpectedShapeIsUnreachable() {
        ObjectNode read = (ObjectNode)ServiceFixtures.responses().path("screen.read").path("body").path("result").deepCopy();
        read.remove("page");
        service.answerResult("screen.read", read);
        assertThat(screens.read(TARGET, RULES)).isInstanceOf(Unreachable.class);

        ObjectNode photo = (ObjectNode)ServiceFixtures.responses().path("screen.screenshot").path("body").path("result").deepCopy();
        photo.put("mimeType", "image/png");
        service.answerResult("screen.screenshot", photo);
        assertThat(screens.screenshot(TARGET, RULES)).isInstanceOf(Unreachable.class);

        ObjectNode tabs = (ObjectNode)ServiceFixtures.responses().path("screen.tabs").path("body").path("result").deepCopy();
        tabs.put("currentTabId", "../etc");
        service.answerResult("screen.tabs", tabs);
        assertThat(screens.tabs(TARGET)).isInstanceOf(Unreachable.class);

        ObjectNode document = (ObjectNode)ServiceFixtures.responses().path("document.read").path("body").path("result").deepCopy();
        document.put("htmlBase64", "invalid!");
        service.answerResult("document.read", document);
        assertThat(screens.document(TARGET, "https://screen.example/", OWNED)).isInstanceOf(Unreachable.class);
    }


    @Test
    @DisplayName("읽기는 닿지 못하면 준비 확인을 기다렸다가 한 번 다시 보내고 동작은 한 번만 돈다")
    void readResendsOnceAfterRestart() {
        unreachable = 2;

        assertThat(screens.read(TARGET, RULES)).isInstanceOf(Done.class);
        assertThat(sent).extracting(request -> request.uri().getPath())
            .containsExactly("/v1/screen.read", "/v1/ready", "/v1/ready", "/v1/screen.read");
        assertThat(service.served()).containsExactly("/v1/ready", "/v1/screen.read");
    }


    @Test
    @DisplayName("창을 바꾸는 동작은 닿지 못해도 다시 보내지 않는다")
    void windowChangesAreNotResent() {
        unreachable = Integer.MAX_VALUE;

        assertThat(screens.trim(TARGET, 2, Set.of(), true)).isInstanceOf(Unreachable.class);
        assertThat(screens.recover(TARGET, "A")).isInstanceOf(Unreachable.class);
        assertThat(sent).extracting(request -> request.uri().getPath()).containsExactly("/v1/screen.trim", "/v1/screen.recover");
    }


    @Test
    @DisplayName("확인 창이 떠 있다는 거절과 닫은 알림창, 누르다 뜬 창의 종류와 글을 읽고, 모양이 틀린 창은 버린다")
    void readsDialogs() {
        PageDialogs confirm = new PageDialogs(new PageDialog("confirm", "주문을 취소할까요?", 7L, "B"), List.of());
        service.answerWith("screen.read", "dialog_open");
        assertThat(screens.read(TARGET, RULES)).isEqualTo(new Refused<>("dialog_open", "", "", "A", confirm));

        service.answerWith("screen.read", "screen.read_alert");
        assertThat(screens.read(TARGET, RULES)).isInstanceOfSatisfying(Done.class, done -> assertThat(((Screen)done.value()).dialogs())
            .isEqualTo(new PageDialogs(null, List.of(new PageDialog("alert", "주문 중 오류가 발생하였습니다.")))));

        ActStep step = new ActStep(BrowserScreenLink.CLICK, new ActTarget("e2", "button", "저장", false, "", null), null, null, null, false, false);
        service.answerWith("screen.act", "screen.act_dialog");
        assertThat(screens.act(TARGET, new Act("act-9", "A", "https://screen.example/", "1", List.of(step)), RULES)).isInstanceOfSatisfying(Done.class, done -> {
            Acted acted = (Acted)done.value();
            assertThat(acted.done()).isZero();
            assertThat(acted.steps()).as("누르기를 시작했다").hasSize(1);
            assertThat(acted.dialogs().open()).isEqualTo(new PageDialog("confirm", "저장할까요?", 7L, "A", "https://screen.example/form"));
        });

        service.answerResult("screen.navigate", JSON.readTree("""
            {"tabId":"A","beforeUrl":"about:blank","arrivedUrl":"https://screen.example/","dialog":"열림","dialogs":[1,{"message":"종류가 없다"}]}"""));
        assertThat(screens.navigate(TARGET, "https://screen.example/", OWNED, Set.of())).isInstanceOfSatisfying(Done.class,
            done -> assertThat(((BrowserScreenLink.Navigated)done.value()).dialogs()).isEqualTo(PageDialogs.NONE));
    }


    @ParameterizedTest
    @CsvSource({"500,false,true", "500,true,false", "501,false,false", "498,,true", "499,,false", "500,,false", "501,,false"})
    @DisplayName("글이 잘린 창에는 번호를 주지 않고, 잘렸는지 알리지 않는 앞 이미지에서는 상한을 채운 글을 잘린 것으로 본다")
    void dropsNumberOfTruncatedDialog(int length, Boolean truncated, boolean numbered) {
        String cut = truncated == null ? "" : ",\"truncated\":" + truncated;
        service.answerResult("screen.navigate", JSON.readTree("""
            {"tabId":"A","beforeUrl":"about:blank","arrivedUrl":"https://screen.example/","dialog":{"id":7,"tabId":"A","kind":"confirm","message":"%s"%s}}"""
            .formatted("가".repeat(length), cut)));

        assertThat(screens.navigate(TARGET, "https://screen.example/", OWNED, Set.of())).isInstanceOfSatisfying(Done.class, done -> {
            PageDialog open = ((BrowserScreenLink.Navigated)done.value()).dialogs().open();
            assertThat(open.number()).isEqualTo(numbered ? 7L : null);
            assertThat(open.message()).hasSize(Math.min(length, 500));
        });
    }


    @Test
    @DisplayName("창의 답은 대화 번호와 함께 단계 하나로 한 번만 보내고, 서비스가 답한 창과 거절을 읽으며, 보낸 것과 다른 답은 결과를 모르는 것으로 본다")
    void answersDialogOnce() {
        BrowserScreenLink.DialogAnswer accept = new BrowserScreenLink.DialogAnswer("act-9", "A", 7, true, "점심");
        service.answerWith("screen.act", "screen.act_answered");
        assertThat(screens.answer(TARGET.of(77L), accept, RULES.closingAlerts()))
            .isEqualTo(new Done<>(new BrowserScreenLink.Answered("A", new PageDialog("confirm", "저장할까요?"), null)));
        JsonNode body = service.bodies().getFirst();
        assertThat(body.path("steps").toString()).satisfies(steps -> assertThat(JSON.readTree(steps))
            .isEqualTo(JSON.readTree("[{\"action\":\"dialog\",\"dialog\":7,\"accept\":true,\"text\":\"점심\"}]")));
        assertThat(body.path("conversation").asString()).isEqualTo("77");
        assertThat(body.path("closeAlerts").asBoolean()).isTrue();
        assertThat(body.path("excludedTabIds").toString()).isEqualTo("[\"K1\"]");

        BrowserScreenLink.DialogAnswer cancel = new BrowserScreenLink.DialogAnswer("act-9", "A", 7, false, null);
        assertThat(screens.answer(TARGET, cancel, RULES)).as("고른 답이 다르다").isInstanceOf(Unreachable.class);
        service.answerResult("screen.act", JSON.readTree("""
            {"tabId":"A","done":0,"stopped":"unknown","steps":[],"answered":{"kind":"confirm","message":"","accept":false}}"""));
        assertThat(screens.answer(TARGET, cancel, RULES))
            .isEqualTo(new Done<>(new BrowserScreenLink.Answered("A", new PageDialog("confirm", ""), BrowserScreenLink.UNKNOWN)));
        service.answerResult("screen.act", JSON.readTree("{\"tabId\":\"A\",\"done\":0,\"stopped\":\"taken\",\"steps\":[]}"));
        assertThat(screens.answer(TARGET, cancel, RULES)).isEqualTo(new Done<>(new BrowserScreenLink.Answered("A", null, BrowserScreenLink.TAKEN)));
        for (String code : List.of("dialog_changed", "dialog_watched")) {
            service.answerWith("screen.act", code);
            assertThat(screens.answer(TARGET, cancel, RULES)).isEqualTo(new Refused<>(code, "", "", ""));
        }
        int before = sent.size();
        unreachable = 1;
        assertThat(screens.answer(TARGET, cancel, RULES)).isInstanceOf(Unreachable.class);
        assertThat(sent).as("답이 전해졌을 수 있어 다시 보내지 않는다").hasSize(before + 1);
    }


    @Test
    @DisplayName("가려져서 누르지 못한 답에서 덮은 요소와 그 위의 단추를 읽고, 이 칸을 모르는 앞 이미지의 답과 모양이 틀린 칸은 가려진 것을 모르는 실패로 읽는다")
    void readsCover() {
        ActStep step = new ActStep(BrowserScreenLink.CLICK, new ActTarget("e2", "button", "저장", false, "", null), null, null, null, false, false);
        Act act = new Act("act-9", "A", "https://screen.example/", "1", List.of(step));
        service.answerWith("screen.act", "screen.act_covered");
        assertThat(screens.act(TARGET, act, RULES)).isInstanceOfSatisfying(Done.class, done -> assertThat(((Acted)done.value()).cover())
            .isEqualTo(new Cover("dialog", "오늘의 광고", List.of(new CoverElement("e7", "button", "닫기")))));

        String reply = """
            {"tabId":"A","done":0,"stopped":"failed","steps":[{"beforeUrl":"https://screen.example/","document":"1",
             "target":{"ref":"e2","kind":"button","label":"저장","human":false,"state":""}}],"cover":%s}""";
        service.answerResult("screen.act", JSON.readTree(reply.formatted("{\"role\":\"dialog\"}")));
        assertThat(screens.act(TARGET, act, RULES)).isInstanceOfSatisfying(Done.class, done -> assertThat(((Acted)done.value()).cover()).isNull());

        service.answerResult("screen.act", JSON.readTree(reply.formatted("""
            {"role":"div","name":"%s","elements":[{"ref":"x1","kind":"button","label":"번호가 틀렸다"},{"ref":"e3","kind":"input","label":"칸"},{"ref":"e4","kind":"link","label":"그만 보기"}]}"""
            .formatted("가".repeat(100)))));
        assertThat(screens.act(TARGET, act, RULES)).isInstanceOfSatisfying(Done.class, done -> assertThat(((Acted)done.value()).cover())
            .isEqualTo(new Cover("div", "가".repeat(80), List.of(new CoverElement("e4", "link", "그만 보기")))));

        service.answerWith("screen.act", "screen.act_dialog");
        assertThat(screens.act(TARGET, act, RULES)).isInstanceOfSatisfying(Done.class, done -> assertThat(((Acted)done.value()).cover()).isNull());
    }


    @Test
    @DisplayName("알림창을 닫아 달라는 표시는 글을 비서에게 전하는 요청에만 보낸다")
    void asksToCloseAlertsOnlyWhenTheTextIsDelivered() {
        screens.read(TARGET, RULES);
        screens.read(TARGET, RULES.closingAlerts());
        screens.read(TARGET, RULES.closingAlerts().assigned("A"));
        screens.navigate(TARGET, "https://screen.example/", OWNED, null);
        screens.navigate(TARGET, "https://screen.example/", OWNED, Set.of("K1"));

        assertThat(service.bodies()).extracting(body -> body.path("closeAlerts").asBoolean(false)).containsExactly(false, true, true, false, true);
        assertThat(service.bodies().get(3).has("excludedTabIds")).isFalse();
        assertThat(service.bodies().get(4).path("excludedTabIds").toString()).isEqualTo("[\"K1\"]");
    }


    @Test
    @DisplayName("주소로 가기의 응답에서 이번에 연 문서가 띄운 창인지 읽고, 그 칸이 없으면 아니라고 본다")
    void readsWhetherOpenedDocumentShowedDialog() {
        for (boolean arrived : List.of(true, false)) {
            var result = JSON.createObjectNode().put("tabId", "A").put("beforeUrl", "about:blank").put("arrivedUrl", "https://screen.example/");
            var dialog = result.putObject("dialog").put("kind", "confirm").put("message", "저장할까요?").put("id", 7).put("tabId", "A").put("truncated", false);
            if (arrived) {
                dialog.put("arrived", true);
            }
            service.answerResult("screen.navigate", result);

            assertThat(screens.navigate(TARGET, "https://screen.example/", OWNED, Set.of())).isInstanceOfSatisfying(Done.class,
                done -> assertThat(((Navigated)done.value()).dialogs().open().arrived()).isEqualTo(arrived));
        }
    }


    @Test
    @DisplayName("주소로 가기는 주소와 맡는 사이트, 빈 중계 탭 목록을 보내 간 창과 도착 주소를 받고, 닿지 못해도 다시 보내지 않는다")
    void navigateSendsOnceAndIsNotResent() {
        assertThat(screens.navigate(TARGET, "https://screen.example/", OWNED, Set.of()))
            .isEqualTo(new Done<>(new Navigated("A", "about:blank", "https://screen.example/")));
        JsonNode body = service.bodies().getFirst();
        assertThat(body.path("url").asString()).isEqualTo("https://screen.example/");
        assertThat(body.path("ownedSites").toString()).isEqualTo("[{\"host\":\"mail.example\",\"connectorId\":\"probe\"}]");
        assertThat(body.path("pluginTabs").isEmpty()).isTrue();
        assertThat(body.has("blockedSites")).isFalse();

        sent.clear();
        unreachable = Integer.MAX_VALUE;
        assertThat(screens.navigate(TARGET, "https://screen.example/", OWNED, Set.of())).isInstanceOf(Unreachable.class);
        assertThat(sent).extracting(request -> request.uri().getPath()).containsExactly("/v1/screen.navigate");
    }


    @Test
    @DisplayName("조작은 번호, 읽은 창과 문서, 단계의 칸, 판정 목록을 요청 한 번에 담고 없는 칸은 보내지 않는다. 답의 단계 줄을 그대로 돌려준다")
    void actSendsStepsAndRulesOnce() {
        ActTarget name = new ActTarget("e1", "input", "이름", false, "", null);
        ActTarget save = new ActTarget("e2", "button", "저장", false, true,
            List.of(List.of("e1", "input", "이름", false), List.of("e2", "button", "저장", false), List.of("e3", "button", "저장", true)));
        Act act = new Act("act-1", "A", "https://screen.example/", "1", List.of(
            new ActStep(BrowserScreenLink.TYPE, name, "홍길동", null, null, false, false),
            new ActStep(BrowserScreenLink.CLICK, save, null, null, null, true, true)));

        BrowserScreenLink.Reply<Acted> reply = screens.act(TARGET, act, RULES);

        assertThat(reply).isEqualTo(new Done<>(new Acted("A", 2, null, List.of(
            new ActedStep("https://screen.example/", "1", name), new ActedStep("https://screen.example/", "1", new ActTarget("e2", "button", "저장", false, "", null))))));
        assertThat(sent).extracting(request -> request.uri().getPath()).containsExactly("/v1/screen.act");
        assertThat(sent.getFirst().headers().get(ServiceSignature.DEADLINE)).as("단계마다 10초에 여유 5초").isEqualTo("25000");
        JsonNode body = service.bodies().getFirst();
        assertThat(body.path("actId").asString()).isEqualTo("act-1");
        assertThat(body.path("tabId").asString()).isEqualTo("A");
        assertThat(body.path("documentUrl").asString()).isEqualTo("https://screen.example/");
        assertThat(body.path("document").asString()).isEqualTo("1");
        assertThat(body.path("steps").get(0).toString()).isEqualTo(
            "{\"action\":\"type\",\"target\":{\"ref\":\"e1\",\"kind\":\"input\",\"label\":\"이름\",\"human\":false,\"state\":\"\"},\"text\":\"홍길동\"}");
        JsonNode second = body.path("steps").get(1);
        assertThat(second.path("target").path("state").asBoolean()).isTrue();
        assertThat(second.path("target").path("rows").get(2).toString()).isEqualTo("[\"e3\",\"button\",\"저장\",true]");
        assertThat(second.path("free").asBoolean()).isTrue();
        assertThat(second.path("allowHuman").asBoolean()).isTrue();
        assertThat(body.path("excludedTabIds").toString()).isEqualTo("[\"K1\"]");
        assertThat(body.path("busyRootTabIds").path("relay").toString()).isEqualTo("[]");
        assertThat(body.has("blockedSites")).isFalse();
    }


    @Test
    @DisplayName("조작의 마감은 서비스가 받는 상한을 넘지 않고, 닿지 못한 조작은 다시 보내지 않는다")
    void actIsCappedAndNotResent() {
        ActStep step = new ActStep(BrowserScreenLink.CLICK, new ActTarget("e1", "input", "이름", false, "", null), null, null, null, false, false);
        unreachable = Integer.MAX_VALUE;

        assertThat(screens.act(TARGET, new Act("act-2", "A", "https://screen.example/", "1", Collections.nCopies(20, step)), RULES))
            .isInstanceOf(Unreachable.class);

        assertThat(sent).extracting(request -> request.uri().getPath()).containsExactly("/v1/screen.act");
        assertThat(sent.getFirst().headers().get(ServiceSignature.DEADLINE)).isEqualTo("120000");
    }


    @Test
    @DisplayName("파일을 받을 수 있는 가기와 조작, 여는 항목 누르기에만 시킨 대화의 번호를 싣고, 모르면 싣지 않는다")
    void sendsConversationOfTheWork() {
        ActTarget button = new ActTarget("e1", "button", "내려받기", false, "", null);
        Act act = new Act("act-9", "A", "https://screen.example/", "1", List.of(
            new ActStep(BrowserScreenLink.CLICK, button, null, null, null, false, false)));
        Entry entry = new Entry("act-10", "A", "https://screen.example/", "1", button, "screen.example");
        for (Target target : List.of(TARGET.of(9_007_199_254_740_993L), TARGET)) {
            screens.navigate(target, "https://screen.example/", OWNED, Set.of());
            screens.act(target, act, RULES);
            screens.entry(target, entry, RULES);
        }
        screens.read(TARGET.of(7L), RULES);

        assertThat(service.bodies().subList(0, 3)).extracting(body -> body.path("conversation").asString()).containsOnly("9007199254740993");
        assertThat(service.bodies().subList(3, 7)).noneMatch(body -> body.has("conversation"));
    }


    @Test
    @DisplayName("이름이 겹치는 요소가 많은 화면의 긴 묶음은 본문이 서비스의 상한(1MiB) 안에 드는 앞 단계 수만 돌려주고, 작은 묶음은 모든 단계를 돌려준다")
    void fittingKeepsBodyUnderServiceLimit() {
        String label = "가".repeat(80);
        List<List<Object>> rows = IntStream.range(0, 150).mapToObj(index -> List.<Object>of("e" + (index + 1), "input", label, false)).toList();
        List<ActStep> steps = IntStream.range(0, 20).mapToObj(index -> new ActStep(BrowserScreenLink.TYPE,
            new ActTarget("e" + (index + 1), "input", label, false, "", rows), "글".repeat(5000), null, null, false, false)).toList();
        Act act = new Act("0a1b2c3d-0000-4000-8000-000000000000", "A", "https://screen.example/", "1", steps);

        int count = screens.fitting(act, RULES);

        assertThat(count).isBetween(1, 19);
        screens.act(TARGET, new Act(act.actId(), "A", "https://screen.example/", "1", steps.subList(0, count)), RULES);
        screens.act(TARGET, new Act(act.actId(), "A", "https://screen.example/", "1", steps.subList(0, count + 1)), RULES);
        assertThat(service.bodies().get(0).toString().getBytes(StandardCharsets.UTF_8).length).isLessThanOrEqualTo(BrowserServiceScreens.MAX_BODY_BYTES);
        assertThat(service.bodies().get(1).toString().getBytes(StandardCharsets.UTF_8).length).isGreaterThan(BrowserServiceScreens.MAX_BODY_BYTES);
        assertThat(screens.fitting(new Act(act.actId(), "A", "https://screen.example/", "1", steps.subList(0, 2)), RULES)).isEqualTo(2);
    }


    @Test
    @DisplayName("멈춘 조작의 답은 한 단계 수와 까닭을 돌려주고, 단계 수가 맞지 않거나 모르는 까닭이면 닿지 못한 것으로 본다")
    void actReadsStoppedRepliesAndRejectsBadShapes() {
        ActStep step = new ActStep(BrowserScreenLink.TYPE, new ActTarget("e1", "input", "이름", false, "", null), "가", null, null, false, false);
        Act two = new Act("act-3", "A", "https://screen.example/", "1", List.of(step, step));

        service.answerWith("screen.act", "screen.act_stopped");
        assertThat(screens.act(TARGET, two, RULES)).isInstanceOfSatisfying(Done.class, done -> {
            Acted acted = (Acted)done.value();
            assertThat(acted.done()).isEqualTo(1);
            assertThat(acted.stopped()).isEqualTo(BrowserScreenLink.CHANGED);
            assertThat(acted.steps()).hasSize(1);
        });
        service.answerResult("screen.act", JSON.readTree("""
            {"tabId":"A","openedTabId":"B","loading":true,"done":1,"stopped":"changed","steps":[
            {"beforeUrl":"https://screen.example/","document":"1","target":{"ref":"e1","kind":"input","label":"이름","human":false,"state":""}}]}
            """));
        assertThat(screens.act(TARGET, two, RULES)).isInstanceOfSatisfying(Done.class,
            done -> assertThat((Acted)done.value()).returns("B", Acted::openedTabId).returns(true, Acted::loading));
        service.answerWith("screen.act", "screen.act_taken");
        assertThat(screens.act(TARGET, two, RULES)).isEqualTo(new Done<>(new Acted("A", 0, BrowserScreenLink.TAKEN, List.of())));

        // 다 했다는 답인데 한 단계 수가 보낸 것과 다르다
        service.answerWith("screen.act", "screen.act");
        assertThat(screens.act(TARGET, new Act("act-4", "A", "https://screen.example/", "1", List.of(step, step, step)), RULES)).isInstanceOf(Unreachable.class);
        for (String broken : List.of(
            "{\"tabId\":\"A\",\"done\":1,\"stopped\":\"paused\",\"steps\":[]}",
            "{\"tabId\":\"A\",\"done\":3,\"stopped\":\"changed\",\"steps\":[]}",
            "{\"tabId\":\"A\",\"done\":0,\"stopped\":\"changed\",\"steps\":[{\"beforeUrl\":\"https://screen.example/\",\"document\":\"1\",\"target\":{\"ref\":\"e1\"}}]}",
            "{\"tabId\":\"A\",\"done\":\"2\",\"steps\":[]}")) {
            service.answerResult("screen.act", JSON.readTree(broken));
            assertThat(screens.act(TARGET, two, RULES)).as(broken).isInstanceOf(Unreachable.class);
        }
    }


    @Test
    @DisplayName("파일 올리기는 사본의 번호만 보내고, 화면이 받지 않은 까닭과 넣은 뒤 화면이 옮겨 갔는지를 읽는다. 까닭이 없거나 모르거나 다른 멈춤에 붙었으면 닿지 못한 것으로 본다")
    void actSendsUploadIdsAndReadsRefusal() {
        UploadFile file = UploadFile.of("모임 안내.pdf", "application/pdf", new byte[] {1});
        ActTarget field = new ActTarget("e1", "input", "첨부", false, "", null);
        Act upload = new Act("act-5", "A", "https://screen.example/", "1",
            List.of(new ActStep(BrowserScreenLink.UPLOAD, field, null, null, null, false, false, "write", List.of(file))));
        String reply = """
            {"tabId":"A","done":0,"stopped":"%s"%s,"steps":[
            {"beforeUrl":"https://screen.example/","document":"1","target":{"ref":"e1","kind":"input","label":"첨부","human":false,"state":""}}]}""";

        for (FileRefusal refusal : FileRefusal.values()) {
            service.answerResult("screen.act",
                JSON.readTree(reply.formatted("refused", ",\"refused\":\"" + refusal.name().toLowerCase(Locale.ROOT) + "\"")));
            assertThat(screens.act(TARGET, upload, RULES)).isInstanceOfSatisfying(Done.class,
                done -> assertThat(((Acted)done.value()).refused()).isEqualTo(refusal));
        }
        String done = reply.replace("\"done\":0,\"stopped\":\"%s\"%s", "\"done\":1%s");
        for (boolean moved : List.of(true, false)) {
            service.answerResult("screen.act", JSON.readTree(done.formatted(moved ? ",\"moved\":true" : "")));
            assertThat(screens.act(TARGET, upload, RULES)).isInstanceOfSatisfying(Done.class,
                read -> assertThat(((Acted)read.value()).moved()).isEqualTo(moved));
        }
        JsonNode step = service.bodies().getFirst().path("steps").get(0);
        assertThat(step.path("files").toString()).isEqualTo("[\"" + file.id() + "\"]");
        assertThat(service.bodies().getFirst().toString()).doesNotContain("모임 안내");

        for (String broken : List.of(reply.formatted("refused", ""), reply.formatted("refused", ",\"refused\":\"other\""),
            reply.formatted("failed", ",\"refused\":\"accept\""))) {
            service.answerResult("screen.act", JSON.readTree(broken));
            assertThat(screens.act(TARGET, upload, RULES)).as(broken).isInstanceOf(Unreachable.class);
        }
    }


    @Test
    @DisplayName("여는 항목 누르기는 번호, 읽은 창과 문서, 대상 줄, 사이트, 판정 목록을 요청 한 번에 담고, 눌렀다는 답의 끊은 이동과 닫은 창, 앞뒤 주소를 그대로 돌려준다")
    void entrySendsTargetAndSiteOnce() {
        ActTarget target = new ActTarget("e2", "link", "간편인증", true, "",
            List.of(List.of("e1", "link", "간편인증", false), List.of("e2", "link", "간편인증", true)));
        Entry entry = new Entry("act-9", "A", "https://screen.example/", "1", target, "screen.example");

        BrowserScreenLink.Reply<Entered> reply = screens.entry(TARGET, entry, RULES);

        assertThat(reply).isEqualTo(new Done<>(new Entered("A", true, null, 0, 0, "https://screen.example/", "1",
            new ActTarget("e2", "link", "간편인증", true, "", null), "https://screen.example/simple")));
        assertThat(sent).extracting(request -> request.uri().getPath()).containsExactly("/v1/screen.entry");
        assertThat(sent.getFirst().headers().get(ServiceSignature.DEADLINE)).as("누르기 10초, 지키는 6초, 여유 5초").isEqualTo("21000");
        JsonNode body = service.bodies().getFirst();
        assertThat(body.path("actId").asString()).isEqualTo("act-9");
        assertThat(body.path("tabId").asString()).isEqualTo("A");
        assertThat(body.path("documentUrl").asString()).isEqualTo("https://screen.example/");
        assertThat(body.path("document").asString()).isEqualTo("1");
        assertThat(body.path("site").asString()).isEqualTo("screen.example");
        assertThat(body.path("target").path("human").asBoolean()).isTrue();
        assertThat(body.path("target").path("rows").get(1).toString()).isEqualTo("[\"e2\",\"link\",\"간편인증\",true]");
        assertThat(body.has("steps")).isFalse();
        assertThat(body.path("excludedTabIds").toString()).isEqualTo("[\"K1\"]");
        assertThat(body.path("busyRootTabIds").path("login").toString()).isEqualTo("[\"L1\"]");
    }


    @Test
    @DisplayName("여는 항목 누르기는 닿지 못해도 다시 보내지 않고, 이 동작이 없는 옛 이미지의 답은 서명된 실패 code 로 돌려준다")
    void entryIsNotResentAndOldImageIsRefused() {
        Entry entry = new Entry("act-9", "A", "https://screen.example/", "1", new ActTarget("e2", "link", "간편인증", true, "", null), "screen.example");
        unreachable = Integer.MAX_VALUE;
        assertThat(screens.entry(TARGET, entry, RULES)).isInstanceOf(Unreachable.class);
        assertThat(sent).hasSize(1);

        unreachable = 0;
        service.answerWith("screen.entry", "unknown_operation");
        assertThat(screens.entry(TARGET, entry, RULES)).isInstanceOfSatisfying(Refused.class,
            refused -> assertThat(refused.code()).isEqualTo("unknown_operation"));
    }


    @Test
    @DisplayName("누르지 않은 여는 항목의 답은 그 까닭을 돌려주고, 눌렀는데 까닭이 있거나 까닭을 모르거나 칸이 빠진 답은 닿지 못한 것으로 본다")
    void entryReadsStoppedRepliesAndRejectsBadShapes() {
        Entry entry = new Entry("act-9", "A", "https://screen.example/", "1", new ActTarget("e2", "link", "간편인증", true, "", null), "screen.example");

        service.answerWith("screen.entry", "screen.entry_refused");
        assertThat(screens.entry(TARGET, entry, RULES)).isInstanceOfSatisfying(Done.class, done -> {
            Entered entered = (Entered)done.value();
            assertThat(entered.clicked()).isFalse();
            assertThat(entered.stopped()).isEqualTo(BrowserScreenLink.REFUSED);
        });

        String row = "\"tabId\":\"A\",\"beforeUrl\":\"https://screen.example/\",\"document\":\"1\",\"afterUrl\":\"https://screen.example/\","
            + "\"target\":{\"ref\":\"e2\",\"kind\":\"link\",\"label\":\"간편인증\",\"human\":true,\"state\":\"\"}";
        for (String broken : List.of(
            "{" + row + ",\"clicked\":true,\"stopped\":\"failed\",\"cut\":0,\"closed\":0}",
            "{" + row + ",\"clicked\":false,\"cut\":0,\"closed\":0}",
            "{" + row + ",\"clicked\":false,\"stopped\":\"cleared\",\"cut\":0,\"closed\":0}",
            "{" + row + ",\"clicked\":true,\"cut\":-1,\"closed\":0}",
            "{" + row + ",\"clicked\":true,\"cut\":0}",
            "{\"tabId\":\"A\",\"clicked\":true,\"cut\":0,\"closed\":0}")) {
            service.answerResult("screen.entry", JSON.readTree(broken));
            assertThat(screens.entry(TARGET, entry, RULES)).as(broken).isInstanceOf(Unreachable.class);
        }
    }


    @Test
    @DisplayName("멈춤은 조작 번호만 보내고 결과 없이 성공이며, 닿지 못하면 준비 확인을 기다렸다가 한 번 다시 보낸다")
    void stopIsResentOnce() {
        assertThat(screens.stop(TARGET, "act-1")).isEqualTo(new Done<Void>(null));
        assertThat(service.bodies().getFirst().toString()).isEqualTo("{\"actId\":\"act-1\"}");

        sent.clear();
        unreachable = 1;
        assertThat(screens.stop(TARGET, "act-1")).isEqualTo(new Done<Void>(null));
        assertThat(sent).extracting(request -> request.uri().getPath()).containsExactly("/v1/screen.stop", "/v1/ready", "/v1/screen.stop");
    }


    @Test
    @DisplayName("창 맞추기와 복구는 견본의 응답을 받아 결과 없이 성공이다")
    void windowOperationsUseSamples() {
        assertThat(screens.trim(TARGET, 2, Set.of("G1"), true)).isEqualTo(new Done<Void>(null));
        assertThat(screens.recover(TARGET, "A")).isEqualTo(new Done<Void>(null));

        JsonNode trim = service.bodies().get(0);
        assertThat(trim.path("maxAttached").asInt()).isEqualTo(2);
        assertThat(trim.path("guardedTabIds").toString()).isEqualTo("[\"G1\"]");
        assertThat(trim.path("finishing").asBoolean()).isTrue();
        assertThat(trim.has("onlyOverflow")).as("넘는 만큼만 닫는 칸은 없어져 보내지 않는다").isFalse();
        assertThat(service.bodies().get(1).path("tabId").asString()).isEqualTo("A");
        assertThat(sent.get(0).headers().get(ServiceSignature.CALLER)).isEqualTo("system");
    }


    @Test
    @DisplayName("창 목록에서 연 창을 읽고 닫을 창과 주소 지문을 한 번만 보내며 화면 비우기는 빈 본문으로 보낸다")
    void windowCommandsUseSamples() {
        var pages = windows.windows(TARGET);
        assertThat(pages).extracting(page -> page.openerTabId()).containsExactly("", "A");
        assertThat(windows.close(TARGET, "B", "hash")).isTrue();
        assertThat(service.bodies().get(1).path("urlHashes").path("B").asString()).isEqualTo("hash");
        assertThat(service.bodies().get(1).path("tabIds").get(0).asString()).isEqualTo("B");
        windows.blank(TARGET);
        assertThat(service.bodies().get(2).isEmpty()).isTrue();
        assertThat(sent).hasSize(3);
    }


    @Test
    @DisplayName("연 창 정보가 빠지거나 번호가 겹친 목록을 빈 목록으로 받아들이지 않는다")
    void rejectsBrokenLists() {
        var result = JSON.createObjectNode();
        var pages = result.putArray("tabs");
        var first = pages.addObject().put("id", "A").put("url", "about:blank");
        service.answerResult("screen.windows", result);
        assertThatThrownBy(() -> windows.windows(TARGET)).isInstanceOf(IllegalStateException.class);
        first.put("openerTabId", "");
        pages.add(first);
        service.answerResult("screen.windows", result);
        assertThatThrownBy(() -> windows.windows(TARGET)).isInstanceOf(IllegalStateException.class);
    }


    @Test
    @DisplayName("카드 그림은 요청한 창의 JPEG만 받고 연결이 끊겨도 다시 보내지 않는다")
    void validatesCardFrames() {
        assertThat(windows.frame(TARGET, "A")).containsExactly(255, 216, 255, 217);
        assertThatThrownBy(() -> windows.frame(TARGET, "B")).isInstanceOf(IllegalStateException.class);
        unreachable = 1;
        assertThatThrownBy(() -> windows.frame(TARGET, "A")).isInstanceOf(IllegalStateException.class);
        assertThat(sent).hasSize(3);
    }


    @Test
    @DisplayName("창 목록은 연결이 끊기면 준비 확인 뒤 한 번 다시 요청하지만 닫기와 비우기는 한 번만 보낸다")
    void retriesOnlyWindowList() {
        unreachable = 1;
        assertThat(windows.windows(TARGET)).isNotEmpty();
        unreachable = 2;
        assertThatThrownBy(() -> windows.close(TARGET, "A", "hash")).isInstanceOf(IllegalStateException.class);
        assertThatThrownBy(() -> windows.blank(TARGET)).isInstanceOf(IllegalStateException.class);
        assertThat(sent).extracting(request -> request.uri().getPath())
            .containsExactly("/v1/screen.windows", "/v1/ready", "/v1/screen.windows", "/v1/screen.close", "/v1/screen.blank");
    }


    private BrowserServiceClient client() {
        BrowserServiceClient client = new BrowserServiceClient(FakeServiceRoutes.of(secret), request -> {
            sent.add(request);
            if (unreachable > 0) {
                unreachable--;
                return Optional.empty();
            }
            return Optional.of(service.answer(request));
        }, properties(), clock);
        client.pause = duration -> {
        };
        return client;
    }


    private static LiveProperties<BrowserProperties> properties() {
        return LiveProperties.fixed(BrowserProperties.class, new BrowserProperties(
            false, null, null, null, null, null, null, null, 1024, null, null, null, 2,
            Duration.ofMinutes(10), Duration.ofSeconds(30), Duration.ofMinutes(30), Duration.ofMinutes(30),
            null, Duration.ofSeconds(10), 4, null));
    }
}
