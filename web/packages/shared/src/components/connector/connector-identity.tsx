import { ExternalLink, Plug } from "lucide-react";
import { CardDescription, CardTitle } from "../ui/card.tsx";
import {
  connectorIconSrc,
  connectorAppearanceLinkHref,
  type ConnectorSummary,
} from "../../lib/connection.ts";
import { cn } from "cn";

/** 플러그인 아이콘이다. 값이 없거나 모양이 틀리면 기본 아이콘을 그린다. `<img>` 로만 그려 SVG 안의 스크립트가 돌지 않게 한다. */
export function ConnectorIcon({
  icon,
  className,
}: {
  icon: string | null | undefined;
  className?: string;
}) {
  const src = connectorIconSrc(icon);
  if (src) {
    return (
      <img
        data-testid="connector-icon"
        src={src}
        alt=""
        className={cn("size-10 shrink-0 rounded-md object-contain", className)}
      />
    );
  }
  return (
    <span
      className={cn(
        "flex size-10 shrink-0 items-center justify-center rounded-md bg-muted text-muted-foreground",
        className,
      )}
    >
      <Plug
        data-testid="connector-icon-default"
        aria-hidden
        className="size-5"
      />
    </span>
  );
}

/** 서비스 소개 링크다. 카드마다 이름이 같으면 화면 낭독기가 구분하지 못해 제목을 덧붙인다. */
export function ConnectorLink({
  link,
  title,
  label = "공식 사이트",
  readme = false,
  testId,
  className,
}: {
  link: string | null | undefined;
  title: string;
  label?: string;
  readme?: boolean;
  testId?: string;
  className?: string;
}) {
  const href = connectorAppearanceLinkHref(link);
  if (!href) return null;
  return (
    <a
      data-testid={
        testId ?? (readme ? "connector-readme-link" : "connector-link")
      }
      href={href}
      target="_blank"
      rel="noopener noreferrer"
      className={cn(
        "touch-area inline-flex min-w-0 items-center gap-1 rounded-sm text-sm underline underline-offset-2 focus-visible:outline-2 focus-visible:outline-ring",
        className,
      )}
    >
      {label}
      <ExternalLink aria-hidden className="size-3.5 shrink-0" />
      <span className="sr-only">({title}, 새 탭)</span>
    </a>
  );
}

/** 개발자에게만 뜻 있는 정보(도구 수, 설명서 링크)를 접어 둔다. 일반 사용자는 펼치지 않아도 연결할 수 있다. */
export function ConnectorDetailsFold({
  children,
  className,
}: {
  children: React.ReactNode;
  className?: string;
}) {
  return (
    <details
      data-testid="connector-details"
      className={cn("min-w-0 text-sm", className)}
    >
      <summary className="touch-area w-fit cursor-pointer rounded-sm text-muted-foreground focus-visible:outline-2 focus-visible:outline-ring">
        자세히
      </summary>
      <div className="mt-6 space-y-3 pb-3">{children}</div>
    </details>
  );
}

/** 첫 링크의 이름이다. 직접 만든 서비스(`own`)는 사람들이 몰라 「서비스 열기」 로 부른다. */
export function linkLabel(kind: ConnectorSummary["linkKind"]): string {
  if (kind === "project") return "프로젝트 GitHub";
  if (kind === "own") return "서비스 열기";
  return "공식 사이트";
}

/** 공식 서비스나 프로젝트와 플러그인 설명서를 서로 다른 이름으로 연다. */
export function ConnectorLinks({
  connector,
  title,
  className,
}: {
  connector: ConnectorSummary | null | undefined;
  title: string;
  className?: string;
}) {
  if (
    !connector ||
    (!connectorAppearanceLinkHref(connector.link) &&
      !connectorAppearanceLinkHref(connector.readmeUrl))
  )
    return null;
  return (
    <div className={cn("flex min-w-0 flex-wrap gap-x-3 gap-y-6", className)}>
      <ConnectorLink
        link={connector.link}
        title={title}
        label={linkLabel(connector.linkKind)}
      />
      <ConnectorLink
        link={connector.readmeUrl}
        title={title}
        label="플러그인 README"
        readme
      />
    </div>
  );
}

/** 플러그인 버전 줄이다. 버전이 없으면 그리지 않는다. */
export function ConnectorVersion({
  version,
  className,
}: {
  version: string | null | undefined;
  className?: string;
}) {
  if (!version) return null;
  return (
    <p
      data-testid="connector-version"
      className={cn("text-sm text-muted-foreground", className)}
    >
      버전 {version}
    </p>
  );
}

/** 상세 화면의 머리다. 아이콘, 이름, 설명, 버전, 링크를 한 묶음으로 그린다. 버전은 접지 않고 이름 아래에 보인다. */
export function ConnectorHeading({
  connector,
  title,
}: {
  connector: ConnectorSummary | null | undefined;
  title: string;
}) {
  return (
    <div className="flex min-w-0 items-start gap-3">
      <ConnectorIcon icon={connector?.icon} />
      <div className="min-w-0 space-y-1 break-words">
        <CardTitle>{title}</CardTitle>
        {connector?.description ? (
          <CardDescription>{connector.description}</CardDescription>
        ) : null}
        <ConnectorVersion version={connector?.version} />
        {connectorAppearanceLinkHref(connector?.link) ||
        connectorAppearanceLinkHref(connector?.readmeUrl) ? (
          <ConnectorDetailsFold>
            <ConnectorLinks connector={connector} title={title} />
          </ConnectorDetailsFold>
        ) : null}
      </div>
    </div>
  );
}
