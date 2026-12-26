package com.bifos.assistant.mcp.browser.application.dto;

import com.bifos.assistant.browser.application.dto.ScreenRead;
import java.util.Map;

/**
 * 누르기의 결과를 확인한 답이다. 둘 중 하나만 있다.
 *
 * @param refusal 누르지 않고 돌려줄 도구 결과
 * @param screen 눌러도 되는 화면. 다시 읽었으면 그 화면이다
 */
public record MoneyPressChecked(Map<String, Object> refusal, ScreenRead screen) {

    public static MoneyPressChecked refused(Map<String, Object> refusal) {
        return new MoneyPressChecked(refusal, null);
    }


    public static MoneyPressChecked press(ScreenRead screen) {
        return new MoneyPressChecked(null, screen);
    }
}
