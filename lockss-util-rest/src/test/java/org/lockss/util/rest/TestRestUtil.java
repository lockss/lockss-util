/*

 Copyright (c) 2019-2020 Board of Trustees of Leland Stanford Jr. University,
 all rights reserved.

 Permission is hereby granted, free of charge, to any person obtaining a copy
 of this software and associated documentation files (the "Software"), to deal
 in the Software without restriction, including without limitation the rights
 to use, copy, modify, merge, publish, distribute, sublicense, and/or sell
 copies of the Software, and to permit persons to whom the Software is
 furnished to do so, subject to the following conditions:

 The above copyright notice and this permission notice shall be included in
 all copies or substantial portions of the Software.

 THE SOFTWARE IS PROVIDED "AS IS", WITHOUT WARRANTY OF ANY KIND, EXPRESS OR
 IMPLIED, INCLUDING BUT NOT LIMITED TO THE WARRANTIES OF MERCHANTABILITY,
 FITNESS FOR A PARTICULAR PURPOSE AND NONINFRINGEMENT.  IN NO EVENT SHALL
 STANFORD UNIVERSITY BE LIABLE FOR ANY CLAIM, DAMAGES OR OTHER LIABILITY,
 WHETHER IN AN ACTION OF CONTRACT, TORT OR OTHERWISE, ARISING FROM, OUT OF OR
 IN CONNECTION WITH THE SOFTWARE OR THE USE OR OTHER DEALINGS IN THE SOFTWARE.

 Except as contained in this notice, the name of Stanford University shall not
 be used in advertising or otherwise to promote the sale, use or other dealings
 in this Software without prior written authorization from Stanford University.

 */
package org.lockss.util.rest;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.apache.hc.client5.http.ConnectTimeoutException;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.lockss.log.L4JLogger;
import org.lockss.util.ListUtil;
import org.lockss.util.MapUtil;
import org.lockss.util.rest.RestUtil.LockssRestClientSettings;
import org.lockss.util.rest.RestUtil.LockssRestClientSettingsBuilder;
import org.lockss.util.rest.exception.LockssRestException;
import org.lockss.util.rest.exception.LockssRestHttpException;
import org.lockss.util.rest.multipart.MultipartMessage;
import org.lockss.util.rest.multipart.MultipartResponse;
import org.lockss.util.test.LockssTestCase5;
import org.lockss.util.time.TimeBase;
import org.mockserver.client.MockServerClient;
import org.mockserver.configuration.Configuration;
import org.mockserver.junit.jupiter.MockServerExtension;
import org.mockserver.model.Header;
import org.springframework.http.*;
import org.springframework.web.client.ResourceAccessException;
import org.springframework.web.client.RestClient;
import org.springframework.web.util.UriComponentsBuilder;

import org.apache.hc.core5.http.ConnectionClosedException;
import org.lockss.util.rest.exception.LockssRestNetworkException;
import org.springframework.core.io.InputStreamResource;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.test.web.client.MockRestServiceServer;
import org.springframework.web.client.RestClientException;
import java.io.File;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.ServerSocket;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.stream.Collectors;
import java.io.IOException;
import java.net.ConnectException;
import java.net.SocketTimeoutException;
import java.net.URI;
import java.net.UnknownHostException;
import java.util.Map;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;

import static org.mockserver.model.HttpError.error;
import static org.mockserver.model.HttpRequest.request;
import static org.mockserver.model.HttpResponse.response;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.method;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.requestTo;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withStatus;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withSuccess;

/**
 * Test class for org.lockss.util.rest.RestUtil.
 */
@ExtendWith(MockServerExtension.class)
public class TestRestUtil extends LockssTestCase5 {
  private static L4JLogger log = L4JLogger.getLogger();

  static final String CT_JSON = "application/json; charset=utf-8";

  int port;

  @BeforeEach
  public void getPort(MockServerClient client) throws LockssRestException {
    msClient = client;
    port = client.getPort();
    client.reset();
  }

  private MockServerClient msClient;

  @Test
  public void testGetRestUri() {
    assertEquals("http://foo/val1?q1=qv1&q2=qv2",
                 RestUtil.getRestUri("http://foo/{param1}",
                                     MapUtil.map("param1", "val1"),
                                     MapUtil.map("q1", "qv1", "q2", "qv2"))
                 .toString());

    // Ensure query args get encoded, *including plus sign*
    assertEquals("http://foo/val1?q1=qv1&q2=qv%2B2",
                 RestUtil.getRestUri("http://foo/{param1}",
                                     MapUtil.map("param1", "val1"),
                                     MapUtil.map("q1", "qv1", "q2", "qv+2"))
                 .toString());
    // Ensure path args get encoded
    assertEquals("http://foo/val%2F1?q1=qv1&q2=qv%2B2",
                 RestUtil.getRestUri("http://foo/{param1}",
                                     MapUtil.map("param1", "val/1"),
                                     MapUtil.map("q1", "qv1", "q2", "qv+2"))
                 .toString());
    // Ensure path args get encoded, *including plus sign*
    assertEquals("http://foo/val%2B1?q1=qv1&q2=qv%2B2",
                 RestUtil.getRestUri("http://foo/{param1}",
                                     MapUtil.map("param1", "val+1"),
                                     MapUtil.map("q1", "qv1", "q2", "qv+2"))
                 .toString());

    // Space in path should be encoded as %20
    assertEquals("http://foo/val%201?q1=qv1",
                 RestUtil.getRestUri("http://foo/{param1}",
                                     MapUtil.map("param1", "val 1"),
                                     MapUtil.map("q1", "qv1"))
                 .toString());

    // Space in query should be encoded as %20
    assertEquals("http://foo/val1?q1=qv%201",
                 RestUtil.getRestUri("http://foo/{param1}",
                                     MapUtil.map("param1", "val1"),
                                     MapUtil.map("q1", "qv 1"))
                 .toString());

    // Space in both path and query
    assertEquals("http://foo/val%201?q1=qv%201",
                 RestUtil.getRestUri("http://foo/{param1}",
                                     MapUtil.map("param1", "val 1"),
                                     MapUtil.map("q1", "qv 1"))
                 .toString());
  }

  /**
   * Tests error reporting for network errors
   */
  @Test
  public void testNetworkErrors() {
    String message = "Cannot perform call to fake-fake";

    try {
      doCallRestService("http://fake-fake:12345/v3/api-docs", message,
			String.class);
      fail("Should have thrown LockssRestException");
    } catch (LockssRestException lre) {
      assertMatchesRE(message + ".*UnknownHostException.*fake-fake",
		      lre.getMessage());
      assertClass(UnknownHostException.class, lre.getCause());
      assertMatchesRE("^fake-fake", lre.getCause().getMessage());
    }

    message = "Cannot perform call to 192.0.2.0";

    try {
      doCallRestService("http://192.0.2.0:23456/v3/api-docs", message,
			String.class);
      fail("Should have thrown LockssRestException");
    } catch (LockssRestException lre) {
      assertMatchesRE(message, lre.getMessage());
      // 192.0.2.0 isn't reliably unroutable. On some systems this throws
      // SocketTimeoutException
//       assertClass(NoRouteToHostException.class, lre.getCause());
//       assertMatchesRE("^No route to host", lre.getCause().getMessage());
    }

    message = "Cannot perform call to 127.0.0.1";

    try {
      doCallRestService("http://127.0.0.1:45678/v3/api-docs", message,
			String.class);
      fail("Should have thrown LockssRestException");
    } catch (LockssRestException lre) {
      assertMatchesRE(message + ".*Connection refused", lre.getMessage());
      assertClass(ConnectException.class, lre.getCause());
      assertMatchesRE("Connection refused", lre.getCause().getMessage());
    }

    message = "Cannot perform call to www.lockss.org";

    try {
      doCallRestService("http://www.lockss.org:45678/v3/api-docs", message,
			String.class);
      fail("Should have thrown LockssRestException");
    } catch (LockssRestException lre) {
      assertMatchesRE(message + ".*ConnectTimeoutException", lre.getMessage());
      assertClass(ConnectTimeoutException.class, lre.getCause());
      assertMatchesRE("Connect timed out", lre.getCause().getMessage());
    }
  }

  @Test
  public void testIsRetryableException() throws LockssRestException {
    assertTrue(RestUtil.isRetryableException(new UnknownHostException("uncle")));
    assertTrue(RestUtil.isRetryableException(new ConnectException("carbuncle")));
    assertFalse(RestUtil.isRetryableException(new SocketTimeoutException("tim")));;
  }

  @Test
  public void test200String() throws LockssRestException {
    String exp = "string body";

    msClient
      .when(request()
            .withMethod("GET")
            .withPath("/foo"))
      .respond(response()
	       .withStatusCode(200)
	       .withHeaders(new Header("Content-Type", "text/plain"))
	       .withBody(exp));
    ResponseEntity<String> resp =
      doCallRestService("http://localhost:" + port + "/foo", "bar",
			String.class);

    HttpStatusCode statusCode = resp.getStatusCode();
    HttpStatus status = HttpStatus.valueOf(statusCode.value());
    log.debug("status = {}", status);
    log.debug("response = {}", resp);
    assertEquals(exp, resp.getBody());
  }

  @Test
  public void test200Multi() throws IOException {
    String boundaryVal = "boundless-enthusiasm";
    String cr = "\r\n";
    String cr2 = cr + cr;
    String boundary = "--" + boundaryVal + "\r\n";
    String lastBoundary = "--" + boundaryVal + "--\r\n";

    String multipartBody =
      boundary +
      "Content-Disposition: form-data; name=\"ppp-111\"" + cr +
      "P1h1: P1v1" + cr +
      "P1h2: P1v2" + cr2 +
      "part 1 data" + cr +
      boundary +
      "Content-Disposition: form-data; name=\"ppp-222\"" + cr +
      "P2h1: P2v1" + cr +
      "P2h2: P2v2" + cr2 +
      "part 2 data" + cr +
      lastBoundary;

    msClient
      .when(request()
            .withMethod("GET")
            .withPath("/foo"))
      .respond(response()
	       .withStatusCode(200)
	       .withHeaders(new Header("Content-Type",
				       "multipart/form-data; boundary=" +
				       boundaryVal))
	       .withBody(multipartBody));


    RestClient restClient =
        RestUtil.addMultipartConverter(RestUtil.getRestClientBuilder(0, 0)).build();

    ResponseEntity<MultipartMessage> resp =
      doCallRestService(restClient,
			"http://localhost:" + port + "/foo", "bar",
			null, MultipartMessage.class);

    log.debug("resp: {}", resp);
    MultipartResponse mresp = new MultipartResponse(resp);
    Map<String, MultipartResponse.Part> parts = mresp.getParts();

    assertEquals(2, parts.size());
    log.debug("mresp: {}", mresp);
    MultipartResponse.Part p1 = parts.get("ppp-111");
    assertInputStreamMatchesString("part 1 data", p1.getInputStream());
    HttpHeaders p1h = p1.getHeaders();
    assertEquals(ListUtil.list("P1v1"), p1h.get("P1h1"));
    assertEquals(ListUtil.list("P1v2"), p1h.get("P1h2"));
    MultipartResponse.Part p2 = parts.get("ppp-222");
    assertInputStreamMatchesString("part 2 data", p2.getInputStream());
    HttpHeaders p2h = p2.getHeaders();
    assertEquals(ListUtil.list("P2v1"), p2h.get("P2h1"));
    assertEquals(ListUtil.list("P2v2"), p2h.get("P2h2"));
  }

  @Test
  public void test200Json() throws LockssRestException {
    Map exp = MapUtil.map("foo", "bar", "gorp", "frazz");

    msClient
      .when(request()
            .withMethod("GET")
            .withPath("/foo"))
      .respond(response()
	       .withStatusCode(200)
	       .withHeaders(new Header("Content-Type", CT_JSON))
	       .withBody(toJson(exp)));
    ResponseEntity<Map> resp =
      doCallRestService("http://localhost:" + port + "/foo", "bar",
			Map.class);

    HttpStatusCode statusCode = resp.getStatusCode();
    HttpStatus status = HttpStatus.valueOf(statusCode.value());
    log.debug("status = {}", status);
    log.debug("response = {}", resp);
    Map resMap = resp.getBody();
    assertEquals(exp, resMap);
  }

  @Test
  public void test401Json() throws LockssRestException {
    RestResponseErrorBody.RestResponseError error =
        new RestResponseErrorBody.RestResponseError()
            .setMessage("in a bottle")
            .setPath("test")
            .setTimestamp(1234);

    msClient
      .when(request()
            .withMethod("GET")
            .withPath("/foo"))
      .respond(response()
	       .withStatusCode(401)
	       .withHeaders(new Header("Content-Type", CT_JSON))
	       .withBody(toJson(error)));

    try {
      ResponseEntity<RestResponseErrorBody.RestResponseError> resp =
          doCallRestService("http://localhost:" + port + "/foo", "bar",
			  RestResponseErrorBody.RestResponseError.class);
      fail("Should have thrown, but returned: " + resp);
    } catch (LockssRestHttpException e) {
      assertEquals(HttpStatus.UNAUTHORIZED, e.getHttpStatus());
      assertEquals(error, e.getRestResponseError());
      assertEquals("in a bottle", e.getServerErrorMessage());
    }

  }

  @Test
  public void test404String() throws LockssRestException {
    msClient
      .when(request()
            .withMethod("GET")
            .withPath("/foo"))
      .respond(response()
	       .withStatusCode(404)
	       .withHeaders(new Header("Content-Type", "text/plain"))
	       .withBody("Error body"));

    try {
      ResponseEntity<RestResponseErrorBody.RestResponseError> resp =
          doCallRestService("http://localhost:" + port + "/foo", "bar",
			  RestResponseErrorBody.RestResponseError.class);
      fail("Should have thrown, but returned: " + resp);
    } catch (LockssRestHttpException e) {
      assertEquals(HttpStatus.NOT_FOUND, e.getHttpStatus());
      assertEquals("Error body", e.getServerErrorMessage());
    }
  }

  /* This is a (failed) attempt to reproduce this error:

     17:32:52.300 [ConfigHandler] INFO  BaseConfigFile: Couldn't load remote config URL: http://lockss-u:lockss-p@localhost:24620/config/file/cluster: java.lang.IllegalArgumentException: Auth scheme may not be null

     which occurs deep inside httpclient after a 401 response.
  */
  @Test
  public void testJson401Full() throws LockssRestException {
    Map exp = MapUtil.map("foo", "bar", "gorp", "frazz");

    msClient
      .when(request()
            .withMethod("GET")
            .withPath("/foo"))
      .respond(response()
	       .withStatusCode(401)
	       .withHeaders(new Header("Content-Type", CT_JSON),
			    new Header("WWW-Authenticate", "Basic"),
			    new Header("X-Content-Type-Options", "nosniff"),
			    new Header("X-XSS-Protection", "1; mode=block"),
			    new Header("Cache-Control", "no-cache, no-store, max-age=0, must-revalidate"),
			    new Header("Pragma", "no-cache"),
			    new Header("Expires", "0"),
			    new Header("X-Frame-Options", "DENY"),
			    new Header("Date", "Thu, 17 Sep 2020 23:42:39 GMT"))
	       .withBody(toJson(exp)));
    try {
      HttpHeaders hdrs = new HttpHeaders();
      hdrs.add("Authorization", "Basic bG9ja3NzLXU6bG9ja3NzLXA=");
      ResponseEntity<Map> resp =
	doCallRestService("http://localhost:" + port + "/foo", "bar",
			  hdrs, Map.class);
      fail("Should have thrown, but returned: " + resp);
    } catch (LockssRestHttpException e) {
      assertEquals(HttpStatus.UNAUTHORIZED, e.getHttpStatus());
    }
  }

  @Test
  public void testConnectionTimeout() throws Exception {
    RestClient restClient = RestUtil.getRestClient(1, 1000);

    try {
      ResponseEntity<String> resp =
          RestUtil.exchange(restClient, "http://10.255.255.1/foo", HttpMethod.GET, null, String.class);
      fail("Should have thrown, but returned: " + resp);
    } catch (ResourceAccessException e) {
      assertMatchesRE(".*Connect to .* timed out", e.getMessage());
    }
  }

  @Test
  public void testReadTimeout() throws Exception {
    msClient
        .when(request()
            .withMethod("GET")
            .withPath("/foo"))
        .respond(response()
            .withDelay(TimeUnit.SECONDS, 10)
            .withStatusCode(200)
            .withHeaders(new Header("Content-Type", "text/plain"))
            .withBody("Hello"));

    RestClient restClient = RestUtil.getRestClient(1000, 1000);

    long startMs = TimeBase.nowMs();
    try {
      ResponseEntity<String> resp =
          RestUtil.exchange(restClient, "http://localhost:" + port + "/foo", HttpMethod.GET, null, String.class);
      fail("Should have thrown, but returned: " + resp);
    } catch (ResourceAccessException e) {
      if (TimeBase.msSince(startMs) < 1000) {
        fail("Should have taken at least 1 second to throw a read timeout exception, but took " +
             TimeBase.msSince(startMs) + " ms");
      }
      assertMatchesRE(".*Read timed out", e.getMessage());
    }
  }

  /**
   * Starts a one-shot HTTP server that sends the response headers and the
   * start of a body shorter than its Content-Length, then either stalls or
   * closes the connection.
   *
   * @param stall true to stall after the partial body, false to close the
   *              connection.
   * @return the URI of the server.
   */
  private URI startTruncatingServer(boolean stall) throws IOException {
    ServerSocket server = new ServerSocket(0);
    Thread thread = new Thread(() -> {
      try (server; Socket socket = server.accept()) {
        // Read the request headers
        InputStream in = socket.getInputStream();
        int matched = 0;
        byte[] end = "\r\n\r\n".getBytes(StandardCharsets.US_ASCII);
        while (matched < end.length) {
          int b = in.read();
          if (b < 0) return;
          matched = (b == end[matched]) ? matched + 1 : (b == end[0] ? 1 : 0);
        }

        OutputStream out = socket.getOutputStream();
        out.write(("HTTP/1.1 200 OK\r\n" +
            "Content-Type: text/plain\r\n" +
            "Content-Length: 1000\r\n\r\n" +
            "partial body").getBytes(StandardCharsets.US_ASCII));
        out.flush();

        if (stall) {
          Thread.sleep(10000);
        }
      } catch (IOException | InterruptedException e) {
        // The client gave up, or the test ended
      }
    });
    thread.setDaemon(true);
    thread.start();
    return URI.create("http://localhost:" + server.getLocalPort() + "/foo");
  }

  /**
   * Tests that network errors while the response body is being read are
   * reported as LockssRestNetworkException, as RestTemplate reported them as
   * ResourceAccessException, and that other body errors are not.
   */
  @Test
  public void testNetworkErrorsReadingBody() throws Exception {
    RestClient restClient = RestUtil.getRestClient(1000, 1000);

    // A read timeout after the headers and part of the body
    URI uri = startTruncatingServer(true);
    long startMs = TimeBase.nowMs();
    try {
      RestUtil.callRestServiceOnce(restClient, uri, HttpMethod.GET, null,
          String.class, "Stalled body");
      fail("Should have thrown LockssRestNetworkException");
    } catch (LockssRestNetworkException e) {
      assertTrue(TimeBase.msSince(startMs) >= 1000,
          "Should have waited for the read timeout");
      assertMatchesRE("Stalled body", e.getMessage());
      assertTrue(e.getCause() instanceof SocketTimeoutException,
          "Cause: " + e.getCause());
    }

    // The connection closed before the end of the body
    uri = startTruncatingServer(false);
    try {
      RestUtil.callRestServiceOnce(restClient, uri, HttpMethod.GET, null,
          String.class, "Truncated body");
      fail("Should have thrown LockssRestNetworkException");
    } catch (LockssRestNetworkException e) {
      assertMatchesRE("Truncated body", e.getMessage());
      assertTrue(e.getCause() instanceof ConnectionClosedException,
          "Cause: " + e.getCause());
    }

    // A complete body that can't be parsed is not a network error
    msClient
        .when(request()
            .withMethod("GET")
            .withPath("/badjson"))
        .respond(response()
            .withStatusCode(200)
            .withHeaders(new Header("Content-Type", CT_JSON))
            .withBody("{not json"));
    try {
      RestUtil.callRestServiceOnce(restClient,
          URI.create("http://localhost:" + port + "/badjson"), HttpMethod.GET,
          null, Map.class, "Bad JSON");
      fail("Should have thrown RestClientException");
    } catch (LockssRestNetworkException e) {
      fail("Should not be a network error: " + e);
    } catch (RestClientException e) {
      assertTrue(e.getCause() instanceof HttpMessageNotReadableException,
          "Cause: " + e.getCause());
    }
  }

  /**
   * Tests the Accept header computed from the response type.  The expected
   * values are the ones RestTemplate sent with the default converters plus
   * the multipart converter, on this module's classpath.
   */
  @Test
  public void testAcceptHeader() throws Exception {
    assertEquals("text/plain, application/json, application/yaml, application/*+json, */*",
        acceptFor(String.class));
    assertEquals("application/json, application/yaml, application/*+json",
        acceptFor(RestResponseErrorBody.RestResponseError.class));
    assertEquals("application/json, application/yaml, application/*+json",
        acceptFor(Map.class));
    assertEquals("application/json, application/yaml, multipart/form-data, application/*+json",
        acceptFor(MultipartMessage.class));
    assertEquals("application/json, application/yaml, application/*+json, */*",
        acceptFor(InputStreamResource.class));
    assertEquals("application/octet-stream, application/json, application/yaml, application/*+json, */*",
        acceptFor(byte[].class));
    assertEquals("", acceptFor(Void.class));

    // The computed header is sent
    msClient
        .when(request()
            .withMethod("GET")
            .withPath("/accept"))
        .respond(response()
            .withStatusCode(200)
            .withHeaders(new Header("Content-Type", "text/plain"))
            .withBody("ok"));
    URI uri = URI.create("http://localhost:" + port + "/accept");
    RestClient restClient = RestUtil.getRestClient(1000, 1000);

    RestUtil.exchange(restClient, uri, HttpMethod.GET, null, String.class);
    assertEquals(List.of(acceptFor(String.class)), lastAcceptHeader());

    // An explicit Accept header is sent unchanged
    HttpHeaders headers = new HttpHeaders();
    headers.setAccept(List.of(MediaType.APPLICATION_JSON));
    RestUtil.exchange(restClient, uri, HttpMethod.GET,
        new HttpEntity<>(null, headers), String.class);
    assertEquals(List.of("application/json"), lastAcceptHeader());
  }

  private String acceptFor(Class<?> responseType) {
    return RestUtil.getAcceptableMediaTypes(responseType).stream()
        .map(MediaType::toString)
        .collect(Collectors.joining(", "));
  }

  private List<String> lastAcceptHeader() {
    org.mockserver.model.HttpRequest[] requests =
        msClient.retrieveRecordedRequests(request().withPath("/accept"));
    return requests[requests.length - 1].getHeader("Accept");
  }

  /**
   * Tests that URI templates are expanded and encoded the way RestTemplate
   * did.  The expected URI is the one RestTemplate produced.
   */
  @Test
  public void testUriTemplateExpansion() throws Exception {
    String template = "http://localhost:8080/a/{p}/b?q={q}&r={r}#{f}";
    String expected = "http://localhost:8080/a/x%20y%2Fz%2541/b" +
        "?q=a%20b%26c%3Dd+e%25&r=%C3%A9/?#frag%20ment";

    assertEquals(expected, RestUtil.expandUri(template,
        "x y/z%41", "a b&c=d+e%", "é/?", "frag ment").toString());
    assertEquals(expected, RestUtil.expandUri(template,
        Map.of("p", "x y/z%41", "q", "a b&c=d+e%", "r", "é/?",
            "f", "frag ment")).toString());

    // The String overloads of exchange() send the expanded URI
    RestClient.Builder builder = RestUtil.getRestClientBuilder(0, 0);
    MockRestServiceServer mockServer = MockRestServiceServer.bindTo(builder).build();
    RestClient restClient = builder.build();

    mockServer.expect(requestTo("http://localhost:8080/a/one%2Ftwo/b?q=x%20y"))
        .andExpect(method(HttpMethod.GET))
        .andRespond(withSuccess("ok", MediaType.TEXT_PLAIN));
    mockServer.expect(requestTo("http://localhost:8080/a/three/b?q=z"))
        .andExpect(method(HttpMethod.GET))
        .andRespond(withStatus(HttpStatus.NOT_FOUND));

    assertEquals("ok", RestUtil.exchange(restClient,
        "http://localhost:8080/a/{p}/b?q={q}", HttpMethod.GET, null,
        String.class, "one/two", "x y").getBody());
    assertEquals(HttpStatus.NOT_FOUND, RestUtil.exchangeForResponse(restClient,
        "http://localhost:8080/a/{p}/b?q={q}", HttpMethod.GET, null,
        String.class, "three", "z").getStatusCode());
    mockServer.verify();
  }

  /**
   * Tests that a RestClient built with a size threshold reads an
   * InputStreamResource with the large-resource converter, which copies the
   * body to a deferred temporary file before the response is closed.
   */
  @Test
  public void testLargeResourceConverter() throws Exception {
    String body = "0123456789".repeat(100);
    msClient
        .when(request()
            .withMethod("GET")
            .withPath("/resource"))
        .respond(response()
            .withStatusCode(200)
            .withHeaders(new Header("Content-Type", "application/octet-stream"))
            .withBody(body));
    URI uri = URI.create("http://localhost:" + port + "/resource");

    // Above the threshold, the body goes to a temporary file in tmpDir,
    // which is deleted when the stream is closed
    File tmpDir = getTempDir();
    RestClient restClient = RestUtil.getRestClient(1000, 1000, 100, tmpDir);

    InputStreamResource resource = RestUtil.exchange(restClient, uri,
        HttpMethod.GET, null, InputStreamResource.class).getBody();
    assertEquals(1, tmpDir.listFiles().length);

    try (InputStream in = resource.getInputStream()) {
      assertEquals(body, new String(in.readAllBytes(), StandardCharsets.US_ASCII));
    }
    assertEquals(0, tmpDir.listFiles().length);

    // Below the threshold, the body is held in memory
    restClient = RestUtil.getRestClient(1000, 1000, 10000, tmpDir);
    resource = RestUtil.exchange(restClient, uri, HttpMethod.GET, null,
        InputStreamResource.class).getBody();
    assertEquals(0, tmpDir.listFiles().length);

    try (InputStream in = resource.getInputStream()) {
      assertEquals(body, new String(in.readAllBytes(), StandardCharsets.US_ASCII));
    }
  }

  String toJson(Map map) {
    try {
      return new ObjectMapper().writeValueAsString(map);
    } catch (JsonProcessingException e) {
      throw new RuntimeException("Json error", e);
    }
  }

  String toJson(RestResponseErrorBody.RestResponseError error) {
    try {
      return new ObjectMapper().writeValueAsString(error);
    } catch (JsonProcessingException e) {
      throw new RuntimeException("Json error", e);
    }
  }

  /**
   * Tests the success evaluation of an HTTP status code.
   */
  @Test
  public void testIsSuccess() {
    assertFalse(RestUtil.isSuccess(HttpStatus.CONTINUE));
    assertFalse(RestUtil.isSuccess(HttpStatus.SWITCHING_PROTOCOLS));
    assertFalse(RestUtil.isSuccess(HttpStatus.PROCESSING));
    assertFalse(RestUtil.isSuccess(HttpStatusCode.valueOf(103)));
    assertTrue(RestUtil.isSuccess(HttpStatus.OK));
    assertTrue(RestUtil.isSuccess(HttpStatus.CREATED));
    assertTrue(RestUtil.isSuccess(HttpStatus.ACCEPTED));
    assertTrue(RestUtil.isSuccess(HttpStatus.NON_AUTHORITATIVE_INFORMATION));
    assertTrue(RestUtil.isSuccess(HttpStatus.NO_CONTENT));
    assertTrue(RestUtil.isSuccess(HttpStatus.RESET_CONTENT));
    assertTrue(RestUtil.isSuccess(HttpStatus.PARTIAL_CONTENT));
    assertTrue(RestUtil.isSuccess(HttpStatus.MULTI_STATUS));
    assertTrue(RestUtil.isSuccess(HttpStatus.ALREADY_REPORTED));
    assertTrue(RestUtil.isSuccess(HttpStatus.IM_USED));
    assertFalse(RestUtil.isSuccess(HttpStatus.MULTIPLE_CHOICES));
    assertFalse(RestUtil.isSuccess(HttpStatus.MOVED_PERMANENTLY));
    assertFalse(RestUtil.isSuccess(HttpStatus.FOUND));
    assertFalse(RestUtil.isSuccess(HttpStatus.SEE_OTHER));
    assertFalse(RestUtil.isSuccess(HttpStatus.NOT_MODIFIED));
    assertFalse(RestUtil.isSuccess(HttpStatusCode.valueOf(305)));
    assertFalse(RestUtil.isSuccess(HttpStatus.TEMPORARY_REDIRECT));
    assertFalse(RestUtil.isSuccess(HttpStatus.PERMANENT_REDIRECT));
    assertFalse(RestUtil.isSuccess(HttpStatus.BAD_REQUEST));
    assertFalse(RestUtil.isSuccess(HttpStatus.UNAUTHORIZED));
    assertFalse(RestUtil.isSuccess(HttpStatus.PAYMENT_REQUIRED));
    assertFalse(RestUtil.isSuccess(HttpStatus.FORBIDDEN));
    assertFalse(RestUtil.isSuccess(HttpStatus.NOT_FOUND));
    assertFalse(RestUtil.isSuccess(HttpStatus.METHOD_NOT_ALLOWED));
    assertFalse(RestUtil.isSuccess(HttpStatus.NOT_ACCEPTABLE));
    assertFalse(RestUtil.isSuccess(HttpStatus.PROXY_AUTHENTICATION_REQUIRED));
    assertFalse(RestUtil.isSuccess(HttpStatus.REQUEST_TIMEOUT));
    assertFalse(RestUtil.isSuccess(HttpStatus.CONFLICT));
    assertFalse(RestUtil.isSuccess(HttpStatus.GONE));
    assertFalse(RestUtil.isSuccess(HttpStatus.LENGTH_REQUIRED));
    assertFalse(RestUtil.isSuccess(HttpStatus.PRECONDITION_FAILED));
    assertFalse(RestUtil.isSuccess(HttpStatus.PAYLOAD_TOO_LARGE));
    assertFalse(RestUtil.isSuccess(HttpStatus.URI_TOO_LONG));
    assertFalse(RestUtil.isSuccess(HttpStatus.UNSUPPORTED_MEDIA_TYPE));
    assertFalse(RestUtil.isSuccess(HttpStatus.REQUESTED_RANGE_NOT_SATISFIABLE));
    assertFalse(RestUtil.isSuccess(HttpStatus.EXPECTATION_FAILED));
    assertFalse(RestUtil.isSuccess(HttpStatus.I_AM_A_TEAPOT));
    assertFalse(RestUtil.isSuccess(HttpStatusCode.valueOf(419)));
    assertFalse(RestUtil.isSuccess(HttpStatusCode.valueOf(420)));
    assertFalse(RestUtil.isSuccess(HttpStatusCode.valueOf(421)));
    assertFalse(RestUtil.isSuccess(HttpStatus.UNPROCESSABLE_ENTITY));
    assertFalse(RestUtil.isSuccess(HttpStatus.LOCKED));
    assertFalse(RestUtil.isSuccess(HttpStatus.FAILED_DEPENDENCY));
    assertFalse(RestUtil.isSuccess(HttpStatus.UPGRADE_REQUIRED));
    assertFalse(RestUtil.isSuccess(HttpStatus.PRECONDITION_REQUIRED));
    assertFalse(RestUtil.isSuccess(HttpStatus.TOO_MANY_REQUESTS));
    assertFalse(RestUtil.isSuccess(HttpStatus.REQUEST_HEADER_FIELDS_TOO_LARGE));
    assertFalse(RestUtil.isSuccess(HttpStatus.UNAVAILABLE_FOR_LEGAL_REASONS));
    assertFalse(RestUtil.isSuccess(HttpStatus.INTERNAL_SERVER_ERROR));
    assertFalse(RestUtil.isSuccess(HttpStatus.NOT_IMPLEMENTED));
    assertFalse(RestUtil.isSuccess(HttpStatus.BAD_GATEWAY));
    assertFalse(RestUtil.isSuccess(HttpStatus.SERVICE_UNAVAILABLE));
    assertFalse(RestUtil.isSuccess(HttpStatus.GATEWAY_TIMEOUT));
    assertFalse(RestUtil.isSuccess(HttpStatus.HTTP_VERSION_NOT_SUPPORTED));
    assertFalse(RestUtil.isSuccess(HttpStatus.VARIANT_ALSO_NEGOTIATES));
    assertFalse(RestUtil.isSuccess(HttpStatus.INSUFFICIENT_STORAGE));
    assertFalse(RestUtil.isSuccess(HttpStatus.LOOP_DETECTED));
    assertFalse(RestUtil.isSuccess(HttpStatus.BANDWIDTH_LIMIT_EXCEEDED));
    assertFalse(RestUtil.isSuccess(HttpStatus.NOT_EXTENDED));
    assertFalse(RestUtil.isSuccess(HttpStatus.NETWORK_AUTHENTICATION_REQUIRED));
  }

  /**
   * Performs a call to a REST service.
   * 
   * @param url
   *          A String with the URL where to access the REST service.
   * @param message
   *          A String with the message to be returned in case of errors.
   * @return A @{ResponseEntity<String>} with the response provided by the REST
   *         service.
   * @throws LockssRestException
   *           if there are problems.
   */
  private <T> ResponseEntity<T> doCallRestService(String url, String message,
						  Class<T> responseType)
      throws LockssRestException {
    return doCallRestService(url, message, new HttpHeaders(), responseType);
  }

  private <T> ResponseEntity<T> doCallRestService(String url, String message,
						  HttpHeaders reqHeaders,
						  Class<T> responseType)
      throws LockssRestException {
    return doCallRestService(RestUtil.getRestClient(2000, 2000),
			     url, message, reqHeaders, responseType);
  }

  private <T> ResponseEntity<T> doCallRestService(RestClient restClient,
						  String url, String message,
						  HttpHeaders reqHeaders,
						  Class<T> responseType)
      throws LockssRestException {

    // Create the URI of the request to the REST service.
    URI uri = UriComponentsBuilder.newInstance()
	.uriComponents(UriComponentsBuilder.fromUriString(url).build())
	.build().encode().toUri();
    log.trace("uri = {}", uri);

    // Perform the call.
    return RestUtil.callRestService(restClient, uri, HttpMethod.GET,
	new HttpEntity<String>(null, reqHeaders), responseType, message);
  }
}
