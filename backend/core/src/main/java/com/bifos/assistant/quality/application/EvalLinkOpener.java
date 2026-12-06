package com.bifos.assistant.quality.application;

import com.bifos.assistant.chat.artifact.config.LinkImageProperties;
import com.bifos.assistant.quality.application.AnswerQualityJudge.LinkState;
import com.bifos.assistant.shared.net.PinnedResponse;
import com.bifos.assistant.shared.net.PinnedSocketTransport;
import com.bifos.assistant.shared.net.PublicAddresses;
import com.bifos.assistant.shared.net.PublicUrlReader;
import com.bifos.assistant.shared.net.PublicUrlRejectedException;
import com.bifos.assistant.shared.net.SocketCancellation;
import java.io.IOException;
import java.net.InetAddress;
import java.net.URI;
import java.net.URISyntaxException;
import java.time.Duration;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;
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
 * 답변 품질 문항의 출처 링크를 열어 본다(docs/features/admin/agent-quality/design.md 의 「판정」). GET 으로 열고 본문은 읽지 않는다.
 *
 * <p>공개 주소 읽기({@link PublicUrlReader})로 연다. 이름을 푼 IP 가 공개 IP 일 때만 그 IP 에 고정해 연결하고 넘겨주기마다 다시 본다. 금지 목록은 링크 사진
 * 받기와 같은 값이다. 홈서버 자신에게 되돌아오는 요청을 막는다. 검사에 걸려 열지 않은 주소는 「확인 못 함」 이고, 연결 실패와 시간 초과는 옛 평가처럼 닫힘이다.
 *
 * <p>로그에는 호스트와 까닭만 남긴다.
 */
@Slf4j
@Component
class EvalLinkOpener {

    /** 링크 하나의 상한이다. 옛 평가({@code answer/run.ts})와 같다. */
    static final Duration LINK_TIMEOUT = Duration.ofSeconds(15);
    private static final Map<String, String> HEADERS = Map.of(
        "User-Agent", "Mozilla/5.0 (answer-quality-eval)",
        "Accept", "text/html,*/*",
        "Accept-Encoding", "identity");

    private final PublicUrlReader reader;
    private final Duration linkTimeout;
    /**
     * 링크를 하나씩 연다. 앞 링크를 끝낸 스레드가 다음 일을 받기 전에 새 링크가 오면 스레드를 하나 더 만든다. 그래서 상한을 넉넉히 둔다. 이름 풀이에 묶여
     * 끝나지 않는 스레드가 상한까지 쌓이면 열지 않고 「확인 못 함」 이다. 부르는 스레드가 직접 열면 링크 하나의 상한이 사라져 평가가 끝나지 않을 수 있다.
     */
    private final ThreadPoolExecutor executor = new ThreadPoolExecutor(0, 8, 30, TimeUnit.SECONDS, new SynchronousQueue<>(), runnable -> {
        Thread thread = new Thread(runnable, "eval-link-opener");
        thread.setDaemon(true);
        return thread;
    }, new ThreadPoolExecutor.AbortPolicy());


    @Autowired
    EvalLinkOpener(LinkImageProperties properties) {
        this(new PublicUrlReader(InetAddress::getAllByName, new PinnedSocketTransport(), properties.readerPolicy(true)));
    }


    EvalLinkOpener(PublicUrlReader reader) {
        this(reader, LINK_TIMEOUT);
    }


    /** 링크 하나의 상한을 줄이는 테스트용 생성자다. */
    EvalLinkOpener(PublicUrlReader reader, Duration linkTimeout) {
        this.reader = reader;
        this.linkTimeout = linkTimeout;
    }


    /** 주소마다 열어 본 결과다. 같은 주소는 한 번만 연다. */
    Map<String, LinkState> open(Collection<String> urls) {
        Map<String, LinkState> states = new LinkedHashMap<>();
        for (String url : urls) {
            states.computeIfAbsent(url, this::open);
        }
        return states;
    }


    LinkState open(String url) {
        URI uri = normalize(url);
        if (uri == null) {
            return LinkState.UNKNOWN;
        }
        SocketCancellation cancellation = new SocketCancellation();
        Future<LinkState> future;
        try {
            future = executor.submit(() -> request(uri, cancellation));
        } catch (RejectedExecutionException ex) {
            log.warn("평가의 출처 링크를 열지 못했다 reason=busy host={}", uri.getHost());
            return LinkState.UNKNOWN;
        }
        try {
            return future.get(linkTimeout.toMillis(), TimeUnit.MILLISECONDS);
        } catch (InterruptedException ex) {
            Thread.currentThread().interrupt();
            future.cancel(true);
            cancellation.close();
            return LinkState.UNKNOWN;
        } catch (TimeoutException ex) {
            future.cancel(true);
            cancellation.close();
            return LinkState.CLOSED;
        } catch (ExecutionException ex) {
            return LinkState.CLOSED;
        }
    }


    private LinkState request(URI uri, SocketCancellation cancellation) {
        try (PinnedResponse response = reader.open(uri, HEADERS, 0, cancellation).response()) {
            return AnswerQualityJudge.linkState(response.status());
        } catch (PublicUrlRejectedException ex) {
            // 검사에 걸려 열지 않은 주소는 열렸는지 모른다. 풀리지 않는 이름은 옛 평가처럼 닫힘이다.
            boolean unknown = ex.refused() && !"unresolved".equals(ex.reason());
            if (unknown) {
                log.info("평가의 출처 링크를 열지 않았다 reason={} host={}", ex.reason(), ex.host());
            }
            return unknown ? LinkState.UNKNOWN : LinkState.CLOSED;
        } catch (IOException ex) {
            return LinkState.CLOSED;
        }
    }


    /**
     * 열 주소로 바꾼다. 조각({@code #...})은 브라우저처럼 보내지 않고, ASCII 밖 문자는 퍼센트 인코딩하며, scheme 과 호스트는 소문자로 둔다. 바꾸지 못하면 null 이다.
     */
    static URI normalize(String url) {
        int hash = url.indexOf('#');
        String text = hash >= 0 ? url.substring(0, hash) : url;
        try {
            URI parsed = new URI(PublicAddresses.asciiEncoded(text));
            if (parsed.getScheme() == null || parsed.getRawAuthority() == null) {
                return null;
            }
            String path = parsed.getRawPath() == null ? "" : parsed.getRawPath();
            String query = parsed.getRawQuery() == null ? "" : "?" + parsed.getRawQuery();
            return new URI(parsed.getScheme().toLowerCase(Locale.ROOT) + "://" + parsed.getRawAuthority().toLowerCase(Locale.ROOT) + path + query);
        } catch (URISyntaxException ex) {
            return null;
        }
    }
}
