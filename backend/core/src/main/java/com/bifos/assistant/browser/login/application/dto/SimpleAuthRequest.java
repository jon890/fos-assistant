package com.bifos.assistant.browser.login.application.dto;

import java.util.List;

/**
 * 비서가 간편인증 카드를 청하며 적은 화면 요소다(chat-service-connection 설계 「PR8 간편인증 카드」 의 도구 인자). 요소는 읽기 도구의 요소 번호({@code e<N>})다.
 *
 * @param apps 인증 앱 선택지
 * @param fields 본인 정보 칸
 * @param submit 인증 요청 단추
 * @param entry 간편인증 화면을 여는 단추나 탭. 없으면 null 이다
 */
public record SimpleAuthRequest(List<String> apps, List<Field> fields, String submit, String entry) {

    public SimpleAuthRequest {
        apps = List.copyOf(apps);
        fields = List.copyOf(fields);
    }


    /**
     * 본인 정보 칸 하나와 그 종류다.
     *
     * @param digits 생년월일 칸이 묻는 자릿수(6이나 8). 그 밖의 칸이면 null 이다
     */
    public record Field(String ref, String kind, Integer digits) {

        public Field(String ref, String kind) {
            this(ref, kind, null);
        }
    }
}
