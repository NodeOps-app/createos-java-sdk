package sh.createos.examples.archive;

import sh.createos.CreateOsClient;
import sh.createos.model.ArchiveSource;
import sh.createos.model.CreateSandboxRequest;
import sh.createos.model.RunCommandRequest;

/** Creates a sandbox from a ZIP or TAR archive. */
public final class ArchiveRepository {
  private ArchiveRepository() {}

  /** Runs the archive source example. */
  public static void main(String[] arguments) {
    var client = CreateOsClient.builder().apiKey(System.getenv("CREATEOS_API_KEY")).build();
    var sandbox =
        client.createSandbox(
            CreateSandboxRequest.builder("s-1vcpu-1gb")
                .rootFileSystem("devbox:1")
                .timeoutMinutes(10)
                .source(new ArchiveSource("archive", System.getenv("ARCHIVE_URL"), 1))
                .build());
    try {
      var result = sandbox.runCommand(RunCommandRequest.of("pwd"));
      if (result.result().exitCode() != 0
          || !result.result().standardOutput().trim().equals("/workspace/repo")) {
        throw new IllegalStateException("Archive inspection failed");
      }
      System.out.println("Archive initialized into /workspace/repo");
    } finally {
      sandbox.destroy();
    }
  }
}
