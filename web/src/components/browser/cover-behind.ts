/**
 * 화면을 덮는 동안 뒤를 막는다(`inert`). 덮는 화면 위에 다른 덮는 화면이 열릴 수 있고(응답을 기다린 로그인 화면) 어느 쪽이 먼저
 * 닫힐지 정해지지 않는다. 그래서 덮은 순서를 모듈 한 곳이 갖고, 바뀔 때마다 원래 값으로 되돌린 뒤 남은 화면으로 다시 막는다.
 * 맨 나중에 덮은 화면만 쓸 수 있다.
 */
const original = new Map<HTMLElement, boolean>();
const screens: HTMLElement[] = [];

/** `screen` 과 그 조상의 형제를 모두 막는다. 돌려주는 함수가 이 화면의 몫을 푼다. */
export function coverBehind(screen: HTMLElement): () => void {
  screens.push(screen);
  block(screen);
  return () => {
    screens.splice(screens.lastIndexOf(screen), 1);
    original.forEach((inert, element) => {
      element.inert = inert;
    });
    original.clear();
    screens.forEach(block);
  };
}

function block(screen: HTMLElement) {
  let branch = screen;
  while (branch.parentElement) {
    // 먼저 덮은 화면이 막아 둔 자리에 이 화면이 있으면 이 화면은 막지 않는다
    if (original.has(branch)) branch.inert = false;
    for (const sibling of branch.parentElement.children) {
      if (sibling === branch || !(sibling instanceof HTMLElement)) continue;
      if (!original.has(sibling)) original.set(sibling, sibling.inert);
      sibling.inert = true;
    }
    branch = branch.parentElement;
  }
}
