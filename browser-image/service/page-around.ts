// 요소 둘레의 글로 같은 요소인지 대조할 재료를 만들고, 읽은 요소를 다음 읽기까지 기억한다.
// 글자로 바뀌어 화면의 격리된 실행 공간에서 돈다. 바깥 모듈의 이름을 쓰지 않고 page-read.ts 가 넘긴 값만 쓴다.
export const pageAround = ({ command, parts, text, traits }) => {
  const { dom, visible, blockOf } = parts;
  const { clip, once } = text;
  const { kindOf, labelOf, reasonOf, roleOf } = traits;

  const sides = ["previousElementSibling", "nextElementSibling"];
  const beside = (node, side) => {
    let sibling = dom.get(node, side);
    while (sibling && !visible(sibling)) sibling = dom.get(sibling, side);
    return sibling;
  };
  const aroundOf = (el) => {
    // 바로 앞뒤의 글과 부모의 직접 텍스트만 쓴다. 상품 목록이나 페이지 본문의 갱신은 대상과 묶지 않는다.
    const neighbor = (node) => {
      const type = node && dom.type(node);
      if (type === Node.TEXT_NODE) return clip(node.textContent);
      return type === Node.ELEMENT_NODE && visible(node)
        ? clip(dom.text(node))
        : "";
    };
    const holder = dom.parent(el);
    const parentText = Array.from(holder ? dom.get(holder, "childNodes") : [])
      .filter((node) => node.nodeType === Node.TEXT_NODE)
      .map((node) => node.textContent)
      .join(" ");
    const nearby = [
      clip(parentText),
      neighbor(dom.get(el, "previousSibling")),
      neighbor(dom.get(el, "nextSibling")),
    ];
    // 펼침 단추 옆의 입력칸은 값 대신 이름표만 본다.
    if (!nearby.some(Boolean)) {
      for (const side of sides) {
        const field = beside(el, side);
        if (!field || !dom.matches(field, "input,select,textarea")) continue;
        const fieldKind = kindOf(field);
        if (fieldKind === "button") continue;
        const name = labelOf(field, fieldKind);
        if (name && !reasonOf(field, fieldKind, name))
          nearby.push(["field", side, name]);
      }
    }
    if (!nearby.some(Boolean))
      nearby.push(neighbor(holder && dom.previous(holder)));
    if (!nearby.some(Boolean)) return null;
    // 본문과 화면 하단에 같은 이름·주변 글의 단추가 반복될 수 있다. 동작을 담은 영역의 구조로 구별한다.
    const ancestors = [];
    for (
      let parent = dom.parent(el);
      parent && ancestors.length < 5;
      parent = dom.parent(parent)
    ) {
      ancestors.push([
        dom.tag(parent).toLowerCase(),
        clip(dom.id(parent)),
        clip(roleOf(parent)),
        clip(
          Array.from(dom.get(parent, "classList"))
            .filter(
              (name) =>
                !/(^|[-_])(active|inactive|visible|hidden|open|closed|selected|disabled|focused|expanded|collapsed|hover|loading)([-_]|$)/i.test(
                  name,
                ),
            )
            .sort()
            .join(" "),
        ),
      ]);
    }
    return { nearby, ancestors };
  };
  /** 읽은 요소를 기억하고, 요소마다 지금 눌리는지 채운다. */
  const remember = (elements, nodes) => {
    // 번호가 밀려도 조작이 같은 요소인지 알 수 있게 읽을 때마다 요소를 기억한다. 화면 틀이 요소를 다른 항목에 다시 쓰기도 해 둘레 글도 함께 본다
    const MAX_AROUND = 200;
    // 화면만큼 큰 부모는 글을 그려 재지 않는다
    const MAX_RAW = 4_000;
    const textOf = once((node) =>
      (dom.text(node) || "").replace(/\s+/g, " ").trim(),
    );
    const small = once(
      (node) =>
        dom.content(node).length <= MAX_RAW &&
        textOf(node).length <= MAX_AROUND,
    );
    /** 요소를 담은 항목의 글이다. 더 큰 부모의 글이 길면 그 안의 바로 앞뒤 글까지 본다. 견줄 글이 없으면 null 이다. */
    const aroundText = (el) => {
      const own = textOf(el);
      const around = [];
      let top = el;
      let node = dom.parent(el);
      for (let depth = 0; node && depth < 5 && small(node); depth++) {
        around.push(textOf(node));
        top = node;
        node = dom.parent(node);
      }
      if (node && !small(node))
        for (const side of sides) {
          const sibling = beside(top, side);
          if (sibling && dom.content(sibling).length <= MAX_RAW)
            around.push(textOf(sibling));
        }
      return around.some((value) => value && value !== own)
        ? around.join("\n")
        : null;
    };
    /** 긴 글을 요소마다 들고 있지 않게 지문만 남긴다. */
    const printOf = (value) => {
      let high = 0xdeadbeef;
      let low = 0x41c6ce57;
      for (let at = 0; at < value.length; at++) {
        const code = value.charCodeAt(at);
        high = Math.imul(high ^ code, 2654435761);
        low = Math.imul(low ^ code, 1597334677);
      }
      return `${value.length}:${high >>> 0}:${low >>> 0}`;
    };
    const before = globalThis.fosSeen;
    globalThis.fosSeen = new WeakMap();
    elements.forEach((row, index) => {
      const el = nodes[index];
      // 견줄 글이 없으면 다른 항목에 다시 쓰였는지 알 수 없어 같은 요소로 보지 않는다
      const around = aroundText(el);
      const same =
        around === null
          ? null
          : printOf(JSON.stringify([row.kind, row.label, around]));
      const last = before?.get(el);
      if (
        command?.acting &&
        same !== null &&
        last?.same === same &&
        last.ref !== row.ref
      )
        row.was = last.ref;
      globalThis.fosSeen.set(el, { ref: row.ref, same });
    });
    // 지금 눌리지 않는 요소도 목록에 남기고 까닭을 준다. 눌리는지는 사실만 알리고, 무엇을 먼저 열지는 모델이 고른다
    elements.forEach((row, index) => {
      const blocked = blockOf(nodes[index]);
      row.pressable = !blocked;
      // 끼워진 화면이면 바깥 문서에서 그 자리가 덮였는지 frames.ts 가 다시 본다
      if (command?.inner) row.at = parts.shownPoint(nodes[index]);
      if (blocked) row.blocked_by = blocked;
    });
  };

  return { sides, beside, aroundOf, remember };
};
