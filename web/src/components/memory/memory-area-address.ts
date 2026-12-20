/** 이력에는 영역 key 만 주소로 남긴다. 본문과 검색어는 목록 상태에서만 다룬다. */
export function setMemoryAreaAddress(area: string, replace = false) {
  const href = area ? `/memory?area=${encodeURIComponent(area)}` : "/memory";
  // 주소만 바꾸고, 이미 읽은 목록은 다시 받지 않는다.
  if (replace) window.history.replaceState(null, "", href);
  else window.history.pushState(null, "", href);
}
