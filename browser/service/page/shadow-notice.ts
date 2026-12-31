// 일반 읽기의 격리된 실행 공간에만 넣는다. 읽지 못한 열린 웹 컴포넌트의 관측 수만 돌려준다.
// 글, 속성, 칸의 값, 이름은 읽거나 내보내지 않는다. 닫힌 root 의 유무는 판단하지 못한다.
function openedShadowAreas(): number {
  let budget = 6000;
  const maxAreas = 64;
  const maxDepth = 32;
  const shadow = Object.getOwnPropertyDescriptor(
    Element.prototype,
    "shadowRoot",
  )!.get!;
  const parent = Object.getOwnPropertyDescriptor(
    Node.prototype,
    "parentElement",
  )!.get!;
  const matches = Element.prototype.matches;
  const rootOf = Node.prototype.getRootNode;
  const inside = (node: Node): Element | null =>
    parent.call(node) ??
    (rootOf.call(node) instanceof ShadowRoot
      ? (rootOf.call(node) as ShadowRoot).host
      : null);
  const box = (rects: DOMRectList, owner: Element | null) => {
    let left = 0;
    let top = 0;
    let right = innerWidth;
    let bottom = innerHeight;
    let up = 0;
    for (let el = owner; el; el = inside(el)) {
      if (up++ >= 128) return false;
      const style = getComputedStyle(el);
      if (
        style.display === "contents" ||
        el === document.body ||
        el === document.documentElement
      )
        continue;
      const clipX = /^(hidden|clip|scroll|auto)$/.test(style.overflowX);
      const clipY = /^(hidden|clip|scroll|auto)$/.test(style.overflowY);
      if (!clipX && !clipY) continue;
      const bounds = Element.prototype.getBoundingClientRect.call(el);
      if (clipX) {
        left = Math.max(left, bounds.left);
        right = Math.min(right, bounds.right);
      }
      if (clipY) {
        top = Math.max(top, bounds.top);
        bottom = Math.min(bottom, bounds.bottom);
      }
    }
    return Array.from(rects).some(
      (rect) =>
        Math.min(rect.right, right) > Math.max(rect.left, left) &&
        Math.min(rect.bottom, bottom) > Math.max(rect.top, top),
    );
  };

  // display:none, opacity:0 과 같은 부모의 숨김은 자식에서도 그대로다.
  // visibility 는 자식이 다시 고를 수 있어 바로 그 요소의 계산값으로 확인한다.
  const shown = (el: Element | null) => {
    if (!el || getComputedStyle(el).visibility !== "visible") return false;
    let up = 0;
    for (let each: Element | null = el; each; each = inside(each)) {
      if (up++ >= 128) return false;
      const style = getComputedStyle(each);
      if (
        style.display === "none" ||
        style.opacity === "0" ||
        style.contentVisibility === "hidden"
      )
        return false;
      if (
        each instanceof HTMLSlotElement &&
        HTMLSlotElement.prototype.assignedNodes.call(each).length
      )
        return false;
    }
    return true;
  };

  const visibleText = (node: Node) => {
    if (!shown(inside(node))) return false;
    const range = Document.prototype.createRange.call(document);
    range.selectNodeContents(node);
    return box(range.getClientRects(), inside(node));
  };

  const control = (el: Element) =>
    matches.call(el, "button,input,select,textarea,summary,a") &&
    shown(el) &&
    Element.prototype.checkVisibility.call(el, {
      opacityProperty: true,
      visibilityProperty: true,
      contentVisibilityAuto: true,
    }) &&
    box(Element.prototype.getClientRects.call(el), inside(el));

  // TreeWalker 는 slot 을 통해 받은 바깥 글을 안쪽 글로 세지 않는다.
  const rendered = (root: ShadowRoot, depth: number): boolean => {
    if (depth >= maxDepth || budget <= 0) return false;
    const walker = Document.prototype.createTreeWalker.call(
      document,
      root,
      NodeFilter.SHOW_ELEMENT | NodeFilter.SHOW_TEXT,
    );
    for (
      let node = walker.nextNode();
      node && budget-- > 0;
      node = walker.nextNode()
    ) {
      if (node instanceof Element) {
        if (control(node)) return true;
        const nested = shadow.call(node) as ShadowRoot | null;
        if (nested && rendered(nested, depth + 1)) return true;
      } else if (visibleText(node)) {
        return true;
      }
    }
    return false;
  };

  let count = 0;
  const walker = Document.prototype.createTreeWalker.call(
    document,
    document,
    NodeFilter.SHOW_ELEMENT,
  );
  for (
    let el = walker.nextNode();
    el && budget-- > 0 && count < maxAreas;
    el = walker.nextNode()
  ) {
    const root = shadow.call(el) as ShadowRoot | null;
    if (root && rendered(root, 0)) count++;
  }
  return count;
}

/** 같은 읽기 식 안에서만 관측한다. 보호된 화면의 안쪽은 따로 알아보지 않는다. */
export function withShadowNotice(read: string): string {
  return `(() => {
    const value = ${read};
    if (value.mergeable) {
      try {
        const count = (${openedShadowAreas.toString()})();
        if (count) value.unread_frames = [{ reason: "open_shadow", count }];
      } catch { /* 관측할 수 없었다. 다 읽었다는 뜻은 아니다. */ }
    }
    return value;
  })()`;
}
