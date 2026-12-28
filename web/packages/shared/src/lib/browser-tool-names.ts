/** 「내 브라우저」 도구다. Control Plane 이 이 도구의 `detail` 에 사이트 이름만 둔다(agent-browser 「PR4 도구 줄의 사이트 이름」). */
export const BROWSER_TOOLS: readonly string[] = [
  "browser_tabs",
  "browser_page_read",
  "browser_page_screenshot",
  "browser_tab_close",
  "browser_page_open",
  "browser_tab_open",
  "browser_page_act",
  "browser_page_click",
  "browser_file_upload",
  "service_connect",
  "browser_turn_wait",
  "browser_login_needed",
  "browser_secret_fill",
];
