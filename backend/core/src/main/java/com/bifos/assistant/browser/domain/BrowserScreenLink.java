package com.bifos.assistant.browser.domain;

import com.bifos.assistant.browser.domain.BrowserFileLink.UploadFile;
import com.fasterxml.jackson.annotation.JsonInclude;
import java.util.List;
import java.util.Set;
import java.util.stream.Stream;
import tools.jackson.databind.JsonNode;

/**
 * 컨테이너 안의 브라우저 서비스에 지금 화면을 다루는 동작을 시킨다(docs/features/browser/browser-service/design.md 의 「2단계 읽는 동작」 과 「3단계 바꾸는 동작」).
 *
 * <p>지금 화면은 서비스가 고른다. 조작만 읽은 창의 번호를 함께 보내고, 서비스는 지금 화면이 그 창일 때만 한다. 판정(스위치, 사람 차지, 로그인 잠금, 차례)은 부르는 쪽이 먼저 끝내고, 돌아온 주소와 탭 번호를
 * 다시 판정한다. 서명과 요청·응답의 모양 확인은 구현이 한다. 응답의 모양이 다르면 닿지 못한 것으로 답한다.
 */
public interface BrowserScreenLink {

    /** 서비스가 답한 부른 쪽이다. 서명에 들어가고 동작 로그에 남는다. */
    String TOOL = "tool";
    String SCREEN = "screen";
    String LOGIN = "login";
    String SYSTEM = "system";

    /** 조작 단계의 동작이다. {@code goto} 는 링크를 누르지 않고 그 목적지로 가는 것이다. */
    String CLICK = "click";
    String TYPE = "type";
    String SELECT = "select";
    String GOTO = "goto";
    String UPLOAD = "upload";

    /** 조작이 끝까지 가지 못한 까닭이다. 대상이 없거나 달라졌다, 문단을 나누는 사이 편집기 글이 비었다, 멈춤을 받았다, 동작이 시간 안에 끝나지 않았거나 브라우저 오류가 났다. */
    String CHANGED = "changed";
    String CLEARED = "cleared";
    String TAKEN = "taken";
    String FAILED = "failed";
    /** 창에 답을 보냈지만 전해졌는지 모른다. 다시 보내지 않는다. */
    String UNKNOWN = "unknown";

    /** 여는 항목 누르기에서는 다시 읽은 요소나 목적지가 여는 항목의 경계 밖이다. 파일 올리기에서는 파일을 넣지 않았다. */
    String REFUSED = "refused";
    /** 여는 항목 누르기만 내는 까닭이다. 이동을 끊는 장치나 새 창 감시를 켜지 못했다. */
    String UNGUARDED = "unguarded";


    /**
     * 부를 브라우저다.
     *
     * @param conversationId 이 요청을 시킨 대화의 번호. 서버가 아는 값으로만 채운다. 브라우저 서비스가 받은 파일을 그 대화의 것으로 적는다. 모르면 null 이고
     * 그때 받은 파일은 어느 대화에도 저장하지 못한다
     */
    record Target(BrowserRef browser, Long conversationId) {

        public Target(BrowserRef browser) {
            this(browser, null);
        }


        /** 같은 브라우저를 그 대화의 일로 부른다. */
        public Target of(Long conversation) {
            return new Target(browser, conversation);
        }
    }

    /**
     * 읽기와 사진에 붙이는 판정 목록이다.
     *
     * @param ownedSites 플러그인이 맡는 사이트. 판정 순서대로다
     * @param excludedTabIds 지킬 창. 지금 화면이 이 창이면 읽지 않는다
     * @param busyRootTabIds 조작과 로그인이 지키는 창. 이 창이 연 창은 읽지 않는다
     * @param closesAlerts 떠 있는 알림창({@code alert})을 닫고 그 글을 받는가. 글을 비서에게 전하는 길에서만 참이다. 거짓이면 사람이 보게 남긴다
     */
    record Rules(List<OwnedSite> ownedSites, Set<String> excludedTabIds,
        Set<String> busyRootTabIds, String assignedTab, boolean closesAlerts, String find, String textFrom) {
        public Rules(List<OwnedSite> ownedSites, Set<String> excludedTabIds, Set<String> busyRootTabIds) {
            this(ownedSites, excludedTabIds, busyRootTabIds, null, false, null, null);
        }


        public Rules assigned(String tab) {
            return new Rules(ownedSites, excludedTabIds, busyRootTabIds, tab, closesAlerts, find, textFrom);
        }


        public Rules closingAlerts() {
            return new Rules(ownedSites, excludedTabIds, busyRootTabIds, assignedTab, true, find, textFrom);
        }


        /** 요소가 많아 목록에서 빠진 것도 이 이름이면 담게 한다. 서비스가 그 문서의 뒤이은 읽기와 조작에서도 기억한다. */
        public Rules finding(String name) {
            return new Rules(ownedSites, excludedTabIds, busyRootTabIds, assignedTab, closesAlerts, name, textFrom);
        }


        /** 잘린 글을 앞 읽기가 준 위치부터 이어 받는다. 서비스가 그 위치를 모르거나 화면이 달라졌으면 처음부터 준다. */
        public Rules continuing(String place) {
            return new Rules(ownedSites, excludedTabIds, busyRootTabIds, assignedTab, closesAlerts, find, place);
        }
    }

    /** 서비스가 본 창 하나다. */
    record Tab(String id, String url) {
    }

    /** 지금 화면과 살아 있는 창이다. 살아 있는 창이 없으면 {@code currentTabId} 가 null 이다. */
    record Tabs(String currentTabId, List<Tab> tabs) {
    }

    /**
     * 사이트가 띄운 창 하나다. 글은 사이트가 쓴 것이라 화면 글처럼 믿지 않는 자료이고 로그에 남기지 않는다.
     *
     * @param kind {@code alert}, {@code confirm}, {@code prompt}, {@code beforeunload} 가운데 하나
     * @param message 창의 글. 비서가 읽으면 안 되는 탭의 창이거나 글이 없으면 빈 글이다
     * @param number 답할 창을 가리키는 번호. 비서가 답할 수 있는 창에만 있고, 아니거나 글이 잘렸으면 null 이다
     * @param tabId 그 창이 뜬 탭. 지금 화면의 탭과 다를 수 있다. 번호와 함께만 있고 비서 도구에는 내보내지 않는다
     * @param pageUrl 창이 뜬 순간 그 탭에 열려 있던 문서의 주소. 탭 목록의 주소는 아직 열리지 않은 새 주소일 수 있다. 번호와 함께만 있고, 모르는 앞 이미지면 null 이다. 비서
     * 도구에는 내보내지 않는다
     * @param arrived 이번에 주소를 열어 도착한 문서가 띄운 창인가. 주소를 연 응답에만 참이 있고, 모르면 거짓이다
     */
    record PageDialog(String kind, String message, Long number, String tabId, String pageUrl, boolean arrived) {
        public PageDialog(String kind, String message, Long number, String tabId, String pageUrl) {
            this(kind, message, number, tabId, pageUrl, false);
        }


        public PageDialog(String kind, String message, Long number, String tabId) {
            this(kind, message, number, tabId, null);
        }


        public PageDialog(String kind, String message) {
            this(kind, message, null, null);
        }
    }

    /**
     * 동작이 만난 창이다.
     *
     * @param open 닫지 않고 남긴 창. 사람이 답해야 화면을 다시 읽고 누를 수 있다. 없으면 null
     * @param closed 서비스가 확인으로 닫은 {@code alert} 들
     * @param answerable 남긴 창에 비서가 답해도 된다고 확인했는가. 비서 도구가 확인하기 전에는 거짓이고, 거짓이면 창의 번호를 비서에게 주지 않는다
     */
    record PageDialogs(PageDialog open, List<PageDialog> closed, boolean answerable) {


        public static final PageDialogs NONE = new PageDialogs(null, List.of());

        public PageDialogs(PageDialog open, List<PageDialog> closed) {
            this(open, closed, false);
        }


        /** 남긴 창에 비서가 답해도 된다고 확인한 것이다. */
        public PageDialogs allowAnswer() {
            return new PageDialogs(open, closed, true);
        }


        /** 닫은 글만 남긴다. 사람이 이미 화면을 쥐었으면 남은 창은 그 사람이 본다. */
        public PageDialogs closedOnly() {
            return new PageDialogs(null, closed);
        }


        /** 이어진 두 동작이 만난 창을 합친다. 앞 동작이 닫은 글을 잃지 않게 한다. */
        public PageDialogs and(PageDialogs next) {
            return new PageDialogs(next.open() != null ? next.open() : open, Stream.concat(closed.stream(), next.closed().stream()).toList(),
                next.open() != null ? next.answerable() : answerable);
        }
    }

    /**
     * 읽기나 사진의 결과다. 주소 셋은 동작 직전, 읽은 문서, 동작 직후의 것이다.
     *
     * @param openerTabIds 이 창을 연 창들. 가까운 쪽부터다
     * @param page 읽기 식의 원값. 사진이면 null
     * @param image 사진의 base64. 읽기면 null
     */
    record Screen(String tabId, List<String> openerTabIds, String beforeUrl, String documentUrl, String afterUrl, JsonNode page,
        String image, PageDialogs dialogs) {
        public Screen(String tabId, List<String> openerTabIds, String beforeUrl, String documentUrl, String afterUrl, JsonNode page, String image) {
            this(tabId, openerTabIds, beforeUrl, documentUrl, afterUrl, page, image, PageDialogs.NONE);
        }
    }

    /** 주소로 가기의 결과다. 주소 둘은 떠난 화면과 도착한 최상위 문서의 것이다. */
    record Navigated(String tabId, String beforeUrl, String arrivedUrl, PageDialogs dialogs) {
        public Navigated(String tabId, String beforeUrl, String arrivedUrl) {
            this(tabId, beforeUrl, arrivedUrl, PageDialogs.NONE);
        }
    }

    /**
     * 조작 단계의 대상 줄이다. Control Plane 이 읽은 화면에서 만들고, 서비스는 지금 화면에 그대로일 때만 그 단계를 한다.
     *
     * @param human 사람만 할 요소인가
     * @param state 켜고 끄는 요소의 켜짐 상태. {@code true}, {@code false}, 모르면 {@code "unknown"}, 켜고 끄는 요소가 아니면 빈 글이다
     * @param rows 종류와 이름이 같은 요소가 화면에 여럿일 때만 넣는 화면 전체의 요소 줄(번호, 종류, 이름, 사람 몫 여부). 아니면 null 이다
     * @param clickMatch 일반 단일 클릭의 대상을 다시 찾을 근거다. 다른 조작에는 null 이다
     */
    record ActTarget(String ref, String kind, String label, boolean human, Object state, List<List<Object>> rows, ClickMatch clickMatch) {

        public ActTarget(String ref, String kind, String label, boolean human, Object state, List<List<Object>> rows) {
            this(ref, kind, label, human, state, rows, null);
        }


        /** 번호가 밀렸어도 같은 대상인가. 종류, 이름, 사람 몫 여부, 켜짐 상태로 본다. */
        public boolean sameAs(ActTarget other) {
            return kind.equals(other.kind) && label.equals(other.label) && human == other.human && state.equals(other.state);
        }
    }

    /** 일반 단일 클릭을 같은 문서에서 다시 찾을 때 쓰는 식별 근거와 같은 이름의 단추 수다. */
    record ClickMatch(String key, int names) {
    }

    /**
     * 조작 단계 하나다. 무엇을 해도 되는지는 Control Plane 이 이 칸으로 정해 보낸다.
     *
     * @param action {@link #CLICK}, {@link #TYPE}, {@link #SELECT}, {@link #GOTO}, {@link #UPLOAD} 가운데 하나
     * @param text 넣을 글. {@code type} 에만 있다
     * @param option 고를 선택지 이름. {@code select} 에만 있다
     * @param href 링크의 목적지. {@code goto} 에만 있다. 서비스는 그 링크의 지금 목적지가 같을 때만 간다
     * @param free 승인 없는 누르기인가. 서비스는 그 요소가 승인 없이 눌러도 되는 요소일 때만 한다
     * @param allowHuman 구매 허락이 연 마지막 사람 몫 단추인가. 까닭이 결제인 단추의 누르기에만 통한다
     * @param files 넣을 파일. {@code upload} 에만 있고 서비스에는 번호만 보낸다
     */
    record ActStep(String action, ActTarget target, String text, String option, String href, boolean free, boolean allowHuman, String effect,
        List<UploadFile> files) {

        public ActStep(String action, ActTarget target, String text, String option, String href, boolean free, boolean allowHuman, String effect) {
            this(action, target, text, option, href, free, allowHuman, effect, List.of());
        }


        public ActStep(String action, ActTarget target, String text, String option, String href, boolean free, boolean allowHuman) {
            this(action, target, text, option, href, free, allowHuman, null);
        }
    }

    /**
     * 조작 요청이다.
     *
     * @param actId 이 조작의 번호. 멈춤({@link #stop})이 이 번호로 간다
     * @param tabId Control Plane 이 읽은 창
     * @param documentUrl 읽은 문서의 주소
     * @param document 읽은 문서가 열린 시각. 읽기 식이 준 글 그대로다
     */
    record Act(String actId, String tabId, String documentUrl, String document, List<ActStep> steps) {
    }

    /**
     * 누르려던 요소를 덮은 요소다. 이때 대상은 눌리지 않았다. 역할과 이름은 사이트가 쓴 것이라 화면 글처럼 믿지 않는 자료이고 로그에 남기지 않는다.
     *
     * @param role 덮은 요소의 역할. 없으면 태그 이름이다
     * @param elements 덮은 요소 위에서 지금 누를 수 있는 단추와 링크. 사람 몫은 없다. 어느 것이 닫기인지는 정하지 않는다
     */
    record Cover(String role, String name, List<CoverElement> elements) {

        /** 번호를 뺀 것이다. 이 번호가 비서가 읽은 화면의 번호와 다를 때 쓴다. */
        public Cover withoutRefs() {
            return new Cover(role, name, elements.stream().map(each -> new CoverElement(null, each.kind(), each.label())).toList());
        }
    }

    /** 덮은 요소 위의 단추나 링크 하나다. 칸의 뜻은 화면 읽기의 요소와 같다. 비서가 읽은 화면에 없던 것이면 {@code ref} 가 null 이다. */
    @JsonInclude(JsonInclude.Include.NON_NULL)
    record CoverElement(String ref, String kind, String label) {
    }

    /** 화면이 파일을 받지 않은 까닭이다. 서비스는 소문자 이름으로 보낸다. */
    enum FileRefusal {
        /** 칸의 {@code accept} 에 맞지 않는 형식이다. */
        ACCEPT,
        /** 하나만 받는 칸에 여러 개를 넣으려 했다. */
        MULTIPLE,
        /** 눌렀지만 파일을 고르는 창이 열리지 않았거나 폴더를 고르는 칸이다. */
        NO_CHOOSER
    }

    /** 서비스가 시작한 단계 하나의 직전 주소, 문서가 열린 시각, 그때 본 대상 줄이다. */
    record ActedStep(String beforeUrl, String document, ActTarget target) {
    }

    /**
     * 조작의 결과다. 넣은 글과 화면 글은 없다.
     *
     * @param done 실제로 한 단계 수
     * @param stopped 끝까지 하지 못한 까닭. {@link #CHANGED}, {@link #CLEARED}, {@link #TAKEN}, {@link #FAILED}, {@link #REFUSED} 가운데 하나이고 다 했으면 null 이다
     * @param steps 시작한 단계마다 한 줄
     * @param dialogs 조작이 만난 창. 닫지 않은 창이 있고 멈춘 단계의 줄이 있으면 그 단계는 눌렸을 수 있다
     * @param cover 멈춘 단계의 대상을 덮은 요소. 가려져서 누르지 못했을 때({@link #FAILED})만 있고 아니면 null 이다
     * @param refused 파일을 넣지 않은 까닭. {@link #REFUSED} 에만 있고 아니면 null 이다
     * @param moved 파일을 넣은 뒤 화면이 양식을 보냈거나 옮겨 갔는가. 화면의 코드가 따로 보낸 요청은 모르므로 거짓이어도 올라갔을 수 있다
     * @param loading 이번 조작이 띄운 화면이 답할 때까지 다 뜨지 않았거나 할 일이 남았는가
     */
    record Acted(String tabId, int done, String stopped, List<ActedStep> steps, String openedTabId, PageDialogs dialogs, Cover cover, FileRefusal refused, boolean moved,
        boolean loading) {

        public Acted(String tabId, int done, String stopped, List<ActedStep> steps, String openedTabId, PageDialogs dialogs, Cover cover, FileRefusal refused) {
            this(tabId, done, stopped, steps, openedTabId, dialogs, cover, refused, false, false);
        }


        public Acted(String tabId, int done, String stopped, List<ActedStep> steps, String openedTabId, PageDialogs dialogs, Cover cover) {
            this(tabId, done, stopped, steps, openedTabId, dialogs, cover, null);
        }


        public Acted(String tabId, int done, String stopped, List<ActedStep> steps, String openedTabId) {
            this(tabId, done, stopped, steps, openedTabId, PageDialogs.NONE);
        }


        public Acted(String tabId, int done, String stopped, List<ActedStep> steps, String openedTabId, PageDialogs dialogs) {
            this(tabId, done, stopped, steps, openedTabId, dialogs, null);
        }


        public Acted(String tabId, int done, String stopped, List<ActedStep> steps) {
            this(tabId, done, stopped, steps, null);
        }
    }

    /**
     * 사이트가 띄운 창 하나에 답하라는 요청이다.
     *
     * @param actId 이 답의 번호. 멈춤({@link #stop})이 이 번호로 간다
     * @param tabId Control Plane 이 읽은 지금 화면의 탭
     * @param dialog 답할 창의 번호({@link PageDialog#number()})
     * @param text {@code prompt} 에 확인으로 답할 때 넣을 글. 없으면 null 이고 사이트의 기본값이 들어간다
     */
    record DialogAnswer(String actId, String tabId, long dialog, boolean accept, String text) {
    }

    /**
     * 창에 답한 결과다.
     *
     * @param dialog 답한 창의 종류와 글. 답을 보내지 않았으면 null 이다
     * @param stopped {@link #TAKEN} 이면 보내지 않았고 {@link #UNKNOWN} 이면 보냈지만 결과를 모른다. 창이 답을 받았으면 null 이다
     */
    record Answered(String tabId, PageDialog dialog, String stopped) {
    }

    /**
     * 간편인증 화면을 여는 항목 하나를 누르라는 요청이다(docs/features/connectors/chat-service-connection/design.md 의 「PR8c 여는 항목 대신 누르기」).
     *
     * @param actId 이 누르기의 번호. 멈춤({@link #stop})이 이 번호로 간다
     * @param tabId Control Plane 이 여는 항목을 확인할 때 읽은 창
     * @param documentUrl 읽은 문서의 주소
     * @param document 읽은 문서가 열린 시각. 읽기 식이 준 글 그대로다
     * @param target 확인한 요소의 대상 줄
     * @param site 지금 화면의 사이트(등록 도메인). 서비스는 이 이름과 그 아래 호스트를 같은 사이트로 본다
     */
    record Entry(String actId, String tabId, String documentUrl, String document, ActTarget target, String site) {
    }

    /**
     * 여는 항목 누르기의 결과다. 화면 글과 링크의 목적지는 없다.
     *
     * @param clicked 눌렀는가
     * @param stopped 누르지 않았거나 누르다 실패한 까닭. {@link #CHANGED}, {@link #REFUSED}, {@link #UNGUARDED}, {@link #TAKEN}, {@link #FAILED} 가운데
     * 하나이고 눌렀으면 null 이다. {@link #FAILED} 는 눌렸을 수 있다
     * @param cut 누른 뒤 끊은 이동의 수
     * @param closed 누른 뒤 닫은 새 창의 수
     * @param beforeUrl 누르기 직전에 본 주소
     * @param document 누르기 직전에 본 문서가 열린 시각
     * @param target 누르기 직전에 본 대상 줄
     * @param afterUrl 장치를 끈 뒤 그 창의 최상위 문서 주소
     */
    record Entered(String tabId, boolean clicked, String stopped, int cut, int closed, String beforeUrl, String document, ActTarget target,
        String afterUrl) {
    }

    /** 문서 한 건의 첫 응답이다. {@code html} 은 200 HTML 일 때만 있다. */
    record Document(String afterUrl, int status, String location, byte[] html, String contentType) {
    }

    /** 서비스 호출의 결과다. */
    sealed interface Reply<T> {
    }

    /** 서명이 확인된 성공이다. */
    record Done<T>(T value) implements Reply<T> {
    }

    /**
     * 서명이 확인된 실패다.
     *
     * @param code 서비스의 원인 code
     * @param kind 브라우저 오류의 종류. {@code ScreenFailure.Kind} 의 소문자 이름이거나 빈 글
     * @param connectorId {@code owned_site} 일 때 일치한 플러그인 번호. 없으면 빈 글
     * @param tabId {@code tab_crashed} 일 때 복구할 탭 번호이거나 {@code dialogs} 를 본 탭 번호. 없으면 빈 글
     * @param dialogs 동작이 만난 창. {@code dialog_open} 이면 닫지 않은 창이 있다
     */
    record Refused<T>(String code, String kind, String connectorId, String tabId, PageDialogs dialogs) implements Reply<T> {
        public Refused(String code, String kind, String connectorId, String tabId) {
            this(code, kind, connectorId, tabId, PageDialogs.NONE);
        }
    }

    /** 닿지 못했다. 응답이 없거나 서명이나 모양을 확인하지 못했다. */
    record Unreachable<T>() implements Reply<T> {
    }


    /** 지금 화면과 살아 있는 창을 묻는다. 창을 열거나 닫지 않는다. */
    Reply<Tabs> tabs(Target target);


    /** 지금 화면의 보이는 글과 요소를 읽는다. */
    Reply<Screen> read(Target target, Rules rules);


    /** 지금 화면의 보이는 영역을 찍는다. */
    Reply<Screen> screenshot(Target target, Rules rules);


    /** 임시 탭에서 공개 HTTPS 문서의 첫 응답만 받는다. 탭은 서비스가 닫는다. */
    Reply<Document> document(Target target, String url, List<OwnedSite> ownedSites);


    /**
     * 지금 화면을 그 주소로 보낸다. 살아 있는 창이 없으면 서비스가 빈 화면을 만들어 간다. 닿지 못해도 다시 보내지 않는다.
     *
     * @param ownedSites 플러그인이 맡는 사이트. 요청한 주소가 여기 걸리면 서비스가 가지 않는다
     * @param excludedTabIds 지킬 창. 떠나는 화면이 이 창이면 거기 뜬 {@code alert} 를 닫지 않는다. 지킬 창을 모르면 null 이고 어느 창도 닫지 않는다
     */
    Reply<Navigated> navigate(Target target, String url, List<OwnedSite> ownedSites, Set<String> excludedTabIds);


    /**
     * 지금 화면에서 단계를 차례로 한다. 서비스는 지금 화면이 그 창이고 그 문서이며 모든 단계의 대상이 그대로일 때만 첫 단계를 시작한다. 닿지 못해도 다시 보내지
     * 않는다. 단계가 실제로 됐을 수 있다.
     */
    Reply<Acted> act(Target target, Act act, Rules rules);


    /**
     * 사이트가 띄운 창에 고른 답을 한 번 전한다. 조작과 같은 서비스 동작을 쓴다. 서비스는 번호가 지금 열린 창이고, 읽어도 되는 사이트이며, 사람이 그 탭을 보고 있지
     * 않을 때만 답한다. 닿지 못해도 다시 보내지 않는다. 답이 전해졌을 수 있다.
     */
    Reply<Answered> answer(Target target, DialogAnswer answer, Rules rules);


    /**
     * 조작 요청 하나에 담을 수 있는 앞 단계의 수다. 서비스는 본문이 상한을 넘는 요청을 읽지 않고 끊으므로, 부르는 쪽은 이 수만큼만 보내고 남은 단계를 멈춘다.
     */
    int fitting(Act act, Rules rules);


    /**
     * 지금 화면에서 간편인증 화면을 여는 항목 하나를 한 번 누른다. 서비스는 지금 화면이 그 창이고 그 문서이며 대상이 그대로이고 여는 항목의 경계 안일 때만 누르고,
     * 누르는 동안 승인 주소와 다른 사이트로 가는 이동을 끊고 새 창을 닫는다. 닿지 못해도 다시 보내지 않는다. 눌렸을 수 있다.
     */
    Reply<Entered> entry(Target target, Entry entry, Rules rules);


    /** 그 번호의 조작이나 여는 항목 누르기가 남은 일을 하지 않게 한다. 아직 오지 않은 요청이면 와도 시작하지 않는다. */
    Reply<Void> stop(Target target, String actId);


    /** 딸린 창을 상한에 맞추거나 일이 끝나 지금 화면만 남긴다. */
    Reply<Void> trim(Target target, int maxAttached, Set<String> guardedTabIds, boolean finishing);


    /** 렌더러가 죽은 탭을 정리한다. 서비스는 그 탭이 여전히 죽어 있을 때만 닫는다. */
    Reply<Void> recover(Target target, String tabId);
}
