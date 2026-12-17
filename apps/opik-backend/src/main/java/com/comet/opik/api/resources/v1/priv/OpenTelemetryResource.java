package com.comet.opik.api.resources.v1.priv;

import com.codahale.metrics.annotation.Timed;
import com.comet.opik.api.validation.MaxSpans;
import com.comet.opik.domain.OpenTelemetryService;
import com.comet.opik.domain.ProjectService;
import com.comet.opik.infrastructure.auth.RequestContext;
import com.comet.opik.infrastructure.ratelimit.RateLimited;
import com.comet.opik.infrastructure.usagelimit.UsageLimited;
import com.comet.opik.utils.AsyncUtils;
import com.comet.opik.utils.Offload;
import com.fasterxml.jackson.databind.JsonNode;
import io.opentelemetry.proto.collector.trace.v1.ExportTraceServiceRequest;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.parameters.RequestBody;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.inject.Inject;
import jakarta.inject.Provider;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotNull;
import jakarta.ws.rs.Consumes;
import jakarta.ws.rs.POST;
import jakarta.ws.rs.Path;
import jakarta.ws.rs.core.MediaType;
import jakarta.ws.rs.core.Response;
import lombok.NonNull;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;

import java.util.List;

@Path(OpenTelemetryResource.RESOURCE_PATH)
@Timed
@Slf4j
@RequiredArgsConstructor(onConstructor_ = @Inject)
@Tag(name = "OpenTelemetry Ingestion", description = "Resource to ingest Traces and Spans via OpenTelemetry")
public class OpenTelemetryResource {

    /**
     * The paths of the trace endpoint, which the OTLP gRPC entry point authorizes its calls for, so both transports
     * apply the same permission and public-endpoint rules.
     */
    public static final String RESOURCE_PATH = "/v1/private/otel/v1";
    public static final String TRACES_PATH = "/traces";

    private final @NonNull OpenTelemetryService openTelemetryService;
    private final @NonNull Provider<RequestContext> requestContext;

    @Path(TRACES_PATH)
    @POST
    @Consumes("application/x-protobuf")
    @RateLimited
    @UsageLimited
    public Response receiveProtobufTraces(
            @RequestBody @Schema(implementation = JsonNode.class, ref = "JsonNode") @NotNull @Valid @MaxSpans ExportTraceServiceRequest request) {
        return handleOtelTraceRequest(request);
    }

    @Path(TRACES_PATH)
    @POST
    @Consumes(MediaType.APPLICATION_JSON)
    @RateLimited
    @UsageLimited
    public Response receiveJsonTraces(
            @RequestBody @Schema(implementation = JsonNode.class, ref = "JsonNode") @NotNull @Valid @MaxSpans ExportTraceServiceRequest request) {
        return handleOtelTraceRequest(request);
    }

    // A request with no entity arrives here as null, which parseAndStoreSpans declares @NonNull and so
    // raised an NPE from inside the service — answering 500 for a body the caller never sent. @NotNull on
    // both endpoints above rejects it in the validation layer instead, before this method runs and before
    // the "Received spans batch" log line announces a batch that never arrived.
    private Response handleOtelTraceRequest(ExportTraceServiceRequest traceRequest) {
        var fallbackProjectName = requestContext.get().getHeaders()
                .getOrDefault(RequestContext.PROJECT_NAME, List.of(ProjectService.DEFAULT_PROJECT))
                .getFirst();
        var userName = requestContext.get().getUserName();
        var workspaceId = requestContext.get().getWorkspaceId();

        log.info("Received spans batch via OpenTelemetry in workspaceId '{}'", workspaceId);

        Long stored = openTelemetryService
                .parseAndStoreSpans(traceRequest, fallbackProjectName)
                .transform(Offload::subscribeOnOriginal)
                .contextWrite(ctx -> AsyncUtils.setRequestContext(Offload.originalOn(ctx, Offload.virtualThreads()),
                        userName, workspaceId))
                .block();

        log.info("Stored {} spans via OpenTelemetry in workspaceId '{}'", stored, workspaceId);

        // Return a successful HTTP response
        return Response.ok().build();
    }
}
