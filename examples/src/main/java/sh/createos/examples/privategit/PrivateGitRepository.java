package sh.createos.examples.privategit;

import java.time.Duration;
import java.util.List;
import java.util.Map;
import sh.createos.CreateOsClient;
import sh.createos.RequestOptions;
import sh.createos.model.CreateSandboxRequest;
import sh.createos.model.RunCommandRequest;

/** Clones a private GitHub repository with command-scoped credentials. */
public final class PrivateGitRepository {
  private PrivateGitRepository() {}

  private static final String CLONE_SCRIPT =
      """
      set -eu
      umask 077
      IFS= read -r GIT_ACCESS_TOKEN
      export GIT_ACCESS_TOKEN
      helper=$(mktemp)
      trap 'rm -f "$helper"' EXIT
      trap 'exit 130' INT
      trap 'exit 143' TERM
      cat > "$helper" <<'ASKPASS'
      #!/bin/sh
      case "$1" in
        *Username*) printf '%s\\n' 'x-access-token' ;;
        *Password*) printf '%s\\n' "$GIT_ACCESS_TOKEN" ;;
        *) exit 1 ;;
      esac
      ASKPASS
      chmod 700 "$helper"
      export GIT_ASKPASS="$helper" GIT_TERMINAL_PROMPT=0
      export GIT_CONFIG_NOSYSTEM=1 GIT_CONFIG_GLOBAL=/dev/null LC_ALL=C
      mkdir -p "$(dirname "$2")"
      git -c credential.helper= -c http.followRedirects=false clone --depth=1 -- "$1" "$2"
      unset GIT_ACCESS_TOKEN
      """;

  /** Runs the example without printing credentialed command output. */
  public static void main(String[] arguments) {
    try {
      run();
    } catch (RuntimeException error) {
      System.err.println(
          "Private clone failed; check credentials, repository access, and sandbox connectivity");
      System.exit(1);
    }
  }

  private static void run() {
    String repo = System.getenv("GIT_REPO_URL");
    if (repo == null
        || !repo.matches("^https://github[.]com/[A-Za-z0-9_-][A-Za-z0-9_.-]*/[A-Za-z0-9_.-]+$")) {
      throw new IllegalArgumentException("GIT_REPO_URL must be a GitHub HTTPS repository URL");
    }
    String name = repo.substring(repo.lastIndexOf('/') + 1);
    if (name.endsWith(".git")) {
      name = name.substring(0, name.length() - 4);
    }
    if (name.isEmpty() || name.equals(".") || name.equals("..")) {
      throw new IllegalArgumentException("Invalid repository name");
    }
    if (!repo.endsWith(".git")) {
      repo += ".git";
    }
    String token = System.getenv("GIT_ACCESS_TOKEN");
    if (token == null || token.isEmpty() || token.contains("\r") || token.contains("\n")) {
      throw new IllegalArgumentException("GIT_ACCESS_TOKEN must be a single-line token");
    }
    var client = CreateOsClient.builder().apiKey(System.getenv("CREATEOS_API_KEY")).build();
    if (!"https".equalsIgnoreCase(client.baseUri().getScheme())) {
      throw new IllegalArgumentException("This example requires an HTTPS CreateOS API URL");
    }
    var sandbox =
        client.createSandbox(
            CreateSandboxRequest.builder("s-1vcpu-1gb")
                .rootFileSystem("devbox:1")
                .timeoutMinutes(10)
                .build());
    var options = new RequestOptions(Map.of(), Duration.ofSeconds(180), null, true);
    try {
      var setup =
          sandbox.runCommand(
              RunCommandRequest.of(
                  "sh",
                  "-c",
                  "command -v git >/dev/null || (apt-get update -qq && "
                      + "apt-get install -y --no-install-recommends git ca-certificates -qq)"),
              options);
      if (setup.result().exitCode() != 0
          || (setup.result().errorMessage() != null && !setup.result().errorMessage().isEmpty())) {
        throw new IllegalStateException("Git prerequisite setup failed");
      }
      var cloned =
          sandbox.runCommand(
              new RunCommandRequest(
                  "sh",
                  List.of("-c", CLONE_SCRIPT, "private-git-clone", repo, "/workspace/repo"),
                  token + "\n",
                  Map.of(),
                  false),
              options);
      if (cloned.result().exitCode() != 0
          || (cloned.result().errorMessage() != null
              && !cloned.result().errorMessage().isEmpty())) {
        throw new IllegalStateException("Private clone failed");
      }
      System.out.println("Private repository cloned into /workspace/repo");
      // Run build or analysis commands here without passing the token.
    } finally {
      sandbox.destroy();
    }
  }
}
