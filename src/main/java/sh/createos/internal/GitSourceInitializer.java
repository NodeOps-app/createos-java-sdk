package sh.createos.internal;

import java.net.URI;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import sh.createos.RequestOptions;
import sh.createos.Sandbox;
import sh.createos.model.GitSource;
import sh.createos.model.RunCommandRequest;

/** Implements SDK-side Git initialization without serializing credentials on create. */
public final class GitSourceInitializer {
  private GitSourceInitializer() {}

  private static final String CLONE_SCRIPT =
      """
      set -eu
      umask 077
      command -v git >/dev/null
      IFS= read -r CREATEOS_GIT_USERNAME
      IFS= read -r CREATEOS_GIT_PASSWORD
      export CREATEOS_GIT_USERNAME CREATEOS_GIT_PASSWORD
      helper_dir=$(mktemp -d)
      trap 'rm -rf "$helper_dir"' EXIT
      trap 'exit 130' INT
      trap 'exit 143' TERM
      cat > "$helper_dir/askpass" <<'ASKPASS'
      #!/bin/sh
      case "$1" in
        'Username for '*) printf '%s\\n' "$CREATEOS_GIT_USERNAME" ;;
        'Password for '*) printf '%s\\n' "$CREATEOS_GIT_PASSWORD" ;;
        *) exit 1 ;;
      esac
      ASKPASS
      chmod 700 "$helper_dir/askpass"
      unset GIT_CONFIG_COUNT GIT_CONFIG_PARAMETERS GIT_DIR GIT_WORK_TREE GIT_TEMPLATE_DIR
      unset GIT_TRACE GIT_TRACE_PACKET GIT_TRACE_CURL GIT_CURL_VERBOSE
      export GIT_ASKPASS="$helper_dir/askpass" GIT_TERMINAL_PROMPT=0 LC_ALL=C
      export GIT_CONFIG_NOSYSTEM=1 GIT_CONFIG_GLOBAL=/dev/null GIT_CONFIG_SYSTEM=/dev/null
      mkdir -p /workspace
      if [ -z "${3-}" ]; then
        git -c credential.helper= -c http.followRedirects=false clone --depth="$2" -- "$1" /workspace/repo
      else
        mkdir /workspace/repo
        git -C /workspace/repo init --quiet
        git -C /workspace/repo remote add origin "$1"
        case "$3" in
          HEAD|refs/*)
            git -C /workspace/repo -c credential.helper= -c http.followRedirects=false fetch --depth="$2" --no-tags origin "$3"
            ;;
          *)
            is_commit=0
            case "$3" in
              *[!0-9a-fA-F]*) ;;
              *) case "${#3}" in 40|64) is_commit=1 ;; esac ;;
            esac
            if [ "$is_commit" = 1 ]; then
              git -C /workspace/repo -c credential.helper= -c http.followRedirects=false fetch --depth="$2" --no-tags origin "$3"
            else
              git -C /workspace/repo -c credential.helper= -c http.followRedirects=false fetch --depth="$2" --no-tags origin "refs/heads/$3" ||
                git -C /workspace/repo -c credential.helper= -c http.followRedirects=false fetch --depth="$2" --no-tags origin "refs/tags/$3"
            fi
            ;;
        esac
        git -C /workspace/repo checkout --quiet --detach FETCH_HEAD
      fi
      unset CREATEOS_GIT_USERNAME CREATEOS_GIT_PASSWORD
      """;

  /** Validates and snapshots source settings before allocation. */
  public static GitSource prepare(GitSource source, URI base) {
    if (!"https".equalsIgnoreCase(base.getScheme())) {
      throw new IllegalArgumentException("Git sources require an HTTPS CreateOS API URL");
    }
    if (!"git".equals(source.type())
        || source.url() == null
        || source
            .url()
            .chars()
            .anyMatch(c -> Character.isWhitespace(c) || Character.isISOControl(c))) {
      throw new IllegalArgumentException("Invalid Git source type or URL");
    }
    URI uri;
    try {
      uri = URI.create(source.url());
    } catch (IllegalArgumentException error) {
      throw new IllegalArgumentException("Invalid Git source URL");
    }
    if (!"https".equalsIgnoreCase(uri.getScheme())
        || uri.getHost() == null
        || uri.getRawUserInfo() != null
        || source.url().contains("?")
        || source.url().contains("#")) {
      throw new IllegalArgumentException(
          "Git sources require an HTTPS URL without credentials, query, or fragment");
    }
    String url = "https" + source.url().substring(uri.getScheme().length());
    if ("github.com".equalsIgnoreCase(uri.getHost())) {
      String[] path = uri.getRawPath().replaceFirst("^/", "").split("/", -1);
      String name = path.length == 2 ? path[1].replaceFirst("[.]git$", "") : "";
      if (path.length != 2
          || !path[0].matches("[A-Za-z0-9_-][A-Za-z0-9_.-]*")
          || !name.matches("[A-Za-z0-9_.-]+")
          || name.equals(".")
          || name.equals("..")) {
        throw new IllegalArgumentException("Invalid GitHub repository URL");
      }
      if (!url.endsWith(".git")) {
        url += ".git";
      }
    }
    String username = source.username() == null ? "x-access-token" : source.username();
    String password = source.password() == null ? "" : source.password();
    if (username.isEmpty()
        || (username + password).chars().anyMatch(c -> c == 0 || c == 10 || c == 13)
        || (source.username() != null && password.isEmpty())) {
      throw new IllegalArgumentException(
          "Git credentials must be single-line strings; username requires a password");
    }
    int depth = source.depth() == null ? 1 : source.depth();
    if (depth < 1) {
      throw new IllegalArgumentException("Git depth must be a positive integer");
    }
    validateRevision(source.revision());
    return new GitSource("git", url, username, password, depth, source.revision());
  }

  /** Validates optional Git refs before allocating a sandbox. */
  public static void validateRevision(String revision) {
    if (revision == null) {
      return;
    }
    if (revision.isEmpty()
        || revision.equals("@")
        || revision.startsWith("-")
        || revision.startsWith("/")
        || revision.endsWith("/")
        || revision.endsWith(".")
        || revision.contains("..")
        || revision.contains("@{")
        || revision.chars().anyMatch(c -> c <= 32 || c == 127 || "~^:?*[\\".indexOf(c) >= 0)) {
      throw new IllegalArgumentException("Invalid Git revision");
    }
    for (String component : revision.split("/", -1)) {
      if (component.isEmpty() || component.startsWith(".") || component.endsWith(".lock")) {
        throw new IllegalArgumentException("Invalid Git revision");
      }
    }
  }

  /** Clones once and requests destruction on failure. */
  public static void initialize(Sandbox sandbox, GitSource source) {
    initializeCommand(
        sandbox,
        new RunCommandRequest(
            "sh",
            List.of(
                "-c",
                CLONE_SCRIPT,
                "createos-git-source",
                source.url(),
                String.valueOf(source.depth()),
                source.revision() == null ? "" : source.revision()),
            source.username() + "\n" + source.password() + "\n",
            Map.of(),
            false),
        "Git");
  }

  /** Initializes a source with sanitized failures and independent cleanup. */
  public static void initializeCommand(Sandbox sandbox, RunCommandRequest command, String kind) {
    try {
      var result =
          sandbox.runCommand(
              command, new RequestOptions(Map.of(), Duration.ofSeconds(180), null, true));
      if (result.result().exitCode() == 0
          && (result.result().errorMessage() == null || result.result().errorMessage().isEmpty())) {
        return;
      }
    } catch (RuntimeException error) {
      /* Raw credentialed responses are deliberately withheld. */
    }
    boolean interrupted = Thread.interrupted();
    String cleanup = "sandbox destruction requested";
    try {
      sandbox.destroy();
    } catch (RuntimeException error) {
      cleanup = "cleanup failed, destroy it manually";
    } finally {
      if (interrupted) {
        Thread.currentThread().interrupt();
      }
    }
    throw new IllegalStateException(
        kind
            + " source initialization failed for sandbox "
            + sandbox.id()
            + "; "
            + cleanup
            + ". Check Git, CA certificates, and repository access.");
  }
}
