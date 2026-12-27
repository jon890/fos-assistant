package com.bifos.assistant.quality.overview.application.dto;

/** 모아 셀 결과의 범위다. */
public enum EvalOverviewSource {
    /** 이 서버가 돌린 평가만 센다. */
    OPERATIONS,
    /** 개발자가 올린 로컬 결과도 함께 센다. */
    ALL
}
