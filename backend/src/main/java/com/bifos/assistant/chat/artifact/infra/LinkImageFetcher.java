package com.bifos.assistant.chat.artifact.infra;

import com.bifos.assistant.shared.net.DnsResolver;
import com.bifos.assistant.shared.net.PinnedRequest;
import com.bifos.assistant.shared.net.PinnedResponse;
import com.bifos.assistant.shared.net.PinnedSocketTransport;
import com.bifos.assistant.shared.net.PinnedTransport;
import com.bifos.assistant.shared.net.SocketCancellation;
import com.bifos.assistant.chat.artifact.config.LinkImageProperties;
import com.bifos.assistant.chat.artifact.domain.ArtifactSourceRejectedException;
import com.bifos.assistant.chat.artifact.domain.LinkImageRejectedException;
import com.bifos.assistant.chat.artifact.domain.LinkImageRejectedException.Reason;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.net.InetAddress;
import java.net.URI;
import java.net.UnknownHostException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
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
 * <p>허용 주소 목록은 없다. 대신 넘어가는 주소마다 주소 검사({@link ArtifactSourceFetcher#checkSource}), 금지 목록, 이름을 푼 모든
 * IP 의 공개 판정({@link ArtifactSourceFetcher#isPublic})을 하고 그중 하나에 고정해 연결한다. 웹 페이지면 대표 사진 meta 를 찾아 한 번 더
 * 받는다. 받은 바이트는 저장하지 않는다.
 *
 * <p>로그에는 호스트와 까닭만 남기고 경로와 쿼리는 남기지 않는다. 사용자가 보낸 주소의 쿼리에 개인 값이 있을 수 있다.
 */
@Component
@Slf4j
public class LinkImageFetcher {
    private static final Set<Integer> REDIRECTS = Set.of(301, 302, 303, 307, 308);
    /** 일반 브라우저 꼴의 고정 글이다. 개인 정보를 넣지 않는다. */
    private static final String USER_AGENT = "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0 Safari/537.36";
    private static final Map<String, String> HEADERS = Map.of(
        "Accept", "image/png, image/jpeg, image/webp, image/gif, text/html;q=0.9",
        "Accept-Encoding", "identity",
        "User-Agent", USER_AGENT);

    private final LinkImageProperties properties;
    private final DnsResolver dnsResolver;
    private final PinnedTransport transport;
    private final List<Cidr> blockedCidrs;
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
        this.dnsResolver = dnsResolver;
        this.transport = transport;
        this.blockedCidrs = properties.blockedCidrs().stream().map(Cidr::parse).toList();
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
        return fetch(link, true);
    }


    /** 이미 읽은 페이지에서 고른 주소를 받는다. 이 주소에서 또 다른 페이지의 대표 사진을 고르지 않는다. */
    public LinkImage fetchDirect(URI link) {
        return fetch(link, false);
    }


    private LinkImage fetch(URI link, boolean readPage) {
        SocketCancellation cancellation = new SocketCancellation();
        Future<LinkImage> future;
        try {
            future = executor.submit(() -> fetchLink(link, readPage, cancellation));
        } catch (RejectedExecutionException ex) {
            throw reject(Reason.FAILED, "busy", host(link), ex);
        }
        try {
            return future.get(properties.totalTimeout().toMillis(), TimeUnit.MILLISECONDS);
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
        int[] redirects = {0};
        Fetched first = follow(link, redirects, cancellation);
        String html;
        try (PinnedResponse response = first.response()) {
            String type = LinkPageParts.mediaType(response.headers().get("content-type"));
            if (LinkPageParts.IMAGE_TYPES.contains(type)) {
                return image(type, response, first.uri());
            }
            if (!"text/html".equals(type)) {
                // 사진을 다른 종류로 적어 주는 이미지 서버가 있다. 머리 바이트가 받는 사진 형식일 때만 받는다.
                return image(null, response, first.uri());
            }
            if (!readPage) {
                throw reject(Reason.NO_IMAGE, "preview_not_image", first.uri().getHost(), null);
            }
            html = new String(readUpTo(response.body(), properties.maxPageBytes()), StandardCharsets.UTF_8);
        }
        Optional<URI> preview = LinkPageParts.previewImage(html).flatMap(text -> LinkPageParts.resolve(first.uri(), text));
        if (preview.isEmpty()) {
            throw reject(Reason.NO_IMAGE, "no_preview", first.uri().getHost(), null);
        }
        // 페이지에서 페이지로는 한 번만 간다. 대표 사진 주소가 다시 페이지면 사진이 없는 것이다.
        Fetched second = follow(preview.get(), redirects, cancellation);
        try (PinnedResponse response = second.response()) {
            String type = LinkPageParts.mediaType(response.headers().get("content-type"));
            if ("text/html".equals(type)) {
                throw reject(Reason.NO_IMAGE, "preview_not_image", second.uri().getHost(), null);
            }
            return image(LinkPageParts.IMAGE_TYPES.contains(type) ? type : null, response, second.uri());
        }
    }


    /** 주소 하나를 넘기기를 따라 받는다. 200 응답과 최종 주소를 돌려준다. 넘기기 횟수는 링크 하나의 모든 요청이 함께 센다. */
    private Fetched follow(URI start, int[] redirects, SocketCancellation cancellation) throws IOException {
        URI current = start;
        while (true) {
            PinnedResponse response = request(current, cancellation);
            if (REDIRECTS.contains(response.status())) {
                String location = response.headers().get("location");
                response.close();
                Optional<URI> next = LinkPageParts.resolve(current, location);
                if (next.isEmpty()) {
                    throw reject(Reason.FAILED, "bad_location", current.getHost(), null);
                }
                redirects[0]++;
                if (redirects[0] > properties.maxRedirects()) {
                    throw reject(Reason.BLOCKED, "too_many_redirects", current.getHost(), null);
                }
                current = next.get();
                continue;
            }
            if (response.status() != 200) {
                response.close();
                throw reject(Reason.FAILED, "status_" + response.status(), current.getHost(), null);
            }
            if (response.headers().containsKey("content-encoding")) {
                response.close();
                throw reject(Reason.FAILED, "content_encoding", current.getHost(), null);
            }
            return new Fetched(current, response);
        }
    }


    private PinnedResponse request(URI uri, SocketCancellation cancellation) {
        if (properties.blocksEverything()) {
            // 금지 목록이 비면 홈서버 자신에게 되돌아오는 요청을 막지 못한다. 열지 않고 막는다(닫힌 쪽이 기본).
            throw reject(Reason.BLOCKED, "no_blocklist", uri == null ? null : uri.getHost(), null);
        }
        String host;
        try {
            host = ArtifactSourceFetcher.checkSource(uri);
        } catch (ArtifactSourceRejectedException ex) {
            throw reject(Reason.BLOCKED, ex.reason(), uri == null ? null : uri.getHost(), null);
        }
        if (isBlockedHost(host)) {
            throw reject(Reason.BLOCKED, "blocked_host", host, null);
        }
        List<InetAddress> addresses = publicAddresses(host);
        PinnedRequest request = new PinnedRequest(
            uri, HEADERS, properties.connectTimeout(), properties.readTimeout(), properties.maxHeaderBytes());
        IOException last = null;
        for (InetAddress address : addresses) {
            try {
                return transport.get(address, host, request, cancellation);
            } catch (IOException ex) {
                last = ex;
            }
        }
        throw reject(Reason.FAILED, "connect", host, last);
    }


    /** 이름을 풀어 모든 주소가 공개 IP 이고 금지 대역 밖인지 본다. 풀리지 않는 것과 막힌 것은 같은 까닭이다. */
    private List<InetAddress> publicAddresses(String host) {
        InetAddress[] resolved;
        try {
            resolved = dnsResolver.resolve(host);
        } catch (Exception ex) {
            // 풀리지 않는 이름과 내부망으로 풀리는 이름을 같은 까닭으로 낸다. 서버 쪽 DNS 의 내부 이름을 알아내지 못하게 한다.
            throw reject(Reason.BLOCKED, "address", host, null);
        }
        if (resolved == null || resolved.length == 0) {
            throw reject(Reason.BLOCKED, "address", host, null);
        }
        List<InetAddress> addresses = new ArrayList<>(resolved.length);
        for (InetAddress address : resolved) {
            if (!ArtifactSourceFetcher.isPublic(address) || blockedCidrs.stream().anyMatch(cidr -> cidr.contains(address))) {
                throw reject(Reason.BLOCKED, "address", host, null);
            }
            addresses.add(address);
        }
        return addresses;
    }


    private boolean isBlockedHost(String host) {
        return properties.blockedHosts().stream().anyMatch(blocked -> host.equals(blocked) || host.endsWith("." + blocked));
    }


    /**
     * 사진 바이트를 상한까지 받고 형식을 확인한다.
     *
     * @param type 응답 머리가 받는 사진 형식으로 적은 종류. 다른 종류로 적었으면 null 이고, 머리 바이트로 형식을 정한다
     */
    private LinkImage image(String type, PinnedResponse response, URI uri) throws IOException {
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
            return new LinkImage(sniffed.get(), bytes);
        }
        if (!LinkPageParts.matchesImage(type, bytes)) {
            throw reject(Reason.NO_IMAGE, "image_bytes", uri.getHost(), null);
        }
        return new LinkImage(type, bytes);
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

    /** 금지 IP 대역 하나다. */
    private record Cidr(byte[] network, int prefix) {

        static Cidr parse(String text) {
            int slash = text.indexOf('/');
            try {
                byte[] network = InetAddress.getByName(text.substring(0, slash)).getAddress();
                int prefix = Integer.parseInt(text.substring(slash + 1));
                if (prefix > network.length * 8) {
                    throw new IllegalStateException("blocked CIDR prefix is too long");
                }
                return new Cidr(network, prefix);
            } catch (UnknownHostException ex) {
                throw new IllegalStateException("blocked CIDR is invalid", ex);
            }
        }


        boolean contains(InetAddress address) {
            byte[] bytes = address.getAddress();
            if (bytes.length != network.length) {
                return false;
            }
            for (int bit = 0; bit < prefix; bit++) {
                int mask = 0x80 >> (bit % 8);
                if ((bytes[bit / 8] & mask) != (network[bit / 8] & mask)) {
                    return false;
                }
            }
            return true;
        }
    }
}
