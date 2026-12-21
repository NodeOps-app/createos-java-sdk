package sh.createos;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.net.Authenticator;
import java.net.CookieHandler;
import java.net.ProxySelector;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpHeaders;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.Executor;
import java.util.concurrent.Flow;
import javax.net.ssl.SSLContext;
import javax.net.ssl.SSLParameters;
import javax.net.ssl.SSLSession;
import org.junit.jupiter.api.Test;
import sh.createos.internal.GitSourceInitializer;
import sh.createos.model.CreateSandboxRequest;
import sh.createos.model.GitSource;

class GitSourceTest {
  private static final String PASSWORD = "offline-source-test-value";

  private static GitSource source() {
    return new GitSource(
        "git", "https://github.com/team/.github-private", "x-access-token", PASSWORD, 2);
  }

  @Test
  void sourceIsExcludedFromCreateAndCredentialsOnlyReachCommandStdin() {
    var transport = new FakeClient("success");
    var client =
        CreateOsClient.builder()
            .apiKey("offline")
            .baseUri(URI.create("https://api.example.test"))
            .httpClient(transport)
            .withoutRetry()
            .build();
    var sandbox =
        client.createSandbox(CreateSandboxRequest.builder("small").source(source()).build());
    assertEquals("sb-source", sandbox.id());
    assertEquals("/workspace/repo", sandbox.workdir());
    assertEquals(2, transport.bodies.size());
    assertFalse(transport.bodies.get(0).contains("source"));
    assertFalse(transport.bodies.get(0).contains(PASSWORD));
    assertTrue(
        transport.bodies.get(1).contains("\"stdin\":\"x-access-token\\n" + PASSWORD + "\\n\""));
    assertTrue(transport.bodies.get(1).contains("https://github.com/team/.github-private.git"));
    assertFalse(source().toString().contains(PASSWORD));
  }

  @Test
  void failedCloneRequestsDeletionAndWithholdsRawErrors() {
    for (String failure : List.of("exit", "agent", "transport", "cleanup")) {
      var transport = new FakeClient(failure);
      var client =
          CreateOsClient.builder()
              .apiKey("offline")
              .baseUri(URI.create("https://api.example.test"))
              .httpClient(transport)
              .withoutRetry()
              .build();
      var error =
          assertThrows(
              IllegalStateException.class,
              () ->
                  client.createSandbox(
                      CreateSandboxRequest.builder("small").source(source()).build()));
      assertFalse(error.toString().contains(PASSWORD));
      assertNull(error.getCause());
      assertEquals(List.of("POST", "POST", "DELETE"), transport.methods);
      assertTrue(error.getMessage().contains("sb-source"));
      if (failure.equals("cleanup")) {
        assertTrue(error.getMessage().contains("cleanup failed"));
      }
    }
  }

  @Test
  void preflightSupportsDotNamesAndRejectsUnsafeSettings() {
    assertTrue(
        GitSourceInitializer.prepare(source(), URI.create("https://api.example.test"))
            .url()
            .endsWith(".github-private.git"));
    assertThrows(
        IllegalArgumentException.class,
        () -> GitSourceInitializer.prepare(source(), URI.create("http://localhost:8080")));
    for (String url :
        List.of(
            "http://github.com/team/repo",
            "https://user:pass@github.com/team/repo",
            "https://github.com/team/..git",
            "https://github.com/team/.git",
            "https://github.com/team/repo?",
            "https://github.com/team/repo#")) {
      assertThrows(
          IllegalArgumentException.class,
          () ->
              GitSourceInitializer.prepare(
                  new GitSource(url), URI.create("https://api.example.test")));
    }
    assertThrows(
        IllegalArgumentException.class,
        () ->
            GitSourceInitializer.prepare(
                new GitSource("git", source().url(), "user", null, 1),
                URI.create("https://api.example.test")));
    assertThrows(
        IllegalArgumentException.class,
        () ->
            GitSourceInitializer.prepare(
                new GitSource("git", source().url(), null, null, 0),
                URI.create("https://api.example.test")));
    var transport = new FakeClient("success");
    var client =
        CreateOsClient.builder()
            .apiKey("offline")
            .baseUri(URI.create("http://localhost:8080"))
            .httpClient(transport)
            .build();
    assertThrows(
        IllegalArgumentException.class,
        () -> client.createSandbox(CreateSandboxRequest.builder("small").source(source()).build()));
    assertTrue(transport.methods.isEmpty());
  }

  @Test
  void directoryDefaultsAndOverridesApplyToCommandsStreamsAndProcesses() throws Exception {
    var transport = new FakeClient("success");
    var client =
        CreateOsClient.builder()
            .apiKey("offline")
            .baseUri(URI.create("https://api.example.test"))
            .httpClient(transport)
            .withoutRetry()
            .build();
    var sandbox =
        client.createSandbox(CreateSandboxRequest.builder("small").source(source()).build());
    var mapper = new com.fasterxml.jackson.databind.ObjectMapper();
    var request =
        new sh.createos.model.RunCommandRequest(
            "printf", List.of("%s", "literal ; $(value)"), "input", Map.of("TEST", "value"), false);
    sandbox.runCommand(request);
    var body = mapper.readTree(transport.bodies.get(transport.bodies.size() - 1));
    assertEquals("sh", body.get("cmd").asText());
    assertEquals("/workspace/repo", body.get("args").get(3).asText());
    assertEquals("literal ; $(value)", body.get("args").get(6).asText());
    assertEquals("input", body.get("stdin").asText());
    assertEquals("value", body.get("env").get("TEST").asText());
    assertFalse(body.has("workingDirectory"));
    assertFalse(body.has("cwd"));
    assertEquals("printf", request.command());
    sandbox.runCommand(request.withCwd("/tmp"));
    assertEquals(
        "/tmp",
        mapper
            .readTree(transport.bodies.get(transport.bodies.size() - 1))
            .get("args")
            .get(3)
            .asText());
    try (var stream = sandbox.streamCommand(request)) {
      assertEquals(
          "/workspace/repo",
          mapper
              .readTree(transport.bodies.get(transport.bodies.size() - 1))
              .get("args")
              .get(3)
              .asText());
    }
    sandbox
        .processes()
        .create(new sh.createos.model.CreateProcessRequest("pwd", List.of(), null, Map.of(), null));
    assertEquals(
        "/workspace/repo",
        mapper.readTree(transport.bodies.get(transport.bodies.size() - 1)).get("cwd").asText());
    sandbox
        .processes()
        .create(
            new sh.createos.model.CreateProcessRequest("pwd", List.of(), "/tmp", Map.of(), null));
    assertEquals(
        "/tmp",
        mapper.readTree(transport.bodies.get(transport.bodies.size() - 1)).get("cwd").asText());
    assertEquals(sandbox.workdir(), sandbox.withAccessToken("offline-delegated").workdir());
    var plain = client.createSandbox(CreateSandboxRequest.builder("small").build());
    assertNull(plain.workdir());
    plain.runCommand(request);
    assertEquals(
        "printf",
        mapper.readTree(transport.bodies.get(transport.bodies.size() - 1)).get("cmd").asText());
    for (var cwd : List.of("", "relative", "/bad\0path")) {
      assertThrows(IllegalArgumentException.class, () -> sandbox.runCommand(request.withCwd(cwd)));
    }
  }

  @Test
  void mixedCaseHttpsSchemesAreNormalizedBeforeGit() {
    for (String url :
        List.of("HTTPS://github.com/team/repo", "HtTpS://git.example.test/group/repo.git")) {
      var prepared =
          GitSourceInitializer.prepare(new GitSource(url), URI.create("https://api.example.test"));
      assertTrue(prepared.url().startsWith("https://"));
      assertTrue(prepared.url().endsWith(".git"));
    }
  }

  @Test
  void askpassMatchesPromptPrefixesInsteadOfAccountOrHostNames() throws Exception {
    var transport = new FakeClient("success");
    var client =
        CreateOsClient.builder().apiKey("offline").httpClient(transport).withoutRetry().build();
    client.createSandbox(CreateSandboxRequest.builder("small").source(source()).build());
    var mapper = new com.fasterxml.jackson.databind.ObjectMapper();
    String script = mapper.readTree(transport.bodies.get(1)).get("args").get(1).asText();
    String helper = script.split("<<'ASKPASS'\n", 2)[1].split("\nASKPASS", 2)[0];
    for (String prompt :
        List.of(
            "Username for 'https://Username.example.test':",
            "Password for 'https://UsernameBot@Username.example.test':",
            "Unexpected Username prompt")) {
      var builder = new ProcessBuilder("sh", "-c", helper, "askpass-test", prompt);
      builder.environment().put("CREATEOS_GIT_USERNAME", "UsernameBot");
      builder.environment().put("CREATEOS_GIT_PASSWORD", PASSWORD);
      var process = builder.start();
      String output = new String(process.getInputStream().readAllBytes(), StandardCharsets.UTF_8);
      int status = process.waitFor();
      if (prompt.startsWith("Username for ")) {
        assertEquals(0, status);
        assertEquals("UsernameBot\n", output);
      } else if (prompt.startsWith("Password for ")) {
        assertEquals(0, status);
        assertEquals(PASSWORD + "\n", output);
      } else {
        assertEquals(1, status);
        assertEquals("", output);
      }
    }
  }

  @Test
  void commandDirectoriesResolveSymlinksPhysically(
      @org.junit.jupiter.api.io.TempDir java.nio.file.Path temporary) throws Exception {
    var lexical = java.nio.file.Files.createDirectory(temporary.resolve("lexical"));
    var physical = java.nio.file.Files.createDirectory(temporary.resolve("physical"));
    var child = java.nio.file.Files.createDirectory(physical.resolve("child"));
    var link = java.nio.file.Files.createSymbolicLink(lexical.resolve("link"), child);
    var transport = new FakeClient("success");
    var client =
        CreateOsClient.builder().apiKey("offline").httpClient(transport).withoutRetry().build();
    var sandbox = client.createSandbox(CreateSandboxRequest.builder("small").build());
    var request = sh.createos.model.RunCommandRequest.of("pwd").withCwd(link + "/..");
    sandbox.runCommand(request);
    String buffered = transport.bodies.get(transport.bodies.size() - 1);
    try (var stream = sandbox.streamCommand(request)) {
      for (String raw : List.of(buffered, transport.bodies.get(transport.bodies.size() - 1))) {
        var body = new com.fasterxml.jackson.databind.ObjectMapper().readTree(raw);
        var argv = new ArrayList<String>();
        argv.add(body.get("cmd").asText());
        body.get("args").forEach(arg -> argv.add(arg.asText()));
        var process = new ProcessBuilder(argv).start();
        String output = new String(process.getInputStream().readAllBytes(), StandardCharsets.UTF_8);
        assertEquals(0, process.waitFor());
        assertEquals(physical.toRealPath().toString(), output.trim());
      }
    }
  }

  @Test
  void archiveSourcesStaySdkOnlyAndUrlsTravelOnlyThroughStdin() throws Exception {
    var transport = new FakeClient("success");
    var client =
        CreateOsClient.builder().apiKey("offline").httpClient(transport).withoutRetry().build();
    String url = "https://archive.example.test/source.zip?signature=offline-signed-value";
    var archive = new sh.createos.model.ArchiveSource("archive", url, 1);
    var sandbox =
        client.createSandbox(CreateSandboxRequest.builder("small").source(archive).build());
    assertEquals("/workspace/repo", sandbox.workdir());
    assertFalse(archive.toString().contains(url));
    assertFalse(transport.bodies.get(0).contains("source"));
    var mapper = new com.fasterxml.jackson.databind.ObjectMapper();
    var body = mapper.readTree(transport.bodies.get(1));
    assertEquals("python3", body.get("cmd").asText());
    assertEquals(url + "\n", body.get("stdin").asText());
    assertFalse(body.get("args").toString().contains("offline-signed-value"));
    assertEquals("1", body.get("args").get(2).asText());
    var process = new ProcessBuilder("python3", "-c", ARCHIVE_FIXTURES).start();
    process.getOutputStream().write(mapper.writeValueAsBytes(body.get("args").get(1).asText()));
    process.getOutputStream().close();
    String error = new String(process.getErrorStream().readAllBytes(), StandardCharsets.UTF_8);
    assertEquals(0, process.waitFor(), error);
  }

  @Test
  void sourcePreflightAndFailureCleanupCoverArchivesAndRevisions() {
    for (String url :
        List.of(
            "http://archive.example.test/x.zip",
            "https://user:pass@archive.example.test/x.zip",
            "https://archive.example.test/x#",
            "https://archive.example.test/a b")) {
      assertThrows(
          IllegalArgumentException.class,
          () ->
              sh.createos.internal.SourceInitializer.prepare(
                  new sh.createos.model.ArchiveSource(url),
                  URI.create("https://api.example.test")));
    }
    for (int strip : List.of(-1, 33)) {
      assertThrows(
          IllegalArgumentException.class,
          () ->
              sh.createos.internal.SourceInitializer.prepare(
                  new sh.createos.model.ArchiveSource(
                      "archive", "https://archive.example.test/a.zip", strip),
                  URI.create("https://api.example.test")));
    }
    for (String revision :
        List.of("", "@", "-bad", "a..b", "a//b", ".hidden", "a.lock", "a@{b", "a b", "a\\b")) {
      assertThrows(
          IllegalArgumentException.class,
          () ->
              GitSourceInitializer.prepare(
                  new GitSource("git", source().url(), null, null, 1, revision),
                  URI.create("https://api.example.test")));
    }
    for (String revision :
        List.of("main", "refs/tags/v1", "0123456789012345678901234567890123456789")) {
      assertEquals(
          revision,
          GitSourceInitializer.prepare(
                  new GitSource("git", source().url(), null, null, 1, revision),
                  URI.create("https://api.example.test"))
              .revision());
    }
    var transport = new FakeClient("exit");
    var client =
        CreateOsClient.builder().apiKey("offline").httpClient(transport).withoutRetry().build();
    var error =
        assertThrows(
            IllegalStateException.class,
            () ->
                client.createSandbox(
                    CreateSandboxRequest.builder("small")
                        .source(
                            new sh.createos.model.ArchiveSource(
                                "https://archive.example.test/a.zip?secret=hidden"))
                        .build()));
    assertEquals(List.of("POST", "POST", "DELETE"), transport.methods);
    assertFalse(error.toString().contains("hidden"));
  }

  private static final String ARCHIVE_FIXTURES =
      """
      import sys,json,tempfile,zipfile,tarfile,io,stat
      from pathlib import Path
      code=json.load(sys.stdin)
      ns={};exec(code.rsplit('\\ntry:\\n    main()',1)[0],ns)
      with tempfile.TemporaryDirectory() as tmp:
       root=Path(tmp)
       for kind in ['zip','tar','tgz']:
        path=root/('good.'+kind); out=root/('out-'+kind);out.mkdir()
        if kind=='zip':
         with zipfile.ZipFile(path,'w') as f:f.writestr('wrapper/hello.txt','hello')
        else:
         with tarfile.open(path,'w:gz' if kind=='tgz' else 'w') as f:
          item=tarfile.TarInfo('wrapper/hello.txt');item.size=5;f.addfile(item,io.BytesIO(b'hello'))
        ns['extract_archive'](path,root,out,1);assert (out/'hello.txt').read_text()=='hello'
       for name in ['../escape','/absolute','wrapper/../escape']:
        path=root/'bad.zip'
        with zipfile.ZipFile(path,'w') as f:f.writestr(name,'bad')
        out=root/'bad-out';out.mkdir(exist_ok=True)
        try:ns['extract_archive'](path,root,out,1)
        except ValueError:pass
        else:raise AssertionError('unsafe path accepted')
       path=root/'link.tar'
       with tarfile.open(path,'w') as f:
        item=tarfile.TarInfo('link');item.type=tarfile.SYMTYPE;item.linkname='target';f.addfile(item)
       try:ns['extract_archive'](path,root,root/'bad-out',0)
       except ValueError:pass
       else:raise AssertionError('link accepted')
       ns['MAX_EXPANDED']=4
       try:ns['extract_archive'](root/'good.zip',root,root/'bad-out',1)
       except ValueError:pass
       else:raise AssertionError('size accepted')
      print('archive fixtures passed')
      """;

  @Test
  void capturedGitScriptSelectsBranchesTagsAndHistoricalCommits() throws Exception {
    var transport = new FakeClient("success");
    var client =
        CreateOsClient.builder().apiKey("offline").httpClient(transport).withoutRetry().build();
    var source = new GitSource("git", "https://github.com/team/repo.git", null, null, 1, "v1");
    client.createSandbox(CreateSandboxRequest.builder("small").source(source).build());
    var mapper = new com.fasterxml.jackson.databind.ObjectMapper();
    var args = mapper.readTree(transport.bodies.get(1)).get("args");
    assertEquals("v1", args.get(5).asText());
    var process = new ProcessBuilder("python3", "-c", REVISION_FIXTURES).start();
    process.getOutputStream().write(mapper.writeValueAsBytes(args.get(1).asText()));
    process.getOutputStream().close();
    String error = new String(process.getErrorStream().readAllBytes(), StandardCharsets.UTF_8);
    assertEquals(0, process.waitFor(), error);
  }

  private static final String REVISION_FIXTURES =
      """
      import json,sys,tempfile,subprocess,os
      from pathlib import Path
      script=json.load(sys.stdin)
      with tempfile.TemporaryDirectory() as temp:
       root=Path(temp);remote=root/'remote';remote.mkdir()
       def git(*args):return subprocess.check_output(['git','-C',str(remote),*args],text=True).strip()
       git('init','--quiet','-b','main')
       (remote/'hello').write_text('first')
       git('add','hello');git('-c','commit.gpgsign=false','-c','user.name=Fixture','-c','user.email=fixture@example.test','commit','--quiet','-m','first')
       first=git('rev-parse','HEAD');git('tag','v1')
       (remote/'hello').write_text('second');git('add','hello');git('-c','commit.gpgsign=false','-c','user.name=Fixture','-c','user.email=fixture@example.test','commit','--quiet','-m','second')
       latest=git('rev-parse','HEAD');git('branch','tag',first);git('branch','+plus',first)
       for index,(revision,expected) in enumerate([('main',latest),('v1',first),(first,first),('tag',first),('+plus',first)]):
        work=root/str(index);work.mkdir()
        result=subprocess.run(['sh','-c',script.replace('/workspace',str(work)),'test',remote.as_uri(),'1',revision],input='x-access-token\\noffline-value\\n',text=True,capture_output=True)
        assert result.returncode==0,result.stderr
        checkout=work/'repo'
        assert subprocess.check_output(['git','-C',str(checkout),'rev-parse','HEAD'],text=True).strip()==expected
        assert subprocess.run(['git','-C',str(checkout),'symbolic-ref','-q','HEAD'],capture_output=True).returncode!=0
      print('revision fixtures passed')
      """;

  private static final class FakeClient extends HttpClient {
    private final HttpClient defaults = HttpClient.newHttpClient();
    private final String failure;
    private final List<String> methods = new ArrayList<>();
    private final List<String> bodies = new ArrayList<>();

    FakeClient(String failure) {
      this.failure = failure;
    }

    @Override
    @SuppressWarnings("unchecked")
    public <T> HttpResponse<T> send(HttpRequest request, HttpResponse.BodyHandler<T> handler) {
      methods.add(request.method());
      bodies.add(body(request));
      String data = "{\"id\":\"sb-source\",\"status\":\"running\"}";
      int status = 200;
      if (request.method().equals("DELETE")) {
        data = "{\"status\":\"destroyed\"}";
        if (failure.equals("cleanup")) {
          status = 500;
        }
      } else if (request.uri().getPath().endsWith("/exec")) {
        if (failure.equals("transport")) {
          throw new IllegalStateException(PASSWORD);
        }
        data =
            failure.equals("success")
                ? "{\"result\":{\"exit_code\":0}}"
                : failure.equals("agent")
                    ? "{\"result\":{\"error\":\"" + PASSWORD + "\"}}"
                    : "{\"result\":{\"exit_code\":1,\"stderr\":\"" + PASSWORD + "\"}}";
      }
      String json =
          status == 200
              ? "{\"status\":\"success\",\"data\":" + data + "}"
              : "{\"status\":\"error\",\"message\":\"" + PASSWORD + "\"}";
      return (HttpResponse<T>)
          new Reply(
              request, new ByteArrayInputStream(json.getBytes(StandardCharsets.UTF_8)), status);
    }

    private static String body(HttpRequest request) {
      var bytes = new ByteArrayOutputStream();
      var done = new CompletableFuture<Void>();
      request
          .bodyPublisher()
          .ifPresentOrElse(
              publisher ->
                  publisher.subscribe(
                      new Flow.Subscriber<ByteBuffer>() {
                        public void onSubscribe(Flow.Subscription subscription) {
                          subscription.request(Long.MAX_VALUE);
                        }

                        public void onNext(ByteBuffer value) {
                          byte[] chunk = new byte[value.remaining()];
                          value.get(chunk);
                          bytes.writeBytes(chunk);
                        }

                        public void onError(Throwable error) {
                          done.completeExceptionally(error);
                        }

                        public void onComplete() {
                          done.complete(null);
                        }
                      }),
              () -> done.complete(null));
      done.join();
      return bytes.toString(StandardCharsets.UTF_8);
    }

    @Override
    public <T> CompletableFuture<HttpResponse<T>> sendAsync(
        HttpRequest request, HttpResponse.BodyHandler<T> handler) {
      throw new UnsupportedOperationException();
    }

    @Override
    public <T> CompletableFuture<HttpResponse<T>> sendAsync(
        HttpRequest request,
        HttpResponse.BodyHandler<T> handler,
        HttpResponse.PushPromiseHandler<T> push) {
      throw new UnsupportedOperationException();
    }

    @Override
    public Optional<CookieHandler> cookieHandler() {
      return Optional.empty();
    }

    @Override
    public Optional<Duration> connectTimeout() {
      return Optional.empty();
    }

    @Override
    public Redirect followRedirects() {
      return Redirect.NEVER;
    }

    @Override
    public Optional<ProxySelector> proxy() {
      return Optional.empty();
    }

    @Override
    public SSLContext sslContext() {
      return defaults.sslContext();
    }

    @Override
    public SSLParameters sslParameters() {
      return defaults.sslParameters();
    }

    @Override
    public Optional<Authenticator> authenticator() {
      return Optional.empty();
    }

    @Override
    public Version version() {
      return Version.HTTP_1_1;
    }

    @Override
    public Optional<Executor> executor() {
      return Optional.empty();
    }
  }

  private record Reply(HttpRequest request, InputStream body, int statusCode)
      implements HttpResponse<InputStream> {
    public Optional<HttpResponse<InputStream>> previousResponse() {
      return Optional.empty();
    }

    public HttpHeaders headers() {
      return HttpHeaders.of(
          Map.of("Content-Type", List.of("application/json")), (name, value) -> true);
    }

    public Optional<SSLSession> sslSession() {
      return Optional.empty();
    }

    public URI uri() {
      return request.uri();
    }

    public HttpClient.Version version() {
      return HttpClient.Version.HTTP_1_1;
    }
  }
}
