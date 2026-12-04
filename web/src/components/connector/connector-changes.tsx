import { ConnectorLink } from "@/components/connector/connector-identity";
import type { ConnectorSummary } from "@/lib/connection";
import { formatChangeDate } from "@/lib/connection-release";

/**
 * 플러그인 하나의 연결 화면에 그리는 "바뀐 점" 절이다. 최근 3개 버전을 새것부터 보인다.
 * 다른 저장소의 글이 들어오므로 서식을 풀지 않고 글자 노드로만 그린다. 바뀐 점이 없으면 그리지 않는다.
 */
export function ConnectorChanges({
  connector,
  title,
}: {
  connector: ConnectorSummary | null | undefined;
  title: string;
}) {
  const changes = connector?.version ? connector.changes : null;
  if (!changes || changes.length === 0) return null;
  return (
    <section className="space-y-2" data-testid="connector-changes">
      <h2 className="text-sm font-semibold">바뀐 점</h2>
      <ConnectorChangeList changes={changes} />
      <ConnectorLink
        link={connector?.changelogUrl}
        title={title}
        label="전체 기록"
        testId="connector-changelog-link"
      />
    </section>
  );
}

/** 바뀐 점 목록이다. 연결 화면의 절과 목록 카드의 버전 펼침이 함께 쓴다. */
export function ConnectorChangeList({
  changes,
}: {
  changes: NonNullable<ConnectorSummary["changes"]>;
}) {
  return (
    <ol className="space-y-3">
      {changes.map((change) => (
        <li
          key={change.version}
          className="min-w-0 space-y-1 text-sm"
          data-testid="connector-change"
        >
          <p className="text-muted-foreground">
            {change.version} · {formatChangeDate(change.date)}
          </p>
          <ul className="list-disc space-y-0.5 pl-5 break-words">
            {change.items.map((item, index) => (
              <li key={index}>{item}</li>
            ))}
          </ul>
        </li>
      ))}
    </ol>
  );
}
