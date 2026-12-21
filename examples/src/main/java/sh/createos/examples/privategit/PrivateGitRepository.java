package sh.createos.examples.privategit;

import sh.createos.CreateOsClient;
import sh.createos.model.CreateSandboxRequest;
import sh.createos.model.GitSource;
import sh.createos.model.RunCommandRequest;

/** Creates a sandbox from a private GitHub source and cleans it up. */
public final class PrivateGitRepository {
  private PrivateGitRepository() {}

  /** Runs the private repository example. */
  public static void main(String[] arguments) {
    var client = CreateOsClient.builder().apiKey(System.getenv("CREATEOS_API_KEY")).build();
    var sandbox =
        client.createSandbox(
            CreateSandboxRequest.builder("s-1vcpu-1gb")
                .rootFileSystem("devbox:1")
                .timeoutMinutes(10)
                .source(
                    new GitSource(
                        "git",
                        System.getenv("GIT_REPO_URL"),
                        "x-access-token",
                        System.getenv("GIT_ACCESS_TOKEN"),
                        1,
                        System.getenv("GIT_REVISION")))
                .build());
    System.out.println("created: " + sandbox.id());
    try {
      var location = sandbox.runCommand(RunCommandRequest.of("pwd").withCwd("/tmp"));
      if (location.result().exitCode() != 0
          || (location.result().errorMessage() != null
              && !location.result().errorMessage().isEmpty())
          || !location.result().standardOutput().trim().equals("/tmp")) {
        throw new IllegalStateException("Working directory override failed");
      }
      var result = sandbox.runCommand(RunCommandRequest.of("git", "status", "--short"));
      if (result.result().exitCode() != 0
          || (result.result().errorMessage() != null
              && !result.result().errorMessage().isEmpty())) {
        throw new IllegalStateException("Repository inspection failed");
      }
      System.out.println("Private repository cloned into /workspace/repo");
      // Run your build or analysis commands here without passing the token.
    } finally {
      sandbox.destroy();
    }
  }
}
