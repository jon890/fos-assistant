package com.bifos.assistant.mcp.tool.payment.domain;

import com.bifos.assistant.browser.domain.BrowserKey;
import com.bifos.assistant.browser.login.domain.LoginSites;
import com.bifos.assistant.browser.domain.WebHosts;
import java.time.Instant;
import java.util.List;
import java.util.Set;

/**
 * 승인한 결제 단추를 누른 순간의 기록이다. 그 뒤 화면이 이 제출로 새로 생긴 결제 문서인지 판단한다. 주문서에는 "결제하기" 와 주문자의 휴대폰 번호 칸이 함께 있어, 주문서를
 * 결제 창으로 잘못 보면 본인 정보를 넣고 결제를 한 번 더 누른다. 확실하지 않으면 결제 문서가 아니라고 본다.
 *
 * @param browser 그 제출을 맡은 일의 브라우저. 사용자와 일이 모두 같은 호출만 이 기록을 쓴다
 * @param identitySite 본인 정보를 저장한 사이트
 * @param sheetTab 결제 단추를 누른 주문서의 탭
 * @param sheetDocument 그 주문서가 열린 시각
 * @param sheetSite 그 주문서의 호스트
 * @param sheetAddress 그 주문서의 호스트와 경로({@link #address}). 읽지 못했으면 빈 글이다
 * @param tab 제출이 연 새 탭. 열지 않았으면 주문서의 탭이다
 * @param tabsBefore 누르기 전에 있던 탭. 읽지 못했으면 null 이다
 * @param alone 제출한 직후 새로 열린 탭이 하나 이하였는가. 여럿이거나 세지 못했으면 거짓이다
 * @param since 브라우저가 그 화면으로 켜진 시각. 브라우저가 다시 켜지거나 화면을 다른 일에 내주면 달라진다
 */
public record SubmittedPayment(BrowserKey browser, String identitySite, String sheetTab, String sheetDocument, String sheetSite, String sheetAddress,
    String tab, Set<String> tabsBefore, boolean alone, Instant since) {

    /**
     * 제출하기 전에 없던 탭을 주문서가 하나 이하로 열었는가. 광고와 결제 창이 함께 열리면 어느 것이 결제 창인지 알 수 없다.
     *
     * @param before 누르기 전에 있던 탭. 읽지 못했으면 null 이다
     * @param opened 주문서가 직접 연, 지금 열린 탭. 읽지 못했으면 null 이다
     */
    public static boolean alone(Set<String> before, Set<String> opened) {
        return before != null && opened != null && opened.stream().filter(tab -> !before.contains(tab)).count() <= 1;
    }


    /**
     * 이 제출이 새로 연 창인가. 주문서의 탭은 아니다.
     *
     * @param child 이 제출의 탭이 직접 연 탭인가
     * @param openedNow 주문서가 직접 연, 지금 열린 탭. 읽지 못했으면 null 이다
     */
    public boolean opened(String current, boolean child, Set<String> openedNow) {
        // 늦게 열린 창까지 다시 센다. 제출 전부터 열려 있던 탭은 주문서가 연 것이어도 이 결제의 창이 아니다
        return !current.equals(sheetTab) && alone && alone(tabsBefore, openedNow)
            && (current.equals(tab) || child && !tabsBefore.contains(current));
    }


    /** 그 호스트가 주문한 사이트가 아닌 것이 확실한가. 어느 쪽이든 사이트를 알 수 없으면 거짓이다. */
    public boolean leftShop(String host) {
        List<String> ordered = LoginSites.site(sheetSite).map(LoginSites::serviceDomains).orElse(List.of());
        String site = LoginSites.site(host).orElse("");
        return !ordered.isEmpty() && !site.isEmpty() && !ordered.contains(site);
    }


    /**
     * 결제 단추를 누른 주문서가 보이는가. 새로 고쳤거나 다시 열었거나 결제에 실패해 돌아온 주문서는 새 문서여도 주소의 호스트와 경로가 같다. 결제가 이미 됐을 수 있어 사람에게
     * 넘기면 결제가 두 번 될 수 있다. 문서가 열린 시각을 모르면 주문한 사이트에 있는 동안 주문서로 본다.
     */
    public boolean sheetShown(String current, String document, String host, String url) {
        if (!sheetAddress.isEmpty() && sheetAddress.equals(address(url))) {
            return true;
        }
        return sheetKept(current, document, host);
    }


    /** 결제 단추를 누른 그 문서가 그대로인가. 새로 고쳤거나 다시 열린 주문서는 아니다. */
    public boolean sheetKept(String current, String document, String host) {
        return current.equals(sheetTab) && !leftShop(host) && (document == null || document.isEmpty() || document.equals(sheetDocument));
    }


    /** 새 탭을 열지 않은 제출의 주문서 문서가 확실히 그대로인가. 이 위에 끼워진 결제 창이 떠 있을 수 있다. 문서가 열린 시각을 모르면 거짓이다. */
    public boolean sheetUntouched(String current, String document, String host) {
        return tab.equals(sheetTab) && document != null && !document.isEmpty() && sheetKept(current, document, host);
    }


    /** 확인 창에 막혀 읽지 못하는 화면이 주소로 보아 제출한 주문서의 탭이거나 주문한 사이트를 벗어난 화면인가. 아니면 새로 열린 주문서일 수 있다. */
    public boolean dialogKnown(String current, String url) {
        String address = address(url);
        if (address.isEmpty()) {
            return false;
        }
        return address.equals(sheetAddress) ? current.equals(sheetTab) : leftShop(WebHosts.host(url));
    }


    /** 주소의 호스트와 경로다. 물음표와 # 뒤, 경로에 붙은 세션 값({@code ;} 뒤)은 버린다. # 뒤로만 화면을 바꾸는 사이트는 같은 화면이 된다. 읽지 못하면 빈 글이다. */
    public static String address(String url) {
        String host = WebHosts.host(url == null ? "" : url);
        if (host == null || host.isEmpty()) {
            return "";
        }
        String rest = url.substring(url.indexOf("://") + 3).split("[?#;]", 2)[0];
        int slash = rest.indexOf('/');
        return host + (slash < 0 ? "" : rest.substring(slash).replaceAll("/+$", ""));
    }


    /**
     * 지금 문서가 이 제출로 새로 생긴 결제 문서인가. 결제 대행사에서 간편결제 회사로 넘어가듯 결제 창이 스스로 다른 사이트로 옮겨 가는 것은 따른다. 주문한 사이트의
     * 문서는 새로 열렸어도 받지 않는다. 결제가 실패하고 돌아온 주문서와 구분할 수 없다.
     *
     * @param opened 이 제출이 새로 연 창인가({@link #opened})
     * @param document 지금 문서가 열린 시각
     * @param host 지금 문서의 호스트
     */
    public boolean paymentDocument(String current, boolean opened, String document, String host, Instant now) {
        if (!leftShop(host) || document == null || document.isEmpty() || !since.equals(now)) {
            return false;
        }
        if (current.equals(sheetTab)) {
            return tab.equals(sheetTab) && !document.equals(sheetDocument);
        }
        return opened;
    }
}
