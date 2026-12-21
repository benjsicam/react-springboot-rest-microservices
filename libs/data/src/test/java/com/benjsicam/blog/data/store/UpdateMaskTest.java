package com.benjsicam.blog.data.store;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.benjsicam.blog.data.errors.InvalidDataException;
import com.benjsicam.blog.data.errors.RecordNotFoundException;
import com.benjsicam.blog.data.query.Connection;
import com.benjsicam.blog.proto.commons.Count;
import com.benjsicam.blog.proto.post.Post;
import com.google.protobuf.FieldMask;
import io.grpc.stub.StreamObserver;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import org.junit.jupiter.api.Test;

class UpdateMaskTest {

    private static final Set<String> WRITABLE = Set.of("title", "body", "published");

    @Test
    void changesTheFieldsTheMaskNames() {
        FieldMask mask = FieldMask.newBuilder().addPaths("body").addPaths("published").build();

        assertThat(
                        UpdateMask.fieldsToChange(
                                mask, Post.newBuilder().setTitle("ignored").build(), WRITABLE))
                .containsExactly("body", "published");
    }

    @Test
    void changesTheFieldsTheDataSetsWithoutAMask() {
        Post data = Post.newBuilder().setTitle("New").setPublished(false).build();

        assertThat(UpdateMask.fieldsToChange(FieldMask.getDefaultInstance(), data, WRITABLE))
                .containsExactlyInAnyOrder("title", "published");
        assertThat(
                        UpdateMask.fieldsToChange(
                                FieldMask.getDefaultInstance(),
                                Post.getDefaultInstance(),
                                WRITABLE))
                .isEmpty();
    }

    @Test
    void refusesFieldsAnUpdateCannotChange() {
        FieldMask mask = FieldMask.newBuilder().addPaths("author").build();

        assertThatThrownBy(
                        () -> UpdateMask.fieldsToChange(mask, Post.getDefaultInstance(), WRITABLE))
                .isInstanceOf(InvalidDataException.class);
    }

    @Test
    void answersCalls() {
        List<Object> answers = new ArrayList<>();
        StreamObserver<Object> observer =
                new StreamObserver<>() {
                    @Override
                    public void onNext(Object value) {
                        answers.add(value);
                    }

                    @Override
                    public void onError(Throwable error) {}

                    @Override
                    public void onCompleted() {
                        answers.add("done");
                    }
                };

        GrpcReplies.reply(observer, GrpcReplies.countOf(3));
        GrpcReplies.replyFound(observer, Optional.of("found"));

        assertThat(answers)
                .containsExactly(Count.newBuilder().setCount(3).build(), "done", "found", "done");
        assertThatThrownBy(() -> GrpcReplies.replyFound(observer, Optional.empty()))
                .isInstanceOf(RecordNotFoundException.class);
        assertThat(
                        GrpcReplies.pageInfo(Connection.of(List.of("a"), id -> id, true, false))
                                .getHasNextPage())
                .isTrue();
    }
}
