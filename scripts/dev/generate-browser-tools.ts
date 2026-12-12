// 비서 브라우저 도구의 원본에서 Control Plane 이 기동할 때 읽는 리소스를 만든다.
// 다시 만들기: node scripts/dev/generate-browser-tools.ts
import { writeFileSync } from "node:fs";
import {
  tools,
  limits,
  texts,
} from "../../browser-image/service/agent-tools.ts";

export const RESOURCE = new URL(
  "../../backend/core/src/main/resources/mcp/browser-tools.json",
  import.meta.url,
);

export function render(): string {
  return JSON.stringify({ tools, limits, texts }, null, 2) + "\n";
}

if (import.meta.main) writeFileSync(RESOURCE, render());
