# CreateOS Java SDK

Launch an isolated cloud sandbox, run real commands, stream output, move files,
open a preview URL, and tear everything down from Java.

## Your first sandbox

Add the [published SDK on Maven Central](https://central.sonatype.com/artifact/sh.createos/createos-java-sdk)
to your project's `pom.xml`. Replace `YOUR_VERSION` with the current published
version shown there:

```xml
<dependencies>
  <dependency>
    <groupId>sh.createos</groupId>
    <artifactId>createos-java-sdk</artifactId>
    <version>YOUR_VERSION</version>
  </dependency>
</dependencies>
```

No package-download token or extra Maven repository is needed.

The compile-checked [hello-world example](examples/src/main/java/sh/createos/examples/helloworld/HelloWorld.java)
creates a sandbox, runs a command, prints its output, and always destroys the
resource. Set `CREATEOS_API_KEY` in your environment before running it:

```java
package sh.createos.examples.helloworld;

import sh.createos.CreateOsClient;
import sh.createos.Sandbox;
import sh.createos.model.CreateSandboxRequest;
import sh.createos.model.RunCommandRequest;

public final class HelloWorld {
  private HelloWorld() {}

  public static void main(String[] arguments) {
    CreateOsClient client =
        CreateOsClient.builder().apiKey(System.getenv("CREATEOS_API_KEY")).build();
    Sandbox sandbox =
        client.createSandbox(
            CreateSandboxRequest.builder("s-4vcpu-4gb")
                .rootFileSystem("devbox:1")
                .build());
    try {
      var response =
          sandbox.runCommand(
              RunCommandRequest.of(
                  "sh", "-c", "printf 'Java says hello from %s\\n' \"$(uname -m)\""));
      System.out.print(response.result().standardOutput());
    } finally {
      sandbox.destroy();
    }
  }
}
```

```text
Java says hello from x86_64
```

`CreateOsClient.builder().apiKey(apiKey)` configures authentication explicitly.
Do not commit a real API key to source control; inject it through your
application's secret manager. Additional builder methods configure the
endpoint, default timeout, HTTP client, user agent, and retry policy:

```java
CreateOsClient client =
    CreateOsClient.builder()
        .apiKey(apiKey)
        .baseUri(URI.create("http://localhost:8080"))
        .timeout(Duration.ofSeconds(30))
        .build();
```

`CreateOsClient.builder().build()` also reads `CREATEOS_API_KEY` automatically.
`CREATEOS_SANDBOX_BASE_URL` overrides the
default control-plane URL. Explicit builder values take precedence.

The SDK targets Java 17 and uses the JDK HTTP client. Public wire models are
immutable records, API failures remain inspectable through `ApiException`, and
the build enforces the [Google Java Style Guide](https://google.github.io/styleguide/javaguide.html).

## Organize sandboxes with labels

```java
Sandbox sandbox = client.createSandbox(
    CreateSandboxRequest.builder("s-1vcpu-1gb")
        .rootFileSystem("alpine:3.20")
        .labels(Map.of("team", "backend", "environment", "test"))
        .build());

List<Sandbox> matches = client.listSandboxes(
    new ListSandboxesOptions(0, null, Map.of("team", "backend")));

sandbox.setLabels(Map.of("environment", "production"));
```

List filters use AND semantics. `setLabels()` merges the supplied keys into the
existing label map.

## Limit sandbox lifetime

```java
Sandbox sandbox = client.createSandbox(
    CreateSandboxRequest.builder("s-1vcpu-1gb")
        .rootFileSystem("devbox:1")
        .timeoutMinutes(10)
        .sigtermBeforeExpiry(true)
        .build());

System.out.println(sandbox.data().expiresAt());
```

`timeoutMinutes()` accepts 2–1440 whole minutes and starts when the sandbox first
reaches `RUNNING`. Activity and pause/resume do not extend the deadline.
`sigtermBeforeExpiry()` requests a best-effort warning to managed workloads
during the final minute and requires `timeoutMinutes()`.

## Capture and restore snapshots

```java
Snapshot snapshot =
    sandbox.createSnapshot(new CreateSnapshotRequest(SnapshotType.DISK, "configured-workspace"));
snapshot = client.snapshots().get(snapshot.id()); // poll until READY
Sandbox restored =
    client.createSandbox(CreateSandboxRequest.fromSnapshot(snapshot.id()).build());
```

Disk snapshots capture the filesystem. Full snapshots also retain memory and
must be restored with their captured CPU, memory, and disk sizes. Snapshot
capture requires a running source sandbox with no attached external disks.
Each account may retain up to five snapshots across both types. See the compile-checked
[snapshot example](examples/src/main/java/sh/createos/examples/snapshots/Snapshots.java).

## Checkpoint a directory

Checkpoints keep local file history inside one running sandbox. Stop
writers before create or restore; processes are not paused automatically.

```java
Checkpoint checkpoint = sandbox.checkpoints().create(
    new CreateCheckpointRequest(
        "/workspace/project", "before-update"));

List<Checkpoint> checkpoints = sandbox.checkpoints().list();
CheckpointRestoreResponse restored =
    sandbox.checkpoints().restore(checkpoint.id());
sandbox.checkpoints().delete(checkpoint.id());
```

Restore always uses the checkpoint's original path. Checkpoints remain on the
sandbox disk and disappear with it. See the
[runnable example](examples/src/main/java/sh/createos/examples/checkpoints/README.md).

## Delegate access to one sandbox

An owner can create one delegated token for a sandbox. Plaintext is returned
only on creation or rotation; inspection provides a redacted hint.

```java
var created = sandbox.createAccessToken();
Sandbox worker = sandbox.withAccessToken(created.token());
var result = worker.runCommand(RunCommandRequest.of("echo", "hello"));
var metadata = sandbox.getAccessToken();
var replacement = sandbox.rotateAccessToken();
sandbox.disableAccessToken();
```

Use the owner's handle for token management. The delegated handle can operate
its bound sandbox, including commands, files, processes, computer use, pause,
resume, and destroy; it cannot manage tokens or account resources. Creating
another enabled token returns HTTP 409; rotation requires an existing token.
Disabling is idempotent. Revocation is immediate in the home region and
propagates asynchronously to peer regions.

## Documentation

- [CreateOS Sandbox overview](https://nodeops.network/createos/docs/Sandbox/Overview)
  explains the sandbox model, lifecycle, networking, storage, and isolation.
- [CreateOS Sandbox documentation](https://nodeops.network/createos/docs)
  contains the REST API reference and product guides.
- Javadocs are generated with `mvn javadoc:javadoc` and published as an
  attached artifact by `mvn verify`.
- [Runnable examples](#examples) cover commands, files, streaming, ingress,
  snapshots, networking, templates, managed processes, and desktop use.
- [Contributing guide](CONTRIBUTING.md) documents development checks and commit
  conventions.
- [Security policy](SECURITY.md) explains private vulnerability reporting and
  the SDK security boundary.
- [Changelog](CHANGELOG.md) tracks release-visible changes.

### SDKs

- [TypeScript](https://github.com/NodeOps-app/createos-sandbox-sdk)
- [Go](https://github.com/NodeOps-app/createos-go-sdk)
- [Python](https://github.com/NodeOps-app/createos-python-sdk)
- [C#](https://github.com/NodeOps-app/createos-csharp-sdk)
- [Java](https://github.com/NodeOps-app/createos-java-sdk)
- [Rust](https://github.com/NodeOps-app/createos-rust-sdk)

## Stream output as it happens

Long-running commands do not need to disappear behind a buffered HTTP call:

```java
try (var stream =
    sandbox.streamCommand(
        RunCommandRequest.of(
            "sh", "-c", "for n in 1 2 3; do echo step $n; sleep 1; done"))) {
  for (var event = stream.receive(); event != null; event = stream.receive()) {
    switch (event.type()) {
      case STDOUT -> System.out.print(event.data());
      case STDERR -> System.err.print(event.data());
      case EXIT -> System.out.println("exit code: " + event.exitCode());
      case ERROR -> System.err.println(event.message());
      case HEARTBEAT -> {}
    }
  }
}
```

The compile-checked [command-streaming example](examples/src/main/java/sh/createos/examples/commandstreaming/CommandStreaming.java)
uploads a Python program and consumes normalized stdout, stderr, exit, error,
and heartbeat events. Closing a command or process stream closes its HTTP
response body. Downloads, screenshots, and template log streams must also be
closed.

## Move files without shell escaping

```java
byte[] configuration = "{\"mode\":\"production\"}".getBytes(StandardCharsets.UTF_8);
sandbox.files().upload("/workspace/config.json", new ByteArrayInputStream(configuration));

try (InputStream file = sandbox.files().download("/workspace/config.json")) {
  String contents = new String(file.readAllBytes(), StandardCharsets.UTF_8);
  System.out.println(contents);
}
```

For large transfers, override the timeout for that operation without changing
the client's default timeout:

```java
RequestOptions transferOptions =
    new RequestOptions(Map.of(), Duration.ofMinutes(30), null, false);

sandbox.files().upload(remotePath, source, transferOptions);
try (InputStream file = sandbox.files().download(remotePath, transferOptions)) {
  file.transferTo(destination);
}
```

The timeout covers the complete transfer, including reading the downloaded
body. Uploads are not retried because an arbitrary `InputStream` may not be
safe to replay after a partial write.

The compile-checked [files-and-snapshots example](examples/src/main/java/sh/createos/examples/filesandsnapshots/FilesAndSnapshots.java)
uploads files, pauses a sandbox, creates a copy-on-write fork, resumes both
sandboxes, and verifies that their filesystems diverge.

## Keep a process alive after disconnecting

Managed processes are resources rather than fragile terminal sessions. Start
one, reconnect from its output sequence, send input or signals, and wait for
either the leader or its complete process tree:

```java
ManagedProcess process =
    sandbox
        .processes()
        .create(
            new CreateProcessRequest(
                "python3",
                List.of("-m", "http.server", "8080"),
                null,
                Map.of(),
                null));

ManagedProcess completed =
    sandbox
        .processes()
        .waitFor(process.processId(), "tree", Duration.ofSeconds(30));
```

The compile-checked [managed-process example](examples/src/main/java/sh/createos/examples/managedprocess/ManagedProcessExample.java)
also demonstrates output replay, standard input, interactive PTYs, terminal
resize, signals, and process-tree deletion.

## Turn a service into a URL

Create with ingress enabled, wait for the server to listen, then ask the
sandbox for its public URL:

```java
Sandbox sandbox =
    client.createSandbox(
        CreateSandboxRequest.builder("s-4vcpu-4gb")
            .rootFileSystem("devbox:1")
            .ingressEnabled(true)
            .build());

sandbox
    .processes()
    .create(
        new CreateProcessRequest(
            "python3",
            List.of("-m", "http.server", "8080", "--bind", "0.0.0.0"),
            null,
            Map.of(),
            null));

sandbox.waitForPort("127.0.0.1", 8080, Duration.ofSeconds(15));
URI previewUrl = sandbox.previewUrl(8080);
System.out.println(previewUrl);
```

The compile-checked [ingress-preview example](examples/src/main/java/sh/createos/examples/ingresspreview/IngressPreview.java)
runs the complete flow and fetches the public response.

## Everything is already connected

Account-level services are initialized by `CreateOsClient`:

```java
TemplatesService templates = client.templates();
NetworksService networks = client.networks();
DisksService disks = client.disks();

List<Template> customTemplates = templates.list(PaginationOptions.ALL);
System.out.printf(
    "%d templates ready; networks=%s disks=%s%n",
    customTemplates.size(), networks.getClass().getSimpleName(), disks.getClass().getSimpleName());
```

Sandbox-level services are initialized when a handle is created or retrieved:

```java
sandbox.files();
sandbox.processes();
sandbox.computer().mouse();
sandbox.computer().keyboard();
sandbox.computer().windows();
sandbox.computer().screens();
```

The compile-checked [custom-template example](examples/src/main/java/sh/createos/examples/customtemplate/CustomTemplate.java)
builds a Docker-enabled root filesystem, follows build logs, creates a sandbox
from the finished template, and runs containers.

## Connect sandboxes on a private network

Create an overlay network, attach a running sandbox, and inspect the resulting
membership. Cleanup runs in reverse dependency order:

```java
Network network = client.networks().create("agent-mesh");
try {
  sandbox.attachNetwork(network.id());
  try {
    Network connected = client.networks().get(network.id());
    for (Network.Member member : connected.members()) {
      System.out.printf(
          "sandbox=%s private-ip=%s status=%s%n",
          member.sandboxId(), member.ipAddress(), member.status());
    }
  } finally {
    sandbox.detachNetwork(network.id());
  }
} finally {
  client.networks().delete(network.id());
}
```

The compile-checked [private-network example](examples/src/main/java/sh/createos/examples/network/NetworkExample.java)
runs this complete lifecycle.

## Lifecycle reads like the domain

```java
sandbox.pause();
sandbox.waitUntilPaused(Duration.ofMinutes(2));

Sandbox clone = sandbox.fork(ForkSandboxRequest.DEFAULT);
try {
  sandbox.resume();
  sandbox.waitUntilRunning(Duration.ofMinutes(2));
} finally {
  clone.destroy();
  sandbox.destroy();
}
```

The `Sandbox` handle caches the latest server projection safely. Lifecycle
mutations and `refresh()` update it, while `id()`, `name()`, `status()`,
`ipAddress()`, and `data()` provide thread-safe reads.

## Build reusable templates

Build a sandbox root filesystem from a Dockerfile, follow its build logs, and
wait until the template is ready before creating a sandbox from its ID. See the
[custom template example](examples/src/main/java/sh/createos/examples/customtemplate/CustomTemplate.java)
for the complete workflow and cleanup.

## Automate a desktop

The desktop root filesystem supports screenshots, mouse and keyboard control,
clipboard access, and temporary noVNC connections. The
[desktop example](examples/src/main/java/sh/createos/examples/desktop/Desktop.java)
exercises these operations.

## Errors stay inspectable

```java
try {
  sandbox.refresh();
} catch (ApiException exception) {
  System.err.printf(
      "HTTP %d, code=%d, request=%s%n",
      exception.statusCode(), exception.serviceCode(), exception.requestId());
}
```

`ApiException` also exposes the request method, relative endpoint, bounded
response body, and response headers. Errors are unchecked so applications can
handle them at the appropriate boundary. Lifecycle wait exhaustion throws
`IllegalStateException` with the target state and timeout.

## Create from a Git repository

Pass a Git source to the create request. The SDK clones into `/workspace/repo`
before returning the handle, excludes source settings from the create API body,
and attempts sandbox destruction if cloning fails. Both API and clone URLs must
use HTTPS. The root filesystem must include Git and CA certificates (`devbox:1`
does). Credentials are supplied only through clone-command stdin; raw clone
errors are withheld.

```java
var sandbox = client.createSandbox(
    CreateSandboxRequest.builder("s-1vcpu-1gb").rootFileSystem("devbox:1")
        .source(new GitSource("git", "https://github.com/your-org/private-repo.git",
            "x-access-token", System.getenv("GIT_ACCESS_TOKEN"), 1)).build());
try {
  // The repository is ready at /workspace/repo.
} finally {
  sandbox.destroy();
}
```

Requires the upcoming `0.2.0` SDK release; until it is published, use the source
checkout. See the [runnable example](examples/src/main/java/sh/createos/examples/privategit/README.md) for setup, credential handling, and
cleanup. Omit credentials for public HTTPS repositories.

## Examples

Runnable examples live under [`examples/`](examples/). Every example listed
here is compiled during `mvn verify`, checked with Google Java style, and
validated by `ExamplesDocumentationTest`:

- [Clone a private Git repository](examples/src/main/java/sh/createos/examples/privategit/README.md)
- [Hello world](examples/src/main/java/sh/createos/examples/helloworld/README.md)
- [HTTP execution server](examples/src/main/java/sh/createos/examples/executionserver/README.md)
- [Command streaming](examples/src/main/java/sh/createos/examples/commandstreaming/README.md)
- [Files and snapshots](examples/src/main/java/sh/createos/examples/filesandsnapshots/README.md)
- [Reusable snapshots](examples/src/main/java/sh/createos/examples/snapshots/README.md)
- [Checkpoints](examples/src/main/java/sh/createos/examples/checkpoints/README.md)
- [Ingress preview](examples/src/main/java/sh/createos/examples/ingresspreview/README.md)
- [Private overlay network](examples/src/main/java/sh/createos/examples/network/README.md)
- [Custom template](examples/src/main/java/sh/createos/examples/customtemplate/README.md)
- [Managed process lifecycle](examples/src/main/java/sh/createos/examples/managedprocess/README.md)
- [Desktop and noVNC](examples/src/main/java/sh/createos/examples/desktop/README.md)

Run commands are documented in the [examples index](examples/README.md).
Examples are compiled into `target/example-classes` and excluded from the SDK
JAR. Live execution is opt-in because it creates real CreateOS resources.

## Development

Use Java 17 or newer and Maven 3.9 or newer:

```sh
mvn install
make format
make check
make test
```

Commits follow Conventional Commits and are validated locally and in pull
requests. See [CONTRIBUTING.md](CONTRIBUTING.md) for accepted types and
examples.

CI compiles the SDK and every example on Java 17, 21, and 25; runs JUnit and
the coverage gate; verifies Google Java formatting; requires zero Checkstyle
warnings; and builds source and Javadoc JARs.

## Package layout

```text
src/main/java/sh/createos/          client and resource services
src/main/java/sh/createos/model/    immutable public contracts
src/main/java/sh/createos/internal/ transport and stream decoding
examples/                           runnable, compile-checked programs
```

## About CreateOS

[CreateOS](https://createos.sh) is an execution and governance platform for AI
agents and applications. Learn more about isolated Firecracker-based workloads
on the [CreateOS Sandbox product page](https://createos.sh/products/sandbox).

## License

This SDK is available under the [MIT License](LICENSE).

Sandboxes created from a Git source default commands, streams, and managed
processes to `/workspace/repo`. A per-command absolute working directory
overrides this default for that call. The default belongs to the SDK handle,
is preserved by delegated handles and forks, and is not restored when connecting
to an existing sandbox by ID. File-transfer paths keep their existing behavior.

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

```java
new ArchiveSource("archive", System.getenv("ARCHIVE_URL"), 1);
new GitSource("git", "https://github.com/your-org/repo.git", null, null, 1, "v1.2.3");
```
