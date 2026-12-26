package com.bifos.assistant.chat.artifact.infra;

import com.bifos.assistant.shared.error.ExternalHttpResponseException;
import com.bifos.assistant.shared.net.DnsResolver;
import com.bifos.assistant.shared.net.LinkPageParts;
import com.bifos.assistant.shared.net.PinnedResponse;
import com.bifos.assistant.shared.net.PinnedSocketTransport;
import com.bifos.assistant.shared.net.PinnedTransport;
import com.bifos.assistant.shared.net.PreviewSource;
import com.bifos.assistant.shared.net.PublicAddresses;
import com.bifos.assistant.shared.net.PublicUrlReader;
import com.bifos.assistant.shared.net.PublicUrlReader.Opened;
import com.bifos.assistant.shared.net.PublicUrlRejectedException;
import com.bifos.assistant.shared.net.SocketCancellation;
import com.bifos.assistant.chat.artifact.config.LinkImageProperties;
import com.bifos.assistant.chat.artifact.domain.LinkImageRejectedException;
import com.bifos.assistant.chat.artifact.domain.LinkImageRejectedException.Reason;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.net.InetAddress;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.Future;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.SynchronousQueue;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;

/**
 * 사용자가 대화에 보낸 링크의 사진을 받는다(ADR-20261120 / link-image-source).
 *
 * <p>허용 주소 목록은 없다. 대신 공개 주소 읽기({@link PublicUrlReader})가 넘어가는 주소마다 주소 검사, 금지 목록, 이름을 푼 모든 IP 의
 * 공개 판정을 하고 그중 하나에 고정해 연결한다. 웹 페이지면 그 글에 나온 사진 후보를 차례로 받아 보고 처음 받아진 사진을 쓴다. 받은 바이트는 저장하지 않는다.
 *
 * <p>로그에는 호스트와 까닭만 남기고 경로와 쿼리는 남기지 않는다. 사용자가 보낸 주소의 쿼리에 개인 값이 있을 수 있다.
 */
@Component
@Slf4j
public class LinkImageFetcher {
    /** 일반 브라우저 꼴의 고정 글이다. 개인 정보를 넣지 않는다. */
    private static final String USER_AGENT = "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0 Safari/537.36";
    private static final Map<String, String> HEADERS = Map.of(
        "Accept", "image/png, image/jpeg, image/webp, image/gif, text/html;q=0.9",
        "Accept-Encoding", "identity",
        "User-Agent", USER_AGENT);

    private final LinkImageProperties properties;
    private final PublicUrlReader reader;
    /** 스티커 받기와 나눠 쓰지 않는 이 받기 전용 실행기다. 동시 4개를 넘으면 받지 못한 것으로 답한다. */
    private final ThreadPoolExecutor executor = new ThreadPoolExecutor(
        0,
        4,
        30,
        TimeUnit.SECONDS,
        new SynchronousQueue<>(),
        runnable -> {
            Thread thread = new Thread(runnable, "link-image-fetcher");
            thread.setDaemon(true);
            return thread;
        },
        new ThreadPoolExecutor.AbortPolicy());


    @Autowired
    public LinkImageFetcher(LinkImageProperties properties) {
        this(properties, InetAddress::getAllByName, new PinnedSocketTransport());
    }


    public LinkImageFetcher(LinkImageProperties properties, DnsResolver dnsResolver, PinnedTransport transport) {
        this.properties = properties;
        this.reader = new PublicUrlReader(dnsResolver, transport, properties.readerPolicy(false));
        if (properties.blocksEverything()) {
            log.warn("링크 사진 받기의 금지 목록이 비어 있어 모든 링크를 막는다. 운영 설정에 금지 목록을 넣는다");
        } else if (properties.blockedHosts().isEmpty() && properties.blockedCidrs().isEmpty()) {
            log.warn("링크 사진 받기의 금지 목록 없이 받는다. 개발과 테스트에서만 쓴다");
        }
    }


    /**
     * @param link https 로 시작하는 받을 주소
     * @throws LinkImageRejectedException 받지 못했을 때. 까닭은 {@link LinkImageRejectedException#reason()} 이다
     */
    public LinkImage fetch(URI link) {
        return fetch(link, true, properties.totalTimeout());
    }


    /** 이미 읽은 페이지에서 고른 주소를 받는다. 이 주소에서 또 다른 페이지의 대표 사진을 고르지 않는다. */
    public LinkImage fetchDirect(URI link) {
        return fetch(link, false, properties.totalTimeout());
    }


    /** 묶음을 받는 쪽의 남은 시간도 함께 적용한다. */
    public LinkImage fetchDirect(URI link, Duration remaining) {
        Duration timeout = remaining.compareTo(properties.totalTimeout()) < 0 ? remaining : properties.totalTimeout();
        return fetch(link, false, timeout);
    }


    private LinkImage fetch(URI link, boolean readPage, Duration timeout) {
        SocketCancellation cancellation = new SocketCancellation();
        Future<LinkImage> future;
        try {
            future = executor.submit(() -> fetchLink(link, readPage, cancellation));
        } catch (RejectedExecutionException ex) {
            throw reject(Reason.FAILED, "busy", host(link), ex);
        }
        try {
            return future.get(timeout.toNanos(), TimeUnit.NANOSECONDS);
        } catch (InterruptedException ex) {
            Thread.currentThread().interrupt();
            future.cancel(true);
            cancellation.close();
            throw reject(Reason.FAILED, "interrupted", host(link), ex);
        } catch (TimeoutException ex) {
            future.cancel(true);
            cancellation.close();
            throw reject(Reason.FAILED, "timeout", host(link), ex);
        } catch (ExecutionException ex) {
            if (ex.getCause() instanceof LinkImageRejectedException rejected) {
                throw rejected;
            }
            throw reject(Reason.FAILED, "error", host(link), ex.getCause());
        }
    }


    private LinkImage fetchLink(URI link, boolean readPage, SocketCancellation cancellation) throws IOException {
        Redirects redirects = new Redirects();
        Fetched first = follow(link, redirects, cancellation);
        String html;
        try (PinnedResponse response = first.response()) {
            String type = LinkPageParts.mediaType(response.headers().get("content-type"));
            if (LinkPageParts.IMAGE_TYPES.contains(type)) {
                return image(type, null, response, first.uri());
            }
            if (!"text/html".equals(type)) {
                // 사진을 다른 종류로 적어 주는 이미지 서버가 있다. 머리 바이트가 받는 사진 형식일 때만 받는다.
                return image(null, null, response, first.uri());
            }
            if (!readPage) {
                throw reject(Reason.NO_IMAGE, "preview_not_image", first.uri().getHost(), null);
            }
            html = new String(readUpTo(response.body(), properties.maxPageBytes()), StandardCharsets.UTF_8);
        }
        Map<URI, PreviewSource> previews = new LinkedHashMap<>();
        LinkPageParts.previewImages(html).forEach(image -> PublicAddresses.resolve(first.uri(), image.address())
            .ifPresent(uri -> previews.putIfAbsent(uri, image.source())));
        if (previews.isEmpty()) {
            throw reject(Reason.NO_IMAGE, "no_preview", first.uri().getHost(), null);
        }
        return firstImage(previews, first.uri(), redirects, cancellation);
    }


    /** 후보를 차례로 받아 처음 받아진 사진을 돌려준다. 넘기기 횟수를 다 썼거나 제한 시간이 지나면 남은 후보를 보지 않는다. */
    private LinkImage firstImage(Map<URI, PreviewSource> previews, URI page, Redirects redirects, SocketCancellation cancellation) {
        LinkImageRejectedException last = null;
        for (Map.Entry<URI, PreviewSource> entry : previews.entrySet()) {
            URI preview = entry.getKey();
            try {
                return previewImage(preview, entry.getValue(), redirects, cancellation);
            } catch (IOException ex) {
                last = reject(Reason.FAILED, "read", host(preview), ex);
            } catch (LinkImageRejectedException ex) {
                last = ex;
            }
            if (redirects.exceeded || Thread.currentThread().isInterrupted()) {
                throw last;
            }
        }
        throw reject(Reason.NO_IMAGE, "no_usable_preview", page.getHost(), last);
    }


    /** 후보 하나를 받는다. 페이지에서 페이지로는 한 번만 가므로 후보가 다시 페이지면 사진이 아니다. */
    private LinkImage previewImage(URI preview, PreviewSource source, Redirects redirects, SocketCancellation cancellation)
        throws IOException {
        Fetched fetched = follow(preview, redirects, cancellation);
        try (PinnedResponse response = fetched.response()) {
            String type = LinkPageParts.mediaType(response.headers().get("content-type"));
            if ("text/html".equals(type)) {
                throw reject(Reason.NO_IMAGE, "preview_not_image", fetched.uri().getHost(), null);
            }
            return image(LinkPageParts.IMAGE_TYPES.contains(type) ? type : null, source, response, fetched.uri());
        }
    }


    /** 주소 하나를 넘기기를 따라 받는다. 200 응답과 최종 주소를 돌려준다. 넘기기 횟수는 링크 하나의 모든 요청이 함께 센다. */
    private Fetched follow(URI start, Redirects redirects, SocketCancellation cancellation) throws IOException {
        Opened opened;
        // 실패한 요청은 따라간 횟수를 돌려주지 않는다. 연 주소를 세어 그 횟수도 다음 후보에 이어지게 한다.
        int[] visited = {0};
        try {
            opened = reader.open(start, HEADERS, redirects.used, cancellation, uri -> ++visited[0] > 0);
        } catch (PublicUrlRejectedException ex) {
            redirects.used += visited[0] - 1;
            redirects.exceeded = "too_many_redirects".equals(ex.reason());
            // 풀리지 않는 이름과 내부망으로 풀리는 이름을 같은 까닭으로 낸다. 서버 쪽 DNS 의 내부 이름을 알아내지 못하게 한다.
            String detail = "unresolved".equals(ex.reason()) ? "address" : ex.reason();
            boolean blocked = ex.refused() || redirects.exceeded;
            throw reject(blocked ? Reason.BLOCKED : Reason.FAILED, detail, ex.host(), ex.getCause());
        }
        redirects.used = opened.redirects();
        PinnedResponse response = opened.response();
        if (response.status() != 200) {
            response.close();
            throw reject(Reason.FAILED, "status_" + response.status(), opened.uri().getHost(),
                new ExternalHttpResponseException(response.status()));
        }
        if (response.headers().containsKey("content-encoding")) {
            response.close();
            throw reject(Reason.FAILED, "content_encoding", opened.uri().getHost(), null);
        }
        return new Fetched(opened.uri(), response);
    }


    /**
     * 사진 바이트를 상한까지 받고 형식을 확인한다.
     *
     * @param type 응답 머리가 받는 사진 형식으로 적은 종류. 다른 종류로 적었으면 null 이고, 머리 바이트로 형식을 정한다
     * @param source 페이지에서 고른 후보면 그 자리. 링크 자체가 사진이면 null 이다
     */
    private LinkImage image(String type, PreviewSource source, PinnedResponse response, URI uri) throws IOException {
        String length = response.headers().get("content-length");
        if (length != null) {
            long value;
            try {
                value = Long.parseLong(length);
            } catch (NumberFormatException ex) {
                throw reject(Reason.FAILED, "bad_length", uri.getHost(), null);
            }
            if (value > properties.maxImageBytes()) {
                throw reject(Reason.TOO_LARGE, "too_large", uri.getHost(), null);
            }
        }
        byte[] bytes = readUpTo(response.body(), properties.maxImageBytes() + 1);
        if (bytes.length > properties.maxImageBytes()) {
            throw reject(Reason.TOO_LARGE, "too_large", uri.getHost(), null);
        }
        if (type == null) {
            Optional<String> sniffed = LinkPageParts.sniffImageType(bytes);
            if (sniffed.isEmpty()) {
                throw reject(Reason.NO_IMAGE, "not_image", uri.getHost(), null);
            }
            log.info("링크 사진의 형식을 머리 바이트로 정했다 type={} host={}", sniffed.get(), uri.getHost());
            return new LinkImage(sniffed.get(), bytes, source);
        }
        if (!LinkPageParts.matchesImage(type, bytes)) {
            throw reject(Reason.NO_IMAGE, "image_bytes", uri.getHost(), null);
        }
        return new LinkImage(type, bytes, source);
    }


    /** 많아야 {@code limit} 바이트를 읽는다. 넘는 부분은 읽지 않는다. */
    private static byte[] readUpTo(InputStream body, int limit) throws IOException {
        ByteArrayOutputStream output = new ByteArrayOutputStream();
        byte[] buffer = new byte[8192];
        while (output.size() < limit) {
            int read = body.read(buffer, 0, Math.min(buffer.length, limit - output.size()));
            if (read < 0) {
                break;
            }
            output.write(buffer, 0, read);
        }
        return output.toByteArray();
    }


    private static String host(URI uri) {
        return uri == null ? null : uri.getHost();
    }


    private static LinkImageRejectedException reject(Reason reason, String detail, String host, Throwable cause) {
        log.warn("링크 사진을 받지 못했다 reason={} detail={} host={}", reason, detail, host);
        String message = "link image " + reason.name().toLowerCase(Locale.ROOT);
        return cause == null ? new LinkImageRejectedException(reason, message) : new LinkImageRejectedException(reason, message, cause);
    }


    private record Fetched(URI uri, PinnedResponse response) {
    }

    /** 링크 하나의 모든 요청이 함께 쓰는 넘기기 횟수다. */
    private static final class Redirects {
        private int used;
        private boolean exceeded;
    }
}
