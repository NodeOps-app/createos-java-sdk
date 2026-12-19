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
