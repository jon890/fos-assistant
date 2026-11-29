package com.bifos.assistant.quality.application;

import static org.assertj.core.api.Assertions.assertThat;

import com.bifos.assistant.quality.application.AnswerQualityJudge.LinkState;
import com.bifos.assistant.shared.net.PinnedResponse;
import com.bifos.assistant.shared.net.PublicUrlReader;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.net.InetAddress;
import java.net.UnknownHostException;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CountDownLatch;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/** 출처 링크 열기가 응답과 거절을 옛 평가의 열림, 닫힘, 확인 못 함으로 나누는지 본다. 넘겨주기마다의 주소 검사는 {@code PublicUrlReaderTest} 가 본다. */
class EvalLinkOpenerTest {

    private final List<String> requested = new ArrayList<>();


    @Test
    @DisplayName("상태로 나누고, 연결 실패와 풀리지 않는 이름은 닫힘, 내부망과 금지 목록과 열 수 없는 주소는 열지 않고 확인 못 함이다")
    void mapsOutcomes() {
        Map<String, LinkState> states = opener(List.of("self.example.org")).open(List.of(
            "https://news.example.com/ok",
            "http://news.example.com/plain",
            "https://news.example.com/missing",
            "https://news.example.com/blocked-bot",
            "https://down.example.com/a",
            "https://gone.example.com/a",
            "https://inside.example.com/a",
            "https://self.example.org/a",
            "https://news.example.com:8443/a",
            "https://news.example.com/ok"));

        assertThat(states).containsExactly(
            Map.entry("https://news.example.com/ok", LinkState.OPEN),
            Map.entry("http://news.example.com/plain", LinkState.OPEN),
            Map.entry("https://news.example.com/missing", LinkState.CLOSED),
            Map.entry("https://news.example.com/blocked-bot", LinkState.UNKNOWN),
            Map.entry("https://down.example.com/a", LinkState.CLOSED),
            Map.entry("https://gone.example.com/a", LinkState.CLOSED),
            Map.entry("https://inside.example.com/a", LinkState.UNKNOWN),
            Map.entry("https://self.example.org/a", LinkState.UNKNOWN),
            Map.entry("https://news.example.com:8443/a", LinkState.UNKNOWN));
        assertThat(requested).containsExactly("news.example.com/ok", "news.example.com/plain", "news.example.com/missing",
            "news.example.com/blocked-bot", "down.example.com/a");
    }


    @Test
    @DisplayName("조각은 보내지 않고 대문자 호스트와 ASCII 밖 경로를 열 수 있는 꼴로 바꾼다")
    void normalizes() {
        assertThat(EvalLinkOpener.normalize("https://WWW.NHS.UK/a#top")).hasToString("https://www.nhs.uk/a");
        assertThat(EvalLinkOpener.normalize("https://ko.example.org/위키?q=가")).hasToString("https://ko.example.org/%EC%9C%84%ED%82%A4?q=%EA%B0%80");
        assertThat(EvalLinkOpener.normalize("/relative")).isNull();
    }


    @Test
    @DisplayName("금지 목록이 비어 모두 막으면 연결하지 않고 확인 못 함이다")
    void blocksEverythingWithoutBlocklist() {
        PublicUrlReader.Policy policy = new PublicUrlReader.Policy(List.of(), List.of(), true, true, 5, Duration.ofSeconds(1), Duration.ofSeconds(1), 4096);
        EvalLinkOpener opener = new EvalLinkOpener(new PublicUrlReader(this::resolve, (address, host, request, cancellation) -> {
            requested.add(host);
            return response(200);
        }, policy));

        assertThat(opener.open("https://news.example.com/ok")).isEqualTo(LinkState.UNKNOWN);
        assertThat(requested).isEmpty();
    }


    @Test
    @DisplayName("이름 풀이에 묶인 링크가 실행기를 모두 채우면 다음 링크는 열지 않고 바로 확인 못 함이다")
    void saturatedExecutorDoesNotBlockCaller() throws Exception {
        CountDownLatch release = new CountDownLatch(1);
        PublicUrlReader.Policy policy = new PublicUrlReader.Policy(List.of(), List.of(), false, true, 5, Duration.ofSeconds(1), Duration.ofSeconds(1), 4096);
        EvalLinkOpener opener = new EvalLinkOpener(new PublicUrlReader(host -> {
            // 실제 이름 풀이처럼 interrupt 에 멈추지 않는다
            while (release.getCount() > 0) {
                try {
                    release.await();
                } catch (InterruptedException ignored) {
                }
            }
            return new InetAddress[] {InetAddress.getByName("93.184.216.34")};
        }, (address, host, request, cancellation) -> response(200), policy), Duration.ofMillis(50));
        try {
            for (int index = 0; index < 8; index++) {
                assertThat(opener.open("https://slow" + index + ".example.com/a")).isEqualTo(LinkState.CLOSED);
            }
            long started = System.nanoTime();
            assertThat(opener.open("https://next.example.com/a")).isEqualTo(LinkState.UNKNOWN);
            assertThat(Duration.ofNanos(System.nanoTime() - started)).isLessThan(Duration.ofSeconds(1));
        } finally {
            release.countDown();
        }
    }


    private EvalLinkOpener opener(List<String> blockedHosts) {
        PublicUrlReader.Policy policy = new PublicUrlReader.Policy(blockedHosts, List.of(), false, true, 5, Duration.ofSeconds(1), Duration.ofSeconds(1), 4096);
        return new EvalLinkOpener(new PublicUrlReader(this::resolve, (address, host, request, cancellation) -> {
            requested.add(host + request.source().getRawPath());
            if (host.startsWith("down.")) {
                throw new IOException("connection refused");
            }
            return switch (request.source().getRawPath()) {
                case "/missing" -> response(404);
                case "/blocked-bot" -> response(403);
                default -> response(200);
            };
        }, policy));
    }


    private static PinnedResponse response(int status) {
        return new PinnedResponse(status, Map.of(), new ByteArrayInputStream(new byte[0]));
    }


    private InetAddress[] resolve(String host) throws Exception {
        return switch (host) {
            case "inside.example.com" -> new InetAddress[] {InetAddress.getByName("192.168.0.5")};
            case "gone.example.com" -> throw new UnknownHostException(host);
            default -> new InetAddress[] {InetAddress.getByName("93.184.216.34")};
        };
    }
}
