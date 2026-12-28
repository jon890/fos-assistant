package com.bifos.assistant.quality.question.application.dto;

/** 기다리는 개발 PR 의 글을 어떻게 할지다. */
public enum PendingAction {
    /** 그 글로 새 버전을 만든다. */
    ACCEPT,
    /** 화면의 글을 그대로 쓴다. */
    DISCARD
}
