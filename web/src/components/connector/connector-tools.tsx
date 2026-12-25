"use client";

import { useId, useState } from "react";
import { ShowAllButton } from "@/components/connector/show-all-button";
import { Notice } from "@/components/ui/notice";
import type { ConnectorTool } from "@/lib/connection";
import {
  TOOLS_SHOWN,
  toolGroups,
  type ToolGroup,
} from "@/lib/connection-explain";
import { toolText } from "@/lib/connector-tool-text";

/** 제목을 선언하지 않은 도구에 보이는 이름이다. 실제 도구 이름은 화면에 보이지 않는다. */
const UNNAMED_TOOL_TITLE = "이름 없는 도구";

/** 도구 하나다. 요약이 있으면 이름을 눌러 펼친다. */
function ToolItem({ tool }: { tool: ConnectorTool }) {
  const title = tool.title?.trim() || UNNAMED_TOOL_TITLE;
  const summary = toolText(tool.summary);
  return (
    <li data-testid="connector-tool" className="min-w-0 text-sm">
      {summary ? (
        <details className="min-w-0">
          <summary className="touch-area cursor-pointer rounded-sm break-words focus-visible:outline-2 focus-visible:outline-ring">
            {title}
          </summary>
          <p
            data-testid="connector-tool-caption"
            className="mt-1 whitespace-pre-wrap break-words text-muted-foreground [overflow-wrap:anywhere]"
          >
            {summary}
          </p>
        </details>
      ) : (
        <span className="break-words">{title}</span>
      )}
    </li>
  );
}

/** 하는 방식이 같은 도구 묶음이다. 앞 다섯만 보이고 나머지는 「모두 보기」 로 편다. */
function ToolGroupSection({ group }: { group: ToolGroup }) {
  const [all, setAll] = useState(false);
  const headingId = useId();
  const shown = all ? group.tools : group.tools.slice(0, TOOLS_SHOWN);
  return (
    <section
      aria-labelledby={headingId}
      data-testid="connector-tool-group"
      className="min-w-0 space-y-2"
    >
      <h3
        id={headingId}
        className="text-xs font-medium text-muted-foreground"
        data-testid="connector-tool-group-title"
      >
        {group.title}
      </h3>
      <ul className="min-w-0 space-y-3">
        {shown.map((tool) => (
          <ToolItem key={tool.name} tool={tool} />
        ))}
      </ul>
      <ShowAllButton
        hidden={group.tools.length - shown.length}
        testId="connector-tools-all"
        label={group.title}
        onClick={() => setAll(true)}
      />
    </section>
  );
}

/** 플러그인이 선언한 도구를 하는 방식으로 묶어 사람 말 이름으로 보인다. */
export function ConnectorTools({ tools }: { tools: ConnectorTool[] }) {
  if (tools.length === 0) {
    return (
      <p
        className="text-sm text-muted-foreground"
        data-testid="connector-tools-empty"
      >
        이 연결에는 도구 설명이 없어요.
      </p>
    );
  }
  const { groups, blocked } = toolGroups(tools);
  return (
    <div className="min-w-0 space-y-4" data-testid="connector-tools">
      {groups.map((group) => (
        <ToolGroupSection key={group.kind} group={group} />
      ))}
      {blocked > 0 ? (
        <p
          className="text-sm text-muted-foreground"
          data-testid="connector-tools-blocked"
        >
          돈이 나가는 도구 {blocked}개는 아직 쓸 수 없어요.
        </p>
      ) : null}
    </div>
  );
}

/** 표준 플러그인 카드와 연결 화면이 함께 보이는 안내다. */
export const STANDARD_PLUGIN_NOTICE = "이 연결의 도구는 바로 실행해요.";

/**
 * `assistant.json` 이 없는 표준 플러그인의 도구 안내다. 선언한 도구가 없어 마지막 연결 확인에서 받은 도구 수만 보인다.
 * 읽기만 하는 도구의 수도 함께 보인다.
 */
export function StandardPluginTools({
  listedTools,
  readOnlyTools,
}: {
  listedTools: number | null;
  readOnlyTools: number | null;
}) {
  return (
    <div className="space-y-1 text-sm" data-testid="standard-plugin-tools">
      <p>{STANDARD_PLUGIN_NOTICE}</p>
      {listedTools !== null ? (
        <p
          className="text-muted-foreground"
          data-testid="standard-plugin-tool-count"
        >
          마지막 확인에서 도구 {listedTools}개를 받았어요.
          {readOnlyTools
            ? ` 그 가운데 ${readOnlyTools}개는 읽기 전용이에요.`
            : ""}
        </p>
      ) : null}
    </div>
  );
}

/** 서비스가 알려 주지 않은 도구는 쓰지 않는다고 알린다. */
export function UndeclaredToolsNotice({ count }: { count: number }) {
  return count > 0 ? (
    <Notice variant="info" role="status" data-testid="connection-undeclared">
      이 서비스가 알려 주지 않은 도구 {count}개는 쓰지 않아요.
    </Notice>
  ) : null;
}
