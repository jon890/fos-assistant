package com.bifos.assistant.shared.net;

import com.bifos.assistant.shared.net.PublicAddresses.Cidr;
import java.io.IOException;
import java.net.InetAddress;
import java.net.URI;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.function.Predicate;

/**
 * 공개 주소 하나를 넘겨주기(redirect)를 따라 연다(ADR-20261120 / link-image-source).
 *
 * <p>넘어가는 주소마다 주소 검사({@link PublicAddresses#checkUrl}), 금지 목록, 이름을 푼 모든 IP 의 공개 판정을 하고 그중 하나에 고정해 연결한다.
 * 이름 풀이를 바꿔치기해 내부 주소로 가는 것을 막는다. 금지 목록이 비면 운영 서버로 되돌아오는 요청을 막지 못해 연결하지 않는다(닫힌 쪽이 기본).
 */
public final class PublicUrlReader {

    private static final Set<Integer> REDIRECTS = Set.of(301, 302, 303, 307, 308);

    private final DnsResolver dnsResolver;
    private final PinnedTransport transport;
    private final Policy policy;
    private final List<Cidr> blockedCidrs;


    public PublicUrlReader(DnsResolver dnsResolver, PinnedTransport transport, Policy policy) {
        this.dnsResolver = dnsResolver;
        this.transport = transport;
        this.policy = policy;
        this.blockedCidrs = policy.blockedCidrs().stream().map(Cidr::parse).toList();
    }


    /**
     * 넘겨주기를 따라 넘겨주기가 아닌 첫 응답을 돌려준다. 상태는 보지 않는다. 응답은 부르는 쪽이 닫는다.
     *
     * @param redirectsUsed 같은 일에서 앞서 따라간 넘겨주기 수. 상한은 모든 요청이 함께 센다
     * @throws PublicUrlRejectedException 검사에 걸렸거나 연결, 넘겨주기를 따라가지 못했다
     */
    public Opened open(URI start, Map<String, String> headers, int redirectsUsed, SocketCancellation cancellation) throws IOException {
        return open(start, headers, redirectsUsed, cancellation, ignored -> true);
    }


    /** 부르는 기능이 정한 주소 경계를 최초 요청과 넘겨주기마다 이름 풀이 전에 확인한다. */
    public Opened open(URI start, Map<String, String> headers, int redirectsUsed, SocketCancellation cancellation,
        Predicate<URI> allowed) throws IOException {
        URI current = start;
        int redirects = redirectsUsed;
        while (true) {
            if (!allowed.test(current)) {
                throw PublicUrlRejectedException.refused("destination", current == null ? null : current.getHost());
            }
            PinnedResponse response = request(current, headers, cancellation);
            if (!REDIRECTS.contains(response.status())) {
                return new Opened(current, response, redirects);
            }
            String location = response.headers().get("location");
            response.close();
            Optional<URI> next = PublicAddresses.resolve(current, location);
            if (next.isEmpty()) {
                throw PublicUrlRejectedException.failed("bad_location", current.getHost(), null);
            }
            redirects++;
            if (redirects > policy.maxRedirects()) {
                throw PublicUrlRejectedException.failed("too_many_redirects", current.getHost(), null);
            }
            current = next.get();
        }
    }


    private PinnedResponse request(URI uri, Map<String, String> headers, SocketCancellation cancellation) {
        if (policy.blocksEverything()) {
            throw PublicUrlRejectedException.refused("no_blocklist", uri == null ? null : uri.getHost());
        }
        String host = PublicAddresses.checkUrl(uri, policy.allowHttp());
        if (policy.blockedHosts().stream().anyMatch(blocked -> host.equals(blocked) || host.endsWith("." + blocked))) {
            throw PublicUrlRejectedException.refused("blocked_host", host);
        }
        PinnedRequest request = new PinnedRequest(uri, headers, policy.connectTimeout(), policy.readTimeout(), policy.maxHeaderBytes());
        IOException last = null;
        for (InetAddress address : publicAddresses(host)) {
            try {
                return transport.get(address, host, request, cancellation);
            } catch (IOException ex) {
                last = ex;
            }
        }
        throw PublicUrlRejectedException.failed("connect", host, last);
    }


    /** 이름을 풀어 모든 주소가 공개 IP 이고 금지 대역 밖인지 본다. */
    private List<InetAddress> publicAddresses(String host) {
        InetAddress[] resolved;
        try {
            resolved = dnsResolver.resolve(host);
        } catch (Exception ex) {
            throw PublicUrlRejectedException.refused("unresolved", host);
        }
        if (resolved == null || resolved.length == 0) {
            throw PublicUrlRejectedException.refused("unresolved", host);
        }
        List<InetAddress> addresses = new ArrayList<>(resolved.length);
        for (InetAddress address : resolved) {
            if (!PublicAddresses.isPublic(address) || blockedCidrs.stream().anyMatch(cidr -> cidr.contains(address))) {
                throw PublicUrlRejectedException.refused("address", host);
            }
            addresses.add(address);
        }
        return addresses;
    }


    /**
     * 읽기 규칙이다.
     *
     * @param blockedHosts 열지 않을 소문자 DNS 이름. 그 아래 이름도 막는다
     * @param blockedCidrs 열지 않을 IP 대역
     * @param blocksEverything 금지 목록이 비어 모든 주소를 막는가
     * @param allowHttp https 말고 http 도 열지
     */
    public record Policy(
        List<String> blockedHosts,
        List<String> blockedCidrs,
        boolean blocksEverything,
        boolean allowHttp,
        int maxRedirects,
        Duration connectTimeout,
        Duration readTimeout,
        int maxHeaderBytes) {

        public Policy {
            blockedHosts = List.copyOf(blockedHosts);
            blockedCidrs = List.copyOf(blockedCidrs);
        }
    }

    /**
     * 넘겨주기를 따라 받은 응답이다.
     *
     * @param uri 응답을 준 마지막 주소
     * @param redirects 지금까지 따라간 넘겨주기 수({@code redirectsUsed} 포함)
     */
    public record Opened(URI uri, PinnedResponse response, int redirects) {
    }
}
