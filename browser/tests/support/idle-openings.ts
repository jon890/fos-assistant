// 주소로 연 이동이 없는 창 관리자의 대역이다. 실제 Chromium 없이 화면과 로그인 동작을 돌리는 테스트가 함께 쓴다.

import type { BrowserWindows } from "../../service/server/windows.ts";

export const idleOpenings = {
  clear: async () => false,
  watch: async () => ({ cut: async () => {}, end: () => {} }),
} as unknown as BrowserWindows["openings"];
