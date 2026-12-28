package com.bifos.assistant.mcp.browser.application.service;

import com.bifos.assistant.browser.application.BrowserTabControl;
import com.bifos.assistant.browser.application.dto.BrowserWindows;
import com.bifos.assistant.browser.application.dto.ScreenRead;
import com.bifos.assistant.browser.domain.BrowserWindow;
import com.bifos.assistant.browser.domain.PageAddress;
import com.bifos.assistant.mcp.application.dto.McpCaller;
import com.bifos.assistant.mcp.browser.application.dto.SentPaymentLeaving;
import com.bifos.assistant.mcp.payment.application.port.SentPayments;
import com.bifos.assistant.mcp.payment.application.port.SentPayments.SentPayment;
import com.bifos.assistant.mcp.payment.application.port.SentPayments.State;
import com.bifos.assistant.shared.util.Sha256;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.stream.Collectors;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

/**
 * 보낸 결제와 이어진 탭을 안다(docs/features/browser/browser-runtime/design.md 의 「결제를 보낸 뒤의 인증 화면」). 누른 탭, 그 탭이 연 탭, 누가 열었는지
 * 모르는 새 탭, 그 결제에서 본 주소로 간 탭을 묶는다. 화면이 무엇인지는 보지 않는다.
 *
 * <p>연결은 메모리에 두고 주소의 해시만 결제 묶음에 남긴다. 연결을 잃었거나 창을 확인하지 못하면 모두 묶는 쪽으로 기운다.
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class SentPaymentTabs {
    /** 어느 결제의 것인지 모르는 묶인 탭이다. 가장 나중에 보낸 결제의 것으로 본다. */
    private static final Long ANY = 0L;
    private final BrowserTabControl tabs;
    private final SentPayments payments;
    private final Map<Long, Track> tracks = new ConcurrentHashMap<>();


    /** 판단이 주문 내역이나 완료라고 답해 푼 문서다. 문서나 주소가 달라지면 다시 묶인다. */
    private record Released(String document, String address) {
    }

    /** 한 사용자의 브라우저에서 본 창이다. 이 값을 잠그고 쓴다. */
    private static final class Track {
        /** 기억이 남은 결제가 없다고 확인했다. 다음 결제를 보낼 때까지 창과 결제를 다시 묻지 않는다. */
        private boolean idle;
        private String browser;
        private final Map<String, Long> bound = new HashMap<>();
        private final Set<String> ordinary = new HashSet<>();
        private final Map<String, Released> released = new HashMap<>();


        private void forget(String next) {
            browser = next;
            bound.clear();
            ordinary.clear();
            released.clear();
        }


        private void bind(String tab, Long root) {
            ordinary.remove(tab);
            bound.put(tab, root);
        }


        private void free(String tab) {
            bound.remove(tab);
            released.remove(tab);
            ordinary.add(tab);
        }
    }


    private Track track(McpCaller caller) {
        return tracks.computeIfAbsent(caller.user().id(), user -> new Track());
    }


    /** 그 화면의 탭이 묶인 결제다. 묶인 탭이면 그 주소를 기억한다. */
    public Optional<SentPayment> of(McpCaller caller, ScreenRead screen) {
        return of(caller, screen.tabId(), screen.documentUrl(), screen.read().document());
    }


    /** @param document 그 탭의 문서. 모르면 null 이고, 판단으로 푼 화면인지 알 수 없어 묶인 것으로 본다 */
    public Optional<SentPayment> of(McpCaller caller, String tab, String url, String document) {
        Track track = track(caller);
        synchronized (track) {
            List<SentPayment> sent = follow(track, caller);
            if (tab == null || sent.isEmpty()) {
                return Optional.empty();
            }
            String address = address(url);
            matched(sent, address).filter(root -> !track.bound.containsKey(tab)).ifPresent(root -> track.bind(tab, root));
            if (track.ordinary.contains(tab)) {
                return Optional.empty();
            }
            Released released = track.released.get(tab);
            if (released != null && document != null) {
                if (released.equals(new Released(document, address))) {
                    return Optional.empty();
                }
                track.released.remove(tab);
            }
            Optional<SentPayment> held = payment(sent, track.bound.getOrDefault(tab, ANY), address);
            if (document != null) {
                held.ifPresent(payment -> remember(caller, payment, address));
            }
            return held;
        }
    }


    /**
     * 누르기 직전에 누를 탭을 그 결제에 잇고 주소를 적는다. 지금 있는 다른 창은 보통 탭으로 본다. 적지 못하면 예외이고 부르는 쪽은 누르지 않는다.
     */
    public void pressing(McpCaller caller, Long rootId, ScreenRead screen) {
        String address = address(screen.documentUrl());
        if (address.isEmpty()) {
            throw new IllegalStateException("payment tab address unknown");
        }
        Track track = track(caller);
        synchronized (track) {
            List<SentPayment> sent = follow(track, caller);
            BrowserWindows now = tabs.windows(caller.browserKey()).orElseThrow(() -> new IllegalStateException("browser stopped"));
            payments.remember(caller.originExecution(), rootId, now.browser(), address);
            if (sent.isEmpty()) {
                track.forget(now.browser());
                now.windows().forEach(window -> track.ordinary.add(window.id()));
            }
            track.idle = false;
            track.released.remove(screen.tabId());
            track.bind(screen.tabId(), rootId);
        }
    }


    /** 비서가 주소를 열기 전에 창마다 지금 주소를 본다. 창을 확인하지 못했으면 아는 주소가 없어 아무 탭도 풀지 않는다. */
    public SentPaymentLeaving leaving(McpCaller caller) {
        Track track = track(caller);
        synchronized (track) {
            List<SentPayment> sent = follow(track, caller);
            if (sent.isEmpty()) {
                return SentPaymentLeaving.NONE;
            }
            Map<String, String> addresses;
            try {
                addresses = tabs.windows(caller.browserKey()).map(BrowserWindows::windows).orElse(List.of()).stream()
                    .collect(Collectors.toMap(BrowserWindow::id, window -> address(window.url())));
            } catch (RuntimeException ex) {
                log.warn("결제를 보낸 브라우저의 창을 읽지 못했다 kind={}", ex.getClass().getSimpleName());
                addresses = Map.of();
            }
            return new SentPaymentLeaving(addresses);
        }
    }


    /**
     * 비서가 그 탭에 주소를 열었다. 묶인 탭은 다른 주소로 떠났을 때만 풀고, 비서가 새로 연 탭은 보통 탭이다. 같은 주소를 다시 열었거나 그 주소로 되돌아왔거나 앞 주소를 모르면
     * 풀지 않는다. 도착한 주소가 기억한 주소인지는 다음에 볼 때 다시 본다.
     */
    public void opened(McpCaller caller, SentPaymentLeaving before, String tab, String requested, String arrived) {
        if (before.addresses() == null) {
            return;
        }
        Track track = track(caller);
        synchronized (track) {
            String left = before.addresses().get(tab);
            boolean known = track.bound.containsKey(tab) || track.ordinary.contains(tab);
            if (left == null) {
                if (!known && !before.addresses().isEmpty()) {
                    track.free(tab);
                }
                return;
            }
            Long root = track.bound.get(tab);
            if (root == null || left.isEmpty()) {
                return;
            }
            boolean moved = !address(arrived).isEmpty() && !left.equals(address(requested)) && !left.equals(address(arrived));
            Released released = track.released.remove(tab);
            // 판단으로 푼 주소만 적지 않는다. 푼 뒤 다른 주소로 옮겨 간 탭의 주소는 적는다
            if (released == null || !released.address().equals(left)) {
                payment(payments.of(caller.originExecution()), root, left).ifPresent(payment -> remember(caller, payment, left));
            }
            if (moved) {
                track.free(tab);
            }
        }
    }


    /** 비서가 그 탭을 누르려 한다. 화면이 주문 내역이나 완료라고 판단하면 그 문서를 풀고 참을 준다. 판단은 부를 때마다 한 번 한다. */
    public boolean release(McpCaller caller, SentPayment payment, ScreenRead screen) {
        String address = address(screen.documentUrl());
        if (address.isEmpty() || screen.read().document() == null || screen.read().document().isBlank()
            || !payments.settledScreen(caller.originExecution(), payment.rootId(), screen.read())) {
            return false;
        }
        Track track = track(caller);
        synchronized (track) {
            payments.forget(caller.originExecution(), address);
            track.bound.putIfAbsent(screen.tabId(), ANY);
            track.ordinary.remove(screen.tabId());
            track.released.put(screen.tabId(), new Released(screen.read().document(), address));
        }
        return true;
    }


    /** 지금 창을 묶거나 보통 탭으로 가른다. 이 브라우저에서 보낸 결제를 나중 것부터 준다. 없으면 비어 있다. */
    private List<SentPayment> follow(Track track, McpCaller caller) {
        if (track.idle) {
            return List.of();
        }
        List<SentPayment> sent = payments.of(caller.originExecution());
        if (sent.isEmpty()) {
            track.forget(null);
            track.idle = true;
            return List.of();
        }
        Optional<BrowserWindows> found;
        try {
            found = tabs.windows(caller.browserKey());
        } catch (RuntimeException ex) {
            log.warn("결제를 보낸 브라우저의 창을 읽지 못했다 kind={}", ex.getClass().getSimpleName());
            return sent;
        }
        if (found.isEmpty()) {
            return List.of();
        }
        BrowserWindows now = found.get();
        List<SentPayment> here = sent.stream().filter(payment -> payment.browser().equals(now.browser())).toList();
        if (here.isEmpty()) {
            // 브라우저를 다시 켰다. 앞 브라우저의 표시는 다시 나오지 않는다
            track.forget(null);
            track.idle = true;
            return List.of();
        }
        if (!now.browser().equals(track.browser)) {
            // 서버가 다시 떠 연결을 잃었다. 어느 탭이 결제의 것인지 몰라 모두 묶는다
            track.forget(now.browser());
            now.windows().forEach(window -> track.bind(window.id(), ANY));
        }
        Set<String> ids = now.windows().stream().map(BrowserWindow::id).collect(Collectors.toSet());
        classify(track, now.windows(), here);
        track.bound.keySet().retainAll(ids);
        track.ordinary.retainAll(ids);
        track.released.keySet().retainAll(ids);
        now.windows().stream().filter(window -> track.ordinary.contains(window.id()))
            .forEach(window -> matched(here, address(window.url())).ifPresent(root -> track.bind(window.id(), root)));
        return here;
    }


    /** 처음 보는 창은 연 창을 따른다. 연 창을 모르면 묶는다. */
    private static void classify(Track track, List<BrowserWindow> windows, List<SentPayment> sent) {
        List<BrowserWindow> unknown = new ArrayList<>(windows);
        unknown.removeIf(window -> track.bound.containsKey(window.id()) || track.ordinary.contains(window.id()));
        Map<String, String> addresses = windows.stream().collect(Collectors.toMap(BrowserWindow::id, window -> address(window.url())));
        boolean moved = true;
        while (moved) {
            moved = unknown.removeIf(window -> {
                String opener = window.openerTabId();
                Released released = track.released.get(opener);
                if (track.ordinary.contains(opener) || released != null && released.address().equals(addresses.get(opener))) {
                    track.ordinary.add(window.id());
                    return true;
                }
                Long root = track.bound.get(opener);
                if (root != null) {
                    track.bound.put(window.id(), root);
                }
                return root != null;
            });
        }
        unknown.forEach(window -> track.bound.put(window.id(), ANY));
        // 연 창이 확인된 결제의 것이었으면 남은 결제와 이어지지 않는다
        Set<Long> roots = sent.stream().map(SentPayment::rootId).collect(Collectors.toSet());
        track.bound.entrySet().stream().filter(each -> !ANY.equals(each.getValue()) && !roots.contains(each.getValue())).map(Map.Entry::getKey).toList()
            .forEach(track::free);
    }


    /** 그 주소를 기억한 결제다. */
    private static Optional<Long> matched(List<SentPayment> sent, String address) {
        return address.isEmpty() ? Optional.empty() : sent.stream().filter(payment -> payment.addresses().contains(address)).map(SentPayment::rootId).findFirst();
    }


    /** 묶인 탭의 결제다. 결제되지 않은 것을 확인한 결제의 탭이면 비어 있다. 주소를 기억한 결제가 따로 있으면 그것을 따른다. */
    private static Optional<SentPayment> payment(List<SentPayment> sent, Long root, String address) {
        Long owner = matched(sent, address).orElse(root);
        return sent.stream().filter(payment -> payment.state() != State.UNPAID).filter(payment -> ANY.equals(owner) || payment.rootId().equals(owner)).findFirst();
    }


    private void remember(McpCaller caller, SentPayment payment, String address) {
        if (address.isEmpty() || payment.addresses().contains(address)) {
            return;
        }
        try {
            payments.remember(caller.originExecution(), payment.rootId(), payment.browser(), address);
        } catch (RuntimeException ex) {
            // 탭은 메모리에 묶여 있다. 다음에 볼 때 다시 적는다
            log.warn("보낸 결제의 화면을 적지 못했다 rootId={} kind={}", payment.rootId(), ex.getClass().getSimpleName());
        }
    }


    /** 견줄 주소의 해시다. 웹 주소가 아니면 빈 글이다. 빈 화면의 주소를 기억하면 새로 연 창이 모두 걸린다. */
    private static String address(String url) {
        return url == null || !url.strip().matches("(?i)https?://.*") ? "" : Sha256.hex(PageAddress.of(url));
    }
}
