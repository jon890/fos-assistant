package com.bifos.assistant.browser.service.infra;

import com.bifos.assistant.browser.domain.BrowserRemoteScreen;
import com.bifos.assistant.browser.service.application.dto.ServiceRequest;
import com.bifos.assistant.browser.service.application.dto.ServiceResponse;
import com.bifos.assistant.browser.service.application.port.BrowserServiceTransport;
import com.bifos.assistant.browser.service.domain.ServiceSignature;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.Optional;
import java.util.function.Consumer;
import tools.jackson.databind.JsonNode;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;

/**
 * 브라우저 망 안의 HTTP 로 서비스를 부른다. TLS 를 쓰지 않고 요청과 응답의 서명으로 지킨다
 * (docs/features/browser/browser-service/design.md 의 「인증」).
 *
 * <p>실패는 종류만 debug 로그에 남긴다. 주소와 머리, 본문은 남기지 않는다.
 */
@Slf4j
@Component
public class HttpBrowserServiceTransport implements BrowserServiceTransport {

    private static final Duration CONNECT_TIMEOUT = Duration.ofSeconds(2);
    /**
     * 응답 본문의 상한이다. 가장 큰 답은 사진(약 2MB 의 base64)이나 문서 한 건(2MB 의 base64)을 담은 JSON 이다. 넘으면 닿지 못한 것으로 본다.
     */
    static final int MAX_BODY_BYTES = 4 * 1024 * 1024;

    private final HttpClient client = HttpClient.newBuilder()
        .version(HttpClient.Version.HTTP_1_1)
        .connectTimeout(CONNECT_TIMEOUT)
        .followRedirects(HttpClient.Redirect.NEVER)
        .build();


    @Override
    public Optional<ServiceResponse> send(ServiceRequest request) {
        HttpRequest.Builder builder = HttpRequest.newBuilder(request.uri())
            .timeout(request.timeout())
            .method(request.method(), request.body().length == 0
                ? HttpRequest.BodyPublishers.noBody()
                : HttpRequest.BodyPublishers.ofByteArray(request.body()));
        request.headers().forEach(builder::header);
        // 요청의 timeout 은 응답 머리까지만 본다. 본문이 멈춰도 끝나도록 머리와 본문을 합쳐 같은 시간 안에 받는다
        CompletableFuture<HttpResponse<byte[]>> pending = client.sendAsync(
            builder.build(), HttpResponse.BodyHandlers.limiting(HttpResponse.BodyHandlers.ofByteArray(), MAX_BODY_BYTES));
        try {
            HttpResponse<byte[]> response = pending.get(request.timeout().toMillis(), TimeUnit.MILLISECONDS);
            return Optional.of(new ServiceResponse(
                response.statusCode(), response.headers().firstValue(ServiceSignature.SIGNATURE).orElse(null), response.body()));
        } catch (ExecutionException | TimeoutException ex) {
            // 본문이 상한을 넘은 것도 여기로 온다
            pending.cancel(true);
            Throwable kind = ex.getCause() != null ? ex.getCause() : ex;
            log.debug("browser service request failed kind={}", kind.getClass().getSimpleName());
            return Optional.empty();
        } catch (InterruptedException ex) {
            pending.cancel(true);
            Thread.currentThread().interrupt();
            return Optional.empty();
        }
    }


    @Override
    public BrowserRemoteScreen.Connection connect(ServiceRequest request, byte[] key, Consumer<JsonNode> receive, Runnable lost) {
        try {
            return new BrowserRemoteScreen.Connected(new ScreenSocket(client, request, key, receive, lost));
        } catch (RuntimeException ex) {
            // 서비스는 거절할 때도 까닭 없이 끊어, 스트림이 없는 이미지와 닿지 못한 것을 가르지 못한다
            Throwable kind = ex.getCause() != null ? ex.getCause() : ex;
            log.debug("browser service stream failed kind={}", kind.getClass().getSimpleName());
            return new BrowserRemoteScreen.Unreachable();
        }
    }
}
