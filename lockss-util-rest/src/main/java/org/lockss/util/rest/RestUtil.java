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

import org.apache.commons.io.IOUtils;
import org.apache.commons.lang3.exception.ExceptionUtils;
import org.apache.hc.client5.http.classic.HttpClient;
import org.apache.hc.client5.http.config.ConnectionConfig;
import org.apache.hc.client5.http.impl.classic.HttpClientBuilder;
import org.apache.hc.client5.http.impl.io.PoolingHttpClientConnectionManager;
import org.apache.hc.client5.http.impl.io.PoolingHttpClientConnectionManagerBuilder;
import org.apache.hc.client5.http.ssl.DefaultHostnameVerifier;
import org.apache.hc.client5.http.ssl.SSLConnectionSocketFactory;
import org.apache.hc.core5.http.io.SocketConfig;
import org.lockss.log.L4JLogger;
import org.lockss.util.io.DeferredTempFileOutputStream;
import org.lockss.util.lang.ExceptionUtil;
import org.lockss.util.rest.exception.LockssRestException;
import org.lockss.util.rest.exception.LockssRestHttpException;
import org.lockss.util.rest.exception.LockssRestNetworkException;
import org.lockss.util.rest.multipart.MultipartMessageHttpMessageConverter;
import org.lockss.util.time.TimerUtil;
import org.apache.hc.core5.http.ConnectionClosedException;
import org.springframework.boot.ssl.SslBundle;
import org.springframework.boot.ssl.SslOptions;
import org.springframework.core.ParameterizedTypeReference;
import org.springframework.core.ResolvableType;
import org.springframework.core.io.InputStreamResource;
import org.springframework.core.io.Resource;
import org.springframework.http.*;
import org.springframework.http.client.HttpComponentsClientHttpRequestFactory;
import org.springframework.http.converter.FormHttpMessageConverter;
import org.springframework.http.converter.GenericHttpMessageConverter;
import org.springframework.http.converter.HttpMessageConverter;
import org.springframework.http.converter.HttpMessageConverters;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.http.converter.ResourceHttpMessageConverter;
import org.springframework.http.converter.SmartHttpMessageConverter;
import org.springframework.util.MimeTypeUtils;
import org.springframework.web.client.ResourceAccessException;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientException;
import org.springframework.web.client.RestClientResponseException;
import org.springframework.web.util.DefaultUriBuilderFactory;
import org.springframework.web.util.UriComponentsBuilder;

import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.io.InterruptedIOException;
import java.net.ConnectException;
import java.net.SocketException;
import java.net.URI;
import java.net.UnknownHostException;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.HashMap;
import java.util.concurrent.TimeUnit;
import java.util.function.Consumer;

/**
 * Utility methods used for invoking REST services.
 */
public class RestUtil {
  private static L4JLogger log = L4JLogger.getLogger();

  public static final long[] DEFAULT_RETRY_BACKOFFS =
    new long[] {1000L /*, 10000L*/};
  public static final long[] NO_RETRY_BACKOFFS = new long[] {};

  public static final int DEFAULT_MAX_CONNECTIONS = 25;
  public static final int DEFAULT_MAX_CONNECTIONS_PER_ROUTE = 5;

  /**
   * Performs a call to a REST service with the default retry backoffs
   *
   * @param restClient
   *          A RestClient to be used to access the
   *          REST service.
   * @param uri
   *          A String with the URI of the request to the REST service.
   * @param method
   *          An HttpMethod with the method of the request to the REST service.
   * @param requestEntity
   *          An HttpEntity with the entity of the request to the REST service.
   * @param responseType
   *          A {@code Class<T>} with the expected type of the response to the
   *          request to the REST service.
   * @param clientExceptionMessage
   *          A String with the message to be returned if there are errors.
   * @return a {@code ResponseEntity<T>} with the response to the request to the
   *         REST service.
   * @throws LockssRestException
   *           if there are problems making the request to the REST service.
   */
  public static <T> ResponseEntity<T> callRestService(RestClient restClient,
      URI uri, HttpMethod method, HttpEntity<?> requestEntity,
      Class<T> responseType, String clientExceptionMessage)
	  throws LockssRestException {
    return callRestService(restClient, uri, method, requestEntity,
                           responseType, clientExceptionMessage,
                           null);
  }

  /**
   * Performs a call to a REST service, once with no retries.
   *
   * @param restClient
   *          A RestClient to be used to access the
   *          REST service.
   * @param uri
   *          A String with the URI of the request to the REST service.
   * @param method
   *          An HttpMethod with the method of the request to the REST service.
   * @param requestEntity
   *          An HttpEntity with the entity of the request to the REST service.
   * @param responseType
   *          A {@code Class<T>} with the expected type of the response to the
   *          request to the REST service.
   * @param clientExceptionMessage
   *          A String with the message to be returned if there are errors.
   * @return a {@code ResponseEntity<T>} with the response to the request to the
   *         REST service.
   * @throws LockssRestException
   *           if there are problems making the request to the REST service.
   */
  public static <T> ResponseEntity<T> callRestServiceNoRetry(
      RestClient restClient,
      URI uri, HttpMethod method, HttpEntity<?> requestEntity,
      Class<T> responseType, String clientExceptionMessage)
	  throws LockssRestException {
    return callRestService(restClient, uri, method, requestEntity,
                           responseType, clientExceptionMessage,
                           NO_RETRY_BACKOFFS);
  }

  /**
   * Performs a call to a REST service.
   *
   * @param restClient
   *          A RestClient to be used to access the
   *          REST service.
   * @param uri
   *          A String with the URI of the request to the REST service.
   * @param method
   *          An HttpMethod with the method of the request to the REST service.
   * @param requestEntity
   *          An HttpEntity with the entity of the request to the REST service.
   * @param responseType
   *          A {@code Class<T>} with the expected type of the response to the
   *          request to the REST service.
   * @param clientExceptionMessage
   *          A String with the message to be returned if there are errors.
   * @param retryBackoffs
   *          An array of longs specifying successive intervals
   *          to wait between successive retries.  If empty, no retries.
   * @return a {@code ResponseEntity<T>} with the response to the request to the
   *         REST service.
   * @throws LockssRestException
   *           if there are problems making the request to the REST service.
   */
  public static <T> ResponseEntity<T> callRestService(RestClient restClient,
      URI uri, HttpMethod method, HttpEntity<?> requestEntity,
      Class<T> responseType, String clientExceptionMessage,
      long[] retryBackoffs)
          throws LockssRestException {

    log.debug2("uri = {}", uri);
    log.debug2("method = {}", method);
    log.debug2("requestEntity = {}", requestEntity);
    log.debug2("responseType = {}", responseType);
    log.debug2("clientExceptionMessage = {}", clientExceptionMessage);

    if (retryBackoffs == null) {
      retryBackoffs = DEFAULT_RETRY_BACKOFFS;
    }
    int retryIx = 0;
    while (true) {
      try {
        return RestUtil.callRestServiceOnce(restClient, uri, method,
                                            requestEntity, responseType,
                                            clientExceptionMessage);
      } catch (LockssRestNetworkException lrne) {
        if (isRetryableException(lrne) &&
            retryIx < retryBackoffs.length) {
          long backoff = retryBackoffs[retryIx++];
          log.debug("Retrying {} {} after waiting {}, due to {}",
                    method, uri, backoff, lrne.toString());
          try {
            TimerUtil.sleep(backoff);
          } catch (InterruptedException ie) {
            // If interrupted, throw the last failure exception
            throw lrne;
          }
        } else {
          throw lrne;
        }
      }
    }
  }

  static boolean isRetryableException(Exception e) {
    Throwable quickFailException =
      ExceptionUtil.getNestedExceptionOfType(e,
                                             ConnectException.class,
                                             UnknownHostException.class
                                             );
    if (quickFailException != null) {
      return true;
    }
    return false;
  }



  /**
   * Performs a single call to a REST service, with no retries.
   *
   * @param restClient
   *          A RestClient to be used to access the REST service.
   * @param uri
   *          A URI with the URI of the request to the REST service.
   * @param method
   *          An HttpMethod with the method of the request to the REST service.
   * @param requestEntity
   *          An HttpEntity with the entity of the request to the REST service.
   * @param responseType
   *          A {@code Class<T>} with the expected type of the response to the
   *          request to the REST service.
   * @param clientExceptionMessage
   *          A String with the message to be returned if there are errors.
   * @return a {@code ResponseEntity<T>} with the response to the request to the
   *         REST service.
   * @throws LockssRestHttpException
   *           if the REST service returns a non-2xx response.
   * @throws LockssRestNetworkException
   *           if there are network problems making the request.
   */
  public static <T> ResponseEntity<T> callRestServiceOnce(RestClient restClient,
      URI uri, HttpMethod method, HttpEntity<?> requestEntity,
      Class<T> responseType, String clientExceptionMessage)
	  throws LockssRestException {

    try {
      // Make the call to the REST service and get the response.  4xx and 5xx
      // responses throw RestClientResponseException.
      ResponseEntity<T> response =
          exchange(restClient, uri, method, requestEntity, responseType);

      // Get the response status.
      HttpStatusCode statusCode = response.getStatusCode();
      HttpStatus status = HttpStatus.valueOf(statusCode.value());

      log.trace("status = {}", status);

      // Check whether the call status code indicated failure (1xx or 3xx).
      if (!isSuccess(statusCode)) {
        // Yes: Report it back to the caller.
        LockssRestHttpException lrhe = new LockssRestHttpException(clientExceptionMessage);
        lrhe.setHttpStatus(status);
        lrhe.setHttpResponseHeaders(response.getHeaders());

        log.trace("lrhe = {}", lrhe, (Exception) null);

        throw lrhe;
      }

      // No: Return the received response.
      return response;

    } catch (RestClientResponseException e) {
      // The REST service returned a 4xx or 5xx response.  Translate it,
      // including the error details in the body sent by LOCKSS services.
      LockssRestHttpException lrhe =
          LockssRestHttpException.fromRestClientResponseException(e);
      lrhe.setClientErrorMessage(clientExceptionMessage);
      throw lrhe;

    } catch (ResourceAccessException e) {
      // Get the cause, or this exception if there is no cause.
      Throwable cause = e.getCause();

      if (cause == null) {
        cause = e;
      }

      throw networkException(clientExceptionMessage, cause);

    } catch (RestClientException e) {
      // RestClient reports an I/O error while reading the response body as
      // a RestClientException with the IOException as its cause.
      // RestTemplate reported some of these (e.g., a read timeout before the
      // first byte of the body) as a ResourceAccessException, so treat
      // network failures as such.  Other causes, such as an unparseable
      // body, propagate as before.
      Throwable cause = e.getCause();

      if (cause instanceof InterruptedIOException
          || cause instanceof SocketException
          || cause instanceof ConnectionClosedException) {
        throw networkException(clientExceptionMessage, cause);
      }

      throw e;
    }
  }

  private static LockssRestNetworkException networkException(
      String clientExceptionMessage, Throwable cause) {
    // Report the problem back to the caller.
    LockssRestNetworkException lrne =
        new LockssRestNetworkException("Client exception: " +
            clientExceptionMessage + ": " + ExceptionUtils.getRootCauseMessage(cause), cause);

    log.trace("lrne = {}", lrne);

    return lrne;
  }

  /**
   * Performs a request with a {@link RestClient}, with the semantics of
   * {@code RestTemplate#exchange(URI, HttpMethod, HttpEntity, Class)}: the
   * entity's headers and body are sent, an Accept header is derived from the
   * response type if the entity sets none, and the response is closed before
   * returning.
   *
   * @param restClient    The RestClient to use.
   * @param uri           The URI of the request.
   * @param method        The HTTP method of the request.
   * @param requestEntity The request headers and body. May be null.
   * @param responseType  The type of the response body, or {@code Void.class}
   *                      to ignore it.
   * @return a {@code ResponseEntity<T>} with the response.
   * @throws RestClientResponseException if the response status is 4xx or 5xx.
   * @throws ResourceAccessException     if there is an I/O error.
   * @throws RestClientException         if the response body cannot be read.
   */
  public static <T> ResponseEntity<T> exchange(RestClient restClient, URI uri,
      HttpMethod method, HttpEntity<?> requestEntity, Class<T> responseType) {
    return exchange(restClient, uri, method, requestEntity, responseType, true);
  }

  /**
   * As {@link #exchange(RestClient, URI, HttpMethod, HttpEntity, Class)},
   * with the URI given as a template that is expanded and encoded the way
   * RestTemplate did.
   */
  public static <T> ResponseEntity<T> exchange(RestClient restClient,
      String uriTemplate, HttpMethod method, HttpEntity<?> requestEntity,
      Class<T> responseType, Object... uriVariables) {
    return exchange(restClient, expandUri(uriTemplate, uriVariables), method,
        requestEntity, responseType, true);
  }

  /**
   * As {@link #exchange(RestClient, URI, HttpMethod, HttpEntity, Class)},
   * except that 4xx and 5xx responses are returned instead of thrown, with the
   * error body converted to {@code responseType}.  Intended for tests that
   * check error statuses.
   */
  public static <T> ResponseEntity<T> exchangeForResponse(RestClient restClient,
      URI uri, HttpMethod method, HttpEntity<?> requestEntity,
      Class<T> responseType) {
    return exchange(restClient, uri, method, requestEntity, responseType, false);
  }

  /**
   * As {@link #exchangeForResponse(RestClient, URI, HttpMethod, HttpEntity,
   * Class)}, with the URI given as a template that is expanded and encoded
   * the way RestTemplate did.
   */
  public static <T> ResponseEntity<T> exchangeForResponse(RestClient restClient,
      String uriTemplate, HttpMethod method, HttpEntity<?> requestEntity,
      Class<T> responseType, Object... uriVariables) {
    return exchange(restClient, expandUri(uriTemplate, uriVariables), method,
        requestEntity, responseType, false);
  }

  private static <T> ResponseEntity<T> exchange(RestClient restClient, URI uri,
      HttpMethod method, HttpEntity<?> requestEntity, Class<T> responseType,
      boolean throwOnError) {
    HttpHeaders entityHeaders =
        requestEntity != null ? requestEntity.getHeaders() : HttpHeaders.EMPTY;
    Object body = requestEntity != null ? requestEntity.getBody() : null;

    RestClient.RequestBodySpec spec = restClient.method(method).uri(uri)
        .headers(headers -> {
          if (entityHeaders.getAccept().isEmpty()) {
            List<MediaType> accept = getAcceptableMediaTypes(responseType);
            if (!accept.isEmpty()) {
              headers.setAccept(accept);
            }
          }
          headers.putAll(entityHeaders);
        });

    if (body != null) {
      if (requestEntity instanceof RequestEntity<?> re && re.getType() != null) {
        spec.body(body, ParameterizedTypeReference.forType(re.getType()));
      } else {
        spec.body(body);
      }
    }

    // Close the response here rather than in RestClient, which leaves it open
    // when the body is an InputStreamResource
    return spec.exchange((request, response) -> {
      try (response) {
        HttpStatusCode status = response.getStatusCode();

        if (throwOnError && status.isError()) {
          throw response.createException();
        }

        T responseBody = (responseType == null || responseType == Void.class) ?
            null : response.bodyTo(responseType);

        return new ResponseEntity<>(responseBody, response.getHeaders(), status);
      }
    }, false);
  }

  /**
   * Expands and encodes URI templates the way RestTemplate did: each URI
   * component, including each path segment, is encoded after expansion.
   */
  private static final DefaultUriBuilderFactory URI_FACTORY;

  static {
    URI_FACTORY = new DefaultUriBuilderFactory();
    URI_FACTORY.setEncodingMode(DefaultUriBuilderFactory.EncodingMode.URI_COMPONENT);
  }

  /**
   * Expands a URI template with positional variables and encodes the result
   * the way RestTemplate did.
   *
   * @param uriTemplate  A String with the URI template.
   * @param uriVariables The values of the template variables, in order.
   * @return the expanded and encoded URI.
   */
  public static URI expandUri(String uriTemplate, Object... uriVariables) {
    return URI_FACTORY.expand(uriTemplate, uriVariables);
  }

  /**
   * Expands a URI template with named variables and encodes the result the
   * way RestTemplate did.
   *
   * @param uriTemplate  A String with the URI template.
   * @param uriVariables A Map with the values of the template variables.
   * @return the expanded and encoded URI.
   */
  public static URI expandUri(String uriTemplate, Map<String, ?> uriVariables) {
    return URI_FACTORY.expand(uriTemplate, uriVariables);
  }

  /**
   * The message converters RestTemplate used to compute the Accept header:
   * the defaults, plus the multipart converter that LOCKSS clients add.
   */
  private static final List<HttpMessageConverter<?>> ACCEPT_CONVERTERS;

  /** The default client message converters. */
  private static final List<HttpMessageConverter<?>> DEFAULT_CONVERTERS;

  static {
    List<HttpMessageConverter<?>> converters = new ArrayList<>();
    HttpMessageConverters.forClient().registerDefaults().build()
        .forEach(converters::add);
    DEFAULT_CONVERTERS = Collections.unmodifiableList(new ArrayList<>(converters));
    converters.add(new MultipartMessageHttpMessageConverter());
    ACCEPT_CONVERTERS = Collections.unmodifiableList(converters);
  }

  /**
   * Returns the media types that RestTemplate sent in the Accept header for a
   * response type: those of the converters that can read it, most specific
   * first.  RestClient sends no Accept header unless one is set.
   */
  static List<MediaType> getAcceptableMediaTypes(Class<?> responseType) {
    if (responseType == null || responseType == Void.class) {
      return Collections.emptyList();
    }

    List<MediaType> result = new ArrayList<>();

    for (HttpMessageConverter<?> converter : ACCEPT_CONVERTERS) {
      boolean canRead;

      if (converter instanceof GenericHttpMessageConverter<?> generic) {
        canRead = generic.canRead(responseType, null, null);
      } else if (converter instanceof SmartHttpMessageConverter<?> smart) {
        canRead = smart.canRead(ResolvableType.forClass(responseType), null);
      } else {
        canRead = converter.canRead(responseType, null);
      }

      if (canRead) {
        for (MediaType mediaType : converter.getSupportedMediaTypes(responseType)) {
          MediaType mt = mediaType.getCharset() != null ?
              new MediaType(mediaType.getType(), mediaType.getSubtype()) : mediaType;

          if (!result.contains(mt)) {
            result.add(mt);
          }
        }
      }
    }

    MimeTypeUtils.sortBySpecificity(result);
    return result;
  }

  /**
   * Provides the default client message converters, as used by a
   * {@link RestClient} built with no converter configuration.  The list is
   * unmodifiable.
   */
  public static List<HttpMessageConverter<?>> getDefaultMessageConverters() {
    return DEFAULT_CONVERTERS;
  }

  /**
   * Provides a REST client using the HttpComponentsClientHttpRequestFactory
   * and default timeouts. Calls made through
   * {@link #callRestService(RestClient, URI, HttpMethod, HttpEntity, Class, String)}
   * throw {@link LockssRestHttpException} on 4xx and 5xx responses.
   *
   * @return a RestClient.
   */
  public static RestClient getRestClient() {
    return getRestClient(0, 0);
  }

  /**
   * Provides a REST client using the HttpComponentsClientHttpRequestFactory
   * and the given timeouts.
   *
   * @param connectTimeout A long with the connection timeout in milliseconds.
   * @param readTimeout    A long with the read timeout in milliseconds.
   *
   * @return a RestClient.
   */
  public static RestClient getRestClient(long connectTimeout, long readTimeout) {
    RestClient restClient = getRestClientBuilder(connectTimeout, readTimeout).build();
    log.debug2("restClient = {}", restClient);
    return restClient;
  }

  /**
   * Provides a builder for a REST client using the
   * HttpComponentsClientHttpRequestFactory, the given timeouts and the
   * default message converters.
   *
   * @param connectTimeout A long with the connection timeout in milliseconds.
   * @param readTimeout    A long with the read timeout in milliseconds.
   *
   * @return a RestClient.Builder.
   */
  public static RestClient.Builder getRestClientBuilder(long connectTimeout, long readTimeout) {
    log.debug2("connectTimeout = {}", connectTimeout);
    log.debug2("readTimeout = {}", readTimeout);

    if (connectTimeout > 0 && connectTimeout < 1000) {
      log.warn("connectTimeout < 1 sec: {}", connectTimeout);
    }

    if (readTimeout > 0 && readTimeout < 1000) {
      log.warn("readTimeout < 1 sec: {}", readTimeout);
    }

    LockssRestClientSettings settings =
        LockssRestClientSettings.withTimeouts(connectTimeout, readTimeout);

    return getRestClientBuilder(settings);
  }

  /**
   * Provides a builder for a REST client using the
   * HttpComponentsClientHttpRequestFactory configured from the settings, and
   * the default message converters.  The large-response settings are not
   * applied; see {@link #getRestClient(LockssRestClientSettings)}.
   *
   * @param settings The client settings.
   *
   * @return a RestClient.Builder.
   */
  public static RestClient.Builder getRestClientBuilder(LockssRestClientSettings settings) {
    // Register the default converters explicitly: in Spring 7.0, configuring
    // converters on a builder (e.g., after mutate()) otherwise drops them
    return RestClient.builder()
        .requestFactory(createRequestFactory(settings))
        .configureMessageConverters(HttpMessageConverters.ClientBuilder::registerDefaults);
  }

  /**
   * Applies a configurer to the list of message converters a builder will
   * use, keeping the default converters.
   *
   * @param builder    The RestClient.Builder to configure.
   * @param configurer The configurer of the converter list.
   *
   * @return the builder.
   */
  public static RestClient.Builder configureMessageConvertersList(
      RestClient.Builder builder, Consumer<List<HttpMessageConverter<?>>> configurer) {
    return builder.configureMessageConverters(converters ->
        converters.registerDefaults().configureMessageConvertersList(configurer));
  }

  private static HttpComponentsClientHttpRequestFactory createRequestFactory(LockssRestClientSettings settings) {
    return new HttpComponentsClientHttpRequestFactory(createHttpClient(settings));
  }

  private static HttpClient createHttpClient(LockssRestClientSettings settings) {
    PoolingHttpClientConnectionManager connectionManager = createPoolingConnectionManager(settings);
    return HttpClientBuilder.create().useSystemProperties().setConnectionManager(connectionManager)
        .build();
  }

  private static PoolingHttpClientConnectionManager createPoolingConnectionManager(LockssRestClientSettings settings) {
    PoolingHttpClientConnectionManagerBuilder connectionManagerBuilder =
        PoolingHttpClientConnectionManagerBuilder.create();

    connectionManagerBuilder.setMaxConnTotal(settings.maxConnections());
    connectionManagerBuilder.setMaxConnPerRoute(settings.maxConnectionsPerRoute());

    SocketConfig socketConfig = SocketConfig.custom()
        .setSoTimeout((int) settings.readTimeout(), TimeUnit.MILLISECONDS)
        .build();
    connectionManagerBuilder.setDefaultSocketConfig(socketConfig);

    ConnectionConfig connectionConfig = ConnectionConfig.custom()
        .setConnectTimeout((int) settings.connectTimeout(), TimeUnit.MILLISECONDS)
        .setSocketTimeout((int) settings.readTimeout(), TimeUnit.MILLISECONDS)
        .build();
    connectionManagerBuilder.setDefaultConnectionConfig(connectionConfig);

    if (settings.sslBundle() != null) {
      SslOptions options = settings.sslBundle().getOptions();
      SSLConnectionSocketFactory socketFactory = new SSLConnectionSocketFactory(settings.sslBundle().createSslContext(),
          options.getEnabledProtocols(), options.getCiphers(), new DefaultHostnameVerifier());
      connectionManagerBuilder.setSSLSocketFactory(socketFactory);
    }

    PoolingHttpClientConnectionManager connectionManager =
        connectionManagerBuilder.useSystemProperties().build();

    return connectionManager;
  }

  public static class LockssRestClientSettingsBuilder {
    long connectTimeout;
    long readTimeout;
    int maxConnections;
    int maxConnectionsPerRoute;
    long dfosSizeThreshold;
    File dfosTmpDir;
    SslBundle sslBundle;

    public LockssRestClientSettings build() {
      return new LockssRestClientSettings(connectTimeout, readTimeout, maxConnections, maxConnectionsPerRoute,
          dfosSizeThreshold, dfosTmpDir, sslBundle);
    }

    public LockssRestClientSettingsBuilder setConnectTimeout(long connectTimeout) {
      this.connectTimeout = connectTimeout;
      return this;
    }

    public LockssRestClientSettingsBuilder setReadTimeout(long readTimeout) {
      this.readTimeout = readTimeout;
      return this;
    }

    public LockssRestClientSettingsBuilder setMaxConnections(int maxConnections) {
      this.maxConnections = maxConnections;
      return this;
    }

    public LockssRestClientSettingsBuilder setMaxConnectionsPerRoute(int maxConnectionsPerRoute) {
      this.maxConnectionsPerRoute = maxConnectionsPerRoute;
      return this;
    }

    public LockssRestClientSettingsBuilder setDfosSizeThreshold(long dfosSizeThreshold) {
      this.dfosSizeThreshold = dfosSizeThreshold;
      return this;
    }

    public LockssRestClientSettingsBuilder setDfosTmpDir(File dfosTmpDir) {
      this.dfosTmpDir = dfosTmpDir;
      return this;
    }

    public LockssRestClientSettingsBuilder setSslBundle(SslBundle sslBundle) {
      this.sslBundle = sslBundle;
      return  this;
    }
  }

  public record LockssRestClientSettings(
    long connectTimeout,
    long readTimeout,
    int maxConnections,
    int maxConnectionsPerRoute,
    long dfosSizeThreshold,
    File dfosTmpDir,
    SslBundle sslBundle) {

    public static LockssRestClientSettings withTimeouts(long connectTimeout, long readTimeout) {
      return new LockssRestClientSettingsBuilder()
          .setConnectTimeout(connectTimeout)
          .setReadTimeout(readTimeout)
          .setMaxConnections(DEFAULT_MAX_CONNECTIONS)
          .setMaxConnectionsPerRoute(DEFAULT_MAX_CONNECTIONS_PER_ROUTE)
          .build();
    }
  }

  /**
   * Provides a REST client whose {@link InputStreamResource} responses are
   * buffered in memory up to a size threshold, and in a temporary file
   * beyond it, so that the connection is released before the body is read.
   *
   * @param connectTimeout A long with the connection timeout in milliseconds.
   * @param readTimeout    A long with the read timeout in milliseconds.
   * @param sizeThreshold  The size in bytes above which a response is written
   *                       to a temporary file.
   * @param tmpDir         The directory for temporary files, or null for the
   *                       system temporary directory.
   *
   * @return a RestClient.
   */
  public static RestClient getRestClient(long connectTimeout,
                                         long readTimeout,
                                         int sizeThreshold,
                                         File tmpDir) {

    log.debug2("connectTimeout = {}", connectTimeout);
    log.debug2("readTimeout = {}", readTimeout);
    log.debug2("sizeThreshold = {}", sizeThreshold);
    log.debug2("tmpDir = {}", tmpDir);

    LockssRestClientSettings settings =
        LockssRestClientSettings.withTimeouts(connectTimeout, readTimeout);

    return addLargeResourceConverter(getRestClientBuilder(settings),
        sizeThreshold, tmpDir).build();
  }

  /**
   * Provides a REST client configured from the settings, including the
   * buffering of {@link InputStreamResource} responses described in
   * {@link #getRestClient(long, long, int, File)}.
   *
   * @param settings The client settings.
   *
   * @return a RestClient.
   */
  public static RestClient getRestClient(LockssRestClientSettings settings) {
    return addLargeResourceConverter(getRestClientBuilder(settings),
        (int) settings.dfosSizeThreshold(), settings.dfosTmpDir()).build();
  }

  /**
   * Replaces the builder's {@link ResourceHttpMessageConverter} with one that
   * buffers {@link InputStreamResource} responses in a
   * {@link DeferredTempFileOutputStream}.
   */
  private static RestClient.Builder addLargeResourceConverter(RestClient.Builder builder,
                                                              int sizeThreshold,
                                                              File tmpDir) {
    HttpMessageConverter<?> resourceConverter =
        getResourceHttpMessageConverter(sizeThreshold, tmpDir);

    return configureMessageConvertersList(builder, converters ->
        converters.replaceAll(converter ->
            converter.getClass() == ResourceHttpMessageConverter.class ?
                resourceConverter : converter));
  }

  /**
   * This method creates a {@link ResourceHttpMessageConverter} that manages large resource data
   * by leveraging a deferred file output stream in cases where data exceeds a specified size threshold.
   *
   * @param sizeThreshold the size threshold (in bytes) above which the resource data will be written to a temporary file
   * @param tmpDir the directory to use for storing temporary files when the size threshold is exceeded
   * @return a configured {@link ResourceHttpMessageConverter} instance for handling {@link Resource} instances
   */
  private static HttpMessageConverter<?> getResourceHttpMessageConverter(int sizeThreshold, File tmpDir) {
    return new ResourceHttpMessageConverter(true) {
      @Override
      protected Resource readInternal(Class<? extends Resource> clazz, HttpInputMessage inputMessage)
          throws IOException, HttpMessageNotReadableException {

        return super.readInternal(clazz, new HttpInputMessage() {
          @Override
          public InputStream getBody() throws IOException {
            if (InputStreamResource.class == clazz) {
              DeferredTempFileOutputStream dtfos =
                  new DeferredTempFileOutputStream(sizeThreshold, tmpDir);

              IOUtils.copy(inputMessage.getBody(), dtfos);
              dtfos.close();

              return dtfos.getDeleteOnCloseInputStream();
            } else {
              return inputMessage.getBody();
            }
          }

          @Override
          public HttpHeaders getHeaders() {
            return inputMessage.getHeaders();
          }
        });
      }
    };
  }

  /**
   * Add a MultipartMessageHttpMessageConverter to the RestClient.Builder.
   * Temp files will be stored in the System temp dir
   * @param builder The RestClient.Builder to which to add the converter
   * @return the builder.
   */
  public static RestClient.Builder addMultipartConverter(RestClient.Builder builder) {
    return addMultipartConverter(builder, null);
  }

  /**
   * Add a MultipartMessageHttpMessageConverter to the RestClient.Builder.
   * Temp files will be stored in the specified dir, else  the System
   * temp dir if null
   * @param builder The RestClient.Builder to which to add the converter
   * @param tmpDir The directory into which to store temp files.  If
   * null the System temp dir will be used
   * @return the builder.
   */
  public static RestClient.Builder addMultipartConverter(RestClient.Builder builder,
                                                         File tmpDir) {
    // Add the multipart/form-data converter after the existing ones.
    return configureMessageConvertersList(builder, converters -> {
      converters.add(new MultipartMessageHttpMessageConverter(tmpDir));
      log.trace("messageConverters = {}", converters);
    });
  }

  /**
   * Add a FormHttpMessageConverter to the RestClient.Builder.
   * @param builder The RestClient.Builder to which to add the converter
   * @return the builder.
   */
  public static RestClient.Builder addFormConverter(RestClient.Builder builder) {
    // Add the form-data converter after the existing ones.
    return configureMessageConvertersList(builder, converters -> {
      converters.add(new FormHttpMessageConverter());
      log.trace("messageConverters = {}", converters);
    });
  }

  /**
   * Provides the URI to be used to make the call to a REST service.
   *
   * @param uriString    A String with the REST Service URI.
   * @param uriVariables A Map<String, String> with any URI variables to be
   *                     interpolated..
   * @param queryParams  A Map<String, String> with any query parameters.
   *
   * @return a URI with the REST service URI.
   */
  public static URI getRestUri(String uriString,
      Map<String, String> uriVariables, Map<String, String> queryParams) {
    log.debug2("uriString = {}", uriString);
    log.debug2("uriVariables = {}", uriVariables);
    log.debug2("queryParams = {}", queryParams);

    // Initialize the URI.
    UriComponentsBuilder builder = UriComponentsBuilder.fromUriString(uriString);
    log.trace("builder = {}", builder);

    Map<String,String> valMap = new HashMap<>();
    if (uriVariables != null) {
      valMap.putAll(uriVariables);
    }

    // Add any query parameters.
    if (queryParams != null) {
      valMap.putAll(queryParams);
      for (String key : queryParams.keySet()) {
        builder.queryParam(key, "{" + key + "}");
      }
    }
    log.trace("valMap = {}", valMap);

    // Interpolate any URI and query variables if present and build
    URI uri = builder
      .encode()
      .build()
      .expand(valMap)
      .toUri();
    log.debug2("uri = {}", uri);
    return uri;
  }

  /**
   * Provides an indication of whether a successful response has been obtained.
   *
   * @param statusCode
   *          An HttpStatus with the response status code.
   * @return a boolean with <code>true</code> if a successful response has been
   *         obtained, <code>false</code> otherwise.
   */
  public static boolean isSuccess(HttpStatusCode statusCode) {
    return statusCode.is2xxSuccessful();
  }

}
