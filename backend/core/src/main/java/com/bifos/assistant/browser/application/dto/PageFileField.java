package com.bifos.assistant.browser.application.dto;

import com.fasterxml.jackson.annotation.JsonInclude;
import java.util.List;

/**
 * 화면 읽기의 요소 가운데 파일 칸이거나 파일 칸을 여는 이름표에 붙는 줄이다. 비서가 올릴 자리와 이미 넣은 파일을 안다.
 *
 * @param accept 칸이 받는 형식. 사이트가 적은 그대로다. 정하지 않았으면 빈 글이고 결과에 나오지 않는다
 * @param multiple 여러 개를 받는가
 * @param chosen 지금 들어 있는 파일의 이름
 */
@JsonInclude(JsonInclude.Include.NON_EMPTY)
public record PageFileField(String accept, boolean multiple, List<String> chosen) {
}
