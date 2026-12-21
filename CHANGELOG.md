# Changelog

All notable changes will be documented here. This project follows Semantic
Versioning and the Keep a Changelog structure.

## Unreleased

### Added

- Default source-created handles to `/workspace/repo` for buffered commands,
  streams, and managed processes; add SDK-side per-command directory overrides.
- Add create-time Git sources with credential-safe cloning and cleanup on initialization
  failure. Prepare the `0.2.0` minor release.
- Optional sandbox expiry through `CreateSandboxRequest.Builder.timeoutMinutes()`,
  with `expiresAt()` response fields and an optional final-minute SIGTERM warning.
- Checkpoint create, list, restore, and delete operations scoped to
  a running sandbox through `Sandbox.checkpoints()`.
- Reusable disk and full snapshot create, get, list, and delete operations,
  plus sandbox restoration through `CreateSandboxRequest.fromSnapshot()`.
- Sandbox labels on create and response models, AND-matched label filtering in
  `listSandboxes()`, and label merging through `Sandbox.setLabels()`.

### Changed

- Set the next Maven version and default user agent to `0.2.0`.

## 0.1.2 - 2026-09-21

### Fixed

- Redact plaintext sandbox access tokens from response `toString()` output to
  prevent accidental disclosure in logs.

### Changed

- Set the next Maven version and default user agent to `0.1.2`.
- Bump build/CI toolchain: Jackson, JUnit Jupiter, Maven compiler/surefire/deploy
  plugins, GitHub Actions, and the Java version matrix (adds JDK 26) to their
  latest stable releases.

### Added

- Delegated sandbox access token lifecycle methods and a separate token scoped
  sandbox handle.

### Fixed

- Detach network members before deleting the network in the example.
- Allow more time to create a sandbox from a custom template in the example.

## 0.1.1 - 2026-09-17

### Fixed

- Reject empty HTTP 200 responses without a JSend envelope.
- Update Jackson to 2.18.10 to include upstream security fixes.
- Let template log followers override the request timeout for long builds.
- Use the primary `screen-0` identifier in the desktop example.

### Changed

- Read the default API key from `CREATEOS_API_KEY` instead of
  `CREATEOS_SANDBOX_API_KEY`.
- Prepare signed, tag-triggered Maven Central publishing and GitHub Releases.
- Rebranded Maven coordinates from `network.nodeops:createos-java-sdk` to
  `sh.createos:createos-java-sdk`. Java packages moved from
  `network.nodeops.createos` to `sh.createos` accordingly. No release used
  the old coordinates.

### Removed

- GitHub Packages publishing. The previously published `0.1.0` Maven package
  was also deleted; the GitHub Release remains available.

## 0.1.0 - 2026-09-16

### Added

- Initial Java 17 SDK for CreateOS Sandbox
- Sandbox lifecycle, execution, files, managed processes, networking, disks,
  templates, ingress, and desktop APIs
- Compile-checked examples corresponding to the Go SDK examples
- Authentication, path-isolation, pagination, and transport contract tests
- Google Java formatting, Checkstyle, JaCoCo, Javadocs, and publication artifacts
- Tag-triggered GitHub Packages and GitHub Release publishing

## Archive sources and Git revisions (unreleased 0.2.0)

Git sources accept an optional revision selecting a branch, tag, or full commit.
Explicit revisions check out detached HEAD using the selected shallow depth.
Archive sources accept HTTPS ZIP, TAR, tar.gz/tgz URLs, including signed queries;
URLs are sent only through stdin and redacted from diagnostic source output.
StripComponents defaults to zero and accepts 0–32. Archives are limited to
100 MiB downloaded, 512 MiB expanded, and 10,000 entries. Traversal paths, links,
and special entries are rejected. Failed initialization triggers sandbox cleanup.
Archive images require Python3 and CA certificates; Git sources require Git and
CA certificates. Both initialize `/workspace/repo` before returning the handle.
