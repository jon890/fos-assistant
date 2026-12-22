package com.bifos.assistant.usage.pricing.infra;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.ByteBuffer;
import java.time.Duration;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionStage;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.Flow;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * models.dev 가격표를 받아 써도 되는 모양인지 검사한다(ADR-20261201 / pricing-sync).
 *
 * <p>받기나 검사가 하나라도 실패하면 {@link IOException} 을 던진다. 부르는 쪽은 그때 기존 파일을 그대로 둔다. 검사 기준은 기존 운영
 * 스크립트가 쓰던 것과 같다. 최상위가 객체이고 provider 가 {@link #MIN_PROVIDERS} 개 이상이며, {@code openai} 의 모델 가운데 입력과
 * 출력 단가가 모두 숫자인 것이 {@link #MIN_OPENAI_PRICED_MODELS} 개 이상이어야 한다. 원천이 잠시 빈 목록이나 일부만 내려 줄 때
 * 멀쩡한 가격표를 덮지 않게 하려는 것이다.
 */
@Component
public class ModelsDevCatalogDownloader {

    static final int MIN_PROVIDERS = 100;
    static final int MIN_OPENAI_PRICED_MODELS = 25;
    /** 2026-12 의 크기는 7MB 정도다. 이보다 크면 잘못된 응답으로 본다. */
    static final long MAX_BYTES = 50L * 1024 * 1024;

    private static final Duration CONNECT_TIMEOUT = Duration.ofSeconds(10);
    /** 응답 머리와 본문을 모두 받는 상한이다. */
    private static final Duration DOWNLOAD_TIMEOUT = Duration.ofSeconds(120);
    private static final JsonMapper JSON = JsonMapper.builder().build();

    private final HttpClient http;
    private final Duration downloadTimeout;
    private final long maxBytes;


    @Autowired
    public ModelsDevCatalogDownloader() {
        this(HttpClient.newBuilder()
            .connectTimeout(CONNECT_TIMEOUT)
            // https 에서 http 로 내려가는 이동은 따르지 않는다.
            .followRedirects(HttpClient.Redirect.NORMAL)
            .build(), DOWNLOAD_TIMEOUT, MAX_BYTES);
    }


    ModelsDevCatalogDownloader(HttpClient http, Duration downloadTimeout, long maxBytes) {
        this.http = http;
        this.downloadTimeout = downloadTimeout;
        this.maxBytes = maxBytes;
    }


    /**
     * 가격표를 받아 검사를 통과한 본문을 돌려준다.
     *
     * @throws IOException 받지 못했거나 검사에 실패했다
     * @throws InterruptedException 받는 중에 스레드가 끊겼다
     */
    public byte[] download(URI source) throws IOException, InterruptedException {
        HttpRequest request = HttpRequest.newBuilder(source)
            .timeout(downloadTimeout)
            .header("Accept", "application/json")
            .GET()
            .build();
        HttpResponse<byte[]> response = await(http.sendAsync(request, this::limitedBody));
        if (response.statusCode() / 100 != 2) {
            throw new IOException("pricing source answered status " + response.statusCode());
        }
        byte[] body = response.body();
        if (body == null || body.length > maxBytes) {
            throw new IOException("pricing catalog is larger than " + maxBytes + " bytes");
        }
        validate(body);
        return body;
    }


    /** 본문까지 다 받는 시간을 {@link #downloadTimeout} 으로 묶는다. 요청의 timeout 은 응답 머리까지만 센다. */
    private HttpResponse<byte[]> await(CompletableFuture<HttpResponse<byte[]>> pending) throws IOException, InterruptedException {
        try {
            return pending.get(downloadTimeout.toMillis(), TimeUnit.MILLISECONDS);
        } catch (TimeoutException ex) {
            pending.cancel(true);
            throw new IOException("pricing download timed out after " + downloadTimeout, ex);
        } catch (InterruptedException ex) {
            pending.cancel(true);
            throw ex;
        } catch (ExecutionException ex) {
            if (ex.getCause() instanceof IOException failure) {
                throw failure;
            }
            throw new IOException("pricing download failed", ex.getCause());
        }
    }


    /** 길이를 미리 알리는 응답이 상한을 넘으면 본문을 받지 않는다. 알리지 않는 응답은 받으면서 세다가 상한을 넘으면 끊는다. */
    private HttpResponse.BodySubscriber<byte[]> limitedBody(HttpResponse.ResponseInfo info) {
        if (info.headers().firstValueAsLong("Content-Length").orElse(-1L) > maxBytes) {
            return HttpResponse.BodySubscribers.replacing(null);
        }
        return new LimitedBody(maxBytes);
    }


    /** 받은 바이트를 세어 상한을 넘는 순간 구독을 끊고 실패로 끝낸다. */
    private static final class LimitedBody implements HttpResponse.BodySubscriber<byte[]> {

        private final long maxBytes;
        private final CompletableFuture<byte[]> result = new CompletableFuture<>();
        private final ByteArrayOutputStream received = new ByteArrayOutputStream();
        private Flow.Subscription subscription;


        LimitedBody(long maxBytes) {
            this.maxBytes = maxBytes;
        }


        @Override
        public CompletionStage<byte[]> getBody() {
            return result;
        }


        @Override
        public void onSubscribe(Flow.Subscription subscription) {
            this.subscription = subscription;
            subscription.request(Long.MAX_VALUE);
        }


        @Override
        public void onNext(List<ByteBuffer> items) {
            if (result.isDone()) {
                return;
            }
            for (ByteBuffer item : items) {
                if (received.size() + (long)item.remaining() > maxBytes) {
                    subscription.cancel();
                    result.completeExceptionally(new IOException("pricing catalog is larger than " + maxBytes + " bytes"));
                    return;
                }
                byte[] chunk = new byte[item.remaining()];
                item.get(chunk);
                received.write(chunk, 0, chunk.length);
            }
        }


        @Override
        public void onError(Throwable failure) {
            result.completeExceptionally(failure);
        }


        @Override
        public void onComplete() {
            result.complete(received.toByteArray());
        }
    }


    static void validate(byte[] body) throws IOException {
        JsonNode root;
        try {
            root = JSON.readTree(body);
        } catch (JacksonException ex) {
            throw new IOException("pricing catalog is not JSON", ex);
        }
        if (root == null || !root.isObject()) {
            throw new IOException("pricing catalog root is not an object");
        }
        if (root.size() < MIN_PROVIDERS) {
            throw new IOException("pricing catalog has too few providers: " + root.size() + " < " + MIN_PROVIDERS);
        }
        JsonNode openai = root.path("openai");
        JsonNode models = openai.path("models");
        if (!openai.isObject() || !models.isObject() || models.isEmpty()) {
            throw new IOException("pricing catalog has no openai models");
        }
        int priced = 0;
        for (JsonNode model : models) {
            JsonNode cost = model.path("cost");
            if (cost.path("input").isNumber() && cost.path("output").isNumber()) {
                priced++;
            }
        }
        if (priced < MIN_OPENAI_PRICED_MODELS) {
            throw new IOException(
                "pricing catalog has too few priced openai models: " + priced + " < " + MIN_OPENAI_PRICED_MODELS);
        }
    }
}
