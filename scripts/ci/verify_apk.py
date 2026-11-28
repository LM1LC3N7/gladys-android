#!/usr/bin/env python3
"""Policy gate for the built APK.

Checks what really ships, after R8, whatever the source looks like:
  * no Google proprietary SDK (GMS, Firebase, Play...) and no known tracker,
  * only the allowed permissions, sane SDK levels, size budget,
  * release hardening (not debuggable, no backup, no exported component,
    no global cleartext, no user CA trust),
  * WebView hardening (no JS bridge, no SSL error bypass, no remote debugging,
    no file-URL universal access, Safe Browsing / metrics opt-out),
  * no dynamic code loading, 16 KB alignment of native libs,
  * when signed: v2/v3 signature, no Google-encrypted dependency-info block.

Usage: python3 -I scripts/ci/verify_apk.py [--signed] path/to/app.apk
Policy values are read from config/ci.env. Exit code 1 on any error.
"""

from __future__ import annotations

import argparse
import os
import re
import shlex
import struct
import subprocess
import sys
import tempfile
import zipfile
from dataclasses import dataclass, field
from pathlib import Path

ROOT = Path(__file__).resolve().parents[2]
ANDROID_NS = "http://schemas.android.com/apk/res/android:"

# Class descriptor prefixes that must never ship (Google proprietary + trackers).
FORBIDDEN_CLASS_PREFIXES = {
    "Lcom/google/android/gms/": "Google Play Services",
    "Lcom/google/firebase/": "Firebase",
    "Lcom/google/android/play/": "Google Play Core",
    "Lcom/google/android/datatransport/": "Google Data Transport",
    "Lcom/google/android/ads/": "Google Ads",
    "Lcom/google/ads/": "Google Ads",
    "Lcom/google/mlkit/": "Google ML Kit",
    "Lcom/google/android/libraries/places/": "Google Places",
    "Lcom/google/android/recaptcha/": "Google reCAPTCHA",
    "Lcom/android/billingclient/": "Google Play Billing",
    "Lcom/android/installreferrer/": "Play Install Referrer",
    "Lcom/huawei/hms/": "Huawei Mobile Services",
    "Lcom/crashlytics/": "Crashlytics",
    "Lio/fabric/": "Fabric",
    "Lio/sentry/": "Sentry",
    "Lcom/bugsnag/": "Bugsnag",
    "Lcom/instabug/": "Instabug",
    "Lcom/facebook/": "Facebook SDK",
    "Lcom/appsflyer/": "AppsFlyer",
    "Lcom/adjust/sdk/": "Adjust",
    "Lio/branch/": "Branch",
    "Lcom/onesignal/": "OneSignal",
    "Lcom/microsoft/appcenter/": "App Center",
    "Lcom/amplitude/": "Amplitude",
    "Lcom/mixpanel/": "Mixpanel",
    "Lcom/segment/analytics/": "Segment",
    "Lcom/flurry/": "Flurry",
    "Lcom/newrelic/": "New Relic",
    "Lcom/datadog/": "Datadog",
    "Lcom/yandex/metrica/": "AppMetrica",
}

# Method references forbidden in release code: (descriptor fragment, reason, config flag that allows it).
FORBIDDEN_CALLS = [
    (
        "Landroid/webkit/WebView;.addJavascriptInterface:",
        "JS->native bridge exposed to web content",
        "ALLOW_JS_INTERFACE",
    ),
    ("Landroid/webkit/SslErrorHandler;.proceed:", "TLS errors bypassed (MITM)", None),
    ("Ldalvik/system/DexClassLoader;.<init>:", "dynamic code loading", None),
    ("Ldalvik/system/PathClassLoader;.<init>:", "dynamic code loading", None),
    ("Ldalvik/system/InMemoryDexClassLoader;.<init>:", "dynamic code loading", None),
    ("Ljava/lang/Runtime;.exec:", "shell command execution", None),
    ("Landroid/os/PowerManager$WakeLock;.acquire:", "wake lock (battery drain)", None),
    ("Landroid/app/AlarmManager;.setExactAndAllowWhileIdle:", "exact idle alarm (battery drain)", None),
    ("Landroid/app/AlarmManager;.setRepeating:", "repeating alarm (battery drain)", None),
]

# String constants / APK entries that betray an obfuscated Google SDK or tracker
# (R8 renames classes, but endpoints, service names and metadata files survive).
FORBIDDEN_STRINGS = {
    "com.google.android.gms": "Google Play Services",
    "com.google.firebase": "Firebase",
    "googleapis.com": "Google API endpoint",
    "app-measurement.com": "Firebase Analytics",
    "crashlytics": "Crashlytics",
    "google-analytics.com": "Google Analytics",
    "doubleclick.net": "Google Ads",
    "googlesyndication.com": "Google Ads",
}
FORBIDDEN_ENTRY_RE = re.compile(
    r"(^|/)(firebase-[\w-]+|play-services-[\w-]+|transport-[\w-]+)\.(properties|version)$"
    r"|^META-INF/com\.google\.(android\.gms|firebase)"
)

WARN_CALLS = [
    ("Landroid/util/Log;.", "android.util.Log in release (strip with -assumenosideeffects)"),
]

# Setters judged on the value really passed (last argument), found by a small
# constant analysis of the bytecode: (insecure values, what it means).
# A non-constant value is a warning, except for remote debugging: a runtime
# FLAG_DEBUGGABLE check is fine since the release is proven non-debuggable.
ARG_RULES = {
    "Landroid/webkit/WebView;.setWebContentsDebuggingEnabled:": ({1}, "WebView remote debugging enabled"),
    "Landroid/webkit/WebSettings;.setAllowUniversalAccessFromFileURLs:": ({1}, "file:// universal access"),
    "Landroid/webkit/WebSettings;.setAllowFileAccessFromFileURLs:": ({1}, "file:// cross-file access"),
    "Landroid/webkit/WebSettings;.setAllowFileAccess:": ({1}, "WebView file access"),
    "Landroid/webkit/WebSettings;.setAllowContentAccess:": ({1}, "WebView content:// access"),
    # MIXED_CONTENT_ALWAYS_ALLOW = 0, NEVER_ALLOW = 1, COMPATIBILITY_MODE = 2
    "Landroid/webkit/WebSettings;.setMixedContentMode:": ({0, 2}, "mixed content allowed"),
    "Landroid/webkit/WebSettings;.setGeolocationEnabled:": ({1}, "WebView geolocation"),
    "Landroid/webkit/WebSettings;.setJavaScriptCanOpenWindowsAutomatically:": ({1}, "pop-ups opened by scripts"),
}
DYNAMIC_OK = {"Landroid/webkit/WebView;.setWebContentsDebuggingEnabled:"}

# Opcodes that do not write their first register operand.
NON_WRITING = (
    "invoke",
    "if-",
    "goto",
    "return",
    "throw",
    "iput",
    "sput",
    "aput",
    "monitor",
    "fill-array",
    "packed-switch",
    "sparse-switch",
    "check-cast",
    "filled-new-array",
    "nop",
)
BRANCHING = ("if-", "goto", "packed-switch", "sparse-switch")


class ConstTracker:
    """Per-method register constants, trusted only with a single reaching definition."""

    insn_re = re.compile(r"\|[0-9a-f]{4}: (?P<op>[\w/-]+)(?: (?P<args>.*))?$")

    def __init__(self) -> None:
        self.values: dict[str, tuple[int | None, int]] = {}
        self.branches = 0

    def reset(self) -> None:
        self.values.clear()
        self.branches = 0

    def _assign(self, reg: str, value: int | None) -> None:
        if reg in self.values and self.values[reg][1] < self.branches:
            value = None  # redefined after a branch: several definitions may reach the use
        self.values[reg] = (value, self.branches)

    def value(self, reg: str) -> int | None:
        return self.values.get(reg, (None, 0))[0]

    def feed(self, line: str) -> tuple[str, str] | None:
        """Update state; return (op, args) for the instruction."""
        match = self.insn_re.search(line)
        if not match:
            return None
        op, args = match.group("op"), (match.group("args") or "")
        if op.startswith(BRANCHING):
            self.branches += 1
        first = args.split(",")[0].strip()
        if op.startswith(NON_WRITING) or not re.fullmatch(r"v\d+", first):
            return op, args
        const = re.search(r"#int (-?\d+)", args)
        if op.startswith("const") and const and "wide" not in op and "string" not in op and "class" not in op:
            self._assign(first, int(const.group(1)))
        elif op in ("move", "move/from16", "move/16"):
            self._assign(first, self.value(args.split(",")[1].strip()))
        else:
            self._assign(first, None)
        return op, args


def last_register(args: str) -> str | None:
    braces = re.search(r"\{([^}]*)\}", args)
    if not braces:
        return None
    regs = re.findall(r"v\d+", braces.group(1))
    if ".." in braces.group(1) and len(regs) == 2:
        return regs[1]
    return regs[-1] if regs else None


@dataclass
class Element:
    name: str
    attrs: dict[str, str] = field(default_factory=dict)
    children: list[Element] = field(default_factory=list)
    text: str = ""

    def iter(self, name: str):
        for child in self.children:
            if child.name == name:
                yield child
            yield from child.iter(name)

    def get(self, attr: str) -> str | None:
        return self.attrs.get(ANDROID_NS + attr)


class Report:
    def __init__(self) -> None:
        self.errors: list[str] = []
        self.warnings: list[str] = []
        self.passed: list[str] = []

    def check(self, ok: bool, success: str, failure: str) -> None:
        (self.passed.append(success) if ok else self.errors.append(failure))

    def warn(self, msg: str) -> None:
        self.warnings.append(msg)

    def emit(self) -> int:
        for msg in self.passed:
            print(f"  ok   {msg}")
        for msg in self.warnings:
            print(f"::warning title=APK policy::{msg}")
        for msg in self.errors:
            print(f"::error title=APK policy::{msg}")
        summary = os.environ.get("GITHUB_STEP_SUMMARY")
        if summary:
            with open(summary, "a", encoding="utf-8") as out:
                out.write("### APK policy\n\n")
                out.write("".join(f"- :x: {m}\n" for m in self.errors))
                out.write("".join(f"- :warning: {m}\n" for m in self.warnings))
                out.write("".join(f"- :white_check_mark: {m}\n" for m in self.passed))
                out.write("\n")
        print(f"\n{len(self.errors)} error(s), {len(self.warnings)} warning(s), {len(self.passed)} check(s) passed.")
        return 1 if self.errors else 0


def load_config() -> dict[str, str]:
    config: dict[str, str] = {}
    for raw_line in (ROOT / "config" / "ci.env").read_text(encoding="utf-8").splitlines():
        line = raw_line.strip()
        if not line or line.startswith("#") or "=" not in line:
            continue
        key, value = line.split("=", 1)
        parts = shlex.split(value)
        config[key.strip()] = parts[0] if parts else ""
    return config


def build_tool(name: str) -> str:
    sdk = os.environ.get("ANDROID_HOME") or os.environ.get("ANDROID_SDK_ROOT")
    if not sdk:
        sys.exit("ANDROID_HOME is not set")
    candidates = sorted(
        Path(sdk, "build-tools").glob(f"*/{name}"),
        key=lambda p: [int(x) if x.isdigit() else 0 for x in re.split(r"[.-]", p.parent.name)],
    )
    if not candidates:
        sys.exit(f"{name} not found in {sdk}/build-tools")
    return str(candidates[-1])


def run(*cmd: str) -> str:
    return subprocess.run(cmd, check=True, capture_output=True, text=True).stdout


def parse_xmltree(text: str) -> Element:
    """Parse `aapt2 dump xmltree` output into a small element tree."""
    root = Element("#document")
    stack: list[tuple[int, Element]] = [(-1, root)]
    attr_re = re.compile(r"^A: (?P<name>[^(=]+)(?:\([^)]*\))?=(?P<value>.*?)(?: \(Raw: .*\))?$")
    for raw in text.splitlines():
        indent = len(raw) - len(raw.lstrip())
        line = raw.strip()
        if line.startswith("E: "):
            element = Element(line[3:].split(" ", 1)[0])
            while stack[-1][0] >= indent:
                stack.pop()
            stack[-1][1].children.append(element)
            stack.append((indent, element))
        elif line.startswith("T: "):
            stack[-1][1].text += line[3:].strip().strip("'\"")
        elif line.startswith("A: "):
            match = attr_re.match(line)
            if match:
                value = match.group("value").strip()
                if len(value) >= 2 and value[0] == value[-1] == '"':
                    value = value[1:-1]
                stack[-1][1].attrs[match.group("name")] = value
    return root


def is_true(value: str | None) -> bool:
    return value is not None and value.lower() in {"true", "0xffffffff", "-1", "(type 0x12)0xffffffff"}


def is_false(value: str | None) -> bool:
    return value is not None and value.lower() in {"false", "0x0", "0", "(type 0x12)0x0"}


def check_manifest(manifest: Element, cfg: dict[str, str], report: Report) -> None:
    root = next(manifest.iter("manifest"))
    app = next(root.iter("application"))

    uses_sdk = next(root.iter("uses-sdk"), Element("uses-sdk"))
    target = int(uses_sdk.get("targetSdkVersion") or 0)
    minimum = int(uses_sdk.get("minSdkVersion") or 0)
    report.check(
        target >= int(cfg["MIN_TARGET_SDK"]), f"targetSdk {target}", f"targetSdk {target} < {cfg['MIN_TARGET_SDK']}"
    )
    report.check(minimum >= int(cfg["MIN_MIN_SDK"]), f"minSdk {minimum}", f"minSdk {minimum} < {cfg['MIN_MIN_SDK']}")

    allowed = set(cfg["ALLOWED_PERMISSIONS"].split())
    declared = {e.get("name") for tag in ("uses-permission", "uses-permission-sdk-23") for e in root.iter(tag)}
    declared.discard(None)
    # AGP adds this signature-level permission for receivers registered at runtime (targetSdk 33+): harmless.
    declared = {p for p in declared if not p.endswith(".DYNAMIC_RECEIVER_NOT_EXPORTED_PERMISSION")}
    extra = sorted(declared - allowed)
    report.check(
        not extra,
        f"permissions: {', '.join(sorted(declared)) or 'none'}",
        f"unexpected permission(s): {', '.join(extra)} (update ALLOWED_PERMISSIONS only with a reason)",
    )

    report.check(not is_true(app.get("debuggable")), "not debuggable", "android:debuggable=true")
    report.check(not is_true(app.get("testOnly")), "not testOnly", "android:testOnly=true")
    report.check(
        is_false(app.get("allowBackup")),
        "backup disabled (allowBackup=false)",
        "android:allowBackup must be false: the WebView session token would be backed up",
    )
    if is_true(app.get("usesCleartextTraffic")) and cfg["ALLOW_GLOBAL_CLEARTEXT"] != "true":
        report.errors.append("android:usesCleartextTraffic=true")

    allowed_exported = set(cfg["ALLOWED_EXPORTED"].split())
    for tag in ("activity", "activity-alias", "service", "receiver", "provider"):
        for comp in app.iter(tag):
            name = comp.get("name") or comp.get("targetActivity") or "?"
            if not is_true(comp.get("exported")):
                continue
            launcher = any(c.get("name") == "android.intent.category.LAUNCHER" for c in comp.iter("category"))
            if (tag in ("activity", "activity-alias") and launcher) or name in allowed_exported:
                report.passed.append(f"exported {tag} {name} (allowed)")
            else:
                report.errors.append(f"exported {tag} {name} (add to ALLOWED_EXPORTED only with a reason)")
            if tag == "provider" and comp.get("permission") is None:
                report.errors.append(f"exported provider {name} without permission")

    meta = {m.get("name"): m.get("value") for m in app.iter("meta-data")}
    google_meta = sorted(k for k in meta if k and k.startswith(("com.google.android.gms", "com.google.firebase")))
    report.check(not google_meta, "no Google meta-data", f"Google meta-data: {', '.join(google_meta)}")
    google_libs = sorted(
        lib.get("name") or "?" for lib in app.iter("uses-library") if (lib.get("name") or "").startswith("com.google")
    )
    report.check(not google_libs, "no Google shared library", f"Google uses-library: {', '.join(google_libs)}")
    if cfg["REQUIRE_WEBVIEW_NO_GOOGLE"] == "true":
        report.check(
            is_false(meta.get("android.webkit.WebView.EnableSafeBrowsing")),
            "WebView Safe Browsing (Google) disabled",
            'add <meta-data android:name="android.webkit.WebView.EnableSafeBrowsing" android:value="false"/>',
        )
        report.check(
            is_true(meta.get("android.webkit.WebView.MetricsOptOut")),
            "WebView metrics to Google opted out",
            'add <meta-data android:name="android.webkit.WebView.MetricsOptOut" android:value="true"/>',
        )

    if not is_true(app.get("enableOnBackInvokedCallback")):
        report.warn("android:enableOnBackInvokedCallback is not true (predictive back)")


def check_network_security(apk: zipfile.ZipFile, aapt2: str, cfg: dict[str, str], report: Report, tmp: Path) -> None:
    found = False
    for name in apk.namelist():
        if not (name.startswith("res/") and name.endswith(".xml")):
            continue
        tree = parse_xmltree(run(aapt2, "dump", "xmltree", "--file", name, str(tmp / "app.apk")))
        nsc = next(tree.iter("network-security-config"), None)
        if nsc is None:
            continue
        found = True
        for base in nsc.iter("base-config"):
            if is_true(base.attrs.get("cleartextTrafficPermitted")) and cfg["ALLOW_GLOBAL_CLEARTEXT"] != "true":
                report.errors.append("network security config: base-config permits cleartext")
        release_parts = [c for c in nsc.children if c.name != "debug-overrides"]
        trusts_user_ca = any(
            cert.attrs.get("src") == "user" for part in release_parts for cert in part.iter("certificates")
        )
        if trusts_user_ca and cfg.get("ALLOW_USER_CA") != "true":
            report.errors.append("network security config trusts user-installed CAs outside debug-overrides")
        for domain in cfg.get("STRICT_TLS_DOMAINS", "").split():
            configs = [dc for dc in nsc.iter("domain-config") if any(d.text == domain for d in dc.iter("domain"))]
            strict = bool(configs) and all(
                is_false(dc.attrs.get("cleartextTrafficPermitted"))
                and any(True for _ in dc.iter("trust-anchors"))
                and all(c.attrs.get("src") == "system" for c in dc.iter("certificates"))
                for dc in configs
            )
            report.check(
                strict,
                f"{domain}: HTTPS only, system CAs only",
                f"{domain} needs a domain-config with cleartextTrafficPermitted=false and only system trust anchors",
            )
        for override in nsc.iter("pin-set"):
            report.passed.append(f"certificate pinning present (expiration={override.attrs.get('expiration')})")
    report.passed.append(
        "network security config checked"
        if found
        else "no network security config (platform defaults: no cleartext, system CAs only)"
    )


def check_dex(apk: zipfile.ZipFile, dexdump: str, cfg: dict[str, str], report: Report, tmp: Path) -> None:
    dex_names = [n for n in apk.namelist() if re.fullmatch(r"classes\d*\.dex", n)]
    classes: set[str] = set()
    calls: set[str] = set()
    strings: set[str] = set()
    call_re = re.compile(r"(L[^;\s]+;\.[^:\s]+:)")
    string_re = re.compile(r'const-string(?:/jumbo)? [^,]+, "(.*)" // string@')
    arg_values: dict[str, set[int | None]] = {}
    tracker = ConstTracker()
    for name in dex_names:
        path = tmp / name
        path.write_bytes(apk.read(name))
        out = run(dexdump, "-d", str(path))
        for line in out.splitlines():
            if re.search(r"\|\[[0-9a-f]+\] ", line):  # start of a method body
                tracker.reset()
                continue
            insn = tracker.feed(line)
            if insn and insn[0].startswith("invoke"):
                for fragment in ARG_RULES:
                    if fragment in insn[1]:
                        reg = last_register(insn[1])
                        arg_values.setdefault(fragment, set()).add(tracker.value(reg) if reg else None)
            if "Class descriptor" in line:
                classes.add(line.split("'")[1])
            elif "const-string" in line:
                match = string_re.search(line)
                if match:
                    strings.add(match.group(1).lower())
            elif "invoke-" in line:
                match = call_re.search(line)
                if match:
                    calls.add(match.group(1))
    report.passed.append(f"{len(dex_names)} dex file(s), {len(classes)} classes")

    hits: dict[str, list[str]] = {}
    for cls in classes:
        for prefix, label in FORBIDDEN_CLASS_PREFIXES.items():
            if cls.startswith(prefix):
                hits.setdefault(label, []).append(cls)
    report.check(
        not hits,
        "no Google proprietary SDK / tracker classes",
        "forbidden SDK(s) bundled: "
        + "; ".join(f"{k} ({len(v)} classes, e.g. {v[0]})" for k, v in sorted(hits.items())),
    )

    leaked = sorted({label for needle, label in FORBIDDEN_STRINGS.items() for value in strings if needle in value})
    report.check(
        not leaked, "no Google / tracker string constants", f"string constants of forbidden SDK(s): {', '.join(leaked)}"
    )
    entries = sorted(n for n in apk.namelist() if FORBIDDEN_ENTRY_RE.search(n))
    report.check(not entries, "no Google SDK metadata files", f"Google SDK metadata files: {', '.join(entries[:5])}")

    for fragment, reason, flag in FORBIDDEN_CALLS:
        used = sorted(c for c in calls if c.startswith(fragment))
        if used and not (flag and cfg.get(flag) == "true"):
            report.errors.append(f"forbidden call {fragment.rstrip(':')}: {reason}")
    for fragment, reason in WARN_CALLS:
        if any(c.startswith(fragment) for c in calls):
            report.warn(reason)
    for fragment, values in sorted(arg_values.items()):
        bad, label = ARG_RULES[fragment]
        method = fragment.split(";.")[1].rstrip(":")
        if values & bad:
            report.errors.append(f"{label}: {method}({sorted(values & bad)}) in release code")
        elif None in values and fragment not in DYNAMIC_OK:
            report.warn(f"{method} called with a non-constant value: check it can never be insecure")
        elif None in values:
            report.passed.append(f"{method}: runtime value, release proven non-debuggable")
        else:
            report.passed.append(f"{method}: safe value")


def check_native(apk: zipfile.ZipFile, zipalign: str, apk_path: Path, report: Report) -> None:
    libs = [n for n in apk.namelist() if n.startswith("lib/") and n.endswith(".so")]
    if not libs:
        report.passed.append("no native library")
        return
    result = subprocess.run(
        [zipalign, "-c", "-P", "16", "4", str(apk_path)], capture_output=True, text=True, check=False
    )
    report.check(
        result.returncode == 0,
        f"{len(libs)} native lib(s), 16 KB aligned",
        "native libraries not 16 KB page aligned (required on Android 15+ 16 KB devices)",
    )


def signing_block_ids(apk_path: Path) -> set[int]:
    """IDs of the pairs inside the APK Signing Block (empty if unsigned / v1 only)."""
    data = apk_path.read_bytes()
    eocd = data.rfind(b"PK\x05\x06")
    if eocd < 0:
        return set()
    cd_offset = struct.unpack_from("<I", data, eocd + 16)[0]
    if data[cd_offset - 16 : cd_offset] != b"APK Sig Block 42":
        return set()
    size = struct.unpack_from("<Q", data, cd_offset - 24)[0]
    pos, end, ids = cd_offset - size, cd_offset - 24, set()  # pairs follow the leading size field
    while pos < end:
        length = struct.unpack_from("<Q", data, pos)[0]
        ids.add(struct.unpack_from("<I", data, pos + 8)[0])
        pos += 8 + length
    return ids


def check_signature(apk_path: Path, report: Report) -> None:
    apksigner = build_tool("apksigner")
    out = subprocess.run(
        [apksigner, "verify", "--verbose", "--print-certs", str(apk_path)], capture_output=True, text=True, check=False
    )
    report.check(out.returncode == 0, "signature verifies", f"apksigner verify failed: {out.stderr.strip()}")
    schemes = re.findall(r"Verified using v(\d(?:\.\d)?) scheme .*: true", out.stdout)
    report.check(
        any(s in {"2", "3", "3.1"} for s in schemes), f"signature schemes v{', v'.join(schemes)}", "no v2/v3 signature"
    )
    digest = re.search(r"certificate SHA-256 digest: ([0-9a-f]+)", out.stdout)
    if digest:
        report.passed.append(f"signing certificate SHA-256 {digest.group(1)}")
    ids = signing_block_ids(apk_path)
    report.check(
        0x504B4453 not in ids,
        "no dependency-info block (encrypted for Google)",
        "dependency metadata block present: set android.dependenciesInfo.includeInApk = false",
    )


def main() -> int:
    parser = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    parser.add_argument("apk", type=Path)
    parser.add_argument("--signed", action="store_true", help="also verify the signature")
    parser.add_argument("--expect-version", help="fail unless android:versionName equals this value")
    args = parser.parse_args()

    cfg = load_config()
    report = Report()
    aapt2, dexdump, zipalign = build_tool("aapt2"), build_tool("dexdump"), build_tool("zipalign")

    size_kib = args.apk.stat().st_size // 1024
    report.check(
        size_kib <= int(cfg["MAX_APK_KIB"]),
        f"size {size_kib} KiB",
        f"APK is {size_kib} KiB > budget {cfg['MAX_APK_KIB']} KiB",
    )

    with tempfile.TemporaryDirectory() as tmp_dir, zipfile.ZipFile(args.apk) as apk:
        tmp = Path(tmp_dir)
        (tmp / "app.apk").write_bytes(args.apk.read_bytes())
        manifest = parse_xmltree(run(aapt2, "dump", "xmltree", "--file", "AndroidManifest.xml", str(tmp / "app.apk")))
        check_manifest(manifest, cfg, report)
        if args.expect_version:
            actual = next(manifest.iter("manifest")).get("versionName")
            report.check(
                actual == args.expect_version,
                f"versionName {actual} matches the tag",
                f"versionName {actual!r} does not match the release tag {args.expect_version!r}",
            )
        check_network_security(apk, aapt2, cfg, report, tmp)
        check_dex(apk, dexdump, cfg, report, tmp)
        check_native(apk, zipalign, args.apk, report)
    if args.signed:
        check_signature(args.apk, report)
    return report.emit()


if __name__ == "__main__":
    sys.exit(main())
