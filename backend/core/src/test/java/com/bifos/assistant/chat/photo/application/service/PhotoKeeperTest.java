package com.bifos.assistant.chat.photo.application.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.bifos.assistant.chat.artifact.application.LinkImageService;
import com.bifos.assistant.chat.artifact.config.LinkImageProperties;
import com.bifos.assistant.chat.artifact.infra.LinkImageFetcher;
import com.bifos.assistant.chat.photo.config.AnswerPhotoProperties;
import com.bifos.assistant.shared.error.ApiException;
import com.bifos.assistant.shared.error.ErrorCode;
import com.bifos.assistant.shared.net.PinnedRequest;
import com.bifos.assistant.shared.net.PinnedResponse;
import com.bifos.assistant.shared.net.PinnedSocketTransport;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.net.InetAddress;
import java.net.Socket;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.Callable;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/** 답 사진을 받아 잠시 두는 안전 경계를 바깥 네트워크 없이 본다(docs/features/chat/result-photo/spec.md). */
class PhotoKeeperTest {
    private static final byte[] PNG = {(byte)0x89, 'P', 'N', 'G', '\r', '\n', 0x1a, '\n', 1, 2, 3};
    private static final String PUBLIC = "93.184.216.34";

    private final Map<String, String> dns = new HashMap<>();
    private final Map<String, byte[]> pages = new HashMap<>();
    private final List<String> requested = Collections.synchronizedList(new ArrayList<>());
    private final AtomicInteger running = new AtomicInteger();
    private final AtomicInteger mostRunning = new AtomicInteger();
    private volatile long delayMillis;
    private final MovingClock clock = new MovingClock(Instant.parse("2026-12-16T00:00:00Z"));


    @Test
    @DisplayName("공개 웹 주소의 그림은 받아 두고, 보관 기간 안의 다음 요청은 다시 받지 않고 둔 사진을 준다")
    void keepsPublicPhoto() {
        image("https://img.example.com/a.png", "image/png", PNG);
        PhotoKeeper keeper = keeper(properties(1024));

        assertThat(keeper.read(URI.create("https://img.example.com/a.png")).bytes()).isEqualTo(PNG);
        assertThat(keeper.read(URI.create("https://img.example.com/a.png")).contentType()).isEqualTo("image/png");

        assertThat(requested).containsExactly("img.example.com/a.png");
        assertThat(keeper.keptBytes()).isEqualTo(PNG.length);
    }


    @Test
    @DisplayName("내부망으로 풀리는 주소와 http 주소는 요청을 보내지 않고 받지 못한 사진으로 거절한다")
    void rejectsNonPublicAddress() {
        dns.put("inside.example.com", "10.0.0.5");
        image("https://inside.example.com/a.png", "image/png", PNG);
        image("http://img.example.com/a.png", "image/png", PNG);
        PhotoKeeper keeper = keeper(properties(1024));

        assertUnavailable(keeper, "https://inside.example.com/a.png");
        assertUnavailable(keeper, "http://img.example.com/a.png");
        assertThat(requested).isEmpty();
    }


    @Test
    @DisplayName("그림 형식이 아닌 내용(웹 페이지, 그림이라 적은 글)은 받지 못한 사진으로 거절한다")
    void rejectsNonImage() {
        pages.put("shop.example.com/item", response(Map.of("Content-Type", "text/html"), "<html>상품</html>".getBytes(StandardCharsets.UTF_8)));
        image("https://img.example.com/fake.png", "image/png", "not an image".getBytes(StandardCharsets.UTF_8));
        PhotoKeeper keeper = keeper(properties(1024));

        assertUnavailable(keeper, "https://shop.example.com/item");
        assertUnavailable(keeper, "https://img.example.com/fake.png");
        assertThat(keeper.keptBytes()).isZero();
    }


    @Test
    @DisplayName("한 장 상한을 넘는 사진은 두지 않고 받지 못한 사진으로 거절한다")
    void rejectsTooLargePhoto() {
        image("https://img.example.com/big.png", "image/png", big(2048));
        PhotoKeeper keeper = keeper(properties(1024));

        assertUnavailable(keeper, "https://img.example.com/big.png");
        assertThat(keeper.keptBytes()).isZero();
    }


    @Test
    @DisplayName("그림이 아닌 주소는 실패 기억 기간 동안 다시 받지 않고, 기간이 지나면 다시 받는다")
    void remembersLastingFailureForAWhile() {
        pages.put("img.example.com/later.png", response(Map.of("Content-Type", "text/html"), "<html></html>".getBytes(StandardCharsets.UTF_8)));
        PhotoKeeper keeper = keeper(properties(1024));
        assertUnavailable(keeper, "https://img.example.com/later.png");
        image("https://img.example.com/later.png", "image/png", PNG);

        assertUnavailable(keeper, "https://img.example.com/later.png");
        assertThat(requested).containsExactly("img.example.com/later.png");

        clock.advance(Duration.ofMinutes(10));
        assertThat(keeper.read(URI.create("https://img.example.com/later.png")).bytes()).isEqualTo(PNG);
    }


    @Test
    @DisplayName("쇼핑몰이 답하지 않은 것처럼 열지 못한 주소는 실패로 기억하지 않고 다음 요청이 바로 다시 받는다")
    void retriesTransientFailure() {
        PhotoKeeper keeper = keeper(properties(1024));
        assertUnavailable(keeper, "https://img.example.com/flaky.png");
        image("https://img.example.com/flaky.png", "image/png", PNG);

        assertThat(keeper.read(URI.create("https://img.example.com/flaky.png")).bytes()).isEqualTo(PNG);
        assertThat(requested).containsExactly("img.example.com/flaky.png", "img.example.com/flaky.png");
    }


    @Test
    @DisplayName("같은 사진을 동시에 여러 번 불러도 바깥에서는 한 번만 받는다")
    void fetchesSameAddressOnce() throws Exception {
        image("https://img.example.com/same.png", "image/png", PNG);
        delayMillis = 200;
        PhotoKeeper keeper = keeper(properties(1024));
        ExecutorService pool = Executors.newFixedThreadPool(5);
        try {
            List<Future<byte[]>> results = new ArrayList<>();
            for (int i = 0; i < 5; i++) {
                results.add(pool.submit((Callable<byte[]>)() -> keeper.read(URI.create("https://img.example.com/same.png")).bytes()));
            }
            for (Future<byte[]> result : results) {
                assertThat(result.get()).isEqualTo(PNG);
            }
        } finally {
            pool.shutdownNow();
        }
        assertThat(requested).containsExactly("img.example.com/same.png");
    }


    @Test
    @DisplayName("보관 기간이 지나면 정리가 사진을 지우고 메모리 합계를 줄인다")
    void cleansExpiredPhotos() {
        image("https://img.example.com/a.png", "image/png", PNG);
        PhotoKeeper keeper = keeper(properties(1024));
        keeper.read(URI.create("https://img.example.com/a.png"));

        assertThat(keeper.clean(clock.instant().plus(Duration.ofHours(23)))).isZero();
        assertThat(keeper.clean(clock.instant().plus(Duration.ofHours(24)))).isEqualTo(1);
        assertThat(keeper.keptBytes()).isZero();
    }


    @Test
    @DisplayName("메모리 전체 상한을 넘으면 가장 오래 쓰지 않은 사진부터 지운다")
    void evictsLeastRecentlyUsed() {
        image("https://img.example.com/1.png", "image/png", big(600));
        image("https://img.example.com/2.png", "image/png", big(600));
        image("https://img.example.com/3.png", "image/png", big(600));
        PhotoKeeper keeper = keeper(new AnswerPhotoProperties(Duration.ofDays(7), Duration.ofHours(24), Duration.ofMinutes(10), 1024, 1300L));

        keeper.read(URI.create("https://img.example.com/1.png"));
        keeper.read(URI.create("https://img.example.com/2.png"));
        keeper.read(URI.create("https://img.example.com/1.png"));
        keeper.read(URI.create("https://img.example.com/3.png"));
        requested.clear();

        keeper.read(URI.create("https://img.example.com/1.png"));
        keeper.read(URI.create("https://img.example.com/2.png"));
        assertThat(requested).containsExactly("img.example.com/2.png");
        assertThat(keeper.keptBytes()).isLessThanOrEqualTo(1300L);
    }


    @Test
    @DisplayName("한 카드의 사진을 한꺼번에 불러도 받기 실행기를 넘치게 하지 않고 차례를 기다려 모두 받는다")
    void waitsForTurnInsteadOfFailing() throws Exception {
        for (int i = 0; i < 8; i++) {
            image("https://img.example.com/" + i + ".png", "image/png", PNG);
        }
        delayMillis = 100;
        PhotoKeeper keeper = keeper(properties(1024));
        ExecutorService pool = Executors.newFixedThreadPool(8);
        try {
            List<Future<byte[]>> results = new ArrayList<>();
            for (int i = 0; i < 8; i++) {
                URI link = URI.create("https://img.example.com/" + i + ".png");
                results.add(pool.submit((Callable<byte[]>)() -> keeper.read(link).bytes()));
            }
            for (Future<byte[]> result : results) {
                assertThat(result.get()).isEqualTo(PNG);
            }
        } finally {
            pool.shutdownNow();
        }
        assertThat(mostRunning.get()).isLessThanOrEqualTo(PhotoKeeper.MAX_FETCHES);
    }


    private PhotoKeeper keeper(AnswerPhotoProperties properties) {
        LinkImageProperties link = new LinkImageProperties(Duration.ofSeconds(3), Duration.ofSeconds(5), Duration.ofSeconds(2), 5, 2_097_152, 20_971_520, 65_536, List.of(), List.of(), true);
        LinkImageFetcher fetcher = new LinkImageFetcher(link, this::resolve, (address, host, request, c) -> respond(host, request));
        return new PhotoKeeper(new LinkImageService(fetcher), properties, clock);
    }


    private static AnswerPhotoProperties properties(int maxPhotoBytes) {
        return new AnswerPhotoProperties(Duration.ofDays(7), Duration.ofHours(24), Duration.ofMinutes(10), maxPhotoBytes, 64L * 1024);
    }


    private InetAddress[] resolve(String host) throws Exception {
        return new InetAddress[] {InetAddress.getByName(dns.getOrDefault(host, PUBLIC))};
    }


    private PinnedResponse respond(String host, PinnedRequest request) throws IOException {
        URI source = request.source();
        String key = host + source.getRawPath();
        requested.add(key);
        mostRunning.accumulateAndGet(running.incrementAndGet(), Math::max);
        try {
            Thread.sleep(delayMillis);
        } catch (InterruptedException ex) {
            Thread.currentThread().interrupt();
        } finally {
            running.decrementAndGet();
        }
        byte[] raw = pages.get(key);
        if (raw == null) {
            throw new IOException("connection refused");
        }
        return PinnedSocketTransport.parseAnyStatus(new Socket(), new ByteArrayInputStream(raw), request.maxHeaderBytes());
    }


    private void image(String url, String type, byte[] body) {
        URI uri = URI.create(url);
        pages.put(uri.getHost() + uri.getRawPath(), response(Map.of("Content-Type", type, "Content-Length", String.valueOf(body.length)), body));
    }


    private static byte[] response(Map<String, String> headers, byte[] body) {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        StringBuilder head = new StringBuilder("HTTP/1.1 200 X\r\n");
        headers.forEach((name, value) -> head.append(name).append(": ").append(value).append("\r\n"));
        head.append("\r\n");
        out.writeBytes(head.toString().getBytes(StandardCharsets.ISO_8859_1));
        out.writeBytes(body);
        return out.toByteArray();
    }


    private static byte[] big(int size) {
        byte[] bytes = new byte[size];
        System.arraycopy(PNG, 0, bytes, 0, PNG.length);
        return bytes;
    }


    private static void assertUnavailable(PhotoKeeper keeper, String link) {
        assertThatThrownBy(() -> keeper.read(URI.create(link)))
            .as(link)
            .isInstanceOfSatisfying(ApiException.class, ex -> assertThat(ex.code()).isEqualTo(ErrorCode.ANSWER_PHOTO_UNAVAILABLE));
    }


    private static final class MovingClock extends Clock {
        private Instant now;


        MovingClock(Instant now) {
            this.now = now;
        }


        void advance(Duration duration) {
            now = now.plus(duration);
        }


        @Override
        public ZoneId getZone() {
            return ZoneOffset.UTC;
        }


        @Override
        public Clock withZone(ZoneId zone) {
            return this;
        }


        @Override
        public Instant instant() {
            return now;
        }
    }
}
