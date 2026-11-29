---
name: secondscreen-audit
description: >-
  Performs a strict, read-only, industry-standard code quality, security,
  protocol compliance, concurrency, performance, supply-chain/SCA, and Android
  engineering audit of the SecondScreen codebase. Use this skill when the user
  asks to review or audit code quality, security, data leaks, unnecessary
  storage, protocol compliance (RTSP/RTP/MPEG-TS/MICE/UIBC/HIDC), concurrency/races,
  dependencies/CVEs/SCA, or production readiness across the repository.
---

# SecondScreen Industry-Standard Code, Security & Protocol Audit

Run a rigorous, evidence-based, **read-only** audit of `app/src/main`, `app/src/test`, Gradle build configuration, and Android manifest/resources against:
- **OWASP MASVS v2** (`MASVS-STORAGE`, `MASVS-NETWORK`, `MASVS-PLATFORM`, `MASVS-CODE`)
- **Google Android App Quality & Security Guidelines**
- **Kotlin Coding Conventions & Structured Concurrency**
- **Authoritative Streaming & Display Specs:** Wi-Fi Display (WFD) v1.1.0, `[MS-WFDPE]`, `[MS-MICE]`, RFC 2326 (RTSP), RFC 3550 / 2250 (RTP/MPEG-TS), ISO/IEC 13818-1 (MPEG-TS), ISO/IEC 14496-3 (ADTS/AAC), and USB HID Digitizer specs.

---

## Mandatory Ground Rules

1. **Read-Only Audit:** Never modify source files or write unnecessary temporary/scratch files during an audit.
2. **Minimal Fixes Only:** Never recommend architectural rewrites or unnecessary abstractions/storage when a small, targeted root-cause fix is sufficient.
3. **Zero Unverified Claims:** Follow every rule in **Section 13 (AI Audit Reliability & Evidence Rules)** and classify every finding using **Section 15**.

---

## Audit Checklist (15 Sections)

### 1. Build, Lint & Release Baseline
- Run `./gradlew.bat test`, `./gradlew.bat lint`, `./gradlew.bat assembleDebug`, and `./gradlew.bat assembleRelease` (if any command cannot run, report `NOT RUN` with the exact reason).
- Inspect `app/build.gradle.kts`, `build.gradle.kts`, `settings.gradle.kts`, `gradle/libs.versions.toml`, `proguard-rules.pro`, and `app/src/main/AndroidManifest.xml`:
  - `isMinifyEnabled`, `isShrinkResources`, debuggable vs. release separation, and signing config hygiene.
  - Compiler, Kotlin, and Lint warnings or errors.

### 2. Code Security & API / Protocol Hardening (OWASP MASVS-NETWORK & MASVS-PLATFORM)
Audit `RtspServer.kt`, `MiceServer.kt`, `MiceDiscoveryService.kt`, `RtpReceiver.kt`, `TsDemuxer.kt`, `UibcProtocol.kt`, `UibcManager.kt`, `WfdShellHelper.kt`, `P2pDiagnostics.kt`, and `SecondScreenService.kt`:
- **Untrusted Input Validation:** Bounds on headers, frame sizes, lengths, integer overflow/signedness bugs (RTSP, MICE binary frames, MPEG-TS PAT/PMT/PES, ADTS, UIBC/HIDC, mDNS TXT).
- **DoS & Resource Exhaustion:** Socket `soTimeout`, read/connect timeouts, bounded parser loops, bounded queues, connection limits, and cleanup in `finally` blocks.
- **API & Trust Boundaries:** Source IP verification, socket bind scope (`0.0.0.0` vs. P2P/LAN interface), unauthenticated control endpoints, reflection/shell API safety (`WfdShellHelper.kt`), and Intent/Binder/BroadcastReceiver exposure.

### 3. Zero Sensitive Data Leakage (OWASP MASVS-STORAGE & Logging)
Audit all logging (`Log.*`), exports (`DiagnosticExporter.kt`), UI telemetry (`DeveloperScreen.kt`, `HomeScreen.kt`), network advertisements, and error messages:
- Verify no sensitive data leaks in release builds (IP addresses, MAC addresses, device/container UUIDs, PC hostnames, Wi-Fi/P2P state, raw packet dumps, stack traces, or internal system paths).
- Verify verbose/debug logging is gated on `BuildConfig.DEBUG` or redacted/sanitized in release.
- Check for sensitive data exposed via clipboard, system share intents, notifications, or uncaught exception messages.

### 4. No Unnecessary Storage & No Unnecessary Code
- **Storage Audit (`MASVS-STORAGE`):** Verify the app does NOT write unnecessary files, caches, temp buffers, databases, `SharedPreferences`, or external storage artifacts, and that `allowBackup`, `backup_rules.xml`, and `data_extraction_rules.xml` never retain sensitive runtime data.
- **Code Minimalism:** Flag dead code, unused classes/methods, redundant helpers, duplicated logic (DRY), unnecessary allocations in hot loops, and over-complicated abstractions.

### 5. Jetpack Compose & UI Code Quality
Audit `MainActivity.kt` and `ui/*.kt`:
- Recomposition performance (unstable parameters, heavy work in composition scope, missing `remember` / `derivedStateOf`).
- Side-effect correctness (`LaunchedEffect`, `DisposableEffect`, listener cleanup on `SurfaceView`).
- Accessibility, touch target sizing, hardcoded strings vs. `strings.xml`, tablet/portrait responsiveness, and gesture conflicts.

### 6. Test Coverage & Verification Gaps
Audit `app/src/test/java/com/example/pad2display/*.kt`:
- Missing negative/security/boundary tests (malformed headers, oversized payloads, truncated TS/ADTS/MICE/UIBC packets, spoofed source IPs, disconnect/timeout recovery).
- Test determinism (flaky timing, real sleeps/sockets, weak assertions).

### 7. Architecture and Design Quality
Review for:
- Separation of concerns, SOLID principles where appropriate, unnecessary abstractions, circular dependencies, tight coupling, duplicated state, dead/unreachable code, redundant helpers, unnecessary singletons, incorrect resource ownership, and excessive class responsibilities.
- Inspect relationships across `MainActivity`, state holders/ViewModels, `SecondScreenService`, network components, `RtspServer`, `RtpReceiver`, `TsDemuxer`, `VideoDecoder`, `AudioPlayer`, and UIBC components.
- Do not recommend architectural rewrites when a small targeted fix is sufficient.

### 8. Protocol Specification Compliance
Verify implementation against authoritative specifications (`WFD v1.1.0`, `[MS-WFDPE]`, `[MS-MICE]`, `RFC 2326`, `RFC 3550/2250`, `ISO/IEC 13818-1`, `ISO/IEC 14496-3 ADTS`, `USB HID`):
- Inspect: RTSP message parsing and state transitions; RTP packet parsing, sequence numbers, and timestamps; MPEG-TS packet structure and continuity counters; H.264/H.265 depacketization; ADTS and AAC framing; mDNS and DNS-SD behavior; MICE protocol framing; UIBC/HIDC packet formats.
- Check: partial TCP reads, multiple messages in one read, malformed messages, duplicate messages, out-of-order packets, sequence number rollover, invalid lengths, unsupported capabilities, invalid protocol state transitions, and connection termination during parsing.
- Do not claim protocol compliance based solely on passing unit tests. Document the relevant specification and exact behavior being evaluated.

### 9. Advanced Concurrency and Race Conditions
Inspect:
- Concurrent connection attempts, disconnect during negotiation, service shutdown during socket reads, surface destruction during decoding, decoder reinitialization, concurrent resource release, stale callbacks, old session events updating new session state, shared mutable buffers, atomic state transitions, mutex correctness, deadlocks, thread starvation, and cancellation propagation (`CancellationException` must never be swallowed).
- Verify that resources (`Socket`, `ServerSocket`, `DatagramSocket`, `MediaCodec`, `AudioTrack`, `Surface`, `MulticastLock`, `WakeLock`, `NetworkCallback`, `BroadcastReceiver`) cannot be accidentally released twice or accessed after shutdown.

### 10. Android Platform and API Compatibility
Inspect:
- `minSdk`, `targetSdk`, and `compileSdk`; runtime permissions; Android API-level differences; foreground service restrictions; notification permission; background execution restrictions; Wi-Fi and Wi-Fi Direct APIs; exported components; `PendingIntent` mutability; `BroadcastReceiver` registration (`RECEIVER_EXPORTED` / `RECEIVER_NOT_EXPORTED`); network security configuration; cleartext traffic configuration; scoped storage; backup behavior; and deprecated API usage.
- Only report deprecated API usage when it has a meaningful compatibility, security, or maintenance impact.

### 11. Dependency and Supply-Chain Security (SCA)
Read and execute the full **Software Composition Analysis (SCA)** protocol in [SCA Audit Guide](./references/sca-audit.md):
- Enumerate all direct, transitive, build/plugin, debug/test, JAR/AAR/native `.so`, vendored, and APK-bundled dependencies.
- Validate exact `group:artifact:version` against OSV.dev, GHSA, NVD/CVE, and Android security advisories; verify affected version ranges and code reachability (never report name-only matches).
- Check repository trust, dynamic versions (`+`/`SNAPSHOT`), deprecated/abandoned packages, licenses, unnecessary permissions/telemetry/native code, and Gradle dependency locking + SHA-256 verification.
- Report every finding with full SCA evidence (CVE/GHSA/OSV ID, advisory URL, CVSS, affected/fixed range, reachability, risk) and classify the final SCA verdict as `PASS`, `CONDITIONAL PASS`, `FAIL`, or `INCOMPLETE`. Only report tools (`osv-scanner`, `dependencyInsight`, OWASP Dependency-Check, etc.) that actually ran.

### 12. Real-Time Streaming Performance
Prioritize hot paths in `RtpReceiver`, `TsDemuxer`, `VideoDecoder`, and `AudioPlayer`. Inspect:
- RTP packet loss and reordering, jitter and buffering, backpressure, queue capacity, frame dropping, decoder starvation, decoder backlog, audio/video synchronization, timestamp rollover, clock drift, surface rendering, garbage collection, memory growth, CPU usage, and thermal throttling.
- Report unnecessary allocations only when verified in the actual implementation. Distinguish source-level observations from profiler-confirmed performance problems.

### 13. AI Audit Reliability and Evidence Rules (Mandatory)
1. Every finding must have an exact file path and line number.
2. Read surrounding code before reporting a finding.
3. Trace the relevant execution path.
4. Verify whether another component already mitigates the issue.
5. Never invent code, line numbers, dependencies, tool output, or test results.
6. Never claim a command passed unless it was actually executed successfully.
7. Distinguish confirmed defects from theoretical risks.
8. Distinguish security issues from code quality recommendations.
9. Do not duplicate findings with the same root cause.
10. Do not recommend unnecessary abstractions or refactoring.
11. If evidence is insufficient, use `NEEDS INVESTIGATION`.
12. If hardware testing is unavailable, use `REQUIRES DEVICE TEST`.
13. If Windows testing is unavailable, use `REQUIRES WINDOWS TEST`.
14. If a command cannot run, report `NOT RUN` with the reason.
15. Never modify source files during a read-only audit.

### 14. Regression and Change Impact Analysis
For every `CONFIRMED` finding, identify:
- Affected component, root cause, triggering condition, potentially affected components, existing test coverage, whether the issue can cause regression elsewhere, minimal targeted fix, and required regression test.
- Prioritize fixes that address the root cause without introducing new abstractions.

### 15. Audit Evidence Classification
Classify every finding using exact labels:
- `CONFIRMED`: Directly verified in source code or execution output.
- `POTENTIAL`: A credible risk that requires additional verification.
- `NEEDS INVESTIGATION`: Insufficient evidence to determine whether a defect exists.
- `NOT APPLICABLE`: The feature or behavior does not exist in the audited scope.
- `REQUIRES DEVICE TEST`: Requires actual Android hardware.
- `REQUIRES WINDOWS TEST`: Requires actual Windows interoperability testing.

Never treat unavailable evidence as proof of correctness or incorrectness.

---

## Required Output Format

1. **Executive Scorecard (0–10)** per category (Sections 1–12) + overall production readiness verdict.
2. **Build, Lint & Test Verification Output** (exact commands executed, exit codes, warnings, and `NOT RUN` reasons if any).
3. **Storage & Sensitive Data Leak Checklist** (explicit `PASS` / `FAIL` / `POTENTIAL` verdict per item).
4. **Dependency & Supply-Chain Security (SCA) Verdict** (counts, findings table with full SCA evidence, tool execution status, and `PASS` / `CONDITIONAL PASS` / `FAIL` / `INCOMPLETE` verdict per [SCA Audit Guide](./references/sca-audit.md)).
5. **Prioritized Findings (`CRITICAL` / `HIGH` / `MEDIUM` / `LOW`)** containing:
   - ID, Title & Category (`Security` / `Protocol` / `Concurrency` / `Code Quality` / `Performance` / `Android API` / `Supply Chain`)
   - Classification (`CONFIRMED` / `POTENTIAL` / `NEEDS INVESTIGATION` / `REQUIRES DEVICE TEST` / `REQUIRES WINDOWS TEST`)
   - Exact `file:line` & Standard/Spec Violated
   - Regression & Change Impact block (Section 14) for every `CONFIRMED` finding.
6. **Top 5 Highest-ROI Targeted Fixes** (minimal, root-cause-only, no unnecessary abstractions or storage).

