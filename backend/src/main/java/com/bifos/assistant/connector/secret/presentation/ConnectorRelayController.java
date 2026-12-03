package com.bifos.assistant.connector.secret.presentation;

import com.bifos.assistant.connector.secret.application.ConnectorRelay;
import com.bifos.assistant.connector.secret.application.dto.RelayAnswer;
import com.bifos.assistant.connector.secret.application.dto.RelayRequest;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestMethod;
import org.springframework.web.bind.annotation.RestController;

/**
 * 원격 플러그인 바인딩의 Control Plane 중계 경로다(docs/features/platform/user-secret-store/design.md 의 「PR3 원격 중계」).
 *
 * <p>JWT 없이 받고 경로의 서명한 표식이 바인딩을 정한다. 도구 호출의 값 표식은 {@link ConnectorRelay} 가 확인한다. 답은 비동기 처리 없이 이 요청
 * 스레드에서 흘려보낸다. 오래 걸리는 도구 호출과 알림 스트림이 비동기 요청 시간 제한에 끊기지 않게 하려는 것이다.
 */
@RestController
@RequiredArgsConstructor
public class ConnectorRelayController {
    /** 받는 요청 본문의 상한이다. */
    static final int BODY_MAX_BYTES = 1024 * 1024;

    private final ConnectorRelay relay;


    @RequestMapping(path = "/internal/connector-relay/{token}", method = {RequestMethod.POST, RequestMethod.GET, RequestMethod.DELETE})
    public void relay(@PathVariable String token, HttpServletRequest request, HttpServletResponse response) throws IOException {
        byte[] body = null;
        if ("POST".equals(request.getMethod())) {
            body = request.getInputStream().readNBytes(BODY_MAX_BYTES + 1);
            if (body.length > BODY_MAX_BYTES) {
                response.setStatus(413);
                return;
            }
        }
        RelayAnswer answer;
        try {
            answer = relay.handle(new RelayRequest(request.getMethod(), token, request.getHeader("Mcp-Session-Id"),
                request.getHeader("MCP-Protocol-Version"), request.getHeader("Last-Event-ID"), body));
        } catch (InterruptedException ex) {
            Thread.currentThread().interrupt();
            response.setStatus(503);
            return;
        }
        response.setStatus(answer.status());
        response.setHeader("Cache-Control", "no-store");
        if (answer.contentType() != null) {
            response.setContentType(answer.contentType());
        }
        if (answer.sessionId() != null) {
            response.setHeader("Mcp-Session-Id", answer.sessionId());
        }
        if (answer.stream() == null) {
            if (answer.body().length > 0) {
                response.getOutputStream().write(answer.body());
            }
            return;
        }
        try (InputStream in = answer.stream()) {
            OutputStream out = response.getOutputStream();
            byte[] buffer = new byte[8192];
            int read;
            // SSE 는 이벤트마다 바로 내보낸다.
            while ((read = in.read(buffer)) != -1) {
                out.write(buffer, 0, read);
                out.flush();
            }
        }
    }
}
