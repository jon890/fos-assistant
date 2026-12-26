package com.bifos.assistant.browser.simpleauth.application.dto;

import com.fasterxml.jackson.annotation.JsonInclude;
import java.util.List;

/**
 * 간편인증 카드의 지금 상태다(chat-service-connection 설계 「PR8 간편인증 카드」 의 카드 API). 값은 없다. 이름과 선택지는 화면에서 읽은 글이다.
 *
 * @param site 그 화면의 등록 도메인
 * @param siteName 카드 제목에 쓸 사이트 이름
 * @param step 카드 단계
 * @param apps 고를 인증 앱. 저장한 앱을 그대로 쓰면 빈 목록이다
 * @param fields 사람이 넣을 칸. 저장한 본인 정보로 채울 칸은 빠져 있다
 * @param app 요청에 쓴(또는 저장해 둔) 인증 앱의 화면 이름. 없으면 null 이다
 * @param saved 저장한 본인 정보로 채울 칸이 있는가. 참이고 {@code apps}, {@code fields} 가 비면 「인증 요청」 만 누르면 된다
 * @param saving 이 카드에 넣은 값을 마친 뒤 저장하는가. {@link Step#FORM} 에서만 뜻이 있다. 저장하지 않는 칸은 {@link Field#saving()} 이 알린다
 * @param notice 카드에 알릴 코드. {@code saved} 는 저장함, {@code save_unavailable} 은 저장하지 못함, {@code expired} 는 승인을 받지 못함,
 * {@code unsure} 는 요청이 갔는지 모름이다. {@code unsure} 는 승인 기다림부터 끝까지 남는다.
 * {@code refused} 는 사이트가 요청을 받지 않아 비서가 까닭을 보고 이어 간다는 뜻이고 {@link Step#DONE} 에서만 있다
 * @param savesOnly 화면에 넣지 않고 저장만 하는 카드인가. 아니면 null 이다
 * @param tab 원격 화면으로 열 탭. {@link Step#SCREEN} 에서만 있고 응답에서는 비운다({@link #withoutTab()})
 */
@JsonInclude(JsonInclude.Include.NON_NULL)
public record SimpleAuthCardState(String site, String siteName, Step step, List<App> apps, List<Field> fields, String app, boolean saved, boolean saving, String notice,
    Boolean savesOnly, String tab) {

    public SimpleAuthCardState {
        apps = List.copyOf(apps);
        fields = List.copyOf(fields);
    }


    /** 탭 번호를 비운 카드다. 응답은 이 값으로 낸다. 웹은 탭 번호 없이 지금 화면을 연다(docs/features/browser/browser-single-screen/design.md 의 「원격 화면」). */
    public SimpleAuthCardState withoutTab() {
        return new SimpleAuthCardState(site, siteName, step, apps, fields, app, saved, saving, notice, savesOnly, null);
    }


    public enum Step {
        /** 앱과 본인 정보를 받는다. */
        FORM,
        /** 인증을 요청했고 휴대폰 승인을 기다린다. 웹이 2초마다 다시 읽는다. */
        APPROVAL,
        /** 간편인증을 마쳤다. 카드를 닫고 맡긴 일을 이어 간다. 안내가 {@code unsure} 면 화면이 넘어간 것만 안다. */
        DONE,
        /** 5분 안에 승인을 받지 못했다. 칸을 비우고 인증 탭을 닫았다. */
        EXPIRED,
        /** 카드로 넣지 못하는 화면이다. 원격 화면에서 사람이 한다. */
        SCREEN
    }

    /** 인증 앱 선택지 하나다. {@code id} 를 요청 본문의 {@code app} 으로 돌려보낸다. */
    public record App(String id, String name) {
    }

    /**
     * 사람이 넣을 칸 하나다.
     *
     * @param kind 요청 본문의 칸 이름
     * @param label 화면의 이름표
     * @param secret 비밀번호 칸처럼 가릴 칸인가
     * @param options 고를 칸이면 선택지 글, 글자 칸이면 빈 목록이다. 고른 글을 그대로 보낸다
     * @param saving 이 칸에 넣은 값을 저장하는가. 카드가 저장하지 않으면 뜻이 없다
     * @param onceOptions 저장하는 칸이라도 고르면 이번에만 쓰는 선택지
     */
    public record Field(String kind, String label, boolean secret, List<String> options, boolean saving, List<String> onceOptions) {

        public Field {
            options = List.copyOf(options);
            onceOptions = List.copyOf(onceOptions);
        }
    }
}
