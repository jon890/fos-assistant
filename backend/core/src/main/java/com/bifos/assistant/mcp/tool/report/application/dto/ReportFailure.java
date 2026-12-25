package com.bifos.assistant.mcp.tool.report.application.dto;

/** 받지 않은 보고의 까닭이다. */
public record ReportFailure(Code code, String message) {

    public enum Code {
        /** 부른 실행이 하위 작업 자신이 아니다. */
        NOT_ALLOWED,
        /** 값의 뜻이 틀렸다. 고쳐서 다시 부른다. */
        INVALID_REPORT
    }
}
