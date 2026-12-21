# Archive source

Set `CREATEOS_API_KEY` and `ARCHIVE_URL` (HTTPS ZIP, TAR, or tar.gz). Signed query
strings are supported. This example strips one wrapper path component; use zero
for archives whose files already live at the root. The image must include Python3
and CA certificates; `devbox:1` provides both. The checkout defaults to
`/workspace/repo`. The sandbox is always destroyed after inspection.

Build with `mvn verify`; run `sh.createos.examples.archive.ArchiveRepository`
using the runtime classpath described in the private Git example.
