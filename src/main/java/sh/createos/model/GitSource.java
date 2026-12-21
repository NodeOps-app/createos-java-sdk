package sh.createos.model;

import com.fasterxml.jackson.annotation.JsonIgnore;

/** SDK-side HTTPS Git clone settings. Checkout directory is /workspace/repo. */
public record GitSource(
    String type,
    String url,
    String username,
    @JsonIgnore String password,
    Integer depth,
    String revision)
    implements SandboxSource {
  /** Retains the existing Git source constructor. */
  public GitSource(String type, String url, String username, String password, Integer depth) {
    this(type, url, username, password, depth, null);
  }

  /** Creates public-repository settings with a shallow depth of one. */
  public GitSource(String url) {
    this("git", url, null, null, 1);
  }

  /** Omits credentials from diagnostic output. */
  @Override
  public String toString() {
    return "GitSource{credentials:[REDACTED]}";
  }
}
