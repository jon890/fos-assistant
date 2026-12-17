// Hermes Docker CLI 에 필요한 경로만 전용 소켓으로 연다.
import { chmodSync, lstatSync, realpathSync, rmSync } from "node:fs";
import { createServer, request, type IncomingMessage } from "node:http";
import { join } from "node:path";
import type { Duplex } from "node:stream";

const ENGINE = "/var/run/docker.sock";
const SLOT_LABEL = "fos-local-sandbox-slot";
const MAX_BODY = 64 * 1024;
const ID = "[a-zA-Z0-9_.-]+";
const CONTAINER = new RegExp(
  `^/containers/(${ID})(/(?:json|start|stop|wait|attach|exec))?$`,
);
const EXEC = /^\/exec\/([a-f0-9]{64})\/(json|start)$/;
const HOST_FIELDS = new Set([
  "AutoRemove",
  "Binds",
  "CapAdd",
  "CapDrop",
  "CpuShares",
  "Init",
  "Memory",
  "NanoCpus",
  "NetworkMode",
  "PidsLimit",
  "SecurityOpt",
  "ShmSize",
  "Tmpfs",
]);
const CREATE_FIELDS = new Set([
  "AttachStderr",
  "AttachStdin",
  "AttachStdout",
  "Cmd",
  "Env",
  "HostConfig",
  "Image",
  "OpenStdin",
  "StdinOnce",
  "Tty",
  "User",
  "WorkingDir",
]);
const CAPS = new Set(["DAC_OVERRIDE", "CHOWN", "FOWNER", "SETUID", "SETGID"]);
const EXEC_FIELDS = new Set([
  "AttachStdin",
  "AttachStdout",
  "AttachStderr",
  "Cmd",
  "ConsoleSize",
  "DetachKeys",
  "Env",
  "Tty",
  "User",
  "WorkingDir",
]);
const TMPFS = new Map([
  ["/tmp", ["rw,nosuid,size=512m"]],
  ["/var/tmp", ["rw,noexec,nosuid,size=256m"]],
  ["/run", ["rw,noexec,nosuid,size=64m"]],
]);
// Hermes credential_files 가 현재 profile 의 컨테이너에 붙이는 스킬과 캐시 폴더다.
const PROFILE_MOUNTS = new Map([
  ["skills", "skills"],
  ["cache/documents", "document_cache"],
  ["cache/images", "image_cache"],
  ["cache/audio", "audio_cache"],
  ["cache/videos", "video_cache"],
  ["cache/screenshots", "browser_screenshots"],
  ["cache/web", "web_cache"],
  ["cache/delegation", "delegation_cache"],
  ["cache/spillover", "cache/spillover"],
  ["cache/pruned", "cache/pruned"],
  ["cache/generated", "cache/generated"],
  ["images", "images"],
  ["attachments", "attachments"],
  ["composer-pastes", "composer-pastes"],
]);

type Policy = { image: string; network: string; root: string };
type Json = Record<string, unknown>;
class SandboxContainerUnavailable extends Error {}

function object(value: unknown): value is Json {
  return typeof value === "object" && value !== null && !Array.isArray(value);
}

function parse(bytes: Buffer): unknown {
  try {
    return JSON.parse(bytes.toString());
  } catch {
    return null;
  }
}

function engineJson(route: string): Promise<Json | undefined> {
  return new Promise((resolve) => {
    const asked = request(
      { socketPath: ENGINE, path: route },
      async (answer) => {
        try {
          const value = parse(await read(answer, 256 * 1024));
          resolve(
            answer.statusCode === 200 && object(value) ? value : undefined,
          );
        } catch {
          resolve(undefined);
        }
      },
    );
    asked.on("error", () => resolve(undefined));
    asked.end();
  });
}

async function read(
  message: IncomingMessage,
  limit = MAX_BODY,
): Promise<Buffer> {
  const chunks: Buffer[] = [];
  let size = 0;
  for await (const chunk of message) {
    size += chunk.length;
    if (size > limit) throw new Error("Docker 요청 본문이 너무 크다");
    chunks.push(chunk);
  }
  return Buffer.concat(chunks);
}

/** upgrade event 의 head 와 socket 에서 요청 본문만 소비하고 뒤따른 터널 바이트를 돌려준다. */
export function readUpgradeBody(
  client: Duplex,
  head: Buffer,
  length: number,
): Promise<{ body: Buffer; pending: Buffer }> {
  return new Promise((resolve, reject) => {
    const chunks: Buffer[] = [];
    let size = 0;
    let pending = Buffer.alloc(0);

    const finish = () => {
      client.pause();
      client.off("data", onData);
      client.off("error", onError);
      client.off("end", onEnd);
      client.off("close", onClose);
      resolve({ body: Buffer.concat(chunks, length), pending });
    };
    const fail = () => {
      client.off("data", onData);
      client.off("error", onError);
      client.off("end", onEnd);
      client.off("close", onClose);
      reject(new Error("Docker upgrade 요청 본문이 끝나기 전에 연결이 닫혔다"));
    };
    const take = (chunk: Buffer) => {
      const used = chunk.subarray(0, Math.min(length - size, chunk.length));
      if (used.length > 0) chunks.push(used);
      size += used.length;
      if (chunk.length > used.length)
        pending = Buffer.concat([pending, chunk.subarray(used.length)]);
      if (size === length) finish();
    };
    const onData = (chunk: Buffer) => take(chunk);
    const onError = (error: Error) => {
      client.off("data", onData);
      client.off("end", onEnd);
      client.off("close", onClose);
      reject(error);
    };
    const onEnd = () => fail();
    const onClose = () => fail();

    if (length === 0) {
      pending = head;
      finish();
      return;
    }
    take(head);
    if (size === length) return;
    client.on("data", onData);
    client.on("error", onError);
    client.on("end", onEnd);
    client.on("close", onClose);
    client.resume();
  });
}

function hostBind(
  bind: unknown,
  root: string,
  profile: unknown,
): string | undefined {
  if (typeof bind !== "string") return;
  const [requested, target, mode = "rw", ...extra] = bind.split(":");
  if (!target || extra.length) return;
  // Hermes CLI 가 보낸 컨테이너 안 경로를 Docker 호스트가 읽을 경로로 바꾼다.
  const source = requested.startsWith("/opt/data/profiles/")
    ? `${root}/hermes-home/${requested.slice("/opt/data/".length)}`
    : requested.startsWith("/data/skills/")
      ? `${root}/skills/${requested.slice("/data/skills/".length)}`
      : requested;
  if (!source.startsWith(`${root}/`)) return;
  const relative = source.slice(root.length + 1);
  const match = relative.match(
    /^(workspaces|sandbox-homes|attachments|skills|connectors|connector-output|hermes-home)\/(.+)$/,
  );
  if (!match) return;
  const [, kind, child] = match;
  const profileMount = target.startsWith("/root/.hermes/")
    ? target.slice("/root/.hermes/".length)
    : "";
  const legacy = PROFILE_MOUNTS.get(profileMount);
  const skillVersion = child.match(/^([\w.-]+)\/(v[0-9]{13}-[a-z0-9]{4})$/);
  const externalSkill =
    kind === "skills" &&
    typeof profile === "string" &&
    /^[\w.-]+$/.test(profile) &&
    skillVersion?.[1] === profile &&
    /^external_skills\/[0-9]+$/.test(profileMount) &&
    mode === "ro";
  const allowed =
    (kind === "workspaces" &&
      /^(?:a|u)\d+$/.test(child) &&
      target === "/workspace" &&
      mode === "rw") ||
    (kind === "sandbox-homes" &&
      /^docker\/[\w.-]+\/home$/.test(child) &&
      target === "/root" &&
      mode === "rw") ||
    (kind === "attachments" &&
      /^users\/[a-f0-9]{64}$/.test(child) &&
      target === `/data/attachments/${child}` &&
      mode === "ro") ||
    (kind === "skills" &&
      /^[\w.-]+$/.test(child) &&
      target === `/data/skills/${child}` &&
      mode === "ro") ||
    externalSkill ||
    (kind === "connectors" &&
      /^[\w.-]+$/.test(child) &&
      target === `/data/connectors/${child}` &&
      mode === "ro") ||
    (kind === "connector-output" &&
      /^users\/[a-f0-9]{64}\/[\w.-]+$/.test(child) &&
      target === source &&
      mode === "ro") ||
    (kind === "hermes-home" &&
      typeof profile === "string" &&
      /^[\w.-]+$/.test(profile) &&
      legacy !== undefined &&
      (child === `profiles/${profile}/${profileMount}` ||
        child === `profiles/${profile}/${legacy}`) &&
      mode === "ro");
  if (!allowed) return;
  try {
    if (realpathSync(source) === source && lstatSync(source).isDirectory()) {
      if (externalSkill && !lstatSync(join(source, ".published")).isFile())
        return;
      return source === requested ? bind : `${source}:${target}:${mode}`;
    }
  } catch {
    return;
  }
}

/** 실행 공간 생성 본문에 슬롯 라벨을 붙인다. Hermes 의 짧은 cgroup 확인도 같은 망 안에서 돈다. */
export function sandboxCreate(
  value: unknown,
  policy: Policy,
): Json | undefined {
  if (
    !object(value) ||
    value.Image !== policy.image ||
    !object(value.HostConfig)
  )
    return;
  const host = value.HostConfig;
  if (
    host.Privileged ||
    host.PidMode ||
    host.IpcMode ||
    host.UsernsMode ||
    host.PublishAllPorts ||
    (Array.isArray(host.Devices) && host.Devices.length > 0) ||
    (Array.isArray(host.Mounts) && host.Mounts.length > 0) ||
    (host.CapAdd != null &&
      (!Array.isArray(host.CapAdd) ||
        host.CapAdd.some((cap) => !CAPS.has(cap)))) ||
    (host.Tmpfs != null &&
      (!object(host.Tmpfs) ||
        Object.entries(host.Tmpfs).some(
          ([target, options]) =>
            typeof options !== "string" ||
            !TMPFS.get(target)?.includes(options),
        ))) ||
    (host.SecurityOpt != null &&
      JSON.stringify(host.SecurityOpt) !== '["no-new-privileges"]')
  )
    return;
  const labels = object(value.Labels) ? value.Labels : {};
  const profile = labels["fos-sandbox-profile"];
  const binds = host.Binds ?? [];
  if (!Array.isArray(binds)) return;
  const hostBinds = binds.map((bind: unknown) =>
    hostBind(bind, policy.root, profile),
  );
  if (hostBinds.some((bind) => bind === undefined)) return;

  const probe =
    host.AutoRemove === true &&
    binds.length === 0 &&
    JSON.stringify(value.Cmd) === '["sleep","0"]' &&
    ["default", "bridge"].includes(String(host.NetworkMode));
  if (
    !probe &&
    (host.NetworkMode !== policy.network ||
      labels["hermes-agent"] !== "1" ||
      typeof profile !== "string")
  )
    return;
  return {
    ...Object.fromEntries(
      Object.entries(value).filter(([key]) => CREATE_FIELDS.has(key)),
    ),
    Labels: { ...labels, [SLOT_LABEL]: policy.network },
    // CLI 가 보내는 기본값 중 호스트에서 허락한 필드만 다시 직렬화한다.
    HostConfig: {
      ...Object.fromEntries(
        Object.entries(host).filter(([key]) => HOST_FIELDS.has(key)),
      ),
      NetworkMode: policy.network,
      Binds: hostBinds,
      SecurityOpt: ["no-new-privileges"],
      CapDrop: ["ALL"],
    },
  };
}

async function scopedId(
  id: string,
  network: string,
): Promise<string | undefined> {
  const state = await engineJson(`/containers/${id}/json`);
  const config = state?.Config;
  if (
    object(config) &&
    object(config.Labels) &&
    config.Labels[SLOT_LABEL] === network &&
    typeof state?.Id === "string" &&
    /^[a-f0-9]{64}$/.test(state.Id)
  )
    return state.Id;
}

/** Docker CLI의 지도 형식과 API의 배열 형식 모두 기존 조건에 슬롯 라벨을 더한다. */
export function scopedSandboxListUrl(
  raw: string,
  network: string,
): string | undefined {
  const url = new URL(raw, "http://docker");
  const filters: unknown = JSON.parse(url.searchParams.get("filters") ?? "{}");
  if (!object(filters)) return;
  const labels = filters.label ?? {};
  const scope = `${SLOT_LABEL}=${network}`;
  if (Array.isArray(labels)) {
    filters.label = [...labels, scope];
  } else if (
    object(labels) &&
    Object.values(labels).every((value) => value === true)
  ) {
    filters.label = { ...labels, [scope]: true };
  } else {
    return;
  }
  url.searchParams.set("filters", JSON.stringify(filters));
  return url.pathname + url.search;
}

async function destination(
  method: string,
  raw: string,
  policy: Policy,
): Promise<string | undefined> {
  const [path] = raw.split("?");
  const route = path.replace(/^\/v\d+\.\d+(?=\/)/, "");
  if (route === "/_ping" && (method === "HEAD" || method === "GET")) return raw;
  if (
    method === "GET" &&
    ["/version", "/info", `/images/${policy.image}/json`].includes(route)
  )
    return raw;
  if (method === "POST" && route === "/containers/create") return raw;
  if (method === "GET" && route === "/containers/json")
    return scopedSandboxListUrl(raw, policy.network);
  const exec = route.match(EXEC);
  if (exec && (exec[2] === "json" ? method === "GET" : method === "POST")) {
    const info = await engineJson(`/exec/${exec[1]}/json`);
    if (
      typeof info?.ContainerID === "string" &&
      /^[a-f0-9]{64}$/.test(info.ContainerID) &&
      (await scopedId(info.ContainerID, policy.network))
    )
      return raw;
    throw new SandboxContainerUnavailable();
  }
  const container = route.match(CONTAINER);
  if (!container) return;
  const [, id, operation = ""] = container;
  if (
    !(method === "GET" && operation === "/json") &&
    !(method === "DELETE" && operation === "") &&
    !(
      method === "POST" &&
      ["/start", "/stop", "/wait", "/attach", "/exec"].includes(operation)
    )
  )
    return;
  const actual = await scopedId(id, policy.network);
  if (!actual) throw new SandboxContainerUnavailable();
  return raw.replace(`/containers/${id}`, `/containers/${actual}`);
}

function safeExecCreate(body: Buffer): Buffer | undefined {
  const value = parse(body);
  if (!object(value) || value.Privileged === true) return;
  return Buffer.from(
    JSON.stringify(
      Object.fromEntries(
        Object.entries(value).filter(([key]) => EXEC_FIELDS.has(key)),
      ),
    ),
  );
}

/** CLI 의 exec/attach 는 HTTP 전환 뒤 표준 입출력을 같은 연결로 주고받는다. */
async function upgrade(
  incoming: IncomingMessage,
  client: Duplex,
  head: Buffer,
  policy: Policy,
) {
  client.on("error", () => client.destroy());
  const deny = () =>
    client.end(
      "HTTP/1.1 403 Forbidden\r\nConnection: close\r\nContent-Length: 0\r\n\r\n",
    );
  const raw = incoming.url ?? "";
  if (
    incoming.method !== "POST" ||
    incoming.headers.upgrade !== "tcp" ||
    !/^(?:\/v\d+\.\d+)?\/(?:exec\/[a-f0-9]{64}\/start|containers\/[a-zA-Z0-9_.-]+\/attach)$/.test(
      raw.split("?")[0],
    )
  )
    return deny();
  const length = Number(incoming.headers["content-length"] ?? "0");
  if (
    incoming.headers["transfer-encoding"] ||
    !Number.isSafeInteger(length) ||
    length < 0 ||
    length > MAX_BODY
  )
    return deny();
  client.pause();
  const target = await destination("POST", raw, policy);
  if (!target || client.destroyed) return deny();
  // upgrade 이벤트는 HTTP 본문을 IncomingMessage 대신 head와 원시 socket에 준다.
  const { body, pending } = await readUpgradeBody(client, head, length);
  if (body.length !== length) return deny();

  const sent = request(
    {
      socketPath: ENGINE,
      method: "POST",
      path: target,
      headers: {
        connection: "Upgrade",
        upgrade: "tcp",
        "content-type": "application/json",
        "content-length": body.length,
      },
    },
    (answer) => {
      answer.resume();
      client.end(
        `HTTP/1.1 ${answer.statusCode ?? 502} Docker\r\nConnection: close\r\nContent-Length: 0\r\n\r\n`,
      );
    },
  );
  sent.on("upgrade", (answer, upstream, initial) => {
    client.write(`HTTP/1.1 ${answer.statusCode} Switching Protocols\r\n`);
    for (const [name, value] of Object.entries(answer.headers))
      client.write(`${name}: ${value}\r\n`);
    client.write("\r\n");
    client.write(initial);
    upstream.write(pending);
    upstream.on("error", () => client.destroy());
    client.on("close", () => upstream.destroy());
    client.pipe(upstream).pipe(client);
  });
  sent.on("error", () => client.destroy());
  sent.end(body);
}

export function startSandboxProxy(socket: string, policy: Policy): void {
  rmSync(socket, { force: true });
  const server = createServer(async (incoming, outgoing) => {
    try {
      const method = incoming.method ?? "";
      const raw = incoming.url ?? "";
      const target = await destination(method, raw, policy);
      if (!target) {
        outgoing.writeHead(403).end();
        return;
      }
      let body = await read(incoming);
      const route = target.split("?")[0].replace(/^\/v\d+\.\d+(?=\/)/, "");
      if (method === "POST" && route === "/containers/create") {
        const value = sandboxCreate(parse(body), policy);
        if (!value) {
          outgoing.writeHead(403).end();
          return;
        }
        body = Buffer.from(JSON.stringify(value));
      }
      if (method === "POST" && /^\/containers\/[^/]+\/exec$/.test(route)) {
        const safe = safeExecCreate(body);
        if (!safe) {
          outgoing.writeHead(403).end();
          return;
        }
        body = safe;
      }
      if (
        body.length > 0 &&
        route !== "/containers/create" &&
        !/^\/(?:containers\/[^/]+\/exec|exec\/[a-f0-9]{64}\/start)$/.test(route)
      ) {
        outgoing.writeHead(403).end();
        return;
      }
      const sent = request(
        {
          socketPath: ENGINE,
          method,
          path: target,
          headers: {
            "content-type": "application/json",
            "content-length": body.length,
          },
        },
        (answer) => {
          outgoing.writeHead(answer.statusCode ?? 502, answer.headers);
          outgoing.flushHeaders();
          answer.pipe(outgoing);
        },
      );
      sent.on("error", () => outgoing.writeHead(502).end());
      sent.end(body);
    } catch (error) {
      if (error instanceof SandboxContainerUnavailable) {
        outgoing
          .writeHead(404, { "content-type": "application/json" })
          .end(JSON.stringify({ message: "No such container" }));
        return;
      }
      outgoing.writeHead(400).end();
    }
  });
  server.on("upgrade", (incoming, socket, head) => {
    void upgrade(incoming, socket, head, policy).catch(() => socket.destroy());
  });
  server.listen(socket, () => chmodSync(socket, 0o666));
}
