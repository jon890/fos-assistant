package com.bifos.assistant.browser.login.domain;

import com.bifos.assistant.browser.login.domain.type.WayKind;
import java.util.List;
import java.util.Optional;

/**
 * 판단이 고른 로그인 방법과 앱에 옮길 코드, QR 의 번호다(docs/features/browser/in-chat-login/flow.md 의 「로그인 방법 고르기」). 번호는 모두 판단한
 * 화면 요약의 것이고 코드 글은 담지 않는다.
 *
 * @param options 사람에게 쉬운 차례의 방법. 방법이 하나뿐이거나 판단이 고르지 않았으면 빈 목록이다
 * @param why 첫 방법이 쉬운 까닭 한 줄. 판단이 쓴 글이라 넣은 값과 코드로 가린 뒤 보인다. 없으면 null 이다
 * @param code 앱에 넣을 코드의 글 덩어리. 여럿이면 차례대로 이어 붙인다. 없으면 빈 목록이다
 * @param refresh 새 코드를 받는 단추. 없으면 null 이다
 * @param qr 앱으로 찍을 QR 의 그림 요소. 없으면 null 이다
 * @param confirm 앱에서 마친 뒤 사이트 화면에서 눌러야 하는 단추. 없으면 null 이다
 */
public record JudgedWays(List<Option> options, String why, List<Integer> code, Integer refresh, Integer qr, Confirm confirm) {


    public static final JudgedWays NONE = new JudgedWays(List.of(), null, List.of(), null, null, null);

    public JudgedWays {
        options = List.copyOf(options);
        code = List.copyOf(code);
    }


    /**
     * 방법 하나다.
     *
     * @param press 눌러야 나오는 방법의 탭이나 단추. 간편 로그인이면 그 단추이고, 이미 나와 있으면 null 이다
     * @param text 방법의 이름인 글 덩어리. 없으면 null 이다
     * @param site 간편 로그인 제공자의 등록 도메인. 그 밖에는 null 이다
     */
    public record Option(WayKind kind, Integer press, Integer text, String site) {
    }

    /**
     * 앱에서 마친 뒤 사이트 화면에서 눌러야 로그인이 끝나는 단추다.
     *
     * @param n 단추의 요소 번호
     * @param ready 화면이 앱에서 할 일이 끝났다고 알리는가. 참이면 서버가 스스로 누르고, 거짓이면 사람이 마쳤다고 알린 뒤에 누른다
     */
    public record Confirm(int n, boolean ready) {
    }


    /** 사람에게 물을 방법이 둘 이상인가. 간편 로그인만 여럿인 화면은 지금의 선택지 카드가 맡는다. */
    public boolean asks() {
        return options.size() > 1 && options.stream().anyMatch(option -> option.kind() != WayKind.PROVIDER);
    }


    /** 앱에 옮길 코드나 QR 이 화면에 나와 있는가. */
    public boolean phone() {
        return shows(WayKind.CODE) || shows(WayKind.QR);
    }


    public Optional<Option> option(WayKind kind) {
        return options.stream().filter(option -> option.kind() == kind).findFirst();
    }


    /** 그 방법의 코드나 그림이 화면에 이미 나와 있는가. 시간이 지나 코드가 사라지고 새 코드를 받는 단추만 남은 자리도 나와 있는 것이다. */
    public boolean shows(WayKind kind) {
        return kind == WayKind.CODE ? !code.isEmpty() || refresh != null : kind == WayKind.QR && qr != null;
    }
}
