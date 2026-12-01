package com.bifos.assistant.usage.pricing.infra;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.sun.net.httpserver.HttpServer;
import java.io.IOException;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.net.URI;
import java.net.http.HttpClient;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * 가격표를 받아 홈서버 스크립트와 같은 기준으로 검사하는지 본다. 바깥 네트워크 없이 이 JVM 안의 HTTP 서버에서 받는다.
 */
class ModelsDevCatalogDownloaderTest {

    private HttpServer server;


    @AfterEach
    void tearDown() {
        if (server != null) {
            server.stop(0);
        }
    }


    @Test
    @DisplayName("검사를 통과한 가격표는 받은 그대로 돌려준다")
    void returnsBodyThatPassesValidation() throws Exception {
        String catalog = catalog(ModelsDevCatalogDownloader.MIN_PROVIDERS, ModelsDevCatalogDownloader.MIN_OPENAI_PRICED_MODELS);

        byte[] body = downloaderAnswering(200, catalog).download(source());

        assertThat(new String(body, StandardCharsets.UTF_8)).isEqualTo(catalog);
    }


    @Test
    @DisplayName("provider 가 하한보다 적으면 거절한다")
    void rejectsTooFewProviders() {
        String catalog = catalog(ModelsDevCatalogDownloader.MIN_PROVIDERS - 1, ModelsDevCatalogDownloader.MIN_OPENAI_PRICED_MODELS);

        assertThatThrownBy(() -> downloaderAnswering(200, catalog).download(source()))
            .isInstanceOf(IOException.class)
            .hasMessageContaining("too few providers");
    }


    @Test
    @DisplayName("입력과 출력 단가가 있는 openai 모델이 하한보다 적으면 거절한다")
    void rejectsTooFewPricedOpenAiModels() {
        String catalog = catalog(ModelsDevCatalogDownloader.MIN_PROVIDERS, ModelsDevCatalogDownloader.MIN_OPENAI_PRICED_MODELS - 1);

        assertThatThrownBy(() -> downloaderAnswering(200, catalog).download(source()))
            .isInstanceOf(IOException.class)
            .hasMessageContaining("too few priced openai models");
    }


    @Test
    @DisplayName("JSON 이 아니거나 최상위가 객체가 아니거나 성공이 아닌 상태면 거절한다")
    void rejectsBrokenBodyAndFailedStatus() {
        String valid = catalog(ModelsDevCatalogDownloader.MIN_PROVIDERS, ModelsDevCatalogDownloader.MIN_OPENAI_PRICED_MODELS);

        assertThatThrownBy(() -> downloaderAnswering(200, "{ 받다가 끊긴").download(source()))
            .isInstanceOf(IOException.class)
            .hasMessageContaining("not JSON");
        server.stop(0);
        assertThatThrownBy(() -> downloaderAnswering(200, "[]").download(source()))
            .isInstanceOf(IOException.class)
            .hasMessageContaining("not an object");
        server.stop(0);
        assertThatThrownBy(() -> downloaderAnswering(503, valid).download(source()))
            .isInstanceOf(IOException.class)
            .hasMessageContaining("status 503");
    }


    @Test
    @DisplayName("본문을 다 받기 전에 상한 시간이 지나면 거절한다")
    void rejectsSlowDownload() throws IOException {
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/api.json", exchange -> {
            exchange.sendResponseHeaders(200, 0);
            try (OutputStream out = exchange.getResponseBody()) {
                out.write('{');
                out.flush();
                Thread.sleep(2_000);
            } catch (InterruptedException ex) {
                Thread.currentThread().interrupt();
            } catch (IOException ignored) {
                // 받는 쪽이 끊고 나간다.
            }
        });
        server.start();
        ModelsDevCatalogDownloader downloader = new ModelsDevCatalogDownloader(HttpClient.newHttpClient(), Duration.ofMillis(200), ModelsDevCatalogDownloader.MAX_BYTES);

        assertThatThrownBy(() -> downloader.download(source()))
            .isInstanceOf(IOException.class)
            .hasMessageContaining("timed out");
    }


    @Test
    @DisplayName("길이를 알리지 않는 응답도 받으면서 상한을 넘는 순간 끊는다")
    void stopsReadingAsSoonAsUnannouncedBodyExceedsLimit() throws IOException {
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/api.json", exchange -> {
            // 길이 0 은 chunked 로 보낸다는 뜻이라 Content-Length 머리가 없다.
            exchange.sendResponseHeaders(200, 0);
            try (OutputStream out = exchange.getResponseBody()) {
                out.write(new byte[4_096]);
                out.flush();
                Thread.sleep(5_000);
                out.write('}');
            } catch (InterruptedException ex) {
                Thread.currentThread().interrupt();
            } catch (IOException ignored) {
                // 받는 쪽이 상한을 넘겨 끊고 나간다.
            }
        });
        server.start();
        ModelsDevCatalogDownloader downloader = new ModelsDevCatalogDownloader(HttpClient.newHttpClient(), Duration.ofSeconds(30), 1_024);

        long started = System.nanoTime();
        assertThatThrownBy(() -> downloader.download(source()))
            .isInstanceOf(IOException.class)
            .hasMessageContaining("larger than");
        assertThat(Duration.ofNanos(System.nanoTime() - started))
            .as("서버가 본문을 다 보내기 전에 끊는다")
            .isLessThan(Duration.ofSeconds(3));
    }


    private ModelsDevCatalogDownloader downloaderAnswering(int status, String body) throws IOException {
        byte[] bytes = body.getBytes(StandardCharsets.UTF_8);
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/api.json", exchange -> {
            exchange.sendResponseHeaders(status, bytes.length);
            try (OutputStream out = exchange.getResponseBody()) {
                out.write(bytes);
            }
        });
        server.start();
        return new ModelsDevCatalogDownloader(HttpClient.newHttpClient(), Duration.ofSeconds(5), ModelsDevCatalogDownloader.MAX_BYTES);
    }


    private URI source() {
        return URI.create("http://127.0.0.1:" + server.getAddress().getPort() + "/api.json");
    }


    /** provider 를 {@code providers} 개 두고 그 가운데 {@code openai} 에 단가가 있는 모델을 {@code pricedOpenAi} 개 둔다. */
    static String catalog(int providers, int pricedOpenAi) {
        StringBuilder json = new StringBuilder("{\"openai\":{\"models\":{");
        for (int i = 0; i < pricedOpenAi; i++) {
            json.append("\"gpt-").append(i).append("\":{\"cost\":{\"input\":1.25,\"output\":10}},");
        }
        json.append("\"no-price\":{\"cost\":{\"input\":1}}}}");
        for (int i = 1; i < providers; i++) {
            json.append(",\"provider-").append(i).append("\":{\"models\":{}}");
        }
        return json.append('}').toString();
    }
}
