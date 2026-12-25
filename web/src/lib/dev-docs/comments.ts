/** remark 가 넘기는 Markdown 트리의 마디다. 쓰는 칸만 적는다. */
type MdastNode = {
  type: string;
  value?: string;
  children?: MdastNode[];
};

/**
 * HTML 주석을 빼는 remark 플러그인이다. react-markdown 은 HTML 을 그리지 않고 글자로 보여서, 두지 않으면 문서 양식 표시 같은 주석이 화면에 나온다.
 * 파서가 HTML 로 읽은 마디만 고쳐 코드 블록과 인라인 코드 안의 주석은 그대로 남는다. 주석이 아닌 HTML 도 지금처럼 글자로 보인다.
 */
export function remarkDropComments() {
  const walk = (node: MdastNode) => {
    if (!node.children) return;
    node.children = node.children.filter((child) => {
      if (child.type !== "html") return true;
      child.value = (child.value ?? "").replace(/<!--[\s\S]*?-->/g, "");
      return child.value.trim() !== "";
    });
    node.children.forEach(walk);
  };
  return walk;
}
