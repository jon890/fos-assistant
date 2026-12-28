package com.bifos.assistant.connector.payment.application.support;

import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;
import org.springframework.stereotype.Component;

/**
 * 비서가 사람에게 넘겼던 결제 화면을 떠나 그 탭에 다른 주소를 열었는지 기억한다. 화면이 하나뿐이라 주문 내역도 넘긴 탭에서 열리므로, 넘긴 화면의 내용과 비서가 연 화면을 이 기록으로
 * 가린다. 메모리에만 두어 서버가 다시 뜨면 잊고, 그동안은 넘긴 화면으로 보아 지킨다.
 */
@Component
public class PaymentLeftScreens {
    private final Map<Long, Screen> screens = new ConcurrentHashMap<>();


    /**
     * @param sheet 처음 떠날 때 본 넘긴 화면의 주소. 그때 읽지 못했으면 null
     * @param handed 떠나기 전 넘긴 화면의 주소. 모르면 null
     * @param opened 비서가 넘긴 화면을 떠나 마지막으로 연 주소. 없으면 null
     * @param left 넘긴 화면을 떠나 비서가 연 화면에 있는가
     */
    private record Screen(String sheet, String handed, String opened, boolean left) {
    }


    /**
     * 비서가 넘긴 탭에 주소를 열었다.
     *
     * @param before 열기 전 그 탭의 주소. 모르면 null
     * @param fresh 주문서를 새로 준비하는 중인가. 그때는 넘긴 화면과 같은 주소를 열어도 새 주문서다
     */
    public void opened(Long handoffId, String before, String requested, String arrived, boolean fresh) {
        screens.compute(handoffId, (id, known) -> {
            String handed = known != null && known.handed() != null ? known.handed() : before == null || before.isBlank() ? null : before;
            boolean returned = handed == null || same(handed, requested, arrived);
            // 사람이 다시 열어 옮겨 둔 화면을 그대로 다시 연 것은 떠난 것이 아니다. 비서가 앞서 연 화면이면 떠난 것이다
            boolean stayed = before != null && same(before, requested, arrived) && (known == null || known.opened() == null || !same(known.opened(), before));
            // 앞 주소를 모르면 어느 화면을 떠났는지 알 수 없어, 이미 떠나 있던 때만 그대로 둔다
            boolean unknown = before == null && (known == null || !known.left());
            boolean left = fresh || !returned && !stayed && !unknown;
            // 떠나지 못한 주소를 비서가 연 화면으로 적으면 같은 주소를 두 번 열어 풀 수 있다
            String opened = left ? arrived : known == null ? null : known.opened();
            return new Screen(known == null ? handed : known.sheet(), handed, opened, left);
        });
    }


    /** 사람이 그 카드의 화면을 다시 열었다. 거기서 결제할 수 있으므로 비서가 주소를 다시 열기 전까지 사람의 화면으로 본다. */
    public void viewed(Long handoffId) {
        screens.computeIfPresent(handoffId, (id, known) -> new Screen(known.sheet(), known.handed(), known.opened(), false));
    }


    public boolean left(Long handoffId) {
        Screen screen = screens.get(handoffId);
        return screen != null && screen.left();
    }


    /** 넘긴 화면을 처음 떠날 때 그 탭의 주소다. 그때 읽지 못했으면 빈 값이다. 비서가 받는 글에만 쓰고 로그에는 남기지 않는다. */
    public Optional<String> handedAddress(Long handoffId) {
        return Optional.ofNullable(screens.get(handoffId)).map(Screen::sheet);
    }


    private static boolean same(String page, String... addresses) {
        for (String address : addresses) {
            if (address != null && page(page).equals(page(address))) {
                return true;
            }
        }
        return false;
    }


    /** 문서 안의 위치({@code #})와 끝의 {@code /} 만 다르면 같은 주소다. */
    private static String page(String address) {
        int fragment = address.indexOf('#');
        String page = (fragment < 0 ? address : address.substring(0, fragment)).strip();
        return page.endsWith("/") ? page.substring(0, page.length() - 1) : page;
    }
}
