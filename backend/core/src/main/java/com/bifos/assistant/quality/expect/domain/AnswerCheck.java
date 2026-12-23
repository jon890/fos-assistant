package com.bifos.assistant.quality.expect.domain;

import java.util.Set;
import lombok.AccessLevel;
import lombok.NoArgsConstructor;

/** 답변 품질 묶음의 문항이 보는 것({@link ExpectKeys#CHECK})의 이름이다. */
@NoArgsConstructor(access = AccessLevel.PRIVATE)
public final class AnswerCheck {
    public static final String SOURCES = "sources";
    public static final String DATE = "date";
    public static final String NONE = "none";
    public static final String PHOTO_REQUEST = "photo-request";
    public static final String DELEGATE = "delegate";
    public static final Set<String> ALL = Set.of(SOURCES, DATE, NONE, PHOTO_REQUEST, DELEGATE);
}
