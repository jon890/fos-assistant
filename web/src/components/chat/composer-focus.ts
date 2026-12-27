/** 입력창에 커서를 두고 글 끝으로 옮긴다. 입력창이 채운 글로 다시 그려진 뒤 옮기도록 다음 그리기에서 한다. */
export function focusComposerEnd() {
  requestAnimationFrame(() => {
    const box = document.querySelector<HTMLTextAreaElement>(
      'textarea[aria-label="메시지"]',
    );
    if (!box) return;
    box.focus();
    box.setSelectionRange(box.value.length, box.value.length);
  });
}
