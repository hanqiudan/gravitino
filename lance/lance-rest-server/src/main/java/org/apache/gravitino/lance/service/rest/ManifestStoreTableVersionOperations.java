/*
 * Licensed to the Apache Software Foundation (ASF) under one
 * or more contributor license agreements.  See the NOTICE file
 * distributed with this work for additional information
 * regarding copyright ownership.  The ASF licenses this file
 * to you under the Apache License, Version 2.0 (the
 * "License"); you may not use this file except in compliance
 * with the License.  You may obtain a copy of the License at
 *
 *  http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing,
 * software distributed under the License is distributed on an
 * "AS IS" BASIS, WITHOUT WARRANTIES OR CONDITIONS OF ANY
 * KIND, either express or implied.  See the License for the
 * specific language governing permissions and limitations
 * under the License.
 */
package org.apache.gravitino.lance.service.rest;

import com.codahale.metrics.annotation.ResponseMetered;
import com.codahale.metrics.annotation.Timed;
import javax.inject.Inject;
import javax.ws.rs.Consumes;
import javax.ws.rs.DefaultValue;
import javax.ws.rs.GET;
import javax.ws.rs.POST;
import javax.ws.rs.Path;
import javax.ws.rs.PathParam;
import javax.ws.rs.Produces;
import javax.ws.rs.QueryParam;
import javax.ws.rs.core.MediaType;
import javax.ws.rs.core.Response;
import org.apache.gravitino.lance.common.exception.ManifestStoreVersionConflictException;
import org.apache.gravitino.lance.common.mapper.ManifestStoreTableVersionMapper;
import org.apache.gravitino.lance.common.model.CreateTableVersionRequest;
import org.apache.gravitino.lance.common.model.CreateTableVersionResponse;
import org.apache.gravitino.lance.common.po.ManifestStoreTableVersionPO;
import org.apache.gravitino.lance.common.service.ManifestStoreTableVersionService;
import org.apache.gravitino.lance.common.service.impl.ManifestStoreTableVersionServiceImpl;
import org.apache.gravitino.metrics.MetricNames;

/**
 * REST operations for ManifestStore TableVersion. This handles the registration and lookup of
 * table_id -> version -> manifest_path bindings for Lance table version coordination.
 */
@Path("/v1/manifeststore/tableversion")
@Consumes(MediaType.APPLICATION_JSON)
@Produces(MediaType.APPLICATION_JSON)
public class ManifestStoreTableVersionOperations {

  private final ManifestStoreTableVersionService service;

  @Inject
  public ManifestStoreTableVersionOperations(ManifestStoreTableVersionMapper mapper) {
    this.service = new ManifestStoreTableVersionServiceImpl(mapper);
  }

  /**
   * Create a new table version record.
   *
   * @param request the create request
   * @return response with created version details or error
   */
  @POST
  @Path("/create")
  @Timed(name = "create-table-version." + MetricNames.HTTP_PROCESS_DURATION, absolute = true)
  @ResponseMetered(name = "create-table-version", absolute = true)
  public Response createTableVersion(CreateTableVersionRequest request) {
    try {
      validateCreateRequest(request);

      ManifestStoreTableVersionPO po =
          service.createTableVersion(
              request.getTableId(),
              request.getVersion(),
              request.getManifestPath(),
              request.getManifestSize(),
              request.getETag(),
              request.getNamingScheme(),
              request.getMetadata(),
              request.getRequestId(),
              "system"); // TODO: get from security context

      CreateTableVersionResponse response = convertToResponse(po);
      return Response.ok(response).build();
    } catch (IllegalArgumentException e) {
      return Response.status(Response.Status.BAD_REQUEST)
          .entity(createErrorResponse("invalid_argument", e.getMessage()))
          .build();
    } catch (ManifestStoreVersionConflictException e) {
      return Response.status(Response.Status.CONFLICT)
          .entity(
              createErrorResponse(
                  "version_conflict",
                  String.format(
                      "Table %s: attempted version %d, current latest is %d",
                      e.getTableId(), e.getVersion(), e.getCurrentLatestVersion())))
          .build();
    } catch (Exception e) {
      return Response.status(Response.Status.INTERNAL_SERVER_ERROR)
          .entity(createErrorResponse("internal_error", e.getMessage()))
          .build();
    }
  }

  /**
   * Get the latest version for a table.
   *
   * @param tableId the table identifier
   * @return response with latest version details or error
   */
  @GET
  @Path("/{tableId}/latest")
  @Timed(name = "get-latest-version." + MetricNames.HTTP_PROCESS_DURATION, absolute = true)
  @ResponseMetered(name = "get-latest-version", absolute = true)
  public Response getLatestVersion(@PathParam("tableId") String tableId) {
    try {
      ManifestStoreTableVersionPO po = service.getLatestVersion(tableId);

      if (po == null) {
        return Response.status(Response.Status.NOT_FOUND)
            .entity(createErrorResponse("not_found", "No versions found for table: " + tableId))
            .build();
      }

      CreateTableVersionResponse response = convertToResponse(po);
      return Response.ok(response).build();
    } catch (Exception e) {
      return Response.status(Response.Status.INTERNAL_SERVER_ERROR)
          .entity(createErrorResponse("internal_error", e.getMessage()))
          .build();
    }
  }

  /**
   * Get a specific version for a table.
   *
   * @param tableId the table identifier
   * @param version the version number
   * @return response with version details or error
   */
  @GET
  @Path("/{tableId}/version/{version}")
  @Timed(name = "get-version." + MetricNames.HTTP_PROCESS_DURATION, absolute = true)
  @ResponseMetered(name = "get-version", absolute = true)
  public Response getVersion(
      @PathParam("tableId") String tableId, @PathParam("version") Long version) {
    try {
      ManifestStoreTableVersionPO po = service.getVersion(tableId, version);

      if (po == null) {
        return Response.status(Response.Status.NOT_FOUND)
            .entity(
                createErrorResponse(
                    "not_found", "Version " + version + " not found for table: " + tableId))
            .build();
      }

      CreateTableVersionResponse response = convertToResponse(po);
      return Response.ok(response).build();
    } catch (Exception e) {
      return Response.status(Response.Status.INTERNAL_SERVER_ERROR)
          .entity(createErrorResponse("internal_error", e.getMessage()))
          .build();
    }
  }

  /**
   * Check if a version exists for a table.
   *
   * @param tableId the table identifier
   * @param version the version number
   * @return response indicating existence
   */
  @GET
  @Path("/{tableId}/version/{version}/exists")
  @Timed(name = "version-exists." + MetricNames.HTTP_PROCESS_DURATION, absolute = true)
  @ResponseMetered(name = "version-exists", absolute = true)
  public Response versionExists(
      @PathParam("tableId") String tableId, @PathParam("version") Long version) {
    try {
      boolean exists = service.versionExists(tableId, version);
      return Response.ok().entity("{\"exists\": " + exists + "}").build();
    } catch (Exception e) {
      return Response.status(Response.Status.INTERNAL_SERVER_ERROR)
          .entity(createErrorResponse("internal_error", e.getMessage()))
          .build();
    }
  }

  /**
   * List versions for a table with pagination.
   *
   * @param tableId the table identifier
   * @param pageToken the page token (optional, version number as cursor)
   * @param pageSize the number of records per page
   * @return response with list of versions
   */
  @GET
  @Path("/{tableId}/list")
  @Timed(name = "list-versions." + MetricNames.HTTP_PROCESS_DURATION, absolute = true)
  @ResponseMetered(name = "list-versions", absolute = true)
  public Response listVersions(
      @PathParam("tableId") String tableId,
      @QueryParam("page_token") Long pageToken,
      @DefaultValue("10") @QueryParam("page_size") int pageSize) {
    try {
      java.util.List<ManifestStoreTableVersionPO> versions =
          service.listVersions(tableId, pageToken, pageSize);

      java.util.List<CreateTableVersionResponse> responses =
          versions.stream()
              .map(this::convertToResponse)
              .collect(java.util.stream.Collectors.toList());

      return Response.ok()
          .entity(new ManifestStoreVersionListResponse(responses, pageToken, pageSize))
          .build();
    } catch (Exception e) {
      return Response.status(Response.Status.INTERNAL_SERVER_ERROR)
          .entity(createErrorResponse("internal_error", e.getMessage()))
          .build();
    }
  }

  private void validateCreateRequest(CreateTableVersionRequest request) {
    if (request.getTableId() == null || request.getTableId().isEmpty()) {
      throw new IllegalArgumentException("table_id is required");
    }
    if (request.getVersion() == null || request.getVersion() <= 0) {
      throw new IllegalArgumentException("version must be a positive number");
    }
    if (request.getManifestPath() == null || request.getManifestPath().isEmpty()) {
      throw new IllegalArgumentException("manifest_path is required");
    }
  }

  private CreateTableVersionResponse convertToResponse(ManifestStoreTableVersionPO po) {
    CreateTableVersionResponse response = new CreateTableVersionResponse();
    response.setId(po.getId());
    response.setTableId(po.getTableId());
    response.setVersion(po.getVersion());
    response.setManifestPath(po.getManifestPath());
    response.setManifestSize(po.getManifestSize());
    response.setETag(po.getETag());
    response.setNamingScheme(po.getNamingScheme());
    response.setStatus(po.getStatus());
    response.setCreatedAt(po.getCreatedAt());
    response.setCreatedBy(po.getCreatedBy());
    response.setRequestId(po.getRequestId());
    return response;
  }

  private ErrorResponse createErrorResponse(String code, String message) {
    return new ErrorResponse(code, message);
  }

  /** Simple error response model. */
  public static class ErrorResponse {
    private final String code;
    private final String message;

    public ErrorResponse(String code, String message) {
      this.code = code;
      this.message = message;
    }

    public String getCode() {
      return code;
    }

    public String getMessage() {
      return message;
    }
  }

  /** Response model for listing versions. */
  public static class ManifestStoreVersionListResponse {
    private final java.util.List<CreateTableVersionResponse> versions;
    private final Long nextPageToken;
    private final int pageSize;

    public ManifestStoreVersionListResponse(
        java.util.List<CreateTableVersionResponse> versions, Long pageToken, int pageSize) {
      this.versions = versions;
      this.pageSize = pageSize;
      // Calculate next page token based on last version
      this.nextPageToken =
          versions.isEmpty() ? null : versions.get(versions.size() - 1).getVersion();
    }

    public java.util.List<CreateTableVersionResponse> getVersions() {
      return versions;
    }

    public Long getNextPageToken() {
      return nextPageToken;
    }

    public int getPageSize() {
      return pageSize;
    }
  }
}
