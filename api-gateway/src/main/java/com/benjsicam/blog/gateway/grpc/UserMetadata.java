package com.benjsicam.blog.gateway.grpc;

import com.benjsicam.blog.platform.grpc.GrpcMetadataKeys;
import io.grpc.Metadata;
import io.grpc.stub.AbstractStub;
import io.grpc.stub.MetadataUtils;

/** Calls on behalf of a user: posts-svc and comments-svc let only a record's author change it. */
public final class UserMetadata {

    private UserMetadata() {}

    /** The stub, with the id of the user making the change in the metadata of its calls. */
    public static <S extends AbstractStub<S>> S onBehalfOf(S stub, String userId) {
        Metadata metadata = new Metadata();
        metadata.put(GrpcMetadataKeys.USER, userId);
        return stub.withInterceptors(MetadataUtils.newAttachHeadersInterceptor(metadata));
    }
}
