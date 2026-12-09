package com.bifos.assistant.browser.service.infra;

import com.bifos.assistant.browser.service.application.dto.ServiceRequest;
import com.bifos.assistant.browser.service.application.dto.ServiceResponse;
import com.bifos.assistant.browser.service.application.port.BrowserServiceTransport;
import com.bifos.assistant.browser.service.domain.ServiceSignature;
import java.io.IOException;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.Optional;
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
        try {
            HttpResponse<byte[]> response = client.send(builder.build(), HttpResponse.BodyHandlers.ofByteArray());
            return Optional.of(new ServiceResponse(
                response.statusCode(), response.headers().firstValue(ServiceSignature.SIGNATURE).orElse(null), response.body()));
        } catch (IOException ex) {
            log.debug("browser service request failed kind={}", ex.getClass().getSimpleName());
            return Optional.empty();
        } catch (InterruptedException ex) {
            Thread.currentThread().interrupt();
            return Optional.empty();
        }
    }
}
