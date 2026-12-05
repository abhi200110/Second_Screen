# Third-Party Package, Library & Supply-Chain Security Audit (SCA)

Perform a dedicated Software Composition Analysis (SCA) of the entire Android project. Do not modify dependencies or source files during this read-only audit.

---

## 1. Identify Every Dependency

Inspect:
- `build.gradle` and `build.gradle.kts`
- `settings.gradle` and `settings.gradle.kts`
- `gradle/libs.versions.toml`
- Gradle wrapper (`gradle/wrapper/gradle-wrapper.properties`, `gradle-wrapper.jar`) and build plugins
- Direct and transitive dependencies (via `./gradlew.bat app:dependencies` / `dependencyInsight`)
- Runtime, debug, test, and instrumentation dependencies
- JAR, AAR, and native `.so` libraries
- Vendored or manually copied third-party code
- Dependencies bundled inside the final APK/AAB

Do not check only dependencies explicitly declared by the developer.

---

## 2. Check Online Security Advisories

Research each identified package and exact version against:
- OSV.dev vulnerability database
- GitHub Security Advisories (GHSA)
- National Vulnerability Database (NVD/CVE)
- OWASP Dependency-Check
- Official package maintainer security advisories
- Relevant Android and Google security advisories

Check for:
- Known CVEs and security vulnerabilities
- Remote code execution
- Arbitrary file access
- Authentication and authorization bypass
- Information disclosure
- Denial of service
- Memory corruption
- Insecure network communication
- Cryptographic weaknesses
- Vulnerable transitive dependencies
- Known malicious or compromised releases

---

## 3. Package Trust and Supply-Chain Checks

Investigate:
- Suspicious or misspelled package coordinates
- Unofficial or untrusted Maven repositories
- Dependency name-squatting risks
- Abandoned or unmaintained libraries
- Deprecated packages
- Unusual release or ownership changes
- Missing artifact signatures or checksum verification
- Dynamic dependency versions such as `+` and `SNAPSHOT`
- Unnecessary dependencies and excessive permissions
- Incompatible or restrictive licenses

Recommend Gradle dependency locking and dependency verification using trusted SHA-256 checksums and signatures where available.

---

## 4. Validate Every Vulnerability Finding

For every reported vulnerability:
- Confirm the exact `group:artifact:version` and ecosystem.
- Confirm that the installed version falls within the advisory's affected range.
- Identify the vulnerable component and affected functionality.
- Determine whether the vulnerable code is reachable or used, where evidence permits.
- Identify the fixed version, if available.
- Check whether an upgrade could break Android compatibility or Miracast functionality.
- Distinguish confirmed vulnerabilities from possible matches and false positives.

Never report a CVE solely because a package has a similar name.

---

## 5. SecondScreen-Specific Dependency Review

Pay special attention to libraries used for:
- RTSP servers and clients
- RTP packet processing
- MPEG-TS parsing
- H.264/H.265 processing
- Socket and network communication
- Wi-Fi Direct
- `MediaCodec` integration
- UIBC input handling
- Coroutines and concurrency
- Serialization and parsing

Check whether any dependency introduces unnecessary network access, telemetry, analytics, permissions, reflection, native code, or external service communication.

---

## 6. Required Audit Evidence

For each finding, report:
- Package name and exact version
- Direct or transitive dependency
- Source of the dependency (configuration / repository / parent dependency)
- CVE / GHSA / OSV identifier
- Advisory URL
- Severity and CVSS score, when available
- Affected version range
- Fixed version
- Whether the vulnerable functionality is used
- Actual risk to SecondScreen
- Recommended minimal remediation

---

## 7. Required Tools

Use suitable tools where available:
- OSV-Scanner (`osv-scanner`)
- OWASP Dependency-Check
- Gradle `dependencyInsight` / `dependencies`
- Gradle dependency locking
- Gradle dependency verification
- GitHub Dependabot or Dependency Review

Do not claim a tool was executed unless it actually ran. If a tool is unavailable, report `NOT RUN` with the reason.

---

## 8. Final Package Security Verdict

Provide:
- Total direct dependencies
- Total transitive dependencies
- Dependencies successfully identified
- Vulnerable dependencies
- Critical / High / Medium / Low findings
- Unmaintained or deprecated dependencies
- Suspicious dependencies
- License concerns
- Packages requiring manual investigation
- Recommended upgrades

Classify the dependency security result as **`PASS`**, **`CONDITIONAL PASS`**, **`FAIL`**, or **`INCOMPLETE`**.

> A clean scan means no known matching vulnerabilities were found in the databases checked. It does not prove that a package has no undisclosed vulnerabilities, malicious behavior, or bugs.

