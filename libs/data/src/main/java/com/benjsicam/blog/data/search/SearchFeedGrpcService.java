package com.benjsicam.blog.data.search;

import com.benjsicam.blog.proto.search.AckChangesInput;
import com.benjsicam.blog.proto.search.AckChangesPayload;
import com.benjsicam.blog.proto.search.ListChangesInput;
import com.benjsicam.blog.proto.search.ListChangesPayload;
import com.benjsicam.blog.proto.search.QueueReindexInput;
import com.benjsicam.blog.proto.search.QueueReindexPayload;
import com.benjsicam.blog.proto.search.SearchFeedServiceGrpc;
import io.grpc.stub.StreamObserver;

/** The SearchFeedService that search-svc reads (see {@link SearchFeed}). */
public class SearchFeedGrpcService extends SearchFeedServiceGrpc.SearchFeedServiceImplBase {

    private final SearchFeed feed;

    public SearchFeedGrpcService(SearchFeed feed) {
        this.feed = feed;
    }

    @Override
    public void listChanges(
            ListChangesInput request, StreamObserver<ListChangesPayload> responseObserver) {
        ListChangesPayload payload =
                ListChangesPayload.newBuilder()
                        .addAllChanges(feed.listChanges(request.getPageSize()))
                        .build();
        responseObserver.onNext(payload);
        responseObserver.onCompleted();
    }

    @Override
    public void ackChanges(
            AckChangesInput request, StreamObserver<AckChangesPayload> responseObserver) {
        feed.ackChanges(request.getSequencesList());
        responseObserver.onNext(AckChangesPayload.getDefaultInstance());
        responseObserver.onCompleted();
    }

    @Override
    public void queueReindex(
            QueueReindexInput request, StreamObserver<QueueReindexPayload> responseObserver) {
        responseObserver.onNext(
                QueueReindexPayload.newBuilder().setLastSequence(feed.queueReindex()).build());
        responseObserver.onCompleted();
    }
}
