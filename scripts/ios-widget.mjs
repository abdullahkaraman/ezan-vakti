// Run after tauri ios init. Keep the generated Xcode project disposable.
import { execFileSync } from "node:child_process";
import { cpSync, readFileSync, writeFileSync } from "node:fs";

const cwd = new URL("../src-tauri/gen/apple/", import.meta.url);
cpSync(new URL("../../icons/ios/", cwd), new URL("Assets.xcassets/AppIcon.appiconset/", cwd), { recursive: true });
const project = new URL("project.yml", cwd);
const version = JSON.parse(readFileSync(new URL("../package.json", import.meta.url))).version;
let spec = readFileSync(project, "utf8");
if (!spec.includes("  PrayerWidget:")) {
  const marker = "      - framework: libapp.a";
  if (!spec.includes(marker)) throw new Error("iOS app dependency list missing");
  spec = spec.replace(marker, `      - target: PrayerWidget
        embed: true
${marker}`);
  spec += `
  PrayerWidget:
    type: app-extension
    platform: iOS
    deploymentTarget: "16.2"
    sources:
      - path: ../../../ios-widget
    info:
      path: PrayerWidget/Info.plist
      properties:
        CFBundleDisplayName: Ezan Vakti
        CFBundleShortVersionString: "$(MARKETING_VERSION)"
        CFBundleVersion: "$(CURRENT_PROJECT_VERSION)"
        NSExtension:
          NSExtensionPointIdentifier: com.apple.widgetkit-extension
    settings:
      base:
        PRODUCT_BUNDLE_IDENTIFIER: com.abdullahkaraman.ezanvakti.PrayerWidget
        SWIFT_VERSION: "5.0"
        SKIP_INSTALL: YES
        APPLICATION_EXTENSION_API_ONLY: YES
        MARKETING_VERSION: "${version}"
        CURRENT_PROJECT_VERSION: "${version}"
`;
}
spec = spec.replace(/(MARKETING_VERSION|CURRENT_PROJECT_VERSION|CFBundleShortVersionString|CFBundleVersion): .*/g, `$1: "${version}"`);
writeFileSync(project, spec);
execFileSync("xcodegen", ["generate"], { cwd, stdio: "inherit" });
