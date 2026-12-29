package com.bifos.assistant.browser.login.application.dto;

import java.util.List;

/**
 * 비서가 간편인증 카드를 청하며 적은 화면 요소다(chat-service-connection 설계 「PR8 간편인증 카드」 의 도구 인자). 요소는 읽기 도구의 요소 번호({@code e<N>})다.
 *
 * @param apps 인증 앱 선택지
 * @param fields 본인 정보 칸
 * @param submit 인증 요청 단추
 * @param chosen {@code apps} 가운데 사용자가 대화에서 말한 앱. 말하지 않았으면 null 이다
 * @param agree 켤 필수 동의의 {@link SimpleAuthToggle#id()}. 비서가 아직 고르지 않았으면 null 이고, 켤 것이 없다고 골랐으면 빈 목록이다
 * @param radios 사이트가 스스로 골라도 켜진 채 보낼 라디오의 번호. 비서가 앞 답의 라디오를 보고 골랐다
 */
public record SimpleAuthRequest(List<String> apps, List<Field> fields, String submit, String chosen, List<String> agree, List<String> radios) {

    public SimpleAuthRequest {
        apps = List.copyOf(apps);
        fields = List.copyOf(fields);
        agree = agree == null ? null : List.copyOf(agree);
        radios = List.copyOf(radios);
    }


    /** 켜진 채 둘 라디오를 적지 않은 요청이다. */
    public SimpleAuthRequest(List<String> apps, List<Field> fields, String submit, String chosen, List<String> agree) {
        this(apps, fields, submit, chosen, agree, List.of());
    }


    /** 동의 칸을 아직 고르지 않은 요청이다. */
    public SimpleAuthRequest(List<String> apps, List<Field> fields, String submit, String chosen) {
        this(apps, fields, submit, chosen, null);
    }


    /**
     * 본인 정보 칸 하나와 그 종류다.
     *
     * @param digits 생년월일 칸이 묻는 자릿수(6이나 8). 그 밖의 칸이면 null 이다
     */
    public record Field(String ref, String kind, Integer digits, GenderOptions gender) {

        public Field(String ref, String kind, Integer digits) {
            this(ref, kind, digits, null);
        }


        public Field(String ref, String kind) {
            this(ref, kind, null);
        }
    }

    /** 목록이면 선택지 글, 두 단추나 라디오면 요소 번호다. 후자는 칸의 ref 를 비운다. */
    public record GenderOptions(String male, String female) {
    }
}
