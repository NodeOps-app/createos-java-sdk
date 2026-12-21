package sh.createos.model;

/** HTTPS archive settings. Signed query strings are allowed and excluded from diagnostics. */
public record ArchiveSource(String type, String url, Integer stripComponents)
    implements SandboxSource {
  /** Creates archive settings without stripping path components. */
  public ArchiveSource(String url) {
    this("archive", url, 0);
  }

  /** Omits potentially signed URLs from diagnostics. */
  @Override
  public String toString() {
    return "ArchiveSource{url:[REDACTED]}";
  }
}
