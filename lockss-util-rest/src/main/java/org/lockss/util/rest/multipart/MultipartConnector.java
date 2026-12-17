/*

 Copyright (c) 2017-2020 Board of Trustees of Leland Stanford Jr. University,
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
package org.lockss.util.rest.multipart;

import org.lockss.log.L4JLogger;
import org.lockss.util.Constants;
import org.lockss.util.rest.HttpResponseStatusAndHeaders;
import org.lockss.util.rest.RestUtil;
import org.lockss.util.rest.exception.LockssRestException;
import org.springframework.http.HttpEntity;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.http.ResponseEntity;
import org.springframework.util.MultiValueMap;
import org.springframework.web.client.RestClient;

import javax.mail.MessagingException;
import java.io.IOException;
import java.net.URI;

/**
 * Utility to simplify calling a REST service that operates on HTTP Multipart
 * objects.
 */
public class MultipartConnector {
  private static L4JLogger log = L4JLogger.getLogger();

  private final long DEFAULT_TIMEOUT = 60 * Constants.SECOND;

  private URI uri;
  private HttpHeaders requestHeaders;
  private MultiValueMap<String, Object> parts;
  private RestClient restClient;

  /**
   * Constructor for GET operations.
   *
   * @param uri
   *          A URI defining the REST service operation to be called.
   * @param requestHeaders
   *          An HttpHeaders with the headers of the request to be made.
   */
  public MultipartConnector(URI uri, HttpHeaders requestHeaders) {
    this.uri = uri;
    this.requestHeaders = requestHeaders;
    this.parts = null;
  }

  /**
   * Constructor for PUT operations.
   *
   * @param uri
   *          A URI defining the REST service operation to be called.
   * @param requestHeaders
   *          An HttpHeaders with the headers of the request to be made.
   * @param parts
   *          A MultiValueMap<String, Object> with the multipart object parts.
   */
  public MultipartConnector(URI uri, HttpHeaders requestHeaders,
      MultiValueMap<String, Object> parts) {
    this.uri = uri;
    this.requestHeaders = requestHeaders;
    this.parts = parts;
  }

  /**
   * Performs the GET request.
   *
   * @return a MultipartResponse with the response.
   * @throws IOException
   *           if there are problems getting a part payload.
   * @throws MessagingException
   *           if there are other problems.
   */
  public MultipartResponse requestGet() throws IOException, MessagingException {
    return requestGet(DEFAULT_TIMEOUT, DEFAULT_TIMEOUT);
  }

  /**
   * Performs the GET request.
   *
   * @param connectTimeout
   *          A long with the connection timeout in ms.
   * @param readTimeout
   *          A long with the read timeout in ms.
   * @return a MultipartResponse with the response.
   * @throws IOException
   *           if there are problems getting a part payload.
   * @throws MessagingException
   *           if there are other problems.
   */
  public MultipartResponse requestGet(long connectTimeout, long readTimeout)
      throws IOException, MessagingException {
    log.debug2("connectTimeout = {}", connectTimeout);
    log.debug2("readTimeout = {}", readTimeout);

    // Initialize the request to the REST service.
    RestClient restClient =
        this.restClient == null ?
            createRestClient(connectTimeout, readTimeout) : this.restClient;

    log.trace("requestHeaders = {}", requestHeaders.toSingleValueMap());
    log.trace("Making GET request to '{}'...", uri);

    try {
      // Make the request to the REST service and get its response.
      ResponseEntity<MultipartMessage> response =
	  RestUtil.callRestService(restClient, uri, HttpMethod.GET,
	      new HttpEntity<>(null, requestHeaders), MultipartMessage.class,
	      "Cannot get MultipartMessage object");
      log.trace("response = {}", response);

      // Parse the response and return it.
      return new MultipartResponse(response);
    } catch (LockssRestException lre) {
      log.debug2("Exception caught getting MultipartMessage object", lre);
      log.debug2("uri = {}", uri);
      log.debug2("requestHeaders = {}", requestHeaders.toSingleValueMap());
      return new MultipartResponse(lre);
    } catch (IOException e) {
      log.error("Exception caught getting MultipartMessage object", e);
      log.error("uri = {}", uri);
      log.error("requestHeaders = {}", requestHeaders.toSingleValueMap());
      throw e;
    }
  }

  /**
   * Creates the RestClient for the request.
   *
   * @param connectTimeout
   *          A long with the connection timeout in ms.
   * @param readTimeout
   *          A long with the read timeout in ms.
   * @return a RestClient for the request.
   */
  private RestClient createRestClient(long connectTimeout,
      long readTimeout) {
    log.debug2("connectTimeout = {}", connectTimeout);
    log.debug2("readTimeout = {}", readTimeout);

    // Initialize the request to the REST service, adding the
    // multipart/form-data converter.
    return RestUtil.addMultipartConverter(
        RestUtil.getRestClientBuilder(connectTimeout, readTimeout)).build();
  }

  /**
   * Performs the PUT request.
   *
   * @return an HttpStatus with the response status.
   */
  public HttpResponseStatusAndHeaders requestPut() {
    return requestPut(DEFAULT_TIMEOUT, DEFAULT_TIMEOUT);
  }

  /**
   * Performs the PUT request.
   *
   * @param connectTimeout
   *          A long with the connection timeout in ms.
   * @param readTimeout
   *          A long with the read timeout in ms.
   * @return an HttpStatus with the response status.
   */
  public HttpResponseStatusAndHeaders requestPut(long connectTimeout,
      long readTimeout) {
    log.debug2("connectTimeout = {}", connectTimeout);
    log.debug2("readTimeout = {}", readTimeout);

    // Initialize the request to the REST service.
    RestClient restClient =
        this.restClient == null ?
            createRestClient(connectTimeout, readTimeout) : this.restClient;

    log.trace("requestHeaders = {}", requestHeaders.toSingleValueMap());
    log.trace("Making PUT request to '{}'...", uri);

    try {
      // Make the request to the REST service and get its response.
      ResponseEntity<?> response = RestUtil.callRestService(restClient, uri,
	  HttpMethod.PUT,
	  new HttpEntity<MultiValueMap<String, Object>>(parts, requestHeaders),
	  Void.class, "Cannot update MultipartMessage object");
      log.trace("response = {}", response);

      // Parse the response and return it.
      return new HttpResponseStatusAndHeaders(response.getStatusCode().value(),
	  null, response.getHeaders());
    } catch (LockssRestException lre) {
      log.debug2("Exception caught updating MultipartMessage object", lre);
      log.debug2("uri = {}", uri);
      log.debug2("requestHeaders = {}", requestHeaders.toSingleValueMap());
      return HttpResponseStatusAndHeaders.fromLockssRestException(lre);
    }
  }

  /**
   * Performs a request that results in a multi-part response.
   *
   * @param method
   *          An HttpMethod with the method of the request to the REST service.
   * @param body
   *          A T with the body of the request, if any.
   * @return a MultipartResponse with the response.
   * @throws IOException
   *           if there are problems getting a part payload.
   * @throws MessagingException
   *           if there are other problems.
   */
  public <T> MultipartResponse request(HttpMethod method, T body)
      throws IOException, MessagingException {
    return request(method, body, DEFAULT_TIMEOUT, DEFAULT_TIMEOUT);
  }

  /**
   * Performs a request that results in a multi-part response.
   *
   * @param restClient The {@link RestClient} client to use for REST calls.
   * @param method
   *          An HttpMethod with the method of the request to the REST service.
   * @param body
   *          A T with the body of the request, if any.
   * @return a MultipartResponse with the response.
   * @throws IOException
   *           if there are problems getting a part payload.
   * @throws MessagingException
   *           if there are other problems.
   */
  public <T> MultipartResponse request(RestClient restClient, HttpMethod method, T body)
      throws IOException, MessagingException {
    return request(restClient, method, body, DEFAULT_TIMEOUT, DEFAULT_TIMEOUT);
  }

  /**
   * Performs a request that results in a multi-part response.
   *
   * @param httpMethod
   *          An HttpMethod with the method of the request to the REST service.
   * @param body
   *          A T with the body of the request, if any.
   * @param connectTimeout
   *          A long with the connection timeout in ms.
   * @param readTimeout
   *          A long with the read timeout in ms.
   * @return a MultipartResponse with the response.
   * @throws IOException
   *           if there are problems getting a part payload.
   * @throws MessagingException
   *           if there are other problems.
   */
  public <T> MultipartResponse request(HttpMethod httpMethod, T body,
      long connectTimeout, long readTimeout)
      throws IOException, MessagingException {

    // Initialize the request to the REST service.
    RestClient restClient =
        this.restClient == null ?
            createRestClient(connectTimeout, readTimeout) : this.restClient;

    return request(restClient, httpMethod, body, connectTimeout, readTimeout);
  }

  /**
   * Performs a request that results in a multi-part response.
   *
   * @param restClient The {@link RestClient} client to use for REST calls.
   * @param httpMethod
   *          An HttpMethod with the method of the request to the REST service.
   * @param body
   *          A T with the body of the request, if any.
   * @param connectTimeout
   *          A long with the connection timeout in ms.
   * @param readTimeout
   *          A long with the read timeout in ms.
   * @return a MultipartResponse with the response.
   * @throws IOException
   *           if there are problems getting a part payload.
   * @throws MessagingException
   *           if there are other problems.
   */
  public <T> MultipartResponse request(RestClient restClient, HttpMethod httpMethod, T body,
                                       long connectTimeout, long readTimeout)
	  throws IOException, MessagingException {
    log.debug2("httpMethod = {}", httpMethod);
    log.debug2("body = {}", body);
    log.debug2("connectTimeout = {}", connectTimeout);
    log.debug2("readTimeout = {}", readTimeout);

    log.trace("requestHeaders = {}", requestHeaders.toSingleValueMap());
    log.trace("Making {} request to '{}'...", httpMethod, uri);

    try {
      // Make the request to the REST service and get its response.
      ResponseEntity<MultipartMessage> response =
	  RestUtil.callRestService(restClient, uri, httpMethod,
	      new HttpEntity<>(body, requestHeaders), MultipartMessage.class,
	      "Cannot get MultipartMessage object");
      log.trace("response = {}", response);

      // Parse the response and return it.
      return new MultipartResponse(response);
    } catch (LockssRestException lre) {
      log.debug2("Exception caught getting MultipartMessage object", lre);
      log.debug2("uri = {}", uri);
      log.debug2("requestHeaders = {}", requestHeaders.toSingleValueMap());
      return new MultipartResponse(lre);
    } catch (IOException e) {
      log.error("Exception caught getting MultipartMessage object", e);
      log.error("uri = {}", uri);
      log.error("requestHeaders = {}", requestHeaders.toSingleValueMap());
      throw e;
    }
  }

  public MultipartConnector setRestClient(RestClient restClient) {
    this.restClient = restClient;
    return this;
  }

  public RestClient getRestClient() {
    return restClient;
  }
}
