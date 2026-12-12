package com.bifos.assistant.orchestration.application.port;

import com.bifos.assistant.shared.util.ToolFailureText;

/** 사건 살펴보기와 브리핑의 도구가 함께 쓰는 거절 안내를 제공한다. */
public interface ProactiveToolRefusals {
    ToolFailureText eventRefusal();


    ToolFailureText briefingRefusal();
}
