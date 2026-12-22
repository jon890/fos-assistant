/**
 * 화면을 덮는 동안 뒤를 막는다(`inert`). 덮는 화면 위에 다른 덮는 화면이 열릴 수 있어(응답을 기다린 로그인 화면) 원래 값은 모듈 한 곳이
 * 처음 막을 때만 기억하고, 덮는 화면이 모두 내려갈 때만 되돌린다. 화면마다 기억하면 뒤에 열린 화면이 막힌 값을 원래 값으로 되돌린다.
 */
const original = new Map<HTMLElement, boolean>();
let covering = 0;

/** `screen` 과 그 조상의 형제를 모두 막는다. 돌려주는 함수가 막은 것을 푼다. */
export function coverBehind(screen: HTMLElement): () => void {
  covering += 1;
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
  return () => {
    covering -= 1;
    if (covering > 0) return;
    original.forEach((inert, element) => {
      element.inert = inert;
    });
    original.clear();
  };
}
