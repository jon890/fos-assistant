import { execFileSync } from "node:child_process";
import { mkdtempSync, readFileSync, rmSync, writeFileSync } from "node:fs";
import { tmpdir } from "node:os";
import { join } from "node:path";
import { X509Certificate } from "node:crypto";

/** 매 검사에서 합성 사이트에만 쓸 인증서를 발급하고 브라우저 컨테이너에 설치할 공개 CA 정책을 만든다. */
export function probeTls() {
  const folder = mkdtempSync(join(tmpdir(), "browser-probe-tls-"));
  const file = (name: string) => join(folder, name);
  const openssl = (args: string[]) =>
    execFileSync("openssl", args, {
      cwd: folder,
      stdio: ["ignore", "ignore", "pipe"],
    });
  const cleanup = () => rmSync(folder, { recursive: true, force: true });
  try {
    openssl([
      "req",
      "-x509",
      "-newkey",
      "rsa:2048",
      "-nodes",
      "-days",
      "1",
      "-keyout",
      "ca.key",
      "-out",
      "ca.crt",
      "-subj",
      "/CN=Probe CA",
      "-addext",
      "basicConstraints=critical,CA:TRUE",
    ]);
    openssl([
      "req",
      "-newkey",
      "rsa:2048",
      "-nodes",
      "-keyout",
      "site.key",
      "-out",
      "site.csr",
      "-subj",
      "/CN=site1.test",
    ]);
    writeFileSync(
      file("extensions"),
      "subjectAltName=DNS:site1.test\nextendedKeyUsage=serverAuth\nbasicConstraints=CA:FALSE\n",
    );
    openssl([
      "x509",
      "-req",
      "-days",
      "1",
      "-in",
      "site.csr",
      "-CA",
      "ca.crt",
      "-CAkey",
      "ca.key",
      "-CAcreateserial",
      "-extfile",
      "extensions",
      "-out",
      "site.crt",
    ]);
    const policy = file("probe-ca.json");
    const cert = new X509Certificate(readFileSync(file("ca.crt")));
    writeFileSync(
      policy,
      JSON.stringify({ CACertificates: [cert.raw.toString("base64")] }),
      { mode: 0o644 },
    );
    return {
      policy,
      credentials: JSON.stringify({
        key: readFileSync(file("site.key"), "utf8"),
        cert: readFileSync(file("site.crt"), "utf8"),
      }),
      cleanup,
    };
  } catch (error) {
    cleanup();
    throw error;
  }
}
