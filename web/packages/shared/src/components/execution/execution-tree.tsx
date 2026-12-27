import { ExecutionNode, type ExecutionNodeLink } from "./execution-node";
import type { components } from "../../../build/contracts/control-plane.ts";

export type ExecutionEventView = components["schemas"]["ExecutionEventView"];
export type ExecutionContextSource = components["schemas"]["ContextSourceRef"];
export type ExecutionTreeNode = components["schemas"]["ExecutionNode"];
export type ExecutionTreeResponse = components["schemas"]["ExecutionTree"];

/**
 * 화면이 그릴 것이 트리 안에 하나라도 있는지 본다.
 *
 * <p>자식 노드가 있으면 그 자체가 그릴 내용이라 더 보지 않는다. `RUN_STARTED` 와 `RUN_COMPLETED` 는
 * 머리의 상태와 걸린 시간이 이미 말하므로 세지 않는다.
 */
export function hasRenderableEvent(node: ExecutionTreeNode): boolean {
  if (node.children.length > 0) return true;
  return node.events.some(
    (event) =>
      event.eventType !== "RUN_STARTED" && event.eventType !== "RUN_COMPLETED",
  );
}

/** 트리 안 어느 노드가 `truncated` 인지 자식까지 훑는다. */
function anyNodeTruncated(node: ExecutionTreeNode): boolean {
  return node.truncated || node.children.some(anyNodeTruncated);
}

/**
 * 트리를 그린다. `isAdmin` 이면 오류 코드와 도구 결과의 원본 같은 내부 값도 함께 그린다.
 *
 * <p>`showRuntime` 이면 노드마다 모델 제공사와 모델과 토큰을 그린다. 실행 상세가 관리자에게만 켠다.
 * 대화 안 작업 과정은 켜지 않아 역할과 관계없이 단계 이름과 걸린 시간만 보인다.
 */
export function ExecutionTree({
  tree,
  isAdmin,
  showRuntime = false,
  nodeLink,
}: {
  tree: ExecutionTreeResponse;
  isAdmin: boolean;
  showRuntime?: boolean;
  /** 다른 실행을 그 실행의 상세로 여는 링크. 관리자 실행 상세만 넘긴다 */
  nodeLink?: ExecutionNodeLink;
}) {
  // 트리의 truncated 가 참인데 그 안 어느 노드도 truncated 가 아니면, 아래쪽이 아니라 루트로
  // 올라가는 길이 잘린 것이다. 그 경우에만 위쪽 안내를 그린다 — 노드가 이미 「여기부터 보이지
  // 않는다」 를 그렸으면 여기서 또 적어 두 번 말하지 않는다.
  const truncatedAbove = tree.truncated && !anyNodeTruncated(tree.root);
  const aboveNotice = truncatedAbove ? (
    <p
      className="mb-2 text-xs text-muted-foreground"
      data-testid="execution-tree-truncated-above"
    >
      위쪽 기록이 없어 이곳이 첫 실행이 아닐 수 있어요
    </p>
  ) : null;

  // 도구를 쓰지 않은 실행도 관리자 실행 상세에는 모델 호출이 있다.
  const hasModelCalls =
    showRuntime &&
    ((tree.root.modelCalls ?? []).length > 0 ||
      tree.root.modelCallsMissing === true);
  if (!hasRenderableEvent(tree.root) && !hasModelCalls) {
    return (
      <>
        {aboveNotice}
        <p className="text-sm text-muted-foreground">기록된 작업이 없어요</p>
      </>
    );
  }
  return (
    <>
      {aboveNotice}
      <ul className="min-w-0" data-testid="execution-tree">
        <ExecutionNode
          node={tree.root}
          depth={0}
          isAdmin={isAdmin}
          showRuntime={showRuntime}
          nodeLink={nodeLink}
        />
      </ul>
    </>
  );
}
