package sh.createos.model;

/** SDK-only initialization source. */
public sealed interface SandboxSource permits GitSource, ArchiveSource {}
