package com.bifos.assistant.browser.service.application;

import com.bifos.assistant.browser.domain.BrowserScreenLink;
import com.bifos.assistant.browser.domain.BrowserScreenLink.Target;
import com.bifos.assistant.browser.domain.BrowserWindowLink;
import com.bifos.assistant.browser.domain.BrowserWindow;
import com.bifos.assistant.browser.service.application.dto.ServiceReply;
import com.bifos.assistant.browser.service.domain.ServiceOperation;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Base64;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/** 서명한 브라우저 서비스의 창 응답을 검사한다. 실패한 목록을 빈 목록으로 해석하면 남긴 탭이 사라졌다고 잘못 판정한다. */
@Component
@RequiredArgsConstructor
public class BrowserServiceWindows implements BrowserWindowLink {

    private static final Duration FRAME_DEADLINE = Duration.ofMillis(750);
    private static final JsonMapper JSON = JsonMapper.builder().build();
    private static final Pattern TAB_ID = Pattern.compile("^[A-Za-z0-9]{1,128}$");

    private final BrowserServiceClient client;


    @Override
    public List<BrowserWindow> windows(Target target) {
        JsonNode tabs = call(target, ServiceOperation.SCREEN_WINDOWS, Map.of()).path("tabs");
        require(tabs.isArray());
        List<BrowserWindow> pages = new ArrayList<>();
        Set<String> ids = new HashSet<>();
        for (JsonNode tab : tabs) {
            String id = tab.path("id").asString("");
            String parent = tab.path("openerTabId").asString("");
            require(tab.path("id").isString() && TAB_ID.matcher(id).matches() && ids.add(id)
                && tab.path("url").isString() && tab.path("openerTabId").isString()
                && (parent.isEmpty() || TAB_ID.matcher(parent).matches()));
            pages.add(new BrowserWindow(id, "", tab.path("url").asString(), parent));
        }
        return List.copyOf(pages);
    }


    @Override
    public boolean close(Target target, String id, String urlHash) {
        JsonNode closed = call(target, ServiceOperation.SCREEN_CLOSE, Map.of("tabIds", List.of(id), "urlHashes", Map.of(id, urlHash))).path("closed");
        require(closed.isIntegralNumber() && closed.canConvertToInt() && (closed.asInt() == 0 || closed.asInt() == 1));
        return closed.asInt() == 1;
    }


    @Override
    public void blank(Target target) {
        JsonNode result = call(target, ServiceOperation.SCREEN_BLANK, Map.of());
        require(result.isEmpty() || result.path("tabId").isString() && TAB_ID.matcher(result.path("tabId").asString()).matches());
    }


    @Override
    public byte[] frame(Target target, String id) {
        // 카드 그림은 요청자 본인에게만 보인다. 모델 도구의 플러그인 사이트 제한은 적용하지 않는다.
        JsonNode result = call(target, ServiceOperation.SCREEN_FRAME, Map.of("tabId", id, "ownedSites", List.of()));
        String image = result.path("imageBase64").asString("");
        require(result.path("tabId").isString() && id.equals(result.path("tabId").asString()) && "image/jpeg".equals(result.path("mimeType").asString(""))
            && result.path("imageBase64").isString() && !image.isEmpty() && image.length() <= BrowserServiceScreens.MAX_IMAGE_BASE64);
        return Base64.getDecoder().decode(image);
    }


    private JsonNode call(Target target, ServiceOperation operation, Map<String, Object> body) {
        boolean frame = operation == ServiceOperation.SCREEN_FRAME;
        ServiceReply reply = client.call(operation, target.containerId(), target.cdp(), frame ? FRAME_DEADLINE : BrowserServiceScreens.DEADLINE,
            operation == ServiceOperation.SCREEN_WINDOWS, frame ? BrowserScreenLink.SCREEN : BrowserScreenLink.TOOL, JSON.writeValueAsBytes(body));
        if (reply instanceof ServiceReply.Ok ok && ok.result().isObject()) {
            return ok.result();
        }
        throw new IllegalStateException("browser window request failed");
    }


    private static void require(boolean valid) {
        if (!valid) {
            throw new IllegalStateException("invalid browser window reply");
        }
    }
}
