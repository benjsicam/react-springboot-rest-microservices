package com.benjsicam.blog.platform.grpc;

import com.benjsicam.blog.platform.RequestIds;
import io.grpc.Context;
import io.grpc.Metadata;

/** The gRPC metadata the services exchange besides the messages themselves. */
public final class GrpcMetadataKeys {

    /** The request id of the call (see {@link RequestIds}). */
    public static final Metadata.Key<String> REQUEST_ID =
            Metadata.Key.of(RequestIds.HEADER, Metadata.ASCII_STRING_MARSHALLER);

    /**
     * The id of the user making a change: posts-svc and comments-svc let only a record's author
     * update it.
     */
    public static final Metadata.Key<String> USER =
            Metadata.Key.of("user", Metadata.ASCII_STRING_MARSHALLER);

    /** The request id of the call being served, for the code that handles it. */
    public static final Context.Key<String> REQUEST_ID_CONTEXT = Context.key(RequestIds.HEADER);

    /** The user metadata of the call being served, empty when the caller sent none. */
    public static final Context.Key<String> USER_CONTEXT = Context.keyWithDefault("user", "");

    private GrpcMetadataKeys() {}
}
