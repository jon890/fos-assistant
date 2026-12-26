package com.bifos.assistant.shared.net;

import lombok.Getter;
import lombok.RequiredArgsConstructor;
import lombok.experimental.Accessors;

/** 페이지의 사진 후보가 나온 자리다. 차례는 받아 보는 차례와 같다. */
@Getter
@Accessors(fluent = true)
@RequiredArgsConstructor
public enum PreviewSource {
    /** 대표 사진({@code og:image}, {@code og:image:secure_url})이다. */
    OG("og"),
    TWITTER("twitter"),
    /** 상품 정보(JSON-LD {@code Product})의 사진이다. */
    JSON_LD("json-ld");


    /** 받기 응답의 머리에 쓰는 이름이다. 계약의 {@code X-Image-Source-Preview} 설명과 같다. */
    private final String word;
}
