package com.bifos.assistant.browser.runcard.application;

import com.bifos.assistant.browser.application.BrowserTabControl;
import com.bifos.assistant.browser.application.BrowserUsage;

import com.bifos.assistant.browser.runcard.application.dto.RunCard;
import com.bifos.assistant.browser.runcard.application.dto.RunTab;
import com.bifos.assistant.browser.application.dto.RunningBrowser;
import com.bifos.assistant.browser.application.port.BrowserUsageHandle;
import com.bifos.assistant.browser.domain.CdpConnection;
import com.bifos.assistant.browser.domain.CdpConnector;
import com.bifos.assistant.browser.domain.CdpTargets;
import java.time.Instant;
import java.util.Base64;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.CompletionException;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import tools.jackson.databind.JsonNode;

/**
 * 브라우저 카드가 보일 탭과 그 탭의 작은 그림이다(docs/features/connectors/chat-service-connection/design.md 의 「PR5 브라우저 카드」, 설계 DECISION4).
 *
 * <p>주인이 자기 브라우저를 보는 것이라 화면 사진 도구의 칸 규칙을 적용하지 않는다. 그림은 저장하지 않고 로그에 남기지 않는다. 꺼진 브라우저는 켜지
 * 않는다. 대화와 실행의 주인 확인은 부르는 쪽이 한다.
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class BrowserRunFrames {

    /**
     * 그림의 최대 폭(CSS 픽셀)이다. 카드가 답 칸 폭을 꽉 채우므로(chat-service-connection spec DECISION102) 넓은 화면에서도 흐리지 않을 만큼
     * 잡는다. 브라우저 화면이 더 좁으면 줄이지 않고 그 폭 그대로 찍는다.
     */
    static final int FRAME_WIDTH = 960;
    /** 그림의 JPEG 품질이다. */
    static final int FRAME_QUALITY = 60;

    private final BrowserRunTabs runTabs;
    private final BrowserTabControl tabs;
    private final CdpTargets targets;
    private final CdpConnector connector;
    private final BrowserUsage usage;


    /** 그 루트 실행이 그 사용자의 브라우저에서 그 탭을 다뤘다. 브라우저가 꺼져 있으면 적지 않는다. 적지 못해도 부른 도구는 그대로 끝나게 던지지 않는다. */
    public void record(Long userId, Long rootExecutionId, String tabId, String site) {
        try {
            tabs.running(userId).ifPresent(browser -> runTabs.record(rootExecutionId, browser.browser().id(), tabId, site));
        } catch (RuntimeException ex) {
            log.debug("browser run tab record failed rootExecutionId={} kind={}", rootExecutionId, ex.getClass().getSimpleName());
        }
    }


    /** 카드가 보일 화면이다. 적힌 것이 없으면 비어 있다. {@code live} 는 그 브라우저가 켜져 있는가다. */
    public Optional<RunCard> card(Long userId, Long rootExecutionId) {
        Optional<RunTab> tab = runTabs.find(rootExecutionId);
        if (tab.isEmpty()) {
            return Optional.empty();
        }
        Optional<RunningBrowser> running = tabs.running(userId);
        boolean live = running.isPresent() && running.get().browser().id().equals(tab.get().browserId());
        return Optional.of(new RunCard(tab.get().site(), live, live && changed(running.get(), tab.get())));
    }


    /**
     * 그 실행이 화면을 마지막으로 적은 뒤 화면이 다른 일에 넘어갔거나 브라우저가 다시 켜졌는가(browser-single-screen 설계 DECISION12). 같은 일의 승인한
     * 실행과 이어 가는 turn 은 넘어간 때를 적지 않으므로 바뀐 것으로 보지 않는다.
     */
    private static boolean changed(RunningBrowser running, RunTab tab) {
        Instant since = running.browser().screenSince();
        return since != null && since.isAfter(tab.at());
    }


    /** 그 탭의 보이는 영역을 JPEG 로 찍는다. 항목이 없거나 브라우저가 꺼졌거나 그 탭이 없거나 화면이 다른 일에 넘어갔으면 비어 있다. */
    public Optional<byte[]> frame(Long userId, Long rootExecutionId) {
        Optional<RunTab> tab = runTabs.find(rootExecutionId);
        Optional<RunningBrowser> running = tabs.running(userId);
        // 화면이 다른 일에 넘어간 뒤에는 찍지 않는다. 다른 일의 화면이 앞 답의 카드에 보이지 않게 한다
        if (tab.isEmpty() || running.isEmpty() || !running.get().browser().id().equals(tab.get().browserId())
            || changed(running.get(), tab.get())) {
            return Optional.empty();
        }
        String tabId = tab.get().tabId();
        try (BrowserUsageHandle ignored = usage.open(running.get().browser().id())) {
            if (targets.list(running.get().cdp()).stream().noneMatch(page -> page.id().equals(tabId))) {
                return Optional.empty();
            }
            try (CdpConnection connection = connector.connect(running.get().cdp(), tabId, event -> {
            }, () -> {
            })) {
                return Optional.of(Base64.getDecoder().decode(capture(connection)));
            }
        } catch (CompletionException | IllegalStateException | IllegalArgumentException ex) {
            log.debug("browser run frame failed kind={}", ex.getClass().getSimpleName());
            return Optional.empty();
        }
    }


    /** 보이는 영역을 폭 {@value #FRAME_WIDTH} 로 줄여 찍는다. 화면이 더 좁으면 줄이지 않는다. */
    private static String capture(CdpConnection connection) {
        JsonNode viewport = connection.send("Page.getLayoutMetrics", Map.of()).join().path("cssVisualViewport");
        double width = viewport.path("clientWidth").asDouble(0);
        double height = viewport.path("clientHeight").asDouble(0);
        if (width <= 0 || height <= 0) {
            throw new IllegalStateException("viewport missing");
        }
        Map<String, Object> clip = Map.of("x", viewport.path("pageX").asDouble(0), "y", viewport.path("pageY").asDouble(0), "width", width,
            "height", height, "scale", Math.min(1.0, FRAME_WIDTH / width));
        String data = connection.send("Page.captureScreenshot", Map.of("format", "jpeg", "quality", FRAME_QUALITY, "clip", clip))
            .join().path("data").asString("");
        if (data.isEmpty()) {
            throw new IllegalStateException("frame missing");
        }
        return data;
    }

}
