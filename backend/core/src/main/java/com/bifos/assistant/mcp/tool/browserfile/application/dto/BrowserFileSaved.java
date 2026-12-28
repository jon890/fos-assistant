package com.bifos.assistant.mcp.tool.browserfile.application.dto;

/**
 * 받은 파일을 저장한 결과다. 파일의 내용은 없다.
 *
 * @param already 이 대화에 이미 저장한 같은 파일인가
 * @param link 「내 파일」 에서 그 파일을 가리키는 링크
 * @param type 확장자
 * @param secondsAgo 브라우저가 그 파일을 받은 지 몇 초가 지났는가
 * @param remaining 브라우저가 받아 아직 저장하지 않은 다른 파일의 수
 */
public record BrowserFileSaved(boolean saved, boolean already, String name, String link, String type, long bytes, long secondsAgo, int remaining, String message) {
}
