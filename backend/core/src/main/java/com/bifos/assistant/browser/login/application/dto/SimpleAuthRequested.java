package com.bifos.assistant.browser.login.application.dto;

import com.bifos.assistant.browser.login.domain.SimpleAuthPlan;
import java.util.List;

/**
 * 요청한 문서다.
 *
 * @param origin 요청 단추를 누른 문서의 시각. 보냈는지 모르면 보내기 직전에 읽은 문서의 시각이다
 * @param url 그 문서의 주소. 진행 기록만 갖고 응답과 로그에 넣지 않는다
 * @param frameId 요청 단추가 있던 문서의 프레임 번호
 * @param alert 요청 단추를 누른 뒤 사이트가 띄운 알림 창의 글. 없으면 null 이다. 사이트가 쓴 글이라 판단에만 쓰고 로그에 넣지 않는다
 * @param unsure 응답을 잃어 요청이 갔는지 모르는가. 다시 누르지 않고 화면을 읽어 확인한다
 * @param agreeChanged 비서가 고르지 않은 동의가 켜져 본인 정보를 넣지 않고 멈췄으면 그 칸들의 이름표. 없으면 빈 목록이다. 사이트가 쓴 글이다
 * @param changedRadios 그 가운데 사이트가 스스로 고른 라디오. 비서가 번호를 적으면 켜진 채 보낸다
 * @param keptRadios 비서가 받아들여 켜진 채 보낸 라디오. 응답을 잃어 어느 것이 켜졌는지 모르면 받아들인 것 모두다
 */
public record SimpleAuthRequested(double origin, String url, String frameId, boolean unsure, String alert, List<String> agreeChanged,
    List<SimpleAuthToggle> changedRadios, List<SimpleAuthPlan.Radio> keptRadios) {

    public SimpleAuthRequested {
        agreeChanged = List.copyOf(agreeChanged);
        changedRadios = List.copyOf(changedRadios);
        keptRadios = List.copyOf(keptRadios);
    }


    public SimpleAuthRequested(double origin, String url, String frameId, boolean unsure, String alert) {
        this(origin, url, frameId, unsure, alert, List.of(), List.of(), List.of());
    }


    /** 고르지 않은 동의가 켜져 요청하지 않았다. */
    public static SimpleAuthRequested stopped(List<String> agreeChanged, List<SimpleAuthToggle> changedRadios) {
        return new SimpleAuthRequested(0, "", "", false, null, agreeChanged, changedRadios, List.of());
    }


    public SimpleAuthRequested withKeptRadios(List<SimpleAuthPlan.Radio> kept) {
        return new SimpleAuthRequested(origin, url, frameId, unsure, alert, agreeChanged, changedRadios, kept);
    }


    /** 알림 창이 없던 요청이다. */
    public SimpleAuthRequested(double origin, String url, String frameId, boolean unsure) {
        this(origin, url, frameId, unsure, null);
    }


    /** 요청이 갔는지 확인하지 못한 문서로 바꾼다. */
    public SimpleAuthRequested asUnsure() {
        return new SimpleAuthRequested(origin, url, frameId, true, alert, agreeChanged, changedRadios, keptRadios);
    }
}
