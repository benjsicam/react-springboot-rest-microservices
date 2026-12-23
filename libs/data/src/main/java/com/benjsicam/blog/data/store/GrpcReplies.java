package com.benjsicam.blog.data.store;

import com.benjsicam.blog.data.errors.RecordNotFoundException;
import com.benjsicam.blog.data.query.Connection;
import com.benjsicam.blog.proto.commons.Count;
import com.benjsicam.blog.proto.commons.PageInfo;
import io.grpc.stub.StreamObserver;
import java.util.Optional;

/** What the record services' gRPC methods have in common: their answers. */
public final class GrpcReplies {

    private GrpcReplies() {}

    /** Answers a unary call. */
    public static <T> void reply(StreamObserver<T> observer, T value) {
        observer.onNext(value);
        observer.onCompleted();
    }

    /** Answers with the record, or NOT_FOUND when there is none. */
    public static <T> void replyFound(StreamObserver<T> observer, Optional<T> value) {
        reply(observer, value.orElseThrow(RecordNotFoundException::new));
    }

    public static Count countOf(long count) {
        return Count.newBuilder().setCount(Math.toIntExact(count)).build();
    }

    public static PageInfo pageInfo(Connection<?> page) {
        return PageInfo.newBuilder()
                .setStartCursor(page.pageInfo().startCursor())
                .setEndCursor(page.pageInfo().endCursor())
                .setHasNextPage(page.pageInfo().hasNextPage())
                .setHasPreviousPage(page.pageInfo().hasPreviousPage())
                .build();
    }
}
