# JS8-Tactical security model

What the app trusts, where untrusted input comes in, and the known gaps. Written for users who
want to judge the risk and for anyone reviewing or auditing the code. Last reviewed for
1.2.0-alpha.3 (November 2026).

## What JS8 itself does not provide

JS8 is a plain-text amateur radio mode. It has **no encryption and no authentication**: anyone can
read every message, and anyone with a transmitter can send a message claiming any callsign.
JS8-Tactical does not change that (amateur rules forbid obscuring the meaning of messages).
Treat every received message as unverified, whatever callsign it shows.

## Where untrusted input enters

| Input | Who controls it | Handled by | Main risks |
| --- | --- | --- | --- |
| Received JS8 frames (audio from the radio) | Anyone transmitting on the frequency | JS8Core decoder and frame unpackers (C++, `core/`), JNI bridge (`adapters/android/jni`), then Kotlin parsing, rollup, digest, store-and-forward | Memory corruption in native code, crashes, crafted text driving auto-replies or stored messages |
| Store-and-forward traffic (`MSG TO:`, `QUERY MSGS`) | Any station | Kotlin store-and-forward code | Stored text from strangers; replies sent automatically when auto-reply is on |
| rigctld connection (TCP, local network) | Whoever runs or spoofs the rigctld server | `RigCtlClient.kt` | Plain TCP with no authentication: a device on the same network could impersonate the radio |
| USB serial and Bluetooth radio links | Physical access / paired device | Hamlib (C), `UvProSession.kt` | Malformed replies from the radio or a rogue Bluetooth device |
| Space-weather data (NOAA SWPC), map tiles (OpenFreeMap) | Those servers, over HTTPS only (cleartext HTTP and user-installed certificate authorities are refused) | `SpaceWeatherRepository.kt`, MapLibre | Malformed data from a compromised server |
| Mesh dashboard requests (HTTP, local network; off by default) | Any device on the Wi-Fi or mesh the tablet is connected to | `dashboard/` (Kotlin): `HttpRequestParser` (8 KB head, 64 headers, 2048-character target), `DashboardHttp` (GET/HEAD only, fixed routes, Host check, optional PIN with lockout), `DashboardServer` (bound to the Wi-Fi/Ethernet address only, 5 s read timeout, 4 workers, 16 queued); fuzzed by `DashboardHttpFuzz` | Read-only by construction: there is no code path from a request to sending, queueing or settings. Risks: someone on the network reading received traffic (it went out unencrypted over the air), PIN guessing (rate-limited), a browser on the mesh attacked through crafted received text (all text is escaped in the feed and placed with `textContent` under a strict Content-Security-Policy) |
| Optional AI model files (Hugging Face, over HTTPS) | The model publisher and host | `AiModels.kt` (pinned revision, SHA-256 checked before use), then the llama.cpp GGUF loader (C++) **in an isolated process** (`LlmService`) | A tampered model file parsed by native code: contained by the isolated process |

## What can make the radio transmit

Only these: the operator sending a message or report; scheduled reports the operator set up;
heartbeats when enabled; auto-replies when auto-reply is on (heartbeat and SNR replies, and
answers to queries for messages the station holds). The Net Switcher only retunes the radio. The optional AI feature never sends anything: its output is only shown on
screen, with links back to the original transmissions.

## Data kept on the device

The callsign, grid square, settings, received traffic, stored and posted messages, and logs live in
the app's private storage. Of your location, only the 4-character grid square is ever transmitted. Diagnostic reports
leave out callsigns, cut grid squares to 4 characters and include recent received traffic. Optional network features are
off by default: PSK Reporter spotting (UDP), the ATAK feed (unauthenticated UDP, unicast or
multicast on the local network, readable by any device on that network), and the mesh dashboard
(plain HTTP on the local Wi-Fi or mesh, optional PIN). The dashboard serves only what was on the
air (traffic heard and sent, the Digest, stations by the grids they sent) plus the operator's
callsign, Settings grid and band; never drafts, the outbox, the send queue, settings or logs.

## Build and release

- Every push to `master` is built and tested by GitHub Actions; release APKs are built from tags in
  the same workflow and signed with the project's release key (fingerprint in
  [SECURITY.md](../SECURITY.md)).
- Automated checks: Kotlin unit tests and native core tests on every push, the native tests a second
  time under AddressSanitizer, UndefinedBehaviorSanitizer and LeakSanitizer; CodeQL static analysis
  (security-extended queries) of the native code and of the app's Java/Kotlin; Android lint, which fails on any new finding; OpenSSF Scorecard; Dependabot for
  GitHub Actions and Gradle dependencies; weekly fuzzing of the JS8 frame decoders
  (`scripts/fuzz-core.sh`, libFuzzer with AddressSanitizer and UndefinedBehaviorSanitizer);
  weekly fuzzing of the Kotlin code that reads received text (`scripts/fuzz-kotlin.sh`, Jazzer),
  with property checks: a message held for one station is only handed to that station, and the
  diagnostics scrub leaves no callsign, fine grid characters or IP address behind, a heartbeat or
  CQ only ever carries the station's 4-character square, and a PSK Reporter spot is never of the
  station itself; unit-test line coverage
  (JaCoCo) reported on every build.
- Gradle dependencies and plugins are pinned by version and by SHA-256 (Gradle dependency
  verification, `android/gradle/verification-metadata.xml`); new checksums are recorded by a
  workflow that runs the build with a read-only token and committed by a separate job that runs no
  build code.
- A weekly OSV-Scanner run (`osv.yml`) checks every Gradle artifact against known vulnerabilities
  and sorts the findings into shipped (from the APK's SBOM) and build-tooling only; it fails if a
  shipped package is affected. Build-tooling findings are recorded as reviewed, expiring exceptions
  in `android/gradle/osv-scanner.toml`.
- Third-party native code is pinned: JS8Core, llama.cpp and the VOACAP engine (hfcast) as git
  submodules at fixed commits, Hamlib at a fixed commit in the build workflow.
- An OWASP MASVS self-assessment ([MASVS.md](MASVS.md)), with a MobSF static scan of every published
  release (`.github/workflows/mobsf.yml`) and its findings triaged there.
- The engine is only ever handed the station's 4-character grid square (`OnAirText.grid4`), even
  when GPS has filled in an 8-character locator; JS8 frames carry no more than that anyway.
- Weekly fuzzing of the VOACAP engine's entry points (`scripts/fuzz-voacap.sh`).
- Every published APK (releases and the rolling test build) comes with a CycloneDX software bill
  of materials (`.cdx.json`: the Gradle libraries resolved for that build, the native code built
  from source at its pinned commit, and the APK's SHA-256), and GitHub signs a build-provenance
  attestation for both files, tying them to the workflow run and commit that produced them.

## The AI engine runs isolated

llama.cpp (the optional on-device language model) runs in its own process, declared
`android:isolatedProcess="true"` (`android/llm`, `LlmService`). Android gives that process no
permissions and its own sandbox: it can't open the app's files, reach the network, USB, the radio
or PTT, or read the app's settings. The app opens the model file (after its SHA-256 check) and
hands the engine a read-only descriptor; the engine reads and maps the model through it. Only text
comes back over Binder, capped in length and stripped of control characters before display. If the
engine crashes, or a booby-trapped model file takes it over, it stays inside that process: the
summary shows as unavailable and the receiver keeps running. Checked on a Galaxy Tab Active5 Pro
(Android 16) before the move: the isolated process could read and map a passed descriptor, could
not open files by name, and could not list the app's data folder.

## Known gaps (being worked on)

1. **Older lint findings**: about 240 style and performance findings (unused resources, Kotlin
   extension suggestions and similar, none security-related) are recorded in
   `android/app/lint-baseline.xml` and being worked off. New findings fail CI.
2. **No independent audit yet.** One is planned; the report will be published in this repository.
