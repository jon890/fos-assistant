package com.bifos.assistant.shared.net;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.io.ByteArrayInputStream;
import java.net.InetAddress;
import java.net.URI;
import java.net.UnknownHostException;
import java.time.Duration;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/** 공개 주소 읽기가 넘겨주기마다 주소를 다시 보고, http 는 허락했을 때만 여는지 본다. 링크 사진 받기의 경우는 {@code LinkImageFetcherTest} 가 본다. */
class PublicUrlReaderTest {

    private final Map<String, String> locations = new HashMap<>();
    private final List<String> requested = new ArrayList<>();


    @Test
    @DisplayName("http 는 허락했을 때만 열고, 허락하지 않으면 연결하지 않고 scheme 까닭으로 거절한다")
    void opensHttpOnlyWhenAllowed() throws Exception {
        try (PinnedResponse response = reader(true).open(URI.create("http://news.example.com/a"), Map.of(), 0, new SocketCancellation()).response()) {
            assertThat(response.status()).isEqualTo(200);
        }
        assertThatThrownBy(() -> reader(false).open(URI.create("http://news.example.com/a"), Map.of(), 0, new SocketCancellation()))
            .isInstanceOfSatisfying(PublicUrlRejectedException.class, ex -> assertThat(ex.reason()).isEqualTo("scheme"));
        assertThat(requested).containsExactly("news.example.com/a");
    }


    @Test
    @DisplayName("넘겨주기 끝이 내부망이면 연결하지 않고, 풀리지 않는 이름은 unresolved 로 거절한다")
    void rechecksEveryRedirect() throws Exception {
        locations.put("/in", "https://inside.example.com/a");
        locations.put("/gone", "https://gone.example.com/a");

        assertThatThrownBy(() -> reader(true).open(URI.create("https://news.example.com/in"), Map.of(), 0, new SocketCancellation()))
            .isInstanceOfSatisfying(PublicUrlRejectedException.class, ex -> assertThat(List.of(ex.reason(), ex.refused())).containsExactly("address", true));
        assertThatThrownBy(() -> reader(true).open(URI.create("https://news.example.com/gone"), Map.of(), 0, new SocketCancellation()))
            .isInstanceOfSatisfying(PublicUrlRejectedException.class, ex -> assertThat(ex.reason()).isEqualTo("unresolved"));
        assertThat(requested).containsExactly("news.example.com/in", "news.example.com/gone");
    }


    @Test
    @DisplayName("넘겨주기 수는 앞서 쓴 수와 함께 세고 상한을 넘으면 실패다")
    void countsRedirectsWithEarlierOnes() throws Exception {
        locations.put("/r", "/ok");

        PublicUrlReader.Opened opened = reader(true).open(URI.create("https://news.example.com/r"), Map.of(), 1, new SocketCancellation());
        opened.response().close();
        assertThat(opened.redirects()).isEqualTo(2);
        assertThat(opened.uri()).hasToString("https://news.example.com/ok");
        assertThatThrownBy(() -> reader(true).open(URI.create("https://news.example.com/r"), Map.of(), 2, new SocketCancellation()))
            .isInstanceOfSatisfying(PublicUrlRejectedException.class, ex -> assertThat(List.of(ex.reason(), ex.refused())).containsExactly("too_many_redirects", false));
    }


    private PublicUrlReader reader(boolean allowHttp) {
        PublicUrlReader.Policy policy = new PublicUrlReader.Policy(List.of("self.example.org"), List.of(), false, allowHttp, 2,
            Duration.ofSeconds(1), Duration.ofSeconds(1), 4096);
        return new PublicUrlReader(this::resolve, (address, host, request, cancellation) -> {
            requested.add(host + request.source().getRawPath());
            String location = locations.get(request.source().getRawPath());
            int status = location == null ? 200 : 302;
            Map<String, String> headers = location == null ? Map.of() : Map.of("location", location);
            return new PinnedResponse(status, headers, new ByteArrayInputStream(new byte[0]));
        }, policy);
    }


    private InetAddress[] resolve(String host) throws Exception {
        return switch (host) {
            case "inside.example.com" -> new InetAddress[] {InetAddress.getByName("10.0.0.5")};
            case "gone.example.com" -> throw new UnknownHostException(host);
            default -> new InetAddress[] {InetAddress.getByName("93.184.216.34")};
        };
    }
}
