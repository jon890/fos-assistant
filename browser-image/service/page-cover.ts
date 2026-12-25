// 요소를 덮은 요소와 그 자리, 화면 위에 뜬 요소를 찾는다.
// 글자로 바뀌어 화면의 격리된 실행 공간에서 돈다. 바깥 모듈의 이름을 쓰지 않고 page-read.ts 가 넘긴 값만 쓴다.
export const pageCover = ({ parts }) => {
  const { dom, above, holds, topAt, blockOf } = parts;

  // 요소를 덮은 요소다. 대상을 품지 않는 가장 바깥 조상까지 올라가 팝업 하나를 통째로 잡는다. 덮이지 않았으면 null 이다.
  // 눌린 요소가 대상을 품은 조상이면 대상이 누르기를 받지 않을 뿐이거나 조상의 꾸밈이 덮은 것이라 닫을 팝업이 없다
  const coverOf = (el) => {
    if (blockOf(el, { still: true }) !== "covered") return null;
    let root = topAt(el);
    for (let node = root; node && !holds(node, el); node = above(node))
      // slot 은 자리만 나타내고 이름과 크기가 없다
      if (node.localName !== "slot") root = node;
    return root;
  };
  // 덮은 요소가 차지하는 자리다. 크기가 없는 껍데기 안에 고정된 팝업이 있어 눌린 요소부터 바깥까지 합친다
  const areaOf = (hit, root) => {
    const area = { left: Infinity, top: Infinity, right: 0, bottom: 0 };
    for (let node = hit; node; node = above(node)) {
      const box = dom.box(node);
      if (box.width > 0 && box.height > 0) {
        area.left = Math.min(area.left, box.left);
        area.top = Math.min(area.top, box.top);
        area.right = Math.max(area.right, box.right);
        area.bottom = Math.max(area.bottom, box.bottom);
      }
      if (node === root) break;
    }
    return area;
  };
  // 화면 위에 떠서 지금 바로 누를 수 있는 요소인가. 문서 끝에 붙인 팝업의 단추를 요소 수 상한 뒤에서도 남길 때 본다
  const floating = (el) => {
    if (!holds(el, topAt(el))) return false;
    for (let node = el; node; node = above(node))
      if (
        getComputedStyle(node).position === "fixed" ||
        dom.matches(node, "dialog[open]")
      )
        return true;
    return false;
  };

  return { coverOf, areaOf, floating };
};
