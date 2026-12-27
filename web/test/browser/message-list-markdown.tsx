/* message-list-card.spec.ts 와 request-box.spec.ts 에서 Markdown 부품 대신 쓴다. 그 부품은 Node.js 용 갈래로 묶여 서버 없는 화면에서 돌지 않는다. 글을 그대로 그린다. */
export function Markdown({ children }: { children: string }) {
  return <p>{children}</p>;
}
