package com.benjsicam.blog.search.indexing;

import static org.assertj.core.api.Assertions.assertThat;

import com.benjsicam.blog.proto.search.AckChangesInput;
import com.benjsicam.blog.proto.search.AckChangesPayload;
import com.benjsicam.blog.proto.search.ListChangesInput;
import com.benjsicam.blog.proto.search.ListChangesPayload;
import com.benjsicam.blog.proto.search.QueueReindexInput;
import com.benjsicam.blog.proto.search.QueueReindexPayload;
import com.benjsicam.blog.proto.search.SearchChange;
import com.benjsicam.blog.proto.search.SearchFeedServiceGrpc;
import io.grpc.Context;
import io.grpc.ManagedChannel;
import io.grpc.Server;
import io.grpc.inprocess.InProcessChannelBuilder;
import io.grpc.inprocess.InProcessServerBuilder;
import io.grpc.stub.StreamObserver;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

class GrpcFeedClientTest {

    private final List<Object> calls = new ArrayList<>();
    private final List<Long> deadlines = new ArrayList<>();
    private Server server;
    private ManagedChannel channel;

    @BeforeEach
    void setUp() throws Exception {
        String name = InProcessServerBuilder.generateName();
        server =
                InProcessServerBuilder.forName(name)
                        .addService(
                                new SearchFeedServiceGrpc.SearchFeedServiceImplBase() {
                                    @Override
                                    public void listChanges(
                                            ListChangesInput input,
                                            StreamObserver<ListChangesPayload> responses) {
                                        record(input);
                                        responses.onNext(
                                                ListChangesPayload.newBuilder()
                                                        .addChanges(
                                                                SearchChange.newBuilder()
                                                                        .setSequence(7)
                                                                        .setId("a"))
                                                        .build());
                                        responses.onCompleted();
                                    }

                                    @Override
                                    public void ackChanges(
                                            AckChangesInput input,
                                            StreamObserver<AckChangesPayload> responses) {
                                        record(input);
                                        responses.onNext(AckChangesPayload.getDefaultInstance());
                                        responses.onCompleted();
                                    }

                                    @Override
                                    public void queueReindex(
                                            QueueReindexInput input,
                                            StreamObserver<QueueReindexPayload> responses) {
                                        record(input);
                                        responses.onNext(
                                                QueueReindexPayload.newBuilder()
                                                        .setLastSequence(42)
                                                        .build());
                                        responses.onCompleted();
                                    }
                                })
                        .directExecutor()
                        .build()
                        .start();
        channel = InProcessChannelBuilder.forName(name).directExecutor().build();
    }

    private void record(Object input) {
        calls.add(input);
        deadlines.add(Context.current().getDeadline().timeRemaining(TimeUnit.SECONDS));
    }

    @AfterEach
    void tearDown() {
        channel.shutdownNow();
        server.shutdownNow();
    }

    @Test
    void readsAndAcknowledgesAFeedWithinItsTimeout() {
        GrpcFeedClient feed = new GrpcFeedClient(SearchFeedServiceGrpc.newBlockingStub(channel));

        assertThat(feed.listChanges(500)).extracting(SearchChange::getSequence).containsExactly(7L);
        feed.ackChanges(List.of(7L));
        assertThat(feed.queueReindex()).isEqualTo(42);

        assertThat(calls)
                .containsExactly(
                        ListChangesInput.newBuilder().setPageSize(500).build(),
                        AckChangesInput.newBuilder().addSequences(7).build(),
                        QueueReindexInput.getDefaultInstance());
        assertThat(deadlines).allSatisfy(seconds -> assertThat(seconds).isBetween(28L, 30L));
    }
}
