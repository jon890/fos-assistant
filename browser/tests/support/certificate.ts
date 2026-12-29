// https 합성 사이트가 쓰는 인증서다.

import { generateKeyPairSync, sign } from "node:crypto";

/** 하루짜리 자체 서명 인증서다. 브라우저 이미지에는 openssl 이 없어 X.509 의 DER 을 직접 적는다. */
export function certificate() {
  const { privateKey, publicKey } = generateKeyPairSync("ec", {
    namedCurve: "P-256",
  });
  const der = (tag: number, ...parts: (Buffer | string)[]) => {
    const body = Buffer.concat(parts.map((each) => Buffer.from(each)));
    const { length } = body;
    // 짧은 길이를 두 바이트로 적으면 DER 이 아니라 Chromium 이 받지 않는다
    const size =
      length < 128
        ? [length]
        : length < 256
          ? [0x81, length]
          : [0x82, length >> 8, length & 0xff];
    return Buffer.concat([Buffer.from([tag, ...size]), body]);
  };
  const time = (days: number) =>
    der(
      0x17,
      new Date(Date.now() + days * 86_400_000)
        .toISOString()
        .replace(/^..|[-:T]|\.\d+/g, ""),
    );
  const hex = (value: string) => Buffer.from(value, "hex");
  // ecdsa-with-SHA256
  const algorithm = der(0x30, der(0x06, hex("2a8648ce3d040302")));
  const commonName = der(
    0x30,
    der(0x06, hex("550403")),
    der(0x0c, "example.com"),
  );
  const name = der(0x30, der(0x31, commonName));
  const body = der(
    0x30,
    der(0xa0, der(0x02, hex("02"))),
    der(0x02, hex("01")),
    algorithm,
    name,
    der(0x30, time(-1), time(1)),
    name,
    publicKey.export({ type: "spki", format: "der" }),
  );
  const signature = der(0x03, hex("00"), sign("sha256", body, privateKey));
  const cert = der(0x30, body, algorithm, signature).toString("base64");
  return {
    key: privateKey.export({ type: "pkcs8", format: "pem" }),
    cert: `-----BEGIN CERTIFICATE-----\n${cert}\n-----END CERTIFICATE-----\n`,
  };
}
