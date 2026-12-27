// 시작 스크립트의 여러 파일이 함께 쓰는 값이다. 한 파일만 쓰는 값은 그 파일이 갖는다.

// 화면과 창의 크기다. 크기를 정하지 않으면 새 탭이 좁은(모바일) 배치로 열려 구매 단추 같은 요소를 찾지 못했다.
export const SCREEN_WIDTH = 1920;
export const SCREEN_HEIGHT = 1080;
export const WINDOW_SIZE = `${SCREEN_WIDTH},${SCREEN_HEIGHT}`;

// 끌 때 Chromium 이 프로필을 정상 종료로 남길 시간이다. 그 뒤에 가상 디스플레이를 끈다.
// 가상 디스플레이를 먼저 끄면 Chromium 이 X 연결을 잃고 비정상 종료해 「이전 세션 이어서 열기」 가 흔들린다.
export const CHROMIUM_STOP_MS = 8_000;

export const KOREAN_LANGUAGES = "ko-KR,ko,en-US,en";
