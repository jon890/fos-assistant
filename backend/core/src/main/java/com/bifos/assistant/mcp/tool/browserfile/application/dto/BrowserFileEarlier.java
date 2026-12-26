package com.bifos.assistant.mcp.tool.browserfile.application.dto;

/**
 * 앞서 받은 파일만 있어 저장하지 않은 결과다. 비서가 이름과 받은 때를 보고 고른다.
 *
 * @param reason 저장하지 않은 까닭의 이름
 * @param name 사이트가 정한 파일 이름. 서버의 안내 문장과 섞지 않는다
 * @param secondsAgo 브라우저가 그 파일을 받은 지 몇 초가 지났는가
 */
public record BrowserFileEarlier(boolean saved, String reason, String name, long secondsAgo, String message) {
}
