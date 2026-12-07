package com.bifos.assistant.chat.artifact.application.dto;

/** 내 파일 목록의 종류 조건이다. FILE은 사진을 제외한 모든 보관본을 고른다. */
public enum VaultListKind {
    IMAGE,
    FILE,
    DOCUMENT,
    TABLE
}
