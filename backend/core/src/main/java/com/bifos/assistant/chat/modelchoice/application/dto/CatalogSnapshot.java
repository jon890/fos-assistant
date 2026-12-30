package com.bifos.assistant.chat.modelchoice.application.dto;

import java.util.List;

/** 관리자 진단에 쓰는 한 번의 읽기다. 같은 목록에서 숨김 전후의 선택지를 만든다. */
public record CatalogSnapshot(ModelOptions visible, ModelOptions unfiltered, List<String> unauthenticatedProviders, ReadState state) {

    /** 목록을 가져온 방식이다. Hermes 의 응답에는 실제 목록과 대체 목록을 구별하는 표시가 없다. */
    public enum ReadState {
        CACHE_READ,
        REFRESH_REPLY,
        STALE
    }
}
