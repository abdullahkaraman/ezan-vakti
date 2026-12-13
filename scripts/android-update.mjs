import { execFileSync } from "node:child_process";
import { createHash } from "node:crypto";
import { copyFileSync, mkdirSync, readFileSync, writeFileSync } from "node:fs";
import { join } from "node:path";

const [apk, previous, output] = process.argv.slice(2);
if (!output) throw new Error("Usage: node scripts/android-update.mjs signed.apk previous.apk output-directory");

function inspect(file) {
  const signature = execFileSync("apksigner", ["verify", "--print-certs", file], { encoding: "utf8" });
  const signer = signature.match(/certificate SHA-256 digest: ([0-9a-f]{64})/i)?.[1];
  const manifest = execFileSync("aapt", ["dump", "badging", file], { encoding: "utf8" });
  const match = manifest.match(/^package: name='com\.abdullahkaraman\.ezanvakti' versionCode='(\d+)' versionName='([^']+)'/m);
  if (!match || !signer || !manifest.includes("native-code: 'arm64-v8a'")) throw new Error("Unexpected APK");
  return { signer, versionCode: Number(match[1]), versionName: match[2] };
}

const old = inspect(previous);
const { signer, versionCode, versionName } = inspect(apk);
if (signer !== old.signer || versionCode <= old.versionCode) throw new Error("Signer changed or version did not increase");
const sha256 = createHash("sha256").update(readFileSync(apk)).digest("hex");
const url = "https://github.com/abdullahkaraman/ezan-vakti/releases/download/android-latest/Ezan-Vakti-arm64.apk";
mkdirSync(output, { recursive: true });
copyFileSync(apk, join(output, "Ezan-Vakti-arm64.apk"));
writeFileSync(join(output, "update.json"), JSON.stringify({ versionCode, versionName, sha256, url }, null, 2) + "\n");
