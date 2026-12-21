package com.benjsicam.blog.data.search;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.benjsicam.blog.proto.search.AckChangesInput;
import com.benjsicam.blog.proto.search.AckChangesPayload;
import com.benjsicam.blog.proto.search.ListChangesInput;
import com.benjsicam.blog.proto.search.ListChangesPayload;
import com.benjsicam.blog.proto.search.QueueReindexInput;
import com.benjsicam.blog.proto.search.QueueReindexPayload;
import com.benjsicam.blog.proto.search.SearchChange;
import io.grpc.stub.StreamObserver;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.Test;

class SearchFeedGrpcServiceTest {

    private final SearchFeed feed = mock(SearchFeed.class);
    private final SearchFeedGrpcService service = new SearchFeedGrpcService(feed);

    @Test
    void listsAcknowledgesAndReindexes() {
        SearchChange change = SearchChange.newBuilder().setSequence(7).setId("a").build();
        when(feed.listChanges(50)).thenReturn(List.of(change));
        when(feed.queueReindex()).thenReturn(9L);

        Recorder<ListChangesPayload> listed = new Recorder<>();
        service.listChanges(ListChangesInput.newBuilder().setPageSize(50).build(), listed);
        Recorder<AckChangesPayload> acked = new Recorder<>();
        service.ackChanges(AckChangesInput.newBuilder().addSequences(7).build(), acked);
        Recorder<QueueReindexPayload> queued = new Recorder<>();
        service.queueReindex(QueueReindexInput.getDefaultInstance(), queued);

        assertThat(listed.values.getFirst().getChangesList()).containsExactly(change);
        verify(feed).ackChanges(List.of(7L));
        assertThat(acked.completed).isTrue();
        assertThat(queued.values.getFirst().getLastSequence()).isEqualTo(9L);
    }

    private static final class Recorder<T> implements StreamObserver<T> {
        private final List<T> values = new ArrayList<>();
        private boolean completed;

        @Override
        public void onNext(T value) {
            values.add(value);
        }

        @Override
        public void onError(Throwable error) {
            throw new AssertionError(error);
        }

        @Override
        public void onCompleted() {
            completed = true;
        }
    }
}
